package com.dedseec.ddm.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.Constants
import com.dedseec.ddm.R
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Animated brand intro shown after the system splash on a fresh launch. */
@Composable
fun SplashIntro(onDone: () -> Unit) {
    val scale = remember { Animatable(0.7f) }
    val fade = remember { Animatable(0f) }
    val bar = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch { scale.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
        launch { fade.animateTo(1f, tween(500)) }
        bar.animateTo(1f, tween(1300, easing = FastOutSlowInEasing))
        delay(150)
        onDone()
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(
            Modifier.align(Alignment.Center).alpha(fade.value),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
                tint = Color.Unspecified, modifier = Modifier.size(180.dp).scale(scale.value),
            )
            Text("DDM", color = TextHi, fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Spacer(Modifier.height(4.dp))
            Text("Download anything. Fast.", color = TextLo, fontSize = 15.sp)
            Spacer(Modifier.height(28.dp))
            Box(Modifier.width(140.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Line)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(bar.value).clip(RoundedCornerShape(2.dp)).background(Lime))
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp).alpha(fade.value),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("by", color = TextLo, fontSize = 12.sp)
            Text(Constants.ORG_NAME, color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}
