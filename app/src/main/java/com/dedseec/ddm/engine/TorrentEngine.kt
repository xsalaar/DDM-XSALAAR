package com.dedseec.ddm.engine

import android.content.Context
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.data.ProxyMode
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.swig.torrent_flags_t
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class TorrentStat(
    val progress: Float,
    val done: Long,
    val total: Long,
    val down: Long,
    val up: Long,
    val seeds: Int,
    val peers: Int,
)

data class TorrentFileEntry(val index: Int, val name: String, val size: Long, val wanted: Boolean)

/** BitTorrent engine (libtorrent): magnets, .torrent files, sequential mode, file selection, limits. */
class TorrentEngine(private val ctx: Context) {
    private val session = SessionManager(false)
    private val handles = ConcurrentHashMap<String, TorrentHandle>()
    private val infos = ConcurrentHashMap<String, TorrentInfo>()
    private val saveDirs = ConcurrentHashMap<String, File>()
    @Volatile
    private var started = false

    @Synchronized
    fun ensureStarted(s: AppSettings) {
        if (started) return
        session.addListener(object : AlertListener {
            override fun types(): IntArray = intArrayOf(AlertType.SAVE_RESUME_DATA.swig())
            override fun alert(alert: Alert<*>) {
                if (alert is SaveResumeDataAlert) onResumeData(alert)
            }
        })
        session.start(SessionParams(pack(s)))
        started = true
        // Save resume data every 30 s so a restart continues instantly without re-checking the whole torrent.
        Thread {
            while (true) {
                try {
                    Thread.sleep(30_000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                saveAllResume()
            }
        }.apply { isDaemon = true; name = "ddm-torrent-resume" }.start()
    }

    // ---------- resume data (fast, exact resume after a restart) ----------

    private fun resumeFile(id: String) = File(ctx.filesDir, "torrents/$id.resume")

    private fun idFor(h: TorrentHandle): String? {
        val hash = runCatching { h.infoHash() }.getOrNull() ?: return null
        return handles.entries.firstOrNull { (_, v) -> runCatching { v.isValid && v.infoHash() == hash }.getOrDefault(false) }?.key
    }

    private fun onResumeData(a: SaveResumeDataAlert) {
        runCatching {
            val id = idFor(a.handle()) ?: return
            val bytes = AddTorrentParams.writeResumeDataBuf(a.params())
            if (bytes.isEmpty() || bytes.size > 64 * 1024 * 1024) return
            val f = resumeFile(id)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) {
                f.writeBytes(bytes)
                tmp.delete()
            }
        }
    }

    private fun saveResume(h: TorrentHandle?) {
        if (h == null || !h.isValid) return
        runCatching { if (h.needSaveResumeData()) h.saveResumeData() }
    }

    fun saveAllResume() = handles.values.forEach { saveResume(it) }

    fun deleteResume(id: String) {
        resumeFile(id).delete()
    }

    /** Per-torrent download cap in bytes/s (cool-down); 0 = no cap. */
    fun setTaskLimit(id: String, bytesPerSec: Long) {
        val h = handles[id]?.takeIf { it.isValid } ?: return
        runCatching { h.setDownloadLimit(if (bytesPerSec <= 0) 0 else bytesPerSec.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
    }

    private fun pack(s: AppSettings): SettingsPack {
        val p = SettingsPack()
            .downloadRateLimit(s.downloadLimitKBps * 1024)
            .uploadRateLimit(s.uploadLimitKBps * 1024)
            .connectionsLimit(s.torrentConnections)
            .activeDownloads(s.activeTorrents)
        p.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), s.uploadSlots)
        p.setInteger(settings_pack.int_types.active_seeds.swigValue(), s.activeTorrents)
        p.setInteger(settings_pack.int_types.active_limit.swigValue(), s.activeTorrents * 2 + 2)
        // Proxy / Tor. libtorrent types: 0 none, 2 socks5, 3 socks5 with login, 4 http, 5 http with login.
        val proxy = s.effectiveProxy
        if (proxy == null) {
            p.setInteger(settings_pack.int_types.proxy_type.swigValue(), 0)
        } else {
            val auth = proxy.user.isNotBlank()
            val type = if (proxy.mode == ProxyMode.HTTP) (if (auth) 5 else 4) else (if (auth) 3 else 2)
            p.setInteger(settings_pack.int_types.proxy_type.swigValue(), type)
            p.setString(settings_pack.string_types.proxy_hostname.swigValue(), proxy.host)
            p.setInteger(settings_pack.int_types.proxy_port.swigValue(), proxy.port)
            if (auth) {
                p.setString(settings_pack.string_types.proxy_username.swigValue(), proxy.user)
                p.setString(settings_pack.string_types.proxy_password.swigValue(), proxy.pass)
            }
            p.setBoolean(settings_pack.bool_types.proxy_hostnames.swigValue(), true)
            p.setBoolean(settings_pack.bool_types.proxy_peer_connections.swigValue(), true)
            p.setBoolean(settings_pack.bool_types.proxy_tracker_connections.swigValue(), true)
        }
        return p
    }

    fun apply(s: AppSettings) {
        if (started) runCatching { session.applySettings(pack(s)) }
    }

    /** Asks peers for the torrent's metadata. Returns null on timeout. */
    fun fetchMagnet(uri: String, timeoutSec: Int): ByteArray? {
        val tmp = File(ctx.cacheDir, "magnet").apply { mkdirs() }
        return session.fetchMagnet(uri, timeoutSec, tmp)
    }

    fun nameOf(file: File): String? = runCatching { TorrentInfo(file).name() }.getOrNull()

    /**
     * Starts (or re-attaches to) a torrent. Returns its display name.
     * Uses saved resume data when there is some, and re-applies the files the user unticked.
     */
    fun add(id: String, torrentFile: File, saveDir: File, sequential: Boolean, force: Boolean, skip: List<Int> = emptyList()): String {
        val ti = TorrentInfo(torrentFile)
        saveDir.mkdirs()
        val n = ti.numFiles()
        val priorities = Array(n) { i -> if (i in skip) Priority.IGNORE else Priority.DEFAULT }
        val resume = resumeFile(id).takeIf { it.isFile && it.length() in 1..(64L * 1024 * 1024) }
        session.download(ti, saveDir, resume, priorities, null, torrent_flags_t())
        // Adding is asynchronous in libtorrent: wait (up to 15 s) for the handle to appear.
        var h: TorrentHandle? = null
        for (i in 0 until 75) {
            h = session.find(ti.infoHash())
            if (h != null && h.isValid) break
            Thread.sleep(200)
        }
        h = h?.takeIf { it.isValid } ?: throw IOException("Torrent couldn't start")
        if (sequential) h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) else h.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (force) h.unsetFlags(TorrentFlags.AUTO_MANAGED) else h.setFlags(TorrentFlags.AUTO_MANAGED)
        h.resume()
        handles[id] = h
        infos[id] = ti
        saveDirs[id] = File(saveDir, ti.name())
        return ti.name()
    }

    fun has(id: String) = handles[id]?.isValid == true

    fun status(id: String): TorrentStat? {
        val h = handles[id] ?: return null
        if (!h.isValid) return null
        val s = h.status()
        return TorrentStat(
            progress = s.progress(),
            done = s.totalWantedDone(),
            total = s.totalWanted(),
            down = s.downloadPayloadRate().toLong(),
            up = s.uploadPayloadRate().toLong(),
            seeds = s.numSeeds(),
            peers = s.numPeers(),
        )
    }

    fun pause(id: String) = stop(id)

    /** Normal start: the torrent joins the queue (limited by "active torrents"). */
    fun resume(id: String) {
        val h = handles[id]?.takeIf { it.isValid } ?: return
        h.setFlags(TorrentFlags.AUTO_MANAGED)
        h.resume()
    }

    /** Force start: ignores the queue limit and starts right away. */
    fun forceStart(id: String) {
        val h = handles[id]?.takeIf { it.isValid } ?: return
        h.unsetFlags(TorrentFlags.AUTO_MANAGED)
        h.resume()
    }

    /** Pause also removes queue management so the torrent stays paused. */
    fun stop(id: String) {
        val h = handles[id]?.takeIf { it.isValid } ?: return
        h.unsetFlags(TorrentFlags.AUTO_MANAGED)
        h.pause()
        saveResume(h)
    }

    fun remove(id: String) {
        val h = handles.remove(id)
        infos.remove(id)
        saveDirs.remove(id)
        if (h != null && h.isValid) runCatching { session.remove(h) }
    }

    fun setSequential(id: String, on: Boolean) {
        val h = handles[id]?.takeIf { it.isValid } ?: return
        if (on) h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) else h.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
    }

    fun files(id: String): List<TorrentFileEntry> {
        val ti = infos[id] ?: return emptyList()
        val h = handles[id]?.takeIf { it.isValid }
        val fs = ti.files()
        return (0 until fs.numFiles()).map { i ->
            TorrentFileEntry(i, fs.fileName(i), fs.fileSize(i), h?.filePriority(i) != Priority.IGNORE)
        }
    }

    fun setFileWanted(id: String, index: Int, wanted: Boolean) {
        handles[id]?.takeIf { it.isValid }?.filePriority(index, if (wanted) Priority.DEFAULT else Priority.IGNORE)
    }

    fun savePath(id: String): String? = saveDirs[id]?.absolutePath
}
