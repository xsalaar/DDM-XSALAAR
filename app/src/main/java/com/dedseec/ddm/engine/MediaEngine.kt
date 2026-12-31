package com.dedseec.ddm.engine

import android.content.Context
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.ProxyConfig
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/** Video, reel and short downloads, powered by yt-dlp + FFmpeg. */
object MediaEngine {
    val ready = MutableStateFlow(false)
    @Volatile
    var initError: String? = null

    fun init(ctx: Context) {
        try {
            YoutubeDL.init(ctx)
            FFmpeg.init(ctx)
            ready.value = true
        } catch (e: Throwable) {
            initError = e.message ?: e.javaClass.simpleName
        }
    }

    suspend fun updateEngine(ctx: Context): String = withContext(Dispatchers.IO) {
        val status = YoutubeDL.updateYoutubeDL(ctx)
        when (status?.name) {
            "ALREADY_UP_TO_DATE" -> "Video engine is already up to date"
            null -> "Update finished"
            else -> "Video engine updated to ${YoutubeDL.versionName(ctx) ?: "latest"}"
        }
    }

    private fun size(f: VideoFormat): Long = if (f.fileSize > 0) f.fileSize else f.fileSizeApproximate

    private fun noAudio(f: VideoFormat) = f.acodec == "none"

    private fun qualityTag(h: Int): String = when {
        h >= 2160 -> "4K"
        h >= 1440 -> "2K"
        h >= 720 -> "HD"
        else -> "SD"
    }

    private fun codecFamily(v: String?): String {
        val c = (v ?: "").lowercase(Locale.ROOT)
        return when {
            c.startsWith("avc") || c.startsWith("h264") -> "AVC"
            c.startsWith("vp9") || c.startsWith("vp09") -> "VP9"
            c.startsWith("av01") || c.startsWith("av1") -> "AV1"
            c.startsWith("hev") || c.startsWith("hvc") || c.startsWith("h265") -> "HEVC"
            c.isBlank() -> "Video"
            else -> c.take(5).uppercase(Locale.ROOT)
        }
    }

    /** Reads every available format for a link and groups them for the picker. */
    /** Only web links reach the video engine (a value starting with "-" would be read as an option). */
    private fun requireWebUrl(url: String) {
        require(url.startsWith("http://", true) || url.startsWith("https://", true)) { "Not a web link" }
    }

    /** Safe extra headers for the video engine (one line each, known names only). */
    private fun addHeaders(req: YoutubeDLRequest, headers: Map<String, String>) {
        StreamRules.keepHeaders(headers).forEach { (k, v) -> req.addOption("--add-header", "$k:$v") }
    }

    /**
     * What every engine call gets besides the page's own headers:
     *  - the user agent from Settings, when one is picked (Automatic lets the engine choose per site,
     *    which is what YouTube needs);
     *  - the site's cookies from DDM's browser, when you've logged in there. Instagram and Facebook
     *    hide many reels and videos from visitors who aren't logged in; with these, the engine sees
     *    what you see. They go only to that same site.
     */
    private fun withSessionHeaders(url: String, headers: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap(headers)
        if (out.keys.none { it.equals("User-Agent", true) }) {
            DownloadEngine.settingsNow.effectiveUserAgent?.let { out["User-Agent"] = it }
        }
        if (out.keys.none { it.equals("Cookie", true) }) {
            runCatching { android.webkit.CookieManager.getInstance().getCookie(url) }.getOrNull()
                ?.takeIf { it.isNotBlank() && it.length < 8000 }
                ?.let { out["Cookie"] = it }
        }
        return out
    }

    /**
     * Share links carry tracking tags (YouTube "si", Instagram "igsh", Facebook "mibextid"...). They
     * change nothing about the video, but make the same video look like a new link, so it misses
     * the cache. Dropped before reading.
     */
    fun cleanLink(url: String): String {
        val hashAt = url.indexOf('#')
        val fragment = if (hashAt >= 0) url.substring(hashAt) else ""
        val noFrag = if (hashAt >= 0) url.substring(0, hashAt) else url
        val qAt = noFrag.indexOf('?')
        if (qAt < 0) return url
        val junk = setOf("si", "igsh", "igshid", "mibextid", "rdid", "share_url", "feature", "fbclid", "gclid", "app", "ref", "s")
        val kept = noFrag.substring(qAt + 1).split('&').filter { p ->
            val k = p.substringBefore('=').lowercase(Locale.ROOT)
            k.isNotEmpty() && k !in junk && !k.startsWith("utm_")
        }
        val base = noFrag.substring(0, qAt)
        return (if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")) + fragment
    }

    /** Reads already running, so a second ask for the same link (popup + picker, prefetch) shares one. */
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<MediaInfo>>()
    private val readScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    // Reading a link means starting Python and talking to the site, which is most of the wait. Three
    // things cut it down: remembering what was just read, paying the start-up cost once in the
    // background instead of on the first share, and asking the engine for less work.

    private class Cached(val info: MediaInfo, val at: Long)

    private val recent = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>) = size > 24
    }
    private val CACHE_MS = 10 * 60_000L

    private fun cached(url: String): MediaInfo? = synchronized(recent) {
        val c = recent[url] ?: return null
        if (System.currentTimeMillis() - c.at > CACHE_MS) { recent.remove(url); return null }
        c.info
    }

    private fun remember(url: String, info: MediaInfo) = synchronized(recent) {
        recent[url] = Cached(info, System.currentTimeMillis())
    }

    /** Drops what was remembered for one link, so Refresh really re-reads it. */
    fun forget(url: String) = synchronized(recent) { recent.remove(cleanLink(url)); Unit }

    @Volatile
    private var warmed = false

    /**
     * Pays the engine's start-up cost in the background, soon after the app opens, so the first link
     * someone shares doesn't wait for Python to unpack. The call itself is expected to fail - the
     * address is nonsense on purpose - and only the start-up work matters.
     */
    fun warmUp() {
        if (warmed) return
        warmed = true
        Thread {
            runCatching {
                YoutubeDL.getInfo(YoutubeDLRequest("https://ddm.invalid/warmup").addOption("--simulate"))
            }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    suspend fun fetchInfo(url: String, proxy: ProxyConfig?, headers: Map<String, String> = emptyMap()): MediaInfo {
        requireWebUrl(url)
        val clean = cleanLink(url)
        cached(clean)?.let { return it.copy(url = url) }
        val key = clean + "\u0000" + headers.hashCode() + "\u0000" + proxy?.asUrl().orEmpty()
        val job = inFlight[key]?.takeIf { it.isActive } ?: readScope.async {
            try {
                readInfo(clean, proxy, headers).also { if (hasAnyFormat(it)) remember(clean, it) }
            } finally { inFlight.remove(key) }
        }.also { inFlight[key] = it }
        return job.await().copy(url = url)
    }

    private fun hasAnyFormat(m: MediaInfo) = m.withSound.isNotEmpty() || m.videoOnly.isNotEmpty() || m.audioOnly.isNotEmpty()

    private suspend fun readInfo(url: String, proxy: ProxyConfig?, headers: Map<String, String>): MediaInfo = withContext(Dispatchers.IO) {
        val req = YoutubeDLRequest(url).addOption("--no-playlist")
        // Less work for the same answer: no progress chatter to parse, give up on a dead server
        // rather than hanging, and one retry instead of three - a link that fails twice is not going
        // to come good on the third try, and the user is watching a spinner the whole time.
        req.addOption("--no-warnings")
        req.addOption("--socket-timeout", "15")
        req.addOption("--retries", "1")
        req.addOption("--extractor-retries", "1")
        // Ask the site for the one thing needed here. Without this the engine will also work out
        // things the picker never shows, each of them another round trip.
        req.addOption("--no-check-formats")
        if (proxy != null) req.addOption("--proxy", proxy.asUrl())
        addHeaders(req, withSessionHeaders(url, headers))
        val info = YoutubeDL.getInfo(req)
        val formats: List<VideoFormat> = info.formats ?: emptyList()
        if (isTikTok(url)) tiktokInfo(url, info.title ?: info.fulltitle ?: "TikTok video", info.thumbnail, info.duration, info.uploader, formats)?.let {
            return@withContext it
        }

        val video = formats.filter { it.height > 0 }
        val audio = formats.filter { it.height <= 0 && it.acodec != null && it.acodec != "none" && (it.vcodec == null || it.vcodec == "none") }
        val bestAudio = audio.maxOfOrNull { size(it) } ?: 0L

        val heights = video.map { it.height }.distinct().sortedDescending()
        val withSound = heights.map { h ->
            val atH = video.filter { it.height == h }
            val best = atH.maxByOrNull { size(it) }
            val needsAudio = atH.all { noAudio(it) }
            val sz = (best?.let { size(it) } ?: 0L) + if (needsAudio) bestAudio else 0L
            val fps = atH.maxOfOrNull { it.fps } ?: 0
            MediaOption(
                label = "${h}p",
                tag = qualityTag(h),
                spec = "MP4 · video + sound" + if (fps > 0) " · ${fps}fps" else "",
                sizeBytes = sz,
                selector = "bestvideo[height<=$h][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best",
                merge = true,
            )
        }.ifEmpty {
            if (audio.isEmpty()) listOf(
                MediaOption("Best", "Auto", "Best available quality", sizeBytes = 0L, selector = "bestvideo+bestaudio/best", merge = true)
            ) else emptyList()
        }

        val videoOnly = video.filter { noAudio(it) }
            .groupBy { it.height to codecFamily(it.vcodec) }
            .map { (key, list) ->
                val f = list.maxByOrNull { size(it) } ?: list.first()
                MediaOption(
                    label = "${key.first}p",
                    tag = key.second,
                    spec = "${(f.ext ?: "video").uppercase(Locale.ROOT)} · no sound" + if (f.fps > 0) " · ${f.fps}fps" else "",
                    sizeBytes = size(f),
                    selector = f.formatId ?: "bestvideo",
                )
            }
            .sortedWith(compareByDescending<MediaOption> { it.label.removeSuffix("p").toIntOrNull() ?: 0 }.thenBy { it.tag })
            .take(12)

        val audioOnly = mutableListOf<MediaOption>()
        if (audio.isNotEmpty() || video.isNotEmpty()) {
            audioOnly += MediaOption("MP3", "320k", "Converted on your phone", bestAudio, "bestaudio/best", convertTo = "mp3")
        }
        audio.groupBy { (it.ext ?: "audio").lowercase(Locale.ROOT) }.forEach { (ext, list) ->
            val f = list.maxByOrNull { if (it.abr > 0) it.abr.toLong() else size(it) } ?: list.first()
            audioOnly += MediaOption(
                label = ext.uppercase(Locale.ROOT),
                tag = if (f.abr > 0) "${f.abr}k" else "Original",
                spec = "Original sound · no conversion",
                sizeBytes = size(f),
                selector = f.formatId ?: "bestaudio",
            )
        }

        MediaInfo(
            url = url,
            title = info.title ?: info.fulltitle ?: "Video",
            thumbnail = info.thumbnail,
            durationSec = info.duration,
            uploader = info.uploader,
            withSound = withSound,
            videoOnly = videoOnly,
            audioOnly = audioOnly,
        )
    }

    // ---------- TikTok: no watermark, best quality ----------
    //
    // yt-dlp's TikTok extractor returns several copies of each video:
    //  - "download_addr" ("Download video, watermarked")  -> has the TikTok logo
    //  - "play_addr", "play_addr_h264", "play_addr_bytevc1" and bit-rate variants ("Direct video",
    //    "Playback video") -> the clean stream without watermark, up to 1080p (H.264 or H.265)
    //  - bytevc2 copies marked "UNPLAYABLE"
    // DDM hides the watermarked and unplayable ones and offers only clean streams.

    fun isTikTok(url: String): Boolean {
        val h = Links.host(url)
        return h == "tiktok.com" || h.endsWith(".tiktok.com")
    }

    private fun watermarked(f: VideoFormat) = (f.formatNote ?: "").contains("watermark", ignoreCase = true)
    private fun unplayable(f: VideoFormat) = (f.formatNote ?: "").contains("UNPLAYABLE", ignoreCase = true)

    /** Selector that never picks a watermarked or unplayable TikTok stream. */
    fun tiktokSelector(maxHeight: Int?): String {
        val clean = "[format_note!*=watermark][format_note!*=UNPLAYABLE]"
        val cap = if (maxHeight != null) "[height<=$maxHeight]" else ""
        return "best$clean$cap/best$clean/best"
    }

    private fun tiktokInfo(url: String, title: String, thumb: String?, duration: Int, uploader: String?, formats: List<VideoFormat>): MediaInfo? {
        val clean = formats.filter { it.height > 0 && !watermarked(it) && !unplayable(it) && it.vcodec != "none" }
        if (clean.isEmpty()) return null
        // Highest resolution first; at the same height prefer H.264 (plays everywhere), then the bigger (better) file.
        val ranked = clean.sortedWith(
            compareByDescending<VideoFormat> { it.height }
                .thenBy { if (codecFamily(it.vcodec) == "AVC") 0 else 1 }
                .thenByDescending { size(it) }
        )
        val withSound = ranked.distinctBy { it.height to codecFamily(it.vcodec) }.take(6).map { f ->
            MediaOption(
                label = "${f.height}p",
                tag = "No watermark",
                spec = "MP4 · ${codecFamily(f.vcodec)} · HQ, no TikTok logo",
                sizeBytes = size(f),
                selector = (f.formatId ?: "best") + "/" + tiktokSelector(f.height),
            )
        }
        val best = ranked.first()
        val audio = mutableListOf(
            MediaOption("MP3", "320k", "Sound of the video, converted on your phone", size(best) / 8, (best.formatId ?: "best") + "/" + tiktokSelector(null), convertTo = "mp3"),
        )
        formats.firstOrNull { it.height <= 0 && (it.formatNote ?: "").contains("Music", true) }?.let { m ->
            audio += MediaOption((m.ext ?: "mp3").uppercase(Locale.ROOT), "Original", "Original music track", size(m), m.formatId ?: "bestaudio")
        }
        return MediaInfo(url, title, thumb, duration, uploader, withSound, emptyList(), audio)
    }

    private val totalRe = Regex("""of\s+~?\s*([\d.]+)\s*([KMGT]?i?B)""")
    private val speedRe = Regex("""at\s+~?\s*([\d.]+)\s*([KMGT]?i?B)/s""")

    private fun bytes(num: String, unit: String): Long {
        val n = num.toDoubleOrNull() ?: return 0
        val m = when (unit.uppercase(Locale.ROOT).replace("I", "")) {
            "KB" -> 1024.0
            "MB" -> 1024.0 * 1024
            "GB" -> 1024.0 * 1024 * 1024
            "TB" -> 1024.0 * 1024 * 1024 * 1024
            else -> 1.0
        }
        return (n * m).toLong()
    }

    /**
     * Downloads into [dir] (a per-task temp folder) and returns the finished file.
     * Progress: (fraction 0..1, eta seconds, total bytes, speed bytes/s).
     */
    suspend fun download(
        t: DownloadTask,
        dir: File,
        s: AppSettings,
        capBytesPerSec: Long = 0,
        onProgress: (Float, Long, Long, Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        requireWebUrl(t.url)
        val req = YoutubeDLRequest(t.url)
        req.addOption("--no-playlist")
        req.addOption("--no-mtime")
        // Streams found on a page need the page's Referer / cookies (and your login, see withSessionHeaders).
        addHeaders(req, withSessionHeaders(t.url, t.headers))
        val requested = t.formatSelector ?: "bestvideo+bestaudio/best"
        val selector = if (isTikTok(t.url) && requested.startsWith("best") && t.convertTo == null) {
            tiktokSelector(Regex("""height<=(\d+)""").find(requested)?.groupValues?.get(1)?.toIntOrNull())
        } else requested
        req.addOption("-f", selector)
        // A name chosen in the popup is used as-is ("%" escaped so it isn't read as a template).
        val base = t.customName?.takeIf { it.isNotBlank() }?.replace("%", "%%")?.take(120) ?: "%(title).90B"
        req.addOption("-o", File(dir, "$base.%(ext)s").absolutePath)
        req.addOption("-N", (if (t.threads > 0) t.threads else s.threads).coerceIn(1, 32))
        req.addOption("--retries", 10)
        req.addOption("--fragment-retries", 10)
        // Speed limit: the global one, or the cool-down cap when the phone is hot (whichever is lower).
        val capK = (capBytesPerSec / 1024).toInt()
        val limitK = listOf(s.downloadLimitKBps, capK).filter { it > 0 }.minOrNull() ?: 0
        if (limitK > 0) req.addOption("-r", "${limitK}K")
        // Resume: keep .part files and continue them next time (also after the app was closed).
        req.addOption("--continue")
        s.effectiveProxy?.let { req.addOption("--proxy", it.asUrl()) }
        req.addOption("--http-chunk-size", "10M")
        val convert = t.convertTo
        if (convert != null) {
            req.addOption("-x")
            req.addOption("--audio-format", convert)
            req.addOption("--audio-quality", "0")
        } else if (t.mergeMp4) {
            req.addOption("--merge-output-format", "mp4")
        }

        YoutubeDL.execute(req, t.id) { progress: Float, eta: Long, line: String ->
            val total = totalRe.find(line)?.let { bytes(it.groupValues[1], it.groupValues[2]) } ?: 0L
            val speed = speedRe.find(line)?.let { bytes(it.groupValues[1], it.groupValues[2]) } ?: 0L
            onProgress((progress / 100f).coerceIn(0f, 1f), eta, total, speed)
        }

        val skip = listOf(".part", ".ytdl", ".temp", ".tmp")
        dir.listFiles()
            ?.filter { f -> f.isFile && skip.none { f.name.endsWith(it) } && !f.name.contains(".part-Frag") }
            ?.maxByOrNull { it.length() }
            ?: throw IOException("Download finished but no file was found")
    }

    fun cancel(id: String) {
        runCatching { YoutubeDL.destroyProcessById(id) }
    }
}
