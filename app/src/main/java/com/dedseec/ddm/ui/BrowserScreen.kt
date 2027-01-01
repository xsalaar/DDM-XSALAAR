package com.dedseec.ddm.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import java.net.URLEncoder

// The browser opens on an empty page (no default site), and Home goes back to it.
private const val BLANK_URL = "about:blank"

/** What the address bar shows for a URL: nothing for the empty page. */
private fun shown(url: String?): String = if (url.isNullOrBlank() || url == BLANK_URL) "" else url

// Typed text that isn't an address is still searched, and that stays with a search engine rather
// than the home page.
private const val SEARCH_URL = "https://duckduckgo.com/?q="

private fun normalize(input: String): String {
    val t = input.trim()
    return when {
        t.startsWith("http://") || t.startsWith("https://") -> t
        t.contains('.') && !t.contains(' ') -> "https://$t"
        else -> SEARCH_URL + URLEncoder.encode(t, "UTF-8")
    }
}

/** True when there is a real page behind this one (the empty start page doesn't count). */
private fun canGoBackToPage(view: WebView?): Boolean {
    if (view == null || !view.canGoBack()) return false
    val list = view.copyBackForwardList()
    val prev = list.getItemAtIndex(list.currentIndex - 1) ?: return false
    return shown(prev.url).isNotEmpty()
}

/** Built-in browser. Every file download on a page is caught by DDM automatically. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(vm: AppViewModel) {
    // The page the browser is on; empty until the user opens something.
    var current by rememberSaveable { mutableStateOf("") }
    // TextFieldValue (not a plain String) so the whole address can be selected when it is tapped.
    var address by remember { mutableStateOf(TextFieldValue(shown(current))) }
    var addressFocused by remember { mutableStateOf(false) }
    // Set when the field gains focus: the tap that focused it also moves the cursor, so the next
    // selection-only change is turned into "select everything" instead.
    var selectAllPending by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    val found by vm.browserStreams.count.collectAsState()
    val focus = LocalFocusManager.current
    // Desktop site: starts on when a computer's user agent is picked in Settings.
    var desktop by rememberSaveable {
        mutableStateOf(isDesktopUserAgent(com.dedseec.ddm.engine.DownloadEngine.settingsNow.effectiveUserAgent))
    }
    var desktopMode by remember { mutableStateOf<DesktopMode?>(null) }
    // Read from the WebView's network thread, which may not touch view.settings.
    val activeUa = remember { java.util.concurrent.atomic.AtomicReference("") }

    BackHandler(enabled = canBack) { webView?.goBack() }

    /** Puts a page's address in the bar, unless the user is busy typing there. */
    fun showAddress(url: String?) {
        if (addressFocused) return
        val t = shown(url)
        address = TextFieldValue(t, TextRange(t.length))
    }

    // Nothing open yet: put the cursor in the address bar so the user can type straight away.
    LaunchedEffect(Unit) {
        if (current.isBlank()) runCatching { addressFocus.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
            webView = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { webView?.goBack() }, enabled = canBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = if (canBack) TextHi else LineHi)
            }
            OutlinedTextField(
                value = address,
                onValueChange = { v ->
                    address = if (selectAllPending && v.text == address.text) {
                        // The tap that focused the field: select the whole address so typing replaces it.
                        selectAllPending = false
                        v.copy(selection = TextRange(0, v.text.length))
                    } else {
                        if (v.text != address.text) selectAllPending = false
                        v
                    }
                },
                singleLine = true,
                placeholder = { Text("Search or type an address", color = TextLo, fontSize = 14.sp) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(addressFocus)
                    .onFocusChanged { f ->
                        if (f.isFocused && !addressFocused) {
                            selectAllPending = true
                            address = address.copy(selection = TextRange(0, address.text.length))
                        }
                        if (!f.isFocused && addressFocused) {
                            selectAllPending = false
                            // Leaving the field without going anywhere: show the real address again.
                            val t = shown(current)
                            address = TextFieldValue(t, TextRange(t.length))
                        }
                        addressFocused = f.isFocused
                    },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = TextHi),
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    val typed = address.text
                    if (typed.isBlank()) return@KeyboardActions
                    val target = normalize(typed)
                    current = target
                    focus.clearFocus()
                    webView?.loadUrl(target)
                }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Lime, unfocusedBorderColor = Line,
                    focusedContainerColor = Card, unfocusedContainerColor = Card, cursorColor = Lime,
                ),
            )
            IconButton(onClick = { webView?.reload() }) { Icon(Icons.Rounded.Refresh, "Reload", tint = TextMid) }
            IconButton(onClick = {
                val mode = desktopMode ?: return@IconButton
                desktop = !desktop
                activeUa.set(mode.apply(desktop, com.dedseec.ddm.engine.DownloadEngine.settingsNow.effectiveUserAgent))
                // An "m." address stays the phone site whatever the browser says it is.
                if (desktop && current.contains("://m.")) {
                    webView?.loadUrl(current.replaceFirst("://m.", "://www."))
                } else {
                    webView?.reload()
                }
            }) {
                Icon(Icons.Rounded.DesktopWindows, if (desktop) "Desktop site on" else "Desktop site off", tint = if (desktop) Lime else TextMid)
            }
            IconButton(onClick = {
                // Home = the empty page: nothing loaded, address cleared, ready to type.
                webView?.stopLoading()
                webView?.loadUrl(BLANK_URL)
                webView?.clearHistory()
                vm.browserStreams.clear()
                current = ""
                pageTitle = null
                canBack = false
                address = TextFieldValue("")
                runCatching { addressFocus.requestFocus() }
            }) { Icon(Icons.Rounded.Home, "Home page", tint = TextMid) }
        }
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f }, modifier = Modifier.fillMaxSize(), color = Lime, trackColor = Bg,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.mediaPlaybackRequiresUserGesture = true
                        // Security: web pages can't read files on the phone.
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        // Settings > User agent (Automatic keeps the phone's own browser identity),
                        // switched to a computer's identity and layout while Desktop site is on.
                        val mode = DesktopMode(this)
                        activeUa.set(mode.apply(desktop, com.dedseec.ddm.engine.DownloadEngine.settingsNow.effectiveUserAgent))
                        desktopMode = mode
                        webViewClient = object : WebViewClient() {
                            // Watches (never changes) every request: video streams the page plays are remembered
                            // for Grab media, with their Referer and the browser's user agent.
                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                                val u = request?.url?.toString() ?: return null
                                vm.browserStreams.onRequest(u, request.requestHeaders, current, activeUa.get())
                                return null
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url?.toString() ?: return false
                                if (u.startsWith("magnet:")) {
                                    vm.analyze(u)
                                    return true
                                }
                                return !(u.startsWith("http://") || u.startsWith("https://"))
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (url != null && url != BLANK_URL) {
                                    if (url.substringBefore('#') != current.substringBefore('#')) vm.browserStreams.clear()
                                    current = url
                                    showAddress(url)
                                    pageTitle = null
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                mode.onPageFinished()
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                if (url != null && url != BLANK_URL) {
                                    // Single-page sites change the address without reloading: start fresh for the new video.
                                    if (!isReload && url.substringBefore('#') != current.substringBefore('#')) vm.browserStreams.clear()
                                    current = url
                                    showAddress(url)
                                }
                                canBack = canGoBackToPage(view)
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                pageTitle = title
                            }
                        }
                        setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                            vm.addBrowserDownload(url, userAgent, contentDisposition, mimetype, current)
                        }
                        // Empty start: no default site. A page the user had open (after rotation) is restored.
                        loadUrl(current.ifBlank { BLANK_URL })
                        webView = this
                    }
                },
            )
            if (current.isBlank()) {
                // Covers the empty WebView so the start page matches the app instead of a white sheet.
                Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Type an address or search above", color = TextMid, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("Downloads on any page are caught by DDM", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            ExtendedFloatingActionButton(
                onClick = { vm.grabFromBrowser(current, pageTitle, webView?.settings?.userAgentString) },
                containerColor = Lime,
                contentColor = Bg,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                icon = { Icon(Icons.Rounded.Download, null) },
                text = { Text(if (found > 0) "Grab media · $found found" else "Grab media", fontWeight = FontWeight.ExtraBold) },
            )
        }
    }
}
