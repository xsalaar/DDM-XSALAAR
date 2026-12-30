package com.dedseec.ddm.ads

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Shows a full-screen ad *after* something the user asked for, never instead of it.
 *
 * The order matters, and it is the difference between a placement that earns and one that gets the
 * app uninstalled. The thing the user tapped happens first and immediately - the file opens, the
 * player starts, the download begins - and the ad follows a moment later, over the top. If the ad is
 * not ready, or the rules in [Ads] say not yet, nothing happens at all and the user never knows an
 * ad was considered.
 *
 * It also means a tap is never *on* an ad that appeared under the finger, which is the fastest way
 * to collect invalid-traffic strikes.
 */
object AdThen {

    private val main = Handler(Looper.getMainLooper())

    /**
     * [action] runs now. The ad is offered after [delayMs], by which time the thing the user wanted
     * is on screen.
     *
     * The delay is not politeness: an ad drawn in the same frame as a tap can swallow that tap.
     */
    fun run(ctx: Context, slot: Slot, delayMs: Long = 700, action: () -> Unit) {
        action()
        if (!Ads.allowed(slot)) return
        main.postDelayed({
            val activity = AdMoments.currentActivity() ?: return@postDelayed
            if (activity.isFinishing || activity.isDestroyed) return@postDelayed
            Ads.showFullScreen(activity, slot)
        }, delayMs)
    }

    /**
     * For a moment that is already a pause - a tool finishing, a batch completing - where there is
     * no user action to get out of the way first.
     */
    fun now(slot: Slot) {
        val activity = AdMoments.currentActivity() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        Ads.showFullScreen(activity, slot)
    }
}
