package com.dedseec.ddm.ads

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.DownloadEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit

/**
 * When a full-screen ad is shown.
 *
 * The rules about how often live in [Ads]; this is only about picking the moments. There are two, and
 * both are chosen so the ad lands in a gap rather than across something the user was doing:
 *
 *  - a download has just finished, which is the one moment in a download manager when the user is
 *    pleased and not waiting for anything
 *  - the app has been brought back after a long enough time away that it reads as a fresh start
 *
 * Never while a download is being started, never over the picker, and never while the app is in the
 * background - an ad nobody is looking at is worth nothing and burns the placement's reputation.
 */
object AdMoments {

    private var top = WeakReference<Activity>(null)
    private var backgroundedAt = 0L
    private var seenDone = HashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Long enough away that coming back counts as opening the app again. */
    private val AWAY_ENOUGH = TimeUnit.MINUTES.toMillis(3)

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                top = WeakReference(activity)
                val away = backgroundedAt
                backgroundedAt = 0L
                if (away > 0L && SystemClock.elapsedRealtime() - away > AWAY_ENOUGH) {
                    Ads.showFullScreen(activity, Slot.APP_OPEN)
                }
                Ads.preload(activity, Slot.AFTER_DOWNLOAD, Slot.APP_OPEN, Slot.REWARDED)
            }

            override fun onActivityPaused(activity: Activity) {
                if (top.get() === activity) {
                    top = WeakReference<Activity>(null)
                    backgroundedAt = SystemClock.elapsedRealtime()
                }
            }

            override fun onActivityCreated(activity: Activity, bundle: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        watchFinished(app)
        watchTools()
    }

    /**
     * A tool finishing - a video compressed, an archive extracted - is a real pause: the work is
     * done and the user is not mid-anything. Counted once per job, like downloads.
     */
    private var seenTools = HashSet<String>()

    private fun watchTools() {
        scope.launch {
            com.dedseec.ddm.engine.Tools.jobs.collectLatest { all ->
                val done = all.filter { it.state != com.dedseec.ddm.engine.ToolState.RUNNING }.map { it.id }.toSet()
                val fresh = done - seenTools
                seenTools = done.toHashSet()
                if (fresh.isEmpty()) return@collectLatest
                if (all.any { it.state == com.dedseec.ddm.engine.ToolState.RUNNING }) return@collectLatest
                AdThen.now(Slot.TOOL_FINISHED)
            }
        }
    }

    /**
     * Watches for downloads finishing. A task counts once: the list is republished often and a
     * finished download stays finished, so without remembering which have been seen this would fire
     * again on every update.
     */
    private fun watchFinished(ctx: Context) {
        scope.launch {
            DownloadEngine.tasks.collectLatest { all ->
                val done = all.filter { it.state == TaskState.DONE }.map { it.id }.toSet()
                val fresh = done - seenDone
                // Only remember the ones currently in the list, so clearing the list doesn't make an
                // old download count as new again later.
                seenDone = done.toHashSet()
                if (fresh.isEmpty()) return@collectLatest
                val activity = top.get() ?: return@collectLatest   // nobody is looking: show nothing
                val stillGoing = all.any { it.state == TaskState.RUNNING || it.state == TaskState.FETCHING }
                if (stillGoing) return@collectLatest               // wait until the run is actually over
                val slot = if (fresh.size > 1) Slot.AFTER_BATCH else Slot.AFTER_DOWNLOAD
                Ads.showFullScreen(activity, slot)
            }
        }
    }

    /** The activity on screen, for a rewarded ad started from a button. */
    fun currentActivity(): Activity? = top.get()
}
