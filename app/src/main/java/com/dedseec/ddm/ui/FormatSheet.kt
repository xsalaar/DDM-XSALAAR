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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dedseec.ddm.engine.MediaInfo
import com.dedseec.ddm.engine.MediaOption
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.BarBg
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormatSheetHost(vm: AppViewModel) {
    val sheet by vm.sheet.collectAsState()
    // While the video engine looks for formats: screen kept on but dimmed, and DDM comes back to the
    // front when they're found if the user switched apps in the meantime.
    KeepScreenDimmedWhile(sheet is Sheet.Loading)
    ResurfaceWhenReady(loading = sheet is Sheet.Loading, title = "Video formats are ready")
    if (sheet is Sheet.Hidden) return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { vm.closeSheet() },
        sheetState = state,
        containerColor = BarBg,
    ) {
        Box(Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            when (val s = sheet) {
                is Sheet.Loading -> {
                    val status by vm.extractStatus.collectAsState()
                    LoadingContent(s.url, status)
                }
                is Sheet.Media -> {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    MediaContent(s.info, onDownload = { opt ->
                        com.dedseec.ddm.ads.AdThen.run(ctx, com.dedseec.ddm.ads.Slot.DOWNLOAD_STARTED) { vm.download(s.info, opt) }
                    })
                }
                is Sheet.Error -> ErrorContent(s, onFile = { vm.downloadAsFile(s.url) }, onClose = { vm.closeSheet() })
                is Sheet.Batch -> BatchContent(s.urls, onAll = { vm.downloadBatch(s.urls) }, onClose = { vm.closeSheet() })
                Sheet.Hidden -> Unit
            }
        }
    }
}

@Composable
private fun BatchContent(urls: List<String>, onAll: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            if (urls.size == 1) "Download this?" else "${urls.size} links found",
            color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (urls.size == 1) "Saved to Download/DDM" else "Videos use your default quality (Settings › Quick download).",
            color = TextLo, fontSize = 12.sp,
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(urls) { _, u ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        com.dedseec.ddm.engine.Links.label(com.dedseec.ddm.engine.Links.classify(u)),
                        color = Lime, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(84.dp),
                    )
                    Text(u, color = TextMid, fontFamily = Mono, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onAll, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
        ) { Text(if (urls.size == 1) "Download" else "Download all ${urls.size}", fontWeight = FontWeight.ExtraBold) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
            Text("Cancel", color = TextMid)
        }
    }
}

@Composable
private fun LoadingContent(url: String, status: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Lime)
        Spacer(Modifier.height(16.dp))
        Text(status ?: "Finding available formats…", color = TextHi, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(url, color = TextLo, fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ErrorContent(s: Sheet.Error, onFile: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.ErrorOutline, null, tint = Danger, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text(s.message, color = TextHi, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(s.url, color = TextLo, fontFamily = Mono, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))
        if (s.canDownloadAsFile) {
            Button(
                onClick = onFile, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
            ) { Text("Download the link as a file", fontWeight = FontWeight.ExtraBold) }
            Spacer(Modifier.height(8.dp))
        }
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
            Text("Close", color = TextMid)
        }
    }
}

@Composable
private fun MediaContent(info: MediaInfo, onDownload: (MediaOption) -> Unit) {
    val groups = listOf(
        "Video + sound" to info.withSound,
        "Video only" to info.videoOnly,
        "Audio only" to info.audioOnly,
    )
    val hints = listOf(
        "Video and sound in one MP4. Above 1080p, DDM joins the separate video and sound streams on your phone.",
        "No sound track. Smaller files, handy for editing or wallpapers.",
        "Sound only. MP3 is converted on your phone; other formats are saved as-is.",
    )
    var tab by remember { mutableIntStateOf(groups.indexOfFirst { it.second.isNotEmpty() }.coerceAtLeast(0)) }
    var sel by remember(tab) { mutableIntStateOf(0) }
    val list = groups[tab].second

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 104.dp, height = 60.dp).clip(RoundedCornerShape(10.dp)).background(CardHi)) {
                AsyncImage(
                    model = info.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                )
                if (info.durationSec > 0) {
                    Text(
                        Storage.formatDuration(info.durationSec), color = TextHi, fontFamily = Mono, fontSize = 10.sp,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .clip(RoundedCornerShape(4.dp)).background(Color(0xCC07080B)).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(info.title, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val count = info.withSound.size + info.videoOnly.size + info.audioOnly.size
                Text(listOfNotNull(info.uploader, "$count formats").joinToString(" · "), color = TextLo, fontSize = 12.sp, maxLines = 1)
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Bg).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            groups.forEachIndexed { i, (label, opts) ->
                val on = i == tab
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (on) Card else Color.Transparent)
                        .clickable(enabled = opts.isNotEmpty()) { tab = i },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = when {
                            on -> TextHi
                            opts.isEmpty() -> TextLo.copy(alpha = 0.4f)
                            else -> TextLo
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(hints[tab], color = TextLo, fontSize = 12.sp, lineHeight = 17.sp)
        Spacer(Modifier.height(10.dp))

        if (list.isEmpty()) {
            Text("Not available for this link.", color = TextMid, modifier = Modifier.padding(vertical = 20.dp))
        } else {
            LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(list) { i, opt ->
                    OptionRow(opt, selected = i == sel, onClick = { sel = i })
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("Saves to Download/DDM", color = TextLo, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { list.getOrNull(sel)?.let(onDownload) },
            enabled = list.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
        ) {
            Icon(Icons.Rounded.Download, null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Download ${list.getOrNull(sel)?.label ?: ""}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        }
    }
}

@Composable
private fun OptionRow(opt: MediaOption, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(shape)
            .background(if (selected) Color(0xFF1A1F12) else Card)
            .border(1.dp, if (selected) Lime else LineHi, shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) Lime else LineHi, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(Lime))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(opt.label, color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                if (opt.tag.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        opt.tag, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = if (selected) Bg else TextMid,
                        modifier = Modifier.clip(RoundedCornerShape(5.dp))
                            .background(if (selected) Lime else CardHi).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(opt.spec, color = TextLo, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            if (opt.sizeBytes > 0) "~" + Storage.formatBytes(opt.sizeBytes) else "—",
            color = TextMid, fontFamily = Mono, fontSize = 13.sp,
        )
    }
}
