// Tests DDM's advert / real-video logic (engine/VideoPick.kt) on a computer, with real video files made by FFmpeg.
import com.dedseec.ddm.engine.VideoPick
import okhttp3.OkHttpClient
import java.io.File

val base = System.getenv("BASE") ?: "http://127.0.0.1:8782"
val media = File(System.getenv("MEDIA")!!)
var passes = 0
var failures = 0
fun check(name: String, ok: Boolean, detail: Any? = null) {
    println((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " — $it" } ?: ""))
    if (ok) passes++ else failures++
}

fun main() {
    val c = OkHttpClient()
    fun probe(name: String) = VideoPick.mp4Probe(c, "$base/$name", emptyMap(), File(media, name).length())

    // ---------- reading MP4 headers over the network ----------
    probe("main_fast.mp4").let { check("MP4, index at start: 95 s, 720p", it != null && it.durationSec in 94.9..95.2 && it.height == 720, it?.let { f -> "${f.durationSec}s ${f.width}x${f.height}" }) }
    probe("main_end.mp4").let { check("MP4, index at the END (not fast-start): 95 s, 480p", it != null && it.durationSec in 94.9..95.2 && it.height == 480, it?.let { f -> "${f.durationSec}s ${f.width}x${f.height}" }) }
    probe("ad.mp4").let { check("advert MP4: 8 s, 360p", it != null && it.durationSec in 7.9..8.2 && it.height == 360, it?.let { f -> "${f.durationSec}s ${f.height}p" }) }
    probe("vertical.mp4").let { check("vertical reel 1080x1920: 20 s, height 1920", it != null && it.durationSec in 19.9..20.2 && it.height == 1920, it?.let { f -> "${f.durationSec}s ${f.width}x${f.height}" }) }
    probe("clip.mov").let { check("MOV file: 12 s", it != null && it.durationSec in 11.9..12.2 && it.height == 240, it?.let { f -> "${f.durationSec}s ${f.height}p" }) }
    check("not an MP4 (WebM) → no guess", probe("clip.webm") == null)
    check("not a video (text) → no guess", probe("notes.txt") == null)
    check("server without byte ranges → no guess, no crash", VideoPick.mp4Probe(c, "$base/norange/main_end.mp4", emptyMap(), File(media, "main_end.mp4").length()) == null)

    // ---------- DASH manifests ----------
    val dash = VideoPick.dashInfo(File(media, "dash/manifest.mpd").readText())
    check("DASH length", dash.durationSec in 29.5..30.5, dash.durationSec)
    check("DASH qualities 720p + 360p with bit rates", dash.video.keys == setOf(720, 360) && dash.video.values.all { it > 0 }, dash.video)
    check("DASH audio bit rate found", dash.audioBandwidth > 0, dash.audioBandwidth)
    check("ISO durations", VideoPick.isoDuration("PT1H2M3.5S") == 3723.5 && VideoPick.isoDuration("PT45S") == 45.0 && VideoPick.isoDuration("P0DT0H1M0S") == 60.0 && VideoPick.isoDuration("junk") == 0.0)

    // ---------- advert addresses ----------
    val ads = listOf(
        "https://s0.2mdn.net/videoplayback/123/ad.mp4", "https://pubads.g.doubleclick.net/gampad/ads?iu=/1/x&correlator=9",
        "https://cdn.example.com/vast/preroll.mp4", "https://ads.example.com/v/1.mp4", "https://r3---sn.gvt1.com/videoplayback?id=1",
        "https://cdn.site.com/media/preroll_15s.mp4", "https://x.fwmrm.net/ad/g/1?x=1", "https://site.com/adserver/creative.mp4",
        "https://cdn.site.com/ads/video/30s.mp4", "https://site.com/v.mp4?adunit=home",
    )
    val real = listOf(
        "https://cdn.site.com/videos/movie_720.mp4", "https://site.com/uploads/adventure-time.mp4", "https://cdn.adventurevideos.com/a.mp4",
        "https://cdn.site.com/hls/master.m3u8?token=abc", "https://road.example.com/stream/index.m3u8", "https://site.com/advertisement-free/video.mp4",
        "https://cdn.site.com/download/headquarters.mp4", "https://video.site.com/2024/padding/clip.mp4", "https://site.com/read/ads-explained.mp4",
    )
    ads.forEach { check("advert address: $it", VideoPick.isAdUrl(it)) }
    real.forEach { check("real video address: $it", !VideoPick.isAdUrl(it)) }
    check("hidden player still loads the ad SDK (so pages don't break)", !VideoPick.blockInHiddenPlayer("https://imasdk.googleapis.com/js/sdkloader/ima3.js"))

    // ---------- choosing the real video ----------
    fun C(n: String, d: Double, r: Int) = VideoPick.Candidate(n, d, r)
    fun names(l: List<VideoPick.Candidate<String>>) = l.map { it.item }.sorted()
    check("advert (8 s) dropped; both qualities of the 95 s video kept",
        names(VideoPick.sameVideo(listOf(C("ad", 8.0, 2), C("hls", 95.0, 0), C("file480", 95.04, 2)))) == listOf("file480", "hls"))
    check("ad before a long movie + preview clip + unknown stream → only the movie",
        names(VideoPick.sameVideo(listOf(C("ad", 30.0, 2), C("movie", 5400.0, 0), C("preview", 45.0, 2), C("unknown", 0.0, 2)))) == listOf("movie"))
    check("nothing measured → everything kept (old behaviour)", names(VideoPick.sameVideo(listOf(C("a", 0.0, 0), C("b", 0.0, 2)))) == listOf("a", "b"))
    check("short video (reel, 25 s) next to an unmeasured stream → both kept",
        names(VideoPick.sameVideo(listOf(C("reel", 25.0, 2), C("webm", 0.0, 2)))) == listOf("reel", "webm"))
    check("length differences of encoders (±3%) count as the same video",
        names(VideoPick.sameVideo(listOf(C("a", 600.0, 0), C("b", 612.0, 2), C("ad", 30.0, 2)))) == listOf("a", "b"))
    check("quality labels", VideoPick.heightOf("1080p") == 1080 && VideoPick.heightOf("MP4") == 0)

    println("\n$passes passed, $failures failed")
    if (failures > 0) kotlin.system.exitProcess(1)
}
