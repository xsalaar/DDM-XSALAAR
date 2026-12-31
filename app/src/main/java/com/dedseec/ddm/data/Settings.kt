package com.dedseec.ddm.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ProxyMode(val label: String) { NONE("Direct"), HTTP("HTTP proxy"), SOCKS("SOCKS5 proxy"), TOR("Tor (Orbot)") }

/** Quality used for Quick download and batch links. ASK shows the format picker. */
/** The browser DDM says it is to websites (downloads, the video engine and the built-in browser). */
enum class UaChoice(val label: String, val ua: String?) {
    AUTO("Automatic", null),
    CHROME_ANDROID("Chrome Android", "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"),
    CHROME_WINDOWS("Chrome Windows", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"),
    FIREFOX("Firefox Windows", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"),
    SAFARI_IPHONE("Safari iPhone", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"),
    CUSTOM("Custom", null),
}

enum class DefaultQuality(val label: String, val selector: String?, val audio: Boolean = false) {
    ASK("Ask every time", null),
    BEST("Best", "bestvideo+bestaudio/best"),
    P1080("1080p", "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"),
    P720("720p", "bestvideo[height<=720]+bestaudio/best[height<=720]/best"),
    P480("480p", "bestvideo[height<=480]+bestaudio/best[height<=480]/best"),
    MP3("MP3 audio", "bestaudio/best", audio = true),
}

/** What happens when every download has finished. */
enum class QueueDoneAction(val label: String) {
    NOTIFY("Notification"),
    NOTIFY_SOUND("Notification + sound"),
    NETWORK_PANEL("Offer to turn off internet"),
    NOTHING("Nothing"),
}

/** "Files from this site go to this folder" (folder is a sub-folder of Download/DDM). */
data class FolderRule(val host: String, val folder: String)

/** Every user setting. Speeds are in KB/s, 0 means unlimited. */
data class AppSettings(
    val downloadLimitKBps: Int = 0,
    val uploadLimitKBps: Int = 0,
    val threads: Int = 16,
    val maxParallel: Int = 3,
    val torrentConnections: Int = 300,
    val uploadSlots: Int = 8,
    val activeTorrents: Int = 3,
    val seedAfterFinish: Boolean = false,
    val wifiOnly: Boolean = false,
    val sequentialDefault: Boolean = false,
    val clipboardOnOpen: Boolean = true,
    val notificationShortcut: Boolean = false,
    val bubble: Boolean = false,
    val acceptedPrivacy: Boolean = false,
    val defaultQuality: DefaultQuality = DefaultQuality.ASK,
    val autoExtract: Boolean = false,
    val proxyMode: ProxyMode = ProxyMode.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUser: String = "",
    val proxyPass: String = "",
    val popupEnabled: Boolean = true,
    val autoRetry: Boolean = true,
    val queueDoneAction: QueueDoneAction = QueueDoneAction.NOTIFY,
    val scheduleEnabled: Boolean = false,
    val scheduleStartMin: Int = 120,     // minutes after midnight (02:00)
    val scheduleStopMin: Int = -1,       // -1 = don't stop
    val scheduleOnlyCharging: Boolean = false,
    val scheduleOnlyWifi: Boolean = true,
    val folderRules: List<FolderRule> = emptyList(),
    val soundsEnabled: Boolean = true,
    // ---- v3.2: security ----
    /** Check every link (redirects, certificate, lookalike domains) in the download popup. */
    val linkCheck: Boolean = true,
    /** Look for a published checksum (.sha256 / SHA256SUMS) next to archives and programs and verify it. */
    val autoVerifyHash: Boolean = true,
    /** Remove GPS location, camera and date details from downloaded photos and videos. */
    val autoStripMetadata: Boolean = false,
    /** Check finished program files (APK, EXE…) against VirusTotal (needs your API key). */
    val autoScanPrograms: Boolean = false,
    /** Your own VirusTotal API key (free at virustotal.com). Only the file's SHA-256 is sent. */
    val vtApiKey: String = "",
    /** New downloads go to the private vault by default. */
    val stealthDefault: Boolean = false,
    /** Launcher shows a working calculator instead of DDM. */
    val disguiseIcon: Boolean = false,
    // ---- v3.2: default conditions for new downloads ----
    val condCharging: Boolean = false,
    val condMinBattery: Int = 0,
    val condCoolDown: Boolean = true,
    /** Continue unfinished downloads automatically when DDM starts again (after a restart or the app being closed). */
    val autoResumeOnStart: Boolean = false,
    // ---- v3.4: download booster ----
    /** Wi-Fi + mobile data together for big files. Off by default (uses mobile data). */
    val boostEnabled: Boolean = false,
    /** Daily mobile-data limit for the booster in MB (0 = no limit). */
    val boostCapMb: Int = 1024,
    // ---- v3.5: browser downloads ----
    /** Open DDM's popup when Chrome or another browser starts a download. Off by default. */
    val catchBrowserDownloads: Boolean = false,
    /** After DDM's copy has started, stop the browser's unfinished copy. */
    val catchStopBrowserCopy: Boolean = true,
    // ---- v3.8: user agent ----
    val uaChoice: UaChoice = UaChoice.AUTO,
    val customUserAgent: String = "",
) {
    /** The user agent the user picked, or null for "Automatic" (each part of DDM uses its own best one). */
    val effectiveUserAgent: String?
        get() = when (uaChoice) {
            UaChoice.AUTO -> null
            UaChoice.CUSTOM -> customUserAgent.trim().takeIf { it.isNotEmpty() && it.length <= 400 && it.none { c -> c < ' ' } }
            else -> uaChoice.ua
        }

    /** The proxy actually used (Tor = Orbot's local SOCKS port). Null means direct. */
    val effectiveProxy: ProxyConfig?
        get() = when (proxyMode) {
            ProxyMode.NONE -> null
            ProxyMode.TOR -> ProxyConfig(ProxyMode.SOCKS, "127.0.0.1", 9050, "", "")
            else -> if (proxyHost.isBlank() || proxyPort !in 1..65535) null
            else ProxyConfig(proxyMode, proxyHost.trim(), proxyPort, proxyUser, proxyPass)
        }
}

data class ProxyConfig(val mode: ProxyMode, val host: String, val port: Int, val user: String, val pass: String) {
    /** URL form for the video engine, e.g. socks5://user:pass@host:port */
    fun asUrl(): String {
        val scheme = if (mode == ProxyMode.HTTP) "http" else "socks5"
        val auth = if (user.isNotBlank()) {
            java.net.URLEncoder.encode(user, "UTF-8") + ":" + java.net.URLEncoder.encode(pass, "UTF-8") + "@"
        } else ""
        return "$scheme://$auth$host:$port"
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("ddm_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        save(next)
        _state.value = next
    }

    private inline fun <reified T : Enum<T>> enumPref(key: String, def: T): T =
        runCatching { enumValueOf<T>(prefs.getString(key, def.name) ?: def.name) }.getOrDefault(def)

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            downloadLimitKBps = prefs.getInt("dl_limit", d.downloadLimitKBps),
            uploadLimitKBps = prefs.getInt("ul_limit", d.uploadLimitKBps),
            threads = prefs.getInt("threads", d.threads).coerceIn(1, 32),
            maxParallel = prefs.getInt("parallel", d.maxParallel).coerceIn(1, 10),
            torrentConnections = prefs.getInt("t_conns", d.torrentConnections),
            uploadSlots = prefs.getInt("t_slots", d.uploadSlots),
            activeTorrents = prefs.getInt("t_active", d.activeTorrents),
            seedAfterFinish = prefs.getBoolean("t_seed", d.seedAfterFinish),
            wifiOnly = prefs.getBoolean("wifi_only", d.wifiOnly),
            sequentialDefault = prefs.getBoolean("sequential", d.sequentialDefault),
            clipboardOnOpen = prefs.getBoolean("clip_open", d.clipboardOnOpen),
            notificationShortcut = prefs.getBoolean("notif_shortcut", d.notificationShortcut),
            bubble = prefs.getBoolean("bubble", d.bubble),
            acceptedPrivacy = prefs.getBoolean("privacy_ok", d.acceptedPrivacy),
            defaultQuality = enumPref("quality", d.defaultQuality),
            autoExtract = prefs.getBoolean("auto_extract", d.autoExtract),
            proxyMode = enumPref("proxy_mode", d.proxyMode),
            proxyHost = prefs.getString("proxy_host", "") ?: "",
            proxyPort = prefs.getInt("proxy_port", 0),
            proxyUser = prefs.getString("proxy_user", "") ?: "",
            proxyPass = prefs.getString("proxy_pass", "") ?: "",
            popupEnabled = prefs.getBoolean("popup", d.popupEnabled),
            autoRetry = prefs.getBoolean("auto_retry", d.autoRetry),
            queueDoneAction = enumPref("queue_done", d.queueDoneAction),
            scheduleEnabled = prefs.getBoolean("sch_on", d.scheduleEnabled),
            scheduleStartMin = prefs.getInt("sch_start", d.scheduleStartMin).coerceIn(0, 1439),
            scheduleStopMin = prefs.getInt("sch_stop", d.scheduleStopMin).coerceIn(-1, 1439),
            scheduleOnlyCharging = prefs.getBoolean("sch_charging", d.scheduleOnlyCharging),
            scheduleOnlyWifi = prefs.getBoolean("sch_wifi", d.scheduleOnlyWifi),
            folderRules = decodeRules(prefs.getString("rules", "") ?: ""),
            soundsEnabled = prefs.getBoolean("sounds", d.soundsEnabled),
            linkCheck = prefs.getBoolean("link_check", d.linkCheck),
            autoVerifyHash = prefs.getBoolean("auto_hash", d.autoVerifyHash),
            autoStripMetadata = prefs.getBoolean("auto_strip", d.autoStripMetadata),
            autoScanPrograms = prefs.getBoolean("auto_scan", d.autoScanPrograms),
            vtApiKey = (prefs.getString("vt_key", "") ?: "").let { k -> if (isValidVtKey(k)) k else "" },
            stealthDefault = prefs.getBoolean("stealth", d.stealthDefault),
            disguiseIcon = prefs.getBoolean("disguise", d.disguiseIcon),
            condCharging = prefs.getBoolean("cond_charging", d.condCharging),
            condMinBattery = prefs.getInt("cond_battery", d.condMinBattery).coerceIn(0, 90),
            condCoolDown = prefs.getBoolean("cond_cool", d.condCoolDown),
            autoResumeOnStart = prefs.getBoolean("auto_resume", d.autoResumeOnStart),
            boostEnabled = prefs.getBoolean("boost", d.boostEnabled),
            boostCapMb = prefs.getInt("boost_cap", d.boostCapMb).coerceIn(0, 100_000),
            catchBrowserDownloads = prefs.getBoolean("catch_dl", d.catchBrowserDownloads),
            catchStopBrowserCopy = prefs.getBoolean("catch_stop", d.catchStopBrowserCopy),
            uaChoice = enumPref("ua_choice", d.uaChoice),
            customUserAgent = prefs.getString("ua_custom", d.customUserAgent) ?: "",
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putInt("dl_limit", s.downloadLimitKBps)
            .putInt("ul_limit", s.uploadLimitKBps)
            .putInt("threads", s.threads)
            .putInt("parallel", s.maxParallel)
            .putInt("t_conns", s.torrentConnections)
            .putInt("t_slots", s.uploadSlots)
            .putInt("t_active", s.activeTorrents)
            .putBoolean("t_seed", s.seedAfterFinish)
            .putBoolean("wifi_only", s.wifiOnly)
            .putBoolean("sequential", s.sequentialDefault)
            .putBoolean("clip_open", s.clipboardOnOpen)
            .putBoolean("notif_shortcut", s.notificationShortcut)
            .putBoolean("bubble", s.bubble)
            .putBoolean("privacy_ok", s.acceptedPrivacy)
            .putString("quality", s.defaultQuality.name)
            .putBoolean("auto_extract", s.autoExtract)
            .putString("proxy_mode", s.proxyMode.name)
            .putString("proxy_host", s.proxyHost)
            .putInt("proxy_port", s.proxyPort)
            .putString("proxy_user", s.proxyUser)
            .putString("proxy_pass", s.proxyPass)
            .putBoolean("popup", s.popupEnabled)
            .putBoolean("auto_retry", s.autoRetry)
            .putString("queue_done", s.queueDoneAction.name)
            .putBoolean("sch_on", s.scheduleEnabled)
            .putInt("sch_start", s.scheduleStartMin)
            .putInt("sch_stop", s.scheduleStopMin)
            .putBoolean("sch_charging", s.scheduleOnlyCharging)
            .putBoolean("sch_wifi", s.scheduleOnlyWifi)
            .putString("rules", encodeRules(s.folderRules))
            .putBoolean("sounds", s.soundsEnabled)
            .putBoolean("link_check", s.linkCheck)
            .putBoolean("auto_hash", s.autoVerifyHash)
            .putBoolean("auto_strip", s.autoStripMetadata)
            .putBoolean("auto_scan", s.autoScanPrograms)
            .putString("vt_key", if (isValidVtKey(s.vtApiKey)) s.vtApiKey else "")
            .putBoolean("stealth", s.stealthDefault)
            .putBoolean("disguise", s.disguiseIcon)
            .putBoolean("cond_charging", s.condCharging)
            .putInt("cond_battery", s.condMinBattery)
            .putBoolean("cond_cool", s.condCoolDown)
            .putBoolean("auto_resume", s.autoResumeOnStart)
            .putBoolean("boost", s.boostEnabled)
            .putInt("boost_cap", s.boostCapMb)
            .putBoolean("catch_dl", s.catchBrowserDownloads)
            .putBoolean("catch_stop", s.catchStopBrowserCopy)
            .putString("ua_choice", s.uaChoice.name)
            .putString("ua_custom", s.customUserAgent)
            .apply()
    }

    /** Settings backup: every setting as JSON. The proxy password is only included when asked. */
    fun exportJson(includeSecrets: Boolean): org.json.JSONObject {
        val o = org.json.JSONObject()
        prefs.all.forEach { (k, v) ->
            if ((k == "proxy_pass" || k == "vt_key") && !includeSecrets) return@forEach
            when (v) {
                is Boolean, is Int, is Long, is String -> o.put(k, v)
            }
        }
        return o
    }

    /** Restores a backup. Only known keys with the right type are accepted. */
    @Synchronized
    fun importJson(o: org.json.JSONObject) {
        val current = prefs.all
        val e = prefs.edit()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k !in KNOWN_KEYS) continue
            val v = o.get(k)
            val old = current[k] ?: DEFAULT_TYPES[k]
            when {
                old is Boolean && v is Boolean -> e.putBoolean(k, v)
                old is Int && v is Number -> e.putInt(k, v.toInt())
                old is String && v is String && v.length < 20_000 -> e.putString(k, v)
            }
        }
        e.apply()
        _state.value = load()
    }

    companion object {
        private val DEFAULT_TYPES: Map<String, Any> = mapOf(
            "dl_limit" to 0, "ul_limit" to 0, "threads" to 0, "parallel" to 0, "t_conns" to 0, "t_slots" to 0,
            "t_active" to 0, "t_seed" to false, "wifi_only" to false, "sequential" to false, "clip_open" to false,
            "notif_shortcut" to false, "bubble" to false, "privacy_ok" to false, "quality" to "", "auto_extract" to false,
            "proxy_mode" to "", "proxy_host" to "", "proxy_port" to 0, "proxy_user" to "", "proxy_pass" to "",
            "popup" to false, "auto_retry" to false, "queue_done" to "", "sch_on" to false, "sch_start" to 0,
            "sch_stop" to 0, "sch_charging" to false, "sch_wifi" to false, "rules" to "", "sounds" to false,
            "link_check" to false, "auto_hash" to false, "auto_strip" to false, "auto_scan" to false, "vt_key" to "",
            "stealth" to false, "cond_charging" to false, "cond_battery" to 0, "cond_cool" to false, "auto_resume" to false,
            "boost" to false, "boost_cap" to 0,
            "catch_dl" to false, "catch_stop" to false, "ua_choice" to "", "ua_custom" to "",
            // "disguise" is not restored from a backup: the launcher icon is switched only from Settings.
        )
        private val KNOWN_KEYS = DEFAULT_TYPES.keys

        /** VirusTotal keys are 64 hex characters; anything else is never sent (no header injection). */
        fun isValidVtKey(k: String): Boolean = k.length == 64 && k.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

        fun cleanHost(h: String): String =
            h.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/')
                .removePrefix("www.").filter { it.isLetterOrDigit() || it == '.' || it == '-' }.take(100)

        fun encodeRules(rules: List<FolderRule>): String = org.json.JSONArray().apply {
            rules.forEach { put(org.json.JSONObject().put("h", it.host).put("f", it.folder)) }
        }.toString()

        fun decodeRules(text: String): List<FolderRule> = runCatching {
            val arr = org.json.JSONArray(text)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val h = cleanHost(o.optString("h"))
                val f = com.dedseec.ddm.engine.Storage.sanitize(o.optString("f")).take(60)
                if (h.isBlank() || f.isBlank()) null else FolderRule(h, f)
            }.take(100)
        }.getOrDefault(emptyList())
    }
}
