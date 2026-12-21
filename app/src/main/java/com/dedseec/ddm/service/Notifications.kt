package com.dedseec.ddm.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dedseec.ddm.ClipboardGrabActivity
import com.dedseec.ddm.MainActivity
import com.dedseec.ddm.R

object Notifications {
    const val CH_ACTIVE = "active"
    const val CH_DONE = "done"
    const val CH_TOOLS = "tools"
    const val ID_SERVICE = 1001
    const val ID_SHORTCUT = 1002
    const val ID_BUBBLE = 1003

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_ACTIVE, "Active downloads", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CH_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CH_TOOLS, "Quick paste", NotificationManager.IMPORTANCE_MIN),
            )
        )
    }

    fun canPost(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 1,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun grabClipboard(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 7,
        Intent(ctx, ClipboardGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: Int, n: android.app.Notification) {
        if (!canPost(ctx)) return
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
        }
    }

    fun showShortcut(ctx: Context) {
        val n = NotificationCompat.Builder(ctx, CH_TOOLS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("DDM is ready")
            .setContentText("Copy a link, then tap Paste & download")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(ctx))
            .addAction(0, "Paste & download", grabClipboard(ctx))
            .build()
        post(ctx, ID_SHORTCUT, n)
    }

    fun hideShortcut(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_SHORTCUT)

    const val ID_QUEUE_DONE = 1004

    /**
     * All downloads finished. Android doesn't let apps switch Wi-Fi or mobile data off by themselves,
     * so "Offer to turn off internet" posts a button that opens the system Internet panel.
     */
    fun queueDone(ctx: Context, action: com.dedseec.ddm.data.QueueDoneAction) {
        if (action == com.dedseec.ddm.data.QueueDoneAction.NOTHING) return
        val channel = if (action == com.dedseec.ddm.data.QueueDoneAction.NOTIFY_SOUND) CH_DONE else CH_ACTIVE
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(0xFFC6F432.toInt())
            .setContentTitle("All downloads finished")
            .setContentText("Everything in your queue is done.")
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
        // DDM plays its own "all done" sound instead of the system one.
        b.setSilent(true)
        if (action == com.dedseec.ddm.data.QueueDoneAction.NOTIFY_SOUND) Sounds.play(ctx, Sounds.Event.ALL_DONE, force = true)
        else Sounds.play(ctx, Sounds.Event.ALL_DONE)
        if (action == com.dedseec.ddm.data.QueueDoneAction.NETWORK_PANEL && Build.VERSION.SDK_INT >= 29) {
            val panel = PendingIntent.getActivity(
                ctx, 11,
                Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(0, "Turn off internet", panel)
        }
        post(ctx, ID_QUEUE_DONE, b.build())
    }

}
