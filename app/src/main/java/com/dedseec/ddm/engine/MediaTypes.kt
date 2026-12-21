package com.dedseec.ddm.engine

/** One choice in the format picker. */
data class MediaOption(
    val label: String,
    val tag: String,
    val spec: String,
    val sizeBytes: Long,
    val selector: String,
    val convertTo: String? = null,
    val merge: Boolean = false,
    /** Found on a page: a direct video file, downloaded with the multi-connection downloader. */
    val directUrl: String? = null,
    /** Found on a page: an HLS / DASH manifest, downloaded by the video engine. */
    val streamUrl: String? = null,
    /** Headers the video server needs (Referer, Origin, User-Agent, Cookie). */
    val headers: Map<String, String> = emptyMap(),
)

data class MediaInfo(
    val url: String,
    val title: String,
    val thumbnail: String?,
    val durationSec: Int,
    val uploader: String?,
    val withSound: List<MediaOption>,
    val videoOnly: List<MediaOption>,
    val audioOnly: List<MediaOption>,
)
