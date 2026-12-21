package com.dedseec.ddm.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.DownloadEngine

/** Handles the buttons in DDM's notifications. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID)
        when (intent.action) {
            PAUSE_ALL -> DownloadEngine.pauseAll()
            RESUME_ALL -> DownloadEngine.resumeAll()
            PAUSE -> id?.let { DownloadEngine.pause(it) }
            RESUME -> id?.let { DownloadEngine.resume(it) }
            CANCEL -> id?.let {
                val t = DownloadEngine.find(it)
                if (t != null && t.state != TaskState.DONE) DownloadEngine.remove(it, deleteFile = true)
                NotificationManagerCompat.from(context).cancel(Notifier.idFor(it))
            }
        }
    }

    companion object {
        const val PAUSE_ALL = "com.dedseec.ddm.PAUSE_ALL"
        const val RESUME_ALL = "com.dedseec.ddm.RESUME_ALL"
        const val PAUSE = "com.dedseec.ddm.PAUSE"
        const val RESUME = "com.dedseec.ddm.RESUME"
        const val CANCEL = "com.dedseec.ddm.CANCEL"
        const val EXTRA_ID = "id"

        fun pending(ctx: Context, action: String, id: String? = null): PendingIntent = PendingIntent.getBroadcast(
            ctx, (action + (id ?: "")).hashCode(),
            Intent(ctx, ActionReceiver::class.java).setAction(action).apply { if (id != null) putExtra(EXTRA_ID, id) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
