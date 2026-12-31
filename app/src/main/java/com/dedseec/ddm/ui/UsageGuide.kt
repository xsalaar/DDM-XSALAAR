package com.dedseec.ddm.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dedseec.ddm.ui.theme.Amber
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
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
import kotlinx.coroutines.launch

/** One page of the guide: a big picture, a headline, a sentence, and how-to steps. */
private data class GuidePage(
    val icon: ImageVector,
    val accent: Color,
    val kicker: String,
    val title: String,
    val body: String,
    val steps: List<String>,
)

private val pages = listOf(
    GuidePage(
        Icons.Rounded.RocketLaunch, Lime, "WELCOME", "Download anything, faster",
        "DDM is a free download manager for files, videos, reels and torrents. This quick tour shows you everything in under a minute.",
        listOf(
            "Splits each file into up to 32 parts, so it downloads at full speed",
            "Pauses and resumes, even after a restart or a dropped connection",
            "No account, no ads, nothing about you is collected",
        ),
    ),
    GuidePage(
        Icons.Rounded.ContentPaste, Sky, "STEP 1", "Start a download",
        "There are three easy ways. Pick whichever you like.",
        listOf(
            "Copy a link anywhere, then open DDM. It finds the link and asks to download it",
            "In any app, tap Share › DDM (YouTube, Instagram, Chrome, Telegram…)",
            "Or paste a link on the Home screen and tap Download",
        ),
    ),
    GuidePage(
        Icons.Rounded.Download, Good, "STEP 2", "The download window",
        "Before anything downloads, DDM shows you what you're getting, so you stay in control.",
        listOf(
            "Rename the file and choose the folder it's saved in",
            "Start now, add it paused, or schedule it for later",
            "Link check warns you about fake or unsafe sites",
            "X-ray shows what's inside a ZIP, RAR, 7z, APK or torrent before you download it",
        ),
    ),
    GuidePage(
        Icons.Rounded.OndemandVideo, Rose, "VIDEOS", "Videos, reels & music",
        "Share a video from YouTube, Instagram, Facebook, TikTok, X and 1,000+ other sites.",
        listOf(
            "Choose a quality (4K, 1080p, 720p…) or Audio only (MP3)",
            "The window opens straight away. Tap Download for the best quality, or wait a moment for every option",
            "TikTok videos are saved without the watermark",
            "Private reel? Log in once in DDM's browser, then try again",
        ),
    ),
    GuidePage(
        Icons.Rounded.Public, Amber, "BROWSER", "Browse & grab",
        "DDM has its own browser. Any video playing on the page can be saved.",
        listOf(
            "Open the Browser tab, go to a page and play the video",
            "Tap Grab media to save what's playing",
            "Using Chrome? Turn on Settings › Browser downloads and DDM catches its downloads",
        ),
    ),
    GuidePage(
        Icons.Rounded.Hub, Orchid, "TORRENTS", "Torrents built in",
        "Open magnet links and .torrent files directly. You don't need another app.",
        listOf(
            "Tap a magnet link, or share a .torrent file to DDM",
            "Pick which files you want before it starts",
            "Turn on sequential mode to play videos while they download",
        ),
    ),
    GuidePage(
        Icons.Rounded.Lock, Sky, "YOUR FILES", "Play, protect, organise",
        "Everything you download is in the Files tab, sorted by type.",
        listOf(
            "Built-in player for videos and music, with picture-in-picture",
            "Private vault: hide files behind your fingerprint or PIN",
            "Tools: extract, compress, check checksums, remove photo location data",
            "Status saver keeps WhatsApp statuses",
        ),
    ),
    GuidePage(
        Icons.Rounded.Tune, Lime, "PRO TIPS", "Make it yours",
        "All of these are in Settings when you need them.",
        listOf(
            "Speed limit, Wi-Fi only, and how many downloads run at once",
            "Scheduler: download overnight, only while charging",
            "Proxy or Tor for privacy, and a custom user agent for picky sites",
            "Tap \"How to use DDM\" in Settings to see this guide again",
        ),
    ),
)

/** Shown once, the first time DDM opens after installing (after the welcome screen). */
object UsageGuidePrompt {
    private const val PREFS = "ddm_guide"
    private const val KEY = "shown_v1"
    fun shouldShow(ctx: Context) = !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun markShown(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
}

@Composable
fun UsageGuide(onDone: () -> Unit) {
    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val pager = rememberPagerState { pages.size }
        val scope = rememberCoroutineScope()
        val last = pager.currentPage == pages.lastIndex
        BackHandler(enabled = pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }

        Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxSize().widthIn(max = 560.dp).statusBarsPadding().navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Top bar: progress text and Skip
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${pager.currentPage + 1} / ${pages.size}", color = TextLo, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (!last) TextButton(onClick = onDone) { Text("Skip", color = TextMid, fontWeight = FontWeight.Bold) }
                    else Spacer(Modifier.height(48.dp))
                }

                HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                    GuidePageView(pages[index])
                }

                // Dots
                Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.forEachIndexed { i, p ->
                        val on = i == pager.currentPage
                        val w by animateDpAsState(if (on) 26.dp else 8.dp, label = "dot")
                        val c by animateColorAsState(if (on) p.accent else LineHi, label = "dotColor")
                        Box(Modifier.height(8.dp).width(w).clip(CircleShape).background(c))
                    }
                }

                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (pager.currentPage > 0) {
                        TextButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) {
                            Text("Back", color = TextMid, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                        colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Color.Black),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.height(52.dp).widthIn(min = 150.dp),
                    ) {
                        Text(if (last) "Get started" else "Next", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun GuidePageView(p: GuidePage) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(18.dp))
        val glow = rememberInfiniteTransition(label = "glow")
        val s by glow.animateFloat(
            1f, 1.06f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glowScale",
        )
        Box(
            Modifier.size(170.dp).scale(s).clip(CircleShape)
                .background(Brush.radialGradient(listOf(p.accent.copy(alpha = 0.28f), Color.Transparent))),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(104.dp).clip(RoundedCornerShape(32.dp))
                    .background(Brush.linearGradient(listOf(p.accent.copy(alpha = 0.95f), p.accent.copy(alpha = 0.55f))))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(32.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(p.icon, null, tint = Color.Black.copy(alpha = 0.85f), modifier = Modifier.size(54.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(p.kicker, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        Spacer(Modifier.height(6.dp))
        Text(p.title, color = TextHi, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, lineHeight = 32.sp)
        Spacer(Modifier.height(10.dp))
        Text(p.body, color = TextMid, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).border(1.dp, Line, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            p.steps.forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier.size(24.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) { Text("${i + 1}", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                    Spacer(Modifier.width(12.dp))
                    Text(step, color = TextHi, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
