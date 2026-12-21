package com.dedseec.ddm

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import com.dedseec.ddm.engine.Links

/**
 * Invisible screen used by the Quick Settings tile, the notification shortcut and the bubble.
 * Android 10+ only lets an app read the clipboard while it has focus, so this grabs focus
 * for a moment, reads the link and hands it to DDM.
 */
class ClipboardGrabActivity : Activity() {
    private var handled = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() else null
        val url = Links.extract(text)
        if (url == null) {
            Toast.makeText(this, "No link found in clipboard", Toast.LENGTH_SHORT).show()
        } else {
            // The IDM-style popup opens over the current app; if it's turned off, the full app opens.
            val popup = (application as? DdmApp)?.settings?.state?.value?.popupEnabled == true
            val target = if (popup) QuickDownloadActivity::class.java else MainActivity::class.java
            startActivity(
                Intent(this, target)
                    .putExtra(MainActivity.EXTRA_LINK, Links.extractAll(text).joinToString("\n").ifBlank { url })
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        finish()
    }
}
