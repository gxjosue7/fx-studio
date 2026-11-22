package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.state.DeckLoad
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjSort
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.ui.theme.Fx

/** DJ library: tracks the user added with the system file/folder picker, history and folders. */
@Composable
fun DjLibraryPanel(dj: DjController, actions: UiActions, loads: List<DeckLoad>, onClose: () -> Unit, onLoad: (Int, String) -> Unit) {
    val state by dj.state.collectAsState()
    val import by dj.import.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(DjSort.RECENT) }
    var tab by rememberSaveable { mutableIntStateOf(0) }  // 0 library, 1 history, 2 folders
    val list = remember(state.library, state.history, query, sort, tab) {
        when (tab) {
            1 -> {
                val byId = state.library.associateBy { it.id }
                DjLibrary.filter(state.history.mapNotNull { byId[it] }, query, sort).let { f ->
                    if (query.isBlank() && sort == DjSort.RECENT) state.history.mapNotNull { byId[it] } else f
                }
            }
            else -> DjLibrary.filter(state.library, query, sort)
        }
    }
    val addFiles = { actions.pickAudioFiles { uris -> dj.addFiles(uris.map { it.toString() }) } }
    val addFolder = { actions.pickFolder { uri -> dj.addFolder(uri.toString()) } }

    // The panel swallows every touch that its own controls do not use: nothing may reach the pads,
    // jogs or faders underneath (no involuntary actions while browsing).
    Column(Modifier.fillMaxSize().background(Color(0xF2080A0E))
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
            }
        }
        .padding(8.dp).testTag("dj_library_panel")) {
        Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("BIBLIOTECA (${state.library.size})", "HISTÓRICO", "PASTAS (${state.folders.size})").forEachIndexed { i, t ->
                Chip(t, tab == i) { tab = i }
            }
            Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel2).border(1.dp, Fx.Line, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Buscar título, artista ou álbum", color = Fx.TextFaint, fontSize = 12.sp)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = Fx.Text, fontSize = 13.sp),
                    cursorBrush = SolidColor(Fx.Cyan), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().testTag("dj_search"))
            }
            Chip("↕ ${sort.label}", false) { sort = DjSort.entries[(sort.ordinal + 1) % DjSort.entries.size] }
            Chip("+ ARQUIVOS", false, Fx.Cyan, Modifier.testTag("dj_add_files")) { addFiles() }
            Chip("+ PASTA", false, Fx.Cyan, Modifier.testTag("dj_add_folder")) { addFolder() }
            Chip("FECHAR ✕", false, Fx.TextDim, Modifier.testTag("dj_library_close")) { onClose() }
        }
        import?.let { im ->
            Spacer(Modifier.height(4.dp))
            Text(im.label, color = Fx.TextDim, fontSize = 11.sp)
            if (im.total > 0) LinearProgressIndicator(progress = { im.done / im.total.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Fx.Cyan)
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp), color = Fx.Cyan)
        }
        Spacer(Modifier.height(6.dp))
        if (tab == 2) {
            FolderList(dj, state.folders, state.library, addFolder)
        } else if (list.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(
                    when {
                        state.library.isEmpty() -> "A biblioteca está vazia"
                        tab == 1 -> "Nada tocado ainda"
                        else -> "Nenhuma faixa encontrada"
                    }, color = Fx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                if (state.library.isEmpty()) {
                    Text("Adicione músicas do celular pelo seletor do Android (MP3, M4A/AAC, FLAC, WAV, OGG, Opus).", color = Fx.TextDim, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Chip("+ ADICIONAR ARQUIVOS", false, Fx.Cyan) { addFiles() }
                        Chip("+ ADICIONAR PASTA", false, Fx.Cyan) { addFolder() }
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.id }) { e -> TrackRow(dj, e, loads, onLoad) }
            }
        }
    }
}

@Composable
private fun TrackRow(dj: DjController, e: DjTrackEntry, loads: List<DeckLoad>, onLoad: (Int, String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(44.dp).padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel).padding(horizontal = 10.dp)
        .testTag("dj_lib_row"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(e.title, color = Fx.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = buildList {
                if (e.artist.isNotBlank()) add(e.artist)
                if (e.durationMs > 0) add(DjLibrary.time(e.durationMs / 1000.0))
                if (e.bpm > 0f) add("%.1f BPM".format(e.bpm))
                if (e.playCount > 0) add("tocada ${e.playCount}×")
            }.joinToString(" · ")
            Text(meta, color = Fx.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        for (d in 0..1) {
            val on = loads[d].trackId == e.id
            val c = DjColors.deck[d]
            Box(Modifier.padding(start = 6.dp).size(width = 44.dp, height = 30.dp).clip(RoundedCornerShape(5.dp))
                .background(if (on) c else c.copy(alpha = 0.14f)).border(1.dp, c, RoundedCornerShape(5.dp))
                .clickable { onLoad(d, e.id) }.testTag("dj_load_${d}"), contentAlignment = Alignment.Center) {
                Text(if (d == 0) "A" else "B", color = if (on) Color.Black else c, fontSize = 13.sp, fontWeight = FontWeight.Black)
            }
        }
        Box {
            Text("⋮", color = Fx.TextDim, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp).clickable { menu = true }.padding(horizontal = 6.dp))
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Remover da biblioteca") }, onClick = { menu = false; dj.removeTrack(e.id) })
                if (e.bpm > 0f) DropdownMenuItem({ Text("Apagar BPM") }, onClick = { menu = false; dj.setTrackBpm(e.id, 0f) })
                DropdownMenuItem({ Text("BPM ×2") }, enabled = e.bpm in 40f..125f, onClick = { menu = false; dj.setTrackBpm(e.id, e.bpm * 2) })
                DropdownMenuItem({ Text("BPM ÷2") }, enabled = e.bpm >= 80f, onClick = { menu = false; dj.setTrackBpm(e.id, e.bpm / 2) })
            }
        }
    }
}

@Composable
private fun FolderList(dj: DjController, folders: List<String>, library: List<DjTrackEntry>, addFolder: () -> Unit) {
    if (folders.isEmpty()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Nenhuma pasta adicionada", color = Fx.Text, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Chip("+ ADICIONAR PASTA", false, Fx.Cyan) { addFolder() }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(folders, key = { it }) { f ->
            val count = library.count { it.folder == f }
            Row(Modifier.fillMaxWidth().height(44.dp).padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(folderName(f), color = Fx.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (count == 1) "1 faixa" else "$count faixas", color = Fx.TextDim, fontSize = 11.sp)
                }
                Chip("ATUALIZAR", false, Fx.Cyan) { dj.addFolder(f) }
                Spacer(Modifier.width(6.dp))
                Chip("REMOVER", false, Fx.Red) { dj.removeFolder(f) }
            }
        }
    }
}

/** Readable name of a tree URI ("primary:Music/Sets" → "Music/Sets"). */
private fun folderName(tree: String): String {
    val id = android.net.Uri.decode(tree.substringAfterLast("/tree/", tree))
    return id.substringAfter(':', id).ifBlank { id }
}

@Composable
private fun Chip(text: String, selected: Boolean, color: Color = Fx.Text, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(if (selected) Fx.Panel3 else Fx.Panel)
        .border(1.dp, if (selected) Fx.Text.copy(alpha = 0.6f) else color.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
        .clickable(onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (selected) Fx.Text else color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
