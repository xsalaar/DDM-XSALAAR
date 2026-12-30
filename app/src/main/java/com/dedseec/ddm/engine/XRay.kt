package com.dedseec.ddm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * X-ray: look inside a file *before* downloading it.
 *
 * Nothing is downloaded in full. Archive formats keep a table of contents, and that is all X-ray
 * fetches, with small HTTP range requests (a ZIP's directory sits at the very end, a 7z's header at
 * the end too, a RAR's file headers sit between the files and are hopped across). A 4 GB ZIP is
 * usually listed after reading well under 1 MB.
 *
 * When the server refuses range requests, the formats that can be read from the start (ZIP, TAR and
 * compressed TAR) are streamed instead, up to a hard cap, and whatever was listed by then is shown.
 *
 * Supported: ZIP and everything built on it (APK, JAR, DOCX, EPUB…), 7z, RAR 4 and RAR 5, TAR,
 * TAR.GZ/XZ/BZ2, ISO images, torrents and magnet links, and Windows setup files (the installer type
 * is identified, and 7z / RAR / ZIP self-extractors are listed).
 */
data class XEntry(
    val path: String,
    /** Unpacked size, -1 if unknown. */
    val size: Long,
    /** Size inside the archive, -1 if unknown. */
    val packed: Long = -1,
    val dir: Boolean = false,
    val encrypted: Boolean = false,
    /** Epoch millis, 0 if unknown. */
    val time: Long = 0,
)

data class XRayResult(
    val format: String,
    val entries: List<XEntry>,
    /** Facts about the file itself (architecture, signer present, trackers…). */
    val details: List<Pair<String, String>> = emptyList(),
    /** Neutral remarks ("Listing stopped early…"). */
    val notes: List<String> = emptyList(),
    /** Things worth a second look before downloading. */
    val warnings: List<String> = emptyList(),
    /** True when there were more entries than were listed. */
    val truncated: Boolean = false,
    /** How many bytes X-ray actually fetched. */
    val bytesRead: Long = 0,
) {
    val files: Int get() = entries.count { !it.dir }
    val folders: Int get() = entries.count { it.dir }
    val totalSize: Long get() = entries.filter { !it.dir && it.size > 0 }.sumOf { it.size }
}

class XRayException(message: String) : IOException(message)

object XRay {

    enum class Kind { ZIP, SEVEN_Z, RAR, TAR, TAR_GZ, TAR_XZ, TAR_BZ2, ISO, EXE, MSI, TORRENT, MAGNET }

    private val ZIP_FAMILY = setOf(
        "zip", "apk", "apks", "xapk", "apkm", "aab", "jar", "aar", "war", "ear", "ipa", "docx", "xlsx", "pptx",
        "odt", "ods", "odp", "epub", "cbz", "whl", "nupkg", "vsix", "crx", "xpi", "kmz", "3mf", "sketch", "mcpack", "mcworld",
    )

    /** Biggest number of rows kept; a listing past this is marked truncated. */
    private const val MAX_ENTRIES = 5_000

    /** Range-read budget. Plenty for a table of contents; a safety stop if a file is strange. */
    private const val MAX_REQUESTS = 400
    private const val MAX_RANGE_BYTES = 32L * 1024 * 1024

    /** How much may be streamed from the start when the server won't do range requests. */
    private const val MAX_STREAM_BYTES = 24L * 1024 * 1024

    private const val BLOCK = 64 * 1024

    /** What X-ray can do for this file, or null if it has nothing to show. */
    fun kindFor(name: String, mime: String?, type: Links.Type): Kind? {
        // MEGA files are encrypted on the server, so their bytes can't be read in place.
        if (type == Links.Type.MEGA || type == Links.Type.YOUTUBE || type == Links.Type.SOCIAL) return null
        if (type == Links.Type.MAGNET) return Kind.MAGNET
        if (type == Links.Type.TORRENT_FILE) return Kind.TORRENT
        val n = name.lowercase(Locale.ROOT).substringBefore('?')
        val ext = n.substringAfterLast('.', "")
        return when {
            n.endsWith(".tar.gz") || ext == "tgz" -> Kind.TAR_GZ
            n.endsWith(".tar.xz") || ext == "txz" -> Kind.TAR_XZ
            n.endsWith(".tar.bz2") || ext == "tbz2" || ext == "tbz" -> Kind.TAR_BZ2
            ext == "tar" -> Kind.TAR
            ext in ZIP_FAMILY -> Kind.ZIP
            ext == "7z" -> Kind.SEVEN_Z
            ext == "rar" || ext == "cbr" -> Kind.RAR
            ext == "iso" -> Kind.ISO
            ext == "exe" -> Kind.EXE
            ext == "msi" -> Kind.MSI
            ext == "torrent" -> Kind.TORRENT
            else -> when (mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()) {
                "application/zip", "application/x-zip-compressed", "application/vnd.android.package-archive",
                "application/java-archive", "application/epub+zip" -> Kind.ZIP
                "application/x-7z-compressed" -> Kind.SEVEN_Z
                "application/vnd.rar", "application/x-rar-compressed", "application/x-rar" -> Kind.RAR
                "application/x-tar" -> Kind.TAR
                "application/x-iso9660-image" -> Kind.ISO
                "application/x-bittorrent" -> Kind.TORRENT
                "application/x-msdownload", "application/x-dosexec", "application/vnd.microsoft.portable-executable" -> Kind.EXE
                "application/x-msi", "application/x-ole-storage" -> Kind.MSI
                else -> null
            }
        }
    }

    fun label(kind: Kind): String = when (kind) {
        Kind.ZIP -> "ZIP"
        Kind.SEVEN_Z -> "7-Zip"
        Kind.RAR -> "RAR"
        Kind.TAR -> "TAR"
        Kind.TAR_GZ -> "TAR.GZ"
        Kind.TAR_XZ -> "TAR.XZ"
        Kind.TAR_BZ2 -> "TAR.BZ2"
        Kind.ISO -> "Disc image"
        Kind.EXE -> "Setup / program"
        Kind.MSI -> "Windows Installer"
        Kind.TORRENT -> "Torrent"
        Kind.MAGNET -> "Magnet"
    }

    /**
     * Reads the table of contents. [size] and [ranged] come from the popup's probe: range reading
     * needs both, and without them only the formats that can be streamed are tried.
     */
    suspend fun inspect(
        url: String,
        name: String,
        mime: String?,
        type: Links.Type,
        size: Long,
        ranged: Boolean,
        headers: Map<String, String>,
    ): XRayResult = withContext(Dispatchers.IO) {
        val kind = kindFor(name, mime, type) ?: throw XRayException("X-ray can't look inside this kind of file.")
        val client = DownloadEngine.client()
        val raw = when (kind) {
            Kind.MAGNET -> magnet(url)
            Kind.TORRENT -> torrentUrl(client, url, headers)
            else -> {
                val canRange = ranged && size > 0
                if (canRange) {
                    val src = RangeSource(client, url, headers, size)
                    val r = when (kind) {
                        Kind.ZIP -> zip(src, 0)
                        Kind.SEVEN_Z -> sevenZ(src, 0)
                        Kind.RAR -> rar(src, 0)
                        Kind.TAR -> tarRanged(src)
                        Kind.ISO -> iso(src)
                        Kind.EXE -> exe(src)
                        Kind.MSI -> msi(src)
                        Kind.TAR_GZ, Kind.TAR_XZ, Kind.TAR_BZ2 -> null
                        else -> null
                    }
                    r?.copy(bytesRead = src.fetched) ?: streamed(client, url, headers, kind)
                } else {
                    streamed(client, url, headers, kind)
                }
            }
        }
        coroutineContext.ensureActive()
        withWarnings(raw, size)
    }

    // ------------------------------------------------------------------------------------------
    // Range reading
    // ------------------------------------------------------------------------------------------

    /** Random access to a remote file, in cached 64 KB blocks, with a hard request budget. */
    private class RangeSource(
        private val client: OkHttpClient,
        private val url: String,
        private val headers: Map<String, String>,
        val size: Long,
    ) {
        private val cache = object : LinkedHashMap<Long, ByteArray>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = this.size > 96
        }
        var fetched = 0L
            private set
        private var requests = 0

        private fun block(index: Long): ByteArray {
            cache[index]?.let { return it }
            if (requests >= MAX_REQUESTS || fetched >= MAX_RANGE_BYTES) {
                throw XRayException("This file's table of contents is unusually large, so X-ray stopped reading.")
            }
            val start = index * BLOCK
            if (start >= size) return ByteArray(0)
            val end = minOf(size, start + BLOCK) - 1
            requests++
            val b = Request.Builder().url(url)
            headers.forEach { (k, v) -> runCatching { b.header(k, v) } }
            if (headers.keys.none { it.equals("User-Agent", true) }) b.header("User-Agent", UA)
            b.header("Range", "bytes=$start-$end")
            b.header("Accept-Encoding", "identity")
            val data = client.newCall(b.build()).execute().use { r ->
                if (r.code != 206) {
                    throw XRayException(
                        if (r.isSuccessful) "The server won't send parts of this file, so X-ray can't look inside without downloading it all."
                        else "The server answered ${r.code}."
                    )
                }
                val body = r.body ?: throw XRayException("The server sent nothing back.")
                val want = (end - start + 1).toInt()
                val out = ByteArray(want)
                var got = 0
                body.byteStream().use { s ->
                    while (got < want) {
                        val n = s.read(out, got, want - got)
                        if (n < 0) break
                        got += n
                    }
                }
                if (got < want) out.copyOf(got) else out
            }
            fetched += data.size
            cache[index] = data
            return data
        }

        /** Up to [len] bytes from [pos]; fewer only at the end of the file. */
        fun read(pos: Long, len: Int): ByteArray {
            if (pos < 0 || pos >= size || len <= 0) return ByteArray(0)
            val n = minOf(len.toLong(), size - pos).toInt()
            val out = ByteArray(n)
            var done = 0
            while (done < n) {
                val p = pos + done
                val blk = block(p / BLOCK)
                val off = (p % BLOCK).toInt()
                if (off >= blk.size) break
                val c = minOf(n - done, blk.size - off)
                System.arraycopy(blk, off, out, done, c)
                done += c
            }
            return if (done < n) out.copyOf(done) else out
        }

        fun readFully(pos: Long, len: Int): ByteArray {
            val b = read(pos, len)
            if (b.size < len) throw XRayException("The file ended sooner than its header says. It may be damaged or still uploading.")
            return b
        }

        /** A read-only channel over the remote file, starting at [base] (for self-extracting setups). */
        fun channel(base: Long = 0): SeekableByteChannel = object : SeekableByteChannel {
            private var p = 0L
            private var open = true
            override fun read(dst: ByteBuffer): Int {
                val len = minOf(dst.remaining().toLong(), size - base - p).toInt()
                if (len <= 0) return -1
                val b = this@RangeSource.read(base + p, len)
                if (b.isEmpty()) return -1
                dst.put(b)
                p += b.size
                return b.size
            }
            override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()
            override fun position(): Long = p
            override fun position(newPosition: Long): SeekableByteChannel { p = newPosition; return this }
            override fun size(): Long = size - base
            override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
            override fun isOpen(): Boolean = open
            override fun close() { open = false }
        }
    }

    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
    private fun u64(b: ByteArray, o: Int): Long = u32(b, o) or (u32(b, o + 4) shl 32)

    private fun indexOf(hay: ByteArray, needle: ByteArray, from: Int = 0): Int {
        if (needle.isEmpty() || hay.size < needle.size) return -1
        outer@ for (i in from..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun dosTime(time: Int, date: Int): Long {
        if (date == 0) return 0
        return runCatching {
            Calendar.getInstance().apply {
                clear()
                set(((date shr 9) and 0x7F) + 1980, ((date shr 5) and 0x0F) - 1, date and 0x1F,
                    (time shr 11) and 0x1F, (time shr 5) and 0x3F, (time and 0x1F) * 2)
            }.timeInMillis
        }.getOrDefault(0L)
    }

    private fun decodeName(b: ByteArray, utf8: Boolean): String {
        if (utf8) return String(b, Charsets.UTF_8)
        val s = String(b, Charsets.UTF_8)
        // Old Windows tools write names in a DOS code page; a broken UTF-8 decode shows U+FFFD.
        return if (s.contains('\uFFFD')) String(b, Charsets.ISO_8859_1) else s
    }

    // ------------------------------------------------------------------------------------------
    // ZIP (central directory at the end; works for self-extracting setups with a ZIP inside too)
    // ------------------------------------------------------------------------------------------

    private fun zip(src: RangeSource, @Suppress("SameParameterValue") minStart: Long): XRayResult? {
        val tailLen = minOf(src.size, 65_557L + 22).toInt()
        val tailPos = src.size - tailLen
        val tail = src.readFully(tailPos, tailLen)
        var e = -1
        for (i in tail.size - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() && tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()) { e = i; break }
        }
        if (e < 0) return null
        val eocdAbs = tailPos + e
        var total = u16(tail, e + 10).toLong()
        var cdSize = u32(tail, e + 12)
        var cdOffset = u32(tail, e + 16)
        var zip64At = -1L
        if (total == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            // ZIP64: a locator sits just before the end record and points at the real numbers.
            val loc = src.read(eocdAbs - 20, 20)
            if (loc.size == 20 && u32(loc, 0) == 0x07064b50L) {
                val at = u64(loc, 8)
                fun read64(pos: Long): Boolean {
                    val z = src.read(pos, 56)
                    if (z.size < 56 || u32(z, 0) != 0x06064b50L) return false
                    total = u64(z, 32); cdSize = u64(z, 40); cdOffset = u64(z, 48); zip64At = pos
                    return true
                }
                if (!read64(at)) read64(eocdAbs - 20 - 56)
            }
        }
        // Self-extracting archives have a program in front, which shifts every offset.
        val endOfCd = if (zip64At >= 0) zip64At else eocdAbs
        var cdStart = cdOffset
        val probe = src.read(cdStart, 4)
        if (probe.size < 4 || u32(probe, 0) != 0x02014b50L) {
            cdStart = endOfCd - cdSize
            val p2 = src.read(cdStart, 4)
            if (cdStart < minStart || p2.size < 4 || u32(p2, 0) != 0x02014b50L) {
                if (total == 0L) return XRayResult("ZIP", emptyList(), notes = listOf("The archive is empty."))
                throw XRayException("This ZIP's table of contents is damaged.")
            }
        }
        val limit = minOf(cdSize, 24L * 1024 * 1024)
        val cd = src.readFully(cdStart, limit.toInt())
        val out = ArrayList<XEntry>()
        var o = 0
        var encryptedAny = false
        while (o + 46 <= cd.size && out.size < MAX_ENTRIES) {
            if (u32(cd, o) != 0x02014b50L) break
            val flags = u16(cd, o + 8)
            val time = u16(cd, o + 12)
            val date = u16(cd, o + 14)
            var csize = u32(cd, o + 20)
            var usize = u32(cd, o + 24)
            val nameLen = u16(cd, o + 28)
            val extraLen = u16(cd, o + 30)
            val commentLen = u16(cd, o + 32)
            if (o + 46 + nameLen + extraLen > cd.size) break
            val name = decodeName(cd.copyOfRange(o + 46, o + 46 + nameLen), flags and 0x0800 != 0)
            // ZIP64 sizes live in the extra field when the 32-bit ones are maxed out.
            var x = o + 46 + nameLen
            val xEnd = x + extraLen
            var aes = false
            while (x + 4 <= xEnd) {
                val id = u16(cd, x)
                val len = u16(cd, x + 2)
                val d = x + 4
                if (id == 0x0001) {
                    var q = d
                    if (usize == 0xFFFFFFFFL && q + 8 <= d + len) { usize = u64(cd, q); q += 8 }
                    if (csize == 0xFFFFFFFFL && q + 8 <= d + len) { csize = u64(cd, q) }
                } else if (id == 0x9901) aes = true
                x = d + len
            }
            val enc = flags and 0x0001 != 0 || aes
            if (enc) encryptedAny = true
            out += XEntry(name, usize, csize, dir = name.endsWith("/"), encrypted = enc, time = dosTime(time, date))
            o += 46 + nameLen + extraLen + commentLen
        }
        val truncated = out.size < total || limit < cdSize
        return XRayResult(
            "ZIP",
            out,
            notes = buildList {
                if (encryptedAny) add("Some files are password-protected; their names are visible, their contents need the password.")
            },
            truncated = truncated,
        )
    }

    // ------------------------------------------------------------------------------------------
    // 7z (signature header at the start, real header at the end; read with commons-compress)
    // ------------------------------------------------------------------------------------------

    private fun sevenZ(src: RangeSource, base: Long): XRayResult {
        val out = ArrayList<XEntry>()
        var truncated = false
        try {
            SevenZFile.builder().setSeekableByteChannel(src.channel(base)).get().use { z ->
                for (e in z.entries) {
                    if (out.size >= MAX_ENTRIES) { truncated = true; break }
                    val enc = runCatching { e.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true }.getOrDefault(false)
                    val t = runCatching { if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0L }.getOrDefault(0L)
                    out += XEntry(e.name ?: "(no name)", if (e.isDirectory) -1 else e.size, -1, e.isDirectory, enc, t)
                }
            }
        } catch (e: org.apache.commons.compress.PasswordRequiredException) {
            return XRayResult("7-Zip", emptyList(), notes = listOf("Even the file names are encrypted. You'll need the password to see what's inside."))
        }
        return XRayResult(
            "7-Zip", out, truncated = truncated,
            notes = if (out.any { it.encrypted }) listOf("Password-protected: the contents need the password.") else emptyList(),
        )
    }

    // ------------------------------------------------------------------------------------------
    // RAR 4 / RAR 5 (file headers between the files; each file's data is hopped over)
    // ------------------------------------------------------------------------------------------

    private val RAR5_SIG = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
    private val RAR4_SIG = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00)

    private fun rar(src: RangeSource, base: Long): XRayResult {
        val head = src.readFully(base, 8)
        return when {
            head.contentEquals(RAR5_SIG) -> rar5(src, base + 8)
            head.copyOf(7).contentEquals(RAR4_SIG) -> rar4(src, base + 7)
            else -> throw XRayException("This doesn't look like a RAR archive.")
        }
    }

    /** Reads a RAR5 variable-length number; returns value and the number of bytes used. */
    private fun vint(b: ByteArray, at: Int): Pair<Long, Int> {
        var v = 0L
        var shift = 0
        var i = at
        while (i < b.size && shift < 64) {
            val x = b[i].toInt() and 0xFF
            v = v or ((x and 0x7F).toLong() shl shift)
            i++
            if (x and 0x80 == 0) return v to (i - at)
            shift += 7
        }
        throw XRayException("This RAR header is damaged.")
    }

    private fun rar5(src: RangeSource, start: Long): XRayResult {
        val out = ArrayList<XEntry>()
        val notes = ArrayList<String>()
        var pos = start
        var truncated = false
        var solid = false
        var volume = false
        while (pos < src.size) {
            if (out.size >= MAX_ENTRIES) { truncated = true; break }
            val pre = src.read(pos, 4 + 3)
            if (pre.size < 5) break
            val (hsize, hsLen) = vint(pre, 4)
            if (hsize <= 0 || hsize > 2 * 1024 * 1024) throw XRayException("This RAR header is damaged.")
            val hdr = src.readFully(pos + 4 + hsLen, hsize.toInt())
            var i = 0
            val (htype, a) = vint(hdr, i); i += a
            val (hflags, b) = vint(hdr, i); i += b
            var extraSize = 0L
            var dataSize = 0L
            if (hflags and 0x01L != 0L) { val (v, n) = vint(hdr, i); extraSize = v; i += n }
            if (hflags and 0x02L != 0L) { val (v, n) = vint(hdr, i); dataSize = v; i += n }
            when (htype.toInt()) {
                1 -> { // main archive header
                    val (af, _) = vint(hdr, i)
                    volume = af and 0x01L != 0L
                    solid = af and 0x04L != 0L
                }
                2 -> { // file
                    val (ff, n1) = vint(hdr, i); i += n1
                    val (unp, n2) = vint(hdr, i); i += n2
                    val (_, n3) = vint(hdr, i); i += n3 // attributes
                    var mtime = 0L
                    if (ff and 0x02L != 0L) { mtime = u32(hdr, i) * 1000L; i += 4 }
                    if (ff and 0x04L != 0L) i += 4 // CRC32
                    val (_, n4) = vint(hdr, i); i += n4 // compression info
                    val (_, n5) = vint(hdr, i); i += n5 // host OS
                    val (nl, n6) = vint(hdr, i); i += n6
                    val name = String(hdr, i, minOf(nl.toInt(), hdr.size - i), Charsets.UTF_8)
                    // Encryption is recorded as an extra-area record of type 1.
                    var enc = false
                    if (extraSize > 0) {
                        var x = (hdr.size - extraSize).toInt().coerceAtLeast(0)
                        while (x < hdr.size) {
                            val (rs, r1) = runCatching { vint(hdr, x) }.getOrNull() ?: break
                            val (rt, _) = runCatching { vint(hdr, x + r1) }.getOrNull() ?: break
                            if (rt == 1L) enc = true
                            x += r1 + rs.toInt()
                            if (rs <= 0) break
                        }
                    }
                    val unknown = ff and 0x08L != 0L
                    out += XEntry(name, if (unknown || ff and 0x01L != 0L) -1 else unp, dataSize, ff and 0x01L != 0L, enc, mtime)
                }
                4 -> { // archive encryption header: everything after it is encrypted
                    return XRayResult("RAR 5", out, notes = listOf("Even the file names are encrypted. You'll need the password to see what's inside."))
                }
                5 -> break // end of archive
            }
            pos += 4 + hsLen + hsize + dataSize
        }
        if (solid) notes += "Solid archive: one damaged part can affect the files after it."
        if (volume) notes += "Part of a multi-part set: you'll need every part to extract it."
        if (out.any { it.encrypted }) notes += "Password-protected: the contents need the password."
        return XRayResult("RAR 5", out, notes = notes, truncated = truncated)
    }

    private fun rar4(src: RangeSource, start: Long): XRayResult {
        val out = ArrayList<XEntry>()
        val notes = ArrayList<String>()
        var pos = start
        var truncated = false
        while (pos + 7 <= src.size) {
            if (out.size >= MAX_ENTRIES) { truncated = true; break }
            val h = src.read(pos, 7)
            if (h.size < 7) break
            val type = h[2].toInt() and 0xFF
            val flags = u16(h, 3)
            val hsize = u16(h, 5)
            if (hsize < 7) throw XRayException("This RAR header is damaged.")
            var add = 0L
            when (type) {
                0x73 -> { // archive header
                    if (flags and 0x0080 != 0) {
                        return XRayResult("RAR", out, notes = listOf("Even the file names are encrypted. You'll need the password to see what's inside."))
                    }
                    if (flags and 0x0001 != 0) notes += "Part of a multi-part set: you'll need every part to extract it."
                    if (flags and 0x0008 != 0) notes += "Solid archive: one damaged part can affect the files after it."
                }
                0x74 -> { // file
                    val f = src.readFully(pos, hsize)
                    var pack = u32(f, 7)
                    var unp = u32(f, 11)
                    val ftime = u32(f, 20).toInt()
                    val nameSize = u16(f, 26)
                    var nameAt = 32
                    if (flags and 0x0100 != 0 && f.size >= 40) {
                        pack = pack or (u32(f, 32) shl 32)
                        unp = unp or (u32(f, 36) shl 32)
                        nameAt = 40
                    }
                    val raw = f.copyOfRange(nameAt, minOf(f.size, nameAt + nameSize))
                    // Unicode names: an ASCII form, a zero, then an encoded form. The ASCII part reads fine.
                    val z = raw.indexOf(0.toByte())
                    val name = decodeName(if (z >= 0) raw.copyOf(z) else raw, flags and 0x0200 != 0 && z < 0).replace('\\', '/')
                    val dir = flags and 0x00E0 == 0x00E0
                    out += XEntry(name, if (dir) -1 else unp, pack, dir, flags and 0x0004 != 0, dosTime(ftime and 0xFFFF, ftime ushr 16))
                    add = pack
                }
                0x7B -> break // end of archive
                else -> if (flags and 0x8000 != 0) add = u32(src.readFully(pos, 11), 7)
            }
            pos += hsize + add
        }
        if (out.any { it.encrypted }) notes += "Password-protected: the contents need the password."
        return XRayResult("RAR", out, notes = notes.distinct(), truncated = truncated)
    }

    // ------------------------------------------------------------------------------------------
    // TAR (512-byte headers, data hopped over)
    // ------------------------------------------------------------------------------------------

    private fun tarNumber(b: ByteArray, o: Int, len: Int): Long {
        if (b[o].toInt() and 0x80 != 0) { // base-256 for very large files
            var v = 0L
            for (i in 1 until len) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
            return v
        }
        val s = String(b, o, len, Charsets.US_ASCII).trim { it <= ' ' || it == '\u0000' }
        return s.toLongOrNull(8) ?: 0L
    }

    private fun tarString(b: ByteArray, o: Int, len: Int): String {
        var end = o
        while (end < o + len && b[end] != 0.toByte()) end++
        return String(b, o, end - o, Charsets.UTF_8)
    }

    private fun tarRanged(src: RangeSource): XRayResult {
        val out = ArrayList<XEntry>()
        var pos = 0L
        var longName: String? = null
        var truncated = false
        while (pos + 512 <= src.size) {
            if (out.size >= MAX_ENTRIES) { truncated = true; break }
            val h = src.readFully(pos, 512)
            if (h.all { it == 0.toByte() }) break
            val size = tarNumber(h, 124, 12)
            val flag = h[156].toInt().toChar()
            val dataBlocks = (size + 511) / 512 * 512
            when (flag) {
                'L' -> longName = String(src.readFully(pos + 512, minOf(size, 8192).toInt()), Charsets.UTF_8).trimEnd('\u0000')
                'x' -> {
                    val pax = String(src.readFully(pos + 512, minOf(size, 65536).toInt()), Charsets.UTF_8)
                    pax.lineSequence().firstOrNull { it.contains(" path=") }?.substringAfter(" path=")?.let { longName = it }
                }
                'g' -> Unit
                else -> {
                    val prefix = if (String(h, 257, 5, Charsets.US_ASCII) == "ustar") tarString(h, 345, 155) else ""
                    val base = tarString(h, 0, 100)
                    val name = longName ?: if (prefix.isNotEmpty()) "$prefix/$base" else base
                    longName = null
                    val dir = flag == '5' || name.endsWith("/")
                    out += XEntry(name, if (dir) -1 else size, -1, dir, false, tarNumber(h, 136, 12) * 1000L)
                }
            }
            pos += 512 + dataBlocks
        }
        return XRayResult("TAR", out, truncated = truncated)
    }

    // ------------------------------------------------------------------------------------------
    // Streaming fallback (server refuses ranges, or compressed TAR which can only be read in order)
    // ------------------------------------------------------------------------------------------

    /** Ends the stream quietly at [cap] bytes, remembering that it did. */
    private class CappedStream(input: InputStream, private val cap: Long) : FilterInputStream(input) {
        var count = 0L
        var hitCap = false
        override fun read(): Int {
            if (count >= cap) { hitCap = true; return -1 }
            val r = super.read()
            if (r >= 0) count++
            return r
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (count >= cap) { hitCap = true; return -1 }
            val n = super.read(b, off, minOf(len.toLong(), cap - count).toInt())
            if (n > 0) count += n
            return n
        }
        override fun skip(n: Long): Long {
            // Skipping must still count, otherwise the cap could be stepped over.
            val buf = ByteArray(8192)
            var left = n
            while (left > 0) {
                val r = read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (r <= 0) break
                left -= r
            }
            return n - left
        }
    }

    private suspend fun streamed(client: OkHttpClient, url: String, headers: Map<String, String>, kind: Kind): XRayResult {
        if (kind !in setOf(Kind.ZIP, Kind.TAR, Kind.TAR_GZ, Kind.TAR_XZ, Kind.TAR_BZ2)) {
            throw XRayException("The server won't send parts of this file, so X-ray can't look inside without downloading it all.")
        }
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> runCatching { b.header(k, v) } }
        if (headers.keys.none { it.equals("User-Agent", true) }) b.header("User-Agent", UA)
        val out = ArrayList<XEntry>()
        var capped: CappedStream? = null
        var stoppedEarly = false
        client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw XRayException("The server answered ${r.code}.")
            val body = r.body ?: throw XRayException("The server sent nothing back.")
            val c = CappedStream(body.byteStream(), MAX_STREAM_BYTES)
            capped = c
            val arch: ArchiveInputStream<*> = when (kind) {
                Kind.ZIP -> ZipArchiveInputStream(c)
                Kind.TAR -> TarArchiveInputStream(c)
                Kind.TAR_GZ -> TarArchiveInputStream(GzipCompressorInputStream(c))
                Kind.TAR_XZ -> TarArchiveInputStream(XZCompressorInputStream(c))
                else -> TarArchiveInputStream(BZip2CompressorInputStream(c))
            }
            try {
                while (out.size < MAX_ENTRIES) {
                    coroutineContext.ensureActive()
                    val e = arch.nextEntry ?: break
                    val enc = (e as? org.apache.commons.compress.archivers.zip.ZipArchiveEntry)?.generalPurposeBit?.usesEncryption() == true
                    out += XEntry(e.name, if (e.isDirectory) -1 else e.size, -1, e.isDirectory, enc, runCatching { e.lastModifiedDate?.time ?: 0L }.getOrDefault(0L))
                }
                if (out.size >= MAX_ENTRIES) stoppedEarly = true
            } catch (e: IOException) {
                // Hitting the cap mid-file ends the stream abruptly; what was listed so far is still right.
                if (c.hitCap || out.isNotEmpty()) stoppedEarly = true else throw XRayException(
                    if (kind == Kind.ZIP) "Couldn't read this ZIP from the start. Its contents may be stored in a way that needs the whole file."
                    else "This archive couldn't be read: ${e.message ?: "damaged data"}"
                )
            }
        }
        val c = capped
        val notes = buildList {
            add("The server doesn't allow partial reads, so X-ray read the file from the start.")
            if (stoppedEarly || c?.hitCap == true) add("Listing stopped after ${Storage.formatBytes(c?.count ?: 0)}; the archive has more inside.")
        }
        return XRayResult(label(kind), out, notes = notes, truncated = stoppedEarly || c?.hitCap == true, bytesRead = c?.count ?: 0)
    }

    // ------------------------------------------------------------------------------------------
    // ISO 9660 (with Joliet long names when present)
    // ------------------------------------------------------------------------------------------

    private fun iso(src: RangeSource): XRayResult {
        val sector = 2048L
        var root: ByteArray? = null
        var joliet = false
        var label = ""
        var udfOnly = false
        for (i in 16 until 32) {
            val vd = src.read(i * sector, 2048)
            if (vd.size < 2048) break
            val id = String(vd, 1, 5, Charsets.US_ASCII)
            if (id == "BEA01" || id == "NSR02" || id == "NSR03") { udfOnly = root == null; continue }
            if (id != "CD001") break
            val t = vd[0].toInt() and 0xFF
            if (t == 1 && root == null) {
                root = vd.copyOfRange(156, 156 + 34)
                label = String(vd, 40, 32, Charsets.US_ASCII).trim()
            }
            if (t == 2 && vd[88] == 0x25.toByte() && vd[89] == 0x2F.toByte() && vd[90] in byteArrayOf(0x40, 0x43, 0x45)) {
                root = vd.copyOfRange(156, 156 + 34)
                joliet = true
            }
            if (t == 255) break
        }
        val r = root ?: if (udfOnly) throw XRayException("This disc image uses UDF only, which X-ray can't list yet.")
        else throw XRayException("This doesn't look like a disc image.")
        val out = ArrayList<XEntry>()
        var truncated = false
        val seen = HashSet<Long>()
        fun walk(extent: Long, length: Long, prefix: String, depth: Int) {
            if (depth > 8 || !seen.add(extent) || length <= 0) return
            val data = src.read(extent * sector, minOf(length, 4L * 1024 * 1024).toInt())
            var o = 0
            val dirs = ArrayList<Triple<Long, Long, String>>()
            while (o < data.size) {
                val len = data[o].toInt() and 0xFF
                if (len == 0) { o = ((o / 2048) + 1) * 2048; continue } // records never cross a sector
                if (o + len > data.size || len < 34) break
                val ext = u32(data, o + 2)
                val size = u32(data, o + 10)
                val flags = data[o + 25].toInt() and 0xFF
                val nl = data[o + 32].toInt() and 0xFF
                val nb = data.copyOfRange(o + 33, minOf(data.size, o + 33 + nl))
                o += len
                if (nl == 1 && (nb[0] == 0.toByte() || nb[0] == 1.toByte())) continue // . and ..
                var name = if (joliet) String(nb, Charsets.UTF_16BE) else String(nb, Charsets.US_ASCII)
                name = name.substringBefore(';').removeSuffix(".")
                val dir = flags and 0x02 != 0
                val y = data[o - len + 18].toInt() and 0xFF
                val time = runCatching {
                    Calendar.getInstance().apply {
                        clear(); set(1900 + y, (data[o - len + 19].toInt() and 0xFF) - 1, data[o - len + 20].toInt() and 0xFF)
                    }.timeInMillis
                }.getOrDefault(0L)
                if (out.size >= MAX_ENTRIES) { truncated = true; return }
                out += XEntry(prefix + name + if (dir) "/" else "", if (dir) -1 else size, -1, dir, false, time)
                if (dir) dirs += Triple(ext, size, prefix + name + "/")
            }
            for ((e, l, p) in dirs) if (!truncated) walk(e, l, p, depth + 1)
        }
        walk(u32(r, 2), u32(r, 10), "", 0)
        return XRayResult(
            "Disc image (ISO)", out,
            details = listOfNotNull(label.takeIf { it.isNotBlank() }?.let { "Volume label" to it }),
            truncated = truncated,
        )
    }

    // ------------------------------------------------------------------------------------------
    // Windows programs and setups
    // ------------------------------------------------------------------------------------------

    private val SIG_7Z = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private val SIG_RAR = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)

    private fun exe(src: RangeSource): XRayResult {
        val head = src.readFully(0, minOf(src.size, 4096L).toInt())
        if (head.size < 64 || head[0] != 'M'.code.toByte() || head[1] != 'Z'.code.toByte()) {
            throw XRayException("This isn't a Windows program.")
        }
        val pe = u32(head, 0x3C).toInt()
        val details = ArrayList<Pair<String, String>>()
        val notes = ArrayList<String>()
        var overlay = -1L
        var signed = false
        var wixBurn = false
        if (pe in 64..(head.size - 24) && u32(head, pe) == 0x00004550L) {
            val machine = u16(head, pe + 4)
            val sections = u16(head, pe + 6)
            val optSize = u16(head, pe + 20)
            val chars = u16(head, pe + 22)
            val opt = pe + 24
            val magic = if (opt + 2 <= head.size) u16(head, opt) else 0
            details += "Architecture" to when (machine) {
                0x14c -> "32-bit (x86)"
                0x8664 -> "64-bit (x64)"
                0xAA64 -> "ARM64"
                0x1c4 -> "ARM"
                else -> "Unknown (0x%04X)".format(machine)
            }
            details += "Type" to if (chars and 0x2000 != 0) "Library (DLL)" else "Program"
            val sub = if (opt + 70 <= head.size) u16(head, opt + 68) else 0
            details += "Runs as" to when (sub) { 2 -> "Windows app"; 3 -> "Console app"; 1 -> "Driver / native"; else -> "Other" }
            // Certificate table: data directory 4. Present = the file carries a signature (not checked here).
            val dd = opt + if (magic == 0x20b) 112 else 96
            if (dd + 40 <= head.size) {
                val certOff = u32(head, dd + 32)
                val certSize = u32(head, dd + 36)
                signed = certOff > 0 && certSize > 0
            }
            details += "Digital signature" to if (signed) "Present (check the publisher after downloading)" else "None"
            // The end of the last section is where any appended installer data begins.
            val secAt = opt + optSize
            for (s in 0 until sections) {
                val so = secAt + s * 40
                if (so + 40 > head.size) break
                val secName = String(head, so, 8, Charsets.US_ASCII).trimEnd('\u0000')
                if (secName == ".wixburn") wixBurn = true
                val raw = u32(head, so + 16)
                val ptr = u32(head, so + 20)
                overlay = maxOf(overlay, ptr + raw)
            }
        }
        // Look for an embedded archive or a known installer's mark.
        val scanFrom = if (overlay in 1 until src.size) overlay else 0L
        val window = src.read(scanFrom, minOf(src.size - scanFrom, 1024L * 1024).toInt())
        val headScan = src.read(0, minOf(src.size, 512L * 1024).toInt())
        val i7 = indexOf(window, SIG_7Z)
        val iRar = indexOf(window, SIG_RAR)
        val installer = when {
            wixBurn -> "WiX bundle installer"
            indexOf(window, "NullsoftInst".toByteArray()) >= 0 || indexOf(headScan, "Nullsoft".toByteArray()) >= 0 -> "NSIS installer"
            indexOf(headScan, "Inno Setup".toByteArray()) >= 0 || indexOf(window, "zlb\u001a".toByteArray()) >= 0 -> "Inno Setup installer"
            indexOf(headScan, "InstallShield".toByteArray()) >= 0 -> "InstallShield installer"
            i7 >= 0 -> "7-Zip self-extractor"
            iRar >= 0 -> "WinRAR self-extractor"
            else -> null
        }
        installer?.let { details.add(0, "Installer" to it) }
        if (overlay in 1 until src.size) details += "Packed data" to Storage.formatBytes(src.size - overlay)

        // Self-extractors carry an ordinary archive: list it.
        val listed: XRayResult? = runCatching {
            when {
                i7 >= 0 -> sevenZ(src, scanFrom + i7)
                iRar >= 0 && (scanFrom + iRar + 8) < src.size -> rar(src, scanFrom + iRar)
                else -> zip(src, 0)
            }
        }.getOrNull()?.takeIf { it.entries.isNotEmpty() || it.notes.isNotEmpty() }

        if (listed == null) {
            notes += when (installer) {
                "NSIS installer", "Inno Setup installer", "InstallShield installer", "WiX bundle installer" ->
                    "This setup packs its files in the installer's own format, so they can't be listed without running it."
                null -> "A plain program: there is no archive inside to list."
                else -> "The archive inside couldn't be read."
            }
        }
        return XRayResult(
            format = installer ?: "Windows program",
            entries = listed?.entries ?: emptyList(),
            details = details,
            notes = notes + (listed?.notes ?: emptyList()),
            warnings = if (!signed) listOf("Not digitally signed: there's no publisher to verify. Only run it if you trust where it came from.") else emptyList(),
            truncated = listed?.truncated == true,
        )
    }

    private fun msi(src: RangeSource): XRayResult {
        val h = src.readFully(0, 8)
        val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        if (!h.contentEquals(ole)) throw XRayException("This isn't a Windows Installer package.")
        return XRayResult(
            "Windows Installer (MSI)", emptyList(),
            details = listOf("Package" to "Windows Installer database"),
            notes = listOf("MSI files keep their files inside an installer database; X-ray confirms what it is but can't list them."),
        )
    }

    // ------------------------------------------------------------------------------------------
    // Torrents
    // ------------------------------------------------------------------------------------------

    private fun torrentUrl(client: OkHttpClient, url: String, headers: Map<String, String>): XRayResult {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> runCatching { b.header(k, v) } }
        if (headers.keys.none { it.equals("User-Agent", true) }) b.header("User-Agent", UA)
        val bytes = client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw XRayException("The server answered ${r.code}.")
            val s = CappedStream(r.body?.byteStream() ?: throw XRayException("The server sent nothing back."), 16L * 1024 * 1024)
            s.readBytes().also { if (s.hitCap) throw XRayException("This torrent file is too large to be real.") }
        }
        return torrent(bytes).copy(bytesRead = bytes.size.toLong())
    }

    private fun magnet(uri: String): XRayResult {
        val engine = DownloadEngine.torrents
        engine.ensureStarted(DownloadEngine.settingsNow)
        val bytes = engine.fetchMagnet(uri, 60)
            ?: throw XRayException("No peers answered within a minute, so the file list isn't available yet. You can still download it.")
        return torrent(bytes)
    }

    /** Minimal bencode reader: dictionaries, lists, integers and byte strings. */
    private class Bencode(private val b: ByteArray) {
        var i = 0
        fun value(): Any? = when (b[i].toInt().toChar()) {
            'd' -> { i++; val m = LinkedHashMap<String, Any?>(); while (b[i] != 'e'.code.toByte()) { val k = String(bytes(), Charsets.UTF_8); m[k] = value() }; i++; m }
            'l' -> { i++; val l = ArrayList<Any?>(); while (b[i] != 'e'.code.toByte()) l += value(); i++; l }
            'i' -> { i++; val s = i; while (b[i] != 'e'.code.toByte()) i++; val v = String(b, s, i - s, Charsets.US_ASCII).toLongOrNull() ?: 0L; i++; v }
            else -> bytes()
        }
        fun bytes(): ByteArray {
            val s = i
            while (b[i] != ':'.code.toByte()) i++
            val n = String(b, s, i - s, Charsets.US_ASCII).toInt()
            i++
            if (n < 0 || i + n > b.size) throw XRayException("This torrent file is damaged.")
            val r = b.copyOfRange(i, i + n)
            i += n
            return r
        }
    }

    private fun str(v: Any?): String? = (v as? ByteArray)?.let { String(it, Charsets.UTF_8) }

    private fun torrent(bytes: ByteArray): XRayResult {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { Bencode(bytes).value() as Map<String, Any?> }.getOrNull()
            ?: throw XRayException("This torrent file is damaged.")
        @Suppress("UNCHECKED_CAST")
        val info = root["info"] as? Map<String, Any?> ?: throw XRayException("This torrent has no file list.")
        val name = str(info["name.utf-8"]) ?: str(info["name"]) ?: "Torrent"
        val out = ArrayList<XEntry>()
        var truncated = false
        val files = info["files"] as? List<*>
        if (files != null) {
            for (f in files) {
                if (out.size >= MAX_ENTRIES) { truncated = true; break }
                val m = f as? Map<*, *> ?: continue
                val parts = ((m["path.utf-8"] ?: m["path"]) as? List<*>)?.mapNotNull { str(it) } ?: continue
                if (m["attr"]?.let { str(it) }?.contains('p') == true) continue // padding files
                out += XEntry("$name/" + parts.joinToString("/"), (m["length"] as? Long) ?: -1)
            }
        } else if (info["length"] is Long) {
            out += XEntry(name, info["length"] as Long)
        } else {
            // BitTorrent v2: a nested "file tree", where "" marks a file.
            fun walk(node: Map<*, *>, prefix: String) {
                for ((k, v) in node) {
                    if (out.size >= MAX_ENTRIES) { truncated = true; return }
                    val key = k as? String ?: continue
                    val child = v as? Map<*, *> ?: continue
                    val leaf = child[""] as? Map<*, *>
                    if (key.isEmpty() || leaf != null) {
                        out += XEntry(prefix.trimEnd('/'), (leaf?.get("length") as? Long) ?: -1)
                    } else walk(child, "$prefix$key/")
                }
            }
            (info["file tree"] as? Map<*, *>)?.let { walk(it, "$name/") }
        }
        val trackers = ((root["announce-list"] as? List<*>)?.flatMap { (it as? List<*>) ?: emptyList<Any?>() }?.mapNotNull { str(it) }
            ?: listOfNotNull(str(root["announce"]))).distinct()
        val details = buildList {
            add("Name" to name)
            (info["piece length"] as? Long)?.let { add("Piece size" to Storage.formatBytes(it)) }
            add("Trackers" to if (trackers.isEmpty()) "None (uses DHT)" else trackers.size.toString())
            str(root["created by"])?.takeIf { it.isNotBlank() }?.let { add("Created by" to it.take(60)) }
            (root["creation date"] as? Long)?.takeIf { it > 0 }?.let {
                add("Created" to java.text.DateFormat.getDateInstance().format(java.util.Date(it * 1000)))
            }
            str(root["comment"])?.takeIf { it.isNotBlank() }?.let { add("Comment" to it.take(160)) }
        }
        val notes = buildList {
            if ((info["private"] as? Long) == 1L) add("Private torrent: only its own trackers are used.")
        }
        return XRayResult("Torrent", out, details = details, notes = notes, truncated = truncated)
    }

    // ------------------------------------------------------------------------------------------
    // What's worth pointing out
    // ------------------------------------------------------------------------------------------

    private val RUNNABLE = setOf(
        "exe", "msi", "bat", "cmd", "com", "scr", "pif", "vbs", "vbe", "js", "jse", "wsf", "wsh", "ps1", "hta",
        "cpl", "jar", "lnk", "apk", "dll", "reg", "sh", "msc", "gadget", "application", "xapk", "apks",
    )
    private val DOCS = setOf("pdf", "doc", "docx", "xls", "xlsx", "jpg", "jpeg", "png", "gif", "mp4", "mp3", "txt", "zip", "rar", "mkv", "avi")
    private val DRIVE = Regex("^[A-Za-z]:")
    private val ARCHIVES = setOf("zip", "rar", "7z", "gz", "xz", "bz2", "tar", "tgz")

    private fun withWarnings(r: XRayResult, archiveSize: Long): XRayResult {
        val w = ArrayList(r.warnings)
        val files = r.entries.filter { !it.dir }
        val runnable = files.filter { Storage.ext(it.path.substringAfterLast('/')) in RUNNABLE }
        if (runnable.isNotEmpty()) {
            val names = runnable.take(3).joinToString(", ") { it.path.substringAfterLast('/') }
            w += "${runnable.size} runnable file${if (runnable.size > 1) "s" else ""} inside ($names${if (runnable.size > 3) "…" else ""}). Only open them if you trust the source."
        }
        // "invoice.pdf.exe": a harmless-looking name hiding a program.
        val disguised = files.filter {
            val n = it.path.substringAfterLast('/').lowercase(Locale.ROOT)
            val parts = n.split('.')
            parts.size >= 3 && parts.last() in RUNNABLE && parts[parts.size - 2] in DOCS
        }
        if (disguised.isNotEmpty()) {
            w += "Disguised name: ${disguised.first().path.substringAfterLast('/')} looks like a document but is a program."
        }
        if (r.entries.any { it.path.startsWith("/") || it.path.contains("../") || it.path.contains("..\\") || DRIVE.containsMatchIn(it.path) }) {
            w += "Some paths try to point outside the folder they're extracted to. DDM's extractor blocks this, but other apps may not."
        }
        val total = r.totalSize
        if (archiveSize > 0 && total > 1024L * 1024 * 1024 && total / archiveSize >= 100) {
            w += "Unpacks to ${Storage.formatBytes(total)} from ${Storage.formatBytes(archiveSize)} — far more than normal. This can be a 'zip bomb'."
        }
        val nested = files.count { Storage.ext(it.path) in ARCHIVES }
        if (nested >= 3 && nested == files.size) w += "Contains only more archives ($nested). Check the inner ones too after downloading."
        if (files.isNotEmpty() && files.all { it.encrypted }) {
            w += "Everything inside is password-protected. Archives that hide their contents this way are a common way to slip past virus scanners."
        }
        // Room to extract it, on the storage DDM saves to.
        val free = runCatching { Storage.baseDir(DownloadEngine.appContext).usableSpace }.getOrDefault(0L)
        if (total > 0 && free > 0 && total + archiveSize.coerceAtLeast(0) > free) {
            w += "Needs ${Storage.formatBytes(total + archiveSize.coerceAtLeast(0))} to download and extract; ${Storage.formatBytes(free)} is free."
        }
        return r.copy(warnings = w.distinct())
    }
}
