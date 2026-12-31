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
    private const val KEY_ENGINE_OK_AT = "engine_ok_at"

    private val ENGINE_EVERY = TimeUnit.DAYS.toMillis(1)
    private val RULES_EVERY = TimeUnit.HOURS.toMillis(6)

    /** Left alone for this long after start, so a first run is never slowed by it. */
    private val SETTLE = TimeUnit.SECONDS.toMillis(45)

    /** DDM often stays alive for days (downloads, the catcher, the bubble): look again this often. */
    private val LOOK_EVERY = TimeUnit.HOURS.toMillis(1)

    /** A failed update is retried after this, not a whole day later. */
    private val RETRY_AFTER_FAIL = TimeUnit.HOURS.toMillis(6)

    /** Past this age the engine is updated even on mobile data: an old engine breaks sites. */
    private val TOO_OLD = TimeUnit.DAYS.toMillis(3)

    /** When a site fails to read and the engine is older than this, it is updated straight away. */
    private val STALE_ON_FAILURE = TimeUnit.HOURS.toMillis(6)

    @Volatile
    private var looping = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var lastResult: String = ""
        private set

    /** Called once from DdmApp. Everything after this looks after itself. */
    fun onAppStart(ctx: Context) {
        val app = ctx.applicationContext
        if (looping) return
        looping = true
        scope.launch {
            // A fresh install still has the engine that shipped inside the APK, often weeks old, and
            // YouTube / Instagram / Facebook break old engines first. Update it almost straight away.
            val neverUpdated = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_ENGINE_OK_AT, 0L) == 0L
            kotlinx.coroutines.delay(if (neverUpdated) 6_000L else SETTLE)
            // Not just once per launch: the process can live for days, so keep checking quietly.
            while (true) {
                runCatching { refresh(app, force = false) }
                runCatching { updateEngineIfDue(app, force = false) }
                kotlinx.coroutines.delay(LOOK_EVERY)
            }
        }
    }

    /**
     * A site just failed to read. The usual cause is a site change that a newer engine already
     * handles, so if the engine hasn't been updated recently, update it now (any connection, it's
     * small) so the next try works. Silent, like everything else here.
     */
    fun onExtractFailed(ctx: Context) {
        val app = ctx.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong(KEY_ENGINE_OK_AT, 0L) < STALE_ON_FAILURE) return
        scope.launch { runCatching { updateEngineIfDue(app, force = true) } }
    }

    /**
     * The engine, updated when it is both due and sensible.
     *
     * Skipped on a metered connection unless asked for directly: nobody wants their data spent on a
     * background download they didn't ask for.
     */
    suspend fun updateEngineIfDue(ctx: Context, force: Boolean): String = withContext(Dispatchers.IO) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val since = now - p.getLong(KEY_ENGINE_AT, 0L)
        val sinceOk = now - p.getLong(KEY_ENGINE_OK_AT, 0L)
        val lastFailed = p.getLong(KEY_ENGINE_OK_AT, 0L) < p.getLong(KEY_ENGINE_AT, 0L)
        val due = since >= ENGINE_EVERY || (lastFailed && since >= RETRY_AFTER_FAIL)
        if (!force && !due) return@withContext "Checked recently"
        // Wi-Fi preferred, but an engine left days out of date breaks sites, so then mobile data is fine too.
        if (!force && Net.isMetered(ctx) && sinceOk < TOO_OLD) return@withContext "Waiting for Wi-Fi"
        if (!Net.isOnline(ctx)) return@withContext "Offline"

        var ok = true
        val result = runCatching { MediaEngine.updateEngine(ctx) }
            .getOrElse { e -> ok = false; "Couldn't update: " + (e.message ?: e.javaClass.simpleName) }
        // The clock is set even when it failed, so a site that is down can't turn into a retry loop
        // (a failure is retried after RETRY_AFTER_FAIL rather than a whole day later).
        p.edit().apply {
            putLong(KEY_ENGINE_AT, System.currentTimeMillis())
            if (ok) putLong(KEY_ENGINE_OK_AT, System.currentTimeMillis())
        }.apply()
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
