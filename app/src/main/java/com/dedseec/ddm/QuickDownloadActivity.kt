package com.dedseec.ddm

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dedseec.ddm.engine.Links
import com.dedseec.ddm.engine.PopupRequest
import com.dedseec.ddm.ui.DownloadPopupCard
import com.dedseec.ddm.ui.theme.DdmTheme

/**
 * The IDM-style popup shown in the middle of the screen, over whatever app you're using.
 * Opens from Share › DDM, magnet / .torrent / file links ("Open with DDM"), the Quick Settings
 * tile, the notification shortcut and the floating bubble. Nothing downloads until you tap Download.
 * If the popup is turned off in Settings, links open in the full app like before.
 */
class QuickDownloadActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DdmApp
        val request = parse(intent)

        // .torrent files shared as content:// go straight to the app's torrent import.
        val torrentUri = torrentUri(intent)
        if (torrentUri != null || !app.settings.state.value.popupEnabled || request == null) {
            forwardToApp(intent, request?.text)
            finish()
            return
        }

        // A browser download caught by DDM: the popup is on screen, so its backup notification can go.
        com.dedseec.ddm.service.BrowserCatch.onPopupShown(this, intent)
        if (savedInstanceState == null) com.dedseec.ddm.service.Sounds.play(this, com.dedseec.ddm.service.Sounds.Event.POPUP)
        setContent {
            DdmTheme {
                val dismiss = remember { MutableInteractionSource() }
                Box(
                    Modifier.fillMaxSize().background(Color(0x99000000))
                        .clickable(interactionSource = dismiss, indication = null) { finish() }
                        .systemBarsPadding().imePadding().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
                        DownloadPopupCard(
                            request = request,
                            onDone = { msg ->
                                // v3.5: a download caught from a browser — DDM takes it over once its copy starts.
                                com.dedseec.ddm.service.BrowserCatch.onPopupDownload(intent)
                                Toast.makeText(this@QuickDownloadActivity, msg, Toast.LENGTH_SHORT).show()
                                finish()
                            },
                            onCancel = { finish() },
                            onOpenApp = {
                                forwardToApp(null, request.text)
                                finish()
                            },
                        )
                    }
                }
            }
        }
    }

    private fun parse(i: Intent?): PopupRequest? {
        if (i == null) return null
        val text = i.getStringExtra(MainActivity.EXTRA_LINK)
            ?: if (i.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT) else null
            ?: i.data?.takeIf { it.scheme == "http" || it.scheme == "https" || it.scheme == "magnet" }?.toString()
        if (text.isNullOrBlank() || Links.extractAll(text).isEmpty()) return null
        // Only text is taken from other apps; headers and names are never accepted from outside.
        return PopupRequest(text.take(20_000), mime = i.type)
    }

    private fun torrentUri(i: Intent?): Uri? {
        val d = i?.data ?: return null
        return if (i.action == Intent.ACTION_VIEW && d.scheme == "content") d else null
    }

    private fun forwardToApp(original: Intent?, text: String?) {
        val fwd = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        when {
            original != null && torrentUri(original) != null -> {
                fwd.action = Intent.ACTION_VIEW
                fwd.setDataAndType(original.data, original.type)
                fwd.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            text != null -> fwd.putExtra(MainActivity.EXTRA_LINK, text)
        }
        runCatching { startActivity(fwd) }
    }
}
