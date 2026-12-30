package com.dedseec.ddm

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.dedseec.ddm.data.SettingsStore
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.ReviewPrompt
import com.dedseec.ddm.service.Notifications

class DdmApp : Application(), ImageLoaderFactory {
    lateinit var settings: SettingsStore
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        // Lets the page video finder play pages behind DDM's own screen.
        com.dedseec.ddm.engine.SnifferHost.install(this)
        Notifications.createChannels(this)
        DownloadEngine.init(this, settings)
        ReviewPrompt.onAppStart(this)
        // Ads: Start.io, behind the AdNetwork interface. Swapping networks is this one line - everything
        // else goes through ads.Ads. The App ID lives in app/build.gradle.kts (startIoAppId).
        com.dedseec.ddm.ads.StartIoNetwork.install(this)
        com.dedseec.ddm.ads.AdMoments.install(this)
        // Site rules keep themselves current in the background; see SiteRules.
        com.dedseec.ddm.engine.SiteRules.onAppStart(this)
        // Pays the video engine's start-up cost now, quietly, so the first shared link doesn't.
        com.dedseec.ddm.engine.MediaEngine.warmUp()
        if (settings.state.value.notificationShortcut) Notifications.showShortcut(this)
        // v3.5: catch downloads started in Chrome / other browsers (only when turned on in Settings).
        com.dedseec.ddm.service.BrowserCatch.startIfEnabled(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}
