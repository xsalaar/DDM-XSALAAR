package com.dedseec.ddm.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Page video finder, v3.5: tells the real video apart from adverts and previews.
 *
 * Pages that show an advert before the video load the advert's stream first, so "the first video
 * the page played" is often the advert. DDM now measures how long every stream it found is
 * (HLS / DASH manifests say it; for MP4 files it reads the file's header with two or three tiny
 * requests) and keeps only the video the page is really about — the longest one — together with
 * the other qualities of that same video (same length). Adverts (5–60 s), previews and other clips
 * are left out of the quality list.
 *
 * Plain Kotlin (no Android), so it is tested on a computer by tools/video-pick-test.
 */
object VideoPick {

    // ---------- adverts by address ----------

    /** Ad servers and ad video CDNs (in addition to [StreamRules]' list). */
    private val adHosts = listOf(
        "2mdn.net", "fwmrm.net", "freewheel.tv", "stickyadstv.com", "lkqd.net", "beachfront.io", "unrulymedia.com",
        "vidazoo.com", "primis.tech", "adform.net", "openx.net", "sharethrough.com", "adkernel.com", "bidswitch.net",
        "adtelligent.com", "vdo.ai", "adpushup.com", "ex.co", "imasdk.googleapis.com", "pubads.g.doubleclick.net",
        "securepubads.g.doubleclick.net", "googleads.g.doubleclick.net", "adserver.", "ads.", "ad.", "adsrv.", "advertising.com",
        "yieldlove.com", "improvedigital.com", "smartclip.net", "smartclip.com", "videoplaza.tv", "adition.com", "adhese.com",
        "e-planning.net", "seedtag.com", "adsafeprotected.com", "doubleverify.com", "moatpixel.com", "adlightning.com",
        "aniview.com", "vidcrunch.com", "selectmedia.asia", "a-mo.net", "adingo.jp", "adspirit.de", "clickadu.com",
        "hilltopads.net", "adcash.com", "admaven.com", "onclickads.net", "trafficstars.com", "tsyndicate.com",
        "realsrv.com", "magsrv.com", "exosrv.com", "adxadserv.com",
    )

    /** Parts of an address that only adverts use. */
    private val adPath = Regex(
        """(/vast[/._?-]|vast\.xml|/vpaid|/preroll|/pre-roll|/midroll|/mid-roll|/postroll|/adserver|/adtag|/ad-tag|""" +
            """/ads?/(?:video|creative|vast|preroll)|/creatives?/|[?&](?:ad_?id|adunit|ad_type|adtype|ad_slot|correlator)=|""" +
            """[_-]preroll[_.-]|/adverts?/|/advertisements?/)""",
        RegexOption.IGNORE_CASE,
    )

    /** True when [url] is an advert / ad server address (so its video is never offered). */
    fun isAdUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        val host = lower.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':')
        if (host.isNotEmpty()) {
            for (h in adHosts) {
                if (h.endsWith(".")) {
                    // "ads." = an ads sub-domain of any site (ads.example.com).
                    if (host.startsWith(h)) return true
                } else if (host == h || host.endsWith(".$h")) return true
            }
        }
        // Google's ad video servers (IMA adverts), not YouTube's own video servers.
        if ((host == "redirector.gvt1.com" || host.endsWith(".gvt1.com")) && lower.contains("/videoplayback")) return true
        return adPath.containsMatchIn(lower)
    }

    /** Ad servers the hidden page player doesn't load at all, so the page goes straight to its video. */
    fun blockInHiddenPlayer(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        // The ad SDK script itself stays: players expect it, and then simply get "no advert" from the blocked servers.
        if (lower.contains("imasdk.googleapis.com")) return false
        return isAdUrl(lower)
    }

    // ---------- lengths and resolutions ----------

    /** ISO-8601 duration as used by DASH ("PT1H2M3.5S") → seconds (0 if unknown). */
    fun isoDuration(s: String?): Double {
        if (s.isNullOrBlank()) return 0.0
        val m = Regex("""P(?:(\d+(?:\.\d+)?)D)?(?:T(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?)?""")
            .matchEntire(s.trim()) ?: return 0.0
        val (d, h, mi, se) = m.destructured
        return (d.toDoubleOrNull() ?: 0.0) * 86400 + (h.toDoubleOrNull() ?: 0.0) * 3600 +
            (mi.toDoubleOrNull() ?: 0.0) * 60 + (se.toDoubleOrNull() ?: 0.0)
    }

    class DashInfo(
        val durationSec: Double,
        /** Video height → highest bit rate (bits/s) at that height. */
        val video: Map<Int, Long>,
        /** Highest audio bit rate (bits/s), 0 if none. */
        val audioBandwidth: Long,
    )

    /** Reads length, video heights and bit rates from a DASH manifest. */
    fun dashInfo(text: String): DashInfo {
        val dur = Regex("""mediaPresentationDuration\s*=\s*"([^"]+)"""").find(text)?.groupValues?.get(1)
            ?: Regex("""<Period[^>]*\sduration\s*=\s*"([^"]+)"""").find(text)?.groupValues?.get(1)
        val video = HashMap<Int, Long>()
        var audio = 0L
        // Walk adaptation sets so a representation knows if it's audio even when only the set says so.
        val sets = Regex("""<AdaptationSet\b([^>]*)>(.*?)</AdaptationSet>""", RegexOption.DOT_MATCHES_ALL).findAll(text).toList()
        val blocks = if (sets.isEmpty()) listOf("" to text) else sets.map { it.groupValues[1] to it.groupValues[2] }
        for ((setAttrs, body) in blocks) {
            val setAudio = setAttrs.contains("audio", true)
            for (rep in Regex("""<Representation\b([^>]*)>?""").findAll(body)) {
                val a = rep.groupValues[1]
                fun attr(k: String) = Regex("""\s$k\s*=\s*"([^"]*)"""").find(a)?.groupValues?.get(1)
                val h = attr("height")?.toIntOrNull() ?: Regex("""\sheight\s*=\s*"(\d+)"""").find(setAttrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val bw = attr("bandwidth")?.toLongOrNull() ?: 0L
                val isAudio = setAudio || (attr("mimeType") ?: "").startsWith("audio") || (h == 0 && (attr("audioSamplingRate") != null))
                if (isAudio) audio = maxOf(audio, bw)
                else if (h > 0) video[h] = maxOf(video[h] ?: 0L, bw)
            }
        }
        return DashInfo(isoDuration(dur), video, audio)
    }

    class Mp4Facts(val durationSec: Double, val height: Int, val width: Int)

    private fun u32(b: ByteArray, i: Int): Long =
        if (i < 0 || i + 4 > b.size) -1 else ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, i: Int): Long = if (i < 0 || i + 8 > b.size) -1 else (u32(b, i) shl 32) or u32(b, i + 4)

    private fun indexesOf(b: ByteArray, tag: String): List<Int> {
        val t = tag.toByteArray(Charsets.US_ASCII)
        val out = ArrayList<Int>()
        var i = 4
        while (i + 4 <= b.size) {
            if (b[i] == t[0] && b[i + 1] == t[1] && b[i + 2] == t[2] && b[i + 3] == t[3]) out += i
            i++
        }
        return out
    }

    /** Length and picture size from an MP4 "moov" box (the file's table of contents). */
    fun mp4FromMoov(moov: ByteArray): Mp4Facts? {
        val mv = indexesOf(moov, "mvhd").firstOrNull() ?: return null
        val v1 = moov.getOrNull(mv + 4)?.toInt() == 1
        val scale = u32(moov, if (v1) mv + 24 else mv + 16)
        val dur = if (v1) u64(moov, mv + 28) else u32(moov, mv + 20)
        var height = 0
        var width = 0
        for (tk in indexesOf(moov, "tkhd")) {
            val t1 = moov.getOrNull(tk + 4)?.toInt() == 1
            val w = u32(moov, if (t1) tk + 92 else tk + 80)
            val h = u32(moov, if (t1) tk + 96 else tk + 84)
            if (h > 0 && w > 0) {
                val hh = (h shr 16).toInt()
                if (hh in 1..8640 && hh > height) {
                    height = hh
                    width = (w shr 16).toInt()
                }
            }
        }
        val seconds = if (scale > 0 && dur > 0) dur.toDouble() / scale else 0.0
        if (seconds <= 0 && height == 0) return null
        return Mp4Facts(seconds, height, width)
    }

    private val topBoxes = setOf("ftyp", "free", "skip", "mdat", "wide", "pdin", "uuid", "sidx", "styp", "moof", "mfra", "meta", "prft", "emsg")

    /** Fetches bytes [from]..[to] (inclusive). Null if the server can't do ranges. */
    private fun range(client: OkHttpClient, url: String, headers: Map<String, String>, from: Long, to: Long): ByteArray? {
        val b = Request.Builder().url(url).header("User-Agent", headers["User-Agent"] ?: HttpDownloader.UA)
        headers.forEach { (k, v) -> if (!k.equals("User-Agent", true) && v.isNotBlank() && !v.contains('\n') && !v.contains('\r')) b.header(k, v) }
        b.header("Range", "bytes=$from-$to")
        client.newCall(b.build()).execute().use { r ->
            if (r.code != 206 && !(r.code == 200 && from == 0L)) return null
            val want = (to - from + 1).toInt()
            val out = ByteArrayOutputStream(minOf(want, 1 shl 16))
            val input = r.body?.byteStream() ?: return null
            val buf = ByteArray(16 * 1024)
            while (out.size() < want) {
                val n = input.read(buf, 0, minOf(buf.size, want - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    /**
     * Length and resolution of an MP4 / MOV file on a server, by reading only its header
     * (2–5 small ranged requests, whether the table of contents is at the start or the end).
     */
    fun mp4Probe(client: OkHttpClient, url: String, headers: Map<String, String>, total: Long): Mp4Facts? = runCatching {
        var off = 0L
        repeat(10) {
            if (total in 1..off) return null
            val head = range(client, url, headers, off, off + 15) ?: return null
            if (head.size < 8) return null
            var size = u32(head, 0)
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            var hdr = 8
            if (size == 1L) {
                size = u64(head, 8)
                hdr = 16
            } else if (size == 0L) {
                size = if (total > 0) total - off else return null
            }
            if (size < hdr) return null
            if (type == "moov") {
                val moov = range(client, url, headers, off, off + minOf(size, 1024L * 1024) - 1) ?: return null
                return mp4FromMoov(moov)
            }
            if (type !in topBoxes) return null // not an MP4 / MOV
            off += size
        }
        null
    }.getOrNull()

    // ---------- choosing the real video ----------

    /** A stream found on the page: [durationSec] 0 = unknown; [rank] lower = better kind (HLS 0, DASH 1, file 2). */
    class Candidate<T>(val item: T, val durationSec: Double, val rank: Int)

    /** Shorter than this, a video that isn't the longest one on the page is treated as an advert / preview. */
    private const val CLEARLY_LONG = 60.0

    /**
     * Keeps the streams of the page's main video: the longest one, plus every other stream of the same
     * length (its other qualities). Adverts, previews and teaser clips (other lengths) are dropped.
     * Streams of unknown length are kept only when nothing on the page is clearly a full video.
     */
    fun <T> sameVideo(all: List<Candidate<T>>): List<Candidate<T>> {
        val known = all.filter { it.durationSec > 0.5 }
        if (known.isEmpty()) return all
        val main = known.maxWith(compareBy<Candidate<T>> { it.durationSec }.thenByDescending { it.rank })
        val tolerance = maxOf(2.0, main.durationSec * 0.03)
        val same = known.filter { kotlin.math.abs(it.durationSec - main.durationSec) <= tolerance }
        val unknown = if (main.durationSec >= CLEARLY_LONG) emptyList() else all.filter { it.durationSec <= 0.5 }
        return same + unknown
    }

    /** Video height of a quality label ("720p" → 720, otherwise 0). */
    fun heightOf(label: String): Int = label.removeSuffix("p").toIntOrNull() ?: 0
}
