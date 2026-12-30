package com.dedseec.ddm.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.BarBg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Full details of one download, like IDM's properties window, with every action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsSheetHost(vm: AppViewModel, onTools: () -> Unit) {
    val id by vm.detailId.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val t = tasks.firstOrNull { it.id == id } ?: return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { vm.showDetails(null) }, sheetState = state, containerColor = BarBg) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            DetailsContent(t, vm, onTools)
        }
    }
}

private fun copy(ctx: Context, label: String, text: String) {
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsContent(t: DownloadTask, vm: AppViewModel, onTools: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var sums by remember(t.id) { mutableStateOf<Map<String, String>?>(null) }
    var hashing by remember { mutableStateOf(false) }
    var speeds by remember { mutableStateOf(vm.speedHistory(t.id)) }

    LaunchedEffect(t.id, t.state) {
        while (t.state == TaskState.RUNNING) {
            speeds = vm.speedHistory(t.id)
            delay(1000)
        }
    }

    val name = if (t.toVault) t.title else t.filePath?.substringAfterLast('/') ?: t.fileName ?: t.title
    var condDialog by remember { mutableStateOf(false) }
    var verifyDialog by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf(false) }
    var apkReport by remember(t.id) { mutableStateOf<com.dedseec.ddm.engine.ApkReport?>(null) }
    var apkError by remember(t.id) { mutableStateOf<String?>(null) }
    val remaining = (t.total - t.downloaded).coerceAtLeast(0)

    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        FileTypeIcon(t, size = 52)
        Spacer(Modifier.width(12.dp))
        Text(name, color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(4.dp))
    Text(stateLabel(t), color = if (t.state == TaskState.FAILED) Danger else Lime, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    if (t.state == TaskState.FAILED && t.error != null) Text(t.error, color = Danger, fontSize = 12.sp)

    if (t.state != TaskState.DONE) {
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { t.progress },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = Lime, trackColor = Line,
        )
    }

    // Parts map: each connection's piece of the file, like IDM's progress window.
    if (t.kind == TaskKind.HTTP && t.segments.size > 1 && t.total > 0 && t.state != TaskState.DONE) {
        Spacer(Modifier.height(10.dp))
        Text("PARTS · ${t.segments.size}", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(Line)) {
            val total = t.total.toFloat()
            t.segments.forEach { s ->
                val x = size.width * (s.start / total)
                val w = size.width * ((s.pos - s.start).coerceAtLeast(0) / total)
                drawRect(Lime, topLeft = Offset(x, 0f), size = Size(w, size.height))
                drawRect(BarBg, topLeft = Offset(x, 0f), size = Size(1.5f, size.height))
            }
        }
    }

    if (speeds.size > 2 && t.state == TaskState.RUNNING) {
        Spacer(Modifier.height(10.dp))
        Text("SPEED · LAST MINUTE", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(6.dp))
        val max = (speeds.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val bw = size.width / 60f
            speeds.forEachIndexed { i, v ->
                val h = size.height * (v / max)
                drawRect(Lime.copy(alpha = 0.85f), topLeft = Offset(i * bw, size.height - h), size = Size(bw * 0.7f, h))
            }
        }
    }

    Spacer(Modifier.height(14.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(14.dp)) {
        InfoRow("Size", if (t.total > 0) Storage.formatBytes(t.total) else "Unknown")
        InfoRow("Downloaded", Storage.formatBytes(t.downloaded) + if (t.total > 0) " (${(t.progress * 100).toInt()}%)" else "")
        if (t.total > 0 && t.state != TaskState.DONE) InfoRow("Remaining", Storage.formatBytes(remaining))
        if (t.state == TaskState.RUNNING) {
            InfoRow("Speed", Storage.formatSpeed(t.speed))
            InfoRow("Time left", Storage.formatEta(t.etaSec))
            InfoRow("Connections", t.connections.toString())
        }
        InfoRow("Type", typeLabel(t))
        InfoRow("Format", (t.formatLabel ?: Storage.ext(name).uppercase().ifBlank { "—" }) + (t.mime?.let { " · $it" } ?: ""))
        InfoRow("Category", if (t.kind == TaskKind.TORRENT) "Torrents" else Storage.categoryFor(name))
        if (t.kind == TaskKind.HTTP) InfoRow("Resume", if (t.resumable) "Supported" else if (t.total > 0) "Not supported by server" else "—")
        if (t.kind == TaskKind.TORRENT) InfoRow("Peers", "${t.seeds} seeds · ${t.peers} peers · ↑ ${Storage.formatSpeed(t.uploadSpeed)}")
        InfoRow(
            "Saved to",
            if (t.toVault) "Private vault (locked)"
            else Storage.displayPath(t.filePath ?: "Download/DDM/${if (t.kind == TaskKind.TORRENT) "Torrents" else Storage.categoryFor(name)}/"),
        )
        if (t.state != TaskState.DONE) InfoRow("Conditions", com.dedseec.ddm.engine.Conditions.describe(t))
        t.waitReason?.let { if (t.state == TaskState.QUEUED) InfoRow("Waiting", it) }
        if (t.boostConns > 0 || t.boostBytes > 0) InfoRow(
            "Booster",
            (if (t.boostConns > 0) "${t.boostConns} connection${if (t.boostConns > 1) "s" else ""} on mobile data · " else "") +
                Storage.formatBytes(t.boostBytes) + " over mobile data",
        )
        t.hashInfo?.let { InfoRow("Checksum", it) }
        t.scanInfo?.let { InfoRow("Scan", it) }
        t.metaInfo?.let { InfoRow("Metadata", it) }
        if (t.scheduled) InfoRow("Schedule", "Starts at ${com.dedseec.ddm.engine.Scheduler.format(vm.settings.value.scheduleStartMin)}")
        if (t.threads > 0) InfoRow("Connections set", t.threads.toString())
        InfoRow("Added", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t.createdAt)))
        if (t.finishedAt > 0) InfoRow("Finished", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t.finishedAt)))
        Spacer(Modifier.height(6.dp))
        Text("LINK", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(if (t.toVault) "Hidden for private downloads (Copy link still works)" else t.url, color = TextMid, fontFamily = Mono, fontSize = 11.sp, maxLines = 4)
    }

    sums?.let { map ->
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(14.dp)) {
            map.forEach { (algo, hex) ->
                Text(algo, color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(hex, color = TextHi, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            TextButton(onClick = { copy(ctx, "SHA-256", map["SHA-256"] ?: ""); vm.say("SHA-256 copied") }) {
                Text("Copy SHA-256", color = Lime)
            }
        }
    }

    Spacer(Modifier.height(14.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (t.state) {
            TaskState.RUNNING, TaskState.QUEUED, TaskState.FETCHING, TaskState.SEEDING ->
                Action("Stop") { vm.pause(t.id) }
            TaskState.PAUSED, TaskState.FAILED -> {
                Action(if (t.state == TaskState.FAILED) "Retry" else "Start", primary = true) { vm.resume(t.id) }
                if (t.kind == TaskKind.TORRENT) Action("Force start") { vm.forceStart(t.id) }
            }
            TaskState.DONE -> if (t.toVault) {
                Action("Open vault", primary = true) { ctx.startActivity(android.content.Intent(ctx, com.dedseec.ddm.VaultActivity::class.java)) }
            } else {
                Action("Open", primary = true) {
                    com.dedseec.ddm.ads.AdThen.run(ctx, com.dedseec.ddm.ads.Slot.OPEN_FILE) { Storage.open(ctx, t.filePath) }
                }
                Action("Share") { Storage.share(ctx, t.filePath) }
            }
        }
        if (t.kind == TaskKind.TORRENT && t.state == TaskState.RUNNING && !t.forceStart) {
            Action("Force start") { vm.forceStart(t.id) }
        }
        if (t.kind != TaskKind.TORRENT && t.state != TaskState.DONE) Action("Refresh link") { refresh = true }
        Action("Copy link") { copy(ctx, "Link", t.url); vm.say("Link copied") }
        if (t.state == TaskState.DONE && t.kind != TaskKind.TORRENT) {
            Action(if (hashing) "Checking…" else "Checksum") {
                val path = t.filePath
                if (!hashing && path != null) {
                    hashing = true
                    scope.launch {
                        sums = runCatching { vm.checksums(path) }.getOrNull()
                        hashing = false
                    }
                }
            }
            Action("Compress") { t.filePath?.let { vm.setToolPreset(it) }; onTools() }
        }
        // Built-in player: finished files, torrents in sequential mode, or stream the link while it downloads.
        val file = t.filePath?.let { java.io.File(it) }?.takeIf { it.isFile }
        val playable = file != null && (Storage.isVideo(file.name) || Storage.isAudio(file.name))
        if (playable && file != null) {
            Action(if (t.state == TaskState.DONE) "Play" else "Play now") {
                com.dedseec.ddm.ads.AdThen.run(ctx, com.dedseec.ddm.ads.Slot.PLAY_VIDEO) { ctx.startActivity(android.content.Intent(ctx, com.dedseec.ddm.PlayerActivity::class.java).putExtra(com.dedseec.ddm.PlayerActivity.EXTRA_PATH, file.absolutePath)) }
            }
        }
        val streamable = t.kind == TaskKind.HTTP && t.state != TaskState.DONE && !com.dedseec.ddm.engine.Mega.isLink(t.url) &&
            (t.mime?.startsWith("video/") == true || t.mime?.startsWith("audio/") == true || Storage.isVideo(name) || Storage.isAudio(name))
        if (streamable) {
            Action("Stream") {
                com.dedseec.ddm.ads.AdThen.run(ctx, com.dedseec.ddm.ads.Slot.PLAY_VIDEO) { ctx.startActivity(android.content.Intent(ctx, com.dedseec.ddm.PlayerActivity::class.java).putExtra(com.dedseec.ddm.PlayerActivity.EXTRA_TASK, t.id)) }
            }
        }
        if (t.state == TaskState.DONE && file != null) {
            Action("Move to vault") {
                vm.moveToVault(t.id)
                vm.showDetails(null)
            }
            if (playable) Action("MP3 / Trim / GIF") { vm.setToolPreset(file.absolutePath); onTools() }
        }
        if (t.state != TaskState.DONE && t.state != TaskState.SEEDING) {
            Action(if (t.scheduled) "Unschedule" else "Schedule") { vm.setScheduled(t.id, !t.scheduled) }
        }
        // ---- security (v3.2) ----
        if (t.state != TaskState.DONE && t.state != TaskState.SEEDING) Action("Conditions") { condDialog = true }
        if (t.url.startsWith("http", true)) Action("Check link") { linkDialog = true }
        val doneFile = t.filePath?.let { java.io.File(it) }?.takeIf { it.isFile && t.state == TaskState.DONE }
        if (doneFile != null) {
            Action("Verify checksum") { verifyDialog = true }
            Action("Scan file") {
                if (vm.settings.value.vtApiKey.isBlank()) {
                    vm.say("Add your free VirusTotal API key in Settings › Security first")
                } else vm.scanTask(t.id)
            }
            if (Storage.ext(doneFile.name) == "apk") Action("Inspect APK") {
                scope.launch {
                    apkError = null
                    runCatching { vm.inspectApk(doneFile) }.onSuccess { apkReport = it }.onFailure { apkError = it.message }
                }
            }
            if (com.dedseec.ddm.engine.MetaStrip.supports(doneFile.name)) Action("Remove metadata") { vm.stripTask(t.id) }
        }
        Action("Download again") { vm.restart(t.id) }
        Action("Remove", danger = true) { confirmRemove = true }
    }
    Spacer(Modifier.height(8.dp))

    apkReport?.let { r ->
        Spacer(Modifier.height(10.dp))
        ApkReportCard(r)
    }
    apkError?.let { Text(it, color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }

    if (condDialog) ConditionsDialog(t, onDismiss = { condDialog = false }) { spec ->
        condDialog = false
        vm.setConditions(t.id, spec)
    }
    if (verifyDialog) VerifyDialog(onDismiss = { verifyDialog = false }) { hash ->
        verifyDialog = false
        vm.verifyTask(t.id, hash)
    }
    if (linkDialog) LinkCheckDialog(vm, t.url, t.headers, onDismiss = { linkDialog = false })

    if (refresh) RefreshDialog(t, onDismiss = { refresh = false }) { url ->
        refresh = false
        vm.refreshLink(t.id, url)
    }
    if (confirmRemove) RemoveDialog(t, onDismiss = { confirmRemove = false }) { del ->
        confirmRemove = false
        vm.showDetails(null)
        vm.remove(t.id, del)
    }
}

private fun stateLabel(t: DownloadTask) = when (t.state) {
    TaskState.QUEUED -> t.waitReason ?: "Waiting in queue"
    TaskState.FETCHING -> "Connecting…"
    TaskState.RUNNING -> if (t.kind == TaskKind.TORRENT && t.forceStart) "Downloading (forced)" else "Downloading"
    TaskState.PAUSED -> "Stopped — can resume"
    TaskState.DONE -> "Finished"
    TaskState.SEEDING -> "Finished · seeding"
    TaskState.FAILED -> "Failed"
}

private fun typeLabel(t: DownloadTask) = when (t.kind) {
    TaskKind.MEDIA -> "Video / audio from a page"
    TaskKind.HTTP -> "File"
    TaskKind.TORRENT -> "Torrent"
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = TextLo, fontSize = 13.sp, modifier = Modifier.width(104.dp))
        Text(value, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Action(label: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
    if (primary) {
        androidx.compose.material3.Button(
            onClick = onClick, shape = RoundedCornerShape(12.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Lime, contentColor = BarBg),
        ) { Text(label, fontWeight = FontWeight.ExtraBold) }
    } else {
        OutlinedButton(onClick = onClick, shape = RoundedCornerShape(12.dp)) {
            Text(label, color = if (danger) Danger else TextHi)
        }
    }
}

@Composable
private fun RefreshDialog(t: DownloadTask, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Refresh link", color = TextHi) },
        text = {
            Column {
                Text(
                    "Links from many sites expire. Open the page again, copy the new download link and paste it here — " +
                        "DDM continues from ${(t.progress * 100).toInt()}% if it's the same file.",
                    color = TextLo, fontSize = 13.sp,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(), maxLines = 4,
                    placeholder = { Text("https://…", color = TextLo) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
                    ),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onOk(text) }, enabled = text.isNotBlank()) { Text("Continue", color = Lime) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConditionsDialog(t: DownloadTask, onDismiss: () -> Unit, onOk: (com.dedseec.ddm.engine.Conditions.Spec) -> Unit) {
    var wifi by remember { mutableStateOf(t.wifiOnly) }
    var charging by remember { mutableStateOf(t.chargingOnly) }
    var battery by remember { mutableStateOf(t.minBattery) }
    var cool by remember { mutableStateOf(t.coolDown) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Conditions", color = TextHi) },
        text = {
            Column {
                Text("The download waits until these are met, then continues by itself from where it stopped.", color = TextLo, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToggleChip("Wi-Fi only", wifi) { wifi = !wifi }
                    ToggleChip("Charging only", charging) { charging = !charging }
                    ToggleChip(if (battery > 0) "Battery ≥ $battery%" else "Battery guard", battery > 0) {
                        battery = when (battery) { 0 -> 20; 20 -> 30; 30 -> 50; else -> 0 }
                    }
                    ToggleChip("Cool down when hot", cool) { cool = !cool }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onOk(com.dedseec.ddm.engine.Conditions.Spec(wifi, charging, battery, cool)) }) { Text("Save", color = Lime) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@Composable
private fun VerifyDialog(onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val valid = com.dedseec.ddm.data.TaskStore.cleanHash(text) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Verify checksum", color = TextHi) },
        text = {
            Column {
                Text("Paste the SHA-256, SHA-512, SHA-1 or MD5 published by the website. DDM checks the file matches it exactly.", color = TextLo, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(160) }, modifier = Modifier.fillMaxWidth(), maxLines = 3,
                    isError = text.isNotBlank() && !valid,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
                    ),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onOk(text) }, enabled = valid) { Text("Verify", color = Lime) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@Composable
fun LinkCheckDialog(vm: AppViewModel, url: String, headers: Map<String, String>, onDismiss: () -> Unit) {
    var report by remember { mutableStateOf<com.dedseec.ddm.engine.LinkReport?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(url) {
        report = runCatching { vm.checkLink(url, headers) }.getOrNull()
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Link safety", color = TextHi) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { LinkSafetyCard(report, loading, startExpanded = true) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Lime) } },
    )
}
