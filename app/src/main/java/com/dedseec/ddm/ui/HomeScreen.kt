package com.dedseec.ddm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.R
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Links
import com.dedseec.ddm.ui.theme.Amber
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Good
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.Rose
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

@Composable
fun HomeScreen(vm: AppViewModel, onSettings: () -> Unit, onAbout: () -> Unit, onTools: () -> Unit, onTab: (Tab) -> Unit, onSecurity: () -> Unit = {}) {
    val tasks by vm.tasks.collectAsState()
    val detected by vm.detected.collectAsState()
    val ready by vm.engineReady.collectAsState()
    var link by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val ctx = LocalContext.current
    val qr = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { vm.showPopup(it) }
    }
    var batteryOk by remember { mutableStateOf(vm.isIgnoringBatteryOptimizations()) }
    var batteryDismissed by rememberSaveable { mutableStateOf(false) }
    val active = tasks.filter { it.state != TaskState.DONE }.sortedByDescending { it.createdAt }
    val recentDone = tasks.filter { it.state == TaskState.DONE }.sortedByDescending { it.createdAt }.take(3)

    fun go() {
        focus.clearFocus()
        if (link.isNotBlank()) {
            vm.analyze(link)
            link = ""
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(Card),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
                        tint = Color.Unspecified, modifier = Modifier.size(52.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("DDM", color = TextHi, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    Text("DedSec Download Manager", color = TextLo, fontSize = 11.sp)
                }
                IconButton(onClick = onSecurity) { Icon(Icons.Rounded.Shield, "Security center", tint = TextMid) }
                IconButton(onClick = onTools) { Icon(Icons.Rounded.Build, "Tools", tint = TextMid) }
                IconButton(onClick = onAbout) { Icon(Icons.Rounded.Info, "About", tint = TextMid) }
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, "Settings", tint = TextMid) }
            }
        }

        item {
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
                placeholder = { Text("Paste links (one or many)", color = TextLo, fontSize = 14.sp) },
                leadingIcon = {
                    // Scan a QR code that contains a link.
                    IconButton(onClick = {
                        qr.launch(
                            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("Point at a QR code with a download link")
                                .setBeepEnabled(false).setOrientationLocked(false)
                        )
                    }) { Icon(Icons.Rounded.QrCodeScanner, "Scan QR code", tint = Lime) }
                },
                trailingIcon = {
                    if (link.isBlank()) {
                        TextButton(onClick = { link = clipboard.getText()?.text ?: "" }) {
                            Icon(Icons.Rounded.ContentPaste, null, tint = Lime, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Paste", color = Lime, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        TextButton(onClick = { go() }) { Text("Go", color = Lime, fontWeight = FontWeight.ExtraBold) }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Lime, unfocusedBorderColor = LineHi,
                    focusedContainerColor = Card, unfocusedContainerColor = Card,
                    cursorColor = Lime, focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                ),
            )
        }

        detected?.let { d ->
            item {
                Spacer(Modifier.height(12.dp))
                DetectedCard(d, onDownload = { vm.analyze(d.text) }, onDismiss = { vm.dismissDetected() })
            }
        }

        if (!batteryOk && !batteryDismissed) {
            item {
                Spacer(Modifier.height(12.dp))
                DCard {
                    Text("Keep downloads running in the background", color = TextHi, fontWeight = FontWeight.Bold)
                    Text(
                        "Some phones stop apps to save battery. Allow DDM to run unrestricted so big downloads finish with the screen off.",
                        color = TextLo, fontSize = 12.sp, lineHeight = 16.sp,
                    )
                    Row {
                        TextButton(onClick = {
                            runCatching { ctx.startActivity(vm.batteryIntent()) }
                            batteryOk = true
                        }) { Text("Allow", color = Lime, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { batteryDismissed = true }) { Text("Not now", color = TextMid) }
                    }
                }
            }
        }

        if (!ready) {
            item {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = Lime, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Preparing the video engine (first start only)…", color = TextLo, fontSize = 12.sp)
                }
            }
        }

        // A 300x250 card in the Home feed, between the quick actions and the sources.
        item { com.dedseec.ddm.ads.AdSlot(com.dedseec.ddm.ads.Slot.FEED_MREC) }
        item { SectionTitle("Download from") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceTile("Videos", Icons.Rounded.Movie, Rose, Modifier.weight(1f)) {
                    val clip = clipboard.getText()?.text
                    if (Links.extract(clip) != null) vm.analyze(clip ?: "") else vm.say("Copy a video, reel or Shorts link first, then tap here")
                }
                SourceTile("Status", Icons.Rounded.Collections, Good, Modifier.weight(1f)) { onTab(Tab.STATUS) }
                SourceTile("Browser", Icons.Rounded.Public, Sky, Modifier.weight(1f)) { onTab(Tab.BROWSER) }
                SourceTile("Torrent", Icons.Rounded.Hub, Amber, Modifier.weight(1f)) { onTab(Tab.TORRENTS) }
                SourceTile("Files", Icons.Rounded.Folder, Lime, Modifier.weight(1f)) { onTab(Tab.FILES) }
            }
        }

        item {
            SectionTitle("Active · ${active.size}") {
                if (active.any { it.isActive }) {
                    TextButton(onClick = { vm.pauseAll() }) { Text("Pause all", color = Lime, fontWeight = FontWeight.Bold) }
                } else if (active.any { it.state == TaskState.PAUSED || it.state == TaskState.FAILED }) {
                    TextButton(onClick = { vm.resumeAll() }) { Text("Resume all", color = Lime, fontWeight = FontWeight.Bold) }
                }
            }
        }
        if (active.isEmpty()) {
            item {
                DCard {
                    Text("Nothing downloading", color = TextHi, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Copy a link in any app and come back — DDM spots it. Or use Share › DDM, the Quick Settings tile, or the notification shortcut.",
                        color = TextLo, fontSize = 13.sp, lineHeight = 18.sp,
                    )
                }
            }
        }
        items(active, key = { it.id }) { t ->
            Box(Modifier.padding(bottom = 10.dp)) { TaskRow(t, vm) }
        }

        if (recentDone.isNotEmpty()) {
            item {
                SectionTitle("Recently finished") {
                    TextButton(onClick = { onTab(Tab.FILES) }) { Text("See all", color = Lime, fontWeight = FontWeight.Bold) }
                }
            }
            items(recentDone, key = { "done_" + it.id }) { t ->
                Box(Modifier.padding(bottom = 10.dp)) { TaskRow(t, vm) }
            }
        }
        item { com.dedseec.ddm.ads.SupportWithAdButton(Modifier.padding(top = 12.dp)) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun DetectedCard(d: Detected, onDownload: () -> Unit, onDismiss: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Card).border(1.dp, Lime.copy(alpha = 0.6f), shape).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(Lime))
            Spacer(Modifier.width(8.dp))
            Text(
                "LINK DETECTED IN CLIPBOARD", color = Lime, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp, modifier = Modifier.weight(1f),
            )
            Text(if (d.count > 1) "${d.count} links" else Links.label(d.type), color = TextLo, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        Text(d.url, color = TextMid, fontFamily = Mono, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onDownload,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (d.count > 1) "Download ${d.count}" else "Download", fontWeight = FontWeight.ExtraBold)
            }
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Dismiss", color = TextMid) }
        }
    }
}

@Composable
private fun SourceTile(label: String, icon: ImageVector, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.height(76.dp).clip(shape).background(Card).border(1.dp, Line, shape).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, color = TextHi, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
