package com.dedseec.ddm.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.VaultActivity
import com.dedseec.ddm.data.TaskStore
import com.dedseec.ddm.engine.ApkReport
import com.dedseec.ddm.engine.Checksums
import com.dedseec.ddm.engine.FileScan
import com.dedseec.ddm.engine.LinkReport
import com.dedseec.ddm.engine.ScanResult
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Good
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import kotlinx.coroutines.launch

/**
 * Security center: check a link, scan a file, verify a checksum, remove metadata,
 * and set up the vault PIN, decoy PIN and calculator disguise.
 */
@Composable
fun SecurityScreen(vm: AppViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by vm.settings.collectAsState()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )

    // ---- link check ----
    var link by remember { mutableStateOf("") }
    var linkReport by remember { mutableStateOf<LinkReport?>(null) }
    var linkLoading by remember { mutableStateOf(false) }

    // ---- file scan ----
    var scanName by remember { mutableStateOf<String?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    var scanSha by remember { mutableStateOf<String?>(null) }
    var scanResult by remember { mutableStateOf<ScanResult?>(null) }
    var apk by remember { mutableStateOf<ApkReport?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    val scanPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            scanBusy = true
            scanError = null; scanResult = null; apk = null; scanSha = null
            val input = runCatching { vm.toolInputFromUri(uri) }.getOrNull()
            if (input == null) {
                scanError = "Couldn't open that file"
                scanBusy = false
                return@launch
            }
            scanName = input.name
            val file = runCatching { vm.pickedToCache(input) }.getOrNull()
            if (file == null) {
                scanError = "Couldn't read that file"
                scanBusy = false
                return@launch
            }
            try {
                scanSha = runCatching { Checksums.hash(file, "SHA-256") }.getOrNull()
                if (s.vtApiKey.isNotBlank()) scanResult = runCatching { vm.scanFile(file) }.getOrNull()
                if (Storage.ext(input.name) == "apk" || Storage.ext(file.name) == "apk") {
                    runCatching { vm.inspectApk(file) }.onSuccess { apk = it }.onFailure { scanError = it.message }
                }
            } finally {
                file.delete()
                scanBusy = false
            }
        }
    }

    // ---- checksum ----
    var hashText by remember { mutableStateOf("") }
    var hashResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var hashBusy by remember { mutableStateOf(false) }
    val hashPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            hashBusy = true
            hashResult = null
            try {
                val input = vm.toolInputFromUri(uri)
                val f = vm.pickedToCache(input)
                try {
                    hashResult = Checksums.verify(f, hashText)
                } finally {
                    f.delete()
                }
            } catch (e: Exception) {
                hashResult = false to (e.message ?: "Couldn't read that file")
            } finally {
                hashBusy = false
            }
        }
    }

    // ---- metadata ----
    val metaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val inputs = uris.mapNotNull { runCatching { vm.toolInputFromUri(it) }.getOrNull() }
        vm.stripPicked(inputs)
        vm.say("Cleaning ${inputs.size} file(s) → Download/DDM/Cleaned (see Tools › Jobs)")
    }

    // ---- vault ----
    var pinDialog by remember { mutableStateOf<String?>(null) } // "real" or "decoy"
    var hasPin by remember { mutableStateOf(vm.hasVaultPin()) }
    var hasDecoy by remember { mutableStateOf(vm.hasDecoyPin()) }
    var vtKey by remember(s.vtApiKey) { mutableStateOf(s.vtApiKey) }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Security center", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text(
                "Built by ${com.dedseec.ddm.Constants.ORG_NAME}. Every check runs on your phone; only the link itself is " +
                    "contacted, and VirusTotal only ever receives a file's fingerprint (SHA-256), never the file.",
                color = TextLo, fontSize = 12.sp,
            )

            SectionTitle("Check a link")
            DCard {
                Text("Shows the real destination after redirects, the HTTPS certificate, lookalike domains (paypa1.com), hidden user@host tricks and disguised file types.", color = TextLo, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = link, onValueChange = { link = it.take(4000) }, placeholder = { Text("https://…", color = TextLo) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = link.isNotBlank() && !linkLoading,
                    onClick = {
                        scope.launch {
                            linkLoading = true
                            linkReport = runCatching { vm.checkLink(com.dedseec.ddm.engine.Links.extract(link) ?: link) }.getOrNull()
                            linkLoading = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
                ) { Text("Check link", fontWeight = FontWeight.ExtraBold) }
                if (linkLoading || linkReport != null) {
                    Spacer(Modifier.height(10.dp))
                    LinkSafetyCard(linkReport, linkLoading, startExpanded = true)
                }
            }

            SectionTitle("Scan a file")
            DCard {
                Text("APK: who signed it, what it can access, and whether it's from the same developer as the app you have. Any file: VirusTotal lookup by fingerprint.", color = TextLo, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = !scanBusy, onClick = { scanPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
                ) { Text(if (scanBusy) "Scanning…" else "Choose file", fontWeight = FontWeight.ExtraBold) }
                scanName?.let { Text(it, color = TextHi, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)) }
                if (scanBusy) CircularProgressIndicator(Modifier.padding(top = 8.dp), color = Lime)
                scanSha?.let { sha ->
                    Text("SHA-256", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    Text(sha, color = TextMid, fontFamily = Mono, fontSize = 10.sp)
                    val r = scanResult
                    if (r != null) {
                        Text(r.text, color = if (r.level < 0) Danger else if (r.level > 0) Good else TextMid, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                    } else if (s.vtApiKey.isBlank()) {
                        Text("Add a VirusTotal API key below for an in-app result, or look it up on the website:", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FileScan.virusTotalPage(sha))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Open on VirusTotal", color = Lime) }
                }
                apk?.let { Spacer(Modifier.height(6.dp)); ApkReportCard(it) }
                scanError?.let { Text(it, color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }

            SectionTitle("Verify a checksum")
            DCard {
                Text("Paste the checksum from the download page, then choose the file. Proves it wasn't damaged or swapped.", color = TextLo, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = hashText, onValueChange = { hashText = it.take(160) }, placeholder = { Text("SHA-256 / SHA-512 / SHA-1 / MD5", color = TextLo) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                    isError = hashText.isNotBlank() && TaskStore.cleanHash(hashText) == null,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = TaskStore.cleanHash(hashText) != null && !hashBusy,
                    onClick = { hashPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                ) { Text(if (hashBusy) "Checking…" else "Choose file & verify", color = Lime) }
                hashResult?.let { (ok, msg) ->
                    Text(msg, color = if (ok) Good else Danger, fontSize = 12.sp, fontFamily = if (ok) null else Mono, modifier = Modifier.padding(top = 8.dp))
                }
            }

            SectionTitle("Remove metadata")
            DCard {
                Text("Removes GPS location, camera model, dates and author from photos (JPG, PNG, WebP) and videos / audio — without re-compressing. Clean copies go to Download/DDM/Cleaned.", color = TextLo, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { metaPicker.launch(arrayOf("image/*", "video/*", "audio/*")) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                ) { Text("Choose photos or videos", color = Lime) }
            }

            SectionTitle("Vault, decoy & disguise")
            DCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Vault PIN", color = TextHi, fontWeight = FontWeight.Bold)
                        Text(if (hasPin) "Set · fingerprint still works too" else "Not set · the vault uses your screen lock", color = TextLo, fontSize = 12.sp)
                    }
                    TextButton(onClick = { pinDialog = "real" }) { Text(if (hasPin) "Change" else "Set", color = Lime) }
                    if (hasPin) TextButton(onClick = { vm.clearVaultPin(); hasPin = false; hasDecoy = false }) { Text("Remove", color = Danger) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Decoy PIN", color = TextHi, fontWeight = FontWeight.Bold)
                        Text("Opens a harmless second vault if you're ever forced to unlock", color = TextLo, fontSize = 12.sp)
                    }
                    TextButton(enabled = hasPin, onClick = { pinDialog = "decoy" }) { Text(if (hasDecoy) "Change" else "Set", color = if (hasPin) Lime else TextLo) }
                    if (hasDecoy) TextButton(onClick = { vm.clearDecoyPin(); hasDecoy = false }) { Text("Remove", color = Danger) }
                }
                SwitchRow(
                    "Disguise as Calculator",
                    "The launcher shows a working calculator. Type your vault PIN then = to open DDM. Download notifications still say DDM.",
                    s.disguiseIcon,
                ) { on -> vm.setDisguise(on) }
                SwitchRow("Private downloads by default", "New downloads go straight to the vault (you can still switch it per download)", s.stealthDefault) { on ->
                    vm.updateSettings { it.copy(stealthDefault = on) }
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { ctx.startActivity(Intent(ctx, VaultActivity::class.java)) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                ) { Text("Open vault", color = TextHi) }
            }

            SectionTitle("Automatic checks")
            DCard {
                SwitchRow("Check links in the popup", "Safety verdict before you tap Download", s.linkCheck) { on -> vm.updateSettings { it.copy(linkCheck = on) } }
                SwitchRow("Verify published checksums", "Archives and programs: looks for a .sha256 / SHA256SUMS file next to the download and compares", s.autoVerifyHash) { on ->
                    vm.updateSettings { it.copy(autoVerifyHash = on) }
                }
                SwitchRow("Remove metadata from downloads", "Photos and videos you download are cleaned automatically", s.autoStripMetadata) { on ->
                    vm.updateSettings { it.copy(autoStripMetadata = on) }
                }
                SwitchRow("Scan downloaded programs", "APK, EXE and archives are looked up on VirusTotal (needs your key)", s.autoScanPrograms) { on ->
                    vm.updateSettings { it.copy(autoScanPrograms = on) }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = vtKey, onValueChange = { vtKey = it.trim().take(64) },
                    label = { Text("VirusTotal API key (free at virustotal.com)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    isError = vtKey.isNotEmpty() && !com.dedseec.ddm.data.SettingsStore.isValidVtKey(vtKey),
                    modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    TextButton(
                        enabled = vtKey.isEmpty() || com.dedseec.ddm.data.SettingsStore.isValidVtKey(vtKey),
                        onClick = {
                            vm.updateSettings { it.copy(vtApiKey = vtKey) }
                            vm.say(if (vtKey.isEmpty()) "API key removed" else "API key saved")
                        },
                    ) { Text("Save key", color = Lime) }
                    TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.virustotal.com/gui/join-us")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Get a free key", color = TextMid) }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    pinDialog?.let { which ->
        PinDialog(
            title = if (which == "real") "Vault PIN" else "Decoy PIN",
            onDismiss = { pinDialog = null },
        ) { pin ->
            if (which == "real") vm.setVaultPin(pin) { hasPin = true; pinDialog = null }
            else vm.setDecoyPin(pin) { hasDecoy = true; pinDialog = null }
        }
    }
}

@Composable
private fun PinDialog(title: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val valid = pin.length in 4..12 && pin.all { it.isDigit() } && pin == again
    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
        focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = CardHi, unfocusedContainerColor = CardHi,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Card,
        title = { Text(title, color = TextHi) },
        text = {
            Column {
                Text("4–12 digits. It's never stored — only a salted, slow hash — so DDM can't recover it.", color = TextLo, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pin, onValueChange = { v -> pin = v.filter { it.isDigit() }.take(12) }, label = { Text("PIN") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), colors = colors,
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = again, onValueChange = { v -> again = v.filter { it.isDigit() }.take(12) }, label = { Text("Repeat PIN") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), colors = colors,
                    isError = again.isNotEmpty() && again != pin,
                )
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onOk(pin) }) { Text("Save", color = Lime) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextMid) } },
    )
}
