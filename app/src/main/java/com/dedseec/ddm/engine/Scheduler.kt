package com.dedseec.ddm.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.service.ScheduleReceiver
import java.util.Calendar

/**
 * Download scheduler: starts scheduled downloads at a set time every day and optionally stops
 * them later. Exact alarms (when allowed) can start the background service even when the app is closed.
 */
object Scheduler {
    const val ACTION_START = "com.dedseec.ddm.SCHEDULE_START"
    const val ACTION_STOP = "com.dedseec.ddm.SCHEDULE_STOP"

    private fun pending(ctx: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, action.hashCode(),
        Intent(ctx, ScheduleReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun canExact(ctx: Context): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    fun apply(ctx: Context, s: AppSettings) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pending(ctx, ACTION_START))
        am.cancel(pending(ctx, ACTION_STOP))
        if (!s.scheduleEnabled) return
        arm(ctx, am, ACTION_START, s.scheduleStartMin)
        if (s.scheduleStopMin >= 0) arm(ctx, am, ACTION_STOP, s.scheduleStopMin)
    }

    private fun nextTime(minOfDay: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, minOfDay / 60)
        c.set(Calendar.MINUTE, minOfDay % 60)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis() + 5_000) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    private fun arm(ctx: Context, am: AlarmManager, action: String, minOfDay: Int) {
        val at = nextTime(minOfDay)
        val pi = pending(ctx, action)
        try {
            if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun format(minOfDay: Int): String = if (minOfDay < 0) "Off" else "%02d:%02d".format(minOfDay / 60, minOfDay % 60)
}
