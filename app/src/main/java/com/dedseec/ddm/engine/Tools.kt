package com.dedseec.ddm.engine

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.dedseec.ddm.service.DownloadService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.tukaani.xz.LZMA2Options
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class ToolState { RUNNING, DONE, FAILED }

data class ToolJob(
    val id: String,
    val title: String,
    val kind: String,
    val progress: Float = 0f,
    val state: ToolState = ToolState.RUNNING,
    val output: String? = null,
    val message: String? = null,
)

/** A file picked from DDM's list or from the system picker. */
data class ToolInput(val name: String, val size: Long, val uri: Uri, val open: () -> InputStream)

enum class VideoPreset(val label: String, val sub: String, val height: Int, val bitrate: Int, val mime: String) {
    ULTRA("Ultra compression", "360p · about 1/10 of a typical file", 360, 250_000, MimeTypes.VIDEO_H265),
    MAX("Maximum compression", "480p · smallest file", 480, 450_000, MimeTypes.VIDEO_H265),
    HIGH("High compression", "720p · great for sharing", 720, 1_000_000, MimeTypes.VIDEO_H265),
    BALANCED("Balanced", "720p · works everywhere", 720, 1_800_000, MimeTypes.VIDEO_H264),
    LIGHT("Light", "1080p · keeps detail", 1080, 3_500_000, MimeTypes.VIDEO_H264),
}

enum class ArchiveFormat(val label: String, val ext: String) {
    SEVEN_Z("7z · smallest size", "7z"),
    ZIP("ZIP · opens everywhere", "zip"),
}

/** Compression, extraction and checksum tools. Jobs run in the background like downloads. */
object Tools {
    private val _jobs = MutableStateFlow<List<ToolJob>>(emptyList())
    val jobs: StateFlow<List<ToolJob>> = _jobs.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    internal fun update(id: String, f: (ToolJob) -> ToolJob) {
        _jobs.update { list -> list.map { if (it.id == id) f(it) else it } }
        _busy.value = _jobs.value.any { it.state == ToolState.RUNNING }
    }

    fun clearFinished() {
        _jobs.update { list -> list.filter { it.state == ToolState.RUNNING } }
    }

    internal fun run(ctx: Context, title: String, kind: String, block: suspend (id: String) -> Pair<File, String>) {
        val id = UUID.randomUUID().toString()
        _jobs.update { listOf(ToolJob(id, title, kind)) + it }
        _busy.value = true
        runCatching { DownloadService.start(ctx) }
        DownloadEngine.scope.launch {
            try {
                val (out, msg) = block(id)
                Storage.scan(ctx, out)
                update(id) { it.copy(state = ToolState.DONE, progress = 1f, output = out.absolutePath, message = msg) }
            } catch (e: CancellationException) {
                update(id) { it.copy(state = ToolState.FAILED, message = "Cancelled") }
            } catch (e: Throwable) {
                update(id) { it.copy(state = ToolState.FAILED, message = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun inputFromFile(f: File) = ToolInput(f.name, f.length(), Uri.fromFile(f)) { FileInputStream(f) }

    fun inputFromUri(ctx: Context, uri: Uri): ToolInput {
        var name = "file"
        var size = -1L
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: name
                    size = if (c.isNull(1)) -1L else c.getLong(1)
                }
            }
        }
        return ToolInput(Storage.sanitize(name), size, uri) {
            ctx.contentResolver.openInputStream(uri) ?: throw IOException("Can't read $name")
        }
    }

    // ---------- video compression ----------

    fun compressVideo(ctx: Context, input: ToolInput, preset: VideoPreset) {
        run(ctx, input.name, "Compress video · ${preset.label}") { id ->
            val out = Storage.unique(Storage.dir(ctx, "Compressed"), input.name.substringBeforeLast('.') + "_small.mp4")
            val size = withContext(Dispatchers.IO) { videoSize(ctx, input.uri) }
            transcode(ctx, input.uri, out, preset, size) { p -> update(id) { it.copy(progress = p) } }
            val before = if (input.size > 0) input.size else 0L
            val after = out.length()
            val msg = if (before > 0) {
                val saved = ((1 - after.toDouble() / before) * 100).toInt()
                "${Storage.formatBytes(before)} → ${Storage.formatBytes(after)} (${if (saved >= 0) "$saved% smaller" else "${-saved}% bigger"})"
            } else Storage.formatBytes(after)
            out to msg
        }
    }

    /** Display width and height (rotation applied), or 0x0 if unknown. */
    private fun videoSize(ctx: Context, uri: Uri): Pair<Int, Int> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) h to w else w to h
        } catch (e: Exception) {
            0 to 0
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * Target size: e.g. 1 GB -> 100 MB. The bit rate is calculated from the video's length
     * (target bits / seconds, minus sound), and the resolution is lowered to match, using H.265.
     */
    fun compressVideoToSize(ctx: Context, input: ToolInput, targetBytes: Long) {
        run(ctx, input.name, "Compress video · target ${Storage.formatBytes(targetBytes)}") { id ->
            val out = Storage.unique(Storage.dir(ctx, "Compressed"), input.name.substringBeforeLast('.') + "_small.mp4")
            val (size, durationSec) = withContext(Dispatchers.IO) { videoSize(ctx, input.uri) to videoDuration(ctx, input.uri) }
            if (durationSec <= 0.5) throw IOException("Couldn't read the video's length")
            val audioBits = 128_000.0
            // 4% margin for the MP4 container and encoder overshoot.
            val videoBitrate = ((targetBytes * 8 * 0.96) / durationSec - audioBits).toInt().coerceAtLeast(90_000)
            val height = when {
                videoBitrate < 300_000 -> 360
                videoBitrate < 700_000 -> 480
                videoBitrate < 1_600_000 -> 720
                else -> 1080
            }
            transcode(ctx, input.uri, out, height, videoBitrate, MimeTypes.VIDEO_H265, size) { p -> update(id) { it.copy(progress = p) } }
            val before = if (input.size > 0) input.size else 0L
            val after = out.length()
            val note = if (videoBitrate <= 90_000) " · target too small for this length, used the lowest quality" else ""
            out to ((if (before > 0) "${Storage.formatBytes(before)} → " else "") + Storage.formatBytes(after) + " · ${height}p" + note)
        }
    }

    private fun videoDuration(ctx: Context, uri: Uri): Double {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
        } catch (e: Exception) {
            0.0
        } finally {
            runCatching { r.release() }
        }
    }

    private suspend fun transcode(ctx: Context, input: Uri, out: File, preset: VideoPreset, size: Pair<Int, Int>, onProgress: (Float) -> Unit) =
        transcode(ctx, input, out, preset.height, preset.bitrate, preset.mime, size, onProgress)

    private suspend fun transcode(
        ctx: Context, input: Uri, out: File, targetHeight: Int, bitrate: Int, mime: String,
        size: Pair<Int, Int>, onProgress: (Float) -> Unit,
    ) =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val encoders = DefaultEncoderFactory.Builder(ctx.applicationContext)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                    .setEnableFallback(true)
                    .build()
                val handler = Handler(Looper.getMainLooper())
                val transformer = Transformer.Builder(ctx.applicationContext)
                    .setVideoMimeType(mime)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoders)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            out.delete()
                            if (cont.isActive) cont.resumeWithException(IOException("Compression failed: ${exportException.message}"))
                        }
                    })
                    .build()

                // Only shrink, never upscale. The short side becomes the preset's "p" value,
                // so portrait reels and landscape videos both keep their shape.
                val effects = mutableListOf<Effect>()
                val (w, h) = size
                val short = minOf(w, h)
                if (short > targetHeight) {
                    val scale = targetHeight.toDouble() / short
                    val nw = ((w * scale) / 2).toInt() * 2
                    val nh = ((h * scale) / 2).toInt() * 2
                    effects += Presentation.createForWidthAndHeight(nw, nh, Presentation.LAYOUT_SCALE_TO_FIT)
                } else if (short == 0) {
                    effects += Presentation.createForHeight(targetHeight)
                }
                val item = EditedMediaItem.Builder(MediaItem.fromUri(input))
                    .setEffects(Effects(emptyList<AudioProcessor>(), effects))
                    .build()
                transformer.start(item, out.absolutePath)

                val holder = ProgressHolder()
                val tick = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        handler.postDelayed(this, 500)
                    }
                }
                handler.post(tick)
                cont.invokeOnCancellation {
                    handler.post {
                        transformer.cancel()
                        out.delete()
                    }
                }
            }
        }

    // ---------- images ----------

    /** Shrinks photos: resized so the long side is at most [maxSide] and saved as JPEG / WebP at [quality]. */
    fun compressImages(ctx: Context, inputs: List<ToolInput>, maxSide: Int, quality: Int, webp: Boolean) {
        run(ctx, "${inputs.size} images", "Compress images · ${if (webp) "WebP" else "JPEG"} $quality%") { id ->
            val dir = Storage.dir(ctx, "Compressed")
            var before = 0L
            var after = 0L
            var last: File = dir
            inputs.forEachIndexed { i, inp ->
                val bmp = withContext(Dispatchers.IO) { decodeScaled(ctx, inp.uri, maxSide) } ?: return@forEachIndexed
                val ext = if (webp) "webp" else "jpg"
                val out = Storage.unique(dir, inp.name.substringBeforeLast('.') + "_small." + ext)
                withContext(Dispatchers.IO) {
                    FileOutputStream(out).use { o ->
                        val fmt = when {
                            !webp -> android.graphics.Bitmap.CompressFormat.JPEG
                            android.os.Build.VERSION.SDK_INT >= 30 -> android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
                            else -> @Suppress("DEPRECATION") android.graphics.Bitmap.CompressFormat.WEBP
                        }
                        bmp.compress(fmt, quality.coerceIn(10, 100), o)
                    }
                    bmp.recycle()
                }
                before += maxOf(inp.size, 0L)
                after += out.length()
                last = out
                Storage.scan(ctx, out)
                update(id) { it.copy(progress = (i + 1f) / inputs.size) }
            }
            last to (if (before > 0) "${Storage.formatBytes(before)} → ${Storage.formatBytes(after)}" else Storage.formatBytes(after))
        }
    }

    /** Decodes with EXIF rotation applied and scales down so the long side is <= maxSide. */
    private fun decodeScaled(ctx: Context, uri: Uri, maxSide: Int): android.graphics.Bitmap? = runCatching {
        val src = android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)
        android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val long = maxOf(w, h)
            if (long > maxSide) {
                val scale = maxSide.toDouble() / long
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            }
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull()

    // ---------- archives ----------

    fun compressFiles(ctx: Context, inputs: List<ToolInput>, name: String, format: ArchiveFormat, password: String?) {
        val base = Storage.sanitize(name.ifBlank { "DDM_archive" }).removeSuffix(".${format.ext}")
        run(ctx, "$base.${format.ext}", "Compress · ${format.label}") { id ->
            val out = Storage.unique(Storage.dir(ctx, "Compressed"), "$base.${format.ext}")
            Archives.create(inputs, out, format, password?.takeIf { it.isNotEmpty() }) { p -> update(id) { it.copy(progress = p) } }
            val before = inputs.sumOf { maxOf(it.size, 0L) }
            val msg = if (before > 0) "${inputs.size} files · ${Storage.formatBytes(before)} → ${Storage.formatBytes(out.length())}"
            else Storage.formatBytes(out.length())
            out to msg
        }
    }

    fun extract(ctx: Context, input: ToolInput, password: String?) {
        run(ctx, input.name, "Extract") { id ->
            val dest = Archives.extractInput(ctx, input, password?.takeIf { it.isNotEmpty() }) { p -> update(id) { it.copy(progress = p) } }
            dest to "Extracted to ${Storage.displayPath(dest.absolutePath)}"
        }
    }

    // ---------- checksums ----------

    suspend fun checksums(file: File): Map<String, String> = withContext(Dispatchers.IO) {
        val algos = listOf("MD5", "SHA-1", "SHA-256")
        val digests = algos.map { MessageDigest.getInstance(it) }
        FileInputStream(file).use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digests.forEach { it.update(buf, 0, n) }
            }
        }
        algos.zip(digests).associate { (a, d) -> a to d.digest().joinToString("") { b -> "%02x".format(b) } }
    }
}

/** ZIP / 7z creation (maximum compression, optional 7z password) and safe extraction. */
object Archives {
    private const val BUF = 256 * 1024

    suspend fun create(inputs: List<ToolInput>, out: File, format: ArchiveFormat, password: String?, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val total = inputs.sumOf { maxOf(it.size, 1L) }.toDouble()
            var done = 0L
            val used = HashSet<String>()
            fun entryName(n: String): String {
                if (used.add(n)) return n
                val base = n.substringBeforeLast('.', n)
                val ext = if (n.contains('.')) "." + n.substringAfterLast('.') else ""
                var i = 1
                while (!used.add("$base ($i)$ext")) i++
                return "$base ($i)$ext"
            }
            try {
                when (format) {
                    ArchiveFormat.ZIP -> ZipOutputStream(BufferedOutputStream(FileOutputStream(out), BUF)).use { zip ->
                        zip.setLevel(Deflater.BEST_COMPRESSION)
                        for (inp in inputs) {
                            zip.putNextEntry(ZipEntry(entryName(inp.name)))
                            inp.open().use { s ->
                                val buf = ByteArray(BUF)
                                while (true) {
                                    val n = s.read(buf)
                                    if (n < 0) break
                                    zip.write(buf, 0, n)
                                    done += n
                                    onProgress((done / total).toFloat().coerceIn(0f, 1f))
                                }
                            }
                            zip.closeEntry()
                        }
                    }
                    ArchiveFormat.SEVEN_Z -> {
                        val sz = if (password != null) SevenZOutputFile(out, password.toCharArray()) else SevenZOutputFile(out)
                        sz.use { o ->
                            // LZMA2 preset 6: strong compression that still fits in phone memory.
                            o.setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(6))))
                            for (inp in inputs) {
                                val e = SevenZArchiveEntry()
                                e.name = entryName(inp.name)
                                o.putArchiveEntry(e)
                                inp.open().use { s ->
                                    val buf = ByteArray(BUF)
                                    while (true) {
                                        val n = s.read(buf)
                                        if (n < 0) break
                                        o.write(buf, 0, n)
                                        done += n
                                        onProgress((done / total).toFloat().coerceIn(0f, 1f))
                                    }
                                }
                                o.closeArchiveEntry()
                            }
                            o.finish()
                        }
                    }
                }
            } catch (e: Throwable) {
                out.delete()
                throw e
            }
        }

    /** Extracts a downloaded archive next to the other extracted files. */
    suspend fun extract(ctx: Context, file: File): File = extractInput(ctx, Tools.inputFromFile(file), null) {}

    suspend fun extractInput(ctx: Context, input: ToolInput, password: String?, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val lower = input.name.lowercase()
            val baseName = lower.removeSuffix(".gz").removeSuffix(".tar").removeSuffix(".tgz").removeSuffix(".zip").removeSuffix(".7z")
            val dest = Storage.unique(Storage.dir(ctx, "Extracted"), Storage.sanitize(input.name.take(baseName.length).ifBlank { "archive" }))
            dest.mkdirs()
            val destRoot = dest.canonicalPath + File.separator
            val total = maxOf(input.size, 1L).toDouble()
            var count = 0L

            fun target(entry: String): File {
                val f = File(dest, entry)
                // Blocks "zip slip": entries like ../../evil can't escape the folder.
                if (!f.canonicalPath.startsWith(destRoot)) throw IOException("Unsafe path in archive: $entry")
                return f
            }

            fun copy(input2: InputStream, f: File) {
                f.parentFile?.mkdirs()
                FileOutputStream(f).use { out -> input2.copyTo(out, BUF) }
            }

            try {
                when {
                    lower.endsWith(".zip") -> ZipInputStream(BufferedInputStream(input.open(), BUF)).use { zin ->
                        while (true) {
                            val e = zin.nextEntry ?: break
                            val f = target(e.name)
                            if (e.isDirectory) f.mkdirs() else copy(zin, f)
                            count++
                            onProgress((count / 50f).coerceAtMost(0.95f))
                        }
                    }
                    lower.endsWith(".7z") -> {
                        // 7z needs random access: copy content:// inputs to a temp file first.
                        val src = if (input.uri.scheme == "file") File(input.uri.path ?: "") else {
                            File(ctx.cacheDir, "x_${System.currentTimeMillis()}.7z").also { tmp ->
                                input.open().use { s -> tmp.outputStream().use { s.copyTo(it) } }
                            }
                        }
                        try {
                            val builder = SevenZFile.builder().setFile(src)
                            if (password != null) builder.setPassword(password.toCharArray())
                            builder.get().use { z ->
                                var read = 0L
                                while (true) {
                                    val e = z.nextEntry ?: break
                                    val f = target(e.name)
                                    if (e.isDirectory) {
                                        f.mkdirs()
                                        continue
                                    }
                                    f.parentFile?.mkdirs()
                                    FileOutputStream(f).use { out ->
                                        val buf = ByteArray(BUF)
                                        while (true) {
                                            val n = z.read(buf, 0, buf.size)
                                            if (n < 0) break
                                            out.write(buf, 0, n)
                                            read += n
                                            onProgress((read / total).toFloat().coerceIn(0f, 0.99f))
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (input.uri.scheme != "file") src.delete()
                        }
                    }
                    lower.endsWith(".tar") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> {
                        val raw = BufferedInputStream(input.open(), BUF)
                        val stream = if (lower.endsWith(".tar")) raw else GzipCompressorInputStream(raw)
                        TarArchiveInputStream(stream).use { tin ->
                            while (true) {
                                val e = tin.nextEntry ?: break
                                val f = target(e.name)
                                if (e.isDirectory) f.mkdirs() else if (e.isFile) copy(tin, f)
                            }
                        }
                    }
                    lower.endsWith(".gz") -> GzipCompressorInputStream(BufferedInputStream(input.open(), BUF)).use { g ->
                        copy(g, target(input.name.removeSuffix(".gz").removeSuffix(".GZ")))
                    }
                    else -> throw IOException("Supported: ZIP, 7z, TAR, TAR.GZ and GZ")
                }
            } catch (e: Throwable) {
                dest.deleteRecursively()
                throw e
            }
            onProgress(1f)
            dest
        }
}
