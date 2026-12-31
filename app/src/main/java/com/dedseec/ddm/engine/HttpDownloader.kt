package com.dedseec.ddm.engine

import com.dedseec.ddm.data.Segment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Speed limiter (token bucket). bytesPerSec <= 0 means unlimited.
 * A per-download limiter can have a [parent] (the global limit): both are respected.
 */
class RateLimiter(initial: Long, private val parent: RateLimiter? = null) {
    @Volatile
    var bytesPerSec: Long = initial
    private var tokens = 0.0
    private var last = System.nanoTime()

    fun acquire(n: Int) {
        acquireOwn(n)
        parent?.acquire(n)
    }

    private fun acquireOwn(n: Int) {
        while (true) {
            val rate = bytesPerSec
            if (rate <= 0) return
            val waitMs = synchronized(this) {
                val now = System.nanoTime()
                val cap = maxOf(rate.toDouble(), n.toDouble())
                tokens = minOf(cap, tokens + (now - last) / 1e9 * rate)
                last = now
                if (tokens >= n) {
                    tokens -= n
                    0L
                } else {
                    (((n - tokens) / rate) * 1000).toLong().coerceAtLeast(1)
                }
            }
            if (waitMs == 0L) return
            Thread.sleep(waitMs)
        }
    }
}

/** The link stopped working (expired, forbidden or gone). The user can paste a fresh one. */
class LinkExpiredException(code: Int) :
    IOException("The link has expired or was refused (HTTP $code). Use \"Refresh link\" to continue.")

/** The file on the server changed since the download started (new ETag / date): it must start again. */
class FileChangedException : IOException("The file on the server has changed since this download started")

data class Probe(
    val total: Long,
    val ranged: Boolean,
    val name: String,
    val finalUrl: String,
    val mime: String?,
    val etag: String? = null,
    val lastModified: String? = null,
) {
    /** Validator for If-Range: a strong ETag, else Last-Modified. Weak ETags (W/…) aren't allowed in If-Range. */
    val ifRange: String?
        get() = etag?.takeIf { !it.startsWith("W/") } ?: lastModified
}

/**
 * IDM-style downloader:
 * - splits the file into parts fetched over separate connections,
 * - when a connection finishes early it takes over half of the biggest remaining part
 *   (dynamic splitting), so every connection stays busy until the very end,
 * - remembers each part's position so a download resumes where it stopped,
 *   even after the app or phone restarts,
 * - retries dropped connections and respects the speed limit.
 */
/**
 * Download booster: a second network (mobile data while on Wi-Fi). [client] returns null when it isn't
 * available (or the daily limit is used up); [onBytes] counts what went over it.
 */
interface BoostLink {
    fun client(): OkHttpClient?
    fun onBytes(n: Long)
}

class HttpDownloader(
    private val client: OkHttpClient,
    private val limiter: RateLimiter,
    /** Wi-Fi + mobile data together: when set, every second connection goes over mobile data. */
    private val boost: BoostLink? = null,
) {
    /** Connections currently open over the booster network, and bytes received over it. */
    val boostOpen = AtomicInteger(0)
    val boostBytes = AtomicLong(0)

    companion object {
        const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        /** Settings > User agent, or DDM's own when that is Automatic. */
        val UA: String
            get() = runCatching { DownloadEngine.settingsNow.effectiveUserAgent }.getOrNull() ?: DEFAULT_UA
        private const val BUF = 64 * 1024
        private const val MIN_SPLIT = 1024L * 1024
        private const val MAX_RETRIES = 8
    }

    private class Part(val start: Long, @Volatile var end: Long, @Volatile var pos: Long) {
        @Volatile
        var taken = false
        val remaining: Long get() = (end - pos + 1).coerceAtLeast(0)
        fun snapshot() = Segment(start, end, pos)
    }

    private fun request(url: String, headers: Map<String, String>, range: String?): Request {
        val b = Request.Builder().url(url).header("User-Agent", headers["User-Agent"] ?: UA)
        headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true) && v.isNotBlank() && !v.contains('\n') && !v.contains('\r')) b.header(k, v)
        }
        if (range != null) b.header("Range", range)
        return b.build()
    }

    private fun checkGone(r: Response) {
        if (r.code == 401 || r.code == 403 || r.code == 404 || r.code == 410) throw LinkExpiredException(r.code)
        if (!r.isSuccessful) throw IOException("Server replied ${r.code}")
    }

    /** Asks the server for size, name and whether it supports parts. */
    suspend fun probe(url: String, headers: Map<String, String>, suggestedName: String?): Probe = withContext(Dispatchers.IO) {
        client.newCall(request(url, headers, "bytes=0-0")).execute().use { r ->
            checkGone(r)
            val finalUrl = r.request.url.toString()
            val mime = r.header("Content-Type")?.substringBefore(';')?.trim()
            val name = if (!suggestedName.isNullOrBlank()) suggestedName
            else Storage.fileNameFrom(r.header("Content-Disposition"), finalUrl, mime)
            val etag = r.header("ETag")?.trim()?.takeIf { it.length in 1..200 && !it.contains('\n') && !it.contains('\r') }
            val lastMod = r.header("Last-Modified")?.trim()?.takeIf { it.length in 1..100 && !it.contains('\n') && !it.contains('\r') }
            if (r.code == 206) {
                val total = r.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                Probe(total, total > 0, name, finalUrl, mime, etag, lastMod)
            } else {
                Probe(r.body?.contentLength() ?: -1L, false, name, finalUrl, mime, etag, lastMod)
            }
        }
    }

    /**
     * Downloads into [part]. [initial] holds saved parts from a previous run (empty = fresh start).
     * [onProgress] gets (bytes done, speed, open connections, part snapshot) about once a second.
     * [ifRange] (ETag / Last-Modified) makes the server refuse to mix parts of two different versions
     * of the file: if it changed, [FileChangedException] is thrown so the download can start over.
     *
     * Safety of resume: a part position is only reported after its bytes were written AND flushed to
     * storage (fsync), so a saved position never points past data that is really on disk — even if the
     * phone loses power. The last position is also reported when the download is stopped.
     */
    suspend fun download(
        url: String,
        headers: Map<String, String>,
        part: File,
        total: Long,
        ranged: Boolean,
        threads: Int,
        initial: List<Segment>,
        ifRange: String? = null,
        onProgress: (Long, Long, Int, List<Segment>) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (!ranged || total <= 0) {
            singleStream(url, headers, part, ifRange, onProgress)
            return@withContext
        }

        val parts = mutableListOf<Part>()
        val resume = initial.isNotEmpty() && part.exists() && part.length() == total &&
            initial.all { it.start in 0 until total && it.end < total && it.start <= it.end + 1 }
        if (resume) {
            initial.forEach { parts += Part(it.start, it.end, it.pos.coerceIn(it.start, it.end + 1)) }
        } else {
            RandomAccessFile(part, "rw").use { it.setLength(total) }
            val n = threads.coerceIn(1, 32).toLong().coerceAtMost(maxOf(1L, total / MIN_SPLIT))
            val chunk = total / n
            for (i in 0 until n) {
                val start = i * chunk
                val end = if (i == n - 1) total - 1 else start + chunk - 1
                parts += Part(start, end, start)
            }
        }

        val lock = Any()
        val done = AtomicLong(total - parts.sumOf { it.remaining })
        val open = AtomicInteger(0)

        fun snapshot(): List<Segment> = synchronized(lock) { parts.map { it.snapshot() } }

        /** Takes a snapshot first, then flushes the file, so the snapshot never runs ahead of the disk. */
        fun durableSnapshot(): List<Segment> {
            val snap = snapshot()
            syncFile(part)
            return snap
        }

        /** Gives a worker an untouched part, or splits the biggest running one in half. */
        fun claim(): Part? = synchronized(lock) {
            parts.firstOrNull { !it.taken && it.remaining > 0 }?.let {
                it.taken = true
                return@synchronized it
            }
            val biggest = parts.filter { it.taken }.maxByOrNull { it.remaining } ?: return@synchronized null
            synchronized(biggest) {
                val rem = biggest.remaining
                if (rem < 2 * MIN_SPLIT) return@synchronized null
                val mid = biggest.pos + rem / 2
                val oldEnd = biggest.end
                biggest.end = mid - 1
                val fresh = Part(mid, oldEnd, mid).also { it.taken = true }
                parts += fresh
                fresh
            }
        }

        try {
            coroutineScope {
                val reporter = launch {
                    var prev = done.get()
                    var tick = 0
                    while (isActive) {
                        delay(1000)
                        val d = done.get()
                        // Flush to storage every 3 s; in between report the bytes without new part positions.
                        tick++
                        val segs = if (tick % 3 == 0) durableSnapshot() else emptyList()
                        onProgress(d, (d - prev).coerceAtLeast(0), open.get(), segs)
                        prev = d
                    }
                }
                val workers = (0 until threads.coerceIn(1, 32)).map { index ->
                    launch {
                        // Booster: odd-numbered connections use mobile data. Dynamic splitting then
                        // balances the work, so the faster network automatically does more of it.
                        val lane = Lane(viaBoost = boost != null && index % 2 == 1)
                        while (true) {
                            val p = claim() ?: break
                            fetchPart(url, headers, part, p, done, open, ifRange, lane)
                        }
                    }
                }
                try {
                    workers.joinAll()
                } finally {
                    reporter.cancel()
                }
            }
        } finally {
            // Stopped, failed or finished: every worker has ended, so save exactly what is on disk.
            withContext(NonCancellable) {
                runCatching { onProgress(done.get(), 0, 0, durableSnapshot()) }
            }
        }
        if (done.get() < total) throw IOException("Download incomplete, tap Resume to continue")
    }

    /** fsync: makes sure written bytes are on storage, not only in memory. */
    private fun syncFile(file: File) {
        runCatching { RandomAccessFile(file, "rw").use { it.fd.sync() } }
    }

    /** Which network a worker uses. A booster worker falls back to the main network if mobile data fails. */
    private class Lane(val viaBoost: Boolean) {
        @Volatile
        var boostFailures = 0
    }

    private suspend fun fetchPart(
        url: String, headers: Map<String, String>, file: File, p: Part,
        done: AtomicLong, open: AtomicInteger, ifRange: String?, lane: Lane = Lane(false),
    ) {
        var attempts = 0
        while (p.pos <= p.end) {
            currentCoroutineContext().ensureActive()
            // Picked for every request: mobile data can appear later, disappear, or hit its daily limit.
            val boostClient = if (lane.viaBoost && lane.boostFailures < 3) boost?.client() else null
            val onBoost = boostClient != null
            try {
                val startAt = p.pos
                val req = request(url, headers, "bytes=$startAt-${p.end}").let { r ->
                    if (ifRange != null) r.newBuilder().header("If-Range", ifRange).build() else r
                }
                (boostClient ?: client).newCall(req).execute().use { r ->
                    checkGone(r)
                    if (r.code != 206) {
                        // With If-Range a full (200) answer means the file on the server is a different version.
                        if (ifRange != null && r.code == 200) throw FileChangedException()
                        throw IOException("Server stopped allowing resume (HTTP ${r.code})")
                    }
                    // The server must send the bytes we asked for, not some other range.
                    val cr = r.header("Content-Range")
                    val crStart = cr?.substringAfter("bytes", "")?.trim()?.substringBefore('-')?.trim()?.toLongOrNull()
                    if (cr != null && crStart != null && crStart != startAt) throw IOException("Server sent the wrong part (asked $startAt, got $crStart)")
                    val input = r.body?.byteStream() ?: throw IOException("Empty response")
                    open.incrementAndGet()
                    if (onBoost) boostOpen.incrementAndGet()
                    try {
                        RandomAccessFile(file, "rw").use { raf ->
                            val buf = ByteArray(BUF)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val want = synchronized(p) { minOf(BUF.toLong(), p.end - p.pos + 1).toInt() }
                                if (want <= 0) break
                                val n = input.read(buf, 0, want)
                                if (n < 0) {
                                    // Connection ended before this part was complete: count it as a failed
                                    // attempt (with a pause), never as an instant retry loop.
                                    if (synchronized(p) { p.pos <= p.end }) throw IOException("Connection closed early")
                                    break
                                }
                                limiter.acquire(n)
                                val wrote = synchronized(p) {
                                    // The part may have been split meanwhile: never write past its (new) end.
                                    val room = (p.end - p.pos + 1).coerceAtLeast(0).toInt()
                                    val k = minOf(n, room)
                                    if (k > 0) {
                                        raf.seek(p.pos)
                                        raf.write(buf, 0, k)
                                        p.pos += k
                                    }
                                    k
                                }
                                if (wrote > 0) {
                                    done.addAndGet(wrote.toLong())
                                    if (onBoost) {
                                        boostBytes.addAndGet(wrote.toLong())
                                        boost?.onBytes(wrote.toLong())
                                    }
                                }
                                if (wrote < n) break
                                attempts = 0
                                if (onBoost) lane.boostFailures = 0
                            }
                        }
                    } finally {
                        open.decrementAndGet()
                        if (onBoost) boostOpen.decrementAndGet()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkExpiredException) {
                // Many servers tie a link to the address that opened it: refused over mobile data only.
                // Keep going on the main network instead of failing the download.
                if (onBoost) {
                    lane.boostFailures = 3
                    continue
                }
                throw e
            } catch (e: FileChangedException) {
                // Another server edge may label the same file differently: never trust mobile data for that.
                if (onBoost) {
                    lane.boostFailures = 3
                    continue
                }
                throw e
            } catch (e: IOException) {
                if (onBoost) {
                    // Mobile data dropped or is blocked: retry this part at once on the main network
                    // (doesn't count as a failed attempt; after 3 mobile failures this worker stays on Wi-Fi).
                    lane.boostFailures++
                    continue
                }
                attempts++
                if (attempts >= MAX_RETRIES) throw e
                delay(1000L * attempts)
            }
        }
    }

    /**
     * One connection (server without parts, or unknown size). If the connection drops — or the
     * download was stopped earlier — it asks the server to continue from the bytes already saved
     * (Range: bytes=N-) and appends; if the server can't, it starts the file again.
     */
    private suspend fun singleStream(
        url: String, headers: Map<String, String>, file: File, ifRange: String?,
        onProgress: (Long, Long, Int, List<Segment>) -> Unit,
    ) {
        var attempts = 0
        val done = AtomicLong(if (file.exists()) file.length() else 0)
        coroutineScope {
            val reporter = launch {
                var prev = done.get()
                while (isActive) {
                    delay(1000)
                    val d = done.get()
                    onProgress(d, (d - prev).coerceAtLeast(0), 1, emptyList())
                    prev = d
                }
            }
            try {
                while (true) {
                    try {
                        val have = if (file.exists()) file.length() else 0L
                        var req = request(url, headers, if (have > 0) "bytes=$have-" else null)
                        if (have > 0 && ifRange != null) req = req.newBuilder().header("If-Range", ifRange).build()
                        client.newCall(req).execute().use { r ->
                            if (have > 0 && r.code == 416) {
                                // Asked past the end: the saved file is already complete.
                                done.set(have)
                                return@use
                            }
                            checkGone(r)
                            val crStart = r.header("Content-Range")?.substringAfter("bytes", "")?.trim()?.substringBefore('-')?.trim()?.toLongOrNull()
                            val append = have > 0 && r.code == 206 && crStart == have
                            val input = r.body?.byteStream() ?: throw IOException("Empty response")
                            if (!append) done.set(0)
                            FileOutputStream(file, append).use { out ->
                                val buf = ByteArray(BUF)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    limiter.acquire(n)
                                    out.write(buf, 0, n)
                                    done.addAndGet(n.toLong())
                                }
                                out.fd.sync()
                            }
                        }
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: LinkExpiredException) {
                        throw e
                    } catch (e: IOException) {
                        attempts++
                        if (attempts >= 6) throw e
                        delay(2000L * attempts)
                    }
                }
            } finally {
                reporter.cancel()
            }
        }
        onProgress(done.get(), 0, 0, emptyList())
    }
}
