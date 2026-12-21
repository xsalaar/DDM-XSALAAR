// Runs DDM's real HttpDownloader against the local test server and checks the results.
import com.dedseec.ddm.data.Segment
import com.dedseec.ddm.engine.BoostLink
import com.dedseec.ddm.engine.FileChangedException
import com.dedseec.ddm.engine.HttpDownloader
import com.dedseec.ddm.engine.RateLimiter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.io.File
import java.net.URL
import java.security.MessageDigest

val base = System.getenv("BASE") ?: "http://127.0.0.1:8765"
val expected = System.getenv("SHA")!!
val out = File(System.getenv("OUT") ?: "/tmp/ddm_test.part")
var failures = 0

fun sha(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
    f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
    md.digest().joinToString("") { "%02x".format(it) }
}

fun get(path: String): String = URL(base + path).readText()
fun stat(key: String): Long = Regex("\"$key\": (\\d+)").find(get("/stats"))!!.groupValues[1].toLong()

fun check(name: String, ok: Boolean, detail: String) {
    println((if (ok) "PASS " else "FAIL ") + name + " — " + detail)
    if (!ok) failures++
}

class TestLink(private val c: OkHttpClient) : BoostLink {
    var bytes = 0L
    override fun client(): OkHttpClient? = if (c.alive) c else null
    override fun onBytes(n: Long) { synchronized(this) { bytes += n } }
}

suspend fun run(dl: HttpDownloader, total: Long, threads: Int, segs: List<Segment>, ifRange: String?, onSegs: (List<Segment>) -> Unit = {}): Long {
    val t0 = System.currentTimeMillis()
    dl.download("$base/file.bin", emptyMap(), out, total, true, threads, segs, ifRange) { _, _, _, s -> if (s.isNotEmpty()) onSegs(s) }
    return System.currentTimeMillis() - t0
}

fun main() { runBlocking { tests() } }

suspend fun tests() = kotlinx.coroutines.coroutineScope {
    val wifi = OkHttpClient("wifi")
    val mobile = OkHttpClient("mobile")
    val probe = HttpDownloader(wifi, RateLimiter(0)).probe("$base/file.bin", emptyMap(), null)
    val total = probe.total
    check("probe", probe.ranged && total > 0 && probe.etag == "\"v1\"", "size $total, parts=${probe.ranged}, etag=${probe.etag}")

    // 1. Wi-Fi only, 8 connections.
    get("/reset"); out.delete()
    val tWifi = run(HttpDownloader(wifi, RateLimiter(0)), total, 8, emptyList(), probe.ifRange)
    check("wifi only", sha(out) == expected && stat("mobile") == 0L, "${tWifi} ms, file intact, mobile bytes ${stat("mobile")}")

    // 2. Booster: Wi-Fi + mobile data together.
    get("/reset"); out.delete()
    val link = TestLink(mobile)
    val dl2 = HttpDownloader(wifi, RateLimiter(0), link)
    val tBoost = run(dl2, total, 8, emptyList(), probe.ifRange)
    val w = stat("wifi"); val m = stat("mobile")
    check("booster file intact", sha(out) == expected, "sha256 matches")
    check("booster uses both networks", w > 0 && m > 0, "wifi ${w / 1048576} MB + mobile ${m / 1048576} MB")
    check("booster is faster", tBoost < tWifi * 0.8, "wifi-only ${tWifi} ms → boosted ${tBoost} ms (${"%.2f".format(tWifi.toDouble() / tBoost)}× faster)")
    check("booster byte counting", dl2.boostBytes.get() == link.bytes && kotlin.math.abs(link.bytes - m) < 2 * 1048576, "counted ${link.bytes}, server sent $m over mobile")

    // 3. Mobile data drops mid-download → connections move to Wi-Fi, download completes.
    get("/reset"); get("/config?mobile_mode=drop&drop_after=8000000"); out.delete()
    val dl3 = HttpDownloader(wifi, RateLimiter(0), TestLink(mobile))
    val t3 = run(dl3, total, 8, emptyList(), probe.ifRange)
    check("mobile drops mid-way", sha(out) == expected, "completed in $t3 ms, mobile carried ${stat("mobile") / 1048576} MB before dropping")

    // 4. A server refuses mobile data (403, link tied to the Wi-Fi address) → no failure.
    get("/reset"); get("/config?mobile_mode=refuse"); out.delete()
    val t4 = run(HttpDownloader(wifi, RateLimiter(0), TestLink(mobile)), total, 8, emptyList(), probe.ifRange)
    check("server refuses mobile", sha(out) == expected && stat("mobile") == 0L, "completed in $t4 ms on Wi-Fi only")

    // 5. Mobile network disappears completely (switched off) while boosting.
    get("/reset"); out.delete()
    val mob5 = OkHttpClient("mobile")
    val dl5 = HttpDownloader(wifi, RateLimiter(0), TestLink(mob5))
    val killer = launch { delay(1500); mob5.alive = false }
    val t5 = run(dl5, total, 8, emptyList(), probe.ifRange)
    killer.cancel()
    check("mobile switched off", sha(out) == expected, "completed in $t5 ms")

    // 6. Stop half-way and resume from the saved parts (booster on).
    get("/reset"); out.delete()
    var saved: List<Segment> = emptyList()
    val dl6 = HttpDownloader(wifi, RateLimiter(0), TestLink(mobile))
    try {
        withTimeout(1800) { run(dl6, total, 8, emptyList(), probe.ifRange) { saved = it } }
    } catch (_: CancellationException) {
    }
    val doneBefore = saved.sumOf { it.pos - it.start }
    val sentBefore = stat("wifi") + stat("mobile")
    get("/reset")
    run(HttpDownloader(wifi, RateLimiter(0), TestLink(mobile)), total, 8, saved, probe.ifRange)
    val sentAfter = stat("wifi") + stat("mobile")
    check(
        "stop + resume", sha(out) == expected && saved.isNotEmpty() && sentAfter <= total - doneBefore + 2 * 1048576,
        "saved ${saved.size} parts at ${doneBefore * 100 / total}% (${sentBefore / 1048576} MB sent before stop), resumed and fetched ${sentAfter / 1048576} MB more",
    )

    // 7. File changed on the server between runs → refuses to mix versions.
    get("/reset"); get("/config?etag=%22v2%22")
    var changed = false
    try {
        run(HttpDownloader(wifi, RateLimiter(0)), total, 8, listOf(Segment(0, total - 1, total / 2)), probe.ifRange)
    } catch (e: FileChangedException) {
        changed = true
    }
    check("server file changed", changed, "FileChangedException raised instead of mixing two versions")

    // 8. Speed limit still applies with the booster.
    get("/reset"); out.delete()
    val limited = RateLimiter(4L * 1024 * 1024)
    val t8 = run(HttpDownloader(wifi, limited, TestLink(mobile)), total, 8, emptyList(), probe.ifRange)
    check("speed limit respected", sha(out) == expected && t8 >= 9000, "4 MB/s limit → $t8 ms for ${total / 1048576} MB")

    println(if (failures == 0) "ALL TESTS PASSED" else "$failures TEST(S) FAILED")
    if (failures != 0) kotlin.system.exitProcess(1)
}
