package com.dedseec.ddm.engine

import android.net.Uri
import com.dedseec.ddm.BuildConfig
import java.util.Locale

/** Finds links in text and works out what kind of download they are. */
object Links {
    enum class Type { YOUTUBE, SOCIAL, MAGNET, TORRENT_FILE, DIRECT_FILE, WEB, MEGA }

    private val urlRegex = Regex("""(magnet:\?[^\s"'<>]+|https?://[^\s"'<>]+)""", RegexOption.IGNORE_CASE)

    private val ytHosts = listOf("youtube.com", "youtu.be", "youtube-nocookie.com")

    private val socialHosts = listOf(
        "facebook.com", "fb.watch", "fb.com", "instagram.com", "tiktok.com", "x.com", "twitter.com",
        "vimeo.com", "dailymotion.com", "reddit.com", "redd.it", "pinterest.com", "pin.it", "threads.net",
        "twitch.tv", "soundcloud.com", "bilibili.com", "snapchat.com", "linkedin.com", "tumblr.com",
        "streamable.com", "likee.video", "sharechat.com", "mxtakatak.com", "moj.app", "josh.app",
    )

    private val fileExt = setOf(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "xapk", "apks", "pdf", "doc", "docx", "xls",
        "xlsx", "ppt", "pptx", "txt", "csv", "epub", "mobi", "mp4", "mkv", "webm", "avi", "mov", "m4v",
        "3gp", "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "jpg", "jpeg", "png", "gif", "webp",
        "iso", "img", "exe", "msi", "dmg", "bin", "deb", "rpm",
    )

    fun extract(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return urlRegex.find(text)?.value?.trimEnd('.', ',', ')', ']', '!', '?', ';')
    }

    /** Every link in the text (batch download). */
    fun extractAll(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return urlRegex.findAll(text).map { it.value.trimEnd('.', ',', ')', ']', '!', '?', ';') }.distinct().take(200).toList()
    }

    fun host(url: String): String =
        (runCatching { Uri.parse(url).host }.getOrNull() ?: "")
            .lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")

    private fun matches(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    fun classify(url: String): Type {
        if (url.startsWith("magnet:", ignoreCase = true)) return Type.MAGNET
        if (Mega.isLink(url)) return Type.MEGA
        val path = (runCatching { Uri.parse(url).path }.getOrNull() ?: "").lowercase(Locale.ROOT)
        if (path.endsWith(".torrent")) return Type.TORRENT_FILE
        val h = host(url)
        if (matches(h, ytHosts)) return Type.YOUTUBE
        if (matches(h, socialHosts)) return Type.SOCIAL
        if (path.substringAfterLast('/').substringAfterLast('.', "") in fileExt) return Type.DIRECT_FILE
        return Type.WEB
    }

    fun allowed(type: Type): Boolean = type != Type.YOUTUBE || BuildConfig.ALLOW_YOUTUBE

    fun label(type: Type): String = when (type) {
        Type.YOUTUBE, Type.SOCIAL -> "Video / reel"
        Type.MAGNET -> "Magnet link"
        Type.TORRENT_FILE -> "Torrent file"
        Type.DIRECT_FILE -> "File"
        Type.WEB -> "Web page"
        Type.MEGA -> "MEGA"
    }

    fun magnetName(uri: String): String? = runCatching {
        Uri.parse(uri.replaceFirst("magnet:?", "magnet://x?")).getQueryParameter("dn")
    }.getOrNull()
}
