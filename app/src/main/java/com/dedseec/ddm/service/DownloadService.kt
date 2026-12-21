package com.dedseec.ddm.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dedseec.ddm.R
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.engine.Tools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps downloads running after the app is closed or swiped away.
 * Stops itself as soon as nothing is downloading.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        goForeground(build(DownloadEngine.tasks.value))
        scope.launch {
            combine(DownloadEngine.tasks, Tools.busy) { l, b -> l to b }.sample(1000).collect { (list, busy) ->
                // Stay alive while a failed download waits for its automatic retry.
                val retrying = list.any { it.state == TaskState.FAILED && it.error?.endsWith("retrying automatically") == true }
                if (list.none { it.isActive } && !busy && !retrying) {
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    if (Notifications.canPost(this@DownloadService)) {
                        try {
                            NotificationManagerCompat.from(this@DownloadService).notify(Notifications.ID_SERVICE, build(list))
                        } catch (_: SecurityException) {
                        }
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(build(DownloadEngine.tasks.value))
        return START_NOT_STICKY
    }

    /** Android 15+ limits data-sync services to 6 hours a day. Pause cleanly when that happens. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadEngine.pauseAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun goForeground(n: Notification) {
        ServiceCompat.startForeground(this, Notifications.ID_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun build(list: List<DownloadTask>): Notification {
        val active = list.filter { it.isActive }
        val running = active.filter { it.state == TaskState.RUNNING }
        val speed = running.sumOf { it.speed }
        val total = running.sumOf { it.total }
        val done = running.sumOf { it.downloaded }
        val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
        val title = when {
            active.isEmpty() && Tools.busy.value -> "Compressing…"
            active.isEmpty() -> "DDM"
            else -> "DDM · ${active.size} active"
        }
        val text = if (running.isEmpty()) "Waiting…" else "↓ ${Storage.formatSpeed(speed)} · $pct% overall"
        return NotificationCompat.Builder(this, Notifications.CH_ACTIVE)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, pct, running.isEmpty() || total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(Notifications.openApp(this))
            .addAction(0, "Stop all", ActionReceiver.pending(this, ActionReceiver.PAUSE_ALL))
            .setGroup(Notifier.GROUP)
            .setGroupSummary(true)
            .setColor(0xFFC6F432.toInt())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
        }
    }
}
