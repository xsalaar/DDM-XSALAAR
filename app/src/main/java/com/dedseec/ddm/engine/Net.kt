package com.dedseec.ddm.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.dedseec.ddm.data.ProxyConfig
import com.dedseec.ddm.data.ProxyMode
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Builds the HTTP client used for every download.
 * - HTTP/1.1 only, so each part gets its own TCP connection (that's what makes
 *   multi-part downloads faster, like IDM; HTTP/2 would squeeze them into one).
 * - Routes through the user's HTTP / SOCKS5 proxy or Tor (Orbot) when set.
 */
object Net {
    const val ORBOT_PACKAGE = "org.torproject.android"

    @Volatile
    private var cached: Pair<ProxyConfig?, OkHttpClient>? = null

    fun client(proxy: ProxyConfig?): OkHttpClient {
        cached?.let { (p, c) -> if (p == proxy) return c }
        synchronized(this) {
            cached?.let { (p, c) -> if (p == proxy) return c }
            val b = OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectionPool(ConnectionPool(64, 2, TimeUnit.MINUTES))
                .connectTimeout(25, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
            if (proxy != null) {
                val type = if (proxy.mode == ProxyMode.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS
                // Unresolved address: host names are resolved by the proxy (no DNS leaks over Tor).
                b.proxy(Proxy(type, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
                if (proxy.user.isNotBlank()) {
                    if (proxy.mode == ProxyMode.HTTP) {
                        val cred = Credentials.basic(proxy.user, proxy.pass)
                        b.proxyAuthenticator { _, response ->
                            if (response.request.header("Proxy-Authorization") != null) null
                            else response.request.newBuilder().header("Proxy-Authorization", cred).build()
                        }
                    } else {
                        setSocksAuth(proxy)
                    }
                }
            }
            val c = b.build()
            cached = proxy to c
            return c
        }
    }

    private fun setSocksAuth(p: ProxyConfig) {
        Authenticator.setDefault(object : Authenticator() {
            // Only ever answers the SOCKS proxy's own login request — never a website's password prompt.
            override fun getPasswordAuthentication(): PasswordAuthentication? =
                if ((requestingHost == p.host || requestingHost == null) &&
                    requestingProtocol?.startsWith("SOCKS", ignoreCase = true) == true
                ) PasswordAuthentication(p.user, p.pass.toCharArray()) else null
        })
    }

    fun isOrbotInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(ORBOT_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Asks Orbot to start Tor in the background. */
    fun requestTorStart(ctx: Context) {
        val i = Intent("org.torproject.android.intent.action.START")
            .setPackage(ORBOT_PACKAGE)
            .putExtra("org.torproject.android.intent.extra.PACKAGE_NAME", ctx.packageName)
        runCatching { ctx.sendBroadcast(i) }
    }

    /** Quick check that the proxy / Tor port is reachable. */
    fun isProxyReachable(p: ProxyConfig): Boolean = try {
        java.net.Socket().use { s ->
            s.connect(java.net.InetSocketAddress(p.host, p.port), 3000)
            true
        }
    } catch (e: Exception) {
        false
    }

    /** Is there a usable connection at all? */
    fun isOnline(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Would a big background download cost the user money? Mobile data and a metered hotspot both
     * count; so does a connection the system has flagged as metered even when it looks like Wi-Fi.
     */
    fun isMetered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return true) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /**
     * What a server says it would send, without downloading it.
     *
     * A HEAD first, because it costs nothing; some CDNs refuse HEAD, so it falls back to asking for
     * the first byte, which every one of them answers. Short timeouts throughout: this runs while a
     * page is loading and must never hold anything up.
     */
    fun contentTypeOf(url: String, headers: Map<String, String>): String? {
        val c = OkHttpClient.Builder()
            .callTimeout(6, TimeUnit.SECONDS)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        fun ask(head: Boolean): String? {
            val b = okhttp3.Request.Builder().url(url)
            headers.forEach { (k, v) -> b.header(k, v) }
            if (head) b.head() else b.header("Range", "bytes=0-0")
            return runCatching {
                c.newCall(b.build()).execute().use { r ->
                    if (!r.isSuccessful && r.code != 206) null else r.header("Content-Type")
                }
            }.getOrNull()
        }
        return ask(head = true) ?: ask(head = false)
    }

    /** A plain client with no proxy, for DDM's own small requests (update checks, probes). */
    fun plainClient(): OkHttpClient = OkHttpClient.Builder()
        .callTimeout(60, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}
