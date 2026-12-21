package com.dedseec.ddm.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.dedseec.ddm.data.AppSettings
import kotlinx.coroutines.delay
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Download booster — Wi-Fi + mobile data together.
 *
 * While the phone is on Wi-Fi, DDM asks Android to also bring up mobile data for DDM only
 * (other apps keep using Wi-Fi). Half of a download's connections are opened over mobile data:
 * their sockets and DNS lookups are bound to the mobile network. The segmented downloader's
 * dynamic splitting then gives more of the file to whichever network is faster.
 *
 * - Only for files that support parts, without a proxy / Tor, and never for Wi-Fi-only downloads.
 * - A daily mobile-data limit (default 1 GB) stops the booster; downloads continue on Wi-Fi.
 * - If mobile data drops or a server refuses it, those connections switch to Wi-Fi by themselves.
 * - Mobile data is released as soon as no boosted download is running.
 */
object DownloadBooster {
    private const val PREFS = "ddm_booster"

    @Volatile
    private var mobile: Network? = null
    @Volatile
    private var mobileClient: Pair<Network, OkHttpClient>? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var users = 0

    /** True while the phone's main connection is Wi-Fi (or Ethernet) without a data cap. */
    fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        // A VPN on top changes routing; boosting around a VPN would leak traffic outside it.
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        return wifi && !vpn && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    // ---------- daily mobile-data limit ----------

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    @Synchronized
    fun usedToday(ctx: Context): Long {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (p.getString("day", "") == today()) p.getLong("bytes", 0) else 0
    }

    @Volatile
    private var pending = 0L

    /** Counts bytes received over mobile data (saved in batches, not on every packet). */
    fun addBytes(ctx: Context, n: Long) {
        val flush = synchronized(this) {
            pending += n
            if (pending >= 1024 * 1024) pending.also { pending = 0 } else 0L
        }
        if (flush > 0) save(ctx, flush)
    }

    @Synchronized
    private fun save(ctx: Context, n: Long) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val day = today()
        val before = if (p.getString("day", "") == day) p.getLong("bytes", 0) else 0
        p.edit().putString("day", day).putLong("bytes", before + n).apply()
    }

    fun flush(ctx: Context) {
        val n = synchronized(this) { pending.also { pending = 0 } }
        if (n > 0) save(ctx, n)
    }

    fun limitReached(ctx: Context, s: AppSettings): Boolean =
        s.boostCapMb > 0 && usedToday(ctx) + pending >= s.boostCapMb * 1024L * 1024L

    // ---------- mobile network ----------

    /** Starts (or joins) a boost session: asks Android for mobile data alongside Wi-Fi. */
    @Synchronized
    fun acquire(ctx: Context) {
        users++
        if (callback != null) return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mobile = network
            }

            override fun onLost(network: Network) {
                if (mobile == network) {
                    mobile = null
                    mobileClient = null
                }
            }

            override fun onUnavailable() {
                mobile = null
            }
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build()
        try {
            cm.requestNetwork(req, cb)
            callback = cb
        } catch (_: Exception) {
            // No permission, no SIM, or the system refused: downloads simply stay on Wi-Fi.
        }
    }

    /** Ends a boost session; mobile data is released when the last boosted download stops. */
    @Synchronized
    fun release(ctx: Context) {
        users = (users - 1).coerceAtLeast(0)
        flush(ctx)
        if (users > 0) return
        val cb = callback ?: return
        callback = null
        mobile = null
        mobileClient = null
        runCatching { ctx.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    /** Waits briefly for mobile data to come up (it usually takes 1–3 s). */
    suspend fun awaitMobile(timeoutMs: Long): Boolean {
        var waited = 0L
        while (mobile == null && waited < timeoutMs) {
            delay(250)
            waited += 250
        }
        return mobile != null
    }

    /** An HTTP client whose connections and DNS go over mobile data, or null if it isn't up. */
    fun mobileClient(base: OkHttpClient): OkHttpClient? {
        val net = mobile ?: return null
        mobileClient?.let { (n, c) -> if (n == net) return c }
        val c = base.newBuilder()
            .socketFactory(net.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = try {
                    net.getAllByName(hostname).toList()
                } catch (e: Exception) {
                    throw UnknownHostException("$hostname (mobile data)")
                }
            })
            // Own pool: a Wi-Fi connection must never be reused for a mobile request or the other way round.
            .connectionPool(ConnectionPool(16, 1, TimeUnit.MINUTES))
            .build()
        mobileClient = net to c
        return c
    }

    fun isMobileUp() = mobile != null

    /** Whether a download may be boosted right now. */
    fun allowed(ctx: Context, s: AppSettings, wifiOnlyTask: Boolean, total: Long, ranged: Boolean): Boolean =
        s.boostEnabled && !s.wifiOnly && !wifiOnlyTask && s.effectiveProxy == null && ranged &&
            total >= 8L * 1024 * 1024 && onWifi(ctx) && !limitReached(ctx, s)

    /** The link given to the downloader for one download. */
    fun link(ctx: Context, base: OkHttpClient, settings: () -> AppSettings): BoostLink = object : BoostLink {
        override fun client(): OkHttpClient? {
            val s = settings()
            // Re-checked on every request: Wi-Fi lost, booster switched off or limit reached → main network only.
            if (!s.boostEnabled || limitReached(ctx, s) || !onWifi(ctx)) return null
            return mobileClient(base)
        }

        override fun onBytes(n: Long) = addBytes(ctx, n)
    }
}
