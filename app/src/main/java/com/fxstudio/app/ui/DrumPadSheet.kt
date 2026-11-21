package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.state.DrumController
import com.fxstudio.app.state.DrumPadMode
import com.fxstudio.app.state.FxSlotState
import com.fxstudio.app.state.NoteFx
import com.fxstudio.app.state.SlotTarget
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrumPadSheet(graph: AppGraph, actions: UiActions, index: Int, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Fx.Panel, contentColor = Fx.Text) {
        DrumPadSheetContent(graph, actions, index, onDismiss)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrumPadSheetContent(graph: AppGraph, actions: UiActions, index: Int, onClose: () -> Unit = {}) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val pad = st.working?.pads?.getOrNull(index) ?: return
    val col = drumGroupColor(d.groupOf(pad))
    val haptics = LocalHaptics.current
    val snd = d.catalog.sound(pad.sound)
    var picker by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    fun up(f: (com.fxstudio.app.state.DrumPadState) -> com.fxstudio.app.state.DrumPadState) = d.updatePad(index, f)

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding()) {
        Text(d.displayName(pad), fontSize = 22.sp, fontWeight = FontWeight.Black, color = col)
        Text(
            (if (pad.sound.startsWith(DrumController.SAMPLE_PREFIX)) "Sample do usuário · " + d.soundName(pad.sound)
            else "${snd?.name ?: pad.sound} · ${d.catalog.groupName(d.groupOf(pad))}") + " · pad ${index + 1}",
            color = Fx.TextDim, style = MaterialTheme.typography.labelMedium,
        )
        snd?.description?.let { Text(it, color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlowButton("TOCAR", false, col, Modifier.weight(1f), Icons.Rounded.PlayArrow) { ensurePadsEngine(actions); d.trigger(index, 1f); haptics.tick() }
            GlowButton("TROCAR SOM", false, Fx.Cyan, Modifier.weight(1.2f), Icons.Rounded.LibraryMusic) { picker = true }
            GlowButton("NOME", false, Fx.TextDim, Modifier.weight(0.8f), Icons.Rounded.Edit) { naming = true }
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("Comportamento")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DrumPadMode.entries.forEach { m -> GlowButton(m.label, pad.mode == m, Fx.Magenta) { up { it.copy(mode = m) }; haptics.tick() } }
        }
        Text(pad.mode.hint, color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        if (pad.mode == DrumPadMode.REPEAT || pad.mode == DrumPadMode.RETRIGGER) {
            Spacer(Modifier.height(6.dp))
            RateChips(d.catalog.rates, pad.repeatRate, Fx.Magenta) { r -> up { it.copy(repeatRate = r) } }
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("Som")
        FxSlider((pad.volumeDb + 40f) / 46f, { v -> up { it.copy(volumeDb = v * 46f - 40f) } }, "Volume", "%+.1f dB".format(pad.volumeDb), col,
            onReset = { up { it.copy(volumeDb = 0f) } })
        FxSlider((pad.pan + 1f) / 2f, { v -> up { it.copy(pan = (v * 2f - 1f).let { p -> if (kotlin.math.abs(p) < 0.04f) 0f else p }) } }, "Pan",
            when { pad.pan < -0.01f -> "L ${(-pad.pan * 100).roundToInt()}"; pad.pan > 0.01f -> "R ${(pad.pan * 100).roundToInt()}"; else -> "C" }, col,
            onReset = { up { it.copy(pan = 0f) } })
        FxSlider((pad.pitch + 24f) / 48f, { v -> up { it.copy(pitch = (v * 48f - 24f).roundToInt().toFloat()) } }, "Pitch",
            "%+d st".format(pad.pitch.roundToInt()), col, onReset = { up { it.copy(pitch = 0f) } })
        val decayNorm = (kotlin.math.ln(pad.decay / 0.1f) / kotlin.math.ln(40f)).coerceIn(0f, 1f)
        FxSlider(decayNorm, { v -> up { it.copy(decay = 0.1f * Math.pow(40.0, v.toDouble()).toFloat()) } }, "Decay / envelope",
            "%.2f×".format(pad.decay), col, onReset = { up { it.copy(decay = 1f) } })
        FxSlider((pad.attackMs / 200f), { v -> up { it.copy(attackMs = v * 200f) } }, "Attack", "%.0f ms".format(pad.attackMs), col,
            onReset = { up { it.copy(attackMs = 0f) } })
        FxSlider((pad.tone + 1f) / 2f, { v -> up { it.copy(tone = v * 2f - 1f) } }, "Tom (escuro ↔ brilhante)", "%+.2f".format(pad.tone), col,
            onReset = { up { it.copy(tone = 0f) } })
        FxSlider(pad.velSens, { v -> up { it.copy(velSens = v) } }, "Sensibilidade à intensidade", "${(pad.velSens * 100).roundToInt()}%", col,
            onReset = { up { it.copy(velSens = 0.7f) } })

        Spacer(Modifier.height(10.dp))
        SectionLabel("Envios")
        FxSlider(pad.reverbSend, { v -> up { it.copy(reverbSend = v) } }, "Reverb", "${(pad.reverbSend * 100).roundToInt()}%", Fx.Violet,
            onReset = { up { it.copy(reverbSend = 0f) } })
        FxSlider(pad.delaySend, { v -> up { it.copy(delaySend = v) } }, "Delay (no BPM)", "${(pad.delaySend * 100).roundToInt()}%", Fx.Cyan,
            onReset = { up { it.copy(delaySend = 0f) } })

        Spacer(Modifier.height(10.dp))
        SectionLabel("Choke group")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GlowButton("Padrão (${snd?.choke ?: 0})", pad.choke < 0, Fx.Amber) { up { it.copy(choke = -1) } }
            GlowButton("Nenhum", pad.choke == 0, Fx.Amber) { up { it.copy(choke = 0) } }
            (1..8).forEach { c -> GlowButton("$c", pad.choke == c, Fx.Amber) { up { it.copy(choke = c) } } }
        }
        Text("Pads no mesmo grupo cortam uns aos outros (ex.: chimbal fechado corta o aberto).", color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        SectionLabel("Grupo do mixer")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GlowButton("Automático", pad.group < 0, Fx.Electric) { up { it.copy(group = -1) } }
            d.catalog.groups.forEach { g -> GlowButton(g.name, pad.group == g.index, drumGroupColor(g.index)) { up { it.copy(group = g.index) } } }
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("Efeitos rítmicos do pad")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NoteFx.entries.forEach { n -> GlowButton(n.label, pad.noteFx == n, Fx.Green) { up { it.copy(noteFx = n) } } }
        }
        if (pad.noteFx != NoteFx.NONE) {
            Spacer(Modifier.height(6.dp))
            RateChips(d.catalog.rates, pad.noteRate, Fx.Green) { r -> up { it.copy(noteRate = r) } }
            FxSlider(pad.noteAmount, { v -> up { it.copy(noteAmount = v) } },
                when (pad.noteFx) { NoteFx.ROLL -> "Tamanho do rolo"; NoteFx.ECHO -> "Repetições"; else -> "Intensidade das batidas extras" },
                "${(pad.noteAmount * 100).roundToInt()}%", Fx.Green)
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("Cadeia de efeitos do pad")
        EffectChainEditor(graph, SlotTarget.Pad(index), col)

        Spacer(Modifier.height(12.dp))
        SectionLabel("Pad")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GlowButton("DUPLICAR", false, Fx.Cyan, icon = Icons.Rounded.ContentCopy) { d.duplicatePad(index) }
            GlowButton("MOVER", false, Fx.TextDim, icon = Icons.AutoMirrored.Rounded.ArrowBack) { d.movePad(index, -1); onClose() }
            GlowButton("MOVER", false, Fx.TextDim, icon = Icons.AutoMirrored.Rounded.ArrowForward) { d.movePad(index, 1); onClose() }
            GlowButton("RESTAURAR PAD", false, Fx.Amber, icon = Icons.Rounded.RestartAlt) { d.resetPad(index) }
            GlowButton("EXCLUIR", false, Fx.Red, icon = Icons.Rounded.Delete) { confirmDelete = true }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (picker) SoundPickerDialog(graph, actions, pad.sound, onPick = { d.setPadSound(index, it) }) { picker = false }
    if (naming) NameDialog("Nome do pad", d.displayName(pad), onDismiss = { naming = false }) { n ->
        up { it.copy(name = n.takeIf { x -> x != d.soundName(it.sound) }) }; naming = false
    }
    if (confirmDelete) ConfirmDialog("Excluir o pad \"${d.displayName(pad)}\"?", "O pad e a trilha dele no padrão atual serão removidos do kit.",
        onDismiss = { confirmDelete = false }) { confirmDelete = false; onClose(); d.deletePad(index) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RateChips(rates: List<String>, value: Int, col: Color, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rates.forEachIndexed { i, l -> GlowButton(l, value == i, col) { onPick(i) } }
    }
}

/** Effect slots of a pad, a group bus or the drum master. */
@Composable
fun EffectChainEditor(graph: AppGraph, target: SlotTarget, col: Color) {
    val d = graph.drums
    val st by d.state.collectAsState()
    var picking by remember { mutableStateOf<Int?>(null) }
    val chain = remember(st.working, target) { d.slots(target) }
    val max = d.slotCount(target)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chain.forEachIndexed { i, s -> SlotCard(graph, target, i, s, chain.size, col) { picking = i } }
        if (chain.size < max) {
            GlowButton("ADICIONAR EFEITO (${chain.size}/$max)", false, col, Modifier.fillMaxWidth(), Icons.Rounded.Add) { picking = chain.size }
        }
        Text("Ordem da cadeia: de cima para baixo. A intensidade mistura o efeito com o som original; desligar o efeito mantém os ajustes.",
            color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
    }
    picking?.let { slot ->
        EffectPickerDialog(graph, onDismiss = { picking = null }) { id, preset ->
            d.setSlotEffect(target, slot, id)
            preset.forEach { (p, v) -> d.setSlotParam(target, slot, p, v) }
            picking = null
        }
    }
}

@Composable
private fun SlotCard(graph: AppGraph, target: SlotTarget, slot: Int, s: FxSlotState, count: Int, col: Color, onChange: () -> Unit) {
    val d = graph.drums
    val def = d.catalog.effectDef(s.effectId, graph.catalog) ?: return
    var open by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${slot + 1}", color = Fx.TextFaint, fontFamily = Fx.Mono, modifier = Modifier.width(18.dp))
                Column(Modifier.weight(1f).clickable { onChange() }) {
                    Text(def.name, color = if (s.enabled) Color.White else Fx.TextDim, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(if (s.enabled) "ligado · toque no nome para trocar" else "desligado · toque no nome para trocar", color = Fx.TextFaint, fontSize = 9.sp)
                }
                IconButton(onClick = { d.setSlotEnabled(target, slot, !s.enabled) }) {
                    Icon(Icons.Rounded.PowerSettingsNew, if (s.enabled) "Desligar" else "Ligar", tint = if (s.enabled) Fx.Green else Fx.TextFaint)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FxSlider(s.mix, { d.setSlotMix(target, slot, it) }, "Intensidade", "${(s.mix * 100).roundToInt()}%", col, Modifier.weight(1f),
                    onReset = { d.setSlotMix(target, slot, 1f) })
                if (slot > 0) IconButton(onClick = { d.moveSlot(target, slot, -1) }) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir", tint = Fx.TextDim) }
                if (slot < count - 1) IconButton(onClick = { d.moveSlot(target, slot, 1) }) { Icon(Icons.Rounded.KeyboardArrowDown, "Descer", tint = Fx.TextDim) }
                IconButton(onClick = { open = !open }) { Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Parâmetros", tint = Fx.Cyan) }
                IconButton(onClick = { d.setSlotEffect(target, slot, null) }) { Icon(Icons.Rounded.Delete, "Remover", tint = Fx.Red) }
            }
            if (open) {
                Spacer(Modifier.height(8.dp))
                Text(def.description, color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                ParamGrid(def.params, col, value = { p -> s.params[p.id] ?: p.def }, set = { p, v -> d.setSlotParam(target, slot, p.id, v) })
                GlowButton("Restaurar parâmetros", false, Fx.Amber, Modifier.fillMaxWidth().padding(top = 6.dp), Icons.Rounded.RestartAlt) {
                    d.resetSlotParams(target, slot)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EffectChainSheet(graph: AppGraph, target: SlotTarget, onDismiss: () -> Unit) {
    val d = graph.drums
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val (title, col) = when (target) {
        is SlotTarget.Group -> "Efeitos do grupo ${d.catalog.groupName(target.group)}" to drumGroupColor(target.group)
        SlotTarget.Master -> "Efeitos do master dos Drums" to Fx.Electric
        is SlotTarget.Pad -> "Efeitos do pad" to Fx.Cyan
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Fx.Panel, contentColor = Fx.Text) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding()) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Black, color = col)
            Text(if (target == SlotTarget.Master) "Processa a soma de todos os pads e dos envios." else "Compartilhado por todos os pads deste grupo.",
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            EffectChainEditor(graph, target, col)
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Drum library first (impact / creative), then the 60 rack effects. */
@Composable
fun EffectPickerDialog(graph: AppGraph, onDismiss: () -> Unit, onPick: (String, Map<String, Float>) -> Unit) {
    val d = graph.drums
    data class Entry(val id: String, val name: String, val sub: String, val preset: Map<String, Float> = emptyMap())
    val sections = remember {
        val lib = d.catalog.library
        fun drumEntries(group: String) = lib.filter { it.group == group }.flatMap { e ->
            if (e.effect.id == "pitch_bend") listOf(Entry("pitch_bend", "Pitch Drop", "Desce a altura a cada batida", mapOf("direction" to 0f)),
                Entry("pitch_bend", "Pitch Rise", "Sobe a altura a cada batida", mapOf("direction" to 1f)))
            else listOf(Entry(e.effect.id, e.effect.name, e.effect.description))
        }
        listOf("Drum FX · Impacto" to drumEntries("impact"), "Drum FX · Criativos" to drumEntries("creative")) +
            FxCategory.entries.map { cat ->
                "Todos os efeitos · ${cat.label}" to graph.catalog.effects.filter { FxCategory.of(it.category) == cat }.map { Entry(it.id, it.name, it.description) }
            }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Escolher efeito") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp)) {
                sections.forEach { (title, list) ->
                    item { Text(title.uppercase(), color = Fx.Cyan, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                    items(list) { e ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(e.id, e.preset) }.padding(vertical = 6.dp, horizontal = 4.dp)) {
                            Text(e.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(e.sub, color = Fx.TextFaint, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
        containerColor = Fx.Panel2,
    )
}

/** All 45 instruments by group, user samples, and sample import. */
@Composable
fun SoundPickerDialog(graph: AppGraph, actions: UiActions, current: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Escolher som") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp)) {
                d.catalog.groups.forEach { g ->
                    item { Text(g.name.uppercase(), color = drumGroupColor(g.index), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                    items(d.catalog.sounds.filter { it.group == g.index }) { s ->
                        val sel = s.id == current
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (sel) drumGroupColor(g.index).copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { onPick(s.id); onDismiss() }.padding(vertical = 6.dp, horizontal = 4.dp),
                        ) {
                            Text(s.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(s.description, color = Fx.TextFaint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                item { Text("SAMPLES PRÓPRIOS", color = Fx.Electric, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                items(st.samples) { s ->
                    val key = DrumController.SAMPLE_PREFIX + s.slot
                    Text(s.name, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (key == current) Fx.Electric.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable { onPick(key); onDismiss() }.padding(vertical = 8.dp, horizontal = 4.dp))
                }
                item {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, Fx.Line, RoundedCornerShape(8.dp)).clickable {
                        actions.pickAudio { uri ->
                            scope.launch {
                                msg = "Decodificando…"
                                val r = withContext(Dispatchers.IO) { runCatching { SampleDecoder.displayName(ctx, uri) to SampleDecoder.decode(ctx, uri) } }
                                r.fold({ (name, audio) ->
                                    val slot = d.importSample(name, audio)
                                    if (slot >= 0) { onPick(DrumController.SAMPLE_PREFIX + slot); onDismiss() } else msg = "Sem espaço para mais samples."
                                }, { msg = "Não foi possível importar: ${it.message}" })
                            }
                        }
                    }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FileOpen, null, tint = Fx.Cyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Importar arquivo de áudio…", color = Fx.Cyan, fontWeight = FontWeight.Bold)
                    }
                }
                msg?.let { m -> item { Text(m, color = Fx.Amber, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
        containerColor = Fx.Panel2,
    )
}
