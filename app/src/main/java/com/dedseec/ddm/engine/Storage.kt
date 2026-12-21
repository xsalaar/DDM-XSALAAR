package com.dedseec.ddm.engine

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.net.URLDecoder
import java.util.Locale

/** Where files go, plus small formatting helpers. Everything lands in Download/DDM/<category>. */
object Storage {
    private val videoExt = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "flv", "ts", "wmv", "mpg", "mpeg")
    private val audioExt = setOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav", "wma", "amr", "mka")
    private val imageExt = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg")
    private val archiveExt = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "lz", "cab", "iso")
    private val programExt = setOf("apk", "xapk", "apks", "apkm", "exe", "msi", "dmg", "deb", "rpm", "appimage", "bin", "jar", "bat", "sh")
    private val documentExt = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "odt", "ods", "odp", "epub", "mobi", "md", "json", "xml", "html")

    /** Category folders, in the order shown in the app. */
    val categories = listOf("Videos", "Audio", "Images", "Archives", "Programs", "Documents", "Torrents", "Other")

    fun baseDir(ctx: Context): File {
        val pub = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DDM")
        if (pub.isDirectory || pub.mkdirs()) return pub
        val fallback = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "DDM")
        fallback.mkdirs()
        return fallback
    }

    fun dir(ctx: Context, sub: String): File = File(baseDir(ctx), sub).apply { mkdirs() }

    fun tempPath(ctx: Context, id: String): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "tmp/$id")

    fun tempDir(ctx: Context, id: String): File = tempPath(ctx, id).apply { mkdirs() }

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun categoryFor(name: String): String = when (ext(name)) {
        in videoExt -> "Videos"
        in audioExt -> "Audio"
        in imageExt -> "Images"
        in archiveExt -> "Archives"
        in programExt -> "Programs"
        in documentExt -> "Documents"
        else -> "Other"
    }

    fun isArchive(name: String) = ext(name) in setOf("zip", "7z", "tar", "gz", "tgz")

    /** True only for files inside DDM's own folders. Used before deleting anything. */
    fun isOwned(ctx: Context, file: File): Boolean {
        val path = runCatching { file.canonicalPath }.getOrNull() ?: return false
        val roots = listOfNotNull(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DDM"),
            ctx.getExternalFilesDir(null),
            ctx.filesDir,
            ctx.cacheDir,
        ).mapNotNull { runCatching { it.canonicalPath }.getOrNull() }
        return roots.any { path == it || path.startsWith(it + File.separator) }
    }

    fun deleteOwned(ctx: Context, path: String?) {
        val f = path?.let(::File) ?: return
        if (isOwned(ctx, f)) f.deleteRecursively()
    }

    fun isVideo(name: String) = ext(name) in videoExt
    fun isAudio(name: String) = ext(name) in audioExt
    fun isImage(name: String) = ext(name) in imageExt

    fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(150).ifBlank { "download" }

    fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (f.exists()) {
            f = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        return f
    }

    /** Moves a finished file out of the temp folder into its public folder. */
    fun moveInto(src: File, dir: File): File {
        dir.mkdirs()
        val dest = unique(dir, src.name)
        if (!src.renameTo(dest)) {
            if (src.isDirectory) src.copyRecursively(dest) else src.copyTo(dest)
            src.deleteRecursively()
        }
        return dest
    }

    fun scan(ctx: Context, file: File) {
        val paths = if (file.isDirectory) file.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList()
        else listOf(file.absolutePath)
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null, null)
    }

    fun fileNameFrom(contentDisposition: String?, url: String, mime: String?): String {
        var name: String? = null
        if (contentDisposition != null) {
            Regex("filename\\*\\s*=\\s*(?:UTF-8'')?([^;]+)", RegexOption.IGNORE_CASE).find(contentDisposition)?.let {
                name = runCatching { URLDecoder.decode(it.groupValues[1].trim('"', ' '), "UTF-8") }.getOrNull()
            }
            if (name.isNullOrBlank()) {
                Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(contentDisposition)?.let {
                    name = it.groupValues[1].trim()
                }
            }
        }
        if (name.isNullOrBlank()) name = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()
        var result = sanitize(name ?: "download")
        if (!result.contains('.') && !mime.isNullOrBlank()) {
            val e = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.substringBefore(';').trim())
            if (e != null) result = "$result.$e"
        }
        return result
    }

    fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(name)) ?: "*/*"

    fun displayPath(path: String?): String =
        path?.substringAfter("/emulated/0/", path)?.let { "/$it".replace("//", "/").removePrefix("/") } ?: "—"

    fun open(ctx: Context, path: String?) {
        val f = path?.let(::File)
        if (f == null || !f.exists()) {
            Toast.makeText(ctx, "File not found. It may have been moved or deleted.", Toast.LENGTH_SHORT).show()
            return
        }
        if (f.isDirectory) {
            Toast.makeText(ctx, "Saved in ${f.absolutePath.substringAfter("/0/")}", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(f.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(Intent.createChooser(i, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show()
        } catch (e: IllegalArgumentException) {
            Toast.makeText(ctx, "Saved in ${f.parent}", Toast.LENGTH_LONG).show()
        }
    }

    fun share(ctx: Context, path: String?) {
        val f = path?.let(::File) ?: return
        if (!f.isFile) return
        try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            val i = Intent(Intent.ACTION_SEND).setType(mimeOf(f.name)).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var u = 0
        while (v >= 1024 && u < units.size - 1) {
            v /= 1024; u++
        }
        return if (u == 0) "${bytes} B" else String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[u])
    }

    fun formatSpeed(bytesPerSec: Long) = formatBytes(bytesPerSec) + "/s"

    fun formatEta(sec: Long): String = when {
        sec < 0 -> "--"
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m ${sec % 60}s"
        else -> "${sec / 3600}h ${(sec % 3600) / 60}m"
    }

    fun formatDuration(sec: Int): String =
        if (sec >= 3600) String.format(Locale.US, "%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
        else String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)
}
