package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.engine.EffectDef
import com.fxstudio.app.state.DjFx
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjRecorder
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DjPanelTab(val label: String) { FX("EFEITOS"), SAMPLER("SAMPLER"), GRID("BPM · GRADE"), REC("GRAVAÇÕES"), CUE("PRÉ-ESCUTA"), MIDI("MIDI"), LOOPS("LOOPS"), SFX("SOUND FX"), PERF("PERFORMANCE") }

/** Overlay panel of the DJ Mode (effects, sampler, beat grid, recordings). It swallows every touch it does not use. */
@Composable
fun DjPanel(graph: AppGraph, actions: UiActions, tab: DjPanelTab, deck: Int, onTab: (DjPanelTab) -> Unit, onDeck: (Int) -> Unit,
            onClose: () -> Unit, onLoad: (Int, String) -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xF4080A0E))
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
            }
        }
        .padding(8.dp).testTag("dj_panel_${tab.name.lowercase()}")) {
        Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DjPanelTab.entries.forEach { t -> TabChip(t.label, t == tab, Modifier.testTag("dj_tab_${t.name.lowercase()}")) { onTab(t) } }
            }
            TabChip("FECHAR ✕", false, Modifier.testTag("dj_panel_close")) { onClose() }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                DjPanelTab.FX -> FxTab(graph)
                DjPanelTab.SAMPLER -> SamplerTab(graph, actions)
                DjPanelTab.GRID -> GridTab(graph, deck, onDeck)
                DjPanelTab.REC -> RecTab(graph, actions, onLoad)
                DjPanelTab.CUE -> DjCueTab(graph)
                DjPanelTab.MIDI -> DjMidiTab(graph, actions)
                DjPanelTab.LOOPS -> SoundsPanel(graph, actions, forLoops = true)
                DjPanelTab.SFX -> DjSfxTab(graph, actions)
                DjPanelTab.PERF -> DjPerfTab(graph)
            }
        }
    }
}

@Composable
private fun TabChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(28.dp).clip(RoundedCornerShape(6.dp)).background(if (selected) Fx.Panel3 else Fx.Panel)
        .border(1.dp, if (selected) Fx.Text.copy(alpha = 0.7f) else Fx.Line, RoundedCornerShape(6.dp))
        .clickable(onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (selected) Fx.Text else Fx.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Caption(text: String, color: Color = Fx.TextFaint) = Text(text, color = color, fontSize = 9.sp, maxLines = 6)

// ==================================================================================== effects
@Composable
private fun FxTab(graph: AppGraph) {
    val dj = graph.dj
    val cat = dj.fxCatalog
    if (cat == null) { Caption("Efeitos indisponíveis (biblioteca nativa não carregada)."); return }
    val state by dj.state.collectAsState()
    var picking by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in listOf(0, DjFx.MASTER, 1)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val name = when (t) { 0 -> "DECK A"; 1 -> "DECK B"; else -> "MASTER" }
                val col = when (t) { 0 -> DjColors.deck[0]; 1 -> DjColors.deck[1]; else -> Fx.Text }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = col, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    Spacer(Modifier.width(6.dp))
                    Caption("BPM ${"%.1f".format(dj.fxTempo(t))}")
                }
                for (sl in 0 until DjFx.SLOTS) {
                    FxSlotCard(graph, t, sl, state.fx[DjFx.slotIndex(t, sl)].let { it }, col, Modifier.fillMaxWidth().weight(1f)) { picking = t to sl }
                }
            }
        }
    }
    picking?.let { (t, sl) ->
        AlertDialog(onDismissRequest = { picking = null }, confirmButton = { TextButton({ picking = null }) { Text("FECHAR") } },
            title = { Text("Efeito — ${if (t == DjFx.MASTER) "Master" else "Deck " + (if (t == 0) "A" else "B")} · slot ${sl + 1}") },
            text = {
                LazyColumn(Modifier.height(260.dp)) {
                    item { PickRow("Nenhum (vazio)", "", null) { dj.setFxEffect(t, sl, null); picking = null } }
                    items(cat.ordered, key = { it.id }) { e ->
                        PickRow(e.name, if (e.id in DjFx.CURATED) "DJ" else e.category, e) { dj.setFxEffect(t, sl, e.id); picking = null }
                    }
                }
            })
    }
}

@Composable
private fun PickRow(name: String, tag: String, e: EffectDef?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp).testTag("dj_fx_pick_${e?.id ?: "none"}"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Fx.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (tag.isNotEmpty()) Text(tag.uppercase(), color = if (tag == "DJ") Fx.Cyan else Fx.TextFaint, fontSize = 10.sp)
        if (e != null && e.id in DjFx.TEMPO_NATIVE) Text("  BPM", color = DjColors.play, fontSize = 10.sp)
    }
}

@Composable
private fun FxSlotCard(graph: AppGraph, t: Int, sl: Int, st: com.fxstudio.app.state.DjFxSlot, color: Color, modifier: Modifier, onPick: () -> Unit) {
    val dj = graph.dj
    val def = dj.fxCatalog?.def(st.effectId)
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(Fx.Panel).border(1.dp, if (st.enabled) color else Fx.Line, RoundedCornerShape(8.dp)).padding(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(24.dp).clip(RoundedCornerShape(5.dp)).background(Fx.Panel3).clickable(onClick = onPick)
                .padding(horizontal = 8.dp).testTag("dj_fx_slot_${t}_$sl"), contentAlignment = Alignment.CenterStart) {
                Text(def?.name ?: "+ escolher efeito", color = if (def == null) Fx.TextDim else Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(6.dp))
            ToggleKey("ON", st.enabled, color, Modifier.width(40.dp).testTag("dj_fx_on_${t}_$sl")) { dj.setFxEnabled(t, sl, !st.enabled) }
        }
        if (def == null) { Spacer(Modifier.weight(1f)); return@Column }
        Spacer(Modifier.height(4.dp))
        val synced = DjFx.syncedParam(def)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            DjKnob("LEVEL", st.mix, bipolar = false, color = color, onChange = { dj.setFxMix(t, sl, it) }, onReset = { dj.setFxMix(t, sl, 1f) }, size = 30.dp)
            if (synced >= 0 && def.id !in DjFx.TEMPO_NATIVE) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("BEAT", color = Fx.TextFaint, fontSize = 7.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val idx = DjFx.BEATS.indexOfFirst { kotlin.math.abs(it - st.beats) < 1e-4f }
                        SmallKey("◀", Fx.TextDim) { dj.setFxBeats(t, sl, if (idx <= 0) 0f else DjFx.BEATS[idx - 1]) }
                        Text(DjFx.beatsLabel(st.beats), color = if (st.beats > 0f) DjColors.play else Fx.TextDim, fontSize = 10.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp).padding(horizontal = 2.dp), maxLines = 1)
                        SmallKey("▶", Fx.TextDim) { dj.setFxBeats(t, sl, DjFx.BEATS[minOf(DjFx.BEATS.size - 1, idx + 1)]) }
                    }
                }
            }
            visibleParams(def, synced, st.beats).take(3).forEach { (i, p) -> ParamKnob(dj, t, sl, i, p, st) }
        }
        val more = visibleParams(def, synced, st.beats).drop(3).take(5)
        if (more.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { more.forEach { (i, p) -> ParamKnob(dj, t, sl, i, p, st) } }
        }
    }
}

private fun visibleParams(def: EffectDef, synced: Int, beats: Float) =
    def.params.withIndex().filter { (i, p) -> p.id != "mix" && !(i == synced && beats > 0f) }.map { it.index to it.value }

@Composable
private fun ParamKnob(dj: com.fxstudio.app.state.DjController, t: Int, sl: Int, i: Int, p: com.fxstudio.app.engine.ParamDef, st: com.fxstudio.app.state.DjFxSlot) {
    val v = st.params[p.id] ?: p.def
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        DjKnob(p.name.take(9).uppercase(), p.toNormalized(v), bipolar = false, color = Fx.TextDim,
            onChange = { n -> dj.setFxParam(t, sl, i, p.fromNormalized(n)) }, onReset = { dj.setFxParam(t, sl, i, p.def) }, size = 26.dp)
        Text(p.format(v), color = Fx.TextFaint, fontSize = 7.sp, maxLines = 1)
    }
}

// ==================================================================================== sampler
@Composable
private fun SamplerTab(graph: AppGraph, actions: UiActions) {
    val dj = graph.dj
    val drums = graph.drums
    val djState by dj.state.collectAsState()
    val ds by drums.state.collectAsState()
    val playing by drums.playing.collectAsState()
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val haptics = LocalHaptics.current
    val pads = ds.working?.pads.orEmpty()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // kits
        Column(Modifier.width(150.dp).fillMaxHeight()) {
            Caption("KIT (os mesmos do Modo Independente)")
            LazyColumn(Modifier.fillMaxSize()) {
                items(ds.kits, key = { it.id }) { k ->
                    val on = k.id == ds.kitId
                    Text(k.name, color = if (on) Color.Black else Fx.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(5.dp))
                            .background(if (on) DjColors.pads[3] else Fx.Panel).clickable { drums.selectKit(k.id) }.padding(8.dp))
                }
            }
        }
        // pads (preview on touch) + selected pad
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Caption("PADS 1–8 nos decks (modo SMPL) · SHIFT + pad = 9–16 · toque aqui para ouvir e escolher")
            for (r in 0 until 4) {
                Row(Modifier.fillMaxWidth().weight(1f).padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in 0 until 4) {
                        val i = r * 4 + c
                        val p = pads.getOrNull(i)
                        val col = if (p == null) Fx.TextFaint else DjColors.pads[(i + 3) % 8]
                        PressKey(onDown = { if (p != null) { sel = i; haptics.tick(); drums.trigger(i, 1f) } }, onUp = { if (p != null) drums.release(i) },
                            modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                                .background(col.copy(alpha = if (i == sel) 0.45f else 0.15f)).border(1.dp, col, RoundedCornerShape(5.dp))
                                .testTag("dj_smp_pad_$i")) {
                            Text(p?.let { drums.displayName(it).take(10) } ?: "—", color = Fx.Text, fontSize = 9.sp, maxLines = 1)
                        }
                    }
                }
            }
            pads.getOrNull(sel)?.let { p ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("PAD ${sel + 1}", color = Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    DjKnob("VOL", (p.volumeDb + 40f) / 46f, bipolar = false, color = Fx.Text, size = 24.dp,
                        onChange = { v -> drums.updatePad(sel) { it.copy(volumeDb = v * 46f - 40f) } }, onReset = { drums.updatePad(sel) { it.copy(volumeDb = 0f) } })
                    Spacer(Modifier.width(6.dp))
                    SmallKey("IMPORTAR SAMPLE", Fx.Cyan, Modifier.testTag("dj_smp_import")) {
                        actions.pickAudio { uri ->
                            scope.launch {
                                msg = "Decodificando…"
                                val r = withContext(Dispatchers.IO) { runCatching { SampleDecoder.displayName(ctx, uri) to SampleDecoder.decode(ctx, uri) } }
                                msg = r.fold({ (name, audio) -> if (drums.importSample(name, audio, sel) >= 0) "Sample no pad ${sel + 1}" else "Sem espaço para mais samples" },
                                    { "Não foi possível importar: ${it.message}" })
                            }
                        }
                    }
                    msg?.let { Text("  $it", color = Fx.TextDim, fontSize = 10.sp, maxLines = 1) }
                }
            }
        }
        // settings
        Column(Modifier.width(220.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Caption("QUANTIZE DOS PADS (grade do deck que toca)")
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf("OFF", "1/16", "1/8", "1/4", "1 COMP").forEachIndexed { i, l ->
                    ToggleKey(l, djState.sampler.quantize == i, Fx.Amber, Modifier.testTag("dj_smp_q_$i")) { dj.setSamplerQuantize(i) }
                }
            }
            ToggleKey("DRUM MACHINE SEGUE O DECK", djState.sampler.syncMachine, DjColors.play, Modifier.fillMaxWidth()) {
                dj.setSamplerSyncMachine(!djState.sampler.syncMachine)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ToggleKey(if (playing) "■ PARAR" else "▶ DRUM MACHINE", playing, DjColors.play, Modifier.testTag("dj_smp_machine")) { drums.togglePlay() }
                Spacer(Modifier.width(6.dp))
                Text(drums.patternName(), color = Fx.TextDim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val pats = ds.patterns
                val cur = pats.indexOfFirst { it.id == ds.patternId }
                SmallKey("◀ RITMO", Fx.TextDim) { if (pats.isNotEmpty()) drums.loadPattern(pats[(if (cur < 0) 0 else cur - 1 + pats.size) % pats.size].id) }
                SmallKey("RITMO ▶", Fx.TextDim) { if (pats.isNotEmpty()) drums.loadPattern(pats[(cur + 1) % pats.size].id) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                DjKnob("NÍVEL", (djState.sampler.gainDb + 40f) / 46f, bipolar = false, color = DjColors.pads[3], size = 30.dp,
                    onChange = { dj.setSamplerGain(it * 46f - 40f) }, onReset = { dj.setSamplerGain(0f) })
                Spacer(Modifier.width(6.dp))
                Caption("%+.0f dB no master do DJ (vai para a gravação)".format(djState.sampler.gainDb))
            }
            Caption("Com um deck tocando com BPM, os pads esperam a próxima divisão escolhida e a Drum Machine segue o tempo e o compasso do deck.")
        }
    }
}

// ==================================================================================== beat grid
@Composable
private fun GridTab(graph: AppGraph, deck: Int, onDeck: (Int) -> Unit) {
    val dj = graph.dj
    val state by dj.state.collectAsState()
    val loads by dj.loads.collectAsState()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (d in 0..1) {
            val e = dj.entry(loads[d].trackId)
            val col = DjColors.deck[d]
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Fx.Panel)
                .border(1.dp, if (d == deck) col else Fx.Line, RoundedCornerShape(8.dp)).clickable { onDeck(d) }.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("DECK ${if (d == 0) "A" else "B"} · ${loads[d].title.ifBlank { "vazio" }}", color = col, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e == null) { Caption("Carregue uma faixa para ajustar o BPM e a grade."); continue }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(if (e.bpm > 0f) "%.2f".format(e.bpm) else "--.--", color = Fx.Text, fontSize = 26.sp, fontFamily = Fx.Mono,
                        fontWeight = FontWeight.Bold, modifier = Modifier.testTag("dj_grid_bpm_$d"))
                    Text(" BPM", color = Fx.TextDim, fontSize = 11.sp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        val src = when {
                            loads[d].analyzing -> "analisando…"
                            e.bpmSource == 2 -> "manual"
                            e.bpmSource == 1 -> "automático · confiança ${(e.bpmConfidence * 100).toInt()}%"
                            e.analysisVersion > 0 -> "sem batida clara (defina com TAP)"
                            else -> "não analisado"
                        }
                        Caption(src, if (e.bpmSource == 1 && e.bpmConfidence < 0.6f) Fx.Amber else Fx.TextDim)
                        if (e.variableTempo) Caption("andamento variável: a grade é uma média", Fx.Amber)
                        if (e.gridEdited) Caption("grade ajustada à mão")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallKey("TAP", Fx.Cyan, Modifier.testTag("dj_grid_tap_$d")) { dj.tap(d) }
                    SmallKey("×2", Fx.TextDim) { dj.scaleBpm(d, 2f) }
                    SmallKey("÷2", Fx.TextDim) { dj.scaleBpm(d, 0.5f) }
                    SmallKey("−0.1", Fx.TextDim) { dj.nudgeBpm(d, -0.1f) }
                    SmallKey("+0.1", Fx.TextDim) { dj.nudgeBpm(d, 0.1f) }
                    SmallKey("−0.01", Fx.TextDim) { dj.nudgeBpm(d, -0.01f) }
                    SmallKey("+0.01", Fx.TextDim) { dj.nudgeBpm(d, 0.01f) }
                }
                Caption("GRADE: posicione a agulha em um tempo 1 (início de compasso) e toque em 1 AQUI")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallKey("1 AQUI", DjColors.play, Modifier.testTag("dj_grid_down_$d")) { dj.setDownbeatHere(d) }
                    SmallKey("◀ 10 ms", Fx.TextDim) { dj.shiftGrid(d, ms = -10.0) }
                    SmallKey("10 ms ▶", Fx.TextDim) { dj.shiftGrid(d, ms = 10.0) }
                    SmallKey("◀ 1 TEMPO", Fx.TextDim) { dj.shiftGrid(d, beats = -1) }
                    SmallKey("1 TEMPO ▶", Fx.TextDim) { dj.shiftGrid(d, beats = 1) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallKey("ANALISAR DE NOVO", Fx.Amber, Modifier.testTag("dj_grid_reanalyze_$d")) { dj.reanalyze(d) }
                    if (e.bpm > 0f) SmallKey("APAGAR BPM", Fx.Red) { dj.setDeckBpm(d, 0f) }
                }
            }
        }
        Column(Modifier.width(150.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Caption("SINCRONIA")
            ToggleKey("QUANTIZE", state.quantize, Fx.Amber, Modifier.fillMaxWidth()) { dj.setQuantize(!state.quantize) }
            Caption("Hot cues, loops, rolls, cue e pads caem na grade.")
            Caption("MASTER DO SYNC")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ToggleKey("A", state.syncMaster == 0, DjColors.deck[0]) { dj.setSyncMaster(0) }
                ToggleKey("B", state.syncMaster == 1, DjColors.deck[1]) { dj.setSyncMaster(1) }
            }
            Caption("SYNC iguala o andamento E a fase das batidas (a grade das duas faixas precisa estar certa).")
        }
    }
}

// ==================================================================================== recordings
@Composable
private fun RecTab(graph: AppGraph, actions: UiActions, onLoad: (Int, String) -> Unit) {
    val rec = graph.djRecorder
    val st by rec.state.collectAsState()
    val list by rec.recordings.collectAsState()
    val dj = graph.dj
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { rec.refresh() }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.width(260.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val (title, col) = when (st.state) {
                DjRecorder.REC -> "● GRAVANDO" to Fx.Red
                DjRecorder.PAUSED -> "❚❚ PAUSADO" to Fx.Amber
                else -> "PARADO" to Fx.TextDim
            }
            Text(title, color = col, fontSize = 16.sp, fontWeight = FontWeight.Black)
            Text(DjLibrary.time(st.seconds), color = Fx.Text, fontSize = 30.sp, fontFamily = Fx.Mono, modifier = Modifier.testTag("dj_rec_time"))
            if (st.dropped > 0) Caption("${st.dropped} amostras perdidas (armazenamento lento)", Fx.Amber)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (st.state == DjRecorder.IDLE) {
                    SmallKey("● GRAVAR", Fx.Red, Modifier.testTag("dj_rec_start")) {
                        val r = com.fxstudio.app.audio.AudioRuntime.state.value
                        if (!(r.running && r.source == com.fxstudio.app.audio.SourceKind.DJ)) dj.showMessage("Inicie o motor do DJ antes de gravar")
                        else rec.start()?.let { dj.showMessage(it) }
                    }
                } else {
                    SmallKey(if (st.state == DjRecorder.PAUSED) "▶ RETOMAR" else "❚❚ PAUSAR", Fx.Amber, Modifier.testTag("dj_rec_pause")) {
                        rec.pause(st.state != DjRecorder.PAUSED)
                    }
                    SmallKey("■ FINALIZAR", Fx.Text, Modifier.testTag("dj_rec_stop")) { rec.stop()?.let { dj.showMessage("Gravação salva: ${it.name}") } }
                    SmallKey("DESCARTAR", Fx.Red, Modifier.testTag("dj_rec_cancel")) { rec.cancel(); dj.showMessage("Gravação descartada") }
                }
            }
            Caption("Grava somente a saída final do DJ Mode: decks, efeitos e sampler (WAV 16-bit, ~11 MB por minuto). Notificações e outros apps não entram.")
            Caption("Continua com a tela apagada. Sair do DJ Mode ou parar o motor finaliza o arquivo.")
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Caption("GRAVAÇÕES (${list.size})")
            if (list.isEmpty()) Caption("Nenhuma gravação ainda.")
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.path }) { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel).padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("dj_rec_row"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name.removeSuffix(".wav"), color = Fx.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Caption("${DjLibrary.time(r.seconds)} · ${"%.1f".format(r.bytes / 1048576.0)} MB")
                        }
                        val busy = st.file == r.path && st.state != DjRecorder.IDLE
                        if (!busy) {
                            for (d in 0..1) SmallKey(if (d == 0) "A" else "B", DjColors.deck[d], Modifier.padding(start = 3.dp)) {
                                dj.loadFile(r.path, r.name.removeSuffix(".wav"), (r.seconds * 1000).toLong(), d)
                            }
                            SmallKey("COMPARTILHAR", Fx.Cyan, Modifier.padding(start = 3.dp)) { actions.shareFile(r.path) }
                            SmallKey("SALVAR EM MÚSICA", Fx.Cyan, Modifier.padding(start = 3.dp)) { actions.saveToMusic(r.path) { m -> dj.showMessage(m) } }
                            SmallKey("APAGAR", Fx.Red, Modifier.padding(start = 3.dp)) { confirmDelete = r.path }
                        } else Caption("gravando…", Fx.Red)
                    }
                }
            }
        }
    }
    confirmDelete?.let { p ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("Apagar gravação?") }, text = { Text(java.io.File(p).name) },
            confirmButton = { TextButton({ rec.delete(p); confirmDelete = null }) { Text("APAGAR") } },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("CANCELAR") } })
    }
}
