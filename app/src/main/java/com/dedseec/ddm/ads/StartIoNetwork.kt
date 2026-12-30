package com.dedseec.ddm.ads

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dedseec.ddm.BuildConfig
import com.startapp.sdk.ads.banner.Banner
import com.startapp.sdk.ads.banner.BannerListener
import com.startapp.sdk.ads.banner.Mrec
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.StartAppSDK
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import com.startapp.sdk.adsbase.adlisteners.VideoListener

/**
 * Start.io, behind the AdNetwork interface.
 *
 * Nothing outside this file knows Start.io exists. The App ID is set once, in app/build.gradle.kts
 * (startIoAppId); debug builds ask for Start.io test ads so the placements can be checked without
 * counting as real traffic.
 *
 * Formats used:
 *  - banners for the strips on each screen
 *  - medium rectangles (300x250, Start.io's best-paying inline size) for the cards inside lists
 *  - interstitials (AUTOMATIC: Start.io picks video or display, whichever pays more) for every
 *    full-screen moment, with a separate one kept warm for the app-open moment
 *  - rewarded video, only when the user asks for it
 */
class StartIoNetwork : AdNetwork {
    override val name = "Start.io"

    companion object {
        /** True once a real App ID has been put in build.gradle.kts. */
        val configured: Boolean
            get() = BuildConfig.START_IO_APP_ID.isNotBlank() && !BuildConfig.START_IO_APP_ID.startsWith("YOUR_")

        /**
         * Installs Start.io and settles consent. Start.io shows its own consent dialog where the law
         * requires one (EEA, UK); elsewhere ads start straight away.
         */
        fun install(app: android.app.Application) {
            Ads.install(StartIoNetwork(), app)
            Ads.setConsent(app, Consent(resolved = true, personalised = true, required = false))
        }
    }

    private var started = false
    private var interstitial: StartAppAd? = null
    private var appOpen: StartAppAd? = null
    private var rewarded: StartAppAd? = null
    /** When each held ad started loading: one that is neither ready nor recent is replaced. */
    private val loadedAt = HashMap<StartAppAd, Long>()

    /** True when [ad] is ready, or still loading and not stuck. */
    private fun alive(ad: StartAppAd?): Boolean {
        if (ad == null) return false
        if (runCatching { ad.isReady }.getOrDefault(false)) return true
        return System.currentTimeMillis() - (loadedAt[ad] ?: 0L) < 60_000L
    }

    override fun start(ctx: Context, consent: Consent) {
        if (started) return
        if (!configured && !BuildConfig.DEBUG) return      // no ID yet: a release build shows nothing
        started = true
        val app = ctx.applicationContext
        runCatching {
            StartAppSDK.setTestAdsEnabled(BuildConfig.DEBUG)
            StartAppSDK.initParams(app, BuildConfig.START_IO_APP_ID)
                .setReturnAdsEnabled(false)                // DDM's own APP_OPEN slot does this, with its rules
                .init()
            // Start.io's consent dialog, shown only where it is legally required.
            StartAppSDK.enableConsent(app, true)
        }
        updateConsent(consent)
    }

    override fun updateConsent(consent: Consent) {
        val ctx = runCatching { com.dedseec.ddm.engine.DownloadEngine.appContext }.getOrNull() ?: return
        if (consent.required) {
            runCatching { StartAppSDK.setUserConsent(ctx, "pas", System.currentTimeMillis(), consent.personalised) }
        }
    }

    // ---------- inline ----------

    override fun inlineView(activity: Activity, slot: Slot): View? {
        if (!started) return null
        val holder = FrameLayout(activity)
        val listener = object : BannerListener {
            override fun onReceiveAd(view: View) = Unit
            override fun onFailedToReceiveAd(view: View) {
                // Nothing to show: collapse instead of leaving an empty card on screen.
                holder.post {
                    holder.removeAllViews()
                    holder.layoutParams = holder.layoutParams?.apply { height = 0 }
                }
            }
            override fun onImpression(view: View) = Unit
            override fun onClick(view: View) = Unit
        }
        val ad: View = runCatching {
            when (slot) {
                // Cards inside lists: the 300x250 medium rectangle pays far more than a strip.
                Slot.LIST_NATIVE, Slot.TORRENTS_NATIVE, Slot.FEED_MREC -> Mrec(activity, listener)
                else -> Banner(activity, listener)
            }
        }.getOrNull() ?: return null
        holder.addView(
            ad,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            },
        )
        return holder
    }

    // ---------- full screen ----------

    override fun showFullScreen(activity: Activity, slot: Slot): Boolean {
        if (!started) return false
        val isOpen = slot == Slot.APP_OPEN
        val ad = (if (isOpen) appOpen else interstitial)?.takeIf { runCatching { it.isReady }.getOrDefault(false) }
        if (ad == null) {
            preload(activity, slot)     // nothing ready: warm one up for next time, show nothing now
            return false
        }
        if (isOpen) appOpen = null else interstitial = null
        val shown = runCatching {
            ad.showAd(object : AdDisplayListener {
                override fun adHidden(a: Ad?) { preload(activity.applicationContext, slot) }
                override fun adDisplayed(a: Ad?) = Unit
                override fun adClicked(a: Ad?) = Unit
                override fun adNotDisplayed(a: Ad?) { preload(activity.applicationContext, slot) }
            })
        }.getOrDefault(false)
        if (!shown) preload(activity.applicationContext, slot)
        return shown
    }

    override fun showRewarded(activity: Activity, reward: Reward, onEarned: () -> Unit): Boolean {
        if (!started) return false
        val ad = rewarded?.takeIf { runCatching { it.isReady }.getOrDefault(false) } ?: run {
            preload(activity, Slot.REWARDED)
            return false
        }
        rewarded = null
        var earned = false
        ad.setVideoListener(object : VideoListener {
            override fun onVideoCompleted() { earned = true }
        })
        return runCatching {
            ad.showAd(object : AdDisplayListener {
                override fun adHidden(a: Ad?) {
                    preload(activity.applicationContext, Slot.REWARDED)
                    // Only once the ad has gone, so the reward never lands mid-ad.
                    if (earned) onEarned()
                }
                override fun adDisplayed(a: Ad?) = Unit
                override fun adClicked(a: Ad?) = Unit
                override fun adNotDisplayed(a: Ad?) { preload(activity.applicationContext, Slot.REWARDED) }
            })
        }.getOrDefault(false)
    }

    override fun preload(ctx: Context, slot: Slot) {
        if (!started) return
        val app = ctx.applicationContext
        when {
            slot == Slot.APP_OPEN -> {
                if (alive(appOpen)) return
                appOpen = load(app, StartAppAd.AdMode.AUTOMATIC)
            }
            slot == Slot.REWARDED -> {
                if (alive(rewarded)) return
                rewarded = load(app, StartAppAd.AdMode.REWARDED_VIDEO)
            }
            slot.fullScreen -> {
                if (alive(interstitial)) return
                interstitial = load(app, StartAppAd.AdMode.AUTOMATIC)
            }
            else -> Unit        // inline slots load when they are put on screen
        }
    }

    /** Starts loading one ad. A failed one is simply not ready, and the next preload replaces it. */
    private fun load(ctx: Context, mode: StartAppAd.AdMode): StartAppAd? = runCatching {
        if (loadedAt.size > 20) loadedAt.clear()
        StartAppAd(ctx).also { ad ->
            loadedAt[ad] = System.currentTimeMillis()
            ad.loadAd(mode, object : AdEventListener {
                override fun onReceiveAd(a: Ad) = Unit
                override fun onFailedToReceiveAd(a: Ad?) { loadedAt[ad] = 0L }
            })
        }
    }.getOrNull()

    override fun release() {
        interstitial = null
        appOpen = null
        rewarded = null
        loadedAt.clear()
    }
}
