package com.dedseec.ddm.engine

import com.dedseec.ddm.data.SettingsStore
import org.json.JSONObject

/** One file with all settings, folder rules, scheduler and download history. */
object Backup {
    private const val FORMAT = "ddm-backup"

    fun export(store: SettingsStore, includeSecrets: Boolean): String = JSONObject().apply {
        put("format", FORMAT)
        put("version", 1)
        put("exportedAt", System.currentTimeMillis())
        put("settings", store.exportJson(includeSecrets))
        put("history", JSONObject(DownloadEngine.exportHistory()))
    }.toString(2)

    /** Returns how many downloads were added from the history part. */
    fun restore(store: SettingsStore, text: String): Int {
        require(text.length < 30 * 1024 * 1024) { "File too large" }
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "Not a DDM backup" }
        o.optJSONObject("settings")?.let { store.importJson(it) }
        val history = o.optJSONObject("history") ?: return 0
        return runCatching { DownloadEngine.importHistory(history.toString()) }.getOrDefault(0)
    }
}
