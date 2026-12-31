package com.dedseec.ddm.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dedseec.ddm.Constants
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

/** The three places to follow DedSec, in the order shown. */
private data class Social(
    val name: String,
    val action: String,
    val handle: String,
    val url: String,
    val icon: ImageVector?,
    val letter: String?,
    val brush: Brush,
)

private val socials = listOf(
    Social("YouTube", "Subscribe", "@TheDedSec1", Constants.YOUTUBE_URL, Icons.Rounded.PlayArrow, null,
        Brush.linearGradient(listOf(Color(0xFFFF3B30), Color(0xFFCC0000)))),
    Social("Instagram", "Follow", "@ii__dedsec", Constants.INSTAGRAM_URL, Icons.Rounded.PhotoCamera, null,
        Brush.linearGradient(listOf(Color(0xFFFEDA75), Color(0xFFFA7E1E), Color(0xFFD62976), Color(0xFF962FBF), Color(0xFF4F5BD5)))),
    Social("Facebook", "Follow", "officialdedsec", Constants.FACEBOOK_URL, null, "f",
        Brush.linearGradient(listOf(Color(0xFF1877F2), Color(0xFF0B5FCC)))),
)

/**
 * Shown once, the first time DDM opens after it is installed (after the welcome screen). Never again
 * on its own; About keeps the same three buttons for later.
 */
object FollowPrompt {
    private const val PREFS = "ddm_follow"
    private const val KEY_SHOWN = "shown_v1"

    fun shouldShow(ctx: Context): Boolean =
        !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SHOWN, false)

    fun markShown(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHOWN, true).apply()
    }
}

/** Opens a profile in its app when installed (YouTube, Instagram, Facebook all accept their web links), else the browser. */
private fun openSocial(ctx: Context, url: String) {
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
fun FollowUsDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tapped by remember { mutableStateOf(setOf<String>()) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 22.dp).fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Card)
                .border(1.dp, Line, RoundedCornerShape(28.dp))
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val pulse = rememberInfiniteTransition(label = "heart")
            val s by pulse.animateFloat(
                initialValue = 1f, targetValue = 1.14f,
                animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "heartScale",
            )
            Box(
                Modifier.size(72.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Lime.copy(alpha = 0.35f), Color.Transparent))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Favorite, null, tint = Lime, modifier = Modifier.size(40.dp).scale(s))
            }
            Spacer(Modifier.height(10.dp))
            Text("Enjoying DDM? Support us", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "DDM is 100% free, with no ads. It's made by a small team in our spare time. " +
                    "A follow or a subscribe costs you nothing, and it's what keeps us going and building more free tools.",
                color = TextMid, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                socials.forEach { sc ->
                    SocialButton(sc, done = sc.name in tapped) {
                        tapped = tapped + sc.name
                        openSocial(ctx, sc.url)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                if (tapped.isEmpty()) "Your one follow means a lot to us ❤" else "Thank you! You're awesome ❤",
                color = if (tapped.isEmpty()) TextLo else Lime, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onClose) {
                Text(if (tapped.isEmpty()) "Maybe later" else "Done", color = TextMid, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SocialButton(sc: Social, done: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(CardHi)
            .border(1.dp, if (done) Lime.copy(alpha = 0.6f) else Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(sc.brush), contentAlignment = Alignment.Center) {
            if (sc.icon != null) Icon(sc.icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
            else Text(sc.letter ?: "", color = Color.White, fontWeight = FontWeight.Black, fontSize = 26.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(sc.name, color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Text(sc.handle, color = TextLo, fontSize = 12.sp)
        }
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(if (done) Lime.copy(alpha = 0.15f) else Lime)
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (done) "Thanks!" else sc.action, color = if (done) Lime else Color.Black, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                if (!done) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.ArrowForward, null, tint = Color.Black, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

/** Opens the usage guide again (About and Settings). */
@Composable
fun HowToUseCard(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(CardHi)
            .border(1.dp, Line, shape)
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.MenuBook, null, tint = Lime, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("How to use DDM", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Text("A one-minute tour of every feature.", color = TextLo, fontSize = 12.sp)
        }
        Text("Open", color = Lime, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
    if (open) UsageGuide(onDone = { open = false })
}

/** The same three buttons as a card, for About and Settings. */
@Composable
fun FollowUsCard(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(CardHi)
            .border(1.dp, Lime.copy(alpha = 0.5f), shape)
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Favorite, null, tint = Lime, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Support DDM", color = TextHi, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Text("Follow us on YouTube, Instagram and Facebook.", color = TextLo, fontSize = 12.sp)
        }
        Text("Follow", color = Lime, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
    if (open) FollowUsDialog(onClose = { open = false })
}
