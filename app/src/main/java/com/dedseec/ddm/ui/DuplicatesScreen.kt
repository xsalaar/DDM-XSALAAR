package com.dedseec.ddm.ui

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.engine.Storage
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.Line
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import java.io.File

/** Finds identical files in Download/DDM. The newest copy of each is kept unless you choose otherwise. */
@Composable
fun DuplicatesScreen(vm: AppViewModel, onBack: () -> Unit) {
    val groups by vm.dupes.collectAsState()
    val progress by vm.dupeProgress.collectAsState()
    var selected by remember(groups) {
        mutableStateOf(groups.orEmpty().flatMap { g -> g.files.drop(1) }.map { it.absolutePath }.toSet())
    }
    LaunchedEffect(Unit) { if (groups == null) vm.scanDuplicates() }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Duplicate files", onBack) {
            androidx.compose.material3.TextButton(onClick = { vm.scanDuplicates() }) { Text("Scan again", color = Lime) }
        }
        if (progress >= 0f) {
            Column(Modifier.padding(20.dp)) {
                Text("Comparing files…", color = TextHi, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress }, color = Lime, trackColor = Line,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
        }
        val list = groups.orEmpty()
        val freeable: Long = list.flatMap { it.files }.filter { it.absolutePath in selected }.sumOf { it.length() }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            if (groups != null && list.isEmpty() && progress < 0f) {
                item { DCard { Text("No duplicates in Download/DDM.", color = TextLo) } }
            }
            items(list, key = { it.files.first().absolutePath }) { g ->
                DCard(Modifier.padding(bottom = 10.dp)) {
                    Text("${g.files.size} copies · ${Storage.formatBytes(g.size)} each", color = TextHi, fontWeight = FontWeight.Bold)
                    g.files.forEachIndexed { idx, f ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = f.absolutePath in selected,
                                onCheckedChange = { on ->
                                    selected = if (on) selected + f.absolutePath else selected - f.absolutePath
                                },
                                colors = CheckboxDefaults.colors(checkedColor = Lime, checkmarkColor = Color.Black),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(f.name + if (idx == 0) "  (newest)" else "", color = TextHi, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Storage.displayPath(f.parent), color = TextLo, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (list.isNotEmpty()) {
            Button(
                enabled = selected.isNotEmpty(),
                onClick = { vm.deleteDuplicates(selected.map { File(it) }) },
                modifier = Modifier.fillMaxWidth().padding(20.dp).height(52.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Bg),
            ) { Text("Delete selected · free ${Storage.formatBytes(freeable)}", fontWeight = FontWeight.ExtraBold) }
        }
    }
}
