package com.dedseec.ddm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.engine.Links
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.engine.XEntry
import com.dedseec.ddm.engine.XRay
import com.dedseec.ddm.engine.XRayResult
import com.dedseec.ddm.ui.theme.Amber
import com.dedseec.ddm.ui.theme.CardHi
import com.dedseec.ddm.ui.theme.Danger
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.Sky
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import kotlinx.coroutines.CancellationException

/** Rows drawn at once; the rest are reached with the filter. Keeps a 5,000-file archive smooth. */
private const val SHOW_ROWS = 300

private sealed interface XState {
    data object Idle : XState
    data object Loading : XState
    data class Done(val result: XRayResult) : XState
    data class Failed(val message: String) : XState
}

/**
 * X-ray in the download popup: tap to see what's inside before anything is downloaded.
 *
 * Only the file's table of contents is fetched (see [XRay]), so this is cheap even for huge archives.
 * It never starts on its own: the user asks for it, because magnets and slow servers can take a while.
 */
@Composable
fun XRayPanel(
    url: String,
    name: String,
    mime: String?,
    type: Links.Type,
    size: Long,
    resumable: Boolean,
    headers: Map<String, String>,
) {
    val kind = remember(name, mime, type) { XRay.kindFor(name, mime, type) } ?: return
    var state by remember(url) { mutableStateOf<XState>(XState.Idle) }
    // Opens by itself (it only reads the file's table of contents, a few small requests). A magnet asks
    // the torrent network and can take a minute, so that one waits for a tap.
    var attempt by remember(url) { mutableIntStateOf(if (kind == XRay.Kind.MAGNET) 0 else 1) }
    // Folding the panel away keeps the answer, so opening it again doesn't fetch twice.
    var cached by remember(url) { mutableStateOf<XRayResult?>(null) }

    LaunchedEffect(url, attempt) {
        if (attempt == 0) return@LaunchedEffect
        state = XState.Loading
        state = try {
            XState.Done(XRay.inspect(url, name, mime, type, size, resumable, headers).also { cached = it })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            XState.Failed((e.message ?: "Couldn't look inside this file.").take(240))
        }
    }

    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(CardHi).border(1.dp, if (state is XState.Done) Lime else Line, shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = state !is XState.Loading) {
                    when (state) {
                        is XState.Done -> state = XState.Idle         // fold it away again
                        else -> cached?.let { state = XState.Done(it) } ?: attempt++
                    }
                }
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Visibility, null, tint = Lime, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("X-RAY", color = Lime, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                Text(
                    when (state) {
                        XState.Idle -> "Look inside this ${XRay.label(kind)} before downloading"
                        XState.Loading -> if (kind == XRay.Kind.MAGNET) "Asking peers for the file list… (up to a minute)" else "Reading the table of contents…"
                        is XState.Done -> "Tap to hide"
                        is XState.Failed -> "Tap to try again"
                    },
                    color = TextMid, fontSize = 12.sp,
                )
            }
            if (state is XState.Loading) CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 2.dp)
        }

        when (val s = state) {
            is XState.Failed -> Text(s.message, color = Danger, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
            is XState.Done -> XRayBody(s.result)
            else -> Unit
        }
    }
}

@Composable
private fun XRayBody(r: XRayResult) {
    var filter by remember(r) { mutableStateOf("") }
    var biggestFirst by remember(r) { mutableStateOf(false) }

    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        // Summary line
        val summary = buildList {
            add(r.format)
            if (r.files > 0) add("${r.files} file${if (r.files == 1) "" else "s"}")
            if (r.folders > 0) add("${r.folders} folder${if (r.folders == 1) "" else "s"}")
            if (r.totalSize > 0) add(Storage.formatBytes(r.totalSize) + " unpacked")
        }.joinToString(" · ")
        Text(summary + if (r.truncated) " (more not shown)" else "", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        if (r.bytesRead > 0) {
            Text("Read only ${Storage.formatBytes(r.bytesRead)} to find this out.", color = TextLo, fontSize = 11.sp)
        }

        r.warnings.forEach { w ->
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Warning, null, tint = Amber, modifier = Modifier.size(16.dp).padding(top = 1.dp))
                Spacer(Modifier.width(6.dp))
                Text(w, color = Amber, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }

        if (r.details.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            r.details.forEach { (k, v) ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text(k, color = TextLo, fontSize = 12.sp, modifier = Modifier.width(120.dp))
                    Text(v, color = TextHi, fontSize = 12.sp)
                }
            }
        }

        r.notes.forEach { n -> Text(n, color = TextLo, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp)) }

        if (r.entries.isEmpty()) return@Column

        Spacer(Modifier.height(6.dp))
        if (r.entries.size > 12) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it.take(80) },
                    placeholder = { Text("Filter files", fontSize = 12.sp) }, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = TextHi),
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                        focusedTextColor = TextHi, unfocusedTextColor = TextHi,
                    ),
                )
                Text(
                    if (biggestFirst) "Largest" else "In order",
                    color = Lime, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { biggestFirst = !biggestFirst }.padding(8.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
        }

        val shown = remember(r, filter, biggestFirst) {
            val q = filter.trim()
            var list = if (q.isEmpty()) r.entries else r.entries.filter { it.path.contains(q, ignoreCase = true) }
            if (biggestFirst) list = list.filter { !it.dir }.sortedByDescending { it.size }
            list
        }
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
            shown.take(SHOW_ROWS).forEach { e -> EntryRow(e) }
            if (shown.size > SHOW_ROWS) {
                Text("+ ${shown.size - SHOW_ROWS} more — use the filter to find one", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }
            if (shown.isEmpty()) Text("Nothing matches.", color = TextLo, fontSize = 12.sp)
        }
    }
}

@Composable
private fun EntryRow(e: XEntry) {
    val trimmed = e.path.trimEnd('/')
    val fileName = trimmed.substringAfterLast('/')
    val folder = trimmed.substringBeforeLast('/', "")
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (e.dir) {
            Icon(Icons.Rounded.Folder, null, tint = Sky, modifier = Modifier.size(22.dp))
        } else {
            FileTypeIcon(fileType(fileName), null, size = 30)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(fileName.ifBlank { trimmed }, color = TextHi, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (folder.isNotEmpty()) Text(folder, color = TextLo, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (e.encrypted) Icon(Icons.Rounded.Lock, "Password-protected", tint = Amber, modifier = Modifier.size(14.dp))
        if (!e.dir) {
            Spacer(Modifier.width(6.dp))
            Text(if (e.size >= 0) Storage.formatBytes(e.size) else "—", color = TextMid, fontFamily = Mono, fontSize = 11.sp)
        }
    }
}
