package com.dedseec.ddm.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What the download popup shows before you tap Download. */
data class PopupInfo(
    val url: String,
    val type: Links.Type,
    val name: String,
    val size: Long = -1,
    val mime: String? = null,
    val resumable: Boolean = false,
    val media: MediaInfo? = null,
    val error: String? = null,
    /** True when the link should be saved with the file downloader (not the video engine). */
    val asFile: Boolean = true,
    /**
     * Still being read: the popup opened early with a "Best" choice so nobody stares at a spinner,
     * and swaps in every quality when this finishes.
     */
    val pending: kotlinx.coroutines.Deferred<MediaInfo>? = null,
    /** A short note shown above the formats, e.g. why the full list couldn't be read. */
    val notice: String? = null,
)

/** A link that should open the popup (from Share, the tile, the bubble, the browser, a QR code…). */
data class PopupRequest(
    val text: String,
    val headers: Map<String, String> = emptyMap(),
    val suggestedName: String? = null,
    val mime: String? = null,
)

object PopupProbe {
    suspend fun probe(url: String, headers: Map<String, String>, suggestedName: String?): PopupInfo {
        val type = Links.classify(url)
        return when (type) {
            Links.Type.MAGNET -> PopupInfo(url, type, Links.magnetName(url) ?: "Torrent", asFile = false)
            Links.Type.TORRENT_FILE -> PopupInfo(url, type, url.substringAfterLast('/').substringBefore('?').ifBlank { "Torrent" }, asFile = false)
            Links.Type.YOUTUBE, Links.Type.SOCIAL -> media(url, type, headers)
            Links.Type.DIRECT_FILE -> file(url, type, headers, suggestedName)
            Links.Type.MEGA -> mega(url, type)
            Links.Type.WEB -> {
                val f = file(url, type, headers, suggestedName)
                val looksLikePage = f.error != null || f.mime == null || f.mime.startsWith("text/") || f.mime.contains("html")
                if (looksLikePage && suggestedName == null) {
                    // A web page: find the video on it (video engine, then DDM's page video finder).
                    val m = media(url, type, headers)
                    if (m.media != null) m
                    else f.copy(error = m.error ?: f.error ?: "No downloadable video found on this page.", asFile = m.asFile)
                } else f
            }
        }
    }

    private suspend fun file(url: String, type: Links.Type, headers: Map<String, String>, suggestedName: String?): PopupInfo =
        try {
            val p = HttpDownloader(DownloadEngine.client(), RateLimiter(0)).probe(url, headers, suggestedName)
            PopupInfo(url, type, p.name, p.total, p.mime, p.ranged)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PopupInfo(
                url, type, suggestedName ?: Storage.fileNameFrom(null, url, null),
                error = (e.message ?: "Couldn't reach the server").take(160),
            )
        }

    /** MEGA file or folder: real name and size from MEGA (always resumable). */
    private suspend fun mega(url: String, type: Links.Type): PopupInfo {
        Mega.problem(url)?.let { return PopupInfo(url, type, "MEGA", error = it, asFile = false) }
        return try {
            if (Mega.isFolderLink(url)) {
                val f = Mega.folder(DownloadEngine.client(), url)
                PopupInfo(url, type, f.name, f.totalSize, null, resumable = true)
            } else {
                val f = Mega.file(DownloadEngine.client(), url)
                PopupInfo(url, type, f.name, f.size, Storage.mimeOf(f.name).takeIf { it != "*/*" }, resumable = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Network hiccups can still be added (the download retries); a removed file or wrong key can't.
            PopupInfo(
                url, type, if (Mega.isFolderLink(url)) "MEGA folder" else "MEGA file",
                error = (e.message ?: "Couldn't reach MEGA").take(200),
                asFile = (e as? MegaException)?.retryable != false,
            )
        }
    }

    /**
     * How long the picker may be kept waiting before it shows something.
     *
     * Most of the wait is the site answering, not DDM, and a few sites are slow however little is
     * asked of them. Rather than let those decide how long someone stares at a spinner, the search is
     * given a deadline: whatever has been found by then is shown, and the rest is dropped. A link
     * that overruns still gets a working "Best available" choice, which downloads the same file the
     * picker's top entry would have.
     */
    private const val DEADLINE_MS = 3_500L

    /** Reads keep going after the popup is closed, so the next share of the same link is instant. */
    private val reads = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** Video engine first, then the page video finder (hidden player, embedded players). */
    private suspend fun media(url: String, type: Links.Type, headers: Map<String, String>): PopupInfo =
        try {
            val job = reads.async { PageExtractor.extract(DownloadEngine.appContext, url, headers) }
            val info = kotlinx.coroutines.withTimeoutOrNull(DEADLINE_MS) { job.await() }
            if (info != null) {
                PopupInfo(url, type, Storage.sanitize(info.title), media = info, asFile = false)
            } else {
                // Not ready yet (YouTube, Instagram and Facebook often take a few more seconds on a
                // phone). Open now with the choice that needs nothing looked up; the popup keeps
                // waiting on the same read and swaps in every quality when it lands.
                PopupInfo(
                    url, type, Links.host(url),
                    media = MediaInfo(
                        url = url,
                        title = Links.host(url),
                        thumbnail = null,
                        durationSec = 0,
                        uploader = null,
                        withSound = listOf(
                            MediaOption(
                                label = "Best",
                                tag = "Auto",
                                spec = "Best quality the site offers",
                                sizeBytes = 0L,
                                selector = "bestvideo+bestaudio/best",
                                merge = true,
                            )
                        ),
                        videoOnly = emptyList(),
                        audioOnly = listOf(
                            MediaOption("MP3", "320k", "Sound only, converted on your phone", 0L, "bestaudio/best", convertTo = "mp3")
                        ),
                    ),
                    asFile = false,
                    pending = job,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ExtractException) {
            SiteRules.onExtractFailed(DownloadEngine.appContext)
            PopupInfo(url, type, Links.host(url), error = e.message?.take(300), asFile = e.canTryAsFile)
        } catch (e: Exception) {
            PopupInfo(
                url, type, Links.host(url),
                error = (e.message ?: "").lines().firstOrNull { it.contains("ERROR") }?.removePrefix("ERROR: ")?.take(160)
                    ?: "Couldn't read this link",
                asFile = type == Links.Type.WEB,
            )
        }
}
