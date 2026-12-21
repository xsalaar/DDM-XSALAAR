package com.dedseec.ddm

import android.app.Activity
import android.app.PictureInPictureParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.HttpDownloader
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.engine.Vault
import java.io.File

/**
 * Built-in video / audio player.
 * - Plays finished files, vault files, and torrents downloading in sequential mode (play while downloading).
 * - "Stream" plays a download's link directly, through DDM's proxy / Tor, while it downloads.
 * Not exported: only DDM can open it, and only with its own files or http(s) links of its own downloads.
 */
class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_PATH)
        val taskId = intent.getStringExtra(EXTRA_TASK)
        if (intent.getBooleanExtra(EXTRA_SECURE, false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val headers = mutableMapOf<String, String>()
        val uri: Uri? = when {
            path != null -> File(path).takeIf { it.isFile && (Storage.isOwned(this, it) || Vault.isInVault(this, it)) }?.let(Uri::fromFile)
            taskId != null -> DownloadEngine.find(taskId)?.let { t ->
                t.headers.forEach { (k, v) -> if (!k.equals("User-Agent", true)) headers[k] = v }
                headers["User-Agent"] = t.headers["User-Agent"] ?: HttpDownloader.UA
                Uri.parse(t.url).takeIf { it.scheme == "http" || it.scheme == "https" }
            }
            else -> null
        }
        if (uri == null) {
            Toast.makeText(this, "Can't play this", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val http = OkHttpDataSource.Factory(DownloadEngine.client()).setDefaultRequestProperties(headers)
        val dataSource = DefaultDataSource.Factory(this, http)
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSource))
            .build()
        player = exo
        val view = PlayerView(this).apply {
            this.player = exo
            keepScreenOn = true
            setBackgroundColor(0xFF000000.toInt())
        }
        setContentView(view)
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Toast.makeText(this@PlayerActivity, "Playback error: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
            }
        })
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        exo.playWhenReady = true
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= 26 && !intent.getBooleanExtra(EXTRA_SECURE, false) && player?.isPlaying == true) {
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode) player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_TASK = "task"
        const val EXTRA_SECURE = "secure"
    }
}
