package com.dedseec.ddm.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DayUsage(val day: String, val wifi: Long, val mobile: Long) {
    val total get() = wifi + mobile
}

data class UsageSnapshot(val days: List<DayUsage>, val sites: List<Pair<String, Long>>, val wifiTotal: Long, val mobileTotal: Long)

/** Data used by DDM: per day (Wi-Fi / mobile) and per website. Stored only on the phone. */
object Stats {
    private const val PREFS = "ddm_stats"
    private val wifiDay = HashMap<String, Long>()
    private val mobileDay = HashMap<String, Long>()
    private val sites = HashMap<String, Long>()
    private val lock = Any()
    @Volatile
    private var dirty = false
    private val _snapshot = MutableStateFlow(UsageSnapshot(emptyList(), emptyList(), 0, 0))
    val snapshot: StateFlow<UsageSnapshot> = _snapshot.asStateFlow()

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun add(host: String, bytes: Long, wifi: Boolean) {
        if (bytes <= 0) return
        val key = host.take(80)
        synchronized(lock) {
            val d = today()
            val map = if (wifi) wifiDay else mobileDay
            map[d] = (map[d] ?: 0L) + bytes
            sites[key] = (sites[key] ?: 0L) + bytes
            dirty = true
        }
    }

    fun load(ctx: Context) {
        val text = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("data", null) ?: return refresh()
        runCatching {
            val o = JSONObject(text)
            synchronized(lock) {
                readMap(o.optJSONObject("w"), wifiDay)
                readMap(o.optJSONObject("m"), mobileDay)
                readMap(o.optJSONObject("s"), sites)
            }
        }
        refresh()
    }

    private fun readMap(o: JSONObject?, into: HashMap<String, Long>) {
        if (o == null) return
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            into[k] = o.optLong(k, 0)
        }
    }

    fun flush(ctx: Context) {
        if (!dirty) return
        val json = synchronized(lock) {
            dirty = false
            // Keep 90 days and the 200 busiest sites.
            val keepDays = (wifiDay.keys + mobileDay.keys).sortedDescending().take(90).toSet()
            wifiDay.keys.retainAll(keepDays)
            mobileDay.keys.retainAll(keepDays)
            if (sites.size > 200) {
                val keep = sites.entries.sortedByDescending { it.value }.take(200).map { it.key }.toSet()
                sites.keys.retainAll(keep)
            }
            JSONObject().put("w", JSONObject(wifiDay as Map<*, *>)).put("m", JSONObject(mobileDay as Map<*, *>))
                .put("s", JSONObject(sites as Map<*, *>)).toString()
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("data", json).apply()
        refresh()
    }

    fun refresh() {
        synchronized(lock) {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val days = (6 downTo 0).map { back ->
                val d = fmt.format(Date(System.currentTimeMillis() - back * 86_400_000L))
                DayUsage(d, wifiDay[d] ?: 0, mobileDay[d] ?: 0)
            }
            _snapshot.value = UsageSnapshot(
                days = days,
                sites = sites.entries.sortedByDescending { it.value }.take(10).map { it.key to it.value },
                wifiTotal = wifiDay.values.sum(),
                mobileTotal = mobileDay.values.sum(),
            )
        }
    }

    fun reset(ctx: Context) {
        synchronized(lock) {
            wifiDay.clear(); mobileDay.clear(); sites.clear()
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        refresh()
    }
}
