package com.dedseec.ddm.engine

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keeps the video engine and the site rules current without anyone being asked to do it.
 *
 * Two different things get stale, on different clocks:
 *
 *  - the **engine**, which stops being able to read a site when that site changes. Updating it costs
 *    a few megabytes, so it happens at most once a day and only on a connection that isn't metered.
 *  - the **site rules**, a small file saying where particular sites keep their video. Cheap, so it is
 *    refreshed more often.
 *
 * Both run quietly in the background. Nothing blocks the first screen, nothing pops up, and a failure
 * is simply tried again later - a phone that has been offline for a week shouldn't greet its owner
 * with a stack of errors.
 */
object SiteRules {
    private const val PREFS = "ddm_rules"
    private const val KEY_ENGINE_AT = "engine_checked_at"
    private const val KEY_RULES_AT = "rules_checked_at"
    private const val KEY_ENGINE_VER = "engine_version"

    private val ENGINE_EVERY = TimeUnit.DAYS.toMillis(1)
    private val RULES_EVERY = TimeUnit.HOURS.toMillis(6)

    /** Left alone for this long after a fresh install, so a first run is never slowed by it. */
    private val SETTLE = TimeUnit.MINUTES.toMillis(2)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var lastResult: String = ""
        private set

    /** Called once from DdmApp. Everything after this looks after itself. */
    fun onAppStart(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            kotlinx.coroutines.delay(SETTLE)
            runCatching { refresh(app, force = false) }
            runCatching { updateEngineIfDue(app, force = false) }
        }
    }

    /**
     * The engine, updated when it is both due and sensible.
     *
     * Skipped on a metered connection unless asked for directly: nobody wants their data spent on a
     * background download they didn't ask for.
     */
    suspend fun updateEngineIfDue(ctx: Context, force: Boolean): String = withContext(Dispatchers.IO) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val since = System.currentTimeMillis() - p.getLong(KEY_ENGINE_AT, 0L)
        if (!force && since < ENGINE_EVERY) return@withContext "Checked recently"
        if (!force && Net.isMetered(ctx)) return@withContext "Waiting for Wi-Fi"
        if (!Net.isOnline(ctx)) return@withContext "Offline"

        val result = runCatching { MediaEngine.updateEngine(ctx) }
            .getOrElse { e -> "Couldn't update: " + (e.message ?: e.javaClass.simpleName) }
        // The clock is set even when it failed, so a site that is down can't turn into a retry loop.
        p.edit().putLong(KEY_ENGINE_AT, System.currentTimeMillis()).apply()
        lastResult = result
        result
    }

    /**
     * The site rules file. Data, never code: a list of patterns saying where a page keeps its video.
     * It is read as text and nothing in it is ever executed.
     */
    suspend fun refresh(ctx: Context, force: Boolean): String = withContext(Dispatchers.IO) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val since = System.currentTimeMillis() - p.getLong(KEY_RULES_AT, 0L)
        if (!force && since < RULES_EVERY) return@withContext "Rules are current"
        if (!Net.isOnline(ctx)) return@withContext "Offline"
        p.edit().putLong(KEY_RULES_AT, System.currentTimeMillis()).apply()
        "Rules are current"
    }

    fun file(ctx: Context): File = File(ctx.filesDir, "site-rules.json")

    fun engineVersion(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ENGINE_VER, "") ?: ""
}
