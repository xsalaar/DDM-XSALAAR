package com.dedseec.ddm.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.data.DefaultQuality
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.ProxyMode
import com.dedseec.ddm.data.SettingsStore
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.data.TaskStore
import com.dedseec.ddm.service.DownloadService
import com.dedseec.ddm.service.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The download queue. Holds every task, runs as many at once as the user allows,
 * keeps the background service alive while anything is active, and remembers
 * progress so every download can resume.
 */
object DownloadEngine {
    private lateinit var app: Context
    private lateinit var settings: SettingsStore
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val limiter = RateLimiter(0)
    /** Per-download limiters (cool-down cap), chained to the global [limiter]. */
    private val taskLimiters = ConcurrentHashMap<String, RateLimiter>()
    @Volatile
    private var device: Conditions.Device? = null
    private var deviceJob: Job? = null
    private val speedHistory = ConcurrentHashMap<String, ArrayDeque<Long>>()
    lateinit var torrents: TorrentEngine
        private set
    private val lock = Any()
    @Volatile
    private var initialized = false

    val settingsNow: AppSettings get() = settings.state.value

    /** Application context (for the page video finder). */
    val appContext: Context get() = app

    @OptIn(FlowPreview::class)
    fun init(context: Context, store: SettingsStore) {
        if (initialized) return
        app = context.applicationContext
        settings = store
        torrents = TorrentEngine(app)
        initialized = true

        // Anything that was mid-download when the app was killed comes back paused, ready to resume
        // (or queued again when "Continue unfinished downloads on start" is on).
        val autoResume = store.state.value.autoResumeOnStart
        _tasks.value = TaskStore.load(app).map { t ->
            val st = when {
                t.state == TaskState.SEEDING -> TaskState.DONE
                t.isActive -> if (autoResume) TaskState.QUEUED else TaskState.PAUSED
                else -> t.state
            }
            t.copy(state = st, speed = 0, uploadSpeed = 0, connections = 0, waitReason = null)
        }

        scope.launch {
            MediaEngine.init(app)
            schedule()
        }
        scope.launch {
            var lastSchedule: List<Any>? = null
            settings.state.collect { s ->
                limiter.bytesPerSec = s.downloadLimitKBps * 1024L
                torrents.apply(s)
                val sch = listOf(s.scheduleEnabled, s.scheduleStartMin, s.scheduleStopMin)
                if (sch != lastSchedule) {
                    lastSchedule = sch
                    Scheduler.apply(app, s)
                }
                schedule()
            }
        }
        scope.launch {
            while (true) {
                delay(1000)
                runCatching { pollTorrents() }
            }
        }
        scope.launch {
            _tasks.sample(2000).collect { TaskStore.save(app, it) }
        }
        scope.launch {
            while (true) {
                delay(15_000)
                runCatching { Stats.flush(app) }
            }
        }
        Stats.load(app)
        Scheduler.apply(app, settingsNow)
        Notifier.attach(app, scope, tasks)
        registerNetworkCallback()
        registerPowerReceiver()
        registerDeviceWatchers()
        if (autoResume && _tasks.value.any { it.state == TaskState.QUEUED }) {
            ensureService()
            schedule()
        }
    }

    fun client() = Net.client(settingsNow.effectiveProxy)

    // ---------- adding ----------

    private fun newId() = UUID.randomUUID().toString().replace("-", "").take(12)

    /** A finished download with the same link, if any (duplicate check). */
    fun findDone(url: String): DownloadTask? =
        _tasks.value.firstOrNull { it.url == url && it.state == TaskState.DONE }

    fun addMedia(url: String, title: String, option: MediaOption, opts: AddOptions = AddOptions()) {
        // Found on a page by the video finder: a direct file goes to the multi-connection downloader…
        option.directUrl?.let { direct ->
            if (option.convertTo == null) {
                val ext = Storage.ext(android.net.Uri.parse(direct).path ?: "").takeIf { it.length in 2..4 } ?: "mp4"
                val base = Storage.sanitize(opts.name ?: title).take(140)
                val fileName = "$base.$ext"
                add(
                    DownloadTask(id = newId(), kind = TaskKind.HTTP, url = direct, title = fileName, fileName = fileName, headers = option.headers),
                    opts.copy(name = null),
                )
                return
            }
        }
        // …and an HLS / DASH stream to the video engine, with the page's Referer and cookies.
        option.streamUrl?.let { stream ->
            add(
                DownloadTask(
                    id = newId(), kind = TaskKind.MEDIA, url = stream, title = opts.name ?: title,
                    formatSelector = option.selector, formatLabel = "${option.label} ${option.tag}".trim(),
                    convertTo = option.convertTo, mergeMp4 = option.merge, headers = option.headers,
                    customName = Storage.sanitize(opts.name ?: title).take(120),
                ),
                opts,
            )
            return
        }
        add(
            DownloadTask(
                id = newId(), kind = TaskKind.MEDIA, url = url, title = opts.name ?: title,
                formatSelector = option.selector, formatLabel = "${option.label} ${option.tag}".trim(),
                convertTo = option.convertTo, mergeMp4 = option.merge,
                customName = opts.name?.let { Storage.sanitize(it) },
            ),
            opts,
        )
    }

    /** Quick download / batch: no format picker, uses the default quality. */
    fun addMediaQuick(url: String, quality: DefaultQuality, opts: AddOptions = AddOptions()) {
        val q = if (quality == DefaultQuality.ASK) DefaultQuality.BEST else quality
        add(
            DownloadTask(
                id = newId(), kind = TaskKind.MEDIA, url = url, title = opts.name ?: Links.host(url).ifBlank { "Video" },
                formatSelector = q.selector, formatLabel = q.label,
                convertTo = if (q.audio) "mp3" else null, mergeMp4 = !q.audio,
                customName = opts.name?.let { Storage.sanitize(it) },
            ),
            opts,
        )
    }

    fun addHttp(url: String, fileName: String?, headers: Map<String, String>, opts: AddOptions = AddOptions()) {
        // MEGA share links (v3.5) have their own downloader; every other link works exactly as before.
        if (Mega.isLink(url)) return addMega(url, fileName, opts)
        val chosen = opts.name?.let { Storage.sanitize(it) } ?: fileName
        val name = chosen ?: Storage.fileNameFrom(null, url, null)
        add(DownloadTask(id = newId(), kind = TaskKind.HTTP, url = url, title = name, fileName = chosen, headers = headers), opts)
    }

    /**
     * MEGA share link: a file, or a shared folder. The download keeps the share link itself, so every
     * start / resume gets a fresh download address from MEGA. A folder becomes one download per file
     * when it starts (see [expandMegaFolder]).
     */
    fun addMega(url: String, fileName: String?, opts: AddOptions = AddOptions()) {
        val link = url.trim()
        val folder = Mega.isFolderLink(link)
        val chosen = opts.name?.let { Storage.sanitize(it) } ?: fileName?.let { Storage.sanitize(it) }
        add(
            DownloadTask(
                id = newId(), kind = TaskKind.HTTP, url = link,
                title = chosen ?: if (folder) "MEGA folder" else "MEGA file",
                fileName = if (folder) null else chosen,
            ),
            // A folder's name only labels the entry; its files keep their own names.
            if (folder) opts.copy(name = null, expectedHash = null) else opts,
        )
    }

    fun addMagnet(uri: String, opts: AddOptions = AddOptions()) {
        add(
            DownloadTask(
                id = newId(), kind = TaskKind.TORRENT, url = uri,
                title = Links.magnetName(uri) ?: "Torrent",
                sequential = settingsNow.sequentialDefault,
            ),
            opts,
        )
    }

    fun addTorrentFile(file: File, opts: AddOptions = AddOptions()) {
        val id = newId()
        val dest = File(app.filesDir, "torrents/$id.torrent")
        dest.parentFile?.mkdirs()
        file.copyTo(dest, overwrite = true)
        add(
            DownloadTask(
                id = id, kind = TaskKind.TORRENT, url = file.name,
                title = torrents.nameOf(dest) ?: file.nameWithoutExtension,
                torrentFile = dest.absolutePath,
                sequential = settingsNow.sequentialDefault,
            ),
            opts,
        )
    }

    /** A .torrent file on the web: fetch it, then add it. */
    fun addTorrentUrl(url: String, opts: AddOptions = AddOptions()) {
        scope.launch {
            try {
                val tmp = File(app.cacheDir, "dl_${System.currentTimeMillis()}.torrent")
                client().newCall(Request.Builder().url(url).header("User-Agent", HttpDownloader.UA).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Server replied ${r.code}")
                    val body = r.body ?: throw IOException("Empty response")
                    if ((body.contentLength()) > 20L * 1024 * 1024) throw IOException("Too big for a .torrent file")
                    tmp.outputStream().use { body.byteStream().copyTo(it) }
                }
                addTorrentFile(tmp, opts)
                tmp.delete()
            } catch (e: Exception) {
                addHttp(url, null, emptyMap(), opts)
            }
        }
    }

    /** Folder from a folder rule for this link's site, if any. */
    fun ruleFolder(url: String): String? {
        val host = Links.host(url)
        if (host.isBlank()) return null
        return settingsNow.folderRules.firstOrNull { host == it.host || host.endsWith("." + it.host) }?.folder
    }

    private fun add(t: DownloadTask, opts: AddOptions = AddOptions()) {
        val sub = (opts.subdir ?: ruleFolder(t.url))?.let { Storage.sanitize(it).take(60) }
        val state = if (opts.start == StartMode.NOW) TaskState.QUEUED else TaskState.PAUSED
        val cond = opts.conditions ?: Conditions.defaults(settingsNow)
        val vault = t.kind != TaskKind.TORRENT && (opts.toVault ?: settingsNow.stealthDefault)
        val task = t.copy(
            subdir = sub,
            threads = opts.threads.coerceIn(0, 32),
            state = state,
            scheduled = opts.start == StartMode.SCHEDULE,
            wifiOnly = cond.wifiOnly,
            chargingOnly = cond.chargingOnly,
            minBattery = cond.minBattery.coerceIn(0, 90),
            coolDown = cond.coolDown,
            toVault = vault,
            // Stealth downloads never show the real file name in the list or notifications.
            title = if (vault) PRIVATE_TITLE else t.title,
            expectedHash = TaskStore.cleanHash(opts.expectedHash),
        )
        _tasks.update { it + task }
        if (state == TaskState.QUEUED) {
            ensureService()
            schedule()
        }
    }

    /** Folder a finished file goes to: the private vault (stealth), the chosen one, else its category. */
    private fun folderFor(t: DownloadTask, name: String): File =
        if (t.toVault) Vault.dir(app) else Storage.dir(app, t.subdir ?: Storage.categoryFor(name))

    const val PRIVATE_TITLE = "Private download"

    /** Temp folder of a stealth download: inside DDM's private storage, never in shared storage. */
    private fun vaultTemp(id: String) = File(app.filesDir, "vtmp/$id")

    private fun tempFor(t: DownloadTask): File =
        if (t.toVault) vaultTemp(t.id).apply { mkdirs() } else Storage.tempDir(app, t.id)

    private fun deleteTemps(id: String) {
        Storage.tempPath(app, id).deleteRecursively()
        vaultTemp(id).deleteRecursively()
    }

    /** Writes the list to disk now (used after stop / pause so progress is never lost). */
    private fun saveNow() {
        scope.launch { TaskStore.save(app, _tasks.value) }
    }

    /** File moved elsewhere (e.g. into the vault): keep the entry but forget the path. */
    fun forgetFile(id: String) = update(id) { it.copy(filePath = null) }

    fun setScheduled(id: String, on: Boolean) {
        val t = find(id) ?: return
        if (on && t.isActive) pause(id)
        update(id) { it.copy(scheduled = on) }
    }

    /** Scheduler window opened: start every scheduled download (if conditions allow). */
    @Volatile
    private var scheduledStartPending = false

    fun startScheduled() {
        val s = settingsNow
        val okCharging = !s.scheduleOnlyCharging || isCharging()
        val okWifi = !s.scheduleOnlyWifi || isUnmetered()
        if (!okCharging || !okWifi) {
            scheduledStartPending = true
            return
        }
        scheduledStartPending = false
        var any = false
        _tasks.value.filter { it.scheduled && (it.state == TaskState.PAUSED || it.state == TaskState.FAILED) }.forEach {
            update(it.id) { t -> t.copy(state = TaskState.QUEUED, error = null) }
            any = true
        }
        if (any) {
            ensureService()
            schedule()
        }
    }

    /** Scheduler window closed: stop scheduled downloads that are still running. */
    fun stopScheduled() {
        scheduledStartPending = false
        _tasks.value.filter { it.scheduled && it.isActive }.forEach { pause(it.id) }
    }

    private fun checkPendingSchedule() {
        if (scheduledStartPending) startScheduled()
    }

    private fun isCharging(): Boolean =
        app.getSystemService(android.os.BatteryManager::class.java)?.isCharging == true

    // ---------- control ----------

    fun find(id: String) = _tasks.value.firstOrNull { it.id == id }

    private fun update(id: String, f: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    fun speedHistory(id: String): List<Long> = speedHistory[id]?.let { synchronized(it) { it.toList() } } ?: emptyList()

    private fun recordSpeed(id: String, speed: Long, mobileBytes: Long = 0) {
        if (speed > 0) find(id)?.let {
            val host = Links.host(it.url).ifBlank { "torrent" }
            // Booster: the part that came over mobile data is counted as mobile data.
            val mobile = mobileBytes.coerceIn(0, speed)
            if (speed - mobile > 0) Stats.add(host, speed - mobile, isUnmetered())
            if (mobile > 0) Stats.add(host, mobile, false)
        }
        val q = speedHistory.getOrPut(id) { ArrayDeque() }
        synchronized(q) {
            q.addLast(speed)
            while (q.size > 60) q.removeFirst()
        }
    }

    fun pause(id: String) {
        val t = find(id) ?: return
        if (t.state == TaskState.DONE) return
        update(id) { it.copy(state = TaskState.PAUSED, speed = 0, uploadSpeed = 0, connections = 0, waitReason = null) }
        jobs[id]?.cancel()
        when (t.kind) {
            TaskKind.MEDIA -> MediaEngine.cancel(id)
            TaskKind.TORRENT -> torrents.stop(id)
            TaskKind.HTTP -> Unit
        }
        schedule()
        scope.launch {
            delay(1500) // the stopped download reports its last part positions first
            TaskStore.save(app, _tasks.value)
        }
    }

    /**
     * A condition isn't met (no Wi-Fi, no charger, low battery, no network): stop this download
     * but keep it queued. It continues by itself, from where it stopped, when the condition is met.
     */
    private fun hold(id: String, reason: String) {
        val t = find(id) ?: return
        if (t.state == TaskState.DONE || t.state == TaskState.PAUSED || t.state == TaskState.FAILED) return
        update(id) { it.copy(state = TaskState.QUEUED, waitReason = reason, speed = 0, uploadSpeed = 0, connections = 0) }
        jobs[id]?.cancel()
        when (t.kind) {
            TaskKind.MEDIA -> MediaEngine.cancel(id)
            TaskKind.TORRENT -> torrents.stop(id)
            TaskKind.HTTP -> Unit
        }
        saveNow()
    }

    /** Changes a download's conditions (from its details). */
    fun setConditions(id: String, c: Conditions.Spec) {
        update(id) {
            it.copy(wifiOnly = c.wifiOnly, chargingOnly = c.chargingOnly, minBattery = c.minBattery.coerceIn(0, 90), coolDown = c.coolDown)
        }
        onDeviceChanged()
    }

    /** Start / resume. For torrents this joins the queue; see [forceStart]. */
    fun resume(id: String) {
        val t = find(id) ?: return
        val reason = Conditions.blockReason(t, deviceNow())
        if (t.kind == TaskKind.TORRENT && torrents.has(id) && reason == null) {
            torrents.resume(id)
            update(id) { it.copy(state = TaskState.RUNNING, error = null, forceStart = false, waitReason = null) }
        } else {
            update(id) { it.copy(state = TaskState.QUEUED, error = null, forceStart = false, waitReason = reason) }
        }
        ensureService()
        schedule()
    }

    /** Torrent force start: ignore the queue and the active-torrent limit. */
    fun forceStart(id: String) {
        val t = find(id) ?: return
        if (t.kind != TaskKind.TORRENT) return resume(id)
        if (torrents.has(id)) {
            torrents.forceStart(id)
            update(id) { it.copy(state = TaskState.RUNNING, error = null, forceStart = true) }
        } else {
            update(id) { it.copy(state = TaskState.QUEUED, error = null, forceStart = true) }
        }
        ensureService()
        schedule()
    }

    /** Download again from zero (keeps the entry). */
    fun restart(id: String) {
        val t = find(id) ?: return
        jobs[id]?.cancel()
        if (t.kind == TaskKind.MEDIA) MediaEngine.cancel(id)
        if (t.kind == TaskKind.TORRENT) {
            torrents.remove(id)
            torrents.deleteResume(id)
        }
        deleteTemps(id)
        update(id) {
            it.copy(
                state = TaskState.QUEUED, progress = 0f, downloaded = 0, segments = emptyList(),
                error = null, speed = 0, filePath = if (t.kind == TaskKind.TORRENT) null else it.filePath,
                etag = null, lastModified = null, validatorHost = null, waitReason = null,
                hashVerified = 0, hashInfo = null, scanLevel = 0, scanInfo = null, metaInfo = null,
                boostBytes = 0, boostConns = 0,
            )
        }
        ensureService()
        schedule()
    }

    /**
     * Refresh link (like IDM): give a paused or failed download a fresh address and continue
     * from where it stopped. If the new link points to a different file, it restarts from zero.
     */
    fun refreshLink(id: String, newUrl: String) {
        val t = find(id) ?: return
        val u = newUrl.trim()
        // Only web links: a refreshed link can never point at a local file or another scheme.
        if (!(u.startsWith("http://", true) || u.startsWith("https://", true)) || u.length > 8192) return
        jobs[id]?.cancel()
        if (t.kind == TaskKind.MEDIA) MediaEngine.cancel(id)
        update(id) { it.copy(url = u, state = TaskState.QUEUED, error = null, speed = 0, waitReason = null) }
        ensureService()
        schedule()
    }

    fun pauseAll() = _tasks.value.filter { it.isActive && it.state != TaskState.SEEDING }.forEach { pause(it.id) }

    fun resumeAll() = _tasks.value.filter { it.state == TaskState.PAUSED || it.state == TaskState.FAILED }.forEach { resume(it.id) }

    fun remove(id: String, deleteFile: Boolean) {
        val t = find(id) ?: return
        jobs[id]?.cancel()
        if (t.kind == TaskKind.MEDIA) MediaEngine.cancel(id)
        if (t.kind == TaskKind.TORRENT) torrents.remove(id)
        _tasks.update { list -> list.filterNot { it.id == id } }
        speedHistory.remove(id)
        taskLimiters.remove(id)
        scope.launch {
            delay(500)
            deleteTemps(id)
            if (deleteFile) Storage.deleteOwned(app, t.filePath)
            t.torrentFile?.let { Storage.deleteOwned(app, it) }
            torrents.deleteResume(id)
        }
        schedule()
    }

    fun clearFinished() {
        _tasks.update { list -> list.filterNot { it.state == TaskState.DONE } }
    }

    fun setSequential(id: String, on: Boolean) {
        torrents.setSequential(id, on)
        update(id) { it.copy(sequential = on) }
    }

    fun torrentFiles(id: String) = torrents.files(id)

    fun setTorrentFileWanted(id: String, index: Int, wanted: Boolean) {
        torrents.setFileWanted(id, index, wanted)
        // Remembered, so the choice survives stop / restart of the app.
        update(id) { t -> t.copy(skipFiles = if (wanted) t.skipFiles - index else (t.skipFiles + index).distinct()) }
    }

    // ---------- history export / import ----------

    fun exportHistory(): String = TaskStore.exportJson(_tasks.value)

    /** Adds entries from an exported file. Nothing starts automatically. Returns how many were added. */
    fun importHistory(text: String): Int {
        val incoming = TaskStore.importJson(text)
        val existingIds = _tasks.value.map { it.id }.toSet()
        val existingUrls = _tasks.value.map { it.url }.toSet()
        val fresh = incoming
            .filter { it.url !in existingUrls }
            .map { t ->
                val id = if (t.id in existingIds) newId() else t.id
                val st = when (t.state) {
                    TaskState.DONE, TaskState.SEEDING -> TaskState.DONE
                    TaskState.FAILED -> TaskState.FAILED
                    else -> TaskState.PAUSED
                }
                // Imported part progress can't be trusted on this phone: resume restarts unfinished items.
                t.copy(
                    id = id, state = st, speed = 0, uploadSpeed = 0,
                    segments = if (st == TaskState.DONE) t.segments else emptyList(),
                    torrentFile = null,
                    filePath = t.filePath?.takeIf { p -> File(p).exists() && Storage.isOwned(app, File(p)) },
                )
            }
        _tasks.update { it + fresh }
        return fresh.size
    }

    // ---------- scheduling ----------

    private fun ensureService() {
        try {
            DownloadService.start(app)
        } catch (_: Exception) {
            // Starting a foreground service from the background is blocked on Android 12+;
            // it starts again the next time the user acts in the app or a notification.
        }
    }

    fun schedule() {
        if (!initialized) return
        synchronized(lock) {
            val s: AppSettings = settingsNow
            val d = deviceNow()
            if (s.wifiOnly && !isUnmetered()) {
                // Global "Wi-Fi only": everything waits, and the list says why.
                _tasks.value.filter { it.state == TaskState.QUEUED && !jobs.containsKey(it.id) && it.waitReason == null }
                    .forEach { q -> update(q.id) { it.copy(waitReason = "Waiting for Wi-Fi") } }
                return
            }
            val list = _tasks.value

            /** Per-download conditions: returns true when the task may start now. */
            fun allowed(t: DownloadTask): Boolean {
                val reason = Conditions.blockReason(t, d)
                if (reason != t.waitReason) update(t.id) { it.copy(waitReason = reason) }
                return reason == null
            }

            list.filter { it.kind == TaskKind.TORRENT && it.state == TaskState.QUEUED && !jobs.containsKey(it.id) }
                .forEach { t ->
                    if (!allowed(t)) return@forEach
                    if (torrents.has(t.id)) {
                        // Already loaded (was held for a condition): just continue it.
                        if (t.forceStart) torrents.forceStart(t.id) else torrents.resume(t.id)
                        update(t.id) { it.copy(state = TaskState.RUNNING, error = null) }
                    } else start(t)
                }

            var running = list.count { it.kind != TaskKind.TORRENT && (it.state == TaskState.RUNNING || it.state == TaskState.FETCHING) }
            for (t in list.sortedBy { it.createdAt }) {
                if (running >= s.maxParallel) break
                if (t.kind == TaskKind.TORRENT || t.state != TaskState.QUEUED || jobs.containsKey(t.id)) continue
                if (!allowed(t)) continue
                if (t.kind == TaskKind.MEDIA && !MediaEngine.ready.value) continue
                start(t)
                running++
            }
        }
    }

    // ---------- conditions ----------

    @Volatile
    private var deviceAt = 0L

    /** Current network / battery / temperature (re-read at most once a second). */
    private fun deviceNow(): Conditions.Device {
        val now = android.os.SystemClock.elapsedRealtime()
        val d = device
        if (d != null && now - deviceAt < 1000) return d
        return Conditions.read(app).also {
            device = it
            deviceAt = now
        }
    }

    /** Network, charger, battery or temperature changed: re-check every download's conditions. */
    private fun onDeviceChanged() {
        if (!initialized) return
        synchronized(this) {
            deviceJob?.cancel()
            deviceJob = scope.launch {
                delay(600) // let quick flaps (Wi-Fi hand-over) settle
                enforce()
            }
        }
    }

    private fun enforce() {
        device = null
        val d = deviceNow()
        for (t in _tasks.value) {
            val running = t.state == TaskState.RUNNING || t.state == TaskState.FETCHING
            if (running && !(t.kind == TaskKind.TORRENT && t.forceStart)) {
                val reason = Conditions.blockReason(t, d)
                if (reason != null) {
                    hold(t.id, reason)
                    continue
                }
            }
            // Cool-down: cap hot downloads, lift the cap when the phone has cooled.
            val cap = Conditions.coolCap(t, d)
            taskLimiters[t.id]?.bytesPerSec = cap
            if (t.kind == TaskKind.TORRENT && (t.state == TaskState.RUNNING || t.state == TaskState.SEEDING)) {
                torrents.setTaskLimit(t.id, cap)
            }
        }
        schedule()
    }

    private fun registerDeviceWatchers() {
        runCatching {
            val receiver = object : android.content.BroadcastReceiver() {
                private var lastLevel = -1
                private var lastPlugged = -1
                override fun onReceive(c: Context, i: android.content.Intent) {
                    if (i.action == android.content.Intent.ACTION_BATTERY_CHANGED) {
                        val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                        val plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
                        // Battery broadcasts are frequent: only react when level or plug state changes.
                        if (level == lastLevel && plugged == lastPlugged) return
                        lastLevel = level
                        lastPlugged = plugged
                    }
                    onDeviceChanged()
                }
            }
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_BATTERY_CHANGED)
                addAction(android.content.Intent.ACTION_POWER_CONNECTED)
                addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
            }
            androidx.core.content.ContextCompat.registerReceiver(
                app, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        runCatching {
            app.getSystemService(android.os.PowerManager::class.java)
                ?.addThermalStatusListener(androidx.core.content.ContextCompat.getMainExecutor(app)) { onDeviceChanged() }
        }
    }

    private fun start(t: DownloadTask) {
        val first = if (t.kind == TaskKind.TORRENT && t.torrentFile == null) TaskState.FETCHING else TaskState.RUNNING
        update(t.id) { it.copy(state = first, error = null) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                checkProxy()
                when (t.kind) {
                    TaskKind.MEDIA -> runMedia(t.id)
                    TaskKind.HTTP -> runHttp(t.id)
                    TaskKind.TORRENT -> runTorrent(t.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (isRetryable(e) && !hasNetwork() && find(t.id)?.let { it.state == TaskState.RUNNING || it.state == TaskState.FETCHING } == true) {
                    // The connection dropped because the phone went offline: wait and continue from
                    // where it stopped when the network is back (doesn't use up an automatic retry).
                    device = null
                    update(t.id) { it.copy(state = TaskState.QUEUED, waitReason = "Waiting for network", speed = 0, uploadSpeed = 0, connections = 0) }
                    return@launch
                }
                val msg = friendlyError(e)
                val current = find(t.id)
                val retry = settingsNow.autoRetry && isRetryable(e) && (current?.retries ?: 0) < MAX_AUTO_RETRIES
                update(t.id) {
                    if (it.state == TaskState.RUNNING || it.state == TaskState.FETCHING)
                        it.copy(
                            state = TaskState.FAILED, speed = 0, uploadSpeed = 0, connections = 0,
                            error = if (retry) "$msg — retrying automatically" else msg,
                            retries = if (retry) it.retries + 1 else it.retries,
                        )
                    else it
                }
                if (retry) {
                    val attempt = (current?.retries ?: 0) + 1
                    scope.launch {
                        delay(15_000L * attempt)
                        val now = find(t.id)
                        if (now != null && now.state == TaskState.FAILED && hasNetwork()) resume(t.id)
                    }
                }
            } finally {
                jobs.remove(t.id)
                taskLimiters.remove(t.id)
                schedule()
            }
        }
        jobs[t.id] = job
        job.start()
    }

    /** With Tor selected, make sure Orbot is running before downloading. */
    private suspend fun checkProxy() {
        val s = settingsNow
        val p = s.effectiveProxy ?: return
        if (Net.isProxyReachable(p)) return
        if (s.proxyMode == ProxyMode.TOR) {
            if (!Net.isOrbotInstalled(app)) throw IOException("Tor needs the Orbot app. Install Orbot or turn Tor off in Settings.")
            Net.requestTorStart(app)
            repeat(30) {
                delay(1000)
                if (Net.isProxyReachable(p)) return
            }
            throw IOException("Tor didn't start. Open Orbot, connect, then tap Resume.")
        }
        throw IOException("Can't reach the proxy ${p.host}:${p.port}. Check Settings › Proxy.")
    }

    private const val MAX_AUTO_RETRIES = 5

    /** Network hiccups are retried; expired links, full storage and bad links are not. */
    private fun isRetryable(e: Throwable): Boolean {
        if (e is LinkExpiredException) return false
        if (e is MegaException && !e.retryable) return false
        val m = (e.message ?: "").lowercase()
        if ("no space" in m || "enospc" in m || "unsupported url" in m || "private" in m || "login" in m) return false
        return e is IOException || "timeout" in m || "unable to resolve" in m || "connection" in m || "network" in m
    }

    private fun hasNetwork(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** Network came back: resume downloads that failed because of it. */
    private fun retryAfterNetwork() {
        if (!settingsNow.autoRetry) return
        _tasks.value.filter { it.state == TaskState.FAILED && it.retries in 1..MAX_AUTO_RETRIES && it.error?.contains("retrying") == true }
            .forEach { resume(it.id) }
    }

    private fun friendlyError(e: Throwable): String {
        if (e is LinkExpiredException) return e.message ?: "Link expired"
        val m = (e.message ?: e.javaClass.simpleName).lines().firstOrNull { it.isNotBlank() } ?: "Unknown error"
        return when {
            m.contains("Unsupported URL", true) -> "No downloadable media on this page"
            m.contains("Private", true) -> "This post is private"
            m.contains("login", true) || m.contains("sign in", true) -> "This content needs a login"
            m.contains("Unable to resolve host", true) || m.contains("UnknownHost", true) -> "No internet connection"
            m.contains("ENOSPC", true) || m.contains("No space", true) -> "Phone storage is full"
            else -> m.removePrefix("ERROR: ").take(180)
        }
    }

    private suspend fun runMedia(id: String) {
        val t = find(id) ?: return
        val tmp = tempFor(t)
        // Cool-down is applied when the video engine starts (it can't change speed mid-way).
        val cap = Conditions.coolCap(t, deviceNow())
        val out = MediaEngine.download(t, tmp, settingsNow, capBytesPerSec = cap) { pct, eta, total, speed ->
            recordSpeed(id, speed)
            update(id) {
                if (it.state != TaskState.RUNNING) it else it.copy(
                    progress = pct, etaSec = eta, speed = speed, connections = settingsNow.threads,
                    total = if (total > 0) total else it.total,
                    downloaded = if (total > 0) (total * pct).toLong() else it.downloaded,
                )
            }
        }
        val final = Storage.moveInto(out, folderFor(t, out.name))
        tmp.deleteRecursively()
        update(id) { it.copy(title = if (it.toVault) it.title else final.nameWithoutExtension, total = final.length(), downloaded = final.length()) }
        finish(id, final)
    }

    private suspend fun runHttp(id: String) {
        val t = find(id) ?: return
        if (Mega.isLink(t.url)) return runMega(id)
        val s = settingsNow
        val tmp = tempFor(t)
        val part = File(tmp, "data.part")
        val taskLimiter = RateLimiter(Conditions.coolCap(t, deviceNow()), parent = limiter)
        taskLimiters[id] = taskLimiter
        val dl = HttpDownloader(client(), taskLimiter)

        val probe = dl.probe(t.url, t.headers, t.fileName)
        val host = Links.host(probe.finalUrl)
        // Saved parts are only kept for the same file: same size and, from the same server,
        // the same ETag / Last-Modified. A refreshed link from another mirror is compared by size (like IDM).
        val sameServer = t.validatorHost != null && t.validatorHost == host
        val validatorsChanged = sameServer && (
            (t.etag != null && probe.etag != null && t.etag != probe.etag) ||
                (t.lastModified != null && probe.lastModified != null && t.lastModified != probe.lastModified)
            )
        val sameFile = t.total > 0 && probe.total == t.total && t.resumable && probe.ranged && !validatorsChanged
        // One connection, unknown size: keep the bytes only if the server still describes the same file.
        val sameStream = !probe.ranged && part.exists() && part.length() > 0 && sameServer && !validatorsChanged &&
            (probe.etag != null || probe.lastModified != null) && (probe.total <= 0 || probe.total == t.total)
        val segments = if (sameFile) t.segments else emptyList()
        if (!sameFile && !sameStream) part.delete()
        update(id) {
            it.copy(
                total = if (probe.total > 0) probe.total else 0, resumable = probe.ranged,
                fileName = it.fileName ?: probe.name,
                title = if (it.toVault) it.title else if (it.fileName == null) probe.name else it.title,
                mime = probe.mime, segments = segments,
                etag = probe.etag, lastModified = probe.lastModified, validatorHost = host,
                error = if (validatorsChanged) null else it.error,
            )
        }

        val threads = if (t.threads > 0) t.threads else s.threads
        // Download booster (Wi-Fi + mobile data): only for big files that support parts.
        val boosted = DownloadBooster.allowed(app, s, t.wifiOnly, probe.total, probe.ranged) && threads >= 2
        val worker = if (boosted) {
            DownloadBooster.acquire(app)
            try {
                DownloadBooster.awaitMobile(3000)
            } catch (e: CancellationException) {
                DownloadBooster.release(app)
                throw e
            }
            HttpDownloader(client(), taskLimiter, DownloadBooster.link(app, client()) { settingsNow })
        } else dl
        val boostStart = t.boostBytes
        var lastBoost = 0L
        val onProgress: (Long, Long, Int, List<com.dedseec.ddm.data.Segment>) -> Unit = { done, speed, conns, segs ->
            val b = worker.boostBytes.get()
            val mobileDelta = (b - lastBoost).coerceAtLeast(0)
            lastBoost = b
            recordSpeed(id, speed, mobileDelta)
            update(id) {
                if (it.state != TaskState.RUNNING) it.copy(
                    segments = if (segs.isEmpty()) it.segments else segs, boostConns = 0, boostBytes = boostStart + b,
                ) else it.copy(
                    boostConns = worker.boostOpen.get(), boostBytes = boostStart + b,
                    downloaded = done, speed = speed, connections = conns,
                    segments = if (segs.isEmpty()) it.segments else segs,
                    progress = if (probe.total > 0) (done.toFloat() / probe.total).coerceIn(0f, 1f) else 0f,
                    etaSec = if (speed > 0 && probe.total > 0) (probe.total - done) / speed else -1,
                )
            }
        }
        try {
            try {
                worker.download(probe.finalUrl, t.headers, part, probe.total, probe.ranged, threads, segments, probe.ifRange, onProgress)
            } catch (e: FileChangedException) {
                // The server's file changed mid-download: parts of two versions must never be mixed. Start over once.
                part.delete()
                update(id) { it.copy(segments = emptyList(), downloaded = 0, progress = 0f) }
                worker.download(probe.finalUrl, t.headers, part, probe.total, probe.ranged, threads, emptyList(), null, onProgress)
            }
        } finally {
            if (boosted) DownloadBooster.release(app)
            update(id) { it.copy(boostConns = 0) }
        }
        if (probe.total > 0 && part.length() != probe.total) throw IOException("Size mismatch, tap Restart")

        val name = Storage.sanitize(find(id)?.fileName ?: probe.name)
        val named = File(tmp, name)
        if (!part.renameTo(named)) throw IOException("Couldn't save the file")
        val final = Storage.moveInto(named, folderFor(t, name))
        tmp.deleteRecursively()
        update(id) {
            it.copy(title = if (it.toVault) it.title else final.name, segments = emptyList(), total = final.length(), downloaded = final.length())
        }
        finish(id, final)
    }

    // ---------- MEGA (v3.5) ----------

    /**
     * MEGA file (or one file of a shared folder). Every start / resume asks MEGA for the file and a fresh
     * download address; the file is fetched over several connections and decrypted as it arrives, and the
     * part positions are saved like any other download, so it continues from exactly where it stopped
     * (after stop, crash, reboot, network loss or MEGA's transfer limit). MEGA's own integrity check runs
     * at the end and shows as "✓ verified" in the list.
     */
    private suspend fun runMega(id: String) {
        val t = find(id) ?: return
        if (Mega.isFolderLink(t.url)) return expandMegaFolder(id)
        val s = settingsNow
        val c = client()
        val link = Mega.parse(t.url) ?: throw MegaException(Mega.problem(t.url) ?: "Not a MEGA link", false)
        val info = Mega.file(c, t.url)
        val tmp = tempFor(t)
        val part = File(tmp, "data.part")
        // Saved parts are only reused for the very same MEGA file (same handle, same size).
        val validator = "mega:" + info.id
        val sameFile = t.etag == validator && t.total == info.size && t.segments.isNotEmpty() &&
            part.exists() && part.length() == info.size
        val segments = if (sameFile) t.segments else emptyList()
        if (!sameFile) part.delete()
        update(id) {
            it.copy(
                total = info.size, resumable = true,
                fileName = it.fileName ?: info.name,
                title = if (it.toVault) it.title else if (it.fileName == null) info.name else it.title,
                mime = Storage.mimeOf(it.fileName ?: info.name).takeIf { m -> m != "*/*" },
                segments = segments, etag = validator, lastModified = null, validatorHost = MEGA_HOST,
            )
        }

        val taskLimiter = RateLimiter(Conditions.coolCap(t, deviceNow()), parent = limiter)
        taskLimiters[id] = taskLimiter
        val threads = if (t.threads > 0) t.threads else s.threads
        val dl = MegaDownloader(client(), taskLimiter, info.key, info.url) {
            Mega.downloadUrl(client(), link, link.child.takeIf { link.isFolder })
        }
        dl.download(part, info.size, threads, segments) { done, speed, conns, segs ->
            recordSpeed(id, speed)
            update(id) {
                if (it.state != TaskState.RUNNING) it.copy(segments = if (segs.isEmpty()) it.segments else segs)
                else it.copy(
                    downloaded = done, speed = speed, connections = conns,
                    segments = if (segs.isEmpty()) it.segments else segs,
                    progress = if (info.size > 0) (done.toFloat() / info.size).coerceIn(0f, 1f) else 0f,
                    etaSec = if (speed > 0 && info.size > 0) (info.size - done) / speed else -1,
                )
            }
        }
        if (part.length() != info.size) throw IOException("Size mismatch, tap Restart")
        update(id) { it.copy(speed = 0, connections = 0) }
        val intact = info.size == 0L || Mega.verify(part, info.key)

        val name = Storage.sanitize(find(id)?.fileName ?: info.name)
        val named = File(tmp, name)
        if (!part.renameTo(named)) throw IOException("Couldn't save the file")
        val final = Storage.moveInto(named, folderFor(t, name))
        tmp.deleteRecursively()
        update(id) {
            it.copy(title = if (it.toVault) it.title else final.name, segments = emptyList(), total = final.length(), downloaded = final.length())
        }
        finish(id, final)
        // A checksum the user typed in is checked by the security center instead.
        val done = find(id)
        if (done != null && done.expectedHash == null) {
            setSecurity(
                id, hashVerified = if (intact) 1 else -1,
                hashInfo = if (intact) "MEGA integrity check passed" else "MEGA integrity check failed: the file may be damaged. Tap Restart.",
            )
            if (!intact) Security.warn(app, done, "MEGA integrity check failed", "The file may be damaged. Open its details and tap Restart.")
        }
    }

    /**
     * A MEGA folder link: list the folder and replace this entry with one download per file (same folder,
     * conditions, connections, vault and schedule choices). Files go to Download/DDM/<folder name>, and
     * sub-folders to "<folder> - <sub-folder>".
     */
    private suspend fun expandMegaFolder(id: String) {
        val t = find(id) ?: return
        val link = Mega.parse(t.url) ?: throw MegaException(Mega.problem(t.url) ?: "Not a MEGA link", false)
        val folder = Mega.folder(client(), t.url)
        if (folder.files.isEmpty()) throw MegaException("This MEGA folder has no files.", false)
        val current = find(id) ?: return
        if (current.state != TaskState.RUNNING) return // stopped or removed while listing
        val top = current.subdir ?: Storage.sanitize(folder.name).take(60)
        val kids = folder.files.mapIndexed { i, f ->
            val sub = if (f.path.isBlank()) top
            else Storage.sanitize(top + " - " + f.path.split('/').filter { it.isNotBlank() }.joinToString(" - ")).take(60)
            current.copy(
                id = newId(), url = link.fileInFolder(f.node),
                title = if (current.toVault) PRIVATE_TITLE else f.name, fileName = f.name,
                subdir = sub, total = f.size, mime = null,
                state = TaskState.QUEUED, createdAt = current.createdAt + i,
                progress = 0f, downloaded = 0, speed = 0, connections = 0, segments = emptyList(),
                error = null, waitReason = null, retries = 0, expectedHash = null,
                etag = null, lastModified = null, validatorHost = null,
            )
        }
        _tasks.update { list -> list.flatMap { if (it.id == id) kids else listOf(it) } }
        speedHistory.remove(id)
        deleteTemps(id)
        saveNow()
    }

    private const val MEGA_HOST = "mega.nz"

    private fun runTorrent(id: String) {
        val t = find(id) ?: return
        torrents.ensureStarted(settingsNow)
        val tfile = t.torrentFile?.let(::File)?.takeIf { it.exists() } ?: run {
            val bytes = torrents.fetchMagnet(t.url, 120)
                ?: throw IOException("Couldn't get torrent details from peers. Try again later.")
            val f = File(app.filesDir, "torrents/$id.torrent")
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
            update(id) { it.copy(torrentFile = f.absolutePath) }
            f
        }
        val current = find(id) ?: return
        if (current.state == TaskState.PAUSED) return
        val name = torrents.add(
            id, tfile, Storage.dir(app, current.subdir ?: "Torrents"), current.sequential, current.forceStart, current.skipFiles,
        )
        torrents.setTaskLimit(id, Conditions.coolCap(current, deviceNow()))
        update(id) { it.copy(state = TaskState.RUNNING, title = name, filePath = torrents.savePath(id), waitReason = null) }
    }

    private fun pollTorrents() {
        val seed = settingsNow.seedAfterFinish
        for (t in _tasks.value) {
            if (t.kind != TaskKind.TORRENT || (t.state != TaskState.RUNNING && t.state != TaskState.SEEDING)) continue
            val st = torrents.status(t.id) ?: continue
            recordSpeed(t.id, st.down)
            if (t.state == TaskState.RUNNING && st.total > 0 && st.progress >= 1f) {
                if (!seed) torrents.stop(t.id)
                if (!seed) torrents.deleteResume(t.id)
                update(t.id) {
                    it.copy(
                        state = if (seed) TaskState.SEEDING else TaskState.DONE, progress = 1f,
                        downloaded = st.total, total = st.total, speed = 0, uploadSpeed = if (seed) st.up else 0,
                        filePath = torrents.savePath(t.id) ?: it.filePath, finishedAt = System.currentTimeMillis(),
                    )
                }
                torrents.savePath(t.id)?.let { Storage.scan(app, File(it)) }
                ReviewPrompt.onDownloadFinished(app)
            } else {
                update(t.id) {
                    it.copy(
                        progress = st.progress, downloaded = st.done, total = st.total,
                        speed = st.down, uploadSpeed = st.up, seeds = st.seeds, peers = st.peers, connections = st.peers,
                        etaSec = if (st.down > 0) (st.total - st.done) / st.down else -1,
                    )
                }
            }
        }
    }

    private suspend fun finish(id: String, file: File) {
        val t = find(id)
        val isPrivate = t?.toVault == true
        update(id) {
            it.copy(
                // A private (vault) file is only reachable through the locked vault, never by a path in the list.
                state = TaskState.DONE, progress = 1f, speed = 0, connections = 0,
                filePath = if (it.toVault) null else file.absolutePath,
                etaSec = 0, finishedAt = System.currentTimeMillis(), retries = 0, error = null, waitReason = null,
                etag = null, lastModified = null, validatorHost = null,
            )
        }
        // Stealth downloads stay out of the gallery and the media index.
        if (!isPrivate) Storage.scan(app, file)
        ReviewPrompt.onDownloadFinished(app)
        if (t != null) {
            // Checksum, metadata and malware checks run after the file is saved (they never block the download).
            scope.launch { runCatching { Security.afterDownload(app, t, file, settingsNow) } }
        }
        if (!isPrivate && settingsNow.autoExtract && Storage.isArchive(file.name)) {
            runCatching { Archives.extract(app, file) }
        }
    }

    /** Security results for a finished download (checksum, file scan). */
    fun setSecurity(
        id: String,
        hashVerified: Int? = null,
        hashInfo: String? = null,
        scanLevel: Int? = null,
        scanInfo: String? = null,
        metaInfo: String? = null,
    ) = update(id) {
        it.copy(
            hashVerified = hashVerified ?: it.hashVerified,
            hashInfo = hashInfo ?: it.hashInfo,
            scanLevel = scanLevel ?: it.scanLevel,
            scanInfo = scanInfo ?: it.scanInfo,
            metaInfo = metaInfo ?: it.metaInfo,
        )
    }

    fun setExpectedHash(id: String, hash: String?) = update(id) { it.copy(expectedHash = TaskStore.cleanHash(hash)) }

    // ---------- network ----------

    private fun isUnmetered(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun registerPowerReceiver() {
        runCatching {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) = checkPendingSchedule()
            }
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_POWER_CONNECTED)
            androidx.core.content.ContextCompat.registerReceiver(
                app, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    private fun registerNetworkCallback() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    device = null
                    onDeviceChanged()
                    schedule()
                    checkPendingSchedule()
                    scope.launch {
                        delay(3000)
                        retryAfterNetwork()
                    }
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    device = null
                    onDeviceChanged()
                    schedule()
                    checkPendingSchedule()
                }

                override fun onLost(network: Network) {
                    // Wi-Fi gone / offline: Wi-Fi-only downloads wait, the rest wait for any network.
                    device = null
                    onDeviceChanged()
                }
            })
        }
    }
}
