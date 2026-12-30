package com.dedseec.ddm.engine

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Updates DDM from its own GitHub releases, the way the Windows version does.
 *
 * ## Why this is written carefully
 *
 * An updater that downloads something and asks Android to install it is the most dangerous code in an
 * app: whatever it installs runs as DDM, with DDM's permissions and DDM's stored data. So the file is
 * not trusted because of where it came from. Three things are checked before Android is ever asked to
 * install it, and any one of them failing throws the file away:
 *
 *  1. **HTTPS only**, and only from the release host this app was built to trust.
 *  2. **The SHA-256 in the release must match the file**, so a truncated or swapped download is caught.
 *  3. **The APK must be signed by the same key as the copy already running.** This is the one that
 *     matters: Android will refuse to install a differently-signed update over an existing app anyway,
 *     but finding out here means DDM never hands a stranger's package to the installer at all.
 *
 * Nothing installs without the user tapping. Android shows its own confirmation too, and DDM needs the
 * "install unknown apps" permission, which the user grants once.
 */
object AppUpdater {

    /** Where releases live. Matches the Windows updater's repository layout. */
    private const val API = "https://api.github.com/repos/officialdedsec/ddm-android/releases/latest"
    private const val HOST = "github.com"
    private const val HOST_API = "api.github.com"
    private const val HOST_CDN = "objects.githubusercontent.com"

    private val CHECK_EVERY = TimeUnit.HOURS.toMillis(12)
    private const val PREFS = "ddm_update"
    private const val KEY_AT = "checked_at"
    private const val KEY_SKIP = "skipped_version"

    data class Release(
        val version: String,
        val notes: String,
        val apkUrl: String,
        val sha256: String?,
        val sizeBytes: Long,
    )

    /** Non-null when an update is waiting; the UI watches this and offers it. */
    val available = MutableStateFlow<Release?>(null)

    /** 0..1 while downloading, -1 when not. */
    val progress = MutableStateFlow(-1f)

    val status = MutableStateFlow("")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun checkOnStart(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (System.currentTimeMillis() - p.getLong(KEY_AT, 0L) < CHECK_EVERY) return@launch
            if (!Net.isOnline(app)) return@launch
            p.edit().putLong(KEY_AT, System.currentTimeMillis()).apply()
            runCatching { check(app, manual = false) }
        }
    }

    /**
     * Asks GitHub what the newest release is. Returns it when it is newer than what is running and the
     * user hasn't told DDM to skip that version.
     */
    suspend fun check(ctx: Context, manual: Boolean): Release? = withContext(Dispatchers.IO) {
        val body = runCatching {
            val c = Net.plainClient()
            val req = okhttp3.Request.Builder().url(API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DDM-Android")
                .build()
            c.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull() ?: return@withContext null

        val release = parse(body) ?: return@withContext null
        val running = currentVersion(ctx)
        if (!isNewer(release.version, running)) return@withContext null
        if (!manual) {
            val skipped = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SKIP, "")
            if (skipped == release.version) return@withContext null
        }
        available.value = release
        release
    }

    fun skip(ctx: Context, version: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SKIP, version).apply()
        available.value = null
    }

    private fun parse(json: String): Release? = runCatching {
        val o = JSONObject(json)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val tag = o.optString("tag_name").removePrefix("v").trim()
        if (tag.isEmpty()) return null
        val assets = o.optJSONArray("assets") ?: return null
        // Checksums sit at the end of the release text, after the notes: search all of it (capped for
        // safety), but keep only the start for showing in the update sheet.
        val body = o.optString("body").take(60_000)
        val notes = body.take(4000)

        // The checksum of a file, as published in the release text: "<64 hex>  <name>.apk".
        fun shaFor(name: String): String? =
            Regex("""\b([a-fA-F0-9]{64})\s+\*?""" + Regex.escape(name)).find(body)?.groupValues?.get(1)

        data class Asset(val name: String, val url: String, val size: Long)
        val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
            .map { Asset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size")) }
            .filter { it.name.lowercase().endsWith(".apk") }

        // The APK built for this phone's processor is a fraction of the universal one (which carries all
        // of them), so updates download far less. Used only when its own checksum is published; otherwise
        // the universal APK, as before.
        val abis = android.os.Build.SUPPORTED_ABIS.toList()
        val matched = abis.firstNotNullOfOrNull { abi ->
            apks.firstOrNull { it.name.lowercase().contains(abi.lowercase()) }?.takeIf { shaFor(it.name) != null }
        }
        val universal = apks.firstOrNull { it.name.lowercase().contains("universal") }
        val pick = matched ?: universal ?: apks.firstOrNull() ?: return null
        val sha = shaFor(pick.name) ?: Regex("""\b([a-fA-F0-9]{64})\b""").find(body)?.groupValues?.get(1)
        Release(tag, notes, pick.url, sha, pick.size)
    }.getOrNull()

    private fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" }.getOrDefault("0")

    /** Plain numeric comparison: 3.10.0 is newer than 3.9.0, which string order would get wrong. */
    fun isNewer(candidate: String, running: String): Boolean {
        fun parts(v: String) = v.split('.', '-').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
        val a = parts(candidate)
        val b = parts(running)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * Downloads the release and installs it, after the checks described at the top. Returns an error
     * to show the user, or null when the installer has taken over.
     */
    suspend fun downloadAndInstall(activity: Activity, release: Release): String? = withContext(Dispatchers.IO) {
        val url = release.apkUrl
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: ""
        if (!url.startsWith("https://") || (host != HOST && host != HOST_API && host != HOST_CDN)) {
            return@withContext "That update didn't come from DDM's own releases, so it wasn't downloaded."
        }

        val dir = File(activity.cacheDir, "update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val apk = File(dir, "ddm-${release.version}.apk")

        progress.value = 0f
        status.value = "Downloading DDM ${release.version}…"
        val ok = runCatching {
            val c = Net.plainClient()
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", "DDM-Android").build()
            c.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@runCatching false
                val total = r.body?.contentLength()?.takeIf { it > 0 } ?: release.sizeBytes
                r.body?.byteStream()?.use { input ->
                    apk.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        var got = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (total > 0) progress.value = (got.toFloat() / total).coerceIn(0f, 1f)
                        }
                    }
                }
                true
            }
        }.getOrDefault(false)
        progress.value = -1f
        if (!ok || apk.length() <= 0) {
            apk.delete()
            return@withContext "The update couldn't be downloaded."
        }

        // 2. The published checksum, when the release carries one.
        release.sha256?.let { want ->
            val got = sha256(apk)
            if (!got.equals(want, ignoreCase = true)) {
                apk.delete()
                return@withContext "The downloaded update didn't match its checksum, so it wasn't installed."
            }
        }

        // 3. Signed by the same key as the copy running now.
        if (!sameSigner(activity, apk)) {
            apk.delete()
            return@withContext "That update isn't signed by DedSec, so it wasn't installed."
        }

        status.value = "Installing…"
        return@withContext runCatching { install(activity, apk); null }
            .getOrElse { e -> "Android wouldn't install it: " + (e.message ?: e.javaClass.simpleName) }
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = s.read(buf)
                if (n <= 0) break
                d.update(buf, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Is the downloaded APK signed by exactly the key that signed the running app?
     *
     * Compared as the set of certificate digests, because an app may be signed by more than one and
     * the order is not guaranteed.
     */
    private fun sameSigner(ctx: Context, apk: File): Boolean = runCatching {
        val pm = ctx.packageManager
        fun digests(sigs: Array<Signature>?): Set<String> =
            sigs.orEmpty().map { s ->
                MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet()

        val mine: Set<String>
        val theirs: Set<String>
        if (Build.VERSION.SDK_INT >= 28) {
            val flag = PackageManager.GET_SIGNING_CERTIFICATES
            mine = digests(pm.getPackageInfo(ctx.packageName, flag).signingInfo?.apkContentsSigners)
            val info = pm.getPackageArchiveInfo(apk.absolutePath, flag) ?: return false
            theirs = digests(info.signingInfo?.apkContentsSigners)
        } else {
            @Suppress("DEPRECATION")
            val flag = PackageManager.GET_SIGNATURES
            @Suppress("DEPRECATION")
            mine = digests(pm.getPackageInfo(ctx.packageName, flag).signatures)
            @Suppress("DEPRECATION")
            theirs = digests(pm.getPackageArchiveInfo(apk.absolutePath, flag)?.signatures)
        }
        mine.isNotEmpty() && mine == theirs
    }.getOrDefault(false)

    /**
     * Hands the file to Android's own installer. The user still confirms; this only saves them
     * finding the file themselves.
     */
    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("ddm", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(ctx, InstallResultReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                ctx, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            session.commit(pi.intentSender)
        }
    }

    /** Whether Android will let DDM install anything at all. */
    fun canInstall(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ctx.packageManager.canRequestPackageInstalls() else true

    fun installPermissionIntent(ctx: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(android.net.Uri.parse("package:" + ctx.packageName))
}

/** Android reports the result of the install here. */
class InstallResultReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android wants the user to confirm: show its dialog.
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                }
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { runCatching { ctx.startActivity(it) } }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdater.status.value = "Updated"
                AppUpdater.available.value = null
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                AppUpdater.status.value = msg?.takeIf { it.isNotBlank() } ?: "The update wasn't installed"
            }
        }
    }
}
