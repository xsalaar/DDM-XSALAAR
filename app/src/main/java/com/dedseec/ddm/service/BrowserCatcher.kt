package com.dedseec.ddm.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dedseec.ddm.DdmApp
import com.dedseec.ddm.MainActivity
import com.dedseec.ddm.QuickDownloadActivity
import com.dedseec.ddm.R
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.DownloadEngine
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Browser download catcher (v3.5).
 *
 * Chrome (and Edge, Brave, Opera, Samsung Internet and other Chromium browsers) can't hand a download to
 * another app. But on Android 10+ they register every download they start in Android's shared Downloads
 * list — with the file's original link — while it is still downloading. DDM watches that list: the moment a
 * browser starts a download, DDM's download popup opens with that link. If you tap Download, DDM downloads
 * it (multi-connection, resumable) and, once DDM's copy has started, stops the browser's own unfinished copy.
 * If you tap Cancel, nothing changes and the browser keeps downloading as usual.
 *
 * Needs "All files access" (Android 11+) to see other apps' entries in the Downloads list, and
 * "Display over other apps" for the popup to open straight away (otherwise a notification appears).
 *
 * Browsers that let you choose an external download manager (Firefox: Settings › Downloads › External
 * download manager) open DDM's popup directly, without any of this.
 */
object BrowserCatch {
    /** Marks a popup opened by the catcher. Only a random token: other apps can't make DDM touch a download. */
    const val EXTRA_TOKEN = "com.dedseec.ddm.CATCH_TOKEN"
    /** The backup notification posted with a caught download; the popup cancels it once it is on screen. */
    const val EXTRA_NOTIF_ID = "com.dedseec.ddm.CATCH_NOTIF"
    const val CH_CATCH = "catch"
    const val ID_SERVICE = 1005

    internal class Caught(val rowId: Long, val url: String, val at: Long = System.currentTimeMillis()) {
        @Volatile
        var acceptedAt = 0L
    }

    internal val caught = ConcurrentHashMap<String, Caught>()
    private val random = SecureRandom()

    /** Can DDM see downloads made by other apps (browsers)? */
    fun hasAccess(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Opens the system screen where the user allows that. */
    fun accessIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun start(ctx: Context) {
        if (!hasAccess(ctx)) return
        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, BrowserCatchService::class.java)) }
    }

    fun stop(ctx: Context) {
        ctx.stopService(Intent(ctx, BrowserCatchService::class.java))
    }

    /** Starts the catcher if the setting is on (app start, phone restart). */
    fun startIfEnabled(ctx: Context) {
        val app = ctx.applicationContext as? DdmApp ?: return
        if (app.settings.state.value.catchBrowserDownloads) start(ctx)
    }

    internal fun remember(rowId: Long, url: String): String {
        val b = ByteArray(16).also { random.nextBytes(it) }
        val token = b.joinToString("") { "%02x".format(it) }
        caught[token] = Caught(rowId, url)
        return token
    }

    /** The popup's Download button was tapped for a caught browser download. */
    /** The popup really opened: drop the backup notification for the same download. */
    fun onPopupShown(ctx: Context, intent: Intent?) {
        val id = intent?.getIntExtra(EXTRA_NOTIF_ID, 0) ?: 0
        if (id != 0) runCatching { NotificationManagerCompat.from(ctx).cancel(id) }
    }

    fun onPopupDownload(intent: Intent?) {
        val token = intent?.getStringExtra(EXTRA_TOKEN) ?: return
        caught[token]?.acceptedAt = System.currentTimeMillis()
    }

    internal fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH_CATCH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH_CATCH, "Browser downloads", NotificationManager.IMPORTANCE_HIGH))
        }
    }
}

class BrowserCatchService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    /** Rows that have been decided (caught or ignored for good). */
    private val seen = HashSet<Long>()
    /** Rows still in progress that had no link yet, with when they were first seen: retried for a while. */
    private val waiting = HashMap<Long, Long>()
    private var primed = false
    private var scanQueued = false

    private val observer by lazy {
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = queueScan()
            override fun onChange(selfChange: Boolean, uri: Uri?) = queueScan()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        BrowserCatch.createChannel(this)
        val n = NotificationCompat.Builder(this, Notifications.CH_TOOLS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Catching browser downloads")
            .setContentText("Downloads you start in Chrome or other browsers open in DDM")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifications.openApp(this))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, BrowserCatch.ID_SERVICE, n, type)
        if (!BrowserCatch.hasAccess(this)) {
            stopSelf()
            return
        }
        // MediaStore.Downloads arrived in Android 10. On Android 9 the class is simply not there, so
        // touching it at all throws before any of this can run - the service stops instead, and DDM
        // still catches downloads the ways that do work on 9: the share sheet, the clipboard, "Open
        // with", and its own browser.
        if (!canWatchDownloads()) {
            stopSelf()
            return
        }
        thread = HandlerThread("ddm-catch").also { it.start() }
        handler = Handler(thread.looper)
        handler.post { scan() } // remembers downloads that already exist: only new ones are caught
        runCatching { contentResolver.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, observer) }
        handler.postDelayed(tick, 2000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    /** Whether this phone has the downloads table to watch at all (Android 10 and up). */
    private fun canWatchDownloads(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Fallback check every 2 s (some phones don't report other apps' changes), and the take-over follow-up. */
    private val tick = object : Runnable {
        override fun run() {
            scan()
            followUp()
            handler.postDelayed(this, 1500)
        }
    }

    private fun queueScan() {
        if (scanQueued) return
        scanQueued = true
        handler.postDelayed({
            scanQueued = false
            scan()
        }, 250)
    }

    private fun query(): Cursor? {
        if (!canWatchDownloads()) return null
        val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DOWNLOAD_URI,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.OWNER_PACKAGE_NAME,
            MediaStore.Downloads.IS_PENDING,
            MediaStore.Downloads.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        return runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                val args = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, MediaStore.Downloads._ID + " DESC")
                    putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 40)
                }
                contentResolver.query(uri, projection, args, null)
            } else {
                @Suppress("DEPRECATION")
                contentResolver.query(MediaStore.setIncludePending(uri), projection, null, null, MediaStore.Downloads._ID + " DESC")
            }
        }.getOrNull()
    }

    private fun scan() {
        if (!BrowserCatch.hasAccess(this)) {
            stopSelf()
            return
        }
        val c = query() ?: return
        c.use {
            var rows = 0
            val nowSec = System.currentTimeMillis() / 1000
            while (it.moveToNext() && rows < 40) {
                rows++
                val id = it.getLong(0)
                if (id in seen) continue
                if (!primed) { seen += id; continue } // already there when the catcher started
                val url = it.getString(1)
                val name = it.getString(2) ?: ""
                val owner = it.getString(3) ?: ""
                val pending = it.getInt(4) == 1
                val path = it.getString(5) ?: ""
                val addedSec = runCatching { it.getLong(6) }.getOrDefault(0L)
                if (owner == packageName || path.startsWith("Download/DDM", true)) { seen += id; continue }
                if (url.isNullOrBlank()) {
                    // Browsers often create the entry first and fill in its link a moment later. Marking it
                    // seen now (as before) lost those downloads for good - retry for up to a minute instead.
                    val first = waiting.getOrPut(id) { System.currentTimeMillis() }
                    if (!pending || System.currentTimeMillis() - first > 60_000L) { seen += id; waiting -= id }
                    continue
                }
                waiting -= id
                seen += id
                if (!(url.startsWith("https://", true) || url.startsWith("http://", true)) || url.length > 8192) continue
                // In progress: the normal case. Already finished but only just added: a small file that beat
                // the scan, or a phone that hides other apps' unfinished entries until they're done - still
                // offered, so DDM visibly catches it (its finished copy is never removed).
                val recent = addedSec > 0 && (nowSec - addedSec) in 0L..20L
                if (!pending && !recent) continue
                caught(id, url, name)
            }
        }
        if (waiting.size > 200) waiting.clear()
        primed = true
    }

    @SuppressLint("MissingPermission")
    private fun caught(rowId: Long, url: String, name: String) {
        val token = BrowserCatch.remember(rowId, url)
        val notifId = 9100 + (rowId % 800).toInt()
        val popup = Intent(this, QuickDownloadActivity::class.java)
            .putExtra(MainActivity.EXTRA_LINK, url)
            .putExtra(BrowserCatch.EXTRA_TOKEN, token)
            .putExtra(BrowserCatch.EXTRA_NOTIF_ID, notifId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // With "Display over other apps", the popup opens right over the browser. Some phones (MIUI,
        // ColorOS, Funtouch…) block it silently on top of that - startActivity "succeeds" and nothing
        // appears - so the notification is always posted as well, and the popup cancels it when it shows.
        if (Settings.canDrawOverlays(this)) runCatching { startActivity(popup) }
        if (!Notifications.canPost(this)) return
        val pi = PendingIntent.getActivity(
            this, (rowId and 0x7fffffff).toInt(), popup,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, BrowserCatch.CH_CATCH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Download with DDM?")
            .setContentText(name.ifBlank { url }.take(120))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setContentIntent(pi)
            .addAction(0, "Download with DDM", pi)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(notifId, n) }
    }

    /**
     * After you tapped Download in the popup: once DDM's copy really started (bytes received, or finished),
     * the browser's unfinished copy is stopped (when that setting is on). If DDM's download fails, the
     * browser's copy is left alone.
     */
    private fun followUp() {
        if (BrowserCatch.caught.isEmpty()) return
        val now = System.currentTimeMillis()
        val stopCopy = (application as? DdmApp)?.settings?.state?.value?.catchStopBrowserCopy ?: false
        val tasks = runCatching { DownloadEngine.tasks.value }.getOrNull() ?: return
        for ((token, c) in BrowserCatch.caught.entries.toList()) {
            if (c.acceptedAt == 0L) {
                if (now - c.at > 10 * 60_000L) BrowserCatch.caught.remove(token)
                continue
            }
            val t = tasks.lastOrNull { it.url == c.url && it.createdAt >= c.acceptedAt - 5000 }
            when {
                t != null && (t.downloaded > 0 || t.state == TaskState.DONE) -> {
                    if (stopCopy) stopBrowserCopy(c.rowId)
                    BrowserCatch.caught.remove(token)
                }
                t?.state == TaskState.FAILED || now - c.acceptedAt > 5 * 60_000L -> BrowserCatch.caught.remove(token)
            }
        }
    }

    /** Removes the browser's copy only while it is still unfinished (a finished file is never deleted). */
    private fun stopBrowserCopy(rowId: Long) {
        if (!canWatchDownloads()) return        // no downloads table before Android 10
        val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, rowId)
        runCatching {
            val stillPending = query()?.use { c ->
                var p = false
                while (c.moveToNext()) if (c.getLong(0) == rowId) {
                    p = c.getInt(4) == 1
                    break
                }
                p
            } ?: false
            if (stillPending) contentResolver.delete(uri, null, null)
        }
    }

    override fun onDestroy() {
        runCatching { contentResolver.unregisterContentObserver(observer) }
        if (::handler.isInitialized) handler.removeCallbacksAndMessages(null)
        if (::thread.isInitialized) thread.quitSafely()
        super.onDestroy()
    }
}
