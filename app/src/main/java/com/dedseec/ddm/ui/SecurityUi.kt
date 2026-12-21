package com.dedseec.ddm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.engine.ApkReport
import com.dedseec.ddm.engine.Finding
import com.dedseec.ddm.engine.LinkCheck
import com.dedseec.ddm.engine.LinkReport
import com.dedseec.ddm.engine.Risk
import com.dedseec.ddm.engine.worst
import com.dedseec.ddm.ui.theme.Amber
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Good
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.Rose
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

fun riskColor(r: Risk): Color = when (r) {
    Risk.SAFE -> Good
    Risk.INFO -> Sky
    Risk.CAUTION -> Amber
    Risk.DANGER -> Rose
}

fun riskIcon(r: Risk): ImageVector = when (r) {
    Risk.SAFE, Risk.INFO -> Icons.Rounded.GppGood
    Risk.CAUTION -> Icons.Rounded.GppMaybe
    Risk.DANGER -> Icons.Rounded.GppBad
}

fun riskLabel(r: Risk): String = when (r) {
    Risk.SAFE -> "Looks safe"
    Risk.INFO -> "Looks safe · notes"
    Risk.CAUTION -> "Be careful"
    Risk.DANGER -> "Dangerous"
}

@Composable
fun FindingRow(f: Finding) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(riskColor(f.risk)))
        Spacer(Modifier.width(8.dp))
        Text(f.text, color = TextMid, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** Compact link-safety card: verdict, real destination, certificate, and every finding. */
@Composable
fun LinkSafetyCard(report: LinkReport?, loading: Boolean, startExpanded: Boolean = false) {
    var expanded by remember(report) { mutableStateOf(startExpanded || (report?.risk ?: Risk.SAFE) >= Risk.CAUTION) }
    val risk = report?.risk ?: Risk.SAFE
    val color = if (report == null) TextLo else riskColor(risk)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHi)
            .border(1.dp, if (report != null && risk >= Risk.CAUTION) color else Line, RoundedCornerShape(12.dp))
            .clickable(enabled = report != null) { expanded = !expanded }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 2.dp)
            else Icon(riskIcon(risk), null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (loading) "Checking link safety…" else if (report == null) "Link not checked" else riskLabel(risk),
                    color = TextHi, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                )
                report?.let { r ->
                    val sub = listOfNotNull(
                        if (r.finalUrl.startsWith("https", true)) "HTTPS" else if (r.finalUrl.startsWith("http", true)) "Not encrypted" else null,
                        r.cert?.issuer?.let { "cert by $it" },
                        if (r.hops.size > 1) "${r.hops.size - 1} redirect${if (r.hops.size > 2) "s" else ""}" else null,
                    ).joinToString(" · ")
                    if (sub.isNotBlank()) Text(sub, color = TextLo, fontSize = 11.sp)
                }
            }
            if (report != null) Text(if (expanded) "Less" else "Details", color = Lime, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        if (expanded && report != null) {
            Spacer(Modifier.padding(top = 6.dp))
            report.findings.forEach { FindingRow(it) }
            if (report.hops.size > 1) {
                Text("ROUTE", color = TextLo, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 8.dp))
                report.hops.forEach { h ->
                    Text("${h.code}  ${h.url}", color = TextMid, fontFamily = Mono, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text("DESTINATION", color = TextLo, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 8.dp))
                Text(report.finalUrl, color = TextMid, fontFamily = Mono, fontSize = 10.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            report.cert?.let { c ->
                Text("CERTIFICATE", color = TextLo, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 8.dp))
                Text("${c.subject} · issued by ${c.issuer}", color = TextMid, fontSize = 11.sp)
                Text("Valid until ${LinkCheck.formatDate(c.validUntil)} · ${c.tls}", color = TextLo, fontSize = 11.sp)
            }
        }
    }
}

@Composable
fun ApkReportCard(r: ApkReport) {
    val worst = r.findings.worst()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHi).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(riskIcon(worst), null, tint = riskColor(worst), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(r.appName, color = TextHi, fontWeight = FontWeight.Bold)
                Text("${r.packageName} · ${r.version}", color = TextLo, fontSize = 11.sp, fontFamily = Mono)
            }
        }
        Spacer(Modifier.padding(top = 4.dp))
        r.findings.forEach { FindingRow(it) }
        Text("SIGNED BY", color = TextLo, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 8.dp))
        Text(r.signerName, color = TextMid, fontSize = 11.sp)
        r.signers.forEach { Text("SHA-256 $it", color = TextLo, fontFamily = Mono, fontSize = 9.sp) }
        Text("Android ${r.minSdk}+ (API) · targets API ${r.targetSdk}", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        if (r.permissions.isNotEmpty()) {
            Text("PERMISSIONS · ${r.permissions.size}", color = TextLo, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                r.permissions.take(40).forEach { (p, dangerous) ->
                    Text(
                        (if (dangerous) "● " else "○ ") + p.substringAfterLast('.'),
                        color = if (dangerous) Amber else TextLo, fontSize = 11.sp, fontFamily = Mono,
                    )
                }
                if (r.permissions.size > 40) Text("+${r.permissions.size - 40} more", color = TextLo, fontSize = 11.sp)
            }
        }
    }
}

/** Selectable chip that toggles on / off (conditions). */
@Composable
fun ToggleChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        (if (on) "✓ " else "") + label,
        color = if (on) Color.Black else TextHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Lime else CardHi)
            .border(1.dp, if (on) Lime else Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
