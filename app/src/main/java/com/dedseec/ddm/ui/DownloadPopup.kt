package com.dedseec.ddm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.engine.AddOptions
import com.dedseec.ddm.engine.DownloadEngine
import com.dedseec.ddm.engine.Links
import com.dedseec.ddm.engine.MediaOption
import com.dedseec.ddm.engine.PopupInfo
import com.dedseec.ddm.engine.PopupProbe
import com.dedseec.ddm.engine.PopupRequest
import com.dedseec.ddm.engine.StartMode
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

/**
 * IDM-style "Download file info" window: name, size, type, save folder, quality,
 * connections and when to start, with Download / Cancel.
 * Used over other apps (QuickDownloadActivity) and inside DDM (browser, QR).
 */
@Composable
fun DownloadPopupCard(
    request: PopupRequest,
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenApp: (() -> Unit)? = null,
) {
    val urls = remember(request.text) { Links.extractAll(request.text) }
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(shape).background(Card).border(1.dp, Line, shape)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(Lime))
            Spacer(Modifier.width(8.dp))
            Text("DDM · Download", color = Lime, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            if (onOpenApp != null) TextButton(onClick = onOpenApp) { Text("Open DDM", color = TextMid, fontSize = 12.sp) }
        }
        when {
            urls.isEmpty() -> {
                Text("No link found", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(vertical = 12.dp))
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Close", color = TextMid) }
            }
            urls.size > 1 -> BatchPart(urls, onDone, onCancel)
            else -> SinglePart(urls.first(), request, onDone, onCancel)
        }
    }
}

@Composable
private fun BatchPart(urls: List<String>, onDone: (String) -> Unit, onCancel: () -> Unit) {
    Text("${urls.size} links", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, modifier = Modifier.padding(top = 6.dp))
    Text("Videos use your Quick download quality (Best if not set).", color = TextLo, fontSize = 12.sp)
    Spacer(Modifier.height(10.dp))
    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        urls.forEach { u ->
            Row(Modifier.padding(vertical = 4.dp)) {
                Text(Links.label(Links.classify(u)), color = Lime, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp))
                Text(u, color = TextMid, fontFamily = Mono, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
            Text("Cancel", color = TextMid)
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Button(
            onClick = { run {
                val q = DownloadEngine.settingsNow.defaultQuality
                urls.forEach { url ->
                    when (Links.classify(url)) {
                        Links.Type.MAGNET -> DownloadEngine.addMagnet(url)
                        Links.Type.TORRENT_FILE -> DownloadEngine.addTorrentUrl(url)
                        Links.Type.DIRECT_FILE, Links.Type.WEB -> DownloadEngine.addHttp(url, null, emptyMap())
                        Links.Type.MEGA -> DownloadEngine.addHttp(url, null, emptyMap())
                        else -> DownloadEngine.addMediaQuick(url, q)
                    }
                }
                onDone("${urls.size} downloads added")
            } },
            modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
        ) { Text("Download all", fontWeight = FontWeight.ExtraBold) }
    }
}

@Composable
private fun SinglePart(url: String, request: PopupRequest, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var info by remember(url) { mutableStateOf<PopupInfo?>(null) }
    LaunchedEffect(url) {
        val first = PopupProbe.probe(url, request.headers, request.suggestedName)
        info = first
        val pending = first.pending ?: return@LaunchedEffect
        // The popup is already usable ("Best"); now wait for the full list of qualities.
        info = try {
            val m = kotlinx.coroutines.withTimeout(120_000) { pending.await() }
            first.copy(name = Storage.sanitize(m.title), media = m, pending = null)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            first.copy(pending = null, notice = "The site is very slow. \"Best\" downloads the top quality anyway.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            com.dedseec.ddm.engine.SiteRules.onExtractFailed(com.dedseec.ddm.engine.DownloadEngine.appContext)
            val why = (e.message ?: "").lines().firstOrNull { it.isNotBlank() }?.removePrefix("ERROR: ")?.take(160)
            first.copy(pending = null, notice = "Couldn't list the qualities" + (if (why.isNullOrBlank()) "." else ": $why") +
                " \"Best\" will still try.")
        }
    }
    val i = info
    val waiting = i == null || i.pending != null
    // Searching can take a while: keep the screen on (dimmed), and bring the popup back if the user
    // wandered off before the formats arrived.
    KeepScreenDimmedWhile(waiting)
    ResurfaceWhenReady(loading = waiting, title = "DDM found the download options")
    if (i == null) {
        Row(Modifier.padding(vertical = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), color = Lime, strokeWidth = 2.5.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val status by com.dedseec.ddm.engine.PageExtractor.status.collectAsState()
                Text(status ?: "Checking link…", color = TextHi, fontWeight = FontWeight.Bold)
                Text(url, color = TextLo, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
            Text("Cancel", color = TextMid)
        }
        return
    }
    InfoForm(i, request, onDone, onCancel)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun InfoForm(i: PopupInfo, request: PopupRequest, onDone: (String) -> Unit, onCancel: () -> Unit) {
    val s = DownloadEngine.settingsNow
    val media = i.media
    var name by remember(i) { mutableStateOf(if (media != null) Storage.sanitize(media.title).take(120) else i.name) }
    var group by remember(i) {
        mutableIntStateOf(if (media == null) 0 else listOf(media.withSound, media.videoOnly, media.audioOnly).indexOfFirst { it.isNotEmpty() }.coerceAtLeast(0))
    }
    var optIndex by remember(i, group) { mutableIntStateOf(0) }
    val ruleFolder = remember(i) { DownloadEngine.ruleFolder(i.url) }
    var folder by remember(i) { mutableStateOf(ruleFolder) } // null = by category
    var newFolder by remember { mutableStateOf("") }
    var folderMenu by remember { mutableStateOf(false) }
    var threads by remember { mutableFloatStateOf(s.threads.toFloat()) }
    var start by remember { mutableStateOf(StartMode.NOW) }
    var asFileAnyway by remember(i) { mutableStateOf(false) }
    val duplicate = remember(i) { DownloadEngine.findDone(i.url) != null }
    // v3.2 security & conditions
    val defaults = remember { com.dedseec.ddm.engine.Conditions.defaults(s) }
    var wifiOnly by remember { mutableStateOf(defaults.wifiOnly) }
    var charging by remember { mutableStateOf(defaults.chargingOnly) }
    var minBattery by remember { mutableIntStateOf(defaults.minBattery) }
    var coolDown by remember { mutableStateOf(defaults.coolDown) }
    var toVault by remember { mutableStateOf(s.stealthDefault) }
    var expectedHash by remember { mutableStateOf("") }
    var moreOpen by remember { mutableStateOf(false) }
    var report by remember(i) { mutableStateOf<com.dedseec.ddm.engine.LinkReport?>(null) }
    var checking by remember(i) { mutableStateOf(false) }
    LaunchedEffect(i.url) {
        if (s.linkCheck && !i.url.startsWith("magnet:", true)) {
            checking = true
            report = runCatching { com.dedseec.ddm.engine.LinkCheck.check(i.url, request.headers) }.getOrNull()
            checking = false
        }
    }

    val options: List<MediaOption> = when {
        media == null -> emptyList()
        group == 0 -> media.withSound
        group == 1 -> media.videoOnly
        else -> media.audioOnly
    }
    val option = options.getOrNull(optIndex)
    val isTorrent = i.type == Links.Type.MAGNET || i.type == Links.Type.TORRENT_FILE
    val ext = when {
        media != null && option?.convertTo != null -> option.convertTo
        media != null && group == 2 -> option?.label?.lowercase() ?: "m4a"
        media != null -> "mp4"
        else -> Storage.ext(name)
    }
    val category = if (isTorrent) "Torrents" else Storage.categoryFor(if (media != null) "x.$ext" else name)
    val sizeText = when {
        option != null && option.sizeBytes > 0 -> "~" + Storage.formatBytes(option.sizeBytes)
        i.size > 0 -> Storage.formatBytes(i.size)
        else -> "Unknown size"
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )

    Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(8.dp))
        if (i.error != null && media == null && !asFileAnyway) {
            Text("Couldn't read this link", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text(i.error, color = Danger, fontSize = 12.sp)
            Text(i.url, color = TextLo, fontFamily = Mono, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
            if (i.asFile) {
                OutlinedButton(onClick = { asFileAnyway = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Text("Try downloading it anyway", color = TextHi)
                }
                Spacer(Modifier.height(8.dp))
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Cancel", color = TextMid)
            }
            return@Column
        }

        OutlinedTextField(
            value = name, onValueChange = { name = it.take(180) }, label = { Text(if (media != null) "File name (no extension)" else "File name") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FileTypeIcon(
                fileType(if (media != null) "x.$ext" else name, if (isTorrent) com.dedseec.ddm.data.TaskKind.TORRENT else null),
                null, size = 38,
            )
            InfoChip(sizeText)
            InfoChip(if (isTorrent) "Torrent" else ext.uppercase().ifBlank { "FILE" })
            if (!isTorrent && media == null) InfoChip(if (i.resumable) "Resume ✓" else "No resume")
        }
        if (duplicate) {
            Text("You've downloaded this link before.", color = Lime, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (s.linkCheck && !i.url.startsWith("magnet:", true)) {
            Spacer(Modifier.height(10.dp))
            LinkSafetyCard(report, checking)
        }

        // X-ray: see what's inside an archive, torrent or setup file before downloading it.
        if (media == null && com.dedseec.ddm.engine.XRay.kindFor(i.name, i.mime, i.type) != null) {
            Spacer(Modifier.height(10.dp))
            XRayPanel(
                url = i.url, name = i.name, mime = i.mime, type = i.type,
                size = i.size, resumable = i.resumable, headers = request.headers,
            )
        }

        if (i.pending != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHi).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val status by com.dedseec.ddm.engine.PageExtractor.status.collectAsState()
                    Text("Finding every quality…", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(status ?: "You can tap Download now for the best quality.", color = TextLo, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else if (i.notice != null) {
            Spacer(Modifier.height(10.dp))
            Text(i.notice, color = TextMid, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHi).padding(12.dp))
        }

        if (media != null) {
            Spacer(Modifier.height(12.dp))
            Text("FORMAT", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.height(6.dp))
            ChipRow(
                listOf("Video + sound", "Video only", "Audio only"),
                group,
            ) { g -> if (listOf(media.withSound, media.videoOnly, media.audioOnly)[g].isNotEmpty()) group = g }
            Spacer(Modifier.height(6.dp))
            Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                options.forEachIndexed { idx, o ->
                    val on = idx == optIndex
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) Color(0xFF1A1F12) else CardHi)
                            .border(1.dp, if (on) Lime else Line, RoundedCornerShape(12.dp))
                            .clickable { optIndex = idx }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${o.label} ${o.tag}".trim(), color = TextHi, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(if (o.sizeBytes > 0) "~" + Storage.formatBytes(o.sizeBytes) else "—", color = TextMid, fontFamily = Mono, fontSize = 12.sp)
                    }
                }
                if (options.isEmpty()) Text("Not available for this link", color = TextLo, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("SAVE TO", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(6.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHi).clickable { folderMenu = true }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Text("Download/DDM/" + (folder ?: category), color = TextHi, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("Change", color = Lime, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            DropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                DropdownMenuItem(text = { Text("Automatic ($category)") }, onClick = { folder = null; folderMenu = false })
                (Storage.categories + listOfNotNull(ruleFolder)).distinct().forEach { c ->
                    DropdownMenuItem(text = { Text(c) }, onClick = { folder = c; folderMenu = false })
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = newFolder,
            onValueChange = { v ->
                newFolder = v.take(40)
                folder = Storage.sanitize(v).takeIf { v.isNotBlank() } ?: ruleFolder
            },
            label = { Text("Or new folder name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
        )

        if (!isTorrent) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("CONNECTIONS", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                Text(threads.toInt().toString(), color = Lime, fontFamily = Mono, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = threads, onValueChange = { threads = it }, valueRange = 1f..32f, steps = 30,
                colors = SliderDefaults.colors(thumbColor = Lime, activeTrackColor = Lime, inactiveTrackColor = Line),
            )
        }

        Text("START", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(6.dp))
        val modes = StartMode.entries.filter { it != StartMode.SCHEDULE || s.scheduleEnabled }
        ChipRow(modes.map { it.label }, modes.indexOf(start).coerceAtLeast(0)) { start = modes[it] }

        Spacer(Modifier.height(12.dp))
        Text("CONDITIONS", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToggleChip("Wi-Fi only", wifiOnly) { wifiOnly = !wifiOnly }
            ToggleChip("Charging only", charging) { charging = !charging }
            ToggleChip(if (minBattery > 0) "Battery ≥ $minBattery%" else "Battery guard", minBattery > 0) {
                minBattery = when (minBattery) { 0 -> 20; 20 -> 30; 30 -> 50; else -> 0 }
            }
            ToggleChip("Cool down when hot", coolDown) { coolDown = !coolDown }
        }
        Text(
            "Waits (and continues by itself) until these are met.",
            color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
        )

        if (!isTorrent) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHi).clickable { toVault = !toVault }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Private download (vault)", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("Goes straight into the locked vault — never in the gallery or the file list", color = TextLo, fontSize = 11.sp)
                }
                androidx.compose.material3.Switch(
                    checked = toVault, onCheckedChange = { toVault = it },
                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Lime, checkedThumbColor = Bg),
                )
            }
            Text(
                if (moreOpen) "Hide checksum" else "Verify with a checksum…",
                color = Lime, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp).clickable { moreOpen = !moreOpen },
            )
            if (moreOpen) {
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = expectedHash, onValueChange = { expectedHash = it.take(140) },
                    label = { Text("SHA-256 / SHA-1 / MD5 from the website") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                    isError = expectedHash.isNotBlank() && com.dedseec.ddm.data.TaskStore.cleanHash(expectedHash) == null,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Cancel", color = TextMid)
            }
            val ctx = androidx.compose.ui.platform.LocalContext.current
            Button(
                enabled = name.isNotBlank() && (media == null || option != null),
                onClick = { run {
                    val opts = AddOptions(
                        name = Storage.sanitize(name).takeIf { name.isNotBlank() && name != i.name || media != null },
                        subdir = folder,
                        threads = threads.toInt(),
                        start = start,
                        conditions = com.dedseec.ddm.engine.Conditions.Spec(wifiOnly, charging, minBattery, coolDown),
                        toVault = toVault && !isTorrent,
                        expectedHash = expectedHash.takeIf { it.isNotBlank() },
                    )
                    when {
                        i.type == Links.Type.MAGNET -> DownloadEngine.addMagnet(i.url, opts.copy(name = null, toVault = false))
                        i.type == Links.Type.TORRENT_FILE -> DownloadEngine.addTorrentUrl(i.url, opts.copy(name = null, toVault = false))
                        media != null && option != null -> DownloadEngine.addMedia(i.url, name, option, opts)
                        else -> DownloadEngine.addHttp(i.url, request.suggestedName ?: i.name, request.headers, opts)
                    }
                    onDone(
                        when (start) {
                            StartMode.NOW -> if (toVault && !isTorrent) "Private download started" else "Downloading ${name.take(40)}"
                            StartMode.QUEUE -> "Added (stopped)"
                            StartMode.SCHEDULE -> "Scheduled"
                        }
                    )
                } },
                modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Download", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun InfoChip(text: String) {
    Text(
        text, color = TextHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(CardHi).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
