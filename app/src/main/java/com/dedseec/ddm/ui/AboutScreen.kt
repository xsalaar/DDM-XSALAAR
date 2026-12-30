package com.dedseec.ddm.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.BuildConfig
import com.dedseec.ddm.Constants
import com.dedseec.ddm.R
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

private fun openUrl(ctx: android.content.Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * "Try DDM for Windows": the desktop version, on GitHub. Shown on About and in Settings; opens the
 * project page in the phone's browser, where it can be sent to a PC or bookmarked.
 */
@Composable
fun WindowsPromoCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    androidx.compose.foundation.layout.Row(
        modifier.fillMaxWidth()
            .clip(shape)
            .background(com.dedseec.ddm.ui.theme.CardHi)
            .border(1.dp, Lime.copy(alpha = 0.5f), shape)
            .clickable { openUrl(ctx, Constants.WINDOWS_URL) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.DesktopWindows, null, tint = Lime, modifier = Modifier.size(26.dp))
        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Try DDM for Windows", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Text("The same fast downloader on your PC. Free, on GitHub.", color = TextLo, fontSize = 12.sp)
        }
        Text("Get it", color = Lime, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit, onPrivacy: () -> Unit) {
    val ctx = LocalContext.current
    var showLicences by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        PageHeader("About", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(28.dp)).background(Card), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_launcher_foreground), null,
                    tint = Color.Unspecified, modifier = Modifier.size(150.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text("DDM", color = TextHi, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
            Text(Constants.APP_FULL_NAME, color = TextMid, fontSize = 14.sp)
            Text("Version ${BuildConfig.VERSION_NAME}", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))

            Spacer(Modifier.height(24.dp))
            DCard {
                Text("MADE BY", color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(4.dp))
                Text(Constants.ORG_NAME, color = TextHi, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "A fast, private download manager for files, videos, reels, Shorts, statuses and torrents — " +
                        "with multi-part speed, resume, proxy & Tor, and compression tools. No account, free, supported by ads.",
                    color = TextLo, fontSize = 13.sp, lineHeight = 18.sp,
                )
            }

            Spacer(Modifier.height(16.dp))
            WindowsPromoCard()
            Spacer(Modifier.height(12.dp))
            com.dedseec.ddm.ads.SupportWithAdButton()
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { openUrl(ctx, Constants.SITE_URL) },
                modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
            ) {
                Icon(Icons.Rounded.Language, null, modifier = Modifier.size(18.dp))
                Text("  Visit our website", fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onPrivacy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Rounded.PrivacyTip, null, tint = TextHi, modifier = Modifier.size(18.dp))
                Text("  Privacy policy", color = TextHi)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { openUrl(ctx, Constants.CONTACT_URL) },
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.Email, null, tint = TextHi, modifier = Modifier.size(18.dp))
                Text("  Contact us", color = TextHi)
            }

            // The licence list has moved off this page and behind a button. It cannot simply be
            // deleted: FFmpeg is LGPL/GPL and libtorrent is BSD-3-Clause, and both require their
            // notice to be carried with anything that ships them. Out of the way is fine; gone is not.
            OutlinedButton(
                onClick = { showLicences = true },
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
            ) { Text("Licences", color = TextHi) }

            Spacer(Modifier.height(20.dp))
            Text(
                "© 2026 ${Constants.ORG_NAME}", color = TextLo, fontSize = 12.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
    if (showLicences) LicencesDialog { showLicences = false }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        PageHeader("Privacy policy", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text("Last updated ${Constants.PRIVACY_UPDATED}", color = TextLo, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            PrivacyPolicy.sections.forEach { (heading, body) ->
                Text(heading, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                Text(body, color = TextMid, fontSize = 13.sp, lineHeight = 19.sp)
            }
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { openUrl(ctx, Constants.PRIVACY_URL) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Text("View online", color = Lime)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

object PrivacyPolicy {
    val sections: List<Pair<String, String>> = listOf(
        "Who we are" to
            "DDM (DedSec Download Manager) is made by ${Constants.ORG_NAME} (\"we\"). " +
            "This policy explains what the app does with your information. Website: ${Constants.SITE_URL}.",
        "Information we collect" to
            "DDM itself has no account, no sign-in, no analytics and no crash-reporting service. " +
            "We do not collect or sell personal information, and what you download is never sent to us.",
        "Advertising" to
            "DDM is free and is paid for by ads served by Start.io. To show and measure ads, the Start.io SDK may collect " +
            "your device's advertising ID, IP address, device and app information and how you interact with ads, as described " +
            "in Start.io's own privacy policy (start.io). Where the law requires it, you are asked for consent before personalised " +
            "ads are shown. You can reset or delete your advertising ID in your phone's Google / privacy settings. " +
            "Ads never see the files, links or videos you download.",
        "Clipboard" to
            "If \"Check clipboard when DDM opens\" is on, DDM reads the text you last copied when you open the app, " +
            "or when you tap the DDM tile, notification shortcut or bubble, to find a link. This happens only on your device. " +
            "Clipboard text is never uploaded. You can turn this off in Settings.",
        "Downloads and network use" to
            "When you start a download, DDM connects directly to the website or server that hosts the file, the same way a browser does. " +
            "Those sites receive your IP address and normal browser information and are governed by their own privacy policies.",
        "Proxy and Tor" to
            "If you set a proxy or turn on Tor, your downloads go through that proxy or through the Tor network via the Orbot app. " +
            "Proxy details you enter are stored only on your device. We never see your traffic.",
        "Compression and tools" to
            "Video compression, ZIP / 7z creation, extraction and checksums run entirely on your phone. Files are never uploaded.",
        "Data usage, vault and scanner" to
            "DDM counts the data its downloads use (per day and per website) on your phone only. Vault files stay in DDM's private storage " +
            "and are unlocked with your phone's fingerprint, face or screen lock; DDM never sees your biometrics. " +
            "The camera is used only while you scan a QR code and no images are saved.",
        "Security checks" to
            "Link safety, checksum verification, the APK inspector and the metadata remover run on your phone. " +
            "Checking a link contacts only that link's server (and the servers it redirects to), like opening it in a browser. " +
            "When it looks for a published checksum it may request small files such as name.sha256 from the same server. " +
            "VirusTotal is used only if you add your own API key: DDM then sends the file's SHA-256 fingerprint — never the file " +
            "itself — to VirusTotal (a Google service with its own privacy policy). The APK inspector compares a downloaded APK with " +
            "the same app if it is installed; this list of apps never leaves your phone.",
        "Download booster" to
            "If you turn on \"Wi-Fi + mobile data together\", DDM also uses your mobile data for big downloads while you're on Wi-Fi, " +
                "up to the daily limit you choose. Your operator's data charges apply. Only DDM's downloads use it; it's off by default.",
        "Vault PIN, decoy and disguise" to
            "Your vault PIN and decoy PIN are never stored: only a salted, slow hash stays in DDM's private storage and is never " +
            "included in backups. Private downloads go straight into the vault and are not added to the gallery or media index. " +
            "The calculator disguise only changes DDM's launcher icon; download notifications still show DDM.",
        "History export" to
            "If you export your download history, DDM writes a file (links, names and dates) to the place you choose. " +
            "It is only shared if you share it.",
        "Torrents" to
            "When you download a torrent, DDM connects to other people sharing the same torrent (peers). " +
            "As with every BitTorrent app, your IP address is visible to those peers. DDM also shares the parts you have downloaded " +
            "with them while the torrent is active; you can limit upload speed in Settings.",
        "Files and storage" to
            "Downloaded files are saved on your device in Download/DDM. Your download list and settings are stored only inside the app " +
            "and are deleted when you uninstall it. Status saving reads only the WhatsApp statuses folder you choose, " +
            "and only to show and copy statuses you pick.",
        "Permissions" to
            "Internet and network state: to download. Notifications: to show progress and finished downloads. " +
            "Foreground service: to keep downloads running when the app is closed. " +
            "Storage (Android 10 only): to save into the Download folder. " +
            "Display over other apps: only for the optional floating bubble. " +
            "Ignore battery optimizations: only if you allow it, so downloads aren't stopped by the system. " +
            "Camera: only for the QR scanner. Alarms and start at boot: only for the scheduler. Biometrics: only to unlock the vault.",
        "Children" to
            "DDM is not directed at children under 13 and does not knowingly collect information from anyone.",
        "Your responsibility" to
            "Only download content you own or have permission to save. Respect copyright and the terms of the sites you use.",
        "Changes" to
            "If this policy changes, we will update the date above and publish the new version in the app and on our website.",
        "Contact" to
            "Questions about privacy: ${Constants.CONTACT_URL}",
    )
}

/** The notices DDM is required to carry, kept together and out of the way. */
private val LICENCES = listOf(
    "yt-dlp" to "Unlicense",
    "youtubedl-android" to "GPL-3.0",
    "FFmpeg" to "LGPL-2.1 / GPL-2.0",
    "libtorrent" to "BSD-3-Clause",
    "libtorrent4j" to "MIT",
    "OkHttp" to "Apache-2.0",
    "Coil" to "Apache-2.0",
    "ZXing Android Embedded" to "Apache-2.0",
    "AndroidX Media3" to "Apache-2.0",
    "Apache Commons Compress" to "Apache-2.0",
    "XZ for Java" to "0BSD",
    "AndroidX & Jetpack Compose" to "Apache-2.0",
)

@Composable
private fun LicencesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Lime) } },
        title = { Text("Licences", color = TextHi) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "DDM is built on these, with thanks. Each is used under its own licence.",
                    color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp),
                )
                LICENCES.forEach { (name, licence) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(name, color = TextMid, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(licence, color = TextLo, fontSize = 12.sp)
                    }
                }
            }
        },
    )
}
