package com.dedseec.ddm.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dedseec.ddm.MainActivity
import com.dedseec.ddm.R
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * One notification per download, like IDM: live progress, speed, size and time left,
 * with Stop / Start / Cancel buttons, then a Completed or Failed notification at the end.
 */
object Notifier {
    const val GROUP = "ddm_downloads"
    private const val ACCENT = 0xFFC6F432.toInt()
    private val lastState = HashMap<String, TaskState>()

    @OptIn(FlowPreview::class)
    fun attach(ctx: Context, scope: CoroutineScope, tasks: StateFlow<List<DownloadTask>>) {
        scope.launch {
            tasks.sample(1500).collect { list -> render(ctx, list) }
        }
    }

    fun idFor(taskId: String) = 5000 + (taskId.hashCode() and 0x0FFFFFFF)

    @Volatile
    private var wasBusy = false

    private fun render(ctx: Context, list: List<DownloadTask>) {
        com.dedseec.ddm.widget.DdmWidget.update(ctx, list)
        // "When all downloads finish" action.
        val busy = list.any { it.isActive && it.state != TaskState.SEEDING }
        if (wasBusy && !busy && list.any { it.state == TaskState.DONE }) {
            Notifications.queueDone(ctx, com.dedseec.ddm.engine.DownloadEngine.settingsNow.queueDoneAction)
        }
        wasBusy = busy
        if (!Notifications.canPost(ctx)) return
        val nm = NotificationManagerCompat.from(ctx)
        val present = list.map { it.id }.toSet()
        synchronized(lastState) {
            // Removed downloads: clear their notification.
            lastState.keys.filter { it !in present }.forEach {
                nm.cancel(idFor(it))
                lastState.remove(it)
            }
            for (t in list) {
                val prev = lastState[t.id]
                lastState[t.id] = t.state
                when (t.state) {
                    TaskState.RUNNING, TaskState.FETCHING, TaskState.QUEUED, TaskState.SEEDING -> {
                        if (t.state == TaskState.SEEDING && prev == TaskState.RUNNING) Sounds.play(ctx, Sounds.Event.COMPLETE)
                        post(ctx, idFor(t.id), progress(ctx, t))
                    }
                    TaskState.PAUSED -> if (prev != TaskState.PAUSED && prev != null) post(ctx, idFor(t.id), paused(ctx, t))
                    TaskState.DONE -> if (prev != null && prev != TaskState.DONE) {
                        post(ctx, idFor(t.id), finished(ctx, t))
                        Sounds.play(ctx, Sounds.Event.COMPLETE)
                    }
                    TaskState.FAILED -> if (prev != null && prev != TaskState.FAILED) {
                        post(ctx, idFor(t.id), failed(ctx, t))
                        // Auto-retries stay quiet; only a real failure plays the sound.
                        if (t.error?.endsWith("retrying automatically") != true) Sounds.play(ctx, Sounds.Event.FAILED)
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
        }
    }

    /** Activity intents (Android 12+ blocks opening screens from notification broadcasts). */
    private fun activityIntent(ctx: Context, t: DownloadTask, action: String): PendingIntent = PendingIntent.getActivity(
        ctx, (action + t.id).hashCode(),
        Intent(ctx, MainActivity::class.java)
            .setAction(action)
            .putExtra(MainActivity.EXTRA_TASK, t.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openTask(ctx: Context, t: DownloadTask) = activityIntent(ctx, t, MainActivity.ACTION_SHOW_TASK)

    private fun base(ctx: Context, t: DownloadTask, channel: String) =
        NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(ACCENT)
            .setContentTitle(t.title)
            .setContentIntent(openTask(ctx, t))
            .setGroup(GROUP)
            .setSubText(
                when {
                    t.toVault -> "Private"
                    t.kind == TaskKind.TORRENT -> "Torrent"
                    else -> Storage.categoryFor(t.fileName ?: t.title)
                }
            )
            // Private downloads: nothing about the file on the lock screen.
            .setVisibility(if (t.toVault) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)

    private fun progress(ctx: Context, t: DownloadTask): Notification {
        val pct = (t.progress * 100).toInt().coerceIn(0, 100)
        val line = when (t.state) {
            TaskState.QUEUED -> t.waitReason ?: "Waiting in queue"
            TaskState.FETCHING -> "Connecting…"
            TaskState.SEEDING -> "Seeding · ↑ ${Storage.formatSpeed(t.uploadSpeed)}"
            else -> buildString {
                append("$pct% · ↓ ${Storage.formatSpeed(t.speed)}")
                if (t.etaSec > 0) append(" · ${Storage.formatEta(t.etaSec)} left")
            }
        }
        val detail = buildString {
            append(line)
            if (t.total > 0) append("\n${Storage.formatBytes(t.downloaded)} of ${Storage.formatBytes(t.total)}")
            if (t.connections > 0 && t.kind != TaskKind.TORRENT) append(" · ${t.connections} connections")
            if (t.boostConns > 0) append(" (${t.boostConns} on mobile data)")
            if (t.kind == TaskKind.TORRENT && t.state != TaskState.SEEDING) append(" · ${t.seeds} seeds · ${t.peers} peers")
        }
        val b = base(ctx, t, Notifications.CH_ACTIVE)
            .setContentText(line)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setProgress(100, pct, t.state != TaskState.RUNNING || t.total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, "Stop", ActionReceiver.pending(ctx, ActionReceiver.PAUSE, t.id))
            .addAction(0, "Cancel", ActionReceiver.pending(ctx, ActionReceiver.CANCEL, t.id))
        return b.build()
    }

    private fun paused(ctx: Context, t: DownloadTask): Notification =
        base(ctx, t, Notifications.CH_ACTIVE)
            .setContentText("Stopped · ${(t.progress * 100).toInt()}%" + if (t.total > 0) " of ${Storage.formatBytes(t.total)}" else "")
            .setProgress(100, (t.progress * 100).toInt(), false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, "Start", ActionReceiver.pending(ctx, ActionReceiver.RESUME, t.id))
            .addAction(0, "Cancel", ActionReceiver.pending(ctx, ActionReceiver.CANCEL, t.id))
            .build()

    private fun finished(ctx: Context, t: DownloadTask): Notification =
        if (t.toVault) base(ctx, t, Notifications.CH_DONE)
            .setContentText("Saved to your private vault")
            .setSilent(Sounds.enabled(ctx))
            .setAutoCancel(true)
            .build()
        else base(ctx, t, Notifications.CH_DONE)
            .setContentText("Download complete" + if (t.total > 0) " · ${Storage.formatBytes(t.total)}" else "")
            .setSilent(Sounds.enabled(ctx))
            .setAutoCancel(true)
            .addAction(0, "Open", activityIntent(ctx, t, MainActivity.ACTION_OPEN_FILE))
            .addAction(0, "Share", activityIntent(ctx, t, MainActivity.ACTION_SHARE_FILE))
            .build()

    private fun failed(ctx: Context, t: DownloadTask): Notification =
        base(ctx, t, Notifications.CH_DONE)
            .setContentText("Failed · ${t.error ?: "tap to see why"}")
            .setSilent(Sounds.enabled(ctx))
            .setStyle(NotificationCompat.BigTextStyle().bigText("Failed · ${t.error ?: ""}"))
            .setAutoCancel(true)
            .addAction(0, "Retry", ActionReceiver.pending(ctx, ActionReceiver.RESUME, t.id))
            .build()
}
