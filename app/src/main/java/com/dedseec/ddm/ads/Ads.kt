package com.dedseec.ddm.ads

import android.app.Activity
import android.content.Context
import android.view.View
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Where an ad may appear. Each one is a separate decision: a network is told which placement it is
 * filling, and the rules below decide whether it is allowed to right now.
 */
enum class Slot {
    /** A strip at the bottom of a list screen. Quiet, always-on earner. */
    LIST_BANNER,

    /** A card shaped like a download row, every so often down the list. */
    LIST_NATIVE,

    /** The tools and security screens, under the grid. */
    TOOLS_BANNER,

    /** Full screen, after a download finishes. The best-earning moment in a download manager. */
    AFTER_DOWNLOAD,

    /** Full screen, when a batch of downloads all finish. Capped harder than the single one. */
    AFTER_BATCH,

    /** Full screen, as a finished file is opened. A natural gap: the file takes a moment anyway. */
    OPEN_FILE,

    /** Full screen, before the built-in player starts. Same idea, and people expect a wait here. */
    PLAY_VIDEO,

    /** Full screen, when a tool finishes converting or compressing. The task is over, nothing is lost. */
    TOOL_FINISHED,

    /** A card in the torrents list, like LIST_NATIVE. */
    TORRENTS_NATIVE,

    /** A strip under the status-saver grid. */
    STATUS_BANNER,

    /** Full screen on returning to the app, if it has been away a while. */
    APP_OPEN,

    /** Watched by choice, in exchange for something. Never shown unprompted. */
    REWARDED,

    // ---- added with Start.io: more places, more moments ----

    /** Strip on the Home tab. */
    HOME_BANNER,

    /** A 300x250 card part-way down the Home feed. */
    FEED_MREC,

    /** Strip under the built-in browser's page. */
    BROWSER_BANNER,

    /** Strip on Settings, About, Stats, Security and Duplicates. */
    PAGE_BANNER,

    /** Strip at the top of the download popup, away from its buttons. */
    POPUP_BANNER,

    /** Full screen, a moment after a download was started (never over the popup itself). */
    DOWNLOAD_STARTED,

    /** Full screen, now and then when switching tabs or opening a page. */
    NAVIGATION;

    /** Shown over the whole screen (as opposed to sitting in the layout). */
    val fullScreen: Boolean
        get() = this in FULL_SCREEN

    private companion object {
        val FULL_SCREEN = setOf(
            AFTER_DOWNLOAD, AFTER_BATCH, OPEN_FILE, PLAY_VIDEO, TOOL_FINISHED, APP_OPEN, REWARDED,
            DOWNLOAD_STARTED, NAVIGATION,
        )
    }
}

/** What the user gets for watching a rewarded ad. */
enum class Reward { EXTRA_CONNECTIONS, SKIP_QUEUE, REMOVE_ADS_FOR_A_DAY }

/**
 * What a network has to provide. One file per network, and nothing else in DDM changes.
 *
 * Deliberately small: load and show, plus a view for the inline kinds. Anything cleverer - mediation,
 * bidding, waterfalls - is the network's own business and happens behind this.
 */
interface AdNetwork {
    val name: String

    /** Called once, early. Must not block; do the work on your own thread. */
    fun start(ctx: Context, consent: Consent)

    /** Tell the network what the user agreed to; called again whenever that changes. */
    fun updateConsent(consent: Consent)

    /** A view to put in the layout, or null if this network has nothing for this slot yet. */
    fun inlineView(activity: Activity, slot: Slot): View?

    /** Show a full-screen ad. Returns false if nothing was ready, and then nothing is shown. */
    fun showFullScreen(activity: Activity, slot: Slot): Boolean

    /** Show a rewarded ad. [onEarned] runs only if it was genuinely watched through. */
    fun showRewarded(activity: Activity, reward: Reward, onEarned: () -> Unit): Boolean

    /** Warm up the next one. Called well before it is needed. */
    fun preload(ctx: Context, slot: Slot)

    fun release()
}

/** What the user has agreed to. Passed to the network; no ad may run before this is settled. */
data class Consent(
    /** The user has been asked and has answered. Nothing loads until this is true. */
    val resolved: Boolean = false,
    /** Personalised ads are allowed (GDPR / UK GDPR). Non-personalised still earn, just less. */
    val personalised: Boolean = false,
    /** The user is in a region where consent is required at all. */
    val required: Boolean = true,
    /** "Do not sell or share" (CCPA / CPRA). */
    val doNotSell: Boolean = false,
    /** The user is, or may be, a child: no ads at all. */
    val childDirected: Boolean = false,
)

/**
 * The one place that decides whether an ad may be shown.
 *
 * Everything in DDM asks here rather than asking a network directly, so the rules below hold whichever
 * network is plugged in, and turning ads off really does turn them all off.
 */
object Ads {
    @Volatile
    private var network: AdNetwork? = null

    private val _consent = MutableStateFlow(Consent())
    val consent: StateFlow<Consent> = _consent

    /** Set true when the user has paid to remove ads. Nothing is shown while it is on. */
    @Volatile
    var removed: Boolean = false

    /** Temporarily earned quiet, from a rewarded ad. Epoch millis; 0 means none. */
    @Volatile
    var quietUntil: Long = 0

    private val lastShown = HashMap<Slot, Long>()
    private var fullScreensThisSession = 0
    private var startedAt = 0L

    // ================================================================================================
    // AD FREQUENCY - every limit in one place. Tuned for earnings: lower numbers = more ads.
    // Going much lower than this mostly buys uninstalls and "accidental click" strikes from the network.
    // ================================================================================================

    /** How often each full-screen slot may appear, at the very most. */
    private fun gapMs(slot: Slot): Long = when (slot) {
        Slot.AFTER_DOWNLOAD -> 60_000L
        Slot.AFTER_BATCH -> 2 * 60_000L
        Slot.OPEN_FILE -> 90_000L
        Slot.PLAY_VIDEO -> 90_000L
        Slot.TOOL_FINISHED -> 90_000L
        Slot.APP_OPEN -> 3 * 60_000L
        Slot.DOWNLOAD_STARTED -> 2 * 60_000L
        Slot.NAVIGATION -> 3 * 60_000L
        else -> 0L          // inline slots have no timing rules
    }

    /** Nothing full-screen beyond this in one run of the app, however long it lasts. */
    private const val MAX_FULL_SCREEN_PER_SESSION = 25

    /** Nothing full-screen for the first stretch after opening: a first impression shouldn't be an ad. */
    private const val GRACE_AFTER_START_MS = 20_000L

    /** Minimum time between any two full-screen ads, whatever their slots. */
    private const val MIN_BETWEEN_FULL_SCREEN_MS = 30_000L

    fun install(n: AdNetwork, ctx: Context) {
        network = n
        startedAt = System.currentTimeMillis()
        if (_consent.value.resolved) n.start(ctx, _consent.value)
    }

    fun setConsent(ctx: Context, c: Consent) {
        _consent.value = c
        val n = network ?: return
        if (c.resolved) {
            n.start(ctx, c)
            n.updateConsent(c)
        }
    }

    /** True when ads are allowed at all, for any slot. */
    fun enabled(): Boolean {
        if (removed) return false
        if (System.currentTimeMillis() < quietUntil) return false
        val c = _consent.value
        if (!c.resolved || c.childDirected) return false
        if (c.required && !c.personalised && c.doNotSell) return false
        return network != null
    }

    /** Whether this slot may be filled right now. */
    fun allowed(slot: Slot): Boolean {
        if (!enabled()) return false
        val now = System.currentTimeMillis()
        val gap = gapMs(slot)
        if (gap <= 0L) return true                       // inline slots have no timing rules
        if (now - startedAt < GRACE_AFTER_START_MS) return false
        if (fullScreensThisSession >= MAX_FULL_SCREEN_PER_SESSION) return false
        val last = lastShown[slot] ?: 0L
        // One full-screen ad holds off every other full-screen slot for a minute, so finishing two
        // downloads at once can't produce two in a row.
        val lastAny = lastShown.values.maxOrNull() ?: 0L
        if (now - lastAny < MIN_BETWEEN_FULL_SCREEN_MS) return false
        return now - last >= gap
    }

    fun inlineView(activity: Activity, slot: Slot): View? {
        if (!allowed(slot)) return null
        return runCatching { network?.inlineView(activity, slot) }.getOrNull()
    }

    fun showFullScreen(activity: Activity, slot: Slot): Boolean {
        if (!allowed(slot)) return false
        val shown = runCatching { network?.showFullScreen(activity, slot) ?: false }.getOrDefault(false)
        if (shown) {
            lastShown[slot] = System.currentTimeMillis()
            fullScreensThisSession++
        }
        return shown
    }

    /**
     * Rewarded ads sit outside the rules above: the user asked for this one, so no gap and no cap.
     * Still refused when ads are switched off entirely or the user has paid them away.
     */
    fun showRewarded(activity: Activity, reward: Reward, onEarned: () -> Unit): Boolean {
        if (removed || _consent.value.childDirected || !_consent.value.resolved) return false
        val n = network ?: return false
        return runCatching { n.showRewarded(activity, reward) { onEarned() } }.getOrDefault(false)
    }

    fun preload(ctx: Context, vararg slots: Slot) {
        if (!enabled()) return
        val n = network ?: return
        slots.forEach { s -> runCatching { n.preload(ctx, s) } }
    }

    /** An hour of quiet, earned by watching one rewarded ad. */
    fun grantQuiet(hours: Long = 24) {
        quietUntil = System.currentTimeMillis() + hours * 3_600_000L
    }

    fun release() {
        runCatching { network?.release() }
        network = null
    }
}
