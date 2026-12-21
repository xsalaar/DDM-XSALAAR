package com.dedseec.ddm.ads

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.Text
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.TextLo

/**
 * The ad in the layout.
 *
 * Takes up no room at all when there is nothing to show - no placeholder, no gap, no "advertisement"
 * label hanging over empty space. A list with ads switched off looks exactly like one that never had
 * them.
 */
@Composable
fun AdSlot(
    slot: Slot,
    modifier: Modifier = Modifier,
    labelled: Boolean = true,
) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity ?: return
    // Recomposes when consent is answered, so the first ad appears without needing a screen change.
    val consent by Ads.consent.collectAsState()
    if (!consent.resolved) return

    val view = remember(slot, consent) { Ads.inlineView(activity, slot) } ?: return

    DisposableEffect(view) {
        onDispose {
            // The network owns the view; detaching keeps it from leaking the activity.
            (view.parent as? android.view.ViewGroup)?.removeView(view)
        }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (labelled) {
            Text(
                "Sponsored",
                color = TextLo,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Card)
                .border(1.dp, Line, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Whether a native ad belongs at this position in a list.
 *
 * Never before [after] real rows, so a short list has none at all, and never closer together than
 * [every]. A list of three downloads should not be a third advertising.
 */
fun nativeAdAt(index: Int, total: Int, after: Int = 4, every: Int = 8): Boolean {
    if (total < after + 2) return false
    if (index < after) return false
    return (index - after) % every == 0
}
