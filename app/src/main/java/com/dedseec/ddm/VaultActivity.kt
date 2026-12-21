package com.dedseec.ddm

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.engine.Vault
import com.dedseec.ddm.ui.DCard
import com.dedseec.ddm.ui.PageHeader
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.DdmTheme
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import kotlinx.coroutines.launch
import java.io.File

/**
 * Private vault. Locked with fingerprint / face / screen lock, hidden from screenshots and
 * the recent-apps preview, and locked again as soon as you leave.
 */
class VaultActivity : FragmentActivity() {
    private var unlocked by mutableStateOf(false)
    private var files by mutableStateOf<List<File>>(emptyList())
    /** True when opened with the decoy PIN: shows the harmless decoy vault. */
    private var decoy by mutableStateOf(false)
    private var pinError by mutableStateOf<String?>(null)
    private var checking by mutableStateOf(false)

    private val importer = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty() || !unlocked) return@registerForActivityResult
        viewing = false
        lifecycleScope.launch {
            var ok = 0
            uris.take(100).forEach { uri ->
                runCatching { Vault.importInto(this@VaultActivity, currentDir(), com.dedseec.ddm.engine.Tools.inputFromUri(this@VaultActivity, uri)) }
                    .onSuccess { ok++ }
            }
            Toast.makeText(this@VaultActivity, "Added $ok file(s). The originals are still where they were.", Toast.LENGTH_LONG).show()
            refresh()
        }
    }

    private fun currentDir(): File = if (decoy) Vault.decoyDir(this) else Vault.dir(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            DdmTheme {
                Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                        PageHeader("Private vault", onBack = { finish() })
                        if (!unlocked) Locked() else Unlocked()
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Locked() {
        val hasPin = com.dedseec.ddm.engine.VaultLock.hasPin(this)
        var pin by androidx.compose.runtime.remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Rounded.Lock, null, tint = Lime, modifier = Modifier.padding(8.dp))
            Text("Vault is locked", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            Spacer(Modifier.height(16.dp))
            if (hasPin) {
                androidx.compose.material3.OutlinedTextField(
                    value = pin, onValueChange = { v -> pin = v.filter { it.isDigit() }.take(12); pinError = null },
                    label = { Text("PIN") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                    isError = pinError != null,
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Lime, cursorColor = Lime, focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                    ),
                )
                pinError?.let { Text(it, color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                Spacer(Modifier.height(12.dp))
                Button(
                    enabled = pin.length >= 4 && !checking,
                    onClick = { unlockWithPin(pin); pin = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
                ) { Text(if (checking) "Checking…" else "Unlock", fontWeight = FontWeight.Bold) }
                TextButton(onClick = { authenticate() }) { Text("Use fingerprint / screen lock", color = TextLo) }
            } else {
                Button(onClick = { authenticate() }, colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg)) {
                    Text("Unlock", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    private fun unlockWithPin(pin: String) {
        checking = true
        lifecycleScope.launch {
            val r = com.dedseec.ddm.engine.VaultLock.check(this@VaultActivity, pin)
            checking = false
            when (r) {
                com.dedseec.ddm.engine.VaultLock.Result.REAL -> { decoy = false; unlocked = true; pinError = null; refresh() }
                com.dedseec.ddm.engine.VaultLock.Result.DECOY -> { decoy = true; unlocked = true; pinError = null; refresh() }
                com.dedseec.ddm.engine.VaultLock.Result.LOCKED ->
                    pinError = "Too many wrong PINs. Try again in ${com.dedseec.ddm.engine.VaultLock.lockedFor(this@VaultActivity)} s"
                com.dedseec.ddm.engine.VaultLock.Result.WRONG -> pinError = "Wrong PIN"
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Unlocked() {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            item {
                Text(
                    "Files here are hidden from the gallery, file managers and other apps. " +
                        "Uninstalling DDM deletes the vault — move files out first.",
                    color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp),
                )
                TextButton(onClick = { viewing = true; importer.launch(arrayOf("*/*")) }) { Text("+ Add files", color = Lime, fontWeight = FontWeight.Bold) }
            }
            if (files.isEmpty()) item {
                DCard { Text("Empty. Open a finished download's details and tap \"Move to vault\".", color = TextLo, fontSize = 13.sp) }
            }
            items(files, key = { it.absolutePath }) { f ->
                DCard(Modifier.padding(bottom = 10.dp)) {
                    Text(f.name, color = TextHi, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(Storage.formatBytes(f.length()), color = TextLo, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { open(f) }) { Text("Open", color = Lime) }
                        TextButton(onClick = { moveOut(f) }) { Text("Move out", color = TextHi) }
                        TextButton(onClick = { Vault.delete(this@VaultActivity, f); refresh() }) { Text("Delete", color = Danger) }
                    }
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    private fun refresh() {
        files = Vault.listIn(currentDir())
    }

    private fun authenticate() {
        val allowed = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "Set a screen lock (PIN, pattern or fingerprint) to use the vault", Toast.LENGTH_LONG).show()
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                decoy = false
                unlocked = true
                refresh()
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock DDM vault")
                .setAllowedAuthenticators(allowed)
                .build()
        )
    }

    private fun open(f: File) {
        if (Storage.isVideo(f.name) || Storage.isAudio(f.name)) {
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_PATH, f.absolutePath)
                    .putExtra(PlayerActivity.EXTRA_SECURE, true)
            )
            return
        }
        // Other types open in another app with a one-time read grant.
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, Storage.mimeOf(f.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "Open with"))
        }.onFailure { Toast.makeText(this, "No app can open this file", Toast.LENGTH_SHORT).show() }
    }

    private fun moveOut(f: File) {
        lifecycleScope.launch {
            runCatching { Vault.moveOut(this@VaultActivity, f) }
                .onSuccess { Toast.makeText(this@VaultActivity, "Moved to Download/DDM/Restored", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(this@VaultActivity, "Couldn't move the file", Toast.LENGTH_SHORT).show() }
            refresh()
        }
    }

    override fun onStop() {
        super.onStop()
        // Lock again whenever the vault leaves the screen (but not while viewing a vault file).
        if (!isChangingConfigurations && !viewing) {
            unlocked = false
            decoy = false
        }
        viewing = false
    }

    private var viewing = false

    override fun startActivity(intent: Intent?) {
        viewing = true
        super.startActivity(intent)
    }
}
