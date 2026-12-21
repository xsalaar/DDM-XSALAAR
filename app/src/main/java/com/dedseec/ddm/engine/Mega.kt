package com.dedseec.ddm.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A problem reported by MEGA. [retryable] = false for things that won't fix themselves
 * (file removed, taken down, wrong key…), so DDM doesn't keep retrying them.
 */
class MegaException(message: String, val retryable: Boolean = true) : IOException(message)

/**
 * A MEGA share link.
 * - File:   https://mega.nz/file/HANDLE#KEY        (old: https://mega.nz/#!HANDLE!KEY)
 * - Folder: https://mega.nz/folder/HANDLE#KEY      (old: https://mega.nz/#F!HANDLE!KEY)
 * - One file or sub-folder inside a shared folder: …/folder/HANDLE#KEY/file/NODE  or  …/folder/NODE
 */
class MegaLink(
    /** True when the link is a shared folder (the whole folder, a sub-folder, or one file inside it). */
    val isFolder: Boolean,
    /** Public file handle, or the shared folder's handle. */
    val handle: String,
    /** 32 bytes for a file, 16 bytes for a folder. Null when the link has no key (the part after #). */
    val key: ByteArray?,
    /** A file or sub-folder inside the shared folder (null = the whole folder). */
    val child: String? = null,
    /** True = [child] is a file, false = a sub-folder, null = not known from the link (old style). */
    val childIsFile: Boolean? = null,
) {
    /** Canonical link to one file inside this shared folder (what each file of a folder download keeps). */
    fun fileInFolder(node: String): String = "https://mega.nz/folder/$handle#${Mega.b64(key!!)}/file/$node"
}

/** A file ready to download: its name, size, decryption key and a temporary download address. */
class MegaFile(
    val name: String,
    val size: Long,
    /** 32-byte MEGA file key (AES key + nonce + integrity code). */
    val key: ByteArray,
    /** Temporary download address (MEGA expires these; [Mega.downloadUrl] gets a fresh one). */
    val url: String,
    /** Identifies the file (stays the same when the address changes): used to keep resume data safe. */
    val id: String,
)

/** One file inside a shared folder. [path] is the sub-folder path inside the share ("" = top level). */
class MegaFolderFile(val node: String, val name: String, val size: Long, val path: String, val key: ByteArray)

class MegaFolder(val name: String, val files: List<MegaFolderFile>) {
    val totalSize: Long get() = files.sumOf { it.size }
}

/**
 * MEGA (mega.nz) support: reads share links, asks MEGA's public API for the file, and decrypts the
 * data while it downloads (files on MEGA are end-to-end encrypted; the key is the part after # in
 * the link and is never sent to any server).
 *
 * Encryption scheme (public, documented by MEGA's SDK):
 * - file key = 8 × 32-bit words k[0..7]; AES-128 key = k[0..3] XOR k[4..7]; nonce = k[4..5]; integrity code = k[6..7]
 * - content: AES-128-CTR, counter block = nonce (8 bytes) + block number (8 bytes, big-endian), so any byte
 *   range can be decrypted on its own → multi-connection downloads and resume work like any other file
 * - attributes (file name): AES-128-CBC, zero IV, text "MEGA{json}"
 * - integrity: CBC-MAC per chunk (128 KB, 256 KB … 1 MB, then 1 MB), folded into a 64-bit code
 */
object Mega {
    /** MEGA API endpoint (changed only by tests). */
    @Volatile
    var apiBase = "https://g.api.mega.co.nz"

    private val hosts = setOf("mega.nz", "mega.co.nz", "mega.io", "mega.app")
    private const val H = "[A-Za-z0-9_-]{6,16}"
    /** File keys are 32 bytes (43 base64 characters), folder keys 16 bytes (22 characters). */
    private const val FK = "[A-Za-z0-9_-]{43}"
    private const val DK = "[A-Za-z0-9_-]{22}"

    private val newFile = Regex("""/(?:file|embed)/($H)(?:[#!]($FK))?""")
    private val oldFile = Regex("""#!($H)(?:!($FK))?""")
    private val newFolder = Regex("""/folder/($H)(?:#($DK))?(?:/(file|folder)/($H))?""")
    private val oldFolder = Regex("""#F!($H)(?:!($DK))?(?:[!?]($H))?""")

    private val seq = AtomicLong((System.currentTimeMillis() / 1000) % 1_000_000_000)

    private fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('#').substringBefore('?')
            .substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")

    /** True for any MEGA share link (file or folder), including ones DDM can't open (no key, password). */
    fun isLink(url: String): Boolean {
        val u = url.trim()
        if (!(u.startsWith("https://", true) || u.startsWith("http://", true))) return false
        if (hostOf(u) !in hosts) return false
        val rest = u.substringAfter("://").substringAfter('/', "")
        return rest.startsWith("file/") || rest.startsWith("embed/") || rest.startsWith("folder/") ||
            rest.startsWith("#!") || rest.startsWith("#F!") || rest.startsWith("#P!")
    }

    fun isFolderLink(url: String): Boolean = parse(url)?.let { it.isFolder && it.childIsFile != true } == true

    /** Reads a share link. Null if it isn't a MEGA link DDM can download. */
    fun parse(url: String): MegaLink? {
        val u = url.trim()
        if (!isLink(u)) return null
        val tail = "/" + u.substringAfter("://").substringAfter('/', "")
        newFolder.find(tail)?.let { m ->
            val (h, k, kind, node) = m.destructured
            return MegaLink(true, h, decodeKey(k, 16), node.ifBlank { null }, if (node.isBlank()) null else kind == "file")
        }
        oldFolder.find(tail)?.let { m ->
            val (h, k, node) = m.destructured
            return MegaLink(true, h, decodeKey(k, 16), node.ifBlank { null }, null)
        }
        newFile.find(tail)?.let { m ->
            val (h, k) = m.destructured
            return MegaLink(false, h, decodeKey(k, 32))
        }
        oldFile.find(tail)?.let { m ->
            val (h, k) = m.destructured
            return MegaLink(false, h, decodeKey(k, 32))
        }
        return null
    }

    /** Why a MEGA link can't be downloaded, or null if it can. */
    fun problem(url: String): String? {
        if (!isLink(url)) return null
        if (url.contains("#P!")) return "Password-protected MEGA links aren't supported. Ask for the normal link (with its key)."
        val l = parse(url) ?: return "This MEGA link isn't complete. Copy the whole link again."
        if (l.key == null) return "This MEGA link has no key (the part after #). Ask for the full link, including the key."
        return null
    }

    private fun decodeKey(s: String, size: Int): ByteArray? =
        if (s.isBlank()) null else runCatching { unb64(s) }.getOrNull()?.takeIf { it.size == size }

    fun unb64(s: String): ByteArray {
        val clean = s.trim().replace('+', '-').replace('/', '_').trimEnd('=').replace(",", "")
        return Base64.getUrlDecoder().decode(clean)
    }

    fun b64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    // ---------- keys & crypto ----------

    /** AES-128 key of a 32-byte file key: first half XOR second half. */
    fun aesKey(k: ByteArray): ByteArray =
        if (k.size == 16) k.copyOf() else ByteArray(16) { (k[it].toInt() xor k[it + 16].toInt()).toByte() }

    /** CTR nonce: bytes 16..23 of the file key. */
    fun nonce(k: ByteArray): ByteArray = k.copyOfRange(16, 24)

    /** Decrypts node attributes ("MEGA{"n":"name"}"). Null if the key doesn't fit. */
    fun attrs(at: String, key: ByteArray): JSONObject? = runCatching {
        val data = unb64(at)
        if (data.isEmpty() || data.size % 16 != 0) return null
        val c = Cipher.getInstance("AES/CBC/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey(key), "AES"), IvParameterSpec(ByteArray(16)))
        val text = String(c.doFinal(data), Charsets.UTF_8).trimEnd('\u0000')
        if (!text.startsWith("MEGA{")) return null
        JSONObject(text.substring(4))
    }.getOrNull()

    /** Node keys in a shared folder are encrypted with the folder key (AES-128-ECB). */
    private fun decryptNodeKey(enc: ByteArray, folderKey: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/ECB/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(folderKey, "AES"))
        return c.doFinal(enc)
    }

    /**
     * AES-128-CTR keystream starting at any byte [offset] of the file: decrypts a byte range on its own,
     * which is what makes multi-part downloads and resume possible. Built on AES-ECB so it behaves the
     * same on every Android version / crypto provider.
     */
    class Ctr(key32: ByteArray, offset: Long) {
        private val ecb = Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey(key32), "AES"))
        }
        private val nonce = nonce(key32)
        private var block = offset / 16
        private val counters = ByteArray(BLOCKS * 16)
        private var stream = ByteArray(0)
        private var at = (offset % 16).toInt()

        init {
            refill()
        }

        private fun refill() {
            for (i in 0 until BLOCKS) {
                val o = i * 16
                System.arraycopy(nonce, 0, counters, o, 8)
                val n = block + i
                for (j in 0 until 8) counters[o + 8 + j] = (n ushr (56 - 8 * j)).toByte()
            }
            block += BLOCKS
            stream = ecb.doFinal(counters)
        }

        /** XORs [len] bytes of [buf] in place with the keystream (decrypts or encrypts). */
        fun apply(buf: ByteArray, off: Int, len: Int) {
            var i = 0
            while (i < len) {
                if (at >= stream.size) {
                    refill()
                    at = 0
                }
                val k = minOf(len - i, stream.size - at)
                for (j in 0 until k) buf[off + i + j] = (buf[off + i + j].toInt() xor stream[at + j].toInt()).toByte()
                at += k
                i += k
            }
        }

        private companion object {
            const val BLOCKS = 4096 // 64 KB of keystream per refill
        }
    }

    /** MEGA's chunk layout for the integrity code: 128 KB, 256 KB … 1 MB, then 1 MB chunks. */
    fun chunks(size: Long): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var start = 0L
        var len = 0x20000L
        while (start + len < size) {
            out += start to len
            start += len
            if (len < 0x100000L) len += 0x20000L
        }
        if (size - start > 0) out += start to (size - start)
        return out
    }

    /**
     * Checks a finished (decrypted) file against the integrity code in its key, exactly like MEGA's apps do.
     * Returns true when the file is intact.
     */
    suspend fun verify(file: File, key32: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val k = SecretKeySpec(aesKey(key32), "AES")
        val n = nonce(key32)
        val iv = n + n
        val fold = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
        val cbc = Cipher.getInstance("AES/CBC/NoPadding")
        var mac = ByteArray(16)
        val buf = ByteArray(0x100000 + 16)
        RandomAccessFile(file, "r").use { raf ->
            for ((start, len) in chunks(file.length())) {
                currentCoroutineContext().ensureActive()
                raf.seek(start)
                raf.readFully(buf, 0, len.toInt())
                val padded = ((len + 15) / 16 * 16).toInt().coerceAtLeast(16)
                java.util.Arrays.fill(buf, len.toInt(), padded, 0)
                cbc.init(Cipher.ENCRYPT_MODE, k, IvParameterSpec(iv))
                val out = cbc.doFinal(buf, 0, padded)
                val chunkMac = out.copyOfRange(out.size - 16, out.size)
                for (i in 0 until 16) mac[i] = (mac[i].toInt() xor chunkMac[i].toInt()).toByte()
                mac = fold.doFinal(mac)
            }
        }
        // Condensed code = [word0 ^ word1, word2 ^ word3]; it must equal the last 8 bytes of the file key.
        val condensed = ByteArray(8)
        for (i in 0 until 4) {
            condensed[i] = (mac[i].toInt() xor mac[4 + i].toInt()).toByte()
            condensed[4 + i] = (mac[8 + i].toInt() xor mac[12 + i].toInt()).toByte()
        }
        condensed.contentEquals(key32.copyOfRange(24, 32))
    }

    // ---------- API ----------

    private fun errorText(code: Int): MegaException = when (code) {
        -2 -> MegaException("MEGA says this link is invalid. Copy the whole link again.", false)
        -9 -> MegaException("This file isn't on MEGA any more (removed, or the link is wrong).", false)
        -11 -> MegaException("MEGA refused access to this link.", false)
        -16 -> MegaException("MEGA has taken this file down.", false)
        -17, -4 -> MegaException(QUOTA)
        -18 -> MegaException("MEGA is temporarily unavailable. DDM will try again.")
        else -> MegaException("MEGA error $code. DDM will try again.")
    }

    const val QUOTA = "MEGA's free transfer limit for your connection is used up. Your progress is saved: " +
        "tap Resume later (MEGA frees it within a few hours) or switch network."

    /** Calls MEGA's API with one command and returns its answer (a JSONObject or JSONArray). */
    private suspend fun api(client: OkHttpClient, cmd: JSONObject, folder: String? = null): Any = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val url = "$apiBase/cs?id=${seq.incrementAndGet()}" + (folder?.let { "&n=$it" } ?: "")
            val body = JSONArray().put(cmd).toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url(url).header("User-Agent", HttpDownloader.UA).post(body).build()
            var retry: IOException
            try {
                val text = client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("MEGA server replied ${r.code}")
                    r.body?.string() ?: throw IOException("Empty answer from MEGA")
                }.trim()
                // An error is a bare number (-3) or a number inside the list ([-9]).
                val code = text.toIntOrNull() ?: text.removePrefix("[").removeSuffix("]").trim().toIntOrNull()
                if (code != null && code < 0) {
                    if (code == -3 || code == -6 || code == -1) throw IOException("MEGA is busy (error $code)")
                    throw errorText(code)
                }
                if (code != null) throw IOException("Unexpected answer from MEGA")
                val first = JSONArray(text).get(0)
                if (first is Number) {
                    val c = first.toInt()
                    if (c == -3 || c == -6 || c == -1) throw IOException("MEGA is busy (error $c)")
                    throw errorText(c)
                }
                return@withContext first
            } catch (e: CancellationException) {
                throw e
            } catch (e: MegaException) {
                throw e
            } catch (e: IOException) {
                retry = e
            } catch (e: org.json.JSONException) {
                retry = IOException("Unexpected answer from MEGA")
            }
            attempt++
            if (attempt >= 6) throw retry
            delay(minOf(1000L shl attempt, 20_000L))
        }
    }

    private fun linkOrThrow(url: String): MegaLink {
        problem(url)?.let { throw MegaException(it, false) }
        return parse(url) ?: throw MegaException("Not a MEGA link", false)
    }

    private fun gUrl(o: JSONObject): String {
        val g = o.opt("g")
        val u = when (g) {
            is String -> g
            is JSONArray -> g.optString(0)
            else -> null
        }
        if (u.isNullOrBlank() || !(u.startsWith("https://") || u.startsWith("http://"))) {
            if (o.optLong("tl", 0) > 0 || o.has("efq")) throw MegaException(QUOTA)
            throw MegaException("MEGA didn't give a download address. Try again later.")
        }
        return u
    }

    /** Fresh temporary download address for a file link or a file inside a shared folder. */
    suspend fun downloadUrl(client: OkHttpClient, link: MegaLink, node: String? = null): String {
        val cmd = JSONObject().put("a", "g").put("g", 1).put("ssl", 2)
        val o = if (link.isFolder) {
            api(client, cmd.put("n", node ?: link.child ?: throw MegaException("Pick a file in the folder", false)), link.handle)
        } else {
            api(client, cmd.put("p", link.handle))
        }
        return gUrl(o as? JSONObject ?: throw IOException("Unexpected answer from MEGA"))
    }

    /** Name, size, key and a download address for a file link (or one file inside a shared folder). */
    suspend fun file(client: OkHttpClient, url: String): MegaFile {
        val link = linkOrThrow(url)
        if (link.isFolder) {
            val node = link.child ?: throw MegaException("This is a folder link, not a file", false)
            val f = folder(client, url).files.firstOrNull { it.node == node }
                ?: throw MegaException("This file isn't in the shared folder any more.", false)
            return MegaFile(f.name, f.size, f.key, downloadUrl(client, link, node), "${link.handle}/${f.node}")
        }
        val key = link.key!!
        val o = api(client, JSONObject().put("a", "g").put("g", 1).put("ssl", 2).put("p", link.handle)) as? JSONObject
            ?: throw IOException("Unexpected answer from MEGA")
        val size = o.optLong("s", -1)
        if (size < 0) throw MegaException("MEGA didn't give the file size. Try again later.")
        val at = attrs(o.optString("at"), key)
            ?: throw MegaException("The key in this MEGA link is wrong. Copy the whole link again.", false)
        val name = Storage.sanitize(at.optString("n").ifBlank { "MEGA file" })
        return MegaFile(name, size, key, gUrl(o), link.handle)
    }

    /** Lists a shared folder (or the sub-folder / file the link points to). */
    suspend fun folder(client: OkHttpClient, url: String): MegaFolder {
        val link = linkOrThrow(url)
        if (!link.isFolder) throw MegaException("Not a folder link", false)
        val fkey = link.key!!
        val o = api(client, JSONObject().put("a", "f").put("c", 1).put("ca", 1).put("r", 1), link.handle) as? JSONObject
            ?: throw IOException("Unexpected answer from MEGA")
        val nodes = o.optJSONArray("f") ?: throw IOException("Unexpected answer from MEGA")

        class Node(val h: String, val p: String, val type: Int, val name: String, val size: Long, val key: ByteArray)

        val all = ArrayList<Node>()
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            val type = n.optInt("t", -1)
            if (type != 0 && type != 1) continue
            // "k" is "owner:encryptedKey" (sometimes several, separated by '/'): any one decrypts with the folder key.
            val enc = n.optString("k").split('/').mapNotNull { part ->
                part.substringAfter(':', "").takeIf { it.isNotBlank() }?.let { runCatching { unb64(it) }.getOrNull() }
            }.firstOrNull { it.size == (if (type == 0) 32 else 16) } ?: continue
            val key = runCatching { decryptNodeKey(enc, fkey) }.getOrNull() ?: continue
            val name = attrs(n.optString("a"), key)?.optString("n")?.takeIf { it.isNotBlank() } ?: continue
            all += Node(n.optString("h"), n.optString("p"), type, name, n.optLong("s", 0), key)
        }
        if (all.isEmpty()) throw MegaException("The key in this MEGA folder link is wrong, or the folder is empty.", false)
        val byHandle = all.associateBy { it.h }

        // Start from the node the link points to, or from the shared folder's top.
        val top = link.child?.let { byHandle[it] ?: throw MegaException("This item isn't in the shared folder any more.", false) }
            ?: all.firstOrNull { it.type == 1 && byHandle[it.p] == null } ?: all.first()
        if (top.type == 0) {
            return MegaFolder(top.name, listOf(MegaFolderFile(top.h, Storage.sanitize(top.name), top.size, "", top.key)))
        }
        val children = all.groupBy { it.p }
        val files = ArrayList<MegaFolderFile>()
        fun walk(n: Node, path: String, depth: Int) {
            if (depth > 64) return
            for (c in children[n.h].orEmpty().sortedBy { it.name.lowercase() }) {
                if (c.type == 0) files += MegaFolderFile(c.h, Storage.sanitize(c.name), c.size, path, c.key)
                else walk(c, if (path.isEmpty()) c.name else "$path/${c.name}", depth + 1)
            }
        }
        walk(top, "", 0)
        return MegaFolder(Storage.sanitize(top.name), files)
    }
}
