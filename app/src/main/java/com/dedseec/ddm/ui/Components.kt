package com.dedseec.ddm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Amber
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Good
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.Orchid
import com.dedseec.ddm.ui.theme.Rose
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

val Mono = FontFamily.Monospace

@Composable
fun DCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    var m = modifier.fillMaxWidth().clip(shape).background(Card).border(1.dp, Line, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(14.dp), content = content)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text.uppercase(), color = TextLo, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp, modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
fun PageHeader(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextHi) }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = TextHi, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun Badge(icon: ImageVector, tint: Color, size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size / 2).dp)) }
}

fun taskIcon(t: DownloadTask): Pair<ImageVector, Color> {
    if (t.kind == TaskKind.TORRENT) return Icons.Rounded.Hub to Amber
    if (t.convertTo != null) return Icons.Rounded.MusicNote to Orchid
    val name = t.filePath ?: t.title
    return when {
        t.kind == TaskKind.MEDIA || Storage.isVideo(name) -> Icons.Rounded.Movie to Rose
        Storage.isAudio(name) -> Icons.Rounded.MusicNote to Orchid
        Storage.isImage(name) -> Icons.Rounded.Image to Good
        else -> Icons.Rounded.Description to Sky
    }
}

fun taskSubtitle(t: DownloadTask): String = when (t.state) {
    TaskState.QUEUED -> t.waitReason?.let { "$it · " + progressText(t) } ?: "Waiting in queue"
    TaskState.FETCHING -> if (t.kind == TaskKind.TORRENT) "Getting torrent details from peers…" else "Starting…"
    TaskState.PAUSED -> "Paused · " + progressText(t)
    TaskState.FAILED -> "Failed"
    TaskState.DONE -> listOfNotNull(
        if (t.toVault) "In vault" else if (t.kind == TaskKind.TORRENT) "Torrent" else Storage.categoryFor(t.filePath ?: t.title),
        t.formatLabel, if (t.total > 0) Storage.formatBytes(t.total) else null, "Done",
        when (t.hashVerified) { 1 -> "✓ verified"; -1 -> "⚠ checksum mismatch"; else -> null },
        if (t.scanLevel < 0) "⚠ flagged" else null,
    ).joinToString(" · ")
    TaskState.SEEDING -> "Seeding · ↑ ${Storage.formatSpeed(t.uploadSpeed)} · ${t.peers} peers"
    TaskState.RUNNING -> buildString {
        append("${(t.progress * 100).toInt()}% · ")
        append(Storage.formatSpeed(t.speed))
        append(" · ")
        append(progressText(t))
        if (t.etaSec > 0) append(" · ").append(Storage.formatEta(t.etaSec))
        if (t.kind == TaskKind.TORRENT) append(" · ${t.seeds}S/${t.peers}P")
        else if (t.connections > 1) append(" · ${t.connections}×")
    }
}

private fun progressText(t: DownloadTask): String =
    if (t.total > 0) "${Storage.formatBytes(t.downloaded)} / ${Storage.formatBytes(t.total)}"
    else "${(t.progress * 100).toInt()}%"

@Composable
fun TaskRow(t: DownloadTask, vm: AppViewModel, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    val open = onClick ?: { vm.showDetails(t.id) }
    DCard(onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FileTypeIcon(t)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t.title, color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    taskSubtitle(t),
                    color = if (t.state == TaskState.FAILED || t.hashVerified < 0 || t.scanLevel < 0) Danger else TextLo, fontSize = 11.sp,
                    fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when (t.state) {
                TaskState.RUNNING, TaskState.QUEUED, TaskState.FETCHING, TaskState.SEEDING ->
                    IconButton(onClick = { vm.pause(t.id) }) { Icon(Icons.Rounded.Pause, "Stop", tint = TextMid) }
                TaskState.PAUSED ->
                    IconButton(onClick = { vm.resume(t.id) }) { Icon(Icons.Rounded.PlayArrow, "Start", tint = Lime) }
                TaskState.FAILED ->
                    IconButton(onClick = { vm.resume(t.id) }) { Icon(Icons.Rounded.Refresh, "Retry", tint = Lime) }
                TaskState.DONE ->
                    IconButton(onClick = {
                        // Private downloads open only through the locked vault.
                        if (t.toVault) ctx.startActivity(android.content.Intent(ctx, com.dedseec.ddm.VaultActivity::class.java))
                        else com.dedseec.ddm.ads.AdThen.run(ctx, com.dedseec.ddm.ads.Slot.OPEN_FILE) {
                            Storage.open(ctx, t.filePath)
                        }
                    }) { Icon(Icons.Rounded.OpenInNew, "Open", tint = Lime) }
            }
            IconButton(onClick = { confirm = true }) {
                Icon(if (t.state == TaskState.DONE) Icons.Rounded.Delete else Icons.Rounded.Close, "Remove", tint = TextLo)
            }
        }
        if (t.state != TaskState.DONE && t.state != TaskState.SEEDING) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { t.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (t.state == TaskState.PAUSED) TextLo else Lime,
                trackColor = Line,
            )
        }
        if (t.state == TaskState.FAILED && t.error != null) {
            Spacer(Modifier.height(6.dp))
            Text(t.error, color = Danger, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    if (confirm) RemoveDialog(t, onDismiss = { confirm = false }) { deleteFile ->
        confirm = false
        vm.remove(t.id, deleteFile)
    }
}

@Composable
fun RemoveDialog(t: DownloadTask, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    var deleteFile by remember { mutableStateOf(t.state != TaskState.DONE) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Remove download?", color = TextHi) },
        text = {
            Column {
                Text(t.title, color = TextLo, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    Checkbox(
                        checked = deleteFile, onCheckedChange = { deleteFile = it },
                        colors = CheckboxDefaults.colors(checkedColor = Lime, checkmarkColor = Color.Black),
                    )
                    Text("Also delete the file", color = TextHi)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(deleteFile) }) { Text("Remove", color = Danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChipRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) Lime else Color.Transparent)
                    .border(1.dp, if (on) Lime else LineHi, RoundedCornerShape(10.dp))
                    .clickable { onSelect(i) }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text(label, color = if (on) Color.Black else TextMid, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun Stepper(label: String, sub: String, value: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = TextLo, fontSize = 11.sp, lineHeight = 15.sp)
        }
        StepButton("−", "Decrease", onMinus)
        Text(
            value.toString(), color = Lime, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 17.sp,
            modifier = Modifier.width(48.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        StepButton("+", "Increase", onPlus)
    }
}

@Composable
private fun StepButton(symbol: String, desc: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0E1014))
            .border(1.dp, LineHi, RoundedCornerShape(12.dp)).clickable(onClickLabel = desc, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(symbol, color = TextHi, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF1F232B)))
}
