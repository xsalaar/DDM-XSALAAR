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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads a MEGA file the same way DDM's [HttpDownloader] downloads any file — several connections,
 * dynamic splitting, part positions saved only after the bytes are on storage (fsync), retries and the
 * speed limit — with two MEGA-specific additions:
 * - every part is decrypted while it arrives (AES-CTR can start at any byte), so the file on disk is
 *   always the real file, and a stopped download resumes from exactly where it stopped;
 * - MEGA's download addresses are temporary: when one stops working, a fresh one is fetched
 *   (through [freshUrl]) and the download simply continues.
 */
class MegaDownloader(
    private val client: OkHttpClient,
    private val limiter: RateLimiter,
    private val key32: ByteArray,
    initialUrl: String,
    /** Asks MEGA for a new download address for the same file. */
    private val freshUrl: suspend () -> String,
) {
    companion object {
        private const val BUF = 64 * 1024
        private const val MIN_SPLIT = 1024L * 1024
        private const val MAX_RETRIES = 8
        private const val MAX_RENEWALS = 6
    }

    private class Part(val start: Long, @Volatile var end: Long, @Volatile var pos: Long) {
        @Volatile
        var taken = false
        val remaining: Long get() = (end - pos + 1).coerceAtLeast(0)
        fun snapshot() = Segment(start, end, pos)
    }

    /** The address stopped working (expired / refused): get a fresh one and continue. */
    private class AddressExpired : IOException("MEGA download address expired")

    private val urlLock = Mutex()
    @Volatile
    private var url: String = initialUrl
    @Volatile
    private var urlVersion = 0
    private val renewals = AtomicInteger(0)

    private suspend fun currentUrl(): Pair<String, Int> = urlLock.withLock { url to urlVersion }

    /** Only the first worker that sees an expired address renews it; the others reuse the new one. */
    private suspend fun renew(seen: Int) = urlLock.withLock {
        if (urlVersion != seen) return@withLock
        if (renewals.incrementAndGet() > MAX_RENEWALS) {
            throw MegaException("MEGA keeps refusing the download. Tap Resume to try again later.")
        }
        url = freshUrl()
        urlVersion++
    }

    /**
     * Downloads into [part] (size [total]). [initial] holds saved parts from a previous run (empty = fresh).
     * [onProgress] gets (bytes done, speed, open connections, part snapshot) about once a second.
     */
    suspend fun download(
        part: File,
        total: Long,
        threads: Int,
        initial: List<Segment>,
        onProgress: (Long, Long, Int, List<Segment>) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (total <= 0) {
            RandomAccessFile(part, "rw").use { it.setLength(0) }
            onProgress(0, 0, 0, emptyList())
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

        fun durableSnapshot(): List<Segment> {
            val snap = snapshot()
            runCatching { RandomAccessFile(part, "rw").use { it.fd.sync() } }
            return snap
        }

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
                        tick++
                        val segs = if (tick % 3 == 0) durableSnapshot() else emptyList()
                        onProgress(d, (d - prev).coerceAtLeast(0), open.get(), segs)
                        prev = d
                    }
                }
                val workers = (0 until threads.coerceIn(1, 32)).map {
                    launch {
                        while (true) {
                            val p = claim() ?: break
                            fetchPart(part, p, done, open)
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
            withContext(NonCancellable) {
                runCatching { onProgress(done.get(), 0, 0, durableSnapshot()) }
            }
        }
        if (done.get() < total) throw IOException("Download incomplete, tap Resume to continue")
    }

    private suspend fun fetchPart(file: File, p: Part, done: AtomicLong, open: AtomicInteger) {
        var attempts = 0
        while (p.pos <= p.end) {
            currentCoroutineContext().ensureActive()
            val (base, version) = currentUrl()
            try {
                val startAt = p.pos
                val endAt = p.end
                // MEGA's ranged download: <address>/<first byte>-<last byte>
                val req = Request.Builder().url("$base/$startAt-$endAt").header("User-Agent", HttpDownloader.UA).build()
                client.newCall(req).execute().use { r ->
                    if (r.code == 509) throw MegaException(Mega.QUOTA)
                    if (r.code == 403 || r.code == 404 || r.code == 410) throw AddressExpired()
                    if (!r.isSuccessful) throw IOException("MEGA server replied ${r.code}")
                    val len = r.body?.contentLength() ?: -1L
                    if (len >= 0 && len != endAt - startAt + 1) throw IOException("MEGA sent the wrong part ($len bytes)")
                    val input = r.body?.byteStream() ?: throw IOException("Empty response")
                    val ctr = Mega.Ctr(key32, startAt)
                    open.incrementAndGet()
                    try {
                        RandomAccessFile(file, "rw").use { raf ->
                            val buf = ByteArray(BUF)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val want = synchronized(p) { minOf(BUF.toLong(), p.end - p.pos + 1).toInt() }
                                if (want <= 0) break
                                val n = input.read(buf, 0, want)
                                if (n < 0) {
                                    if (synchronized(p) { p.pos <= p.end }) throw IOException("Connection closed early")
                                    break
                                }
                                limiter.acquire(n)
                                // Decrypt in stream order, so the keystream always matches the byte position.
                                ctr.apply(buf, 0, n)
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
                                if (wrote > 0) done.addAndGet(wrote.toLong())
                                if (wrote < n) break
                                attempts = 0
                                // Data is flowing: a later expired address may be renewed again.
                                if (renewals.get() != 0) renewals.set(0)
                            }
                        }
                    } finally {
                        open.decrementAndGet()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AddressExpired) {
                renew(version)
            } catch (e: MegaException) {
                throw e
            } catch (e: IOException) {
                attempts++
                if (attempts >= MAX_RETRIES) throw e
                delay(1000L * attempts)
            }
        }
    }
}
