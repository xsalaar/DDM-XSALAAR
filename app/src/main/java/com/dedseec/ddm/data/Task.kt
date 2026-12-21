package com.dedseec.ddm.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class TaskKind { MEDIA, HTTP, TORRENT }

/** SEEDING = torrent finished and still uploading (only when "Seed after finishing" is on). */
enum class TaskState { QUEUED, FETCHING, RUNNING, PAUSED, DONE, SEEDING, FAILED }

/** One part of a multi-part download: bytes [start, end], written up to pos (exclusive). */
data class Segment(val start: Long, val end: Long, val pos: Long) {
    val done: Boolean get() = pos > end
    val remaining: Long get() = (end - pos + 1).coerceAtLeast(0)
}

data class DownloadTask(
    val id: String,
    val kind: TaskKind,
    val url: String,
    val title: String,
    val formatSelector: String? = null,
    val formatLabel: String? = null,
    val convertTo: String? = null,
    val mergeMp4: Boolean = false,
    val fileName: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val state: TaskState = TaskState.QUEUED,
    val progress: Float = 0f,
    val downloaded: Long = 0,
    val total: Long = 0,
    val speed: Long = 0,
    val uploadSpeed: Long = 0,
    val etaSec: Long = -1,
    val seeds: Int = 0,
    val peers: Int = 0,
    val filePath: String? = null,
    val error: String? = null,
    val sequential: Boolean = false,
    val forceStart: Boolean = false,
    val torrentFile: String? = null,
    val segments: List<Segment> = emptyList(),
    val resumable: Boolean = false,
    val connections: Int = 0,
    val mime: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0,
    /** Sub-folder of Download/DDM chosen in the popup or by a folder rule (null = by category). */
    val subdir: String? = null,
    /** File name chosen for a video download (without extension). */
    val customName: String? = null,
    /** Connections for this download (0 = use the setting). */
    val threads: Int = 0,
    /** Waits for the scheduler window. */
    val scheduled: Boolean = false,
    /** Automatic retries used so far. */
    val retries: Int = 0,
    // ---- v3.2: per-download conditions ----
    /** Only download on Wi-Fi / unmetered networks. */
    val wifiOnly: Boolean = false,
    /** Only download while the phone is charging. */
    val chargingOnly: Boolean = false,
    /** Pause when the battery drops below this % (0 = off). Ignored while charging. */
    val minBattery: Int = 0,
    /** Slow down when the phone gets hot. */
    val coolDown: Boolean = false,
    /** Why a queued download is waiting (Wi-Fi, charger, battery, network). Null = not waiting. */
    val waitReason: String? = null,
    // ---- v3.2: security ----
    /** Stealth: the finished file goes straight into the private vault (never the gallery). */
    val toVault: Boolean = false,
    /** Checksum the user expects (hex MD5 / SHA-1 / SHA-256 / SHA-512). */
    val expectedHash: String? = null,
    /** 1 = checksum verified, -1 = mismatch, 0 = not checked. */
    val hashVerified: Int = 0,
    /** What the checksum check found (shown in details). */
    val hashInfo: String? = null,
    /** File scan result: 1 = clean, -1 = flagged, 0 = not scanned. */
    val scanLevel: Int = 0,
    val scanInfo: String? = null,
    /** What the metadata remover took out (null = not run). */
    val metaInfo: String? = null,
    // ---- v3.2: resume validators ----
    /** Server's ETag / Last-Modified, so a resumed download is only continued if the file hasn't changed. */
    val etag: String? = null,
    val lastModified: String? = null,
    /** Host the validators came from (a refreshed link from another mirror is compared by size only). */
    val validatorHost: String? = null,
    /** Torrent files the user unticked (kept across restarts). */
    val skipFiles: List<Int> = emptyList(),
    // ---- v3.4: download booster ----
    /** Connections currently open over mobile data (booster). */
    val boostConns: Int = 0,
    /** Bytes of this download received over mobile data. */
    val boostBytes: Long = 0,
) {
    /** Waiting for a condition (Wi-Fi, charger, battery, network). */
    val isWaiting: Boolean get() = state == TaskState.QUEUED && waitReason != null

    val isActive: Boolean
        get() = state == TaskState.RUNNING || state == TaskState.QUEUED || state == TaskState.FETCHING || state == TaskState.SEEDING

    val isUnfinished: Boolean
        get() = state != TaskState.DONE && state != TaskState.SEEDING && state != TaskState.FAILED
}

/** Saves the task list to a small JSON file so downloads survive restarts; also handles export/import. */
object TaskStore {
    private const val FORMAT = "ddm-history"
    private fun file(ctx: Context) = File(ctx.filesDir, "tasks.json")

    fun load(ctx: Context): List<DownloadTask> = try {
        val f = file(ctx)
        if (!f.exists()) emptyList() else parseArray(JSONArray(f.readText()))
    } catch (e: Exception) {
        emptyList()
    }

    @Synchronized
    fun save(ctx: Context, list: List<DownloadTask>) {
        try {
            val text = toArray(list).toString()
            val tmp = File(ctx.filesDir, "tasks.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file(ctx))) {
                file(ctx).writeText(text)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    /** History export: a JSON document anyone can re-import into DDM. */
    fun exportJson(list: List<DownloadTask>): String = JSONObject().apply {
        put("format", FORMAT)
        put("version", 1)
        put("exportedAt", System.currentTimeMillis())
        // Private (vault) downloads are never written to an export or backup file.
        // Login cookies are never written to an export or backup file.
        put("tasks", toArray(list.filterNot { it.toVault }.map { t ->
            t.copy(headers = t.headers.filterKeys { !it.equals("Cookie", true) && !it.equals("Authorization", true) })
        }))
    }.toString(2)

    /** Parses an exported history file. Throws if it isn't one. */
    fun importJson(text: String): List<DownloadTask> {
        val root = JSONObject(text)
        require(root.optString("format") == FORMAT) { "Not a DDM history file" }
        return parseArray(root.getJSONArray("tasks"))
    }

    private fun toArray(list: List<DownloadTask>) = JSONArray().apply { list.forEach { put(toJson(it)) } }

    private fun parseArray(arr: JSONArray): List<DownloadTask> =
        (0 until arr.length()).mapNotNull { i -> runCatching { fromJson(arr.getJSONObject(i)) }.getOrNull() }

    private fun toJson(t: DownloadTask) = JSONObject().apply {
        put("id", t.id)
        put("kind", t.kind.name)
        put("url", t.url)
        put("title", t.title)
        put("formatSelector", t.formatSelector)
        put("formatLabel", t.formatLabel)
        put("convertTo", t.convertTo)
        put("mergeMp4", t.mergeMp4)
        put("fileName", t.fileName)
        val h = JSONObject()
        t.headers.forEach { (k, v) -> h.put(k, v) }
        put("headers", h)
        put("state", t.state.name)
        put("progress", t.progress.toDouble())
        put("downloaded", t.downloaded)
        put("total", t.total)
        put("filePath", t.filePath)
        put("error", t.error)
        put("sequential", t.sequential)
        put("forceStart", t.forceStart)
        put("torrentFile", t.torrentFile)
        put("resumable", t.resumable)
        put("mime", t.mime)
        put("createdAt", t.createdAt)
        put("finishedAt", t.finishedAt)
        put("subdir", t.subdir)
        put("customName", t.customName)
        put("threads", t.threads)
        put("scheduled", t.scheduled)
        val segs = JSONArray()
        t.segments.forEach { s -> segs.put(JSONArray().put(s.start).put(s.end).put(s.pos)) }
        put("segments", segs)
        put("wifiOnly", t.wifiOnly)
        put("chargingOnly", t.chargingOnly)
        put("minBattery", t.minBattery)
        put("coolDown", t.coolDown)
        put("waitReason", t.waitReason)
        put("toVault", t.toVault)
        put("expectedHash", t.expectedHash)
        put("hashVerified", t.hashVerified)
        put("hashInfo", t.hashInfo)
        put("scanLevel", t.scanLevel)
        put("scanInfo", t.scanInfo)
        put("metaInfo", t.metaInfo)
        put("etag", t.etag)
        put("lastModified", t.lastModified)
        put("validatorHost", t.validatorHost)
        put("skipFiles", JSONArray().apply { t.skipFiles.forEach { put(it) } })
        put("boostBytes", t.boostBytes)
    }

    /** Hex checksum of a known length (MD5 / SHA-1 / SHA-256 / SHA-512), lower-case; anything else is dropped. */
    fun cleanHash(h: String?): String? {
        val v = h?.trim()?.lowercase()?.removePrefix("sha256:")?.removePrefix("sha512:")?.removePrefix("md5:")?.removePrefix("sha1:")
            ?.filterNot { it.isWhitespace() } ?: return null
        return v.takeIf { it.length in setOf(32, 40, 64, 128) && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** Header values must be one short line (no header injection from an imported file). */
    private fun cleanHeaderValue(v: String?): String? =
        v?.takeIf { it.length <= 200 && !it.contains('\n') && !it.contains('\r') }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key, "").ifEmpty { null }

    private fun fromJson(o: JSONObject): DownloadTask {
        val headers = mutableMapOf<String, String>()
        o.optJSONObject("headers")?.let { h ->
            val keys = h.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                headers[k] = h.optString(k, "")
            }
        }
        val segments = mutableListOf<Segment>()
        o.optJSONArray("segments")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optJSONArray(i) ?: continue
                segments += Segment(s.optLong(0), s.optLong(1), s.optLong(2))
            }
        }
        val id = o.getString("id")
        require(id.matches(Regex("[A-Za-z0-9_-]{1,40}"))) { "bad id" }
        val kind = TaskKind.valueOf(o.getString("kind"))
        val url = o.getString("url")
        // Imported files must only contain web links, magnets or a torrent name.
        require(
            url.startsWith("http://", true) || url.startsWith("https://", true) || url.startsWith("magnet:", true) ||
                (kind == TaskKind.TORRENT && !url.contains('/') && !url.startsWith("-"))
        ) { "bad url" }
        return DownloadTask(
            id = id,
            kind = kind,
            url = url,
            title = o.optString("title", "Download"),
            formatSelector = o.str("formatSelector"),
            formatLabel = o.str("formatLabel"),
            convertTo = o.str("convertTo"),
            mergeMp4 = o.optBoolean("mergeMp4", false),
            fileName = o.str("fileName"),
            headers = headers,
            state = runCatching { TaskState.valueOf(o.optString("state")) }.getOrDefault(TaskState.PAUSED),
            progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
            downloaded = o.optLong("downloaded", 0),
            total = o.optLong("total", 0),
            filePath = o.str("filePath"),
            error = o.str("error"),
            sequential = o.optBoolean("sequential", false),
            forceStart = o.optBoolean("forceStart", false),
            torrentFile = o.str("torrentFile"),
            segments = segments,
            resumable = o.optBoolean("resumable", false),
            mime = o.str("mime"),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            finishedAt = o.optLong("finishedAt", 0),
            subdir = o.str("subdir")?.let { com.dedseec.ddm.engine.Storage.sanitize(it).take(60) },
            customName = o.str("customName")?.let { com.dedseec.ddm.engine.Storage.sanitize(it) },
            threads = o.optInt("threads", 0).coerceIn(0, 32),
            scheduled = o.optBoolean("scheduled", false),
            wifiOnly = o.optBoolean("wifiOnly", false),
            chargingOnly = o.optBoolean("chargingOnly", false),
            minBattery = o.optInt("minBattery", 0).coerceIn(0, 90),
            coolDown = o.optBoolean("coolDown", false),
            waitReason = o.str("waitReason")?.take(80),
            toVault = o.optBoolean("toVault", false) && kind != TaskKind.TORRENT,
            expectedHash = cleanHash(o.str("expectedHash")),
            hashVerified = o.optInt("hashVerified", 0).coerceIn(-1, 1),
            hashInfo = o.str("hashInfo")?.take(200),
            scanLevel = o.optInt("scanLevel", 0).coerceIn(-1, 1),
            scanInfo = o.str("scanInfo")?.take(300),
            metaInfo = o.str("metaInfo")?.take(200),
            etag = cleanHeaderValue(o.str("etag")),
            lastModified = cleanHeaderValue(o.str("lastModified")),
            validatorHost = o.str("validatorHost")?.take(255),
            skipFiles = o.optJSONArray("skipFiles")?.let { a -> (0 until minOf(a.length(), 10_000)).map { a.optInt(it, -1) }.filter { it >= 0 } }
                ?: emptyList(),
            boostBytes = o.optLong("boostBytes", 0).coerceAtLeast(0),
        )
    }
}
