package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.studio.LoopSlot
import com.fxstudio.app.studio.PackGenre
import com.fxstudio.app.studio.SoundFilter
import com.fxstudio.app.studio.SoundItem
import com.fxstudio.app.studio.SoundKind
import com.fxstudio.app.studio.SoundLibrary
import com.fxstudio.app.studio.Stem
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val StemColors = listOf(Color(0xFFF472B6), Color(0xFFFBBF24), Color(0xFF34D399), Color(0xFF60A5FA))

@Composable
private fun Pill(text: String, on: Boolean, color: Color = Fx.Cyan, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(if (on) color.copy(alpha = 0.25f) else Fx.Panel)
        .border(1.dp, if (on) color else Fx.Line, RoundedCornerShape(15.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = if (on) color else Fx.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Note(text: String, color: Color = Fx.TextFaint) = Text(text, color = color, fontSize = 11.sp)

/** Estúdio tab: Remix Studio (4 stems) and Sound Packs. Shares the DJ library, the Drums and the audio engine. */
@Composable
fun StudioScreen(graph: AppGraph, actions: UiActions) {
    var sub by rememberSaveable { mutableStateOf(0) }
    DisposableEffect(Unit) {
        graph.studioVisible.value = true
        onDispose { graph.studioVisible.value = false; graph.sounds.stopPreview() }
    }
    Column(Modifier.fillMaxSize().background(Fx.Bg).padding(horizontal = 12.dp).testTag("studio_screen")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Estúdio", color = Fx.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Pill("REMIX", sub == 0, Fx.Violet, Modifier.testTag("studio_tab_remix")) { sub = 0 }
            Pill("SONS", sub == 1, Fx.Cyan, Modifier.testTag("studio_tab_sounds")) { sub = 1 }
        }
        if (sub == 0) RemixPanel(graph, actions) else SoundsPanel(graph, actions, forLoops = false)
    }
}

// ==================================================================================== remix
@Composable
private fun RemixPanel(graph: AppGraph, actions: UiActions) {
    val remix = graph.remix
    val s by remix.state.collectAsState()
    val msg by remix.message.collectAsState()
    val lib by graph.dj.state.collectAsState()
    var pick by remember { mutableStateOf(false) }
    LaunchedEffect(msg) { if (msg != null) { kotlinx.coroutines.delay(3500); remix.consumeMessage() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (s.trackId == null) "Nenhuma faixa" else s.title, color = Fx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("remix_title"))
                Note(if (s.bpm > 0f) "%.1f BPM original".format(s.bpm) + if (s.stemsReady) " · stems prontos" else "" else "sem BPM (analise na biblioteca para mudar o tempo)")
            }
            Pill("ESCOLHER FAIXA", false, Fx.Cyan, Modifier.testTag("remix_pick")) { pick = !pick }
        }
        if (pick) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Fx.Panel).padding(6.dp)) {
                if (lib.library.isEmpty()) Note("A biblioteca está vazia: adicione músicas na aba Biblioteca.")
                lib.library.sortedByDescending { it.addedAt }.take(60).forEach { e ->
                    Text(e.title + if (e.bpm > 0f) " · %.0f BPM".format(e.bpm) else "", color = Fx.Text, fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { pick = false; remix.open(e.id) }.padding(vertical = 6.dp, horizontal = 4.dp))
                }
            }
        }
        if (s.preparing) { Note("Preparando a faixa…"); LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        s.error?.let { Note("⚠ $it", Fx.Red) }
        if (s.trackId != null && !s.preparing) {
            if (!s.stemsReady) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(if (s.separating) "CANCELAR" else "SEPARAR EM 4 STEMS", s.separating, Fx.Violet, Modifier.testTag("remix_separate")) {
                        if (s.separating) remix.cancelSeparation() else remix.separate()
                    }
                    Spacer(Modifier.width(8.dp))
                    Note(if (s.separating) "Separando ${(s.progress * 100).toInt()}% (o resto do app continua funcionando)" else "Vocal · bateria · baixo · outros (DSP no aparelho)")
                }
                if (s.separating) LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth(), color = Fx.Violet)
                Note("Enquanto separa, a música toca inteira no canal \"Outros\": Vocal, Bateria e Baixo começam a funcionar quando chegar a 100%.", Fx.Amber)
                Note("Separação por DSP no aparelho (HPSS em dois estágios + imagem estéreo). Reduz bem baixo, bastante a voz e parte da bateria; não zera como os apps com IA (ver docs/REMIX.md).")
            }
            // transport
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(if (s.playing) "■ PAUSAR" else "▶ TOCAR", s.playing, DjColors.play, Modifier.testTag("remix_play")) { remix.togglePlay() }
                Spacer(Modifier.width(8.dp))
                Text("${DjLibrary.time(s.position)} / ${DjLibrary.time(s.length)}", color = Fx.TextDim, fontFamily = Fx.Mono, fontSize = 12.sp)
            }
            if (s.length > 0) Slider(value = (s.position / s.length).toFloat().coerceIn(0f, 1f), onValueChange = { remix.seek(it * s.length) },
                colors = SliderDefaults.colors(thumbColor = Fx.Violet, activeTrackColor = Fx.Violet))
            // stems
            Stem.entries.forEach { st -> StemStrip(graph, st.ordinal, st.label, StemColors[st.ordinal], enabled = s.stemsReady || st == Stem.OTHER) }
            if (!s.stemsReady) Note("Antes de separar, a faixa inteira toca no canal \"Outros\".")
            // tempo
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Note("TEMPO")
                SmallKey("−", Fx.TextDim) { remix.setTargetBpm(s.targetBpm - 1f) }
                Text(if (s.targetBpm > 0f) "%.1f BPM".format(s.targetBpm) else "--", color = Fx.Text, fontFamily = Fx.Mono, fontSize = 13.sp,
                    modifier = Modifier.testTag("remix_bpm"))
                SmallKey("+", Fx.TextDim) { remix.setTargetBpm(s.targetBpm + 1f) }
                listOf(130f, 150f).forEach { b -> SmallKey("${b.toInt()}", Fx.Amber) { remix.setTargetBpm(b) } }
                SmallKey("ORIGINAL", Fx.TextDim) { remix.setTargetBpm(0f) }
                ToggleKey("KEY LOCK", s.keyLock, Fx.Cyan) { remix.setKeyLock(!s.keyLock) }
            }
            // drum replacement
            var patMenu by remember { mutableStateOf(false) }
            val pats = remember { remix.drumPatterns() }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Fx.Panel).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("TROCAR A BATERIA", color = Fx.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    ToggleKey(if (s.replaceDrums) "LIGADO" else "DESLIGADO", s.replaceDrums, Fx.Amber, Modifier.testTag("remix_replace")) {
                        remix.setReplaceDrums(!s.replaceDrums)
                    }
                }
                Box {
                    SmallKey("RITMO: " + (pats.firstOrNull { it.first == s.drumPattern }?.second ?: "escolher"), Fx.Amber) { patMenu = true }
                    DropdownMenu(patMenu, onDismissRequest = { patMenu = false }) {
                        pats.forEach { (id, name) -> DropdownMenuItem({ Text(name) }, onClick = { patMenu = false; remix.setReplaceDrums(s.replaceDrums || true, id) }) }
                    }
                }
                Note("Tira a bateria original e toca a Drum Machine (kit e ritmo dos Drums) em sincronia com a faixa. Ex.: \"Funk Mandelão 150\" + TEMPO 150.")
            }
            // export
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Pill("EXPORTAR STEMS", false, Fx.Cyan) { remix.exportStems() }
                Pill("EXPORTAR MIX (sem FX)", false, Fx.Cyan) { remix.exportMix { p -> p?.let(actions.shareFile) } }
                val rec by graph.djRecorder.state.collectAsState()
                val recOn = rec.state == 1 || rec.state == 2
                Pill(if (recOn) "■ PARAR GRAVAÇÃO" else "● GRAVAR (com FX e bateria)", recOn, Fx.Red, Modifier.testTag("remix_rec")) {
                    val running = com.fxstudio.app.audio.AudioRuntime.state.value.let { it.running && it.source == com.fxstudio.app.audio.SourceKind.STUDIO }
                    if (recOn) graph.djRecorder.stop()
                    else if (!running) remix.showMessage("Toque a faixa antes de gravar (o motor do Estúdio precisa estar ligado)")
                    else graph.djRecorder.start()?.let(remix::showMessage)
                }
            }
            Note("Arquivos em Gravações (a mesma pasta das gravações do DJ: compartilhar / salvar em Música pelo DJ › GRAVAÇÕES).")
        }
        msg?.let { Text(it, color = Fx.Amber, fontSize = 12.sp, modifier = Modifier.testTag("remix_msg")) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StemStrip(graph: AppGraph, i: Int, label: String, color: Color, enabled: Boolean) {
    val remix = graph.remix
    val s by remix.state.collectAsState()
    val st = s.stems[i]
    var fxMenu by remember { mutableStateOf(false) }
    val fxs = remember { graph.dj.fxCatalog?.ordered?.take(22).orEmpty() }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Fx.Panel).padding(horizontal = 8.dp, vertical = 4.dp).testTag("remix_stem_$i"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.width(6.dp).height(28.dp).clip(RoundedCornerShape(3.dp)).background(if (enabled) color else Fx.Line))
        Text(label, color = if (enabled) Fx.Text else Fx.TextFaint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(64.dp))
        Slider(value = (st.gainDb + 40f) / 46f, onValueChange = { remix.setGain(i, it * 46f - 40f) }, modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
        ToggleKey("M", st.mute || (i == Stem.DRUMS.ordinal && s.replaceDrums), Fx.Red, Modifier.testTag("remix_mute_$i")) { remix.toggleMute(i) }
        ToggleKey("S", st.solo, Fx.Amber, Modifier.testTag("remix_solo_$i")) { remix.toggleSolo(i) }
        Box {
            ToggleKey(st.fxId?.let { id -> graph.dj.fxCatalog?.def(id)?.name?.take(8) } ?: "FX", st.fxOn, Fx.Violet) {
                if (st.fxId == null) fxMenu = true else remix.toggleFx(i)
            }
            DropdownMenu(fxMenu, onDismissRequest = { fxMenu = false }) {
                DropdownMenuItem({ Text("Sem efeito") }, onClick = { fxMenu = false; remix.setFx(i, null) })
                fxs.forEach { d -> DropdownMenuItem({ Text(d.name) }, onClick = { fxMenu = false; remix.setFx(i, d.id) }) }
            }
        }
        if (st.fxId != null) SmallKey("⋯", Fx.TextDim) { fxMenu = true }
    }
}

// ==================================================================================== sounds
/** Sound browser. forLoops = inside the DJ Mode: only loops, with "→ slot" buttons. */
@Composable
internal fun SoundsPanel(graph: AppGraph, actions: UiActions, forLoops: Boolean) {
    val lib = graph.sounds
    val f by lib.filter.collectAsState()
    val store by lib.store.collectAsState()
    val previewing by lib.previewing.collectAsState()
    val msg by lib.message.collectAsState()
    val loops by lib.loops.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var padFor by remember { mutableStateOf<SoundItem?>(null) }
    LaunchedEffect(msg) { if (msg != null) { kotlinx.coroutines.delay(3500); lib.consumeMessage() } }
    val filter = if (forLoops) f.copy(category = SoundKind.Category.LOOPS) else f
    val results = remember(filter, store) { lib.results(filter) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (forLoops) LoopSlots(lib, loops)
        // search
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(8.dp)).background(Fx.Panel).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (f.query.isEmpty()) Text("Buscar sons (ex.: funk kick, house loop)", color = Fx.TextFaint, fontSize = 13.sp)
                BasicTextField(f.query, { lib.setFilter(f.copy(query = it)) }, singleLine = true, textStyle = TextStyle(color = Fx.Text, fontSize = 13.sp),
                    cursorBrush = SolidColor(Fx.Cyan), modifier = Modifier.fillMaxWidth().testTag("sounds_search"))
            }
            if (!forLoops) {
                Spacer(Modifier.width(6.dp))
                Pill("+ IMPORTAR", false, Fx.Cyan, Modifier.testTag("sounds_import")) {
                    actions.pickAudio { uri ->
                        scope.launch {
                            val name = SampleDecoder.displayName(ctx, uri)
                            val r = withContext(Dispatchers.IO) { runCatching { SampleDecoder.decode(ctx, uri, SoundLibrary.MAX_IMPORT_S + 1f) } }
                            val audio = r.getOrNull()
                            val loop = audio != null && audio.frames / audio.sampleRate > 2.5f
                            lib.import(name, audio, r.exceptionOrNull()?.message, null, asLoop = loop)
                        }
                    }
                }
            }
        }
        // genre chips
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("TODOS", f.genre == null && f.packId == null) { lib.setFilter(f.copy(genre = null, packId = null)) }
            PackGenre.entries.forEach { g -> Pill(g.label, f.genre == g) { lib.setFilter(f.copy(genre = if (f.genre == g) null else g, packId = null)) } }
            store.packs.forEach { p -> Pill("★ " + p.name, f.packId == p.id, Fx.Amber) { lib.setFilter(f.copy(packId = if (f.packId == p.id) null else p.id, genre = null)) } }
        }
        if (!forLoops) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("TUDO", f.category == null && f.kind == null, Fx.Violet) { lib.setFilter(f.copy(category = null, kind = null)) }
            SoundKind.Category.entries.forEach { c -> Pill(c.label, f.category == c && f.kind == null, Fx.Violet) { lib.setFilter(f.copy(category = c, kind = null)) } }
            listOf(SoundKind.KICK, SoundKind.SNARE, SoundKind.CLAP, SoundKind.HAT, SoundKind.BASS_LOOP, SoundKind.VOCAL_CHOP, SoundKind.RISER).forEach { k ->
                Pill(k.label, f.kind == k, Fx.Violet) { lib.setFilter(f.copy(kind = if (f.kind == k) null else k, category = null)) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("BPM: todos" to (0f to 999f), "< 100" to (0f to 99.9f), "100–125" to (100f to 125f), "125–140" to (125.01f to 140f), "> 140" to (140.01f to 999f)).forEach { (l, r) ->
                Pill(l, f.bpmMin == r.first && f.bpmMax == r.second, Fx.TextDim) { lib.setFilter(f.copy(bpmMin = r.first, bpmMax = r.second)) }
            }
        }
        msg?.let { Text(it, color = Fx.Amber, fontSize = 12.sp, modifier = Modifier.testTag("sounds_msg")) }
        Note("${results.size} sons · packs de fábrica gerados pelo próprio FX Studio (conteúdo original, livre para usar)")
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(results, key = { it.id }) { i -> SoundRow(lib, i, previewing == i.id, forLoops, onPad = { padFor = i }) }
        }
    }
    padFor?.let { i ->
        PadPicker(onDismiss = { padFor = null }) { pad -> lib.assignToPad(i, pad); padFor = null }
    }
}

@Composable
private fun SoundRow(lib: SoundLibrary, i: SoundItem, previewing: Boolean, forLoops: Boolean, onPad: () -> Unit) {
    val k = i.soundKind
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel).padding(horizontal = 8.dp, vertical = 6.dp)
        .testTag("sound_row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ToggleKey(if (previewing) "■" else "▶", previewing, Fx.Cyan, Modifier.testTag("sound_preview")) { lib.preview(i) }
        Column(Modifier.weight(1f)) {
            Text(i.name, color = Fx.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(i.packGenre?.label ?: lib.pack(i.packId)?.name, k?.category?.label,
                if (i.isLoop) "${i.bars} comp." else null).joinToString(" · "), color = Fx.TextFaint, fontSize = 10.sp, maxLines = 1)
        }
        if (forLoops || i.isLoop) for (slot in 0 until SoundLibrary.SLOTS) SmallKey("L${slot + 1}", Fx.Amber) { lib.loadLoop(i, slot) }
        if (!forLoops) SmallKey("PAD", Fx.Violet) { onPad() }
    }
}

@Composable
private fun PadPicker(onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Fx.Panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Colocar em qual pad?", color = Fx.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Note("Usa os mesmos slots de sample dos Drums (Drum Pads, Drum Machine e sampler do DJ).")
            for (r in 0 until 4) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in 0 until 4) { val p = r * 4 + c; Pill("${p + 1}", false, Fx.Violet, Modifier.width(56.dp)) { onPick(p) } }
            }
        }
    }
}

@Composable
private fun LoopSlots(lib: SoundLibrary, loops: List<LoopSlot>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        loops.forEachIndexed { k, s ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (s.playing) Fx.Amber.copy(alpha = 0.18f) else Fx.Panel)
                .border(1.dp, if (s.waiting) Fx.Amber else Fx.Line, RoundedCornerShape(8.dp)).padding(6.dp).testTag("dj_loop_$k"),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("LOOP ${k + 1}", color = Fx.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(s.name.ifEmpty { "—" }, color = Fx.Text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (s.playing) LinearProgressIndicator(progress = { s.phase }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Fx.Amber)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    ToggleKey(if (s.playing || s.waiting) "■" else "▶", s.playing || s.waiting, Fx.Amber, Modifier.testTag("dj_loop_play_$k")) { lib.toggleLoop(k) }
                    ToggleKey(listOf("LIVRE", "TEMPO", "COMP.")[s.quant], s.quant != LoopSlot.QUANT_FREE, Fx.TextDim) { lib.setLoopQuant(k, (s.quant + 1) % 3) }
                    ToggleKey("KEY", s.keyLock, Fx.Cyan) { lib.setLoopKeyLock(k, !s.keyLock) }
                }
                DjKnob("NÍVEL", (s.gainDb + 40f) / 46f, bipolar = false, color = Fx.Amber, size = 22.dp,
                    onChange = { lib.setLoopGain(k, it * 46f - 40f) }, onReset = { lib.setLoopGain(k, 0f) })
            }
        }
    }
}
