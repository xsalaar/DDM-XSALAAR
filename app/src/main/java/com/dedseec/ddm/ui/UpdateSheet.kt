package com.dedseec.ddm.ui

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.engine.AppUpdater
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import kotlinx.coroutines.launch

/**
 * "A new version is out" - shown once a release newer than this build appears on GitHub.
 *
 * Nothing downloads until Update is tapped, and Android still shows its own install confirmation
 * afterwards. Not now leaves it for next time; Skip means this particular version is never offered
 * again, which matters for anyone who doesn't want a change they have already decided against.
 */
@Composable
fun UpdateSheet() {
    val release by AppUpdater.available.collectAsState()
    val progress by AppUpdater.progress.collectAsState()
    val status by AppUpdater.status.collectAsState()
    val ctx = LocalContext.current
    val activity = ctx as? Activity ?: return
    val r = release ?: return
    val scope = rememberCoroutineScope()
    var busy = progress >= 0f

    AlertDialog(
        onDismissRequest = { if (!busy) AppUpdater.available.value = null },
        title = { Text("DDM ${r.version} is available", color = TextHi) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).heightIn(max = 360.dp)) {
                if (r.sizeBytes > 0) {
                    Text(Storage.formatBytes(r.sizeBytes), color = TextLo, fontSize = 12.sp)
                }
                if (r.notes.isNotBlank()) {
                    Text(
                        r.notes.take(1200),
                        color = TextMid,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (busy) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                        color = Lime,
                    )
                }
                if (status.isNotBlank()) {
                    Text(status, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    // Android needs to be told once that DDM may install things.
                    if (!AppUpdater.canInstall(activity)) {
                        runCatching { activity.startActivity(AppUpdater.installPermissionIntent(activity)) }
                        return@TextButton
                    }
                    scope.launch {
                        val error = AppUpdater.downloadAndInstall(activity, r)
                        if (error != null) AppUpdater.status.value = error
                    }
                },
            ) { Text(if (busy) "Downloading…" else "Update", color = Lime) }
        },
        dismissButton = {
            if (!busy) {
                TextButton(onClick = { AppUpdater.skip(ctx, r.version) }) {
                    Text("Skip this one", color = TextLo)
                }
                TextButton(onClick = { AppUpdater.available.value = null }) {
                    Text("Not now", color = TextMid)
                }
            }
        },
    )
}
