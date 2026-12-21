package com.dedseec.ddm.ads

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.admanager.AdManagerAdRequest
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback

/**
 * AdMob, behind the AdNetwork interface.
 *
 * Nothing outside this file knows AdMob exists: swapping networks means writing another of these and
 * changing the one line in DdmApp that installs it.
 *
 * Put the real unit ids in [Units]. The ones below are Google's own test ids - they serve test ads on
 * any device and must be replaced before release, or AdMob counts the traffic as invalid.
 */
class AdMobNetwork : AdNetwork {
    override val name = "AdMob"

    object Units {
        const val LIST_BANNER = "ca-app-pub-3940256099942544/6300978111"   // test banner
        const val TOOLS_BANNER = "ca-app-pub-3940256099942544/6300978111"  // test banner
        const val NATIVE = "ca-app-pub-3940256099942544/2247696110"        // test native
        const val INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"  // test interstitial
        const val APP_OPEN = "ca-app-pub-3940256099942544/9257395921"      // test app open
        const val REWARDED = "ca-app-pub-3940256099942544/5224354917"      // test rewarded
    }

    private var started = false
    private var consent: Consent = Consent()
    private var interstitial: InterstitialAd? = null
    private var appOpen: InterstitialAd? = null
    private var rewarded: RewardedAd? = null

    override fun start(ctx: Context, consent: Consent) {
        this.consent = consent
        if (started) return
        started = true
        MobileAds.setRequestConfiguration(
            RequestConfiguration.Builder()
                .setTagForChildDirectedTreatment(
                    if (consent.childDirected) RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE
                    else RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_UNSPECIFIED
                )
                .build()
        )
        // Initialisation touches the disk and the network, so it is never done on the main thread.
        Thread { runCatching { MobileAds.initialize(ctx.applicationContext) {} } }.start()
    }

    override fun updateConsent(consent: Consent) {
        this.consent = consent
    }

    /**
     * Personalised ads are only requested when the user said yes. Without that this asks for
     * non-personalised ones, which still pay, rather than quietly ignoring the answer.
     */
    private fun request(): AdRequest {
        val b = AdRequest.Builder()
        if (!consent.personalised) {
            b.addNetworkExtrasBundle(
                com.google.ads.mediation.admob.AdMobAdapter::class.java,
                Bundle().apply { putString("npa", "1") },
            )
        }
        return b.build()
    }

    override fun inlineView(activity: Activity, slot: Slot): View? {
        val unit = when (slot) {
            Slot.LIST_BANNER -> Units.LIST_BANNER
            Slot.TOOLS_BANNER -> Units.TOOLS_BANNER
            Slot.LIST_NATIVE -> Units.NATIVE
            else -> return null
        }
        // An adaptive banner is sized to the screen it is on, which earns better than a fixed 320x50
        // and stops it looking stranded on a tablet.
        val width = activity.resources.configuration.screenWidthDp - 24
        val size = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, width.coerceAtLeast(200))
        val holder = FrameLayout(activity)
        val view = AdView(activity).apply {
            adUnitId = unit
            setAdSize(size)
            adListener = object : AdListener() {
                override fun onAdFailedToLoad(e: com.google.android.gms.ads.LoadAdError) {
                    // Nothing loaded: collapse rather than leave an empty frame on the screen.
                    holder.removeAllViews()
                    holder.layoutParams = holder.layoutParams?.apply { height = 0 }
                }
            }
        }
        holder.addView(view)
        runCatching { view.loadAd(request()) }
        return holder
    }

    override fun showFullScreen(activity: Activity, slot: Slot): Boolean {
        val ad = when (slot) {
            Slot.APP_OPEN -> appOpen
            Slot.AFTER_DOWNLOAD, Slot.AFTER_BATCH -> interstitial
            else -> null
        } ?: run {
            preload(activity, slot)      // nothing ready: warm one up for next time and show nothing now
            return false
        }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                if (slot == Slot.APP_OPEN) appOpen = null else interstitial = null
                preload(activity, slot)
            }
            override fun onAdFailedToShowFullScreenContent(e: com.google.android.gms.ads.AdError) {
                if (slot == Slot.APP_OPEN) appOpen = null else interstitial = null
            }
        }
        return runCatching { ad.show(activity); true }.getOrDefault(false)
    }

    override fun showRewarded(activity: Activity, reward: Reward, onEarned: () -> Unit): Boolean {
        val ad = rewarded ?: run {
            preload(activity, Slot.REWARDED)
            return false
        }
        var earned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                rewarded = null
                preload(activity, Slot.REWARDED)
                // Only after the ad has actually gone, so the reward never lands mid-ad.
                if (earned) onEarned()
            }
        }
        return runCatching {
            ad.show(activity) { earned = true }
            true
        }.getOrDefault(false)
    }

    override fun preload(ctx: Context, slot: Slot) {
        when (slot) {
            Slot.AFTER_DOWNLOAD, Slot.AFTER_BATCH -> {
                if (interstitial != null) return
                InterstitialAd.load(ctx, Units.INTERSTITIAL, request(), object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad }
                })
            }
            Slot.APP_OPEN -> {
                if (appOpen != null) return
                InterstitialAd.load(ctx, Units.APP_OPEN, request(), object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) { appOpen = ad }
                })
            }
            Slot.REWARDED -> {
                if (rewarded != null) return
                RewardedAd.load(ctx, Units.REWARDED, request(), object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) { rewarded = ad }
                })
            }
            else -> Unit        // inline slots load when they are put on screen
        }
    }

    override fun release() {
        interstitial = null
        appOpen = null
        rewarded = null
    }
}
