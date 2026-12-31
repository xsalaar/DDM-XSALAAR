package com.dedseec.ddm.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dedseec.ddm.Constants
import com.dedseec.ddm.DdmApp
import com.dedseec.ddm.data.AppSettings
import com.dedseec.ddm.data.DefaultQuality
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.ProxyMode
import com.dedseec.ddm.engine.ArchiveFormat
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.Links
import com.dedseec.ddm.engine.MediaEngine
import com.dedseec.ddm.engine.MediaInfo
import com.dedseec.ddm.engine.MediaOption
import com.dedseec.ddm.engine.Net
import com.dedseec.ddm.engine.PopupRequest
import com.dedseec.ddm.engine.ReviewPrompt
import com.dedseec.ddm.engine.StatusItem
import com.dedseec.ddm.engine.StatusRepo
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.engine.ToolInput
import com.dedseec.ddm.engine.ToolJob
import com.dedseec.ddm.engine.Tools
import com.dedseec.ddm.engine.TorrentFileEntry
import com.dedseec.ddm.engine.VideoPreset
import com.dedseec.ddm.service.BubbleService
import com.dedseec.ddm.service.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

sealed interface Sheet {
    data object Hidden : Sheet
    data class Loading(val url: String) : Sheet
    data class Media(val info: MediaInfo) : Sheet
    data class Error(val url: String, val message: String, val canDownloadAsFile: Boolean) : Sheet
    data class Batch(val urls: List<String>) : Sheet
}

data class Detected(val url: String, val type: Links.Type, val count: Int = 1, val text: String = url)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val ddm = application as DdmApp
    private val prefs = application.getSharedPreferences("ddm_state", 0)

    val settings: StateFlow<AppSettings> = ddm.settings.state
    val tasks: StateFlow<List<DownloadTask>> = DownloadEngine.tasks
    val engineReady: StateFlow<Boolean> = MediaEngine.ready
    val toolJobs: StateFlow<List<ToolJob>> = Tools.jobs
    val reviewPrompt: StateFlow<Boolean> = ReviewPrompt.show

    private val _detected = MutableStateFlow<Detected?>(null)
    val detected: StateFlow<Detected?> = _detected.asStateFlow()

    private val _sheet = MutableStateFlow<Sheet>(Sheet.Hidden)
    val sheet: StateFlow<Sheet> = _sheet.asStateFlow()

    /** Download whose details sheet is open. */
    private val _detailId = MutableStateFlow<String?>(null)
    val detailId: StateFlow<String?> = _detailId.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun say(msg: String) {
        _messages.tryEmit(msg)
    }

    // ---------- link detection ----------

    /** Called when the app gains focus and auto-detect is on. Only new links are shown. */
    fun onClipboard(text: String?) {
        val all = Links.extractAll(text)
        val url = all.firstOrNull() ?: return
        val key = all.joinToString("\n")
        if (prefs.getString("last_clip", null) == key) return
        prefs.edit().putString("last_clip", key).apply()
        val type = Links.classify(url)
        _detected.value = Detected(url, type, all.size, text ?: url)
        // Start reading the video while the "Download this?" card is still on screen, so its
        // qualities are usually ready by the time it is tapped.
        if (type == Links.Type.YOUTUBE || type == Links.Type.SOCIAL) {
            com.dedseec.ddm.engine.PageExtractor.prefetch(com.dedseec.ddm.engine.DownloadEngine.appContext, url)
        }
    }

    fun dismissDetected() {
        _detected.value = null
    }

    /** A link that arrived by Share, the tile, the bubble or a magnet click. */
    fun handleIncoming(text: String?) {
        val all = Links.extractAll(text)
        if (all.isEmpty()) {
            say("No link found")
            return
        }
        prefs.edit().putString("last_clip", all.joinToString("\n")).apply()
        // Links from other apps never start on their own: files and torrents get a confirm sheet,
        // videos open the format picker.
        val single = all.singleOrNull()
        if (single != null && Links.classify(single).let {
                it == Links.Type.MAGNET || it == Links.Type.TORRENT_FILE || it == Links.Type.DIRECT_FILE ||
                    it == Links.Type.MEGA
            }
        ) {
            _sheet.value = Sheet.Batch(all)
        } else {
            analyze(text ?: "")
        }
    }

    /** Main entry: one link opens the right flow, several links open the batch sheet. */
    fun analyze(raw: String) {
        val all = Links.extractAll(raw)
        if (all.isEmpty()) {
            say("That doesn't look like a link")
            return
        }
        _detected.value = null
        if (all.size > 1) {
            _sheet.value = Sheet.Batch(all)
            return
        }
        val url = all.first()
        DownloadEngine.findDone(url)?.let { say("Already downloaded once — downloading again") }
        val type = Links.classify(url)
        when (type) {
            Links.Type.MAGNET -> {
                DownloadEngine.addMagnet(url); say("Torrent added")
            }
            Links.Type.TORRENT_FILE -> {
                DownloadEngine.addTorrentUrl(url); say("Torrent added")
            }
            Links.Type.DIRECT_FILE -> {
                DownloadEngine.addHttp(url, null, emptyMap()); say("Download started")
            }
            Links.Type.MEGA -> {
                val problem = com.dedseec.ddm.engine.Mega.problem(url)
                if (problem != null) {
                    say(problem)
                } else {
                    DownloadEngine.addHttp(url, null, emptyMap())
                    say(if (com.dedseec.ddm.engine.Mega.isFolderLink(url)) "MEGA folder added" else "MEGA download started")
                }
            }
            else -> {
                val q = settings.value.defaultQuality
                if (q != DefaultQuality.ASK && type != Links.Type.WEB) {
                    DownloadEngine.addMediaQuick(url, q)
                    say("Quick download · ${q.label}")
                } else {
                    fetchFormats(url, type)
                }
            }
        }
    }

    /** Batch: every link is queued. Videos use the default quality (Best if set to Ask). */
    fun downloadBatch(urls: List<String>) {
        val q = settings.value.defaultQuality
        urls.forEach { url ->
            when (Links.classify(url)) {
                Links.Type.MAGNET -> DownloadEngine.addMagnet(url)
                Links.Type.TORRENT_FILE -> DownloadEngine.addTorrentUrl(url)
                Links.Type.DIRECT_FILE, Links.Type.WEB -> DownloadEngine.addHttp(url, null, emptyMap())
                Links.Type.MEGA -> DownloadEngine.addHttp(url, null, emptyMap())
                else -> DownloadEngine.addMediaQuick(url, q)
            }
        }
        _sheet.value = Sheet.Hidden
        say("${urls.size} downloads added")
    }

    /** Live text for the loading sheet ("Opening the page to find its video…"). */
    val extractStatus: StateFlow<String?> = com.dedseec.ddm.engine.PageExtractor.status

    /** Streams the built-in browser saw while you watched (Grab media uses them). */
    val browserStreams = com.dedseec.ddm.engine.StreamCollector()

    private fun fetchFormats(
        url: String,
        type: Links.Type,
        headers: Map<String, String> = emptyMap(),
        captured: List<com.dedseec.ddm.engine.Stream> = emptyList(),
        capturedDrm: Boolean = false,
        pageTitle: String? = null,
    ) {
        _sheet.value = Sheet.Loading(url)
        viewModelScope.launch {
            try {
                // Video engine (1,800+ sites) → video you were watching → hidden page player → embedded players.
                val info = com.dedseec.ddm.engine.PageExtractor.extract(ddm, url, headers, captured, capturedDrm, pageTitle)
                if (_sheet.value is Sheet.Loading) _sheet.value = Sheet.Media(info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.dedseec.ddm.engine.ExtractException) {
                com.dedseec.ddm.engine.SiteRules.onExtractFailed(ddm)
                if (_sheet.value is Sheet.Loading) _sheet.value = Sheet.Error(url, e.message ?: "No video found", e.canTryAsFile && type == Links.Type.WEB)
            } catch (e: Throwable) {
                com.dedseec.ddm.engine.SiteRules.onExtractFailed(ddm)
                if (_sheet.value is Sheet.Loading) {
                    _sheet.value = Sheet.Error(url, friendly(e), type == Links.Type.WEB)
                }
            }
        }
    }

    /**
     * Browser "Grab media": the page you're on, plus every video stream it played (with its
     * cookies and Referer, so logged-in and protected-by-referer players work too).
     */
    fun grabFromBrowser(pageUrl: String, pageTitle: String?, userAgent: String?) {
        if (!(pageUrl.startsWith("http://") || pageUrl.startsWith("https://"))) return say("Open a web page first")
        _detected.value = null
        val headers = mutableMapOf<String, String>()
        if (!userAgent.isNullOrBlank()) headers["User-Agent"] = userAgent
        CookieManager.getInstance().getCookie(pageUrl)?.takeIf { it.length <= 8192 }?.let { headers["Cookie"] = it }
        fetchFormats(pageUrl, Links.classify(pageUrl), headers, browserStreams.snapshot(), browserStreams.drmSeen, pageTitle)
    }

    private fun friendly(e: Throwable): String {
        val m = (e.message ?: "").lines().firstOrNull { it.contains("ERROR") } ?: e.message ?: "Something went wrong"
        return when {
            m.contains("Unsupported URL", true) -> "No video found on this page."
            m.contains("Private", true) -> "This post is private."
            m.contains("login", true) || m.contains("sign in", true) || m.contains("cookies", true) ->
                "This content needs a login, so it can't be downloaded."
            m.contains("Unable to resolve host", true) || m.contains("Failed to resolve", true) -> "No internet connection."
            else -> m.removePrefix("ERROR: ").take(200) + "\n\nTip: Settings › Update video engine fixes most failed links."
        }
    }

    fun closeSheet() {
        _sheet.value = Sheet.Hidden
    }

    fun download(info: MediaInfo, option: MediaOption) {
        DownloadEngine.addMedia(info.url, info.title, option)
        _sheet.value = Sheet.Hidden
        say("Downloading ${option.label}")
    }

    fun downloadAsFile(url: String) {
        DownloadEngine.addHttp(url, null, emptyMap())
        _sheet.value = Sheet.Hidden
        say("Download started")
    }

    fun addBrowserDownload(url: String?, userAgent: String?, contentDisposition: String?, mime: String?, referer: String?) {
        if (url.isNullOrBlank() || url.startsWith("blob:") || url.startsWith("data:")) {
            say("This file is generated by the page and can't be captured")
            return
        }
        val name = Storage.fileNameFrom(contentDisposition, url, mime)
        val headers = mutableMapOf<String, String>()
        if (!userAgent.isNullOrBlank()) headers["User-Agent"] = userAgent
        CookieManager.getInstance().getCookie(url)?.let { headers["Cookie"] = it }
        if (!referer.isNullOrBlank() && referer.startsWith("http")) headers["Referer"] = referer
        if (settings.value.popupEnabled) {
            _popup.value = PopupRequest(url, headers, name, mime)
        } else {
            DownloadEngine.addHttp(url, name, headers)
            say("Downloading $name")
        }
    }

    // ---------- in-app download popup (browser downloads, QR codes) ----------

    private val _popup = MutableStateFlow<PopupRequest?>(null)
    val popup: StateFlow<PopupRequest?> = _popup.asStateFlow()

    fun showPopup(text: String) {
        if (Links.extractAll(text).isEmpty()) {
            say("No link found")
            return
        }
        if (settings.value.popupEnabled) _popup.value = PopupRequest(text.take(20_000)) else handleIncoming(text)
    }

    fun closePopup() {
        _popup.value = null
    }

    fun addTorrentUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val f = withContext(Dispatchers.IO) {
                    val tmp = File(getApplication<Application>().cacheDir, "in_${System.currentTimeMillis()}.torrent")
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { i ->
                        tmp.outputStream().use { o ->
                            // .torrent files are small; refuse anything huge.
                            val copied = i.copyTo(o)
                            if (copied > 20L * 1024 * 1024) throw IllegalStateException("too big")
                        }
                    }
                    tmp
                }
                if (f.length() == 0L) throw IllegalStateException("empty")
                DownloadEngine.addTorrentFile(f)
                f.delete()
                say("Torrent added")
            } catch (e: Exception) {
                say("Couldn't open that torrent file")
            }
        }
    }

    // ---------- downloads ----------

    fun showDetails(id: String?) {
        _detailId.value = id
    }

    fun pause(id: String) = DownloadEngine.pause(id)
    fun resume(id: String) = DownloadEngine.resume(id)
    fun forceStart(id: String) = DownloadEngine.forceStart(id)
    fun restart(id: String) = DownloadEngine.restart(id)
    fun remove(id: String, deleteFile: Boolean) = DownloadEngine.remove(id, deleteFile)
    fun pauseAll() = DownloadEngine.pauseAll()
    fun resumeAll() = DownloadEngine.resumeAll()
    fun clearFinished() = DownloadEngine.clearFinished()
    fun setSequential(id: String, on: Boolean) = DownloadEngine.setSequential(id, on)
    fun torrentFiles(id: String): List<TorrentFileEntry> = DownloadEngine.torrentFiles(id)
    fun setTorrentFileWanted(id: String, index: Int, wanted: Boolean) = DownloadEngine.setTorrentFileWanted(id, index, wanted)
    fun speedHistory(id: String) = DownloadEngine.speedHistory(id)

    fun refreshLink(id: String, newUrl: String) {
        val url = Links.extract(newUrl)
        if (url == null || !url.startsWith("http")) {
            say("Paste a valid http(s) link")
            return
        }
        DownloadEngine.refreshLink(id, url)
        say("Link refreshed — continuing download")
    }

    suspend fun checksums(path: String): Map<String, String> = Tools.checksums(File(path))

    // ---------- security center (v3.2) ----------

    suspend fun checkLink(url: String, headers: Map<String, String> = emptyMap()): com.dedseec.ddm.engine.LinkReport =
        com.dedseec.ddm.engine.LinkCheck.check(url.trim(), headers)

    fun setConditions(id: String, c: com.dedseec.ddm.engine.Conditions.Spec) = DownloadEngine.setConditions(id, c)

    /** Verifies a finished download against a checksum you paste. */
    fun verifyTask(id: String, expected: String) {
        val t = DownloadEngine.find(id) ?: return
        val f = t.filePath?.let(::File)?.takeIf { it.isFile } ?: return say("File not found")
        viewModelScope.launch {
            val (ok, msg) = com.dedseec.ddm.engine.Checksums.verify(f, expected)
            DownloadEngine.setExpectedHash(id, expected)
            DownloadEngine.setSecurity(id, hashVerified = if (ok) 1 else -1, hashInfo = msg)
            say(if (ok) "Checksum matches ✓" else "Checksum does NOT match")
        }
    }

    /** VirusTotal lookup of a finished download (hash only). */
    fun scanTask(id: String) {
        val t = DownloadEngine.find(id) ?: return
        val f = t.filePath?.let(::File)?.takeIf { it.isFile } ?: return say("File not found")
        viewModelScope.launch {
            val r = com.dedseec.ddm.engine.FileScan.virusTotal(f, settings.value.vtApiKey)
            DownloadEngine.setSecurity(id, scanLevel = r.level, scanInfo = r.text)
            say(r.text.take(80))
        }
    }

    suspend fun scanFile(file: File): com.dedseec.ddm.engine.ScanResult =
        com.dedseec.ddm.engine.FileScan.virusTotal(file, settings.value.vtApiKey)

    suspend fun inspectApk(file: File): com.dedseec.ddm.engine.ApkReport =
        com.dedseec.ddm.engine.ApkInspector.inspect(ddm, file)

    /** Removes GPS / camera / date details from a finished photo or video, in place. */
    fun stripTask(id: String) {
        val t = DownloadEngine.find(id) ?: return
        val f = t.filePath?.let(::File)?.takeIf { it.isFile } ?: return say("File not found")
        viewModelScope.launch {
            runCatching { com.dedseec.ddm.engine.MetaStrip.stripInPlace(ddm, f) }
                .onSuccess {
                    DownloadEngine.setSecurity(id, metaInfo = it)
                    Storage.scan(ddm, f)
                    say(it)
                }
                .onFailure { say(it.message ?: "Couldn't clean this file") }
        }
    }

    /** Cleans copies of picked photos / videos into Download/DDM/Cleaned. */
    fun stripPicked(inputs: List<ToolInput>) {
        inputs.take(50).forEach { input ->
            Tools.run(ddm, input.name, "Remove metadata") { _ -> com.dedseec.ddm.engine.MetaStrip.stripCopy(ddm, input) }
        }
    }

    /** A picked file as a real file (APK reading and hashing need a path). Caller deletes it. */
    suspend fun pickedToCache(input: ToolInput): File = withContext(Dispatchers.IO) {
        val dir = File(ddm.cacheDir, "scan").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }
        val f = File(dir, "${System.nanoTime()}_" + Storage.sanitize(input.name))
        input.open().use { s -> f.outputStream().use { s.copyTo(it) } }
        f
    }

    // ---------- vault PIN, decoy and disguise ----------

    fun hasVaultPin() = com.dedseec.ddm.engine.VaultLock.hasPin(ddm)
    fun hasDecoyPin() = com.dedseec.ddm.engine.VaultLock.hasDecoy(ddm)
    fun isDisguised() = com.dedseec.ddm.engine.Disguise.isOn(ddm)

    fun setVaultPin(pin: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (com.dedseec.ddm.engine.VaultLock.setPin(ddm, pin)) {
                say("Vault PIN saved")
                onDone()
            } else say("Use 4–12 digits, different from the decoy PIN")
        }
    }

    fun setDecoyPin(pin: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (com.dedseec.ddm.engine.VaultLock.setDecoy(ddm, pin)) {
                say("Decoy PIN saved")
                onDone()
            } else say("Set a vault PIN first, and use a different 4–12 digit decoy")
        }
    }

    fun clearDecoyPin() {
        com.dedseec.ddm.engine.VaultLock.clearDecoy(ddm)
        say("Decoy PIN removed")
    }

    /** Removes the PIN; the disguise is turned off too so DDM can't get stuck behind the calculator. */
    fun clearVaultPin() {
        if (isDisguised()) setDisguise(false)
        com.dedseec.ddm.engine.VaultLock.clearAll(ddm)
        say("Vault PIN removed — the vault uses your screen lock")
    }

    fun setDisguise(on: Boolean) {
        if (on && !hasVaultPin()) return say("Set a vault PIN first — it's the code that opens DDM from the calculator")
        runCatching { com.dedseec.ddm.engine.Disguise.apply(ddm, on) }
            .onSuccess {
                updateSettings { it.copy(disguiseIcon = on) }
                say(if (on) "DDM now appears as Calculator. Type your PIN then = to open it." else "DDM icon is back")
            }
            .onFailure { say("Couldn't change the icon") }
    }

    fun setScheduled(id: String, on: Boolean) {
        DownloadEngine.setScheduled(id, on)
        say(if (on) "Will start at ${com.dedseec.ddm.engine.Scheduler.format(settings.value.scheduleStartMin)}" else "Removed from schedule")
    }

    fun moveToVault(id: String) {
        val path = DownloadEngine.find(id)?.filePath ?: return
        viewModelScope.launch {
            runCatching { com.dedseec.ddm.engine.Vault.moveIn(ddm, path) }
                .onSuccess {
                    DownloadEngine.forgetFile(id)
                    say("Moved to the private vault")
                }
                .onFailure { say(it.message ?: "Couldn't move to vault") }
        }
    }

    // ---------- convert tools (FFmpeg) ----------

    fun toMp3(input: ToolInput, kbps: Int) {
        com.dedseec.ddm.engine.Ffmpeg.toMp3(ddm, input, kbps)
        say("Converting to MP3…")
    }

    fun trim(input: ToolInput, start: Double, end: Double) {
        runCatching { com.dedseec.ddm.engine.Ffmpeg.trim(ddm, input, start, end) }
            .onSuccess { say("Trimming…") }
            .onFailure { say(it.message ?: "Check the times") }
    }

    fun toGif(input: ToolInput, start: Double, seconds: Double, width: Int, fps: Int) {
        com.dedseec.ddm.engine.Ffmpeg.toGif(ddm, input, start, seconds, width, fps)
        say("Making GIF…")
    }

    // ---------- data usage, duplicates, speed test, backup ----------

    val usage = com.dedseec.ddm.engine.Stats.snapshot

    fun refreshUsage() {
        com.dedseec.ddm.engine.Stats.flush(ddm)
        com.dedseec.ddm.engine.Stats.refresh()
    }

    fun resetUsage() = com.dedseec.ddm.engine.Stats.reset(ddm)

    private val _dupes = MutableStateFlow<List<com.dedseec.ddm.engine.DuplicateGroup>?>(null)
    val dupes: StateFlow<List<com.dedseec.ddm.engine.DuplicateGroup>?> = _dupes.asStateFlow()
    private val _dupeProgress = MutableStateFlow(-1f)
    val dupeProgress: StateFlow<Float> = _dupeProgress.asStateFlow()

    fun scanDuplicates() {
        if (_dupeProgress.value >= 0f) return
        _dupeProgress.value = 0f
        viewModelScope.launch {
            _dupes.value = runCatching { com.dedseec.ddm.engine.Duplicates.scan(ddm) { _dupeProgress.value = it } }.getOrDefault(emptyList())
            _dupeProgress.value = -1f
        }
    }

    fun deleteDuplicates(files: List<File>) {
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) { com.dedseec.ddm.engine.Duplicates.delete(ddm, files) }
            say("Freed ${Storage.formatBytes(freed)}")
            _dupes.value = _dupes.value?.mapNotNull { g ->
                val left = g.files.filter { it.exists() }
                if (left.size > 1) g.copy(files = left) else null
            }
        }
    }

    private val _speed = MutableStateFlow<List<com.dedseec.ddm.engine.SpeedResult>>(emptyList())
    val speedResults: StateFlow<List<com.dedseec.ddm.engine.SpeedResult>> = _speed.asStateFlow()
    private val _speedRunning = MutableStateFlow(false)
    val speedRunning: StateFlow<Boolean> = _speedRunning.asStateFlow()

    fun runSpeedTest() {
        if (_speedRunning.value) return
        _speedRunning.value = true
        _speed.value = emptyList()
        viewModelScope.launch {
            runCatching { com.dedseec.ddm.engine.SpeedTest.run { r -> _speed.value = _speed.value + r } }
                .onFailure { say("Speed test failed: ${it.message ?: "no connection"}") }
            _speedRunning.value = false
        }
    }

    fun applySpeedTest() {
        val best = com.dedseec.ddm.engine.SpeedTest.recommend(_speed.value)
        updateSettings { it.copy(threads = best) }
        say("Connections per download set to $best")
    }

    fun exportBackup(uri: Uri, includeSecrets: Boolean) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ddm.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(com.dedseec.ddm.engine.Backup.export(ddm.settings, includeSecrets).toByteArray())
                    } ?: error("no stream")
                }.isSuccess
            }
            say(if (ok) "Backup saved" else "Couldn't save the backup")
        }
    }

    fun restoreBackup(uri: Uri) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ddm.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        require(bytes.size < 30 * 1024 * 1024) { "too large" }
                        String(bytes)
                    } ?: error("no stream")
                    com.dedseec.ddm.engine.Backup.restore(ddm.settings, text)
                }
            }
            r.onSuccess { n ->
                Notifications.hideShortcut(ddm)
                if (settings.value.notificationShortcut) Notifications.showShortcut(ddm)
                say("Settings restored · $n downloads added")
            }.onFailure { say("Not a DDM backup file") }
        }
    }

    // ---------- folder rules ----------

    fun addRule(host: String, folder: String) {
        val h = com.dedseec.ddm.data.SettingsStore.cleanHost(host)
        val f = Storage.sanitize(folder).take(60)
        if (h.isBlank() || folder.isBlank()) {
            say("Enter a site and a folder name")
            return
        }
        updateSettings { s -> s.copy(folderRules = (s.folderRules.filter { it.host != h } + com.dedseec.ddm.data.FolderRule(h, f)).take(100)) }
    }

    fun removeRule(host: String) = updateSettings { s -> s.copy(folderRules = s.folderRules.filter { it.host != host }) }

    fun canExactAlarm() = com.dedseec.ddm.engine.Scheduler.canExact(ddm)

    // ---------- history ----------

    fun exportHistory(uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ddm.contentResolver.openOutputStream(uri, "wt")?.use { it.write(DownloadEngine.exportHistory().toByteArray()) }
                        ?: error("no stream")
                }.isSuccess
            }
            say(if (ok) "History exported (${tasks.value.size} items)" else "Couldn't export history")
        }
    }

    fun importHistory(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ddm.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        require(bytes.size < 20 * 1024 * 1024) { "File too large" }
                        String(bytes)
                    } ?: error("no stream")
                    DownloadEngine.importHistory(text)
                }
            }
            say(result.fold({ "Imported $it downloads" }, { "Not a DDM history file" }))
        }
    }

    // ---------- tools ----------

    fun toolInputFromUri(uri: Uri): ToolInput = Tools.inputFromUri(ddm, uri)
    fun toolInputFromPath(path: String): ToolInput = Tools.inputFromFile(File(path))

    fun compressVideo(input: ToolInput, preset: VideoPreset) {
        Tools.compressVideo(ddm, input, preset)
        say("Compressing video in the background")
    }

    fun compressVideoToSize(input: ToolInput, targetMb: Int) {
        Tools.compressVideoToSize(ddm, input, targetMb.coerceAtLeast(1) * 1024L * 1024L)
        say("Compressing video to ~$targetMb MB in the background")
    }

    fun compressImages(inputs: List<ToolInput>, maxSide: Int, quality: Int, webp: Boolean) {
        if (inputs.isEmpty()) return
        Tools.compressImages(ddm, inputs, maxSide, quality, webp)
        say("Compressing ${inputs.size} images")
    }

    fun compressAudio(input: ToolInput, kbps: Int) {
        com.dedseec.ddm.engine.Ffmpeg.compressAudio(ddm, input, kbps)
        say("Compressing audio…")
    }

    fun compressFiles(inputs: List<ToolInput>, name: String, format: ArchiveFormat, password: String?) {
        if (inputs.isEmpty()) return
        Tools.compressFiles(ddm, inputs, name, format, password)
        say("Compressing ${inputs.size} files")
    }

    fun extract(input: ToolInput, password: String?) {
        Tools.extract(ddm, input, password)
        say("Extracting…")
    }

    fun clearToolJobs() = Tools.clearFinished()

    /** A finished download opened in Tools from its details sheet. */
    private val _toolPreset = MutableStateFlow<String?>(null)
    val toolPreset: StateFlow<String?> = _toolPreset.asStateFlow()

    fun setToolPreset(path: String?) {
        _toolPreset.value = path
    }

    // ---------- settings ----------

    fun updateSettings(f: (AppSettings) -> AppSettings) = ddm.settings.update(f)

    fun setNotificationShortcut(on: Boolean) {
        updateSettings { it.copy(notificationShortcut = on) }
        if (on) Notifications.showShortcut(ddm) else Notifications.hideShortcut(ddm)
    }

    fun setBubble(on: Boolean) {
        updateSettings { it.copy(bubble = on) }
        if (on) runCatching { BubbleService.start(ddm) } else BubbleService.stop(ddm)
    }

    fun setProxyMode(mode: ProxyMode) {
        updateSettings { it.copy(proxyMode = mode) }
        if (mode == ProxyMode.TOR) {
            if (Net.isOrbotInstalled(ddm)) {
                Net.requestTorStart(ddm)
                say("Starting Tor in Orbot…")
            } else {
                say("Install the Orbot app (Tor) from F-Droid or the Play Store, then turn this on again")
            }
        }
    }

    fun updateEngine() {
        say("Checking for video engine updates…")
        viewModelScope.launch {
            val msg = try {
                MediaEngine.updateEngine(ddm)
            } catch (e: Exception) {
                "Update failed: ${e.message ?: "unknown error"}"
            }
            say(msg)
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean =
        ddm.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ddm.packageName) == true

    fun batteryIntent(): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ddm.packageName))

    // ---------- review ----------

    fun reviewRated(stars: Int): String {
        ReviewPrompt.complete(ddm)
        return if (stars >= 4) Constants.REVIEW_URL else Constants.CONTACT_URL
    }

    fun reviewLater() = ReviewPrompt.later(ddm)
    fun reviewNever() = ReviewPrompt.complete(ddm)

    // ---------- statuses ----------

    private val _statusApp = MutableStateFlow(StatusRepo.App.WHATSAPP)
    val statusApp: StateFlow<StatusRepo.App> = _statusApp.asStateFlow()
    private val _statuses = MutableStateFlow<List<StatusItem>>(emptyList())
    val statuses: StateFlow<List<StatusItem>> = _statuses.asStateFlow()
    private val _savedStatuses = MutableStateFlow<List<File>>(emptyList())
    val savedStatuses: StateFlow<List<File>> = _savedStatuses.asStateFlow()
    private val _statusAccess = MutableStateFlow(false)
    val statusAccess: StateFlow<Boolean> = _statusAccess.asStateFlow()
    private val _statusLoading = MutableStateFlow(false)
    val statusLoading: StateFlow<Boolean> = _statusLoading.asStateFlow()

    fun selectStatusApp(app: StatusRepo.App) {
        _statusApp.value = app
        loadStatuses()
    }

    fun isAppInstalled(app: StatusRepo.App) = StatusRepo.isInstalled(ddm, app)
    fun openStatusApp() = StatusRepo.openApp(ddm, _statusApp.value)

    fun setStatusFolder(uri: Uri) {
        if (StatusRepo.saveTree(ddm, _statusApp.value, uri)) {
            loadStatuses()
        } else {
            say("That's not the .Statuses folder. Tap the button and choose \"Use this folder\" without changing folders.")
        }
    }

    fun forgetStatusFolder() {
        StatusRepo.forget(ddm, _statusApp.value)
        loadStatuses()
    }

    fun loadStatuses() {
        viewModelScope.launch {
            _statusLoading.value = true
            val app = _statusApp.value
            _statusAccess.value = StatusRepo.savedTree(ddm, app) != null
            _statuses.value = runCatching { StatusRepo.list(ddm, app) }.getOrDefault(emptyList())
            _savedStatuses.value = runCatching { StatusRepo.saved(ddm) }.getOrDefault(emptyList())
            _statusLoading.value = false
        }
    }

    fun isStatusSaved(item: StatusItem) = _savedStatuses.value.any { it.name == item.name }

    fun saveStatus(item: StatusItem) {
        viewModelScope.launch {
            runCatching { StatusRepo.save(ddm, item) }
                .onSuccess {
                    say("Saved to Download/DDM/Statuses")
                    _savedStatuses.value = runCatching { StatusRepo.saved(ddm) }.getOrDefault(emptyList())
                }
                .onFailure { say("Couldn't save this status") }
        }
    }

    fun saveAllStatuses() {
        viewModelScope.launch {
            var n = 0
            for (s in _statuses.value) {
                if (runCatching { StatusRepo.save(ddm, s) }.isSuccess) n++
            }
            _savedStatuses.value = runCatching { StatusRepo.saved(ddm) }.getOrDefault(emptyList())
            say("Saved $n statuses")
        }
    }
}
