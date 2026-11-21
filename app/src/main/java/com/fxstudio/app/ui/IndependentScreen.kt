package com.fxstudio.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.engine.PadCatalog
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.state.FxController
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Led
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.PeakMeter
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.components.StatusChip
import com.fxstudio.app.ui.theme.Fx
import kotlin.math.roundToInt

private sealed interface PadFilter {
    data object All : PadFilter
    data object Sounds : PadFilter
    data object Playing : PadFilter
    data object Favorites : PadFilter
    data class Cat(val c: FxCategory) : PadFilter
}

/** Colour used for sound pads (FX Studio's own sources). */
private val SoundColor = Color(0xFF38D9FF)

/**
 * Independent Mode: pads play FX Studio's OWN synthesized sounds, processed by its DSP, on top of
 * whatever another app is playing. No capture, no audio focus request, no MediaSession.
 */
@Composable
fun IndependentScreen(graph: AppGraph, actions: UiActions, initialSection: IndSection = IndSection.FX) {
    var section by rememberSaveable { mutableStateOf(initialSection) }
    when (section) {
        IndSection.FX -> FxPadsScreen(graph, actions) { section = it }
        IndSection.DRUMS -> DrumPadsScreen(graph, actions) { section = it }
        IndSection.MACHINE -> DrumMachineScreen(graph, actions) { section = it }
        IndSection.KITS -> KitsScreen(graph, actions) { section = it }
    }
}

@Composable
private fun FxPadsScreen(graph: AppGraph, actions: UiActions, onSection: (IndSection) -> Unit) {
    val c = graph.controller
    val padStates by graph.padStates.collectAsState()
    val effects by c.effects.collectAsState()
    val pads by c.padStates.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf<PadFilter>(PadFilter.All) }
    var openPad by rememberSaveable { mutableStateOf<String?>(null) }
    val runtime by AudioRuntime.state.collectAsState()
    val haptics = LocalHaptics.current

    fun holdOf(padId: String) = if (PadCatalog.isSoundPad(padId)) pads[padId]?.mode == ActivationMode.HOLD else effects[padId]?.mode == ActivationMode.HOLD
    fun favOf(padId: String) = if (PadCatalog.isSoundPad(padId)) pads[padId]?.favorite == true else effects[padId]?.favorite == true
    fun subOf(padId: String) = if (PadCatalog.isSoundPad(padId)) "Som" else "♪ " + (pads[padId]?.sourceId?.let { c.pads.source(it)?.name }
        ?: c.padSource(padId)?.name.orEmpty())

    fun stateOf(padId: String): Int = c.padIndex(padId).let { if (it >= 0) padStates.getOrElse(it) { 0 } else 0 }
    fun down(padId: String) {
        val r = AudioRuntime.state.value
        // The pad works even if the mixer is off: the trigger is queued in the engine and sounds as
        // soon as the stream starts.
        if (!r.running || r.source != SourceKind.PADS) actions.startSource(SourceKind.PADS)
        c.padDown(padId, stateOf(padId))
        haptics.tick()
    }

    val soundIds = c.soundPadIds()
    val effectIds = graph.catalog.effects.map { it.id }
    val q = query.trim()
    fun matches(padId: String): Boolean {
        if (q.isEmpty()) return true
        val name = c.padDisplayName(padId)
        val src = c.padSource(padId)?.name.orEmpty()
        val cat = graph.catalog.byId(padId)?.let { FxCategory.of(it.category).label }.orEmpty()
        return name.contains(q, true) || src.contains(q, true) || cat.contains(q, true)
    }
    val visibleEffects = effectIds.filter { id ->
        matches(id) && when (val f = filter) {
            PadFilter.All -> true
            PadFilter.Sounds -> false
            PadFilter.Playing -> stateOf(id) != 0
            PadFilter.Favorites -> favOf(id)
            is PadFilter.Cat -> graph.catalog.byId(id)?.let { FxCategory.of(it.category) == f.c } == true
        }
    }
    val visibleSounds = soundIds.filter { id ->
        matches(id) && when (filter) {
            PadFilter.All, PadFilter.Sounds -> true
            PadFilter.Playing -> stateOf(id) != 0
            PadFilter.Favorites -> favOf(id)
            is PadFilter.Cat -> false
        }
    }
    val favorites = (soundIds + effectIds).filter { favOf(it) }
    val playing = padStates.count { it != 0 }

    Column {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { Header(graph) }
            item(span = { GridItemSpan(maxLineSpan) }) { ModeSwitch(graph) }
            item(span = { GridItemSpan(maxLineSpan) }) { NotificationBanner(graph, actions) }
            item(span = { GridItemSpan(maxLineSpan) }) { SectionTabs(IndSection.FX, onSection) }
            item(span = { GridItemSpan(maxLineSpan) }) { MixerPanel(graph, actions) }
            if (favorites.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionLabel("Favoritos")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(favorites, key = { it }) { id ->
                                Box(Modifier.width(112.dp)) {
                                    PadButton(graph, id, stateOf(id), holdOf(id), favOf(id), subOf(id), compact = true, onDown = { down(id) }, onUp = { c.padUp(id) },
                                        onOpen = { openPad = id })
                                }
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("Buscar pads (ex.: explosion, echo, scratch)") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, null) } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Fx.Electric, unfocusedBorderColor = Fx.Line,
                            focusedContainerColor = Fx.Panel, unfocusedContainerColor = Fx.Panel),
                    )
                    Spacer(Modifier.height(8.dp))
                    val filters = listOf<Pair<PadFilter, String>>(PadFilter.All to "Todos", PadFilter.Sounds to "Sons (${soundIds.size})",
                        PadFilter.Playing to "Tocando ($playing)", PadFilter.Favorites to "★ Favoritos") +
                        FxCategory.entries.map { PadFilter.Cat(it) to it.label }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filters) { (f, label) ->
                            val col = if (f is PadFilter.Cat) Fx.category(f.c) else Fx.Electric
                            FilterChip(
                                selected = filter == f, onClick = { filter = f; haptics.tick() }, label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = col.copy(alpha = 0.22f),
                                    selectedLabelColor = Color.White, containerColor = Fx.Panel, labelColor = Fx.TextDim),
                                border = FilterChipDefaults.filterChipBorder(true, filter == f, borderColor = Fx.Line, selectedBorderColor = col),
                            )
                        }
                    }
                }
            }
            if (visibleSounds.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Sons (${visibleSounds.size}) · fontes sintetizadas") }
                items(visibleSounds, key = { it }) { id ->
                    PadButton(graph, id, stateOf(id), holdOf(id), favOf(id), subOf(id), compact = false, onDown = { down(id) }, onUp = { c.padUp(id) }, onOpen = { openPad = id })
                }
            }
            if (visibleEffects.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Efeitos (${visibleEffects.size}) · som do pad processado pelo efeito") }
                items(visibleEffects, key = { it }) { id ->
                    PadButton(graph, id, stateOf(id), holdOf(id), favOf(id), subOf(id), compact = false, onDown = { down(id) }, onUp = { c.padUp(id) }, onOpen = { openPad = id })
                }
            }
            if (visibleEffects.isEmpty() && visibleSounds.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { Text("Nenhum pad encontrado.", color = Fx.TextDim, modifier = Modifier.padding(24.dp)) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(16.dp)) }
        }
        IndependentQuickBar(graph, playing)
    }
    openPad?.let { id -> PadSheet(graph, id) { openPad = null } }
}

@Composable
internal fun MixerPanel(graph: AppGraph, actions: UiActions, startExpanded: Boolean = true) {
    val c = graph.controller
    val runtime by AudioRuntime.state.collectAsState()
    val status by graph.status.collectAsState()
    val settings by c.settings.collectAsState()
    val g by c.globals.collectAsState()
    val haptics = LocalHaptics.current
    val active = runtime.running && runtime.source == SourceKind.PADS
    var expanded by rememberSaveable { mutableStateOf(startExpanded) }
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MESA INDEPENDENTE", color = Fx.TextDim, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(if (expanded) "▴" else "▾", color = Fx.Cyan, modifier = Modifier.clickable { expanded = !expanded }.padding(horizontal = 8.dp))
                Led(active, Fx.Green, size = 9.dp)
                Spacer(Modifier.width(6.dp))
                Text(if (active) "ATIVA" else "DESLIGADA", color = if (active) Fx.Green else Fx.TextDim, style = MaterialTheme.typography.labelMedium)
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                Text("Os pads e a bateria tocam sons do próprio FX Studio pela mesma saída do Spotify (ex.: a JBL), sem captura e sem pausar a música. " +
                    "Tocar um pad ou dar PLAY liga a mesa automaticamente.", color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))
            GlowButton(if (active) "DESLIGAR MESA" else "ATIVAR MESA", active, if (active) Fx.Red else Fx.Green, Modifier.fillMaxWidth(),
                icon = if (active) Icons.Rounded.Stop else Icons.Rounded.PlayArrow) {
                haptics.strong()
                if (active) actions.stopEngine() else actions.startSource(SourceKind.PADS)
            }
            if (runtime.running && !active) {
                Text("O motor está em uso pelo modo Processar (${runtime.source?.label}). Tocar um pad troca para a mesa independente.",
                    color = Fx.Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(10.dp))
            PeakMeter(status.outPeak, "OUT")
            if (!expanded) return@Column
            Spacer(Modifier.height(8.dp))
            FxSlider((g.masterDb + 30f) / 36f, { v -> c.updateGlobals { it.copy(masterDb = v * 36f - 30f) } }, "Master Volume",
                "%+.1f dB".format(g.masterDb), Fx.Electric, onReset = { c.updateGlobals { it.copy(masterDb = 0f) } })
            Spacer(Modifier.height(6.dp))
            FxSlider(g.intensity, { v -> c.updateGlobals { it.copy(intensity = v) } }, "Intensidade global dos efeitos",
                "${(g.intensity * 100).roundToInt()}%", Fx.Magenta, onReset = { c.updateGlobals { it.copy(intensity = 1f) } })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton("All Off corta caudas", settings.allOffCutsTails, Fx.Violet, Modifier.weight(1f)) {
                    c.updateSettings { it.copy(allOffCutsTails = !it.allOffCutsTails) }
                }
                GlowButton("Parar ao desconectar", settings.stopOnNoisy, Fx.Violet, Modifier.weight(1f)) {
                    c.updateSettings { it.copy(stopOnNoisy = !it.stopOnNoisy) }
                }
            }
        }
    }
}

@Composable
private fun IndependentQuickBar(graph: AppGraph, playing: Int) {
    val c = graph.controller
    val g by c.globals.collectAsState()
    val status by graph.status.collectAsState()
    val haptics = LocalHaptics.current
    Row(
        Modifier.fillMaxWidth().background(Fx.Panel).border(1.dp, Fx.Line).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Led(status.running, Fx.Green, size = 9.dp)
        Column(Modifier.weight(1f)) {
            Text("$playing tocando", color = Fx.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            PeakMeter(status.outPeak, "OUT")
        }
        GlowButton("BYPASS FX", g.bypass, Fx.Amber, icon = Icons.Rounded.PowerSettingsNew) {
            c.updateGlobals { it.copy(bypass = !it.bypass) }; haptics.strong()
        }
        GlowButton("ALL OFF", false, Fx.Red) { c.padsAllOff(); haptics.strong() }
    }
}

/**
 * A pad that reacts on PRESS-DOWN (not on release) for minimum latency. TOGGLE: press starts, the
 * next press stops (one-shots stop by themselves). HOLD: sounds while the finger is down.
 */
@Composable
fun PadButton(
    graph: AppGraph,
    padId: String,
    nativeState: Int,
    hold: Boolean,
    fav: Boolean,
    subtitle: String,
    compact: Boolean,
    onDown: () -> Unit,
    onUp: () -> Unit,
    onOpen: () -> Unit,
) {
    val c = graph.controller
    val sound = PadCatalog.isSoundPad(padId)
    val def = if (sound) null else graph.catalog.byId(padId)
    val col = def?.let { Fx.category(FxCategory.of(it.category)) } ?: SoundColor
    val playing = nativeState == FxController.PAD_PLAYING
    val tail = nativeState == FxController.PAD_TAIL
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, label = "padScale")
    val border by animateColorAsState(if (playing || pressed) col else if (tail) Fx.Amber.copy(alpha = 0.6f) else Fx.Line, label = "padBorder")
    Box(
        Modifier
            .scale(scale)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (playing || pressed) Brush.verticalGradient(listOf(col.copy(alpha = 0.38f), col.copy(alpha = 0.12f)))
                else Brush.verticalGradient(listOf(Fx.Panel2, Fx.Panel)),
            )
            .border(if (playing) 1.5.dp else 1.dp, border, RoundedCornerShape(14.dp))
            .pointerInput(padId) {
                detectTapGestures(onPress = {
                    pressed = true
                    onDown()
                    tryAwaitRelease()
                    onUp()
                    pressed = false
                })
            }
            .heightIn(min = if (compact) 76.dp else 96.dp)
            .padding(9.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Led(playing || tail, if (tail) Fx.Amber else col, pulsing = tail, size = 8.dp)
                Spacer(Modifier.width(5.dp))
                Text(if (hold) "HOLD" else "TGL", color = if (hold) Fx.Magenta else Fx.TextFaint, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorito", tint = if (fav) Fx.Amber else Fx.TextFaint,
                    modifier = Modifier.size(16.dp).clickable { c.togglePadFavorite(padId) })
            }
            Spacer(Modifier.height(4.dp))
            Text(c.padDisplayName(padId), color = if (playing) Color.White else Fx.Text, fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
            if (!compact) {
                Text(subtitle, color = col.copy(alpha = 0.85f), fontSize = 9.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (playing) col else Fx.Line))
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.Tune, "Configurar pad", tint = Fx.TextDim, modifier = Modifier.size(18.dp).clickable(onClick = onOpen))
            }
        }
    }
}
