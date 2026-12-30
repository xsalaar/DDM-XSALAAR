package com.dedseec.ddm.ui

import android.app.Activity
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dedseec.ddm.R
import com.dedseec.ddm.service.BrowserCatch
import com.dedseec.ddm.service.Notifications

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Brightness used while waiting: low enough to save battery, high enough to see it's still working. */
private const val DIM_LEVEL = 0.12f

/** How long the screen stays at normal brightness before dimming. */
private const val DIM_AFTER_MS = 8_000L

/**
 * While the video engine is looking for formats, the screen must not switch off (Android would pause
 * the app's work and the user would come back to a dead popup), but there's no reason for it to burn
 * at full brightness either. So: kept on, and dimmed after a few seconds. Everything is put back the
 * moment the search ends or the screen goes away.
 */
@Composable
fun KeepScreenDimmedWhile(active: Boolean) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity, active) {
        if (!active) {
            onDispose { }
        } else {
            val w = activity.window
            val before = w.attributes.screenBrightness
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val main = Handler(Looper.getMainLooper())
            val dim = Runnable {
                if (!activity.isFinishing) w.attributes = w.attributes.apply { screenBrightness = DIM_LEVEL }
            }
            main.postDelayed(dim, DIM_AFTER_MS)
            onDispose {
                main.removeCallbacks(dim)
                w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                w.attributes = w.attributes.apply { screenBrightness = before }
            }
        }
    }
}

/**
 * When a search finishes while the user has gone to another app, bring DDM back so the formats are
 * in front of them, the way the popup first appeared. With "Display over other apps" the screen comes
 * straight back; a notification is always posted as well (some phones block the first silently) and
 * is removed as soon as DDM is on screen again.
 */
@Composable
fun ResurfaceWhenReady(loading: Boolean, title: String) {
    val activity = LocalContext.current.findActivity() ?: return
    var wasLoading by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (wasLoading && !loading) Resurface.bringBack(activity, title)
        wasLoading = loading
    }
    DisposableEffect(activity) {
        val owner = activity as? ComponentActivity
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) Resurface.clear(activity) }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }
}

object Resurface {
    private const val NOTIF_ID = 9050

    fun bringBack(activity: Activity, title: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        val resumed = (activity as? ComponentActivity)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true
        if (resumed) return // already looking at it
        if (Settings.canDrawOverlays(activity)) {
            runCatching { activity.getSystemService(ActivityManager::class.java)?.moveTaskToFront(activity.taskId, 0) }
        }
        if (!Notifications.canPost(activity)) return
        BrowserCatch.createChannel(activity)
        val back = Intent(activity, activity.javaClass)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        val pi = PendingIntent.getActivity(
            activity, NOTIF_ID, back, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(activity, BrowserCatch.CH_CATCH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText("Tap to choose and start the download")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
            .build()
        runCatching { NotificationManagerCompat.from(activity).notify(NOTIF_ID, n) }
    }

    fun clear(ctx: Context) {
        runCatching { NotificationManagerCompat.from(ctx).cancel(NOTIF_ID) }
    }
}
