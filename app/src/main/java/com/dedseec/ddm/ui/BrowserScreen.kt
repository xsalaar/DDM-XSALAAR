package com.dedseec.ddm.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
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
import com.dedseec.ddm.ui.theme.TextMid
import java.net.URLEncoder

// The page the browser opens on, and where Home goes back to.
private const val HOME_URL = "https://dedseec.com"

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

/** Built-in browser. Every file download on a page is caught by DDM automatically. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(vm: AppViewModel) {
    var address by rememberSaveable { mutableStateOf(HOME_URL) }
    var current by rememberSaveable { mutableStateOf(HOME_URL) }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    val found by vm.browserStreams.count.collectAsState()
    val focus = LocalFocusManager.current

    BackHandler(enabled = canBack) { webView?.goBack() }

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
                onValueChange = { address = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = TextHi),
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    focus.clearFocus()
                    webView?.loadUrl(normalize(address))
                }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Lime, unfocusedBorderColor = Line,
                    focusedContainerColor = Card, unfocusedContainerColor = Card, cursorColor = Lime,
                ),
            )
            IconButton(onClick = { webView?.reload() }) { Icon(Icons.Rounded.Refresh, "Reload", tint = TextMid) }
            IconButton(onClick = { webView?.loadUrl(HOME_URL) }) { Icon(Icons.Rounded.Home, "Home page", tint = TextMid) }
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
                        val ua = settings.userAgentString
                        webViewClient = object : WebViewClient() {
                            // Watches (never changes) every request: video streams the page plays are remembered
                            // for Grab media, with their Referer and the browser's user agent.
                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                                val u = request?.url?.toString() ?: return null
                                vm.browserStreams.onRequest(u, request.requestHeaders, current, ua)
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
                                if (url != null) {
                                    if (url.substringBefore('#') != current.substringBefore('#')) vm.browserStreams.clear()
                                    current = url
                                    address = url
                                    pageTitle = null
                                }
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                if (url != null) {
                                    // Single-page sites change the address without reloading: start fresh for the new video.
                                    if (!isReload && url.substringBefore('#') != current.substringBefore('#')) vm.browserStreams.clear()
                                    current = url
                                    address = url
                                }
                                canBack = view?.canGoBack() == true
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
                        loadUrl(current)
                        webView = this
                    }
                },
            )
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
