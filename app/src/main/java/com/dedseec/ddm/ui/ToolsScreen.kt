package com.dedseec.ddm.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Movie
import com.dedseec.ddm.ui.theme.Good
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.engine.ArchiveFormat
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.engine.ToolInput
import com.dedseec.ddm.engine.ToolState
import com.dedseec.ddm.engine.VideoPreset
import com.dedseec.ddm.ui.theme.Amber
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.Rose
import com.dedseec.ddm.ui.theme.Orchid
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

/** Compress videos, pack files into ZIP / 7z, extract archives. */
@Composable
fun ToolsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val jobs by vm.toolJobs.collectAsState()
    var videoInput by remember { mutableStateOf<ToolInput?>(null) }
    var archiveInputs by remember { mutableStateOf<List<ToolInput>>(emptyList()) }
    var extractInput by remember { mutableStateOf<ToolInput?>(null) }
    var convertInput by remember { mutableStateOf<ToolInput?>(null) }
    var imageInputs by remember { mutableStateOf<List<ToolInput>>(emptyList()) }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) imageInputs = uris.map { vm.toolInputFromUri(it) }
    }
    var presetInput by remember { mutableStateOf<ToolInput?>(null) }
    val preset by vm.toolPreset.collectAsState()
    LaunchedEffect(preset) {
        preset?.let { path ->
            presetInput = vm.toolInputFromPath(path)
            vm.setToolPreset(null)
        }
    }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) convertInput = vm.toolInputFromUri(uri)
    }

    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) videoInput = vm.toolInputFromUri(uri)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) archiveInputs = uris.map { vm.toolInputFromUri(it) }
    }
    val pickArchive = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) extractInput = vm.toolInputFromUri(uri)
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Tools", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            ToolCard(
                Icons.Rounded.Movie, Rose, "Compress video",
                "Make videos much smaller with your phone's hardware encoder (H.265). Pick a preset or a target size like 1 GB → 100 MB.",
                "Choose video",
            ) { pickVideo.launch("video/*") }
            Spacer(Modifier.height(10.dp))
            ToolCard(
                Icons.Rounded.Image, Good, "Compress images",
                "Shrink photos a lot (often 70–90%) by resizing and re-saving as JPEG or WebP.",
                "Choose images",
            ) { pickImages.launch("image/*") }
            Spacer(Modifier.height(10.dp))
            ToolCard(
                Icons.Rounded.MusicNote, Orchid, "MP3 · Trim · GIF · Smaller audio",
                "Turn a video into MP3, cut a clip without re-encoding, or make a high-quality GIF.",
                "Choose video or audio",
            ) { pickMedia.launch("*/*") }
            Spacer(Modifier.height(10.dp))
            ToolCard(
                Icons.Rounded.Archive, Amber, "Compress files",
                "Pack any files into a 7z (smallest, optional password) or ZIP archive.",
                "Choose files",
            ) { pickFiles.launch("*/*") }
            Spacer(Modifier.height(10.dp))
            ToolCard(
                Icons.Rounded.Unarchive, Sky, "Extract archive",
                "Unpack ZIP, 7z (with password), TAR, TAR.GZ and GZ into Download/DDM/Extracted.",
                "Choose archive",
            ) { pickArchive.launch("*/*") }

            if (jobs.isNotEmpty()) {
                SectionTitle("Jobs") {
                    if (jobs.any { it.state != ToolState.RUNNING }) {
                        TextButton(onClick = { vm.clearToolJobs() }) { Text("Clear", color = Lime) }
                    }
                }
                jobs.forEach { j ->
                    DCard(Modifier.padding(bottom = 10.dp), onClick = if (j.state == ToolState.DONE) ({
                        com.dedseec.ddm.ads.AdThen.run(ctx, com.dedseec.ddm.ads.Slot.OPEN_FILE) { Storage.open(ctx, j.output) }
                    }) else null) {
                        Text(j.title, color = TextHi, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(j.kind, color = TextLo, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        when (j.state) {
                            ToolState.RUNNING -> LinearProgressIndicator(
                                progress = { j.progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = Lime, trackColor = Line,
                            )
                            ToolState.DONE -> Text("Done · ${j.message ?: ""}", color = Lime, fontSize = 13.sp)
                            ToolState.FAILED -> Text(j.message ?: "Failed", color = Danger, fontSize = 13.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
            // The strip at the foot of the tools list: after the tools, not above them.
            com.dedseec.ddm.ads.AdSlot(com.dedseec.ddm.ads.Slot.TOOLS_BANNER)
        }
    }

    videoInput?.let { input ->
        VideoDialog(input, onDismiss = { videoInput = null }, onTarget = { mb -> videoInput = null; vm.compressVideoToSize(input, mb) }) { preset ->
            videoInput = null
            vm.compressVideo(input, preset)
        }
    }
    if (archiveInputs.isNotEmpty()) {
        ArchiveDialog(archiveInputs, onDismiss = { archiveInputs = emptyList() }) { name, format, pass ->
            val list = archiveInputs
            archiveInputs = emptyList()
            vm.compressFiles(list, name, format, pass)
        }
    }
    if (imageInputs.isNotEmpty()) {
        ImageDialog(imageInputs.size, onDismiss = { imageInputs = emptyList() }) { side, q, webp ->
            val list = imageInputs
            imageInputs = emptyList()
            vm.compressImages(list, side, q, webp)
        }
    }
    convertInput?.let { input ->
        ConvertDialog(input, onDismiss = { convertInput = null }, vm = vm)
    }
    presetInput?.let { input ->
        val isVideo = Storage.isVideo(input.name)
        val isMedia = isVideo || Storage.isAudio(input.name)
        AlertDialog(
            onDismissRequest = { presetInput = null },
            containerColor = Card,
            title = { Text(input.name, color = TextHi, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text("What would you like to do with this file?", color = TextLo) },
            confirmButton = {
                Column {
                    if (isVideo) TextButton(onClick = { videoInput = input; presetInput = null }) { Text("Compress video", color = Lime) }
                    if (isMedia) TextButton(onClick = { convertInput = input; presetInput = null }) { Text("MP3 · Trim · GIF", color = Lime) }
                    if (Storage.isImage(input.name)) TextButton(onClick = { imageInputs = listOf(input); presetInput = null }) { Text("Compress image", color = Lime) }
                    TextButton(onClick = { archiveInputs = listOf(input); presetInput = null }) { Text("Add to ZIP / 7z", color = Lime) }
                    if (Storage.isArchive(input.name)) TextButton(onClick = { extractInput = input; presetInput = null }) { Text("Extract", color = Lime) }
                    TextButton(onClick = { presetInput = null }) { Text("Cancel", color = TextMid) }
                }
            },
        )
    }
    extractInput?.let { input ->
        ExtractDialog(input, onDismiss = { extractInput = null }) { pass ->
            extractInput = null
            vm.extract(input, pass)
        }
    }
}

@Composable
private fun ToolCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    title: String,
    sub: String,
    button: String,
    onClick: () -> Unit,
) {
    DCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(icon, tint)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(sub, color = TextLo, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onClick, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
        ) { Text(button, fontWeight = FontWeight.ExtraBold) }
    }
}

@Composable
private fun VideoDialog(input: ToolInput, onDismiss: () -> Unit, onTarget: (Int) -> Unit = {}, onGo: (VideoPreset) -> Unit) {
    var preset by remember { mutableStateOf(VideoPreset.HIGH) }
    var useTarget by remember { mutableStateOf(false) }
    // Default target: one tenth of the original (e.g. 1 GB -> 100 MB).
    var targetMb by remember { mutableStateOf(if (input.size > 0) (input.size / 10 / (1024 * 1024)).coerceAtLeast(5).toString() else "100") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Compress video", color = TextHi) },
        text = {
            Column {
                Text(input.name + if (input.size > 0) " · ${Storage.formatBytes(input.size)}" else "", color = TextLo, fontSize = 12.sp, maxLines = 2)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = useTarget, onClick = { useTarget = true }, colors = RadioButtonDefaults.colors(selectedColor = Lime))
                    Column(Modifier.weight(1f)) {
                        Text("Target size", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("e.g. 1 GB → 100 MB. Quality adapts to fit.", color = TextLo, fontSize = 12.sp)
                    }
                }
                if (useTarget) {
                    OutlinedTextField(
                        value = targetMb, onValueChange = { v -> targetMb = v.filter { it.isDigit() }.take(6) },
                        label = { Text("Size in MB") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                            focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                        ),
                    )
                }
                VideoPreset.entries.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = !useTarget && preset == p, onClick = { preset = p; useTarget = false }, colors = RadioButtonDefaults.colors(selectedColor = Lime))
                        Column {
                            Text(p.label, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(p.sub, color = TextLo, fontSize = 12.sp)
                        }
                    }
                }
                Text("Saved to Download/DDM/Compressed. The original is kept.", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (useTarget) targetMb.toIntOrNull()?.takeIf { it > 0 }?.let(onTarget) else onGo(preset)
            }) { Text("Compress", color = Lime, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@Composable
private fun ImageDialog(count: Int, onDismiss: () -> Unit, onGo: (Int, Int, Boolean) -> Unit) {
    val sides = listOf(1080, 1600, 2048)
    val qualities = listOf(50, 65, 80)
    var side by remember { mutableStateOf(1) }
    var q by remember { mutableStateOf(1) }
    var webp by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Compress $count image${if (count > 1) "s" else ""}", color = TextHi) },
        text = {
            Column {
                Text("Longest side", color = TextHi, fontWeight = FontWeight.Bold)
                ChipRow(sides.map { "${it}px" }, side) { side = it }
                Spacer(Modifier.height(8.dp))
                Text("Quality", color = TextHi, fontWeight = FontWeight.Bold)
                ChipRow(listOf("Smallest", "Balanced", "High"), q) { q = it }
                Spacer(Modifier.height(8.dp))
                Text("Format", color = TextHi, fontWeight = FontWeight.Bold)
                ChipRow(listOf("JPEG (works everywhere)", "WebP (smaller)"), if (webp) 1 else 0) { webp = it == 1 }
                Text("Phone photos usually shrink 70–90%. Originals are kept.", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onGo(sides[side], qualities[q], webp) }) { Text("Compress", color = Lime, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@Composable
private fun ArchiveDialog(inputs: List<ToolInput>, onDismiss: () -> Unit, onGo: (String, ArchiveFormat, String?) -> Unit) {
    var name by remember { mutableStateOf(if (inputs.size == 1) inputs[0].name.substringBeforeLast('.') else "DDM_archive") }
    var format by remember { mutableStateOf(ArchiveFormat.SEVEN_Z) }
    var pass by remember { mutableStateOf("") }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Compress ${inputs.size} file${if (inputs.size > 1) "s" else ""}", color = TextHi) },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Archive name") }, singleLine = true, colors = fieldColors)
                Spacer(Modifier.height(8.dp))
                ArchiveFormat.entries.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = format == f, onClick = { format = f }, colors = RadioButtonDefaults.colors(selectedColor = Lime))
                        Text(f.label, color = TextHi)
                    }
                }
                if (format == ArchiveFormat.SEVEN_Z) {
                    OutlinedTextField(
                        value = pass, onValueChange = { pass = it }, label = { Text("Password (optional)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), colors = fieldColors,
                    )
                }
                Text(
                    "Already-compressed files (videos, photos, APKs) barely shrink. Use Compress video for videos.",
                    color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onGo(name, format, if (format == ArchiveFormat.SEVEN_Z) pass else null) }, enabled = name.isNotBlank()) {
                Text("Compress", color = Lime, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}

@Composable
private fun ExtractDialog(input: ToolInput, onDismiss: () -> Unit, onGo: (String?) -> Unit) {
    var pass by remember { mutableStateOf("") }
    val is7z = input.name.lowercase().endsWith(".7z")
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Extract", color = TextHi) },
        text = {
            Column {
                Text(input.name, color = TextLo, fontSize = 12.sp)
                if (is7z) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pass, onValueChange = { pass = it }, label = { Text("Password (if any)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                            focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                        ),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onGo(if (is7z) pass else null) }) { Text("Extract", color = Lime, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}



@Composable
private fun ConvertDialog(input: ToolInput, onDismiss: () -> Unit, vm: AppViewModel) {
    var mode by remember { mutableStateOf(0) } // 0 MP3, 1 Trim, 2 GIF
    var kbps by remember { mutableStateOf(1) }
    var start by remember { mutableStateOf("0:00") }
    var end by remember { mutableStateOf("0:30") }
    var gifSecs by remember { mutableStateOf(1) }
    var gifWidth by remember { mutableStateOf(1) }
    val rates = listOf(128, 192, 320)
    val secs = listOf(3, 5, 10, 15)
    val widths = listOf(320, 480, 640)
    val isVideo = Storage.isVideo(input.name)
    val modes = if (isVideo) listOf("MP3", "Trim", "GIF", "Smaller audio") else listOf("MP3", "Trim", "Smaller audio")
    val audioRates = listOf(48, 64, 96)
    var audioRate by remember { mutableStateOf(1) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )
    fun parseTime(t: String): Double? {
        val parts = t.trim().split(":").map { it.trim() }
        return runCatching {
            when (parts.size) {
                1 -> parts[0].toDouble()
                2 -> parts[0].toInt() * 60 + parts[1].toDouble()
                3 -> parts[0].toInt() * 3600 + parts[1].toInt() * 60 + parts[2].toDouble()
                else -> null
            }
        }.getOrNull()?.takeIf { it >= 0 }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text("Convert", color = TextHi) },
        text = {
            Column {
                Text(input.name, color = TextLo, fontSize = 12.sp, maxLines = 2)
                Spacer(Modifier.height(8.dp))
                ChipRow(modes, mode.coerceAtMost(modes.size - 1)) { mode = it }
                Spacer(Modifier.height(10.dp))
                when (modes[mode.coerceAtMost(modes.size - 1)]) {
                    "Smaller audio" -> {
                        Text("Bit rate (lower = smaller)", color = TextHi, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        ChipRow(audioRates.map { "${it} kbps" }, audioRate) { audioRate = it }
                        Text("AAC 64 kbps is about 1/5 the size of a 320 kbps MP3 and still sounds good for speech and most music.", color = TextLo, fontSize = 11.sp)
                    }
                    "MP3" -> {
                        Text("Quality", color = TextHi, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        ChipRow(rates.map { "${it} kbps" }, kbps) { kbps = it }
                    }
                    "Trim" -> {
                        Text("Cut from / to (m:ss)", color = TextHi, fontWeight = FontWeight.Bold)
                        Row {
                            OutlinedTextField(start, { start = it.take(10) }, label = { Text("Start") }, singleLine = true, modifier = Modifier.weight(1f), colors = fieldColors)
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(end, { end = it.take(10) }, label = { Text("End") }, singleLine = true, modifier = Modifier.weight(1f), colors = fieldColors)
                        }
                        Text("Fast cut without re-encoding (starts at the nearest keyframe).", color = TextLo, fontSize = 11.sp)
                    }
                    else -> {
                        OutlinedTextField(start, { start = it.take(10) }, label = { Text("Start (m:ss)") }, singleLine = true, colors = fieldColors)
                        Spacer(Modifier.height(6.dp))
                        Text("Length", color = TextHi, fontWeight = FontWeight.Bold)
                        ChipRow(secs.map { "${it}s" }, gifSecs) { gifSecs = it }
                        Spacer(Modifier.height(6.dp))
                        Text("Width", color = TextHi, fontWeight = FontWeight.Bold)
                        ChipRow(widths.map { "${it}px" }, gifWidth) { gifWidth = it }
                    }
                }
                Text("Saved to Download/DDM/Converted.", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (modes[mode.coerceAtMost(modes.size - 1)]) {
                    "MP3" -> vm.toMp3(input, rates[kbps])
                    "Smaller audio" -> vm.compressAudio(input, audioRates[audioRate])
                    "Trim" -> {
                        val a = parseTime(start)
                        val b = parseTime(end)
                        if (a == null || b == null || b <= a) {
                            vm.say("Check the start and end times")
                            return@TextButton
                        }
                        vm.trim(input, a, b)
                    }
                    else -> vm.toGif(input, parseTime(start) ?: 0.0, secs[gifSecs].toDouble(), widths[gifWidth], 12)
                }
                onDismiss()
            }) { Text("Start", color = Lime, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}
