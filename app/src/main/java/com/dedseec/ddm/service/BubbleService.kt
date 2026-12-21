package com.dedseec.ddm.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dedseec.ddm.BuildConfig
import com.dedseec.ddm.ClipboardGrabActivity
import com.dedseec.ddm.R
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.DownloadEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating bubble (full build only). Copy a link in any app, tap the bubble,
 * and DDM opens with the link ready.
 *
 * While anything is downloading it also reports it: the ring fills, the live percentage sits in the
 * middle, and it goes back to the plain mark the moment everything has finished. Paused and stopped
 * downloads get their own look, so a bubble sitting at 40% is never mistaken for one still working.
 */
class BubbleService : Service() {
    private var bubble: BubbleView? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val n = NotificationCompat.Builder(this, Notifications.CH_TOOLS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Floating bubble is on")
            .setContentText("Copy a link, then tap the bubble")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifications.openApp(this))
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifications.ID_BUBBLE, n, type)
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        addBubble()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        val dm = resources.displayMetrics
        // 44dp rather than 56: it sits over other apps all day, so it should take as little of the
        // screen as it can and still be an easy tap target.
        val size = (44 * dm.density).toInt()
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - size - (12 * dm.density).toInt()
            y = dm.heightPixels / 3
        }
        val view = BubbleView(this).apply { elevation = 6 * dm.density }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        view.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    params.x = startX + dx
                    params.y = startY + dy
                    runCatching { wm.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) grab()
                    true
                }
                else -> false
            }
        }
        wm.addView(view, params)
        bubble = view
        watchDownloads()
    }

    /**
     * Follows the download list and keeps the bubble in step with it.
     *
     * Running wins over paused, and paused over stopped, so the bubble shows the most active thing
     * happening. With nothing left running it returns to the resting mark - that is the "back to
     * default once the download completes" part, and it needs no separate finished state because
     * finished simply means nothing is running any more.
     */
    private fun watchDownloads() {
        scope.launch {
            DownloadEngine.tasks.collectLatest { all ->
                val v = bubble ?: return@collectLatest
                val live = all.filter { it.state == TaskState.RUNNING || it.state == TaskState.FETCHING }
                val held = all.filter { it.state == TaskState.PAUSED }
                val failed = all.filter { it.state == TaskState.FAILED }
                when {
                    live.isNotEmpty() -> {
                        v.mode = BubbleView.Mode.WORKING
                        v.count = live.size
                        // Several at once: show how far along they are together, weighted by size when
                        // the sizes are known, so one tiny file can't make the ring look nearly done.
                        val sized = live.filter { it.total > 0 }
                        v.progress = when {
                            sized.size == live.size && sized.isNotEmpty() -> {
                                val total = sized.sumOf { it.total }
                                if (total > 0) sized.sumOf { (it.progress.toDouble() * it.total) }.div(total).toFloat() else -1f
                            }
                            live.all { it.total <= 0 } -> -1f          // no sizes yet: sweep, don't guess
                            else -> live.map { it.progress }.average().toFloat()
                        }
                    }
                    held.isNotEmpty() -> {
                        v.mode = BubbleView.Mode.PAUSED
                        v.count = held.size
                        v.progress = held.maxOf { it.progress }
                    }
                    failed.isNotEmpty() -> {
                        v.mode = BubbleView.Mode.STOPPED
                        v.count = failed.size
                        v.progress = failed.maxOf { it.progress }
                    }
                    else -> {
                        v.mode = BubbleView.Mode.IDLE
                        v.count = 0
                        v.progress = 0f
                    }
                }
            }
        }
    }

    private fun grab() {
        startActivity(Intent(this, ClipboardGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onDestroy() {
        scope.cancel()
        bubble?.let { v -> runCatching { getSystemService(WindowManager::class.java)?.removeView(v) } }
        bubble = null
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            if (!BuildConfig.HAS_BUBBLE) return
            ContextCompat.startForegroundService(ctx, Intent(ctx, BubbleService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, BubbleService::class.java))
        }
    }
}
