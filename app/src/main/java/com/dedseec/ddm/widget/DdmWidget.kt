package com.dedseec.ddm.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.dedseec.ddm.ClipboardGrabActivity
import com.dedseec.ddm.MainActivity
import com.dedseec.ddm.R
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.service.ActionReceiver

/** Home-screen widget: live speed and progress, Paste, Stop all, Start all. */
class DdmWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids, DownloadEngine.tasks.value, force = true)
    }

    companion object {
        @Volatile
        private var lastUpdate = 0L
        @Volatile
        private var lastText = ""

        /** Called with every task-list refresh; updates at most every 3 seconds and only if a widget exists. */
        fun update(ctx: Context, list: List<DownloadTask>) {
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 3000) return
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(ctx, DdmWidget::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            lastUpdate = now
            render(ctx, manager, ids, list)
        }

        private fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray, list: List<DownloadTask>, force: Boolean = false) {
            val running = list.filter { it.state == TaskState.RUNNING }
            val active = list.count { it.isActive }
            val speed = running.sumOf { it.speed }
            val total = running.sumOf { it.total }
            val done = running.sumOf { it.downloaded }
            val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
            val line = when {
                active == 0 -> "Nothing downloading"
                running.isEmpty() -> "$active waiting"
                else -> "$active active · ↓ ${Storage.formatSpeed(speed)} · $pct%"
            }
            if (!force && line == lastText) return
            lastText = line
            val views = RemoteViews(ctx.packageName, R.layout.widget_ddm).apply {
                setTextViewText(R.id.widget_status, line)
                setProgressBar(R.id.widget_progress, 100, pct, running.isEmpty() && active > 0)
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(
                        ctx, 21, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                setOnClickPendingIntent(
                    R.id.widget_paste,
                    PendingIntent.getActivity(
                        ctx, 22, Intent(ctx, ClipboardGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                setOnClickPendingIntent(R.id.widget_stop, ActionReceiver.pending(ctx, ActionReceiver.PAUSE_ALL))
                setOnClickPendingIntent(R.id.widget_start, ActionReceiver.pending(ctx, ActionReceiver.RESUME_ALL))
            }
            runCatching { manager.updateAppWidget(ids, views) }
        }
    }
}
