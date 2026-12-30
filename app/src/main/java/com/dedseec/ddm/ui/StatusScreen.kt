package com.dedseec.ddm.ui

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.dedseec.ddm.engine.StatusItem
import com.dedseec.ddm.engine.StatusRepo
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Good
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import java.io.File

/** WhatsApp and WhatsApp Business status saver, with preview and a Saved tab. */
@Composable
fun StatusScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val app by vm.statusApp.collectAsState()
    val list by vm.statuses.collectAsState()
    val saved by vm.savedStatuses.collectAsState()
    val hasAccess by vm.statusAccess.collectAsState()
    val loading by vm.statusLoading.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) } // 0 recent, 1 saved
    var preview by remember { mutableStateOf<StatusItem?>(null) }
    var previewSaved by remember { mutableStateOf<File?>(null) }
    val columns = if (LocalConfiguration.current.screenWidthDp >= 600) 5 else 3

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setStatusFolder(uri)
    }

    LaunchedEffect(app) { vm.loadStatuses() }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Status saver", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Text("WhatsApp & WhatsApp Business", color = TextLo, fontSize = 12.sp)
                    }
                    IconButton(onClick = { vm.loadStatuses() }) { Icon(Icons.Rounded.Refresh, "Refresh", tint = TextMid) }
                }
                Spacer(Modifier.height(12.dp))
                ChipRow(StatusRepo.App.entries.map { a -> a.label + if (vm.isAppInstalled(a)) "" else " (not installed)" }, app.ordinal) {
                    vm.selectStatusApp(StatusRepo.App.entries[it])
                }
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Recent ${list.size}", "Saved ${saved.size}"), tab) { tab = it }
                Spacer(Modifier.height(4.dp))
            }
        }

        if (tab == 0 && !hasAccess) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                DCard(Modifier.padding(top = 8.dp)) {
                    Text("Allow access to ${app.label} statuses", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "1. Open ${app.label} and view a few statuses.\n" +
                            "2. Tap the button below. The folder picker opens at “.Statuses”.\n" +
                            "3. Tap “Use this folder”, then “Allow”. Don't change folders.",
                        color = TextLo, fontSize = 13.sp, lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { picker.launch(StatusRepo.initialUri(app)) },
                        modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
                    ) { Text("Allow access", fontWeight = FontWeight.ExtraBold) }
                    if (vm.isAppInstalled(app)) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { vm.openStatusApp() },
                            modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp),
                        ) { Text("Open ${app.label}", color = TextHi) }
                    }
                }
            }
        } else if (tab == 0) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = Lime, strokeWidth = 2.dp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { vm.forgetStatusFolder() }) { Text("Reset access", color = TextMid) }
                    if (list.isNotEmpty()) TextButton(onClick = { vm.saveAllStatuses() }) { Text("Save all", color = Lime, fontWeight = FontWeight.Bold) }
                }
            }
            if (list.isEmpty() && !loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DCard {
                        Text("No statuses yet", color = TextHi, fontWeight = FontWeight.Bold)
                        Text("Statuses disappear after 24 hours. View some in ${app.label}, then refresh.", color = TextLo, fontSize = 13.sp)
                    }
                }
            }
            items(list, key = { it.uri.toString() }) { s ->
                StatusTile(model = s.uri, isVideo = s.isVideo, saved = vm.isStatusSaved(s), onOpen = { preview = s }, onSave = { vm.saveStatus(s) })
            }
        } else {
            if (saved.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DCard { Text("Saved statuses appear here (Download/DDM/Statuses).", color = TextLo, fontSize = 13.sp) }
                }
            }
            items(saved, key = { it.absolutePath }) { f ->
                StatusTile(model = f, isVideo = Storage.isVideo(f.name), saved = true, onOpen = { previewSaved = f }, onSave = { Storage.share(ctx, f.absolutePath) })
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { com.dedseec.ddm.ads.AdSlot(com.dedseec.ddm.ads.Slot.FEED_MREC) }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(24.dp)) }
    }

    preview?.let { s ->
        PreviewDialog(s.uri, s.isVideo, saveLabel = "Save", onSave = { vm.saveStatus(s); preview = null }, onDismiss = { preview = null })
    }
    previewSaved?.let { f ->
        PreviewDialog(Uri.fromFile(f), Storage.isVideo(f.name), saveLabel = "Share", onSave = { Storage.share(ctx, f.absolutePath) }, onDismiss = { previewSaved = null })
    }
}

@Composable
private fun StatusTile(model: Any, isVideo: Boolean, saved: Boolean, onOpen: () -> Unit, onSave: () -> Unit) {
    Box(Modifier.aspectRatio(0.75f).clip(RoundedCornerShape(14.dp)).background(CardHi).clickable(onClick = onOpen)) {
        AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (isVideo) {
            Box(
                Modifier.align(Alignment.Center).size(34.dp).clip(CircleShape).background(Color(0x99000000)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, null, tint = Color.White) }
        }
        Box(
            Modifier.align(Alignment.BottomEnd).padding(6.dp).size(32.dp).clip(CircleShape)
                .background(if (saved) Color(0xCC0E1014) else Good).clickable(onClick = onSave),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (saved) Icons.Rounded.CheckCircle else Icons.Rounded.Download, if (saved) "Saved" else "Save", tint = if (saved) Lime else Bg, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun PreviewDialog(uri: Uri, isVideo: Boolean, saveLabel: String, onSave: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(20.dp)).background(Bg)) {
            Box(Modifier.fillMaxWidth().heightIn(max = 560.dp).aspectRatio(0.6f), contentAlignment = Alignment.Center) {
                if (isVideo) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { c ->
                            VideoView(c).apply {
                                setMediaController(MediaController(c).also { it.setAnchorView(this) })
                                setVideoURI(uri)
                                setOnPreparedListener { mp -> mp.isLooping = true; start() }
                            }
                        },
                        onRelease = { it.stopPlayback() },
                    )
                } else {
                    AsyncImage(model = uri, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) {
                    Text("Close", color = TextHi)
                }
                Button(
                    onClick = onSave, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
                ) { Text(saveLabel, fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
}
