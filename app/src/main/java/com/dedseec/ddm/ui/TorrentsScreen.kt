package com.dedseec.ddm.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import androidx.compose.foundation.lazy.itemsIndexed

@Composable
fun TorrentsScreen(vm: AppViewModel) {
    val tasks by vm.tasks.collectAsState()
    val torrents = tasks.filter { it.kind == TaskKind.TORRENT }.sortedByDescending { it.createdAt }
    var askMagnet by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.addTorrentUri(uri)
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("Torrents", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 16.dp))
            Text("Magnet links and .torrent files", color = TextLo, fontSize = 12.sp)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { askMagnet = true }, modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
                ) {
                    Icon(Icons.Rounded.Link, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add magnet", fontWeight = FontWeight.ExtraBold)
                }
                OutlinedButton(
                    onClick = { pick.launch("*/*") }, modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.FileOpen, null, tint = TextHi, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open .torrent", color = TextHi, fontWeight = FontWeight.Bold)
                }
            }
            SectionTitle("Your torrents · ${torrents.size}")
        }
        if (torrents.isEmpty()) {
            item {
                DCard {
                    Text("No torrents yet", color = TextHi, fontWeight = FontWeight.Bold)
                    Text(
                        "Tap a magnet link in your browser, share a .torrent file to DDM, or add one above.",
                        color = TextLo, fontSize = 13.sp, lineHeight = 18.sp,
                    )
                }
            }
        }
        itemsIndexed(torrents, key = { _, t -> t.id }) { index, t ->
            Box(Modifier.padding(bottom = 10.dp)) { TaskRow(t, vm, onClick = { detailId = t.id }) }
            if (com.dedseec.ddm.ads.nativeAdAt(index, torrents.size)) com.dedseec.ddm.ads.AdSlot(com.dedseec.ddm.ads.Slot.TORRENTS_NATIVE)
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (askMagnet) MagnetDialog(onDismiss = { askMagnet = false }) { text ->
        askMagnet = false
        vm.analyze(text)
    }

    val detail = torrents.firstOrNull { it.id == detailId }
    if (detail != null) TorrentDetail(detail, vm, onDismiss = { detailId = null })
}

@Composable
private fun MagnetDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Add magnet link", color = TextHi) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, placeholder = { Text("magnet:?xt=urn:btih:…", color = TextLo) },
                modifier = Modifier.fillMaxWidth(), maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                    focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { onAdd(text) }, enabled = text.isNotBlank()) { Text("Add", color = Lime, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@Composable
private fun TorrentDetail(t: DownloadTask, vm: AppViewModel, onDismiss: () -> Unit) {
    var files by remember(t.id, t.state) { mutableStateOf(vm.torrentFiles(t.id)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text(t.title, color = TextHi, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 18.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "${(t.progress * 100).toInt()}%", color = TextHi, fontFamily = Mono, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                )
                Text(
                    "${Storage.formatBytes(t.downloaded)} of ${Storage.formatBytes(t.total)}",
                    color = TextLo, fontFamily = Mono, fontSize = 12.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Stat("Down", Storage.formatSpeed(t.speed), Lime, Modifier.weight(1f))
                    Stat("Up", Storage.formatSpeed(t.uploadSpeed), Sky, Modifier.weight(1f))
                    Stat("ETA", Storage.formatEta(t.etaSec), TextHi, Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Stat("Seeds", t.seeds.toString(), TextHi, Modifier.weight(1f))
                    Stat("Peers", t.peers.toString(), TextHi, Modifier.weight(1f))
                    Stat("State", (if (t.forceStart && t.state == TaskState.RUNNING) "Forced" else t.state.name.lowercase().replaceFirstChar { it.uppercase() }), TextHi, Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sequential download", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Play videos while they download", color = TextLo, fontSize = 11.sp)
                    }
                    Switch(
                        checked = t.sequential, onCheckedChange = { vm.setSequential(t.id, it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Lime, checkedThumbColor = Bg),
                    )
                }
                if (files.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("FILES", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        files.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = f.wanted,
                                    onCheckedChange = { on ->
                                        vm.setTorrentFileWanted(t.id, f.index, on)
                                        files = files.map { if (it.index == f.index) it.copy(wanted = on) else it }
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = Lime, checkmarkColor = Color.Black),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(f.name, color = if (f.wanted) TextHi else TextLo, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Storage.formatBytes(f.size), color = TextLo, fontFamily = Mono, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                } else if (t.state != TaskState.RUNNING && t.state != TaskState.SEEDING) {
                    Spacer(Modifier.height(10.dp))
                    Text("Resume the torrent to choose which files to download.", color = TextLo, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Row {
                when (t.state) {
                    TaskState.RUNNING, TaskState.QUEUED, TaskState.FETCHING, TaskState.SEEDING -> {
                        if (t.state == TaskState.RUNNING && !t.forceStart) {
                            TextButton(onClick = { vm.forceStart(t.id) }) { Text("Force start", color = TextHi) }
                        }
                        TextButton(onClick = { vm.pause(t.id) }) { Text("Stop", color = Lime, fontWeight = FontWeight.Bold) }
                    }
                    TaskState.PAUSED, TaskState.FAILED -> {
                        TextButton(onClick = { vm.forceStart(t.id) }) { Text("Force start", color = TextHi) }
                        TextButton(onClick = { vm.resume(t.id) }) { Text("Start", color = Lime, fontWeight = FontWeight.Bold) }
                    }
                    TaskState.DONE -> TextButton(onClick = { vm.showDetails(t.id); onDismiss() }) {
                        Text("Details", color = Lime, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close", color = TextMid) } },
    )
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(CardHi).padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label, color = TextLo, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = color, fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

