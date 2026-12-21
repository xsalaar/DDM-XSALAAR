package com.dedseec.ddm.engine

import android.content.Context
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Runs the FFmpeg that ships with the video engine (MP3 conversion, trimming, GIFs).
 * Arguments are passed as a list (no shell), so file names can't inject commands.
 */
object Ffmpeg {
    private fun binary(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so")

    private fun libPath(ctx: Context): String {
        val packages = File(ctx.noBackupFilesDir, "youtubedl-android/packages")
        return listOf("python", "ffmpeg").joinToString(":") { File(packages, "$it/usr/lib").absolutePath }
    }

    fun available(ctx: Context) = binary(ctx).exists() && MediaEngine.ready.value

    private val timeRe = Regex("""time=(\d+):(\d+):(\d+(?:\.\d+)?)""")

    /** Runs FFmpeg; progress is 0..1 when the media duration is known. */
    private suspend fun exec(ctx: Context, args: List<String>, durationSec: Double, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            if (!available(ctx)) throw IOException("Video engine is still starting. Try again in a moment.")
            val pb = ProcessBuilder(listOf(binary(ctx).absolutePath, "-hide_banner", "-nostdin") + args)
            pb.environment()["LD_LIBRARY_PATH"] = libPath(ctx)
            pb.environment()["TMPDIR"] = ctx.cacheDir.absolutePath
            pb.redirectErrorStream(true)
            val p = pb.start()
            val tail = ArrayDeque<String>()
            try {
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!currentCoroutineContext().isActive) break
                        tail.addLast(line)
                        if (tail.size > 8) tail.removeFirst()
                        timeRe.find(line)?.let { m ->
                            val t = m.groupValues[1].toDouble() * 3600 + m.groupValues[2].toDouble() * 60 + m.groupValues[3].toDouble()
                            if (durationSec > 0) onProgress((t / durationSec).toFloat().coerceIn(0f, 1f))
                        }
                    }
                }
                val code = p.waitFor()
                if (!currentCoroutineContext().isActive) throw IOException("Cancelled")
                if (code != 0) throw IOException("FFmpeg failed: " + tail.lastOrNull { it.isNotBlank() }.orEmpty().take(160))
            } finally {
                p.destroy()
            }
        }

    private fun durationSec(input: File): Double {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(input.absolutePath)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
        } catch (e: Exception) {
            0.0
        } finally {
            runCatching { r.release() }
        }
    }

    /** FFmpeg needs a real file path: picked content:// files are copied to the cache first. */
    private suspend fun localCopy(ctx: Context, input: ToolInput): Pair<File, Boolean> = withContext(Dispatchers.IO) {
        if (input.uri.scheme == "file") {
            val f = File(input.uri.path ?: "")
            if (f.isFile && Storage.isOwned(ctx, f)) return@withContext f to false
        }
        val tmp = File(ctx.cacheDir, "ff_${System.currentTimeMillis()}_" + Storage.sanitize(input.name))
        input.open().use { s -> tmp.outputStream().use { s.copyTo(it) } }
        tmp to true
    }

    private fun out(ctx: Context, input: ToolInput, suffix: String, ext: String): File =
        Storage.unique(Storage.dir(ctx, "Converted"), input.name.substringBeforeLast('.') + suffix + "." + ext)

    /**
     * Copies a video / audio file without its metadata (location, device, dates, titles, chapters).
     * Streams are copied untouched (no quality loss, very fast).
     */
    suspend fun stripMetadata(ctx: Context, input: File, output: File) {
        exec(
            ctx,
            listOf(
                "-y", "-i", input.absolutePath, "-map", "0", "-c", "copy",
                "-map_metadata", "-1", "-map_metadata:s", "-1", "-map_chapters", "-1",
                "-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact",
                output.absolutePath,
            ),
            durationSec(input),
        ) {}
    }

    fun toMp3(ctx: Context, input: ToolInput, kbps: Int) {
        Tools.run(ctx, input.name, "Convert to MP3 · ${kbps}k") { id ->
            val (src, temp) = localCopy(ctx, input)
            try {
                val o = out(ctx, input, "", "mp3")
                exec(ctx, listOf("-y", "-i", src.absolutePath, "-vn", "-c:a", "libmp3lame", "-b:a", "${kbps}k", o.absolutePath), durationSec(src)) { p ->
                    Tools.update(id) { it.copy(progress = p) }
                }
                o to Storage.formatBytes(o.length())
            } finally {
                if (temp) src.delete()
            }
        }
    }

    /** Smaller audio: re-encodes to AAC at a low bit rate (64 kbps ≈ 1/5 of a 320 kbps MP3). */
    fun compressAudio(ctx: Context, input: ToolInput, kbps: Int) {
        Tools.run(ctx, input.name, "Compress audio · AAC ${kbps}k") { id ->
            val (src, temp) = localCopy(ctx, input)
            try {
                val o = out(ctx, input, "_small", "m4a")
                exec(ctx, listOf("-y", "-i", src.absolutePath, "-vn", "-c:a", "aac", "-b:a", "${kbps}k", o.absolutePath), durationSec(src)) { p ->
                    Tools.update(id) { it.copy(progress = p) }
                }
                val before = src.length()
                o to "${Storage.formatBytes(before)} → ${Storage.formatBytes(o.length())}"
            } finally {
                if (temp) src.delete()
            }
        }
    }

    /** Fast trim without re-encoding (cuts at the nearest keyframe). */
    fun trim(ctx: Context, input: ToolInput, startSec: Double, endSec: Double) {
        require(endSec > startSec && startSec >= 0) { "End must be after start" }
        Tools.run(ctx, input.name, "Trim ${fmt(startSec)}–${fmt(endSec)}") { id ->
            val (src, temp) = localCopy(ctx, input)
            try {
                val ext = Storage.ext(input.name).ifBlank { "mp4" }
                val o = out(ctx, input, "_trim", ext)
                exec(
                    ctx,
                    listOf("-y", "-ss", String.format(java.util.Locale.US, "%.3f", startSec), "-to", String.format(java.util.Locale.US, "%.3f", endSec), "-i", src.absolutePath,
                        "-c", "copy", "-avoid_negative_ts", "make_zero", o.absolutePath),
                    endSec - startSec,
                ) { p -> Tools.update(id) { it.copy(progress = p) } }
                o to Storage.formatBytes(o.length())
            } finally {
                if (temp) src.delete()
            }
        }
    }

    /** High-quality GIF (palette method). Max 20 seconds. */
    fun toGif(ctx: Context, input: ToolInput, startSec: Double, seconds: Double, width: Int, fps: Int) {
        val dur = seconds.coerceIn(0.5, 20.0)
        Tools.run(ctx, input.name, "Make GIF · ${width}px · ${fps}fps") { id ->
            val (src, temp) = localCopy(ctx, input)
            try {
                val o = out(ctx, input, "", "gif")
                val filter = "fps=$fps,scale=$width:-1:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer"
                exec(
                    ctx,
                    listOf("-y", "-ss", String.format(java.util.Locale.US, "%.3f", startSec), "-t", String.format(java.util.Locale.US, "%.3f", dur), "-i", src.absolutePath,
                        "-vf", filter, "-loop", "0", o.absolutePath),
                    dur,
                ) { p -> Tools.update(id) { it.copy(progress = p) } }
                o to Storage.formatBytes(o.length())
            } finally {
                if (temp) src.delete()
            }
        }
    }

    private fun fmt(s: Double) = "%d:%02d".format((s / 60).toInt(), (s % 60).toInt())
}
