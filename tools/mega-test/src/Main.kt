// Runs DDM's real MEGA code (Mega.kt + MegaDownloader.kt) against the local MEGA stand-in (server.py).
import com.dedseec.ddm.data.Segment
import com.dedseec.ddm.engine.Mega
import com.dedseec.ddm.engine.MegaDownloader
import com.dedseec.ddm.engine.MegaException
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

val port = System.getenv("PORT") ?: "8766"
val work = File(System.getenv("WORK")!!)
val base = "http://127.0.0.1:$port"
val client = OkHttpClient()
var failures = 0
var passes = 0

val links: Map<String, String> = Regex("\"(\\w+)\": \"([^\"]+)\"").findAll(File(work, "links.json").readText())
    .associate { it.groupValues[1] to it.groupValues[2] }

fun sha(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
    f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
    md.digest().joinToString("") { "%02x".format(it) }
}

fun ctl(path: String): String = URL("$base/ctl/$path").readText()

fun check(name: String, ok: Boolean, detail: String = "") {
    println((if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotEmpty()) " — $detail" else ""))
    if (ok) passes++ else failures++
}

fun plain(handle: String) = File(work, "plain_$handle")

/** Downloads a MEGA link the way DownloadEngine.runMega does. */
suspend fun fetch(url: String, out: File, threads: Int = 8, initial: List<Segment> = emptyList(), limiter: RateLimiter = RateLimiter(0),
                  onSegs: (List<Segment>) -> Unit = {}): com.dedseec.ddm.engine.MegaFile {
    val f = Mega.file(client, url)
    val link = Mega.parse(url)!!
    val dl = MegaDownloader(client, limiter, f.key, f.url) {
        Mega.downloadUrl(client, link, link.child.takeIf { link.isFolder })
    }
    dl.download(out, f.size, threads, initial) { _, _, _, segs -> if (segs.isNotEmpty()) onSegs(segs) }
    return f
}

fun main() = runBlocking {
    Mega.apiBase = base
    val out = File(work, "out.part")

    // ---------- 1. link reading ----------
    check("parse new file link", Mega.parse(links["big"]!!)?.let { !it.isFolder && it.handle == "BigFile1" && it.key?.size == 32 } == true)
    check("parse old #! file link", Mega.parse(links["big_old"]!!)?.let { !it.isFolder && it.handle == "BigFile1" && it.key?.size == 32 } == true)
    check("parse folder link", Mega.parse(links["folder"]!!)?.let { it.isFolder && it.key?.size == 16 && it.child == null } == true)
    check("parse old #F! folder link", Mega.parse(links["folder_old"]!!)?.let { it.isFolder && it.key?.size == 16 } == true)
    check("parse file-in-folder link", Mega.parse(links["folder_file"]!!)?.let { it.isFolder && it.child == "FileTrk2" && it.childIsFile == true } == true)
    check("parse sub-folder link", Mega.parse(links["folder_sub"]!!)?.let { it.child == "SubNode1" && it.childIsFile == false } == true)
    check("isFolderLink", Mega.isFolderLink(links["folder"]!!) && Mega.isFolderLink(links["folder_sub"]!!) && !Mega.isFolderLink(links["folder_file"]!!) && !Mega.isFolderLink(links["big"]!!))
    check("other hosts/embeds", Mega.isLink("https://mega.co.nz/#!abcdefgh!" + "A".repeat(43)) && Mega.isLink("https://www.mega.nz/embed/abcdefgh#" + "A".repeat(43)))
    check("not MEGA: other sites / pages", !Mega.isLink("https://example.com/file/abc#key") && !Mega.isLink("https://mega.nz/") && !Mega.isLink("https://mega.nz/pro") && !Mega.isLink("https://notmega.nz/file/abcdefgh#x") && !Mega.isLink("https://mega.nz.evil.com/file/abcdefgh"))
    check("no-key link explained", Mega.problem(links["nokey"]!!)?.contains("no key") == true)
    check("password link explained", Mega.problem("https://mega.nz/#P!AgBxyz123")?.contains("Password") == true)

    // ---------- 2. file info ----------
    val info = Mega.file(client, links["big"]!!)
    check("file name + size from MEGA", info.name == "Holiday video 4K.mp4" && info.size == plain("BigFile1").length(), "${info.name} ${info.size}")
    check("old-style link works too", Mega.file(client, links["big_old"]!!).size == info.size)

    // ---------- 3. full download, decrypted + integrity ----------
    out.delete()
    var t0 = System.currentTimeMillis()
    fetch(links["big"]!!, out, threads = 8)
    val wanted = sha(plain("BigFile1"))
    check("24 MB file, 8 connections: bytes identical (SHA-256)", sha(out) == wanted, "${System.currentTimeMillis() - t0} ms")
    check("MEGA integrity code (MAC) verifies", Mega.verify(out, info.key))
    val corrupt = File(work, "corrupt.bin"); out.copyTo(corrupt, true)
    java.io.RandomAccessFile(corrupt, "rw").use { it.seek(5_000_000); val b = it.read(); it.seek(5_000_000); it.write(b xor 1) }
    check("integrity check catches one changed bit", !Mega.verify(corrupt, info.key))

    // ---------- 4. edge sizes ----------
    for (n in listOf(1, 15, 16, 17, 131072, 131073, 1048576 * 3 + 7)) {
        val h = ("S%07d".format(n)).take(8)
        val o = File(work, "small.part"); o.delete()
        val f = fetch(links["small_$n"]!!, o, threads = 4)
        check("size $n: bytes identical + integrity", sha(o) == sha(plain(h)) && Mega.verify(o, f.key))
    }

    // ---------- 5. stop + resume (only the rest is downloaded) ----------
    ctl("rate?v=400000")
    out.delete()
    var saved: List<Segment> = emptyList()
    val job = launch {
        try { fetch(links["big"]!!, out, threads = 6) { saved = it } } catch (_: CancellationException) {}
    }
    delay(4500)
    job.cancel(); job.join()
    val doneBefore = saved.sumOf { it.pos - it.start }
    check("stopped mid-way with saved parts", saved.isNotEmpty() && doneBefore in 1 until info.size, "${doneBefore * 100 / info.size}% saved")
    ctl("rate?v=3000000")
    ctl("reset")
    // Resume like a new app start: fresh MEGA lookup (new address), same saved parts.
    t0 = System.currentTimeMillis()
    fetch(links["big"]!!, out, threads = 6, initial = saved)
    val served = Regex("\"served\": (\\d+)").find(ctl("drop?n=0"))!!.groupValues[1].toLong()
    check("resume: file identical", sha(out) == wanted)
    check("resume: only the missing part was fetched", served <= info.size - doneBefore + 6L * 65536 + 1, "fetched ${served / 1024} KB, missing ${(info.size - doneBefore) / 1024} KB")

    // ---------- 6. download address expires mid-way ----------
    ctl("rate?v=600000"); ctl("reset"); out.delete()
    val exp = launch { fetch(links["big"]!!, out, threads = 6) }
    delay(1500); ctl("expire")
    exp.join()
    val st = ctl("drop?n=0")
    check("address expired mid-download → renewed, file identical", sha(out) == wanted && Regex("\"expired\": (\\d+)").find(st)!!.groupValues[1].toInt() > 0, st)

    // ---------- 7. dropped connections ----------
    ctl("rate?v=3000000"); ctl("drop?n=6"); out.delete()
    fetch(links["big"]!!, out, threads = 6)
    check("6 dropped connections → retried, file identical", sha(out) == wanted)

    // ---------- 8. MEGA busy (-3) ----------
    ctl("busy?n=2")
    check("API busy twice → retried", runCatching { Mega.file(client, links["big"]!!) }.isSuccess)

    // ---------- 9. transfer quota, then resume ----------
    ctl("rate?v=500000"); out.delete(); saved = emptyList()
    var quotaErr: Throwable? = null
    val q = launch {
        try { fetch(links["big"]!!, out, threads = 4) { saved = it } } catch (e: CancellationException) { throw e } catch (e: Throwable) { quotaErr = e }
    }
    delay(2500); ctl("quota?on=1"); q.join()
    check("quota (HTTP 509) → clear message, progress kept", quotaErr is MegaException && quotaErr!!.message!!.contains("transfer limit") && saved.sumOf { it.pos - it.start } > 0, quotaErr?.message?.take(60) ?: "")
    check("quota at lookup → clear message", runCatching { Mega.file(client, links["big"]!!) }.exceptionOrNull()?.message?.contains("transfer limit") == true)
    ctl("quota?on=0"); ctl("rate?v=3000000")
    fetch(links["big"]!!, out, threads = 4, initial = saved)
    check("after quota: resume completes, file identical", sha(out) == wanted)

    // ---------- 10. bad links ----------
    val wk = runCatching { Mega.file(client, links["wrongkey"]!!) }.exceptionOrNull()
    check("wrong key → clear message, no retry", wk is MegaException && !wk.retryable && wk.message!!.contains("key"), wk?.message ?: "")
    val gone = runCatching { Mega.file(client, links["missing"]!!) }.exceptionOrNull()
    check("removed file → clear message, no retry", gone is MegaException && !gone.retryable && gone.message!!.contains("isn't on MEGA"), gone?.message ?: "")
    val nk = runCatching { Mega.file(client, links["nokey"]!!) }.exceptionOrNull()
    check("link without key → clear message", nk is MegaException && nk.message!!.contains("no key"))

    // ---------- 11. folders ----------
    val folder = Mega.folder(client, links["folder"]!!)
    check("folder listed with names, paths, sizes", folder.name == "Album" && folder.files.map { "${it.path}|${it.name}|${it.size}" } ==
        listOf("|cover.jpg|300000", "Disc 1|track1.flac|5000000", "Disc 1|track2.flac|2500001"), folder.files.joinToString { "${it.path}/${it.name}" })
    check("old #F! folder link lists the same", Mega.folder(client, links["folder_old"]!!).files.size == 3)
    check("sub-folder link lists only its files", Mega.folder(client, links["folder_sub"]!!).let { it.name == "Disc 1" && it.files.size == 2 })
    val link = Mega.parse(links["folder"]!!)!!
    for (ff in folder.files) {
        val o = File(work, "ff.part"); o.delete()
        val f = fetch(link.fileInFolder(ff.node), o, threads = 4)
        check("folder file ${ff.name}: bytes identical + integrity", f.name == ff.name && sha(o) == sha(plain(ff.node)) && Mega.verify(o, f.key))
    }
    val o2 = File(work, "ff2.part"); o2.delete()
    fetch(links["folder_file"]!!, o2, threads = 3)
    check("shared link to one file in a folder", sha(o2) == sha(plain("FileTrk2")))
    val fw = runCatching { Mega.folder(client, links["folder_wrongkey"]!!) }.exceptionOrNull()
    check("folder with wrong key → clear message", fw is MegaException && fw.message!!.contains("key"), fw?.message ?: "")

    // ---------- 12. speed limit ----------
    val o3 = File(work, "lim.part"); o3.delete()
    t0 = System.currentTimeMillis()
    fetch(links["small_3145735"]!!, o3, threads = 4, limiter = RateLimiter(1024L * 1024))
    val secs = (System.currentTimeMillis() - t0) / 1000.0
    check("speed limit 1 MB/s respected (3 MB)", secs >= 2.0, "%.1f s".format(secs))

    println("\n$passes passed, $failures failed")
    if (failures > 0) kotlin.system.exitProcess(1)
}
