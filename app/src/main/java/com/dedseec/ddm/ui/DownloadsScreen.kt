package com.dedseec.ddm.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.data.DownloadTask
import com.dedseec.ddm.data.TaskKind
import com.dedseec.ddm.data.TaskState
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.dedseec.ddm.ads.nativeAdAt
import com.dedseec.ddm.ads.Slot
import com.dedseec.ddm.ads.AdSlot
import androidx.compose.foundation.lazy.itemsIndexed

private val statusTabs = listOf("All", "Unfinished", "Finished", "Failed")
private val categoryTabs = listOf("All types") + Storage.categories

private fun categoryOf(t: DownloadTask): String =
    if (t.kind == TaskKind.TORRENT) "Torrents"
    else if (t.convertTo != null) "Audio"
    else if (t.kind == TaskKind.MEDIA && t.filePath == null) "Videos"
    else Storage.categoryFor(t.filePath ?: t.fileName ?: t.title)

@Composable
fun DownloadsScreen(vm: AppViewModel) {
    val tasks by vm.tasks.collectAsState()
    var status by rememberSaveable { mutableIntStateOf(0) }
    var category by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportHistory(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importHistory(uri)
    }

    val shown = tasks.filter { t ->
        val okStatus = when (statusTabs[status]) {
            "Unfinished" -> t.isUnfinished
            "Finished" -> t.state == TaskState.DONE || t.state == TaskState.SEEDING
            "Failed" -> t.state == TaskState.FAILED
            else -> true
        }
        val okCat = category == 0 || categoryOf(t) == categoryTabs[category]
        val okQuery = query.isBlank() || t.title.contains(query, true) || t.url.contains(query, true)
        okStatus && okCat && okQuery
    }.sortedByDescending { it.createdAt }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Files", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    Text("${tasks.size} downloads · saved in Download/DDM", color = TextLo, fontSize = 12.sp)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More", tint = TextMid) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Export history", color = TextHi) }, onClick = {
                            menu = false
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                            exportLauncher.launch("DDM_history_$stamp.json")
                        })
                        DropdownMenuItem(text = { Text("Import history", color = TextHi) }, onClick = {
                            menu = false
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        })
                        DropdownMenuItem(text = { Text("Start all", color = TextHi) }, onClick = { menu = false; vm.resumeAll() })
                        DropdownMenuItem(text = { Text("Stop all", color = TextHi) }, onClick = { menu = false; vm.pauseAll() })
                        DropdownMenuItem(text = { Text("Clear finished from list", color = TextHi) }, onClick = { menu = false; vm.clearFinished() })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search downloads", color = TextLo) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = TextLo) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Lime, unfocusedBorderColor = LineHi, cursorColor = Lime,
                    focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedContainerColor = Card, unfocusedContainerColor = Card,
                ),
            )
            Spacer(Modifier.height(12.dp))
            ChipRow(statusTabs.map { label ->
                val n = when (label) {
                    "Unfinished" -> tasks.count { it.isUnfinished }
                    "Finished" -> tasks.count { it.state == TaskState.DONE || it.state == TaskState.SEEDING }
                    "Failed" -> tasks.count { it.state == TaskState.FAILED }
                    else -> tasks.size
                }
                "$label $n"
            }, status) { status = it }
            Spacer(Modifier.height(8.dp))
            ChipRow(categoryTabs, category) { category = it }
            Spacer(Modifier.height(12.dp))
        }
        if (shown.isEmpty()) {
            item {
                DCard {
                    Text("Nothing here", color = TextHi, fontWeight = FontWeight.Bold)
                    Text("Downloads matching this filter show up here.", color = TextLo, fontSize = 13.sp)
                }
            }
        }
        itemsIndexed(shown, key = { _, t -> t.id }) { index, t ->
            Box(Modifier.padding(bottom = 10.dp)) { TaskRow(t, vm) }
            // A card between rows, never before the fourth and never in a short list - see nativeAdAt.
            if (nativeAdAt(index, shown.size)) AdSlot(Slot.LIST_NATIVE)
        }
        // The strip at the end of the list, where it is out of the way of the downloads themselves.
        item { AdSlot(Slot.LIST_BANNER) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
