package com.dedseec.ddm.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.data.DownloadTask

/**
 * Per-download conditions: Wi-Fi only, charging only, pause below a battery level,
 * and slow down when the phone is hot. A download that can't run waits in the queue
 * (with the reason shown) and continues by itself, from where it stopped, once the
 * condition is met again.
 */
object Conditions {

    data class Spec(
        val wifiOnly: Boolean = false,
        val chargingOnly: Boolean = false,
        val minBattery: Int = 0,
        val coolDown: Boolean = false,
    )

    data class Device(
        val online: Boolean,
        val unmetered: Boolean,
        val charging: Boolean,
        val battery: Int,
        /** PowerManager.THERMAL_STATUS_* (0 = none … 6 = shutdown). */
        val thermal: Int,
    )

    /** Defaults for a new download, from Settings. */
    fun defaults(s: AppSettings) = Spec(
        wifiOnly = false,
        chargingOnly = s.condCharging,
        minBattery = s.condMinBattery,
        coolDown = s.condCoolDown,
    )

    fun read(ctx: Context): Device {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        val bm = ctx.getSystemService(BatteryManager::class.java)
        // Sticky broadcast: no receiver is registered, it just returns the last battery state.
        val sticky = runCatching { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val plugged = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val charging = plugged || bm?.isCharging == true
        val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: run {
            val l = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val sc = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (l >= 0 && sc > 0) l * 100 / sc else 100
        }
        val thermal = runCatching { ctx.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0 }.getOrDefault(0)
        return Device(online, unmetered, charging, level, thermal)
    }

    /** Why this download can't run right now, or null if it can. */
    fun blockReason(t: DownloadTask, d: Device): String? = when {
        !d.online -> "Waiting for network"
        t.wifiOnly && !d.unmetered -> "Waiting for Wi-Fi"
        t.chargingOnly && !d.charging -> "Waiting for charger"
        t.minBattery > 0 && !d.charging && d.battery < t.minBattery -> "Battery below ${t.minBattery}%"
        else -> null
    }

    /**
     * Speed cap in bytes/s for a download with "cool down" on, or 0 for no cap.
     * Moderate heat: 2 MB/s. Severe or worse: 512 KB/s.
     */
    fun coolCap(t: DownloadTask, d: Device): Long = when {
        !t.coolDown -> 0
        d.thermal >= PowerManager.THERMAL_STATUS_SEVERE -> 512L * 1024
        d.thermal >= PowerManager.THERMAL_STATUS_MODERATE -> 2L * 1024 * 1024
        else -> 0
    }

    fun isHot(d: Device) = d.thermal >= PowerManager.THERMAL_STATUS_MODERATE

    /** Short label for the details sheet and popup. */
    fun describe(t: DownloadTask): String {
        val parts = listOfNotNull(
            "Wi-Fi only".takeIf { t.wifiOnly },
            "Charging only".takeIf { t.chargingOnly },
            "Pause below ${t.minBattery}% battery".takeIf { t.minBattery > 0 },
            "Cool down when hot".takeIf { t.coolDown },
        )
        return if (parts.isEmpty()) "None" else parts.joinToString(" · ")
    }
}
