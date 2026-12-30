package com.dedseec.ddm.engine

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** A video stream seen on a page: HLS / DASH manifest or a direct video file. */
data class Stream(
    val url: String,
    val kind: Kind,
    /** Only Referer, Origin, User-Agent and Cookie are kept. */
    val headers: Map<String, String> = emptyMap(),
    val width: Int = 0,
    val height: Int = 0,
    /** Length in seconds when the page's player reported it (0 = unknown). Used to tell adverts from the video. */
    val durationSec: Double = 0.0,
) {
    enum class Kind { HLS, DASH, FILE }
}

/** Could not find a downloadable video. [message] is shown to the user. */
class ExtractException(message: String, val canTryAsFile: Boolean = false) : IOException(message)

// ---------------------------------------------------------------------------------------------
// What counts as a video stream
// ---------------------------------------------------------------------------------------------

object StreamRules {
    private val fileExt = setOf("mp4", "m4v", "webm", "mov", "mkv", "flv", "3gp", "ogv", "avi", "wmv")

    /** Ad / tracking servers: their videos are adverts, never the one you're watching. */
    private val adHosts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "imasdk.googleapis.com", "adservice.google",
        "adnxs.com", "moatads.com", "springserve.com", "spotxchange.com", "spotx.tv", "pubmatic.com", "rubiconproject.com",
        "adsrvr.org", "vidoomy.com", "exoclick.com", "juicyads.com", "trafficjunky.net", "popads.net", "propellerads.com",
        "adsterra.com", "a-ads.com", "tremorhub.com", "teads.tv", "aniview.com", "innovid.com", "serving-sys.com",
        "smartadserver.com", "criteo.com", "taboola.com", "outbrain.com", "yieldmo.com", "connatix.com",
    )

    fun isAd(url: String): Boolean {
        val u = url.lowercase(Locale.ROOT)
        if (VideoPick.isAdUrl(u)) return true
        val host = runCatching { Uri.parse(u).host }.getOrNull() ?: return false
        if (adHosts.any { host == it || host.endsWith(".$it") }) return true
        return u.contains("/vast") || u.contains("vast.xml") || u.contains("/preroll") || u.contains("/ads/") || u.contains("adtag")
    }

    /** Licence servers of protected (DRM) players. */
    fun isDrmLicense(url: String): Boolean {
        val u = url.lowercase(Locale.ROOT)
        return u.contains("widevine") || u.contains("playready") || u.contains("fairplay") ||
            u.contains("/license") || u.contains("drmtoday") || u.contains("/drm/") || u.contains("license.") && u.contains("proxy")
    }

    /** The stream type of a request URL, or null if it isn't a whole video / manifest. */
    fun kindOf(url: String): Stream.Kind? {
        if (!(url.startsWith("http://", true) || url.startsWith("https://", true))) return null
        if (isAd(url)) return null
        val lower = url.lowercase(Locale.ROOT)
        val uri = runCatching { Uri.parse(lower) }.getOrNull() ?: return null
        val path = uri.path ?: ""
        val last = path.substringAfterLast('/')
        val ext = last.substringAfterLast('.', "")
        val query = uri.query ?: ""
        // YouTube's own chunks are handled by the video engine, not by sniffing.
        if ((uri.host ?: "").endsWith("googlevideo.com")) return null
        return when {
            ext == "m3u8" || ext == "m3u" && lower.contains("hls") -> Stream.Kind.HLS
            ext == "mpd" -> Stream.Kind.DASH
            lower.contains(".m3u8?") || query.contains("format=m3u8") || query.contains("type=m3u8") -> Stream.Kind.HLS
            lower.contains(".mpd?") || query.contains("format=mpd") -> Stream.Kind.DASH
            ext in fileExt -> {
                // Pieces of a stream (fragments, init segments, byte ranges) aren't the video itself.
                val piece = last.startsWith("init") || last.contains("seg") || last.contains("frag") || last.contains("chunk") ||
                    path.contains("/range/") || query.contains("range=") || query.contains("bytestart") || query.contains("bytes=")
                if (piece) null else Stream.Kind.FILE
            }
            else -> null
        }
    }

    /**
     * What the server says it is sending, for addresses that don't say it themselves.
     *
     * Plenty of sites serve video from a path with no extension at all - /videoplayback, /stream/<id>,
     * a CDN path that is all token - and the test above, which only reads the end of the address, finds
     * nothing on those. That is the "the page is clearly playing a video but DDM offers nothing" case.
     * The content type settles it, because the player had to be told the same thing to play it.
     */
    fun kindFromContentType(contentType: String?): Stream.Kind? {
        val t = contentType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim() ?: return null
        return when {
            t == "application/vnd.apple.mpegurl" || t == "application/x-mpegurl" || t == "audio/mpegurl" ||
                t == "audio/x-mpegurl" || t == "application/mpegurl" -> Stream.Kind.HLS
            t == "application/dash+xml" -> Stream.Kind.DASH
            // Deliberately not every video/*: mp2t and iso.segment are the pieces of a stream, not a
            // file anyone wants on its own, and offering them would fill the picker with fragments.
            t == "video/mp2t" || t == "video/iso.segment" -> null
            t.startsWith("video/") -> Stream.Kind.FILE
            t == "application/octet-stream" -> null   // too vague to call a video on its own
            else -> null
        }
    }

    /**
     * Worth asking the server about? Only called when the address itself gave nothing away, and kept
     * tight on purpose: one extra request per candidate, and a page can make hundreds.
     */
    fun worthProbing(url: String, acceptHeader: String?, hasRangeHeader: Boolean): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        if (!lower.startsWith("http")) return false
        if (lower.length > 2000) return false
        val uri = runCatching { Uri.parse(lower) }.getOrNull() ?: return false
        if ((uri.host ?: "").endsWith("googlevideo.com")) return false
        val path = uri.path ?: ""
        val ext = path.substringAfterLast('/').substringAfterLast('.', "")
        // An address that already names a type has been judged above; don't ask twice.
        if (ext.isNotEmpty() && ext.length <= 5 && ext != "php" && ext != "aspx") return false
        // A player asking for video, or asking for a byte range, is the strongest hint there is.
        if (acceptHeader?.lowercase(Locale.ROOT)?.contains("video/") == true) return true
        if (hasRangeHeader) return true
        return PROBE_HINTS.any { path.contains(it) }
    }

    private val PROBE_HINTS = listOf(
        "/videoplayback", "/video", "/stream", "/play", "/media", "/watch", "/hls", "/dash",
        "/manifest", "/playlist", "/content", "/file", "/dl", "/download", "/source", "/embed",
    )

    /** Keeps only the headers a server may need to serve the video to us. */
    fun keepHeaders(h: Map<String, String>?): Map<String, String> {
        if (h == null) return emptyMap()
        val out = mutableMapOf<String, String>()
        h.forEach { (k, v) ->
            val name = when (k.lowercase(Locale.ROOT)) {
                "referer" -> "Referer"
                "origin" -> "Origin"
                "user-agent" -> "User-Agent"
                "cookie" -> "Cookie"
                else -> null
            }
            if (name != null && v.isNotBlank() && v.length <= 8192 && !v.contains('\n') && !v.contains('\r')) out[name] = v
        }
        return out
    }
}

/** Collects streams while a page plays (used by the hidden sniffer and by DDM's browser). */
class StreamCollector {
    private val map = ConcurrentHashMap<String, Stream>()
    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count.asStateFlow()
    @Volatile
    var drmSeen = false

    fun onRequest(url: String, headers: Map<String, String>?, pageUrl: String?, userAgent: String?) {
        if (StreamRules.isDrmLicense(url)) drmSeen = true
        if (map.size >= 60 || map.containsKey(url)) return
        val h = StreamRules.keepHeaders(headers).toMutableMap()
        if (!h.containsKey("Referer") && pageUrl != null && pageUrl.startsWith("http")) h["Referer"] = pageUrl
        if (!h.containsKey("User-Agent") && !userAgent.isNullOrBlank()) h["User-Agent"] = userAgent

        val kind = StreamRules.kindOf(url)
        if (kind != null) {
            map[url] = Stream(url, kind, h)
            _count.value = map.size
            return
        }
        // The address gave nothing away. If it still looks like the page fetching its video, ask the
        // server what it is - that is what finds the video on sites that serve it from an address with
        // no extension, which is the usual reason DDM offered nothing on a page that was clearly
        // playing something. Done off the main thread, once per address, and only for the few that
        // get this far.
        val accept = headers?.entries?.firstOrNull { it.key.equals("Accept", true) }?.value
        val ranged = headers?.keys?.any { it.equals("Range", true) } == true
        if (!StreamRules.worthProbing(url, accept, ranged)) return
        if (!probed.add(url)) return
        if (probed.size > 120) return               // a runaway page shouldn't mean endless requests
        probeScope.launch {
            val type = runCatching { Net.contentTypeOf(url, h) }.getOrNull() ?: return@launch
            val k = StreamRules.kindFromContentType(type) ?: return@launch
            if (map.size >= 60 || map.containsKey(url)) return@launch
            map[url] = Stream(url, k, h)
            _count.value = map.size
        }
    }

    /** Addresses already asked about, so each is asked only once. */
    private val probed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val probeScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    fun add(s: Stream) {
        if (map.size < 60) map.putIfAbsent(s.url, s)
        _count.value = map.size
    }

    fun snapshot(): List<Stream> = map.values.toList()

    fun clear() {
        map.clear()
        probed.clear()
        drmSeen = false
        _count.value = 0
    }
}

// ---------------------------------------------------------------------------------------------
// Hidden page player
// ---------------------------------------------------------------------------------------------

/**
 * The screen DDM is showing, so the hidden player can be attached to a real window
 * (pages in a WebView that isn't on screen are paused by Android and never load their video).
 */
object SnifferHost : Application.ActivityLifecycleCallbacks {
    @Volatile
    private var current: WeakReference<Activity>? = null

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(this)

    fun activity(): Activity? = current?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    override fun onActivityResumed(activity: Activity) {
        current = WeakReference(activity)
    }

    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        if (current?.get() === activity) current = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}

data class SniffResult(
    val pageUrl: String,
    val title: String?,
    val thumbnail: String?,
    val streams: List<Stream>,
    val iframes: List<String>,
    val drmSeen: Boolean,
)

/**
 * Opens the page in a hidden, locked-down browser, starts the video (muted) in every frame,
 * and records the video requests the page's player makes — exactly what you'd see while
 * watching. Pop-ups, other apps, permissions and navigation to other sites are blocked.
 */
object PageSniffer {
    private const val MAX_MS = 28_000L
    private const val SETTLE_MS = 4_000L

    /**
     * __ddmIsAd(el): the element sits in an advert container (IMA, VAST, pre-roll, ad player…).
     * __ddmAdNow(v): this video is playing an advert right now — in an advert container, or in a player that
     * marks itself as showing an advert (Video.js, YouTube, JW Player reuse one video element for both).
     */
    private const val AD_FN = """window.__ddmIsAd=window.__ddmIsAd||function(el){ for(var i=0;el&&i<10;i++,el=el.parentElement){ var c=((typeof el.className==='string'?el.className:'')+' '+(el.id||'')).toLowerCase().split(/\s+/); for(var j=0;j<c.length;j++){ var t=c[j]; if(!t)continue; if(/^(ad|ads|advert|advertisement|ad-container|adcontainer|ad-player|adplayer|ima-ad-container|videoad|video-ad|video-ads|preroll|pre-roll|vast-player|vast-container|fp-ad|fluid_ad|mejs-ad)$/.test(t))return true; if(/(^|[-_])(preroll|pre-roll|vast|ima-ad|adplayer|ad-player|videoad|video-ad)([-_]|$)/.test(t))return true; } } return false; };
window.__ddmAdNow=window.__ddmAdNow||function(v){ if(v.paused||v.ended)return false; if(window.__ddmIsAd(v))return true; try{ return !!(v.closest&&v.closest('.ad-showing,.ad-interrupting,.vjs-ad-playing,.jw-flag-ads')); }catch(e){ return false; } };"""

    /**
     * Starts every video muted and presses common play buttons, in every frame of the page.
     * Adverts: presses "Skip ad" buttons and jumps a playing advert to its end, so the real video starts.
     */
    private const val AUTOPLAY_JS = """
(function(){ if(window.__ddmAuto)return; window.__ddmAuto=1; var n=0; """ + AD_FN + """
 var sel='.vjs-big-play-button,.jw-display-icon-container,.jw-icon-playback,.plyr__control--overlaid,.fp-play,.mejs__overlay-play,.mejs-overlay-play,.ytp-large-play-button,.play-button,.playbtn,.btn-play,.vp-play,.dplayer-mobile-play,.art-control-play,[class*="play-button"],[class*="playButton"],[class*="play_button"],[aria-label="Play"],[aria-label="play"],[title="Play"]';
 var skip='.ytp-ad-skip-button,.ytp-skip-ad-button,.ytp-ad-skip-button-modern,.videoAdUiSkipButton,.vjs-ad-skip,.jw-skip,.jw-skippable,.skip-button,.skipButton,.skip-ad,.skipAd,.ad-skip,.adSkip,[class*="skip-ad"],[class*="skipAd"],[class*="ad-skip"],[class*="adSkip"],[id*="skip-ad"],[id*="skipAd"],[aria-label*="Skip ad"],[aria-label*="Skip Ad"]';
 var t=setInterval(function(){ n++; try{
  document.querySelectorAll('video,audio').forEach(function(v){ try{ v.muted=true; v.volume=0; v.preload='auto';
   if(window.__ddmAdNow(v) && isFinite(v.duration) && v.duration>0 && v.duration<=120){ try{ v.currentTime=Math.max(0,v.duration-0.1); }catch(e){} }
   if(v.paused&&!v.ended){ var p=v.play(); if(p&&p.catch)p.catch(function(){}); } }catch(e){} });
  document.querySelectorAll(skip).forEach(function(b){ try{ b.click(); }catch(e){} });
  if(n%2==0){ var b=document.querySelector(sel); if(b&&b.click){ try{ b.click(); }catch(e){} } }
 }catch(e){} if(n>50) clearInterval(t); }, 700); })();
"""

    /** Is an advert playing right now (top frame), and how long is the longest non-advert video? */
    private const val STATE_JS = """
(function(){ try{ """ + AD_FN + """ var ad=false, d=0;
 document.querySelectorAll('video').forEach(function(v){ if(window.__ddmAdNow(v))ad=true; else if(!window.__ddmIsAd(v)&&isFinite(v.duration)&&v.duration>d)d=v.duration; });
 return JSON.stringify({ad:ad,d:d});
}catch(e){ return '{}'; } })()
"""

    /** How much longer the hidden player may wait while an advert plays. */
    private const val AD_EXTRA_MS = 20_000L

    /** Reads what the page itself says about its video (top frame). */
    private const val SCRAPE_JS = """
(function(){ try{ """ + AD_FN + """
 var out={title:document.title||'',og:{},videos:[],iframes:[],ld:[]};
 var m=function(p){var e=document.querySelector('meta[property="'+p+'"],meta[name="'+p+'"]');return e?(e.content||null):null;};
 out.og.video=m('og:video:secure_url')||m('og:video:url')||m('og:video')||m('twitter:player:stream');
 out.og.image=m('og:image')||m('twitter:image'); out.og.title=m('og:title')||m('twitter:title');
 document.querySelectorAll('video').forEach(function(v){ var s=[v.currentSrc||'',v.src||'',v.getAttribute('data-src')||'']; v.querySelectorAll('source').forEach(function(x){s.push(x.src||'');}); out.videos.push({src:s.filter(function(x){return x&&x.indexOf('http')==0;}),w:v.videoWidth||0,h:v.videoHeight||0,d:(isFinite(v.duration)?v.duration:0),ad:window.__ddmIsAd(v)}); });
 document.querySelectorAll('iframe').forEach(function(f){ var src=f.src||f.getAttribute('data-src')||''; if(src.indexOf('http')!=0)return; var r=f.getBoundingClientRect(); if(r.width==0||r.width*r.height>40000) out.iframes.push(src); });
 document.querySelectorAll('script[type="application/ld+json"]').forEach(function(s){ try{ var j=JSON.parse(s.textContent); [].concat(j['@graph']||j).forEach(function(o){ if(!o)return; if(o.contentUrl)out.ld.push(String(o.contentUrl)); if(o.embedUrl)out.iframes.push(String(o.embedUrl)); if(o.thumbnailUrl&&!out.og.image)out.og.image=String([].concat(o.thumbnailUrl)[0]); }); }catch(e){} });
 return JSON.stringify(out);
}catch(e){ return '{}'; } })()
"""

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniff(ctx: Context, pageUrl: String, extraHeaders: Map<String, String>): SniffResult = withContext(Dispatchers.Main) {
        val collector = StreamCollector()
        val host = SnifferHost.activity()
        val wv = WebView(host ?: ctx.applicationContext)
        val startHost = runCatching { Uri.parse(pageUrl).host ?: "" }.getOrDefault("")
        var finishedOnce = false
        var title: String? = null
        val ua = wv.settings.userAgentString

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            // Locked down: no local files, no content, no pop-up windows.
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            saveFormData = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(wv, AUTOPLAY_JS, setOf("*")) }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val u = request?.url?.toString() ?: return null
                collector.onRequest(u, request.requestHeaders, pageUrl, ua)
                if (VideoPick.blockInHiddenPlayer(u)) {
                    return runCatching {
                        WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                    }.getOrNull()
                }
                return null // the page loads normally; DDM only watches
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return true
                if (u.scheme != "http" && u.scheme != "https") return true // no intent:, market:, file: …
                // After the page has loaded, the top page may not be taken to another site (ad redirects).
                if (request.isForMainFrame && finishedOnce &&
                    LinkCheck.registrable(u.host ?: "") != LinkCheck.registrable(startHost)
                ) return true
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                view?.evaluateJavascript(AUTOPLAY_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                finishedOnce = true
                view?.evaluateJavascript(AUTOPLAY_JS, null)
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                result?.cancel(); return true
            }
            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                result?.cancel(); return true
            }
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.deny()
            }
            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                callback?.invoke(origin, false, false)
            }
            override fun onReceivedTitle(view: WebView?, t: String?) {
                if (!t.isNullOrBlank()) title = t
            }
        }
        wv.setDownloadListener { url, _, _, mime, _ ->
            if (url != null && url.startsWith("http") && (mime?.startsWith("video/") == true || StreamRules.kindOf(url) != null)) {
                collector.add(Stream(url, Stream.Kind.FILE, mapOf("Referer" to pageUrl, "User-Agent" to ua)))
            }
        }

        // Attach invisibly behind DDM's own screen so the page really plays.
        var attached = false
        if (host != null) {
            runCatching {
                val root = host.window.decorView as ViewGroup
                wv.alpha = 0f
                wv.isFocusable = false
                wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                root.addView(wv, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                attached = true
            }
        }
        if (!attached) {
            val dm = ctx.resources.displayMetrics
            wv.measure(
                View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY),
            )
            wv.layout(0, 0, dm.widthPixels, dm.heightPixels)
        }

        var scraped: JSONObject? = null
        try {
            val headers = StreamRules.keepHeaders(extraHeaders).filterKeys { it != "User-Agent" && it != "Cookie" }
            wv.loadUrl(pageUrl, headers)
            val start = System.currentTimeMillis()
            var firstHit = 0L
            var tick = 0
            var adPlaying = false
            var lastAd = 0L
            while (true) {
                delay(700)
                tick++
                if (tick % 3 == 0) wv.evaluateJavascript(AUTOPLAY_JS, null)
                if (tick % 2 == 0) evalJson(wv, STATE_JS)?.let { adPlaying = it.optBoolean("ad", false) }
                val streams = collector.snapshot()
                val strong = streams.any { it.kind != Stream.Kind.FILE } || streams.size >= 2
                val now = System.currentTimeMillis()
                if (adPlaying) {
                    // Streams seen so far may be the advert: count the waiting time from the end of the advert.
                    lastAd = now
                    if (firstHit > 0) firstHit = now
                } else if (streams.isNotEmpty() && firstHit == 0L) firstHit = now
                if (!adPlaying && firstHit > 0 && now - firstHit > (if (strong) SETTLE_MS else SETTLE_MS * 2)) break
                val deadline = if (lastAd > 0) minOf(MAX_MS + AD_EXTRA_MS, maxOf(MAX_MS, lastAd - start + SETTLE_MS * 2)) else MAX_MS
                if (now - start > deadline) break
                PageExtractor.setStatus(
                    if (adPlaying) "Skipping an advert…"
                    else if (streams.isEmpty()) "Playing the page to find its video… ${((now - start) / 1000)}s"
                    else "Found ${streams.size} stream${if (streams.size > 1) "s" else ""}…"
                )
            }
            scraped = evalJson(wv, SCRAPE_JS)
        } finally {
            runCatching { wv.stopLoading() }
            runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
            runCatching { wv.destroy() }
        }

        // What the page's HTML says (og:video, <video src>, JSON-LD) also counts.
        val cookieUa = mapOf("Referer" to pageUrl, "User-Agent" to ua)
        val iframes = mutableListOf<String>()
        var thumb: String? = null
        val lengths = HashMap<String, Double>()
        scraped?.let { o ->
            o.optJSONObject("og")?.let { og ->
                og.optString("video").takeIf { it.startsWith("http") }?.let { v ->
                    StreamRules.kindOf(v)?.let { k -> collector.add(Stream(v, k, cookieUa)) }
                }
                thumb = og.optString("image").takeIf { it.startsWith("http") }
                og.optString("title").takeIf { it.isNotBlank() && it != "null" }?.let { title = it }
            }
            o.optJSONArray("videos")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 20)) {
                    val v = arr.optJSONObject(i) ?: continue
                    val srcs = v.optJSONArray("src") ?: continue
                    // A <video> inside an advert container is the advert.
                    if (v.optBoolean("ad", false)) continue
                    val d = v.optDouble("d", 0.0).takeIf { !it.isNaN() && it > 0 } ?: 0.0
                    for (j in 0 until minOf(srcs.length(), 10)) {
                        val s = srcs.optString(j)
                        if (d > 0) lengths[s] = d
                        val k = StreamRules.kindOf(s) ?: if (s.startsWith("http") && !s.startsWith("blob")) Stream.Kind.FILE else null
                        if (k != null && !StreamRules.isAd(s)) collector.add(Stream(s, k, cookieUa, v.optInt("w"), v.optInt("h"), d))
                    }
                }
            }
            o.optJSONArray("ld")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 10)) {
                    val s = arr.optString(i)
                    StreamRules.kindOf(s)?.let { k -> collector.add(Stream(s, k, cookieUa)) }
                }
            }
            o.optJSONArray("iframes")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 10)) {
                    val s = arr.optString(i)
                    if (s.startsWith("http") && !StreamRules.isAd(s) && s !in iframes) iframes += s
                }
            }
            if (title == null) title = o.optString("title").takeIf { it.isNotBlank() }
        }
        // Cookies the page set (some video servers need them).
        val cm = CookieManager.getInstance()
        val withCookies = collector.snapshot().map { s ->
            val c = runCatching { cm.getCookie(s.url) }.getOrNull()
            val withLen = if (s.durationSec <= 0 && (lengths[s.url] ?: 0.0) > 0) s.copy(durationSec = lengths[s.url] ?: 0.0) else s
            if (!c.isNullOrBlank() && c.length <= 8192 && !s.headers.containsKey("Cookie")) withLen.copy(headers = withLen.headers + ("Cookie" to c)) else withLen
        }
        SniffResult(pageUrl, title, thumb, withCookies, iframes, collector.drmSeen)
    }

    private suspend fun evalJson(wv: WebView, js: String): JSONObject? = withTimeoutOrNull(4000) {
        suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(js) { raw ->
                val obj = runCatching {
                    val s = JSONTokener(raw).nextValue() as? String ?: raw
                    JSONObject(s)
                }.getOrNull()
                if (cont.isActive) cont.resume(obj)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Turning streams into qualities you can pick
// ---------------------------------------------------------------------------------------------

object StreamProbe {
    private const val MAX_TEXT = 3 * 1024 * 1024

    private class Variant(val url: String, val height: Int, val bandwidth: Long)

    private class Playlist(
        val master: Boolean,
        val variants: List<Variant>,
        val drm: Boolean,
        val live: Boolean,
        val durationSec: Double,
    )

    private fun client() = DownloadEngine.client().newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val b = Request.Builder().url(url).header("User-Agent", headers["User-Agent"] ?: HttpDownloader.UA)
        headers.forEach { (k, v) -> if (k != "User-Agent") b.header(k, v) }
        client().newCall(b.build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IOException("The video server refused access (HTTP ${r.code})")
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("Empty")
            val bytes = body.byteStream().use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (out.size() <= MAX_TEXT) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            if (bytes.size > MAX_TEXT) throw IOException("Manifest too large")
            return String(bytes, Charsets.UTF_8)
        }
    }

    private fun attr(line: String, key: String): String? =
        Regex("""(?:^|[,:])$key=("([^"]*)"|[^,]*)""").find(line)?.let { m -> m.groupValues[2].ifEmpty { m.groupValues[1] } }

    private fun isDrmKey(line: String): Boolean {
        val l = line.uppercase(Locale.ROOT)
        if (!l.startsWith("#EXT-X-KEY") && !l.startsWith("#EXT-X-SESSION-KEY")) return false
        val method = attr(line, "METHOD")?.uppercase(Locale.ROOT) ?: ""
        val format = (attr(line, "KEYFORMAT") ?: "").lowercase(Locale.ROOT)
        return method.startsWith("SAMPLE-AES") || format.contains("widevine") || format.contains("playready") ||
            format.contains("streamingkeydelivery") || format.startsWith("urn:uuid")
    }

    private fun parseHls(url: String, text: String): Playlist {
        if (!text.trimStart().startsWith("#EXTM3U")) throw IOException("Not an HLS playlist")
        val base = url.toHttpUrlOrNull()
        val lines = text.lines().map { it.trim() }
        val variants = mutableListOf<Variant>()
        var drm = false
        var duration = 0.0
        var pending: String? = null
        for (l in lines) {
            when {
                isDrmKey(l) -> drm = true
                l.startsWith("#EXT-X-STREAM-INF", true) -> pending = l
                l.startsWith("#EXTINF", true) -> duration += l.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                l.isNotEmpty() && !l.startsWith("#") && pending != null -> {
                    val res = attr(pending, "RESOLUTION")
                    val h = res?.substringAfter('x', "")?.toIntOrNull() ?: 0
                    val bw = attr(pending, "BANDWIDTH")?.toLongOrNull() ?: 0L
                    val abs = base?.resolve(l)?.toString() ?: l
                    variants += Variant(abs, h, bw)
                    pending = null
                }
            }
        }
        val live = variants.isEmpty() && !text.contains("#EXT-X-ENDLIST") && !text.contains("#EXT-X-PLAYLIST-TYPE:VOD", true)
        return Playlist(variants.isNotEmpty(), variants, drm, live, duration)
    }

    /** HLS: one option per resolution, with an estimated size. Throws for DRM / live. */
    private fun hlsOptions(s: Stream): Pair<List<MediaOption>, Set<String>> = hlsFound(s).let { it.options to it.variants }

    /** A stream turned into qualities, with its length (0 = unknown) so adverts can be told apart. */
    private class Found(val stream: Stream, val options: List<MediaOption>, val durationSec: Double, val variants: Set<String> = emptySet())

    private fun hlsFound(s: Stream): Found {
        val top = parseHls(s.url, fetchText(s.url, s.headers))
        var drm = top.drm
        var duration = top.durationSec
        var live = top.live
        if (top.master) {
            // Look inside the best variant for encryption and the video length.
            val best = top.variants.maxByOrNull { it.bandwidth } ?: top.variants.first()
            runCatching { parseHls(best.url, fetchText(best.url, s.headers)) }.getOrNull()?.let { v ->
                drm = drm || v.drm
                duration = v.durationSec
                live = v.live
            }
        }
        if (drm) throw ExtractException(DRM_MESSAGE)
        if (live) throw ExtractException(LIVE_MESSAGE)
        val variantUrls = top.variants.map { it.url }.toSet()
        val opts = if (top.master && top.variants.any { it.height > 0 }) {
            top.variants.filter { it.height > 0 }.groupBy { it.height }.map { (h, list) ->
                val bw = list.maxOf { it.bandwidth }
                MediaOption(
                    label = "${h}p", tag = qualityTag(h), spec = "MP4 · from the page's player (HLS)",
                    sizeBytes = if (duration > 0 && bw > 0) (bw / 8 * duration).toLong() else 0L,
                    selector = "bestvideo[height<=$h]+bestaudio/best[height<=$h]/best",
                    merge = true, streamUrl = s.url, headers = s.headers,
                )
            }.sortedByDescending { it.label.removeSuffix("p").toIntOrNull() ?: 0 }
        } else {
            val bw = top.variants.maxOfOrNull { it.bandwidth } ?: 0L
            listOf(
                MediaOption(
                    "Best", "HLS", "MP4 · from the page's player",
                    if (duration > 0 && bw > 0) (bw / 8 * duration).toLong() else 0L,
                    "bestvideo+bestaudio/best", merge = true, streamUrl = s.url, headers = s.headers,
                )
            )
        }
        return Found(s, opts, if (duration > 0) duration else s.durationSec, variantUrls)
    }

    private fun dashOptions(s: Stream): List<MediaOption> = dashFound(s).options

    private fun dashFound(s: Stream): Found {
        val text = fetchText(s.url, s.headers)
        if (!text.contains("<MPD", true)) throw IOException("Not a DASH manifest")
        if (text.contains("<ContentProtection", true)) throw ExtractException(DRM_MESSAGE)
        if (Regex("""type\s*=\s*"dynamic"""").containsMatchIn(text)) throw ExtractException(LIVE_MESSAGE)
        val info = VideoPick.dashInfo(text)
        val duration = if (info.durationSec > 0) info.durationSec else s.durationSec
        fun size(h: Int): Long {
            val bw = (info.video[h] ?: 0L) + info.audioBandwidth
            return if (duration > 0 && bw > 0) (bw / 8.0 * duration).toLong() else 0L
        }
        val heights = Regex("""<Representation[^>]*\sheight="(\d+)"""").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it > 0 }.distinct().sortedDescending().toList()
        if (heights.isEmpty()) return Found(
            s,
            listOf(MediaOption("Best", "DASH", "MP4 · from the page's player", 0L, "bestvideo+bestaudio/best", merge = true, streamUrl = s.url, headers = s.headers)),
            duration,
        )
        return Found(
            s,
            heights.take(8).map { h ->
                MediaOption(
                    "${h}p", qualityTag(h), "MP4 · from the page's player (DASH)", size(h),
                    "bestvideo[height<=$h]+bestaudio/best[height<=$h]/best", merge = true, streamUrl = s.url, headers = s.headers,
                )
            },
            duration,
        )
    }

    private suspend fun fileOption(s: Stream): MediaOption? = fileFound(s)?.options?.firstOrNull()

    private suspend fun fileFound(s: Stream): Found? {
        val p = HttpDownloader(DownloadEngine.client(), RateLimiter(0)).probe(s.url, s.headers, null)
        val mime = p.mime?.lowercase(Locale.ROOT) ?: ""
        if (mime.startsWith("text/") || mime.contains("html") || mime.contains("json") || mime.startsWith("image/")) return null
        // Tiny clips are adverts or previews, not the video.
        if (p.total in 1 until 300 * 1024) return null
        val ext = Storage.ext(p.name).ifBlank { Storage.ext(Uri.parse(s.url).path ?: "") }.ifBlank { "mp4" }
        // Length and resolution from the file's own header (MP4 / MOV), so adverts and qualities are told apart.
        val facts = if (p.ranged && (ext in mp4Like || mime.contains("mp4") || mime.contains("quicktime"))) {
            VideoPick.mp4Probe(client(), p.finalUrl, s.headers, p.total)
        } else null
        val height = if (s.height > 0) s.height else facts?.height ?: 0
        val duration = if (s.durationSec > 0) s.durationSec else facts?.durationSec ?: 0.0
        val label = if (height > 0) "${height}p" else ext.uppercase(Locale.ROOT)
        val option = MediaOption(
            label = label, tag = if (height > 0) qualityTag(height) else "File",
            spec = "${ext.uppercase(Locale.ROOT)} · direct file" + if (p.ranged) " · multi-connection, resumable" else "",
            sizeBytes = p.total.coerceAtLeast(0), selector = "best", directUrl = p.finalUrl, headers = s.headers,
        )
        return Found(s, listOf(option), duration)
    }

    private val mp4Like = setOf("mp4", "m4v", "mov", "3gp")

    private fun qualityTag(h: Int) = when {
        h >= 2160 -> "4K"
        h >= 1440 -> "2K"
        h >= 720 -> "HD"
        else -> "SD"
    }

    const val DRM_MESSAGE = "This video is protected with DRM (like Netflix, Prime Video or paid TV apps). " +
        "Protected videos can't be downloaded — by DDM or any legitimate app."
    const val LIVE_MESSAGE = "This is a live broadcast. DDM downloads videos, not live streams — try again when it's available as a recording."

    /** Builds the picker from sniffed streams. Throws [ExtractException] with a clear reason if nothing works. */
    suspend fun toMediaInfo(pageUrl: String, title: String?, thumb: String?, streams: List<Stream>, drmSeen: Boolean): MediaInfo =
        withContext(Dispatchers.IO) {
            fun rank(k: Stream.Kind) = when (k) { Stream.Kind.HLS -> 0; Stream.Kind.DASH -> 1; Stream.Kind.FILE -> 2 }
            val ranked = streams.filterNot { StreamRules.isAd(it.url) }.sortedBy { rank(it.kind) }.take(12)
            val failures = mutableListOf<String>()
            val found: List<Found> = coroutineScope {
                ranked.map { s ->
                    async {
                        try {
                            when (s.kind) {
                                Stream.Kind.HLS -> hlsFound(s)
                                Stream.Kind.DASH -> dashFound(s)
                                Stream.Kind.FILE -> fileFound(s)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            synchronized(failures) { failures += (e.message ?: "error") }
                            null
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            // A variant playlist of a master we already offer is the same video again.
            val variants = found.flatMap { it.variants }.toSet()
            val usable = found.filter { it.options.isNotEmpty() && !(it.stream.kind == Stream.Kind.HLS && it.stream.url in variants) }
            // Keep only the page's real video: the longest one and its other qualities (same length).
            // Adverts, previews and teasers have other lengths and are left out.
            val main = VideoPick.sameVideo(usable.map { VideoPick.Candidate(it, it.durationSec, rank(it.stream.kind)) }).map { it.item }
            val mainLength = main.maxOfOrNull { it.durationSec } ?: 0.0
            // One entry per quality: a direct file first (multi-connection, exact size), then HLS, then DASH.
            fun prefer(o: MediaOption, f: Found) = if (o.directUrl != null) 0 else 1 + rank(f.stream.kind)
            val unique = main.flatMap { f -> f.options.map { it to f } }
                .groupBy { it.first.label }
                .map { (_, list) -> list.minWith(compareBy<Pair<MediaOption, Found>>({ prefer(it.first, it.second) }, { -it.first.sizeBytes })).first }
                .sortedWith(
                    compareByDescending<MediaOption> { VideoPick.heightOf(it.label) }
                        .thenByDescending { it.sizeBytes }
                )
                .take(14)
            if (unique.isEmpty()) {
                val reason = failures.firstOrNull { it == DRM_MESSAGE || it == LIVE_MESSAGE }
                    ?: if (drmSeen) DRM_MESSAGE else failures.firstOrNull { it.contains("refused") }?.let { "The video server refused access ($it). The page may need a login." }
                    ?: "No downloadable video found on this page."
                throw ExtractException(reason, canTryAsFile = true)
            }
            val bestStream = unique.first()
            val audio = listOf(
                MediaOption(
                    "MP3", "320k", "Sound of the video, converted on your phone", 0L, "bestaudio/best",
                    convertTo = "mp3", streamUrl = bestStream.streamUrl ?: bestStream.directUrl, headers = bestStream.headers,
                )
            )
            MediaInfo(
                url = pageUrl,
                title = title?.trim()?.take(150)?.ifBlank { null } ?: Links.host(pageUrl).ifBlank { "Video" },
                thumbnail = thumb,
                durationSec = mainLength.toInt(),
                uploader = "Found on the page by DDM",
                withSound = unique,
                videoOnly = emptyList(),
                audioOnly = audio,
            )
        }
}

// ---------------------------------------------------------------------------------------------
// The whole chain
// ---------------------------------------------------------------------------------------------

/**
 * Paste any page link → a list of qualities to download.
 * 1. The video engine (yt-dlp: 1,800+ sites, plus its generic finder for <video>, og:video,
 *    JW Player, Brightcove, embedded HLS / DASH …).
 * 2. Streams already captured while you watched in DDM's browser.
 * 3. The hidden page player: opens the page, starts the video and records its streams.
 * 4. Video players embedded from other sites (iframes) through the video engine.
 */
object PageExtractor {
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    /** Its own scope, so a prefetch outlives the screen that started it. */
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Carries on looking after the picker gave up waiting, so the answer is ready in MediaEngine's
     * cache the next time the same link is shared. Nothing is shown when it finishes; it is only
     * groundwork, and a failure is ignored on purpose.
     */
    fun prefetch(ctx: Context, url: String, headers: Map<String, String> = emptyMap()) {
        prefetchScope.launch { runCatching { extract(ctx, url, headers) } }
    }

    fun setStatus(s: String?) {
        _status.value = s
    }

    private suspend fun engineReady(waitMs: Long): Boolean {
        if (MediaEngine.ready.value) return true
        withTimeoutOrNull(waitMs) { MediaEngine.ready.first { it } }
        return MediaEngine.ready.value
    }

    private fun hasFormats(i: MediaInfo) = i.withSound.isNotEmpty() || i.videoOnly.isNotEmpty() || i.audioOnly.isNotEmpty()

    private fun friendly(e: Throwable): String {
        val m = (e.message ?: "").lines().firstOrNull { it.contains("ERROR") } ?: e.message ?: ""
        return when {
            m.contains("Private", true) -> "This post is private."
            m.contains("login", true) || m.contains("sign in", true) || m.contains("cookies", true) ->
                "This content needs a login. Log in to the site in DDM's browser, play the video, then tap Grab media."
            m.contains("DRM", true) -> StreamProbe.DRM_MESSAGE
            m.contains("Unable to resolve host", true) || m.contains("Failed to resolve", true) -> "No internet connection."
            else -> ""
        }
    }

    suspend fun extract(
        ctx: Context,
        pageUrl: String,
        headers: Map<String, String> = emptyMap(),
        captured: List<Stream> = emptyList(),
        capturedDrm: Boolean = false,
        pageTitle: String? = null,
    ): MediaInfo {
        require(pageUrl.startsWith("http://", true) || pageUrl.startsWith("https://", true)) { "Not a web link" }
        val proxy = DownloadEngine.settingsNow.effectiveProxy
        var engineError: Throwable? = null
        val type = Links.classify(pageUrl)
        val siteFirst = type == Links.Type.YOUTUBE || type == Links.Type.SOCIAL || captured.isEmpty()
        try {
            // 2. Already captured in the browser (and not a site the video engine knows best).
            if (!siteFirst) {
                setStatus("Checking the video you were watching…")
                runCatching { return StreamProbe.toMediaInfo(pageUrl, pageTitle, null, captured, capturedDrm) }
            }
            // 1. Video engine.
            if (engineReady(60_000)) {
                setStatus("Asking the video engine…")
                try {
                    val info = MediaEngine.fetchInfo(pageUrl, proxy, headers)
                    if (hasFormats(info)) return info
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    engineError = e
                    val f = friendly(e)
                    if (f == "This post is private." || f == "No internet connection.") throw ExtractException(f)
                }
            }
            if (captured.isNotEmpty() && siteFirst) {
                setStatus("Checking the video you were watching…")
                runCatching { return StreamProbe.toMediaInfo(pageUrl, pageTitle, null, captured, capturedDrm) }
            }
            // 3. Hidden page player.
            setStatus("Opening the page to find its video…")
            val sniff = PageSniffer.sniff(ctx, pageUrl, headers)
            var lastError: Throwable? = null
            if (sniff.streams.isNotEmpty()) {
                setStatus("Checking qualities…")
                try {
                    return StreamProbe.toMediaInfo(pageUrl, sniff.title ?: pageTitle, sniff.thumbnail, sniff.streams, sniff.drmSeen)
                } catch (e: ExtractException) {
                    if (e.message == StreamProbe.DRM_MESSAGE || e.message == StreamProbe.LIVE_MESSAGE) throw e
                    lastError = e
                }
            }
            // 4. Embedded players from other sites.
            if (MediaEngine.ready.value) {
                for (frame in sniff.iframes.take(4)) {
                    setStatus("Checking the embedded player (${Links.host(frame)})…")
                    try {
                        val info = MediaEngine.fetchInfo(frame, proxy, mapOf("Referer" to pageUrl))
                        if (hasFormats(info)) return info.copy(url = frame, title = sniff.title ?: info.title)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }
            if (sniff.drmSeen) throw ExtractException(StreamProbe.DRM_MESSAGE)
            val hint = engineError?.let { friendly(it) }?.takeIf { it.isNotBlank() }
            throw ExtractException(
                hint ?: lastError?.message ?: (
                    "No downloadable video found on this page. If it plays only after a click or a login, open it in " +
                        "DDM's browser, play the video, then tap Grab media."
                    ),
                canTryAsFile = true,
            )
        } finally {
            setStatus(null)
        }
    }
}
