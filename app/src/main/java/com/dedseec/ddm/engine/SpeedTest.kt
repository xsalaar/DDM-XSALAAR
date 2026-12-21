package com.dedseec.ddm.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.atomic.AtomicLong

data class SpeedResult(val connections: Int, val mbps: Double)

/**
 * Measures download speed with 1, 4, 8, 16 and 32 connections (a few seconds each) and suggests
 * the best number of connections for this network. Uses DDM's proxy / Tor settings.
 */
object SpeedTest {
    private const val URL = "https://speed.cloudflare.com/__down?bytes=100000000"
    private const val SECONDS_PER_LEVEL = 3.0
    val levels = listOf(1, 4, 8, 16, 32)

    suspend fun run(onResult: (SpeedResult) -> Unit): List<SpeedResult> = withContext(Dispatchers.IO) {
        val client = DownloadEngine.client()
        val results = mutableListOf<SpeedResult>()
        for (n in levels) {
            val bytes = AtomicLong(0)
            val start = System.nanoTime()
            val deadline = start + (SECONDS_PER_LEVEL * 1e9).toLong()
            coroutineScope {
                (1..n).map {
                    async {
                        try {
                            client.newCall(Request.Builder().url(URL).header("User-Agent", HttpDownloader.UA).build()).execute().use { r ->
                                val input = r.body?.byteStream() ?: return@use
                                val buf = ByteArray(64 * 1024)
                                while (System.nanoTime() < deadline) {
                                    currentCoroutineContext().ensureActive()
                                    val k = input.read(buf)
                                    if (k < 0) break
                                    bytes.addAndGet(k.toLong())
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                }.awaitAll()
            }
            val secs = (System.nanoTime() - start) / 1e9
            val r = SpeedResult(n, bytes.get() * 8 / 1_000_000.0 / secs.coerceAtLeast(0.5))
            results += r
            onResult(r)
        }
        results
    }

    /** Fewest connections that reach at least 95% of the best speed. */
    fun recommend(results: List<SpeedResult>): Int {
        val best = results.maxOfOrNull { it.mbps } ?: return 16
        if (best <= 0) return 16
        return results.filter { it.mbps >= best * 0.95 }.minOf { it.connections }.coerceAtLeast(4)
    }
}
