package com.dedseec.ddm.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.VaultActivity
import com.dedseec.ddm.data.QueueDoneAction
import com.dedseec.ddm.engine.Scheduler
import com.dedseec.ddm.engine.SpeedTest
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SwitchRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(sub, color = TextLo, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Lime, checkedThumbColor = Bg))
    }
}

/** Popup, auto-retry and "when finished" options. */
@Composable
fun BehaviourSection(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    SectionTitle("Download popup & queue")
    DCard {
        SwitchRow(
            "IDM-style download popup",
            "Shows file name, size, folder and quality in the middle of the screen for Share, tile, bubble, notification and browser downloads",
            s.popupEnabled,
        ) { on -> vm.updateSettings { it.copy(popupEnabled = on) } }
        Divider()
        SwitchRow("Sounds", "DDM's own sounds for download complete, failed, all done and the popup (silent in silent mode / Do Not Disturb)", s.soundsEnabled) { on ->
            vm.updateSettings { it.copy(soundsEnabled = on) }
        }
        Divider()
        SwitchRow("Retry automatically", "Failed downloads resume when the network comes back (up to 5 times)", s.autoRetry) { on ->
            vm.updateSettings { it.copy(autoRetry = on) }
        }
        Divider()
        Text("When all downloads finish", color = TextHi, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
        Text("Android doesn't let apps turn Wi-Fi or mobile data off themselves; DDM can offer the switch for you.", color = TextLo, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        ChipRow(QueueDoneAction.entries.map { it.label }, s.queueDoneAction.ordinal) { i ->
            vm.updateSettings { it.copy(queueDoneAction = QueueDoneAction.entries[i]) }
        }
    }
}

/** Scheduler: start time, stop time, charging / Wi-Fi conditions. */
@Composable
fun SchedulerSection(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    val ctx = LocalContext.current
    fun pick(current: Int, onPicked: (Int) -> Unit) {
        val m = if (current < 0) 360 else current
        TimePickerDialog(ctx, { _, h, min -> onPicked(h * 60 + min) }, m / 60, m % 60, true).show()
    }
    SectionTitle("Scheduler")
    DCard {
        SwitchRow("Scheduled downloads", "Choose \"At scheduled time\" in the popup, or Schedule in a download's details", s.scheduleEnabled) { on ->
            vm.updateSettings { it.copy(scheduleEnabled = on) }
        }
        if (s.scheduleEnabled) {
            Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Start at", color = TextHi, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { pick(s.scheduleStartMin) { v -> vm.updateSettings { it.copy(scheduleStartMin = v) } } }) {
                    Text(Scheduler.format(s.scheduleStartMin), color = Lime, fontFamily = Mono, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Stop at", color = TextHi, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (s.scheduleStopMin >= 0) {
                    TextButton(onClick = { vm.updateSettings { it.copy(scheduleStopMin = -1) } }) { Text("Off", color = TextMid) }
                }
                TextButton(onClick = { pick(s.scheduleStopMin) { v -> vm.updateSettings { it.copy(scheduleStopMin = v) } } }) {
                    Text(Scheduler.format(s.scheduleStopMin), color = Lime, fontFamily = Mono, fontWeight = FontWeight.Bold)
                }
            }
            Divider()
            SwitchRow("Only while charging", "Waits for the charger", s.scheduleOnlyCharging) { on ->
                vm.updateSettings { it.copy(scheduleOnlyCharging = on) }
            }
            SwitchRow("Only on Wi-Fi", "Waits for Wi-Fi", s.scheduleOnlyWifi) { on ->
                vm.updateSettings { it.copy(scheduleOnlyWifi = on) }
            }
            if (!vm.canExactAlarm() && Build.VERSION.SDK_INT >= 31) {
                Text(
                    "Allow \"Alarms & reminders\" so the scheduler can start on time with DDM closed.",
                    color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
                )
                OutlinedButton(
                    onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                ) { Text("Allow alarms", color = Lime) }
            }
        }
    }
}

/** Speed test with 1–32 connections and one-tap auto-tune. */
@Composable
fun SpeedTestSection(vm: AppViewModel) {
    val results by vm.speedResults.collectAsState()
    val running by vm.speedRunning.collectAsState()
    SectionTitle("Speed test & auto-tune")
    DCard {
        Text(
            "Measures your speed with 1, 4, 8, 16 and 32 connections (about 15 seconds) and picks the best number for this network. Uses some data.",
            color = TextLo, fontSize = 12.sp,
        )
        if (results.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val max = (results.maxOfOrNull { it.mbps } ?: 1.0).coerceAtLeast(0.1)
            results.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${r.connections}×", color = TextMid, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.width(36.dp))
                    Canvas(Modifier.weight(1f).height(10.dp)) {
                        drawRoundRect(Line, Offset.Zero, size, CornerRadius(5f, 5f))
                        drawRoundRect(Lime, Offset.Zero, Size(size.width * (r.mbps / max).toFloat(), size.height), CornerRadius(5f, 5f))
                    }
                    Text(" %.1f Mbps".format(Locale.US, r.mbps), color = TextHi, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.width(96.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row {
            OutlinedButton(onClick = { vm.runSpeedTest() }, enabled = !running, shape = RoundedCornerShape(12.dp)) {
                Text(if (running) "Testing…" else "Run speed test", color = if (running) TextLo else Lime)
            }
            if (!running && results.size == SpeedTest.levels.size) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { vm.applySpeedTest() }, shape = RoundedCornerShape(12.dp)) {
                    Text("Use ${SpeedTest.recommend(results)} connections", color = Lime, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** "Files from this site go to this folder." */
@Composable
fun FolderRulesSection(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    var host by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )
    SectionTitle("Folder rules")
    DCard {
        Text("Files from a site always go to the folder you choose (inside Download/DDM).", color = TextLo, fontSize = 12.sp)
        s.folderRules.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.host, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("→ ${r.folder}", color = Lime, fontSize = 13.sp)
                TextButton(onClick = { vm.removeRule(r.host) }) { Text("Remove", color = Danger, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row {
            OutlinedTextField(host, { host = it.take(100) }, label = { Text("Site, e.g. github.com") }, singleLine = true, modifier = Modifier.weight(1f), colors = colors)
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(folder, { folder = it.take(40) }, label = { Text("Folder") }, singleLine = true, modifier = Modifier.weight(0.8f), colors = colors)
        }
        TextButton(onClick = {
            vm.addRule(host, folder)
            host = ""
            folder = ""
        }) { Text("Add rule", color = Lime, fontWeight = FontWeight.Bold) }
    }
}

/** Backup / restore and the extra tools (data usage, duplicates, vault). */
@Composable
fun BackupAndToolsSection(vm: AppViewModel, onStats: () -> Unit, onDuplicates: () -> Unit) {
    val ctx = LocalContext.current
    var withSecrets by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportBackup(uri, withSecrets)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreBackup(uri)
    }
    SectionTitle("Backup & restore")
    DCard {
        Text("One file with every setting, folder rule, schedule and your download history.", color = TextLo, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = withSecrets, onCheckedChange = { withSecrets = it },
                colors = CheckboxDefaults.colors(checkedColor = Lime, checkmarkColor = Color.Black),
            )
            Text("Include proxy password & VirusTotal key", color = TextHi, fontSize = 13.sp)
        }
        Row {
            OutlinedButton(
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                    exportLauncher.launch("DDM_backup_$stamp.json")
                },
                shape = RoundedCornerShape(12.dp),
            ) { Text("Back up", color = Lime) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }, shape = RoundedCornerShape(12.dp)) {
                Text("Restore", color = TextHi)
            }
        }
    }

    SectionTitle("Storage & privacy")
    DCard(onClick = onStats) {
        Text("Data usage", color = TextHi, fontWeight = FontWeight.Bold)
        Text("Per day, Wi-Fi vs mobile data, top websites", color = TextLo, fontSize = 12.sp)
    }
    Spacer(Modifier.height(10.dp))
    DCard(onClick = onDuplicates) {
        Text("Duplicate finder", color = TextHi, fontWeight = FontWeight.Bold)
        Text("Find identical files in Download/DDM and free space", color = TextLo, fontSize = 12.sp)
    }
    Spacer(Modifier.height(10.dp))
    DCard(onClick = { ctx.startActivity(Intent(ctx, VaultActivity::class.java)) }) {
        Text("Private vault", color = TextHi, fontWeight = FontWeight.Bold)
        Text("Hide downloads behind fingerprint / face / screen lock", color = TextLo, fontSize = 12.sp)
    }
}

/** Default conditions for new downloads, and resume behaviour (v3.2). */
@Composable
fun ConditionsSection(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    SectionTitle("Download conditions")
    DCard {
        Text("Defaults for new downloads — change them per download in the popup or in its details.", color = TextLo, fontSize = 12.sp)
        SwitchRow("Only while charging", "New downloads wait for the charger", s.condCharging) { on -> vm.updateSettings { it.copy(condCharging = on) } }
        SwitchRow("Cool down when hot", "Slows downloads when the phone overheats, back to full speed when it cools", s.condCoolDown) { on ->
            vm.updateSettings { it.copy(condCoolDown = on) }
        }
        Text("Pause below battery level", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        val levels = listOf(0, 15, 20, 30, 50)
        ChipRow(levels.map { if (it == 0) "Off" else "$it%" }, levels.indexOf(s.condMinBattery).coerceAtLeast(0)) { i ->
            vm.updateSettings { it.copy(condMinBattery = levels[i]) }
        }
        Text("Ignored while charging. Wi-Fi only can be set per download (or for everything above).", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        SwitchRow(
            "Continue unfinished downloads on start",
            "After the phone restarts or DDM was closed, unfinished downloads continue by themselves (from where they stopped)",
            s.autoResumeOnStart,
        ) { on -> vm.updateSettings { it.copy(autoResumeOnStart = on) } }
    }
}

/** Download booster: Wi-Fi + mobile data together (v3.4). */
@Composable
fun BoosterSection(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    val ctx = LocalContext.current
    SectionTitle("Download booster")
    DCard {
        SwitchRow(
            "Wi-Fi + mobile data together",
            "Big files download over both connections at once — half the connections use mobile data, and the faster one does more of the work. " +
                "Uses your mobile data; other apps stay on Wi-Fi.",
            s.boostEnabled,
        ) { on -> vm.updateSettings { it.copy(boostEnabled = on) } }
        if (s.boostEnabled) {
            Text("Mobile data limit per day", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            val caps = listOf(500, 1024, 2048, 5120, 0)
            ChipRow(listOf("500 MB", "1 GB", "2 GB", "5 GB", "No limit"), caps.indexOf(s.boostCapMb).let { if (it < 0) 1 else it }) { i ->
                vm.updateSettings { it.copy(boostCapMb = caps[i]) }
            }
            val used = com.dedseec.ddm.engine.DownloadBooster.usedToday(ctx)
            Text(
                "Used today: ${com.dedseec.ddm.engine.Storage.formatBytes(used)}" +
                    (if (s.boostCapMb > 0) " of ${com.dedseec.ddm.engine.Storage.formatBytes(s.boostCapMb * 1024L * 1024L)}" else ""),
                color = TextMid, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Works when you're on Wi-Fi with mobile data switched on, for files over 8 MB that support parts. " +
                    "Not used with a proxy, Tor or a VPN, or for Wi-Fi-only downloads. If mobile data drops, or a site " +
                    "refuses it, those connections move to Wi-Fi by themselves.",
                color = TextLo, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Browser downloads (v3.5): Chrome and other browsers' downloads open DDM's popup. */
@Composable
fun BrowserCatchSection(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    val ctx = LocalContext.current
    val askRead = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            vm.updateSettings { it.copy(catchBrowserDownloads = true) }
            com.dedseec.ddm.service.BrowserCatch.start(ctx)
        } else {
            vm.say("DDM needs storage access to see browser downloads")
        }
    }
    SectionTitle("Browser downloads")
    DCard {
        SwitchRow(
            "Catch downloads from Chrome & other browsers",
            "When Chrome, Edge, Brave, Opera, Samsung Internet or another browser starts a download, DDM's popup opens with it. " +
                "Tap Download to get it with DDM (multi-connection, resumable), or Cancel to let the browser carry on.",
            s.catchBrowserDownloads,
        ) { on ->
            if (!on) {
                vm.updateSettings { it.copy(catchBrowserDownloads = false) }
                com.dedseec.ddm.service.BrowserCatch.stop(ctx)
            } else if (Build.VERSION.SDK_INT < 29) {
                // Android 9 has no shared Downloads list to watch; the service would just stop.
                vm.say("Needs Android 10 or newer. On this phone use Share › DDM or DDM's own browser.")
            } else if (com.dedseec.ddm.service.BrowserCatch.hasAccess(ctx)) {
                vm.updateSettings { it.copy(catchBrowserDownloads = true) }
                com.dedseec.ddm.service.BrowserCatch.start(ctx)
            } else if (Build.VERSION.SDK_INT >= 30) {
                runCatching { ctx.startActivity(com.dedseec.ddm.service.BrowserCatch.accessIntent(ctx)) }
                vm.say("Allow \"All files access\" for DDM, then turn this on again")
            } else {
                askRead.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (s.catchBrowserDownloads) {
            SwitchRow(
                "Stop the browser's copy",
                "Once DDM's download has started, the browser's unfinished copy is removed so the file isn't downloaded twice. " +
                    "If DDM's download fails, the browser's copy is left alone.",
                s.catchStopBrowserCopy,
            ) { on -> vm.updateSettings { it.copy(catchStopBrowserCopy = on) } }
            if (!Settings.canDrawOverlays(ctx)) {
                Text(
                    "Allow \"Display over other apps\" so the popup opens right over the browser. Without it, a notification asks instead.",
                    color = TextMid, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    modifier = Modifier.padding(top = 6.dp),
                ) { Text("Allow popup over the browser", color = TextHi) }
            }
        }
        Text(
            "Firefox: Settings › Downloads › External download manager, then choose DDM — its downloads open DDM's popup directly. " +
                "Browsers that ask which app to use for a download list DDM too. In any app: long-press a link › Share › DDM.",
            color = TextLo, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 8.dp),
        )
    }
}
