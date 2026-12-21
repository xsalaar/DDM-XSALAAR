package com.dedseec.ddm

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.AppViewModel
import com.dedseec.ddm.ui.DdmRoot
import com.dedseec.ddm.ui.SplashIntro
import com.dedseec.ddm.ui.theme.DdmTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val firstLaunch = savedInstanceState == null
        setContent {
            DdmTheme {
                var showIntro by rememberSaveable { mutableStateOf(firstLaunch) }
                if (showIntro) SplashIntro(onDone = { showIntro = false })
                else DdmRoot(vm)
            }
        }
        if (firstLaunch) handleIntent(intent)

        // Ads stay switched off until this answers. Where consent isn't required by law it settles
        // silently and ads begin; in the EU, the UK and some US states a form appears first.
        com.dedseec.ddm.ads.AdConsent.resolve(this)

        // A new release on GitHub: offer it, and with the user's say-so download and install it.
        com.dedseec.ddm.engine.AppUpdater.checkOnStart(this)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (Build.VERSION.SDK_INT == 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            askPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        i.getStringExtra(EXTRA_TASK)?.let { id ->
            val task = DownloadEngine.find(id)
            when (i.action) {
                ACTION_OPEN_FILE -> if (task?.toVault == true) startActivity(Intent(this, VaultActivity::class.java)) else Storage.open(this, task?.filePath)
                ACTION_SHARE_FILE -> if (task?.toVault != true) Storage.share(this, task?.filePath)
                else -> if (task != null) vm.showDetails(id)
            }
            return
        }
        i.getStringExtra(EXTRA_LINK)?.let {
            vm.handleIncoming(it)
            return
        }
        when (i.action) {
            Intent.ACTION_SEND -> vm.handleIncoming(i.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> {
                val data = i.data ?: return
                when (data.scheme) {
                    "content" -> vm.addTorrentUri(data)
                    "magnet", "http", "https" -> vm.handleIncoming(data.toString())
                    else -> Unit // file:// and other schemes are ignored for safety
                }
            }
        }
    }

    /** Auto-detect: Android 10+ only allows reading the clipboard while DDM has focus. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !vm.settings.value.clipboardOnOpen) return
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip ?: return
        if (clip.itemCount == 0) return
        vm.onClipboard(clip.getItemAt(0).coerceToText(this)?.toString())
    }

    companion object {
        const val EXTRA_LINK = "com.dedseec.ddm.LINK"
        const val EXTRA_TASK = "com.dedseec.ddm.TASK"
        const val ACTION_SHOW_TASK = "com.dedseec.ddm.SHOW_TASK"
        const val ACTION_OPEN_FILE = "com.dedseec.ddm.OPEN_FILE"
        const val ACTION_SHARE_FILE = "com.dedseec.ddm.SHARE_FILE"
    }
}
