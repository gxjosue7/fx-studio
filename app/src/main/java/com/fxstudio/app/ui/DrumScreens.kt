package com.fxstudio.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.engine.DrumCatalog
import com.fxstudio.app.state.DrumController
import com.fxstudio.app.state.DrumKit
import com.fxstudio.app.state.DrumPadMode
import com.fxstudio.app.state.DrumPadState
import com.fxstudio.app.state.NoteFx
import com.fxstudio.app.state.SlotTarget
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Led
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.PeakMeter
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Sub-sections of the Independent Mode. */
enum class IndSection(val label: String) { FX("FX PADS"), DRUMS("DRUM PADS"), MACHINE("DRUM MACHINE"), KITS("KITS") }

private val GroupColors = listOf(
    Color(0xFFFF5D73), Color(0xFFFFB547), Color(0xFF38D9FF), Color(0xFFFFE066), Color(0xFF8B5CF6), Color(0xFF34D399), Color(0xFFD946EF),
)

fun drumGroupColor(g: Int): Color = GroupColors.getOrElse(g) { Fx.Electric }

@Composable
internal fun SectionTabs(section: IndSection, onSection: (IndSection) -> Unit) {
    val haptics = LocalHaptics.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        IndSection.entries.forEach { s ->
            val sel = s == section
            val col = if (s == IndSection.FX) Fx.Cyan else Fx.Violet
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (sel) col.copy(alpha = 0.22f) else Fx.Panel)
                    .border(1.dp, if (sel) col else Fx.Line, RoundedCornerShape(10.dp))
                    .clickable { onSection(s); haptics.tick() }.padding(vertical = 10.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(s.label, color = if (sel) Color.White else Fx.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, maxLines = 2, lineHeight = 12.sp)
            }
        }
    }
}

private var lastPadsStartRequest = 0L

/**
 * Starts the Independent Mode engine if needed. Rapid taps while the service is still starting must
 * not restart the stream again and again, so requests are de-duplicated for 1.5 s. Taps made before
 * the stream runs are discarded by the engine after 250 ms (they never fire late).
 */
internal fun ensurePadsEngine(actions: UiActions, force: Boolean = false) {
    val r = AudioRuntime.state.value
    if (r.running && r.source == SourceKind.PADS) return
    val now = android.os.SystemClock.elapsedRealtime()
    if (!force && now - lastPadsStartRequest < 1500) return
    lastPadsStartRequest = now
    actions.startSource(SourceKind.PADS)
}

@Composable
private fun DrumTop(graph: AppGraph, actions: UiActions, section: IndSection, onSection: (IndSection) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Header(graph)
        ModeSwitch(graph)
        NotificationBanner(graph, actions)
        SectionTabs(section, onSection)
        MixerPanel(graph, actions, startExpanded = false)
    }
}

// ================================================================================== DRUM PADS
private const val PADS_PER_PAGE = 16

/**
 * Drum Pads: the pad grid is FIXED (4 x 4 per page, never scrolls). Pads fire on touch-down for
 * minimum latency, so they must never sit inside a scrolling container: a finger that only wanted
 * to scroll would play every pad it landed on.
 */
@Composable
fun DrumPadsScreen(graph: AppGraph, actions: UiActions, onSection: (IndSection) -> Unit) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val poll by graph.drumPoll.collectAsState()
    var filter by rememberSaveable { mutableIntStateOf(-1) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var openPad by rememberSaveable { mutableStateOf<Int?>(null) }
    var picker by remember { mutableStateOf(false) }
    val haptics = LocalHaptics.current
    val kit = st.working ?: return
    val groups = d.catalog.groups
    val visible = kit.pads.withIndex().filter { (_, p) -> filter == -1 || (filter == 99 && p.sound.startsWith(DrumController.SAMPLE_PREFIX)) || d.groupOf(p) == filter }
    val showAdd = filter == -1 && kit.pads.size < d.catalog.limits.maxPads
    val tiles = visible.size + if (showAdd) 1 else 0
    val pages = maxOf(1, (tiles + PADS_PER_PAGE - 1) / PADS_PER_PAGE)
    val pg = page.coerceIn(0, pages - 1)

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            SectionTabs(IndSection.DRUMS, onSection)
            DrumEngineRow(graph, actions)
            KitBar(graph, kit, onSection)
            SequencerBanner(graph)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("ROLL CAIXA" to DrumCatalog.PERF_SNARE_ROLL, "ROLL BUMBO" to DrumCatalog.PERF_KICK_ROLL,
                    "ROLL HI-HAT" to DrumCatalog.PERF_HAT_ROLL, "DRUM FILL" to DrumCatalog.PERF_FILL).forEach { (label, a) ->
                    SmallAction(label, Fx.Magenta, Modifier.weight(1f)) { ensurePadsEngine(actions); d.perform(a); haptics.tick() }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val chips = listOf(-1 to "Todos (${kit.pads.size})") + groups.map { g -> g.index to g.name } +
                    if (st.samples.isNotEmpty()) listOf(99 to "Samples") else emptyList()
                items(chips) { (g, label) ->
                    val col = if (g in 0..6) drumGroupColor(g) else Fx.Electric
                    FilterChip(selected = filter == g, onClick = { filter = g; page = 0; haptics.tick() }, label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = col.copy(alpha = 0.22f), selectedLabelColor = Color.White,
                            containerColor = Fx.Panel, labelColor = Fx.TextDim),
                        border = FilterChipDefaults.filterChipBorder(true, filter == g, borderColor = Fx.Line, selectedBorderColor = col))
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
            val gap = 7.dp
            val pagerH = if (pages > 1) 40.dp else 0.dp
            val cell = minOf((maxWidth - gap * 3) / 4, (maxHeight - gap * 3 - pagerH) / 4).coerceAtLeast(40.dp)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                for (r in 0 until 4) {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (c in 0 until 4) {
                            val t = pg * PADS_PER_PAGE + r * 4 + c
                            when {
                                t < visible.size -> {
                                    val iv = visible[t]
                                    key(iv.value.id) {
                                        DrumPadButton(graph, actions, iv.index, iv.value, poll.levels.getOrElse(iv.index) { 0f },
                                            poll.triggers.getOrElse(iv.index) { 0 }, poll.repeating.getOrElse(iv.index) { false }, st.touchVelocity,
                                            Modifier.size(cell)) { openPad = iv.index }
                                    }
                                }
                                t == visible.size && showAdd -> Box(
                                    Modifier.size(cell).clip(RoundedCornerShape(14.dp)).border(1.dp, Fx.Line, RoundedCornerShape(14.dp))
                                        .clickable { picker = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(Icons.Rounded.Add, null, tint = Fx.TextDim)
                                        Text("PAD", color = Fx.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                else -> Spacer(Modifier.size(cell))
                            }
                        }
                    }
                }
                if (pages > 1) {
                    Row(Modifier.height(34.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("PÁGINA", color = Fx.TextFaint, fontSize = 10.sp)
                        for (i in 0 until pages) SmallAction("${i + 1}", if (i == pg) Fx.Cyan else Fx.TextDim, Modifier.width(44.dp), selected = i == pg) { page = i }
                    }
                }
            }
        }
        DrumQuickBar(graph)
    }
    openPad?.let { i -> if (i in kit.pads.indices) DrumPadSheet(graph, actions, i) { openPad = null } else openPad = null }
    if (picker) SoundPickerDialog(graph, actions, null, onPick = { d.addPad(it) }) { picker = false }
}

/** Compact engine status for the Drums sections (the full header lives in FX PADS). */
@Composable
private fun DrumEngineRow(graph: AppGraph, actions: UiActions) {
    val runtime by AudioRuntime.state.collectAsState()
    val status by graph.status.collectAsState()
    val route by graph.routes.route.collectAsState()
    val haptics = LocalHaptics.current
    val active = runtime.running && runtime.source == SourceKind.PADS
    Row(verticalAlignment = Alignment.CenterVertically) {
        Led(active, Fx.Green, size = 9.dp)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(if (active) "MESA ATIVA" else "MESA DESLIGADA", color = if (active) Fx.Green else Fx.TextDim, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                when { status.failed -> "Áudio interrompido"; status.restarting -> "Reconectando…"; else -> route.label },
                color = if (status.failed) Fx.Red else if (status.restarting) Fx.Amber else Fx.TextFaint, fontSize = 10.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SmallAction(if (active) "DESLIGAR" else "ATIVAR", if (active) Fx.Red else Fx.Green, Modifier.width(96.dp)) {
            haptics.strong()
            if (active) actions.stopEngine() else ensurePadsEngine(actions, force = true)
        }
    }
}

/** Always visible while the Drum Machine plays or records: pads lighting up are the sequence, not ghosts. */
@Composable
private fun SequencerBanner(graph: AppGraph) {
    val d = graph.drums
    val playing by d.playing.collectAsState()
    val rec by d.recording.collectAsState()
    val st by d.state.collectAsState()
    if (!playing && !rec) return
    val col = if (rec) Fx.Red else Fx.Green
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(col.copy(alpha = 0.12f)).border(1.dp, col.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Led(true, col, pulsing = true, size = 8.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            buildString {
                append("DRUM MACHINE TOCANDO · ${st.seq.bpm.roundToInt()} BPM")
                if (rec) append(" · GRAVANDO SEUS TOQUES")
                if (st.seq.randomPerc > 0f) append(" · Random Perc ${(st.seq.randomPerc * 100).roundToInt()}%")
            },
            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), lineHeight = 13.sp,
        )
        SmallAction("STOP", Fx.Red, Modifier.width(64.dp)) { d.stop() }
    }
}

@Composable
private fun SmallAction(label: String, col: Color, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(34.dp).clip(RoundedCornerShape(9.dp)).background(if (selected) col.copy(alpha = 0.25f) else Fx.Panel2)
            .border(1.dp, if (selected) col else col.copy(alpha = 0.45f), RoundedCornerShape(9.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) Color.White else col, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

@Composable
private fun KitBar(graph: AppGraph, kit: DrumKit, onSection: (IndSection) -> Unit) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val dirty = st.working != st.kits.firstOrNull { it.id == st.kitId }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("KIT", color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
                Text(kit.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${kit.pads.size} pads" + if (dirty) " · alterações não salvas" else "", color = if (dirty) Fx.Amber else Fx.TextFaint, fontSize = 11.sp)
            }
            if (dirty) GlowButton("SALVAR", false, Fx.Green, icon = Icons.Rounded.Save) { d.saveKit() }
            Spacer(Modifier.width(6.dp))
            GlowButton("KITS", false, Fx.Violet) { onSection(IndSection.KITS) }
        }
    }
}

@Composable
private fun DrumPadButton(
    graph: AppGraph, actions: UiActions, index: Int, pad: DrumPadState, level: Float, trig: Int, repeating: Boolean, touchVelocity: Boolean,
    modifier: Modifier, onOpen: () -> Unit,
) {
    val d = graph.drums
    val g = d.groupOf(pad)
    val col = drumGroupColor(g)
    val haptics = LocalHaptics.current
    val flash = remember { Animatable(0f) }
    var lastTrig by remember { mutableIntStateOf(trig) }
    LaunchedEffect(trig) {
        if (trig != lastTrig) {
            lastTrig = trig
            flash.snapTo(1f)
            flash.animateTo(0f, tween(240))
        }
    }
    var pressed by remember { mutableStateOf(false) }
    val mode by rememberUpdatedState(pad.mode)
    val tv by rememberUpdatedState(touchVelocity)
    val lit = maxOf(flash.value, if (pressed) 0.7f else 0f)
    Box(
        modifier
            .testTag("drumpad")
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.verticalGradient(listOf(col.copy(alpha = 0.16f + 0.5f * lit), Fx.Panel)))
            .border(if (repeating) 2.dp else if (lit > 0.05f) 1.5.dp else 1.dp,
                if (repeating) Fx.Magenta else if (lit > 0.05f) col else col.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .pointerInput(index) {
                detectTapGestures(onPress = { o ->
                    pressed = true
                    try {
                        val vel = if (tv) (1f - 0.6f * (o.y / size.height)).coerceIn(0.35f, 1f) else 1f
                        ensurePadsEngine(actions)
                        d.trigger(index, vel)
                        haptics.tick()
                        tryAwaitRelease()
                    } finally {
                        // Also runs when the gesture is cancelled or the pad leaves the screen while held:
                        // a lost release would leave a Gate ringing or a Retrigger repeating forever.
                        if (mode == DrumPadMode.GATE || mode == DrumPadMode.RETRIGGER) d.release(index)
                        pressed = false
                    }
                })
            }
            .padding(7.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Led(repeating || level > 0.03f || lit > 0.3f, if (repeating) Fx.Magenta else col, pulsing = repeating, size = 7.dp)
                Spacer(Modifier.width(4.dp))
                val badge = when (pad.mode) { DrumPadMode.ONE_SHOT -> ""; DrumPadMode.GATE -> "GATE"; DrumPadMode.REPEAT -> "RPT"; DrumPadMode.RETRIGGER -> "RTG" }
                val fx = pad.chain.count { it.enabled } + if (pad.noteFx != NoteFx.NONE) 1 else 0
                Text(listOf(badge, if (fx > 0) "FX$fx" else "").filter { it.isNotEmpty() }.joinToString(" "), color = Fx.Magenta, fontSize = 8.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                Icon(Icons.Rounded.Tune, "Configurar", tint = Fx.TextDim, modifier = Modifier.size(17.dp).clickable(onClick = onOpen))
            }
            Spacer(Modifier.height(3.dp))
            Text(d.displayName(pad), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, lineHeight = 13.sp)
            Text(
                if (repeating) (if (pad.mode == DrumPadMode.REPEAT) "REPEAT · toque p/ parar" else "REPETINDO")
                else if (pad.sound.startsWith(DrumController.SAMPLE_PREFIX)) "Sample" else d.catalog.groupName(g),
                color = if (repeating) Fx.Magenta else col.copy(alpha = 0.9f), fontSize = 8.sp, maxLines = 1, fontWeight = if (repeating) FontWeight.Bold else null,
            )
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Fx.Line)) {
                Box(Modifier.fillMaxWidth(level.coerceIn(0f, 1f)).fillMaxHeight().background(col))
            }
        }
    }
}

@Composable
internal fun DrumQuickBar(graph: AppGraph) {
    val d = graph.drums
    val c = graph.controller
    val g by c.globals.collectAsState()
    val status by graph.status.collectAsState()
    val poll by graph.drumPoll.collectAsState()
    val st by d.state.collectAsState()
    val haptics = LocalHaptics.current
    val fxOn = remember(st.working) { d.activeFxCount() }
    Row(
        Modifier.fillMaxWidth().background(Fx.Panel).border(1.dp, Fx.Line).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Led(status.running, Fx.Green, size = 9.dp)
        Column(Modifier.weight(1f)) {
            Text("${poll.voices} vozes · FX $fxOn", color = Fx.Text, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            PeakMeter(status.outPeak, "OUT")
        }
        GlowButton("FX OFF", false, Fx.Violet) { d.drumFxAllOff(); haptics.strong() }
        GlowButton("BYPASS", g.bypass, Fx.Amber, icon = Icons.Rounded.PowerSettingsNew) { c.updateGlobals { it.copy(bypass = !it.bypass) }; haptics.strong() }
        GlowButton("PARAR", false, Fx.Red, icon = Icons.Rounded.Stop) { d.stopAll(); haptics.strong() }
    }
}

// ================================================================================== DRUM MACHINE
@Composable
fun DrumMachineScreen(graph: AppGraph, actions: UiActions, onSection: (IndSection) -> Unit) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val poll by graph.drumPoll.collectAsState()
    var openPad by rememberSaveable { mutableStateOf<Int?>(null) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var mixView by rememberSaveable { mutableStateOf(false) }
    val kit = st.working ?: return
    val pages = (st.seq.steps + 7) / 8
    if (page >= pages) page = 0
    Column {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { DrumTop(graph, actions, IndSection.MACHINE, onSection) }
            item { TransportPanel(graph, actions) }
            item { PatternBar(graph) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (pg in 0 until pages) {
                            val here = poll.step >= 0 && poll.step / 8 == pg
                            val sel = pg == page
                            Box(
                                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) Fx.Electric.copy(alpha = 0.25f) else Fx.Panel)
                                    .border(if (here) 2.dp else 1.dp, if (here) Fx.Cyan else if (sel) Fx.Electric else Fx.Line, RoundedCornerShape(8.dp))
                                    .clickable { page = pg },
                                contentAlignment = Alignment.Center,
                            ) { Text("${pg * 8 + 1}–${minOf(st.seq.steps, pg * 8 + 8)}", color = if (sel) Color.White else Fx.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlowButton("PASSOS", !mixView, Fx.Violet, Modifier.weight(1f)) { mixView = false }
                        GlowButton("VOLUMES", mixView, Fx.Violet, Modifier.weight(1f)) { mixView = true }
                    }
                }
            }
            item { StepHeader(st.seq.steps, page, poll.step) }
            kit.pads.forEachIndexed { i, p ->
                item(key = p.id) {
                    StepRow(graph, actions, i, p, st.seq.steps, page, poll.step, mixView, poll.triggers.getOrElse(i) { 0 }) { openPad = i }
                }
            }
            item {
                Text("Toque num passo: liga (100) → acento (127) → fantasma (60) → desliga. Toque no nome para ouvir; segure para configurar o pad. " +
                    "O sequenciador roda no motor de áudio: o ritmo não depende da tela nem do Spotify.",
                    color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
            }
        }
        DrumQuickBar(graph)
    }
    openPad?.let { i -> if (i in kit.pads.indices) DrumPadSheet(graph, actions, i) { openPad = null } else openPad = null }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransportPanel(graph: AppGraph, actions: UiActions) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val playing by d.playing.collectAsState()
    val rec by d.recording.collectAsState()
    val poll by graph.drumPoll.collectAsState()
    val haptics = LocalHaptics.current
    val q = st.seq
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton(if (playing) "STOP" else "PLAY", playing, if (playing) Fx.Red else Fx.Green, Modifier.weight(1.2f),
                    if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow) {
                    if (!playing) ensurePadsEngine(actions)
                    d.togglePlay(); haptics.strong()
                }
                GlowButton("REC", rec, Fx.Red, Modifier.weight(0.8f), Icons.Rounded.FiberManualRecord) {
                    if (!rec) { ensurePadsEngine(actions); if (!playing) d.play() }
                    d.setRecord(!rec); haptics.tick()
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PASSO", color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
                    Text(if (poll.step >= 0) "${poll.step + 1}/${q.steps}" else "—", color = Fx.Cyan, fontFamily = Fx.Mono, fontSize = 18.sp,
                        fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { d.setSeq { it.copy(bpm = (it.bpm - 1f).roundToInt().toFloat()) } }) { Text("−", color = Fx.Text, fontSize = 22.sp) }
                FxSlider((q.bpm - 40f) / 260f, { v -> d.setSeq { it.copy(bpm = (40f + v * 260f).roundToInt().toFloat()) } }, "BPM",
                    "${q.bpm.roundToInt()}", Fx.Electric, Modifier.weight(1f), onReset = { d.setSeq { it.copy(bpm = 120f) } })
                IconButton(onClick = { d.setSeq { it.copy(bpm = (it.bpm + 1f).roundToInt().toFloat()) } }) { Text("+", color = Fx.Text, fontSize = 22.sp) }
            }
            FxSlider(q.swing, { v -> d.setSeq { it.copy(swing = v) } }, "Swing", "${(50 + q.swing * 25).roundToInt()}%", Fx.Violet,
                onReset = { d.setSeq { it.copy(swing = 0f) } })
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GlowButton("16 PASSOS", q.steps == 16, Fx.Electric) { d.setSeq { it.copy(steps = 16) } }
                GlowButton("32 PASSOS", q.steps == 32, Fx.Electric) { d.setSeq { it.copy(steps = 32) } }
                GlowButton("LOOP", q.loop, Fx.Green) { d.setSeq { it.copy(loop = !it.loop) } }
                Text("Quantização:", color = Fx.TextDim, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                listOf("1/16", "1/8", "1/4").forEachIndexed { i, l -> GlowButton(l, q.quantize == i, Fx.Cyan) { d.setSeq { it.copy(quantize = i) } } }
            }
            Spacer(Modifier.height(8.dp))
            FxSlider(q.humanize, { v -> d.setSeq { it.copy(humanize = v) } }, "Humanizar (tempo e velocidade)", "${(q.humanize * 100).roundToInt()}%",
                Fx.Magenta, onReset = { d.setSeq { it.copy(humanize = 0f) } })
            Spacer(Modifier.height(6.dp))
            FxSlider(q.randomPerc, { v -> d.setSeq { it.copy(randomPerc = v) } }, "Random Percussion (só com PLAY)", "${(q.randomPerc * 100).roundToInt()}%",
                drumGroupColor(DrumCatalog.G_PERC), onReset = { d.setSeq { it.copy(randomPerc = 0f) } })
            if (rec) Text("Gravando: toque nos Drum Pads; cada toque entra no passo mais próximo (${listOf("1/16", "1/8", "1/4")[q.quantize]}).",
                color = Fx.Red, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun PatternBar(graph: AppGraph) {
    val d = graph.drums
    val st by d.state.collectAsState()
    var naming by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val haptics = LocalHaptics.current
    val cur = st.patterns.firstOrNull { it.id == st.patternId }
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("PADRÃO", color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
                    Text(d.patternName(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                    cur?.description?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Fx.TextFaint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                IconButton(onClick = { d.savePattern(); haptics.tick() }) { Icon(Icons.Rounded.Save, "Salvar padrão", tint = Fx.Green) }
                IconButton(onClick = { naming = "" }) { Icon(Icons.Rounded.Add, "Salvar como", tint = Fx.Cyan) }
                if (cur != null && !cur.builtIn) {
                    IconButton(onClick = { naming = cur.name }) { Icon(Icons.Rounded.Edit, "Renomear", tint = Fx.TextDim) }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Excluir", tint = Fx.Red) }
                }
                IconButton(onClick = { d.clearPattern() }) { Icon(Icons.Rounded.RestartAlt, "Limpar", tint = Fx.Amber) }
            }
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(st.patterns, key = { it.id }) { p ->
                    val sel = p.id == st.patternId
                    FilterChip(selected = sel, onClick = { d.loadPattern(p.id); haptics.tick() },
                        label = { Text((if (p.builtIn) "" else "★ ") + p.name + " · ${p.bpm.roundToInt()}") },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Fx.Electric.copy(alpha = 0.25f), selectedLabelColor = Color.White,
                            containerColor = Fx.Panel, labelColor = Fx.TextDim),
                        border = FilterChipDefaults.filterChipBorder(true, sel, borderColor = Fx.Line, selectedBorderColor = Fx.Electric))
                }
            }
        }
    }
    naming?.let { initial ->
        NameDialog(if (initial.isEmpty()) "Salvar padrão como" else "Renomear padrão", initial, onDismiss = { naming = null }) { name ->
            if (initial.isEmpty()) d.savePatternAs(name) else cur?.let { d.renamePattern(it.id, name) }
            naming = null
        }
    }
    if (confirmDelete && cur != null) {
        ConfirmDialog("Excluir \"${cur.name}\"?", "Esta ação não pode ser desfeita.", onDismiss = { confirmDelete = false }) {
            d.deletePattern(cur.id); confirmDelete = false
        }
    }
}

private val NameColWidth = 92.dp

@Composable
private fun StepHeader(steps: Int, page: Int, current: Int) {
    val range = pageRange(steps, page)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("INSTRUMENTO", color = Fx.TextFaint, fontSize = 9.sp, modifier = Modifier.width(NameColWidth + 52.dp))
        Row(Modifier.weight(1f)) {
            for (s in range) {
                Box(Modifier.weight(1f).padding(horizontal = 1.dp), contentAlignment = Alignment.Center) {
                    Text("${s + 1}", color = if (s == current) Fx.Cyan else if (s % 4 == 0) Fx.Text else Fx.TextFaint, fontSize = 9.sp,
                        fontFamily = Fx.Mono, fontWeight = if (s == current) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

/** Steps shown on one page (8 steps per page: half a bar of 1/16 notes). */
private fun pageRange(steps: Int, page: Int): IntRange = (page * 8) until minOf(steps, page * 8 + 8)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StepRow(
    graph: AppGraph, actions: UiActions, index: Int, pad: DrumPadState, steps: Int, page: Int, current: Int,
    mixView: Boolean, trig: Int, onOpen: () -> Unit,
) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val col = drumGroupColor(d.groupOf(pad))
    val haptics = LocalHaptics.current
    val muted = pad.id in st.mute
    val solo = pad.id in st.solo
    val flash = remember { Animatable(0f) }
    var lastTrig by remember { mutableIntStateOf(trig) }
    LaunchedEffect(trig) { if (trig != lastTrig) { lastTrig = trig; flash.snapTo(1f); flash.animateTo(0f, tween(200)) } }
    val track = st.pattern.tracks[pad.id]
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.width(NameColWidth).height(30.dp).clip(RoundedCornerShape(8.dp))
                .background(col.copy(alpha = 0.12f + 0.4f * flash.value))
                .combinedClickable(onClick = { ensurePadsEngine(actions); d.trigger(index, 1f); haptics.tick() }, onLongClick = onOpen)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(d.displayName(pad), color = if (muted) Fx.TextFaint else Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(4.dp))
        SmallToggle("M", muted, Fx.Amber) { d.toggleMute(pad.id) }
        SmallToggle("S", solo, Fx.Green) { d.toggleSolo(pad.id) }
        if (mixView) {
            FxSlider((pad.volumeDb + 40f) / 46f, { v -> d.updatePad(index) { it.copy(volumeDb = (v * 46f - 40f)) } }, "Volume",
                "%+.1f dB".format(pad.volumeDb), col, Modifier.weight(1f).padding(start = 6.dp), onReset = { d.updatePad(index) { it.copy(volumeDb = 0f) } })
        } else {
            Row(Modifier.weight(1f)) {
                for (s in pageRange(steps, page)) {
                    val v = track?.getOrNull(s) ?: 0
                    val beat = (s / 4) % 2 == 0
                    val base = if (beat) Fx.Panel3 else Fx.Panel2
                    val fill = when { v == 0 -> base; v >= 120 -> col; v >= 80 -> col.copy(alpha = 0.75f); else -> col.copy(alpha = 0.35f) }
                    Box(
                        Modifier.weight(1f).height(32.dp).padding(1.5.dp).clip(RoundedCornerShape(5.dp)).background(fill)
                            .border(if (s == current) 1.5.dp else 0.dp, if (s == current) Color.White else Color.Transparent, RoundedCornerShape(5.dp))
                            .clickable { d.cycleStep(pad.id, s); haptics.tick() },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallToggle(label: String, on: Boolean, col: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(24.dp, 30.dp).padding(1.dp).clip(RoundedCornerShape(6.dp)).background(if (on) col.copy(alpha = 0.35f) else Fx.Panel)
            .border(1.dp, if (on) col else Fx.Line, RoundedCornerShape(6.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) Color.White else Fx.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
}

// ================================================================================== KITS
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KitsScreen(graph: AppGraph, actions: UiActions, onSection: (IndSection) -> Unit) {
    val d = graph.drums
    val st by d.state.collectAsState()
    val haptics = LocalHaptics.current
    var naming by remember { mutableStateOf<Pair<String?, String>?>(null) }  // (kitId or null = save as, initial)
    var confirm by remember { mutableStateOf<String?>(null) }
    var restoreAll by remember { mutableStateOf(false) }
    var busFx by remember { mutableStateOf<SlotTarget?>(null) }
    var sampleMsg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val kit = st.working ?: return
    val dirty = st.working != st.kits.firstOrNull { it.id == st.kitId }
    Column {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { DrumTop(graph, actions, IndSection.KITS, onSection) }
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        Text("KIT ATUAL", color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
                        Text(kit.name, color = Color.White, fontWeight = FontWeight.Black, fontSize = 20.sp)
                        Text(kit.description.ifEmpty { "Kit personalizado" } + " · ${kit.pads.size} pads · BPM sugerido ${kit.bpm.roundToInt()}",
                            color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
                        if (dirty) Text("Alterações não salvas (elas já estão guardadas automaticamente como rascunho).", color = Fx.Amber, fontSize = 11.sp)
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            GlowButton("SALVAR", false, Fx.Green, icon = Icons.Rounded.Save) { d.saveKit(); haptics.tick() }
                            GlowButton("SALVAR COMO…", false, Fx.Cyan) { naming = null to "${kit.name} (meu)" }
                            if (dirty) GlowButton("DESCARTAR", false, Fx.Amber) { d.revertKit() }
                            GlowButton("RESTAURAR ORIGINAL", false, Fx.Amber, icon = Icons.Rounded.RestartAlt) { confirm = "restore:" + kit.id }
                            GlowButton("USAR BPM ${kit.bpm.roundToInt()}", false, Fx.Electric) { d.setSeq { it.copy(bpm = kit.bpm) } }
                        }
                    }
                }
            }
            item { SectionLabel("Kits de fábrica") }
            items(st.kits.filter { it.builtIn }, key = { it.id }) { k ->
                KitRow(graph, k, k.id == st.kitId, onSelect = { d.selectKit(k.id); haptics.tick() }, onDuplicate = { d.duplicateKit(k.id) })
            }
            item { SectionLabel("Meus kits") }
            val mine = st.kits.filter { !it.builtIn }
            if (mine.isEmpty()) item { Text("Nenhum kit personalizado ainda. Edite um kit e use \"Salvar como…\".", color = Fx.TextFaint, fontSize = 12.sp) }
            items(mine, key = { it.id }) { k ->
                KitRow(graph, k, k.id == st.kitId, onSelect = { d.selectKit(k.id); haptics.tick() }, onDuplicate = { d.duplicateKit(k.id) },
                    onRename = { naming = k.id to k.name }, onDelete = { confirm = "delete:" + k.id })
            }
            item {
                GlowButton("RESTAURAR KITS DE FÁBRICA", false, Fx.Amber, Modifier.fillMaxWidth(), Icons.Rounded.RestartAlt) { restoreAll = true }
            }
            item { SectionLabel("Mixer e efeitos do kit") }
            item { BusMixer(graph, kit) { busFx = it } }
            item { SendsPanel(graph, kit) }
            item { SectionLabel("Samples próprios") }
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        Text("Importe WAV, MP3, OGG, M4A ou FLAC (até ${SampleDecoder.MAX_SECONDS.roundToInt()} s, ${d.catalog.limits.sampleSlots} samples). " +
                            "O arquivo é copiado para o armazenamento privado do app; use apenas áudio que você tem direito de usar.",
                            color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        st.samples.forEach { s ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.name, color = Fx.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("%.2f s · %s".format(s.frames / s.sampleRate, if (s.channels == 2) "estéreo" else "mono"), color = Fx.TextFaint, fontSize = 11.sp)
                                IconButton(onClick = { d.addPad(DrumController.SAMPLE_PREFIX + s.slot) }) { Icon(Icons.Rounded.Add, "Novo pad", tint = Fx.Cyan) }
                                IconButton(onClick = { d.deleteSample(s.slot) }) { Icon(Icons.Rounded.Delete, "Excluir", tint = Fx.Red) }
                            }
                        }
                        GlowButton("IMPORTAR SAMPLE", false, Fx.Cyan, Modifier.fillMaxWidth(), Icons.Rounded.FileOpen) {
                            actions.pickAudio { uri ->
                                scope.launch {
                                    sampleMsg = "Decodificando…"
                                    val res = withContext(Dispatchers.IO) {
                                        runCatching { SampleDecoder.displayName(ctx, uri) to SampleDecoder.decode(ctx, uri) }
                                    }
                                    sampleMsg = res.fold({ (name, audio) ->
                                        val slot = d.importSample(name, audio)
                                        if (slot < 0) "Sem espaço: exclua um sample antes." else "\"$name\" importado (%.2f s). Use + para criar um pad.".format(audio.frames / audio.sampleRate)
                                    }, { "Não foi possível importar: ${it.message}" })
                                }
                            }
                        }
                        sampleMsg?.let { Text(it, color = Fx.Amber, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                        Spacer(Modifier.height(6.dp))
                        GlowButton("Velocidade pela posição do toque", st.touchVelocity, Fx.Violet, Modifier.fillMaxWidth()) { d.setTouchVelocity(!st.touchVelocity) }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
        DrumQuickBar(graph)
    }
    naming?.let { (id, initial) ->
        NameDialog(if (id == null) "Salvar kit como" else "Renomear kit", initial, onDismiss = { naming = null }) { name ->
            if (id == null) d.saveKitAs(name) else d.renameKit(id, name)
            naming = null
        }
    }
    confirm?.let { c ->
        val (what, id) = c.split(":", limit = 2).let { it[0] to it[1] }
        val k = st.kits.firstOrNull { it.id == id }
        ConfirmDialog(
            if (what == "delete") "Excluir \"${k?.name}\"?" else "Restaurar \"${k?.name}\"?",
            if (what == "delete") "Esta ação não pode ser desfeita." else "As alterações deste kit serão perdidas.",
            onDismiss = { confirm = null },
        ) {
            if (what == "delete") d.deleteKit(id) else d.restoreOriginalKit()
            confirm = null
        }
    }
    if (restoreAll) ConfirmDialog("Restaurar kits de fábrica?", "Os kits de fábrica voltam ao original. Seus kits personalizados são mantidos.",
        onDismiss = { restoreAll = false }) { d.restoreFactoryKits(); restoreAll = false }
    busFx?.let { t -> EffectChainSheet(graph, t) { busFx = null } }
}

@Composable
private fun KitRow(
    graph: AppGraph, k: DrumKit, selected: Boolean, onSelect: () -> Unit, onDuplicate: () -> Unit,
    onRename: (() -> Unit)? = null, onDelete: (() -> Unit)? = null,
) {
    val d = graph.drums
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (selected) Fx.Electric.copy(alpha = 0.15f) else Fx.Panel)
            .border(1.dp, if (selected) Fx.Electric else Fx.Line, RoundedCornerShape(12.dp)).clickable(onClick = onSelect).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(k.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(k.pads.take(6).joinToString(" · ") { d.displayName(it) } + if (k.pads.size > 6) " …" else "", color = Fx.TextFaint, fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 4.dp)) {
                k.pads.take(16).forEach { p -> Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(drumGroupColor(d.groupOf(p)))) }
            }
        }
        if (selected) Text("EM USO", color = Fx.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        IconButton(onClick = onDuplicate) { Icon(Icons.Rounded.ContentCopy, "Duplicar", tint = Fx.TextDim) }
        onRename?.let { IconButton(onClick = it) { Icon(Icons.Rounded.Edit, "Renomear", tint = Fx.TextDim) } }
        onDelete?.let { IconButton(onClick = it) { Icon(Icons.Rounded.Delete, "Excluir", tint = Fx.Red) } }
    }
}

@Composable
private fun BusMixer(graph: AppGraph, kit: DrumKit, onFx: (SlotTarget) -> Unit) {
    val d = graph.drums
    val st by d.state.collectAsState()
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Cada grupo tem volume, mute e até ${d.catalog.limits.groupSlots} efeitos compartilhados; o master tem até ${d.catalog.limits.masterSlots}.",
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            d.catalog.groups.forEach { g ->
                val b = kit.groups["${g.index}"]
                val col = drumGroupColor(g.index)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FxSlider(((b?.volumeDb ?: 0f) + 40f) / 46f, { v -> d.setGroupVolume(g.index, v * 46f - 40f) }, g.name,
                        "%+.1f dB".format(b?.volumeDb ?: 0f), col, Modifier.weight(1f), onReset = { d.setGroupVolume(g.index, 0f) })
                    Spacer(Modifier.width(6.dp))
                    SmallToggle("M", b?.mute == true, Fx.Amber) { d.setGroupMute(g.index, b?.mute != true) }
                    val n = b?.chain?.count { it.enabled } ?: 0
                    GlowButton(if (n > 0) "FX $n" else "FX", n > 0, col) { onFx(SlotTarget.Group(g.index)) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FxSlider((kit.master.volumeDb + 40f) / 46f, { v -> d.setKitMasterVolume(v * 46f - 40f) }, "Master do kit",
                    "%+.1f dB".format(kit.master.volumeDb), Fx.Electric, Modifier.weight(1f), onReset = { d.setKitMasterVolume(0f) })
                Spacer(Modifier.width(6.dp))
                val n = kit.master.chain.count { it.enabled }
                GlowButton(if (n > 0) "FX $n" else "FX", n > 0, Fx.Electric) { onFx(SlotTarget.Master) }
            }
            FxSlider((st.masterVolumeDb + 40f) / 46f, { v -> d.setDrumsVolume(v * 46f - 40f) }, "Volume geral dos Drums (todos os kits)",
                "%+.1f dB".format(st.masterVolumeDb), Fx.Cyan, onReset = { d.setDrumsVolume(0f) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SendsPanel(graph: AppGraph, kit: DrumKit) {
    val d = graph.drums
    val s = kit.sends
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ENVIOS (reverb e delay compartilhados; a quantidade de cada pad fica no ⚙ do pad)", color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
            FxSlider(s.reverbReturn, { v -> d.updateSends { it.copy(reverbReturn = v) } }, "Reverb · retorno", "${(s.reverbReturn * 100).roundToInt()}%", Fx.Violet)
            FxSlider(s.reverbSize, { v -> d.updateSends { it.copy(reverbSize = v) } }, "Reverb · tamanho", "${(s.reverbSize * 100).roundToInt()}%", Fx.Violet)
            FxSlider((s.reverbDecay - 0.2f) / 7.8f, { v -> d.updateSends { it.copy(reverbDecay = 0.2f + v * 7.8f) } }, "Reverb · decay",
                "%.1f s".format(s.reverbDecay), Fx.Violet)
            FxSlider(s.reverbDamping, { v -> d.updateSends { it.copy(reverbDamping = v) } }, "Reverb · abafamento", "${(s.reverbDamping * 100).roundToInt()}%", Fx.Violet)
            FxSlider(s.delayReturn, { v -> d.updateSends { it.copy(delayReturn = v) } }, "Delay · retorno", "${(s.delayReturn * 100).roundToInt()}%", Fx.Cyan)
            FxSlider(s.delayFeedback / 0.9f, { v -> d.updateSends { it.copy(delayFeedback = v * 0.9f) } }, "Delay · feedback",
                "${(s.delayFeedback * 100).roundToInt()}%", Fx.Cyan)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("1/4", "1/8", "1/8 pont.", "1/16", "1/4 tercina", "1/8 tercina").forEachIndexed { i, l ->
                    GlowButton(l, s.delayDivision == i, Fx.Cyan) { d.updateSends { it.copy(delayDivision = i) } }
                }
            }
        }
    }
}

// ================================================================================== dialogs
@Composable
internal fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text("Nome") }) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onOk(text.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        containerColor = Fx.Panel2,
    )
}

@Composable
internal fun ConfirmDialog(title: String, text: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onOk) { Text("Confirmar", color = Fx.Red) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        containerColor = Fx.Panel2,
    )
}
