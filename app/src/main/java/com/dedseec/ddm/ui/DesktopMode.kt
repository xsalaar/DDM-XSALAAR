package com.dedseec.ddm.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Width the page is laid out at in desktop mode, in CSS pixels. */
private const val DESKTOP_WIDTH = 1280

/** True for a user agent that belongs to a computer rather than a phone. */
fun isDesktopUserAgent(ua: String?): Boolean =
    ua != null && !ua.contains("Mobile") && !ua.contains("Android") &&
        (ua.contains("Windows") || ua.contains("Macintosh") || ua.contains("X11"))

// Pages obey their own viewport tag, so rewrite it as the page is parsed and when it changes.
private val DESKTOP_JS = """
(function(){
  if (window !== window.top || window.__ddmDesktop) return;
  window.__ddmDesktop = true;
  var want = 'width=$DESKTOP_WIDTH';
  function fix(){
    var metas = document.querySelectorAll('meta[name="viewport" i]');
    if (!metas.length && document.head) {
      var m = document.createElement('meta');
      m.name = 'viewport';
      m.content = want;
      document.head.appendChild(m);
      return;
    }
    for (var i = 0; i < metas.length; i++) {
      if (metas[i].getAttribute('content') !== want) metas[i].setAttribute('content', want);
    }
  }
  new MutationObserver(fix).observe(document, {childList: true, subtree: true, attributes: true, attributeFilter: ['content', 'name']});
  document.addEventListener('DOMContentLoaded', fix);
  fix();
})();
""".trimIndent()

/** Switches one WebView between the phone view and the full desktop site. */
@SuppressLint("RequiresFeature")
class DesktopMode(private val view: WebView) {
    // Read before anything overrides them, so the phone view can be restored.
    private val phoneUa: String = view.settings.userAgentString
    private val phoneMetadata: UserAgentMetadata? =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            WebSettingsCompat.getUserAgentMetadata(view.settings)
        } else null
    private var script: ScriptHandler? = null

    var enabled = false
        private set

    /** Applies the mode and returns the user agent in use. */
    fun apply(desktop: Boolean, chosenUa: String?): String {
        enabled = desktop
        val chrome = Regex("Chrome/(\\d+)").find(phoneUa)?.groupValues?.get(1) ?: "131"
        val ua = if (desktop) {
            chosenUa?.takeIf { isDesktopUserAgent(it) }
                ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome.0.0.0 Safari/537.36"
        } else {
            chosenUa?.takeIf { !isDesktopUserAgent(it) } ?: phoneUa
        }
        view.settings.userAgentString = ua

        // Client hints must agree, or sites still serve the phone page.
        phoneMetadata?.let { phone ->
            val metadata = if (desktop) {
                UserAgentMetadata.Builder(phone)
                    .setMobile(false).setPlatform("Windows").setPlatformVersion("10.0.0")
                    .setModel("").setArchitecture("x86").setBitness(64)
                    .build()
            } else phone
            WebSettingsCompat.setUserAgentMetadata(view.settings, metadata)
        }

        script?.remove()
        script = null
        if (desktop && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            script = WebViewCompat.addDocumentStartJavaScript(view, DESKTOP_JS, setOf("*"))
        }
        return ua
    }

    /** Fallback for old WebViews that can't run a script before the page does. */
    fun onPageFinished() {
        if (enabled && script == null) view.evaluateJavascript(DESKTOP_JS, null)
    }
}
