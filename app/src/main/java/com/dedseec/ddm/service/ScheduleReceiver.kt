package com.dedseec.ddm.service

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dedseec.ddm.DdmApp
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.Scheduler

/** Scheduler alarms (not exported). */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? DdmApp ?: return
        when (intent.action) {
            Scheduler.ACTION_START -> DownloadEngine.startScheduled()
            Scheduler.ACTION_STOP -> DownloadEngine.stopScheduled()
        }
        // Re-arm for tomorrow.
        Scheduler.apply(context, app.settings.state.value)
    }
}

/** Re-arms the scheduler after a reboot, an app update or an alarm-permission change. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ok = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        if (!ok) return
        val app = context.applicationContext as? DdmApp ?: return
        Scheduler.apply(context, app.settings.state.value)
        // v3.5: keep catching browser downloads after a restart (only when turned on).
        if (intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) BrowserCatch.startIfEnabled(context)
    }
}
