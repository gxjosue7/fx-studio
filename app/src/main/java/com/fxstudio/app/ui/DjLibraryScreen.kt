package com.fxstudio.app.ui

import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.state.DeckLoad
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjKeys
import com.fxstudio.app.state.DjSort
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Drop target key: "no folder". */
private const val DROP_NONE = ""
/** Drop target key: a folder that does not exist yet (asks for its name). */
private const val DROP_NEW = "\u0001new"

private class Drag(val id: String, val title: String)

private sealed interface NameDialog {
    data class RenameTrack(val id: String, val current: String) : NameDialog
    data class RenameFolder(val key: String, val current: String) : NameDialog
    /** New folder; [then] = tracks to file in it as soon as it exists. */
    data class NewFolder(val then: List<String>) : NameDialog
}

/**
 * The DJ library: the tracks the user added with the Android picker, in folders of their own.
 * One panel for both places it lives in: over the decks in the DJ Mode ([onClose] given) and as the
 * Biblioteca tab outside it ([onClose] null).
 *
 * - swipe a track to the right: it goes to the deck that is not playing (never cuts the live one);
 * - press and hold, then drag onto a folder: files it there;
 * - TODOS / PASTAS / ARQUIVOS: folders and loose tracks, only folders, only tracks.
 */
@Composable
fun DjLibraryPanel(dj: DjController, actions: UiActions, loads: List<DeckLoad>, onClose: (() -> Unit)?, onLoad: (Int, String) -> Unit) {
    val state by dj.state.collectAsState()
    val import by dj.import.collectAsState()
    val preState by dj.preAnalysis.collectAsState()
    val message by dj.message.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(DjSort.RECENT) }
    var tab by rememberSaveable { mutableIntStateOf(0) }  // 0 library, 1 history
    var filter by rememberSaveable { mutableStateOf(DjLibrary.Filter.ALL) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<NameDialog?>(null) }
    var moving by remember { mutableStateOf<List<String>?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }

    // a folder that no longer exists (removed) closes
    LaunchedEffect(state.collections, state.folders, open) { open?.let { if (!DjLibrary.isFolderKey(state, it)) open = null } }
    PlatformBackHandler(enabled = open != null) { open = null }

    val items = remember(state.library, state.collections, state.folders, state.folderNames, state.history, query, sort, tab, filter, open) {
        if (tab == 1) {
            val byId = state.library.associateBy { it.id }
            val h = state.history.mapNotNull { byId[it] }
            (if (query.isBlank() && sort == DjSort.RECENT) h else DjLibrary.filter(h, query, sort)).map { DjLibrary.Item.Track(it) }
        } else DjLibrary.browse(state, filter, query, sort, open)
    }
    val addFiles = { actions.pickAudioFiles { uris -> dj.addFiles(uris.map { it.toString() }) } }
    val addFolder = { actions.pickFolder { uri -> dj.addFolder(uri.toString()) } }

    // drag and drop (everything in root coordinates)
    var drag by remember { mutableStateOf<Drag?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    var hover by remember { mutableStateOf<String?>(null) }
    val dropRects = remember { HashMap<String, Rect>() }
    var panelOrigin by remember { mutableStateOf(Offset.Zero) }
    fun targetAt(p: Offset): String? = dropRects.entries.firstOrNull { it.value.contains(p) }?.key
    fun fileIn(ids: List<String>, key: String) {
        if (key == DROP_NEW) { dialog = NameDialog.NewFolder(ids); return }
        dj.moveTracks(ids, if (key == DROP_NONE) null else key)
        dj.showMessage(if (key == DROP_NONE) "Fora de qualquer pasta" else "Movida para “${DjLibrary.folderName(state, key)}”")
    }

    // short notices (a track went to a deck, a folder was created...)
    LaunchedEffect(message) { if (message != null) { delay(2500); dj.consumeMessage() } }

    val overlay = onClose != null
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 640.dp
        Box(Modifier.fillMaxSize().onGloballyPositioned { panelOrigin = it.positionInRoot() }) {
            Column(
                Modifier.fillMaxSize()
                    .then(if (overlay) Modifier.background(Color(0xF2080A0E)).pointerInput(Unit) {
                        // The overlay swallows every touch its own controls do not use: nothing may reach
                        // the pads, jogs or faders underneath (no involuntary actions while browsing).
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                        }
                    } else Modifier)
                    .padding(8.dp).testTag("dj_library_panel"),
            ) {
                // ---- header
                val head = Modifier.height(32.dp)
                Row(
                    if (compact) head.fillMaxWidth().horizontalScroll(rememberScrollState()) else head.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("BIBLIOTECA (${state.library.size})", "HISTÓRICO").forEachIndexed { i, t ->
                        Chip(t, tab == i) { tab = i; if (i == 1) open = null }
                    }
                    Box(
                        (if (compact) Modifier.width(170.dp) else Modifier.weight(1f)).height(30.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel2)
                            .border(1.dp, Fx.Line, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) Text("Buscar título, artista ou álbum", color = Fx.TextFaint, fontSize = 12.sp, maxLines = 1)
                        BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = Fx.Text, fontSize = 13.sp),
                            cursorBrush = SolidColor(Fx.Cyan), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier.fillMaxWidth().testTag("dj_search"))
                    }
                    Chip("↕ ${sort.label}", false) { sort = DjSort.entries[(sort.ordinal + 1) % DjSort.entries.size] }
                    if (onClose != null) Chip("FECHAR ✕", false, Fx.TextDim, Modifier.testTag("dj_library_close")) { onClose() }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    head.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (tab == 0) {
                        DjLibrary.Filter.entries.forEach { f ->
                            Chip(f.label, filter == f, modifier = Modifier.testTag("dj_filter_${f.name.lowercase()}")) { filter = f; open = null }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Chip("+ NOVA PASTA", false, Fx.Cyan, Modifier.testTag("dj_new_folder")) { dialog = NameDialog.NewFolder(emptyList()) }
                    Chip("+ ARQUIVOS", false, Fx.Cyan, Modifier.testTag("dj_add_files")) { addFiles() }
                    Chip("+ IMPORTAR PASTA", false, Fx.Cyan, Modifier.testTag("dj_add_folder")) { addFolder() }
                    val pre = preState
                    Chip(if (pre.running) "■ PARAR ANÁLISE" else "ANALISAR TUDO (BPM · TOM)", pre.running, Fx.Amber, Modifier.testTag("dj_pre_analysis")) {
                        if (pre.running) dj.stopPreAnalysis() else dj.startPreAnalysis()
                    }
                }
                if (preState.running || preState.total > 0 && preState.done < preState.total) {
                    val pre = preState
                    Spacer(Modifier.height(4.dp))
                    Text(when {
                        !pre.running -> "Análise parada: ${pre.done}/${pre.total}"
                        pre.waiting -> "Análise em pausa enquanto um deck toca (${pre.done}/${pre.total})"
                        else -> "Analisando ${pre.done + 1}/${pre.total}: ${pre.current ?: ""}"
                    }, color = Fx.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("dj_pre_status"))
                    if (pre.total > 0) LinearProgressIndicator(progress = { pre.done / pre.total.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Fx.Amber)
                }
                import?.let { im ->
                    Spacer(Modifier.height(4.dp))
                    Text(im.label, color = Fx.TextDim, fontSize = 11.sp)
                    if (im.total > 0) LinearProgressIndicator(progress = { im.done / im.total.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Fx.Cyan)
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp), color = Fx.Cyan)
                }
                Spacer(Modifier.height(6.dp))

                // ---- inside a folder: its name and the way back
                if (open != null && tab == 0) {
                    val key = open!!
                    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("‹ VOLTAR", false, Fx.Cyan, Modifier.testTag("dj_folder_back")) { open = null }
                        Text(DjLibrary.folderName(state, key), color = Fx.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(DjLibrary.folders(state).firstOrNull { it.key == key }?.count.let { n -> if (n == 1) "1 faixa" else "${n ?: 0} faixas" },
                            color = Fx.TextDim, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // ---- list
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (items.isEmpty()) {
                        EmptyState(state.library.isEmpty(), tab, filter, open != null, query.isNotBlank(), addFiles, addFolder)
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(items, key = { if (it is DjLibrary.Item.Track) "t" + it.entry.id else "d" + (it as DjLibrary.Item.Dir).folder.key }) { item ->
                                when (item) {
                                    is DjLibrary.Item.Dir -> FolderRow(
                                        item.folder, hovered = hover == item.folder.key && drag != null,
                                        onOpen = { open = item.folder.key },
                                        onRename = { dialog = NameDialog.RenameFolder(item.folder.key, item.folder.name) },
                                        onRefresh = if (item.folder.user) null else ({ dj.addFolder(item.folder.key) }),
                                        onRemove = { if (item.folder.user) dj.deleteFolder(item.folder.key) else removing = item.folder.key },
                                        register = { dropRects[item.folder.key] = it },
                                        unregister = { dropRects.remove(item.folder.key) },
                                    )
                                    is DjLibrary.Item.Track -> TrackRow(
                                        dj, item.entry, loads, onLoad,
                                        onRename = { dialog = NameDialog.RenameTrack(item.entry.id, item.entry.title) },
                                        onMove = { moving = listOf(item.entry.id) },
                                        onDragStart = { p -> drag = Drag(item.entry.id, item.entry.title); dragPos = p; hover = targetAt(p) },
                                        onDrag = { p -> dragPos = p; hover = targetAt(p) },
                                        onDragEnd = { p, ok ->
                                            val t = if (ok) targetAt(p) else null
                                            drag = null; hover = null
                                            if (t != null) fileIn(listOf(item.entry.id), t)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    // drop strip while a track is being dragged
                    if (drag != null) {
                        val folders = DjLibrary.folders(state)
                        Row(
                            Modifier.fillMaxWidth().background(Color(0xE6101419)).border(1.dp, Fx.Cyan.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(6.dp).horizontalScroll(rememberScrollState()).testTag("dj_drop_strip"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("SOLTAR EM", color = Fx.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            DropChip("SEM PASTA", DROP_NONE, hover, dropRects)
                            folders.forEach { DropChip(it.name, it.key, hover, dropRects) }
                            DropChip("+ NOVA PASTA", DROP_NEW, hover, dropRects)
                        }
                    }
                }
            }

            // banner (swipe result, folder created, both decks playing...)
            message?.let { m ->
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clip(RoundedCornerShape(18.dp)).background(Fx.Panel3)
                    .border(1.dp, Fx.Cyan.copy(alpha = 0.6f), RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 8.dp).testTag("dj_library_message")) {
                    Text(m, color = Fx.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            // the dragged track follows the finger
            drag?.let { d ->
                val p = dragPos - panelOrigin
                Box(Modifier.offset { IntOffset((p.x - 60f).roundToInt(), (p.y - 70f).roundToInt()) }.clip(RoundedCornerShape(8.dp))
                    .background(Fx.Cyan.copy(alpha = 0.92f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(d.title, color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(180.dp))
                }
            }
        }
    }

    // ---- dialogs
    dialog?.let { dlg ->
        val (title, initial, confirm) = when (dlg) {
            is NameDialog.RenameTrack -> Triple("Renomear faixa", dlg.current, "RENOMEAR")
            is NameDialog.RenameFolder -> Triple("Renomear pasta", dlg.current, "RENOMEAR")
            is NameDialog.NewFolder -> Triple("Nova pasta", "", "CRIAR")
        }
        NameDialogView(title, initial, confirm, onDismiss = { dialog = null }) { name ->
            when (dlg) {
                is NameDialog.RenameTrack -> dj.renameTrack(dlg.id, name)
                is NameDialog.RenameFolder -> dj.renameFolder(dlg.key, name)
                is NameDialog.NewFolder -> dj.createFolder(name)?.let { key ->
                    if (dlg.then.isNotEmpty()) { dj.moveTracks(dlg.then, key); dj.showMessage("Movida para “${name.trim()}”") }
                }
            }
            dialog = null
        }
    }
    moving?.let { ids ->
        val folders = DjLibrary.folders(state)
        AlertDialog(
            onDismissRequest = { moving = null },
            title = { Text("Mover para…") },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    TextButton({ fileIn(ids, DROP_NONE); moving = null }, modifier = Modifier.testTag("dj_move_none")) { Text("Sem pasta") }
                    folders.forEach { f -> TextButton({ fileIn(ids, f.key); moving = null }) { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
                    TextButton({ moving = null; dialog = NameDialog.NewFolder(ids) }) { Text("+ Nova pasta…") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ moving = null }) { Text("CANCELAR") } },
        )
    }
    removing?.let { key ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remover pasta?") },
            text = { Text("“${DjLibrary.folderName(state, key)}” e as faixas dela saem da biblioteca. Os arquivos continuam no celular.") },
            confirmButton = { TextButton({ dj.deleteFolder(key); removing = null }, modifier = Modifier.testTag("dj_confirm_remove_folder")) { Text("REMOVER") } },
            dismissButton = { TextButton({ removing = null }) { Text("CANCELAR") } },
        )
    }
}

@Composable
private fun EmptyState(libraryEmpty: Boolean, tab: Int, filter: DjLibrary.Filter, inFolder: Boolean, searching: Boolean, addFiles: () -> Unit, addFolder: () -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(
            when {
                libraryEmpty -> "A biblioteca está vazia"
                tab == 1 -> "Nada tocado ainda"
                inFolder -> "Pasta vazia: segure uma faixa e arraste até ela"
                searching -> "Nada encontrado"
                filter == DjLibrary.Filter.FOLDERS -> "Nenhuma pasta ainda: toque em + NOVA PASTA"
                else -> "Nenhuma faixa encontrada"
            }, color = Fx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
        if (libraryEmpty) {
            Text("Adicione músicas do celular pelo seletor do Android (MP3, M4A/AAC, FLAC, WAV, OGG, Opus).", color = Fx.TextDim, fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Chip("+ ADICIONAR ARQUIVOS", false, Fx.Cyan) { addFiles() }
                Chip("+ ADICIONAR PASTA", false, Fx.Cyan) { addFolder() }
            }
        }
    }
}

// ================================================================ rows

@Composable
private fun FolderRow(
    f: DjLibrary.Folder, hovered: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onRefresh: (() -> Unit)?, onRemove: () -> Unit,
    register: (Rect) -> Unit, unregister: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(f.key) { onDispose { unregister() } }
    Row(
        Modifier.fillMaxWidth().height(50.dp).padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp))
            .background(if (hovered) Fx.Cyan.copy(alpha = 0.25f) else Fx.Panel)
            .border(1.dp, if (hovered) Fx.Cyan else Color.Transparent, RoundedCornerShape(6.dp))
            .onGloballyPositioned { register(it.boundsInRoot()) }
            .clickable(onClick = onOpen).padding(horizontal = 10.dp).testTag("dj_folder_row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("📁", fontSize = 16.sp, modifier = Modifier.padding(end = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, color = Fx.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text((if (f.count == 1) "1 faixa" else "${f.count} faixas") + if (f.user) "" else " · importada", color = Fx.TextDim, fontSize = 11.sp)
        }
        Text("›", color = Fx.TextDim, fontSize = 20.sp, modifier = Modifier.padding(horizontal = 6.dp))
        Box {
            Text("⋮", color = Fx.TextDim, fontSize = 18.sp, modifier = Modifier.clickable { menu = true }.padding(horizontal = 6.dp).testTag("dj_folder_menu"))
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Renomear") }, onClick = { menu = false; onRename() }, modifier = Modifier.testTag("dj_folder_rename"))
                if (onRefresh != null) DropdownMenuItem({ Text("Atualizar (reler a pasta)") }, onClick = { menu = false; onRefresh() })
                DropdownMenuItem({ Text(if (f.user) "Desfazer pasta (as faixas ficam)" else "Remover pasta e faixas") }, onClick = { menu = false; onRemove() })
            }
        }
    }
}

@Composable
private fun TrackRow(
    dj: DjController, e: DjTrackEntry, loads: List<DeckLoad>, onLoad: (Int, String) -> Unit,
    onRename: () -> Unit, onMove: () -> Unit,
    onDragStart: (Offset) -> Unit, onDrag: (Offset) -> Unit, onDragEnd: (Offset, Boolean) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var swiping by remember { mutableStateOf(false) }
    var swipePx by remember { mutableFloatStateOf(0f) }
    var target by remember { mutableStateOf<Int?>(null) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val shown by animateFloatAsState(if (swiping) swipePx else 0f, if (swiping) snap() else tween(180), label = "swipe")
    val threshold = maxOf(110f, widthPx * 0.26f)
    val gestures = rowGestures(
        onSwipeStart = { target = dj.freeDeck(); swiping = true; swipePx = 0f },
        onSwipe = { swipePx = it },
        onSwipeEnd = { dx, ok ->
            swiping = false
            if (ok && dx >= threshold) dj.loadOnFreeDeck(e.id)
        },
        onDragStart = { p -> onDragStart((coords?.positionInRoot() ?: Offset.Zero) + p) },
        onDrag = { p -> onDrag((coords?.positionInRoot() ?: Offset.Zero) + p) },
        onDragEnd = { p, ok -> onDragEnd((coords?.positionInRoot() ?: Offset.Zero) + p, ok) },
    )
    Box(Modifier.fillMaxWidth().height(50.dp).padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp)).onGloballyPositioned { coords = it; widthPx = it.size.width.toFloat() }) {
        // what the swipe will do, behind the row (the deck colour; red when both decks are playing)
        if (swiping || shown > 0.5f) {
            val d = target
            val c = if (d != null) DjColors.deck[d] else Fx.Red
            val ready = shown >= threshold
            Box(Modifier.matchParentSize().background(c.copy(alpha = if (ready) 0.9f else 0.35f)), contentAlignment = Alignment.CenterStart) {
                Text(
                    if (d != null) "▶  DECK ${if (d == 0) "A" else "B"}" else "DECKS OCUPADOS",
                    color = if (ready && d != null) Color.Black else c, fontSize = 13.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(start = 14.dp),
                )
            }
        }
        Row(
            Modifier.matchParentSize().offset { IntOffset(shown.roundToInt(), 0) }.background(Fx.Panel).then(gestures).padding(horizontal = 10.dp).testTag("dj_lib_row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(e.title, color = Fx.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = buildList {
                    if (e.artist.isNotBlank()) add(e.artist)
                    if (e.durationMs > 0) add(DjLibrary.time(e.durationMs / 1000.0))
                    if (e.bpm > 0f) add("%.1f BPM".format(e.bpm))
                    if (e.key >= 0) add("${DjKeys.camelot(e.key)} ${DjKeys.name(e.key)}")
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
                Text("⋮", color = Fx.TextDim, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp).clickable { menu = true }.padding(horizontal = 6.dp).testTag("dj_track_menu"))
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Renomear") }, onClick = { menu = false; onRename() }, modifier = Modifier.testTag("dj_track_rename"))
                    DropdownMenuItem({ Text("Mover para pasta…") }, onClick = { menu = false; onMove() }, modifier = Modifier.testTag("dj_track_move"))
                    DropdownMenuItem({ Text("Remover da biblioteca") }, onClick = { menu = false; dj.removeTrack(e.id) }, modifier = Modifier.testTag("dj_track_remove"))
                    if (e.bpm > 0f) DropdownMenuItem({ Text("Apagar BPM") }, onClick = { menu = false; dj.setTrackBpm(e.id, 0f) })
                    DropdownMenuItem({ Text("BPM ×2") }, enabled = e.bpm in 40f..125f, onClick = { menu = false; dj.setTrackBpm(e.id, e.bpm * 2) })
                    DropdownMenuItem({ Text("BPM ÷2") }, enabled = e.bpm >= 80f, onClick = { menu = false; dj.setTrackBpm(e.id, e.bpm / 2) })
                }
            }
        }
    }
}

internal const val INTENT_UNDECIDED = -1
internal const val INTENT_LIST = 0
internal const val INTENT_SWIPE = 1

/**
 * What a finger that moved ([dx], [dy]) from its touch-down means on a library row. Inside the touch slop it is still undecided.
 * Past it, ONLY a clearly horizontal move to the right (at least twice as far in x as in y) is the swipe-to-load; everything else
 * (vertical, the diagonal drift of a thumb scroll, to the left) belongs to the list. It used to be "dx past the slop = swipe",
 * so a scroll that drifted right was taken as a swipe, which consumes the touch and froze the list until the finger lifted.
 */
internal fun rowIntent(dx: Float, dy: Float, slop: Float): Int {
    val ax = abs(dx); val ay = abs(dy)
    if (maxOf(ax, ay) <= slop) return INTENT_UNDECIDED
    return if (dx > slop && ax >= ay * 2f) INTENT_SWIPE else INTENT_LIST
}

/**
 * One gesture detector for the whole row, so swipe, long-press drag and the list's own scroll never
 * fight: a move to the right before the long-press time is the swipe, holding still is the drag,
 * and a vertical move (or anything a child already used, like the A/B buttons) is left to the list.
 */
@Composable
private fun rowGestures(
    onSwipeStart: () -> Unit, onSwipe: (Float) -> Unit, onSwipeEnd: (Float, Boolean) -> Unit,
    onDragStart: (Offset) -> Unit, onDrag: (Offset) -> Unit, onDragEnd: (Offset, Boolean) -> Unit,
): Modifier {
    val vc = LocalViewConfiguration.current
    val swipeStart by rememberUpdatedState(onSwipeStart)
    val swipe by rememberUpdatedState(onSwipe)
    val swipeEnd by rememberUpdatedState(onSwipeEnd)
    val dragStart by rememberUpdatedState(onDragStart)
    val dragMove by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    return Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture  // a button of the row handled it
            val slop = vc.touchSlop
            // 0 = not ours (tap, vertical scroll), 1 = swipe to the right, null = held long enough
            // Long-press = a little longer than the system's, so a scroll that starts after a short pause is not taken for a drag.
            val first: Int? = withTimeoutOrNull(vc.longPressTimeoutMillis + 200L) {
                var r = 0
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (c.isConsumed || !c.pressed) break
                    val d = c.position - down.position
                    val intent = rowIntent(d.x, d.y, slop)
                    if (intent == INTENT_UNDECIDED) continue
                    r = if (intent == INTENT_SWIPE) 1 else 0
                    break
                }
                r
            }
            when (first) {
                1 -> {
                    swipeStart()
                    var dx = 0f
                    var ok = false
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            c.consume()
                            dx = (c.position.x - down.position.x).coerceAtLeast(0f)
                            if (!c.pressed) { ok = true; break }
                            swipe(dx)
                        }
                    } finally { swipeEnd(dx, ok) }
                }
                null -> {
                    dragStart(down.position)
                    var last = down.position
                    var ok = false
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            c.consume()
                            last = c.position
                            if (!c.pressed) { ok = true; break }
                            dragMove(c.position)
                        }
                    } finally { dragEnd(last, ok) }
                }
                else -> {}
            }
        }
    }
}

@Composable
private fun DropChip(text: String, key: String, hover: String?, rects: HashMap<String, Rect>) {
    val on = hover == key
    androidx.compose.runtime.DisposableEffect(key) { onDispose { rects.remove(key) } }
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Fx.Cyan else Fx.Panel2)
            .border(1.dp, if (on) Fx.Cyan else Fx.Cyan.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .onGloballyPositioned { rects[key] = it.boundsInRoot() }.padding(horizontal = 12.dp).testTag("dj_drop_" + if (key == DROP_NONE) "none" else if (key == DROP_NEW) "new" else key),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) Color.Black else Fx.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

@Composable
private fun NameDialogView(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(320.dp).clip(RoundedCornerShape(14.dp)).background(Fx.Panel2).border(1.dp, Fx.Line, RoundedCornerShape(14.dp)).padding(16.dp)) {
            Text(title, color = Fx.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Bg).border(1.dp, Fx.Cyan.copy(alpha = 0.5f), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart) {
                BasicTextField(text, { text = it.take(DjController.MAX_NAME) }, singleLine = true, textStyle = TextStyle(color = Fx.Text, fontSize = 15.sp),
                    cursorBrush = SolidColor(Fx.Cyan), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (text.isNotBlank()) onConfirm(text) }),
                    modifier = Modifier.fillMaxWidth().testTag("dj_name_field"))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onDismiss) { Text("CANCELAR") }
                TextButton({ if (text.isNotBlank()) onConfirm(text) }, modifier = Modifier.testTag("dj_name_ok")) { Text(confirm) }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, color: Color = Fx.Text, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(if (selected) Fx.Panel3 else Fx.Panel)
        .border(1.dp, if (selected) Fx.Text.copy(alpha = 0.6f) else color.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
        .clickable(onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (selected) Fx.Text else color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
