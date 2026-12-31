package com.dedseec.ddm.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.BuildConfig
import com.dedseec.ddm.R
import com.dedseec.ddm.data.DefaultQuality
import com.dedseec.ddm.data.ProxyMode
import com.dedseec.ddm.service.PasteTileService
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo

private val dlValues = listOf(0, 20480, 10240, 5120, 2048, 1024, 512)
private val dlLabels = listOf("Unlimited", "20 MB/s", "10 MB/s", "5 MB/s", "2 MB/s", "1 MB/s", "512 KB/s")
private val ulValues = listOf(0, 2048, 500, 100, 20)
private val ulLabels = listOf("Unlimited", "2 MB/s", "500 KB/s", "100 KB/s", "20 KB/s")

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onAbout: () -> Unit,
    onTools: () -> Unit,
    onStats: () -> Unit = {},
    onDuplicates: () -> Unit = {},
    onSecurity: () -> Unit = {},
) {
    val s by vm.settings.collectAsState()
    val ctx = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        PageHeader("Settings", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {

            SectionTitle("Speed")
            DCard {
                Text("Download speed limit", color = TextHi, fontWeight = FontWeight.Bold)
                Text("Unlimited uses all of your connection while downloading.", color = TextLo, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(dlLabels, dlValues.indexOf(s.downloadLimitKBps).coerceAtLeast(0)) { i ->
                    vm.updateSettings { it.copy(downloadLimitKBps = dlValues[i]) }
                }
                Spacer(Modifier.height(14.dp))
                Text("Upload speed limit (torrents)", color = TextHi, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                ChipRow(ulLabels, ulValues.indexOf(s.uploadLimitKBps).coerceAtLeast(0)) { i ->
                    vm.updateSettings { it.copy(uploadLimitKBps = ulValues[i]) }
                }
            }

            SpeedTestSection(vm)

            BoosterSection(vm)
            BrowserCatchSection(vm)
            Spacer(Modifier.height(16.dp))
            HowToUseCard()
            Spacer(Modifier.height(10.dp))
            FollowUsCard()
            Spacer(Modifier.height(10.dp))
            WindowsPromoCard()
            Spacer(Modifier.height(10.dp))

            SectionTitle("Connections & queue")
            DCard {
                Stepper("Connections per download", "Parts downloaded at the same time, like IDM. 16 is fast on most networks, up to 32.", s.threads,
                    onMinus = { vm.updateSettings { it.copy(threads = (it.threads - 1).coerceAtLeast(1)) } },
                    onPlus = { vm.updateSettings { it.copy(threads = (it.threads + 1).coerceAtMost(32)) } })
                Divider()
                Stepper("Downloads at once", "Others wait in the queue", s.maxParallel,
                    onMinus = { vm.updateSettings { it.copy(maxParallel = (it.maxParallel - 1).coerceAtLeast(1)) } },
                    onPlus = { vm.updateSettings { it.copy(maxParallel = (it.maxParallel + 1).coerceAtMost(10)) } })
                Divider()
                Stepper("Active torrents", "Torrents running at once (Force start ignores this)", s.activeTorrents,
                    onMinus = { vm.updateSettings { it.copy(activeTorrents = (it.activeTorrents - 1).coerceAtLeast(1)) } },
                    onPlus = { vm.updateSettings { it.copy(activeTorrents = (it.activeTorrents + 1).coerceAtMost(20)) } })
                Divider()
                Stepper("Torrent connections", "Most peers to connect to", s.torrentConnections,
                    onMinus = { vm.updateSettings { it.copy(torrentConnections = (it.torrentConnections - 50).coerceAtLeast(50)) } },
                    onPlus = { vm.updateSettings { it.copy(torrentConnections = (it.torrentConnections + 50).coerceAtMost(1000)) } })
                Divider()
                Stepper("Upload slots", "Peers you upload to at the same time", s.uploadSlots,
                    onMinus = { vm.updateSettings { it.copy(uploadSlots = (it.uploadSlots - 1).coerceAtLeast(1)) } },
                    onPlus = { vm.updateSettings { it.copy(uploadSlots = (it.uploadSlots + 1).coerceAtMost(50)) } })
                Divider()
                ToggleRow("Seed after finishing", "Keep sharing finished torrents until you stop them", s.seedAfterFinish) { on ->
                    vm.updateSettings { it.copy(seedAfterFinish = on) }
                }
                Divider()
                ToggleRow("Sequential torrents", "New torrents download in order so videos can play early", s.sequentialDefault) { on ->
                    vm.updateSettings { it.copy(sequentialDefault = on) }
                }
            }

            SchedulerSection(vm)

            SectionTitle("Videos")
            DCard {
                Text("Quick download quality", color = TextHi, fontWeight = FontWeight.Bold)
                Text("Pick a quality to skip the format picker. Also used for batch links.", color = TextLo, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(DefaultQuality.entries.map { it.label }, s.defaultQuality.ordinal) { i ->
                    vm.updateSettings { it.copy(defaultQuality = DefaultQuality.entries[i]) }
                }
                if (BuildConfig.ENGINE_UPDATES) {
                    Spacer(Modifier.height(12.dp))
                    Text("Sites change often. If a link fails, update the video engine.", color = TextLo, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.updateEngine() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Text("Update video engine", color = Lime, fontWeight = FontWeight.Bold)
                    }
                }
            }

            SectionTitle("Proxy & Tor")
            DCard {
                Text("Route downloads through", color = TextHi, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                ChipRow(ProxyMode.entries.map { it.label }, s.proxyMode.ordinal) { i -> vm.setProxyMode(ProxyMode.entries[i]) }
                when (s.proxyMode) {
                    ProxyMode.HTTP, ProxyMode.SOCKS -> ProxyFields(vm)
                    ProxyMode.TOR -> Text(
                        "Downloads, videos and torrents go through Tor using the Orbot app (SOCKS 127.0.0.1:9050). " +
                            "DDM starts Orbot for you. Tor is slower than a direct connection, and many torrent peers can't be reached over Tor.",
                        color = TextLo, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 10.dp),
                    )
                    ProxyMode.NONE -> Text("Downloads connect directly.", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                }
                Text(
                    "The built-in browser itself is not proxied; files you download from it are.",
                    color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }

            SectionTitle("User agent")
            DCard {
                Text("Identify DDM to websites as", color = TextHi, fontWeight = FontWeight.Bold)
                Text(
                    "Used for downloads, the video engine and DDM's browser. Keep Automatic unless a site refuses " +
                        "downloads or shows the wrong page; a desktop browser can unlock some sites.",
                    color = TextLo, fontSize = 11.sp, lineHeight = 15.sp,
                )
                Spacer(Modifier.height(8.dp))
                ChipRow(com.dedseec.ddm.data.UaChoice.entries.map { it.label }, s.uaChoice.ordinal) { i ->
                    vm.updateSettings { it.copy(uaChoice = com.dedseec.ddm.data.UaChoice.entries[i]) }
                }
                if (s.uaChoice == com.dedseec.ddm.data.UaChoice.CUSTOM) {
                    Spacer(Modifier.height(8.dp))
                    var custom by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(s.customUserAgent) }
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { v -> custom = v.replace("\n", "").take(400); vm.updateSettings { it.copy(customUserAgent = custom) } },
                        label = { Text("Custom user agent") },
                        placeholder = { Text("Mozilla/5.0 (...)") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Lime, cursorColor = Lime, focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                        ),
                        maxLines = 4,
                    )
                }
                val shown = s.effectiveUserAgent
                Text(
                    if (shown != null) shown else "Automatic: each site gets the identity that works best for it.",
                    color = TextLo, fontSize = 10.sp, fontFamily = Mono, lineHeight = 13.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text("Applies to new downloads now; the browser uses it the next time it opens.", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }

            SectionTitle("Network & files")
            DCard {
                ToggleRow("Wi-Fi only", "Wait for Wi-Fi before starting downloads", s.wifiOnly) { on ->
                    vm.updateSettings { it.copy(wifiOnly = on) }
                }
                Divider()
                ToggleRow("Auto-extract archives", "Unpack ZIP, 7z and TAR files after they finish", s.autoExtract) { on ->
                    vm.updateSettings { it.copy(autoExtract = on) }
                }
            }

            BehaviourSection(vm)

            SectionTitle("Link detection")
            DCard {
                ToggleRow("Check clipboard when DDM opens", "Shows a card for newly copied links", s.clipboardOnOpen) { on ->
                    vm.updateSettings { it.copy(clipboardOnOpen = on) }
                }
                Divider()
                ToggleRow("Notification shortcut", "A quiet notification with a Paste & download button", s.notificationShortcut) { on ->
                    vm.setNotificationShortcut(on)
                }
                if (BuildConfig.HAS_BUBBLE) {
                    Divider()
                    ToggleRow("Floating bubble", "Tap the bubble after copying a link in any app", s.bubble) { on ->
                        if (on && !Settings.canDrawOverlays(ctx)) {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                            vm.say("Allow \"Display over other apps\", then turn the bubble on again")
                        } else {
                            vm.setBubble(on)
                        }
                    }
                }
                Divider()
                Text("Share button", color = TextHi, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Text("In any app, tap Share › DDM to download what you're viewing.", color = TextLo, fontSize = 12.sp)
                if (Build.VERSION.SDK_INT >= 33) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val sbm = ctx.getSystemService(StatusBarManager::class.java)
                            sbm?.requestAddTileService(
                                ComponentName(ctx, PasteTileService::class.java),
                                ctx.getString(R.string.tile_label),
                                Icon.createWithResource(ctx, R.drawable.ic_notif),
                                ctx.mainExecutor,
                            ) { }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Add Quick Settings tile", color = Lime, fontWeight = FontWeight.Bold) }
                }
            }

            SectionTitle("Background")
            DCard {
                Text("Run without battery limits", color = TextHi, fontWeight = FontWeight.Bold)
                Text(
                    if (vm.isIgnoringBatteryOptimizations()) "Allowed — DDM can keep downloading with the screen off."
                    else "Recommended on Xiaomi, Oppo, Vivo, Realme, Samsung and others that stop background apps.",
                    color = TextLo, fontSize = 12.sp,
                )
                if (!vm.isIgnoringBatteryOptimizations()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { runCatching { ctx.startActivity(vm.batteryIntent()) } },
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    ) { Text("Allow", color = Lime, fontWeight = FontWeight.Bold) }
                }
            }

            FolderRulesSection(vm)

            BackupAndToolsSection(vm, onStats, onDuplicates)

            ConditionsSection(vm)

            SectionTitle("More")
            DCard(onClick = onSecurity) {
                Text("Security center", color = TextHi, fontWeight = FontWeight.Bold)
                Text("Link safety, file & APK scan, checksums, metadata remover, vault PIN, decoy and disguise", color = TextLo, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            DCard(onClick = onTools) {
                Text("Tools", color = TextHi, fontWeight = FontWeight.Bold)
                Text("Compress videos, ZIP / 7z files, extract archives", color = TextLo, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            DCard(onClick = onAbout) {
                Text("About DDM & privacy policy", color = TextHi, fontWeight = FontWeight.Bold)
                Text("Version ${BuildConfig.VERSION_NAME} · Download/DDM", color = TextLo, fontSize = 12.sp)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ProxyFields(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    var host by remember { mutableStateOf(s.proxyHost) }
    var port by remember { mutableStateOf(if (s.proxyPort > 0) s.proxyPort.toString() else "") }
    var user by remember { mutableStateOf(s.proxyUser) }
    var pass by remember { mutableStateOf(s.proxyPass) }
    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )
    fun save() = vm.updateSettings {
        it.copy(proxyHost = host.trim(), proxyPort = port.trim().toIntOrNull()?.takeIf { p -> p in 1..65535 } ?: 0, proxyUser = user.trim(), proxyPass = pass)
    }
    Column(Modifier.padding(top = 10.dp)) {
        Row {
            OutlinedTextField(
                value = host, onValueChange = { host = it; save() }, label = { Text("Host") }, singleLine = true,
                modifier = Modifier.weight(1f), colors = colors,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = port, onValueChange = { v -> port = v.filter { it.isDigit() }.take(5); save() }, label = { Text("Port") }, singleLine = true,
                modifier = Modifier.width(96.dp), colors = colors,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = user, onValueChange = { user = it; save() }, label = { Text("Username (optional)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), colors = colors,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pass, onValueChange = { pass = it; save() }, label = { Text("Password (optional)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), colors = colors, visualTransformation = PasswordVisualTransformation(),
        )
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(sub, color = TextLo, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Lime, checkedThumbColor = Bg),
        )
    }
}
