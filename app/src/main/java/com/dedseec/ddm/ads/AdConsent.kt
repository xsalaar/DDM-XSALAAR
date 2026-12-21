package com.dedseec.ddm.ads

import android.app.Activity
import android.content.Context
import com.google.android.ump.ConsentDebugSettings
import com.google.android.ump.ConsentForm
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform

/**
 * Asks for consent, then lets the ads start.
 *
 * Nothing in [Ads] will load anything until it has been told the answer, so this has to run - a build
 * without it shows no ads at all, anywhere, which is exactly what it looks like when this is missing.
 *
 * Where consent isn't required by law (most of the world) Google's form resolves immediately and ads
 * start on the first run with nothing shown to the user. In the EU, the UK and a few US states a form
 * appears first. Either way the answer reaches [Ads] through one call.
 */
object AdConsent {

    /**
     * Call once from the first activity, with the activity itself - the form needs somewhere to show.
     *
     * Safe to call again; UMP keeps the answer and will not re-ask unless it has to.
     */
    fun resolve(activity: Activity, onDone: (Boolean) -> Unit = {}) {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val params = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(false)
            .build()

        info.requestConsentInfoUpdate(
            activity,
            params,
            {
                // The form only appears when it is actually needed.
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                    // An error here is not a reason to show nothing forever: fall back to
                    // non-personalised ads, which are allowed without consent and still pay.
                    publish(activity, info, personalisedAllowed = error == null && canRequestAds(info))
                    onDone(true)
                }
            },
            { _ ->
                // Couldn't reach Google - offline, most likely. Non-personalised, and it will try
                // again next launch.
                publish(activity, info, personalisedAllowed = false)
                onDone(false)
            },
        )
    }

    private fun canRequestAds(info: ConsentInformation): Boolean =
        runCatching { info.canRequestAds() }.getOrDefault(false)

    private fun publish(ctx: Context, info: ConsentInformation, personalisedAllowed: Boolean) {
        val required = info.consentStatus == ConsentInformation.ConsentStatus.REQUIRED ||
            info.consentStatus == ConsentInformation.ConsentStatus.OBTAINED
        Ads.setConsent(
            ctx.applicationContext,
            Consent(
                resolved = true,
                personalised = personalisedAllowed,
                required = required,
                doNotSell = false,
                childDirected = false,
            ),
        )
    }

    /**
     * Opens the privacy form again, for a "Privacy options" row in Settings. Required by Google in
     * regions where consent applies, and harmless elsewhere - check [privacyOptionsAvailable] first
     * so the row can be hidden when there is nothing to show.
     */
    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { }
    }

    fun privacyOptionsAvailable(ctx: Context): Boolean =
        runCatching {
            UserMessagingPlatform.getConsentInformation(ctx).privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        }.getOrDefault(false)

    /**
     * For testing on your own phone: forces the European form to appear so you can see it.
     * Put your device's hashed id in [testDeviceHash] - it is printed in logcat on the first run,
     * as "Use new ConsentDebugSettings.Builder().addTestDeviceHashedId(...)".
     */
    fun debugParams(activity: Activity, testDeviceHash: String): ConsentRequestParameters =
        ConsentRequestParameters.Builder()
            .setConsentDebugSettings(
                ConsentDebugSettings.Builder(activity)
                    .setDebugGeography(ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_EEA)
                    .addTestDeviceHashedId(testDeviceHash)
                    .build()
            )
            .build()
}
