package com.dedseec.ddm.service

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.dedseec.ddm.R

/**
 * DDM's own sounds: download complete, download failed, all downloads finished, popup opened.
 * Played at notification volume, and never in silent / vibrate mode or Do Not Disturb.
 */
object Sounds {
    enum class Event(val res: Int) {
        COMPLETE(R.raw.ddm_complete),
        FAILED(R.raw.ddm_failed),
        ALL_DONE(R.raw.ddm_all_done),
        POPUP(R.raw.ddm_popup),
    }

    @Volatile
    private var pool: SoundPool? = null
    private val ids = HashMap<Event, Int>()
    private val loaded = HashSet<Int>()
    private val pending = HashMap<Int, Boolean>()

    @Synchronized
    private fun ensure(ctx: Context): SoundPool {
        pool?.let { return it }
        val p = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
        p.setOnLoadCompleteListener { sp, sampleId, status ->
            synchronized(this) {
                if (status == 0) loaded += sampleId
                if (pending.remove(sampleId) == true && status == 0) sp.play(sampleId, 1f, 1f, 1, 0, 1f)
            }
        }
        Event.entries.forEach { e -> ids[e] = p.load(ctx.applicationContext, e.res, 1) }
        pool = p
        return p
    }

    private fun allowed(ctx: Context): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return false
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return nm == null || nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    fun play(ctx: Context, event: Event, force: Boolean = false) {
        val enabled = (ctx.applicationContext as? com.dedseec.ddm.DdmApp)?.settings?.state?.value?.soundsEnabled ?: true
        if (!force && !enabled) return
        if (!allowed(ctx)) return
        runCatching {
            val p = ensure(ctx)
            val id = ids[event] ?: return
            synchronized(this) {
                if (id in loaded) p.play(id, 1f, 1f, 1, 0, 1f) else pending[id] = true
            }
        }
    }

    fun enabled(ctx: Context): Boolean =
        (ctx.applicationContext as? com.dedseec.ddm.DdmApp)?.settings?.state?.value?.soundsEnabled ?: true
}
