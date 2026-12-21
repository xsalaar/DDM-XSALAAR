package com.dedseec.ddm.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

/** Data used by DDM: last 7 days (Wi-Fi vs mobile) and top websites. */
@Composable
fun StatsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val u by vm.usage.collectAsState()
    LaunchedEffect(Unit) { vm.refreshUsage() }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Data usage", onBack) {
            TextButton(onClick = { vm.resetUsage() }) { Text("Reset", color = Danger) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Today", Storage.formatBytes(u.days.lastOrNull()?.total ?: 0), Modifier.weight(1f))
                Tile("Wi-Fi", Storage.formatBytes(u.wifiTotal), Modifier.weight(1f))
                Tile("Mobile", Storage.formatBytes(u.mobileTotal), Modifier.weight(1f))
            }

            SectionTitle("Last 7 days")
            DCard {
                val max = (u.days.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L).toFloat()
                Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                    val n = u.days.size.coerceAtLeast(1)
                    val slot = size.width / n
                    val bw = slot * 0.55f
                    u.days.forEachIndexed { i, d ->
                        val x = i * slot + (slot - bw) / 2
                        val hw = size.height * (d.wifi / max)
                        val hm = size.height * (d.mobile / max)
                        drawRoundRect(Lime, Offset(x, size.height - hw), Size(bw, hw), CornerRadius(4f, 4f))
                        drawRoundRect(Sky, Offset(x, size.height - hw - hm), Size(bw, hm), CornerRadius(4f, 4f))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    u.days.forEach { d ->
                        Text(d.day.takeLast(5), color = TextLo, fontSize = 10.sp, modifier = Modifier.weight(1f))
                    }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(Lime))
                    Text("  Wi-Fi   ", color = TextMid, fontSize = 12.sp)
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(Sky))
                    Text("  Mobile data", color = TextMid, fontSize = 12.sp)
                }
            }

            SectionTitle("Top websites")
            DCard {
                if (u.sites.isEmpty()) Text("No downloads counted yet.", color = TextLo, fontSize = 13.sp)
                val top = (u.sites.firstOrNull()?.second ?: 1L).coerceAtLeast(1L).toFloat()
                u.sites.forEach { (site, bytes) ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(site, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(Storage.formatBytes(bytes), color = TextMid, fontFamily = Mono, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { bytes / top }, color = Lime, trackColor = Line,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    )
                }
            }
            Text(
                "Counted on this phone only. Includes files, videos and torrents downloaded by DDM.",
                color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    DCard(modifier) {
        Text(label, color = TextLo, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(value, color = TextHi, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
    }
}
