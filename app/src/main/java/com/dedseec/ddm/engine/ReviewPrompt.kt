package com.dedseec.ddm.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Rate DDM" prompt. Asks once the user has finished a few downloads and used the app for a
 * couple of days, never again after they rate or choose "Don't ask again",
 * and waits for more downloads after "Later".
 */
object ReviewPrompt {
    private const val PREFS = "ddm_review"
    private const val FIRST_ASK_AFTER = 3
    private const val LATER_ADDS = 5
    private const val MIN_DAYS = 2L

    private val _show = MutableStateFlow(false)
    val show: StateFlow<Boolean> = _show.asStateFlow()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun onAppStart(ctx: Context) {
        val p = prefs(ctx)
        if (!p.contains("first_open")) p.edit().putLong("first_open", System.currentTimeMillis()).apply()
        evaluate(ctx)
    }

    fun onDownloadFinished(ctx: Context) {
        val p = prefs(ctx)
        p.edit().putInt("finished", p.getInt("finished", 0) + 1).apply()
        evaluate(ctx)
    }

    private fun evaluate(ctx: Context) {
        val p = prefs(ctx)
        if (p.getBoolean("done", false)) return
        val days = (System.currentTimeMillis() - p.getLong("first_open", System.currentTimeMillis())) / 86_400_000L
        val needed = p.getInt("ask_at", FIRST_ASK_AFTER)
        if (p.getInt("finished", 0) >= needed && days >= MIN_DAYS) _show.value = true
    }

    /** Rated (any stars) or "Don't ask again". */
    fun complete(ctx: Context) {
        prefs(ctx).edit().putBoolean("done", true).apply()
        _show.value = false
    }

    fun later(ctx: Context) {
        val p = prefs(ctx)
        p.edit().putInt("ask_at", p.getInt("finished", 0) + LATER_ADDS).apply()
        _show.value = false
    }
}
