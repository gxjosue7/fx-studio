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
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.fxstudio.app.engine.EffectDef
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.state.AppMode
import com.fxstudio.app.state.EffectState
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Led
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.PeakMeter
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.components.StatusChip
import com.fxstudio.app.ui.theme.Fx
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private sealed interface Filter {
    data object All : Filter
    data object Favorites : Filter
    data object Active : Filter
    data class Cat(val c: FxCategory) : Filter
}

/** Effects tab: Independent Mode (priority) or Processing Mode, chosen at the top. */
@Composable
fun RackScreen(graph: AppGraph, actions: UiActions) {
    val settings by graph.controller.settings.collectAsState()
    if (settings.appMode == AppMode.INDEPENDENT) IndependentScreen(graph, actions) else ProcessRack(graph, actions)
}

/** Segmented switch between the two complementary functions (never mixed). */
@Composable
internal fun ModeSwitch(graph: AppGraph) {
    val settings by graph.controller.settings.collectAsState()
    val haptics = LocalHaptics.current
    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlowButton("MODO INDEPENDENTE", settings.appMode == AppMode.INDEPENDENT, Fx.Cyan, Modifier.weight(1f)) {
                graph.controller.updateSettings { it.copy(appMode = AppMode.INDEPENDENT) }; haptics.tick()
            }
            GlowButton("PROCESSAR ÁUDIO", settings.appMode == AppMode.PROCESS, Fx.Violet, Modifier.weight(1f)) {
                graph.controller.updateSettings { it.copy(appMode = AppMode.PROCESS) }; haptics.tick()
            }
        }
        Text(
            if (settings.appMode == AppMode.INDEPENDENT) "Toca os sons do FX Studio por cima de qualquer música. Não captura nem altera o Spotify."
            else "Aplica efeitos a um áudio de entrada (captura, microfone ou teste). Compatibilidade com o Spotify não comprovada — veja Validação.",
            color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Shown when Android hides FX Studio's notification (permission denied or channel blocked). */
@Composable
internal fun NotificationBanner(graph: AppGraph, actions: UiActions) {
    val visible by graph.notificationsVisible.collectAsState()
    if (visible) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Fx.Amber.copy(alpha = 0.12f))
            .border(1.dp, Fx.Amber.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("A notificação do FX Studio está oculta: o Android só a mostra no gerenciador de tarefas.",
            color = Fx.Text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        GlowButton("ATIVAR", false, Fx.Amber) { actions.openNotificationSettings() }
    }
}

@Composable
fun ProcessRack(graph: AppGraph, actions: UiActions) {
    val c = graph.controller
    val effects by c.effects.collectAsState()
    val order by c.order.collectAsState()
    val slotStates by graph.slotStates.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf<Filter>(Filter.All) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = LocalHaptics.current

    val defs = graph.catalog.effects
    val visible = defs.filter { d ->
        val s = effects[d.id]
        val q = query.trim()
        (q.isEmpty() || d.name.contains(q, true) || d.description.contains(q, true) || FxCategory.of(d.category).label.contains(q, true)) &&
            when (val f = filter) {
                Filter.All -> true
                Filter.Favorites -> s?.favorite == true
                Filter.Active -> s?.enabled == true || slotStates.getOrElse(d.slot) { 0 } != 0
                is Filter.Cat -> FxCategory.of(d.category) == f.c
            }
    }
    val favorites = defs.filter { effects[it.id]?.favorite == true }
    val chain = order.filter { effects[it]?.enabled == true }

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
        item(span = { GridItemSpan(maxLineSpan) }) { Transport(graph, actions) }
        item(span = { GridItemSpan(maxLineSpan) }) { GlobalPanel(graph) }
        if (favorites.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    SectionLabel("Favoritos")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(favorites, key = { it.id }) { d ->
                            Box(Modifier.width(112.dp)) {
                                FxPad(d, effects[d.id] ?: EffectState(), slotStates.getOrElse(d.slot) { 0 }, compact = true,
                                    onToggle = { c.toggle(d.id); haptics.tick() }, onPress = { c.press(d.id); haptics.tick() },
                                    onRelease = { c.release(d.id) }, onOpen = { openId = d.id }, onFavorite = { c.toggleFavorite(d.id) })
                            }
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { ChainStrip(graph, chain, slotStates) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Buscar efeitos (ex.: echo, reverb, filtro)") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, null) } },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Fx.Electric, unfocusedBorderColor = Fx.Line,
                        focusedContainerColor = Fx.Panel, unfocusedContainerColor = Fx.Panel),
                )
                Spacer(Modifier.height(8.dp))
                val filters = listOf<Pair<Filter, String>>(Filter.All to "Todos (${defs.size})", Filter.Active to "Ativos (${chain.size})",
                    Filter.Favorites to "★ Favoritos") + FxCategory.entries.map { Filter.Cat(it) to it.label }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filters) { (f, label) ->
                        val col = if (f is Filter.Cat) Fx.category(f.c) else Fx.Electric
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
        if (visible.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Nenhum efeito encontrado.", color = Fx.TextDim, modifier = Modifier.padding(24.dp))
            }
        }
        items(visible, key = { it.id }) { d ->
            FxPad(d, effects[d.id] ?: EffectState(), slotStates.getOrElse(d.slot) { 0 }, compact = false,
                onToggle = { c.toggle(d.id); haptics.tick() }, onPress = { c.press(d.id); haptics.tick() },
                onRelease = { c.release(d.id) }, onOpen = { openId = d.id }, onFavorite = { c.toggleFavorite(d.id) })
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(24.dp)) }
    }
    QuickBar(graph, chain.size)
    }

    openId?.let { id -> graph.controller.def(id)?.let { EffectSheet(graph, it) { openId = null } } }
}

/** Always-visible live controls (bottom of the rack): bypass and all-off must never be a scroll away. */
@Composable
private fun QuickBar(graph: AppGraph, activeCount: Int) {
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
            Text("$activeCount ativos", color = Fx.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            PeakMeter(status.outPeak, "OUT")
        }
        GlowButton("BYPASS", g.bypass, Fx.Amber, icon = Icons.Rounded.PowerSettingsNew) {
            c.updateGlobals { it.copy(bypass = !it.bypass) }; haptics.strong()
        }
        GlowButton("ALL OFF", false, Fx.Red) { c.allOff(); haptics.strong() }
    }
}

@Composable
internal fun Header(graph: AppGraph) {
    val status by graph.status.collectAsState()
    val runtime by AudioRuntime.state.collectAsState()
    val route by graph.routes.route.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Waves, null, tint = Fx.Cyan, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "FX STUDIO", style = MaterialTheme.typography.titleLarge,
                color = Color.White, modifier = Modifier.weight(1f),
            )
            Led(status.running, if (status.running) Fx.Green else Fx.Line, pulsing = false, size = 10.dp)
            Spacer(Modifier.width(6.dp))
            Text(if (status.running) "MOTOR ATIVO" else "MOTOR PARADO", color = if (status.running) Fx.Green else Fx.TextDim,
                style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val srcIcon = when (runtime.source) { SourceKind.CAPTURE -> Icons.AutoMirrored.Rounded.ScreenShare; SourceKind.MIC -> Icons.Rounded.Mic; else -> Icons.Rounded.PlayArrow }
            StatusChip(runtime.source?.label ?: "Sem fonte", if (runtime.running) Fx.Cyan else Fx.TextFaint, srcIcon)
            StatusChip(route.label, if (route.bluetooth) Fx.Electric else Fx.TextDim, if (route.bluetooth) Icons.Rounded.Bluetooth else Icons.Rounded.Speaker)
            if (status.running && status.sharedMode) StatusChip("Saída compartilhada", Fx.TextDim)
        }
        if (status.restarting || status.failed) {
            Spacer(Modifier.height(6.dp))
            Text(if (status.failed) "Áudio interrompido: a saída não pôde ser reaberta." else "Reconectando à nova saída de áudio…",
                color = if (status.failed) Fx.Red else Fx.Amber, style = MaterialTheme.typography.bodySmall)
        }
        if (status.running) {
            Spacer(Modifier.height(6.dp))
            val lat = if (status.outputLatencyMs >= 0) "${status.outputLatencyMs.roundToInt()} ms" else "n/d"
            Text(
                "${status.audioApi}${if (status.exclusive) " exclusivo" else ""} · ${status.sampleRate} Hz · buffer ${status.bufferFrames} · " +
                    "latência saída $lat · CPU ${"%.0f".format(status.cpuLoadPercent)}%",
                color = Fx.TextDim, fontFamily = Fx.Mono, fontSize = 10.sp,
            )
        }
        runtime.error?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = Fx.Red, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Transport(graph: AppGraph, actions: UiActions) {
    val runtime by AudioRuntime.state.collectAsState()
    val globals by graph.controller.globals.collectAsState()
    val settings by graph.controller.settings.collectAsState()
    var selected by rememberSaveable { mutableStateOf(SourceKind.CAPTURE) }
    val haptics = LocalHaptics.current
    var expanded by rememberSaveable { mutableStateOf(true) }
    Panel(Modifier.fillMaxWidth()) {
        Column {
            SectionLabel("Fonte de áudio") {
                Text(if (expanded) "recolher ▴" else "expandir ▾", color = Fx.Cyan, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { expanded = !expanded }.padding(4.dp))
            }
            if (!expanded) {
                CompactTransport(runtime.running, selected, actions, settings.testSignal)
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(SourceKind.CAPTURE to "Captura", SourceKind.MIC to "Microfone", SourceKind.TEST to "Teste").forEach { (k, label) ->
                    GlowButton(label, selected == k, Fx.Cyan, Modifier.weight(1f)) { selected = k; haptics.tick() }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when (selected) {
                    SourceKind.CAPTURE -> "Captura o que outros apps (ex.: Spotify) estão tocando. ATENÇÃO: é uma cópia — o original continua tocando. " +
                        "Saída PARALELA: toca só o que o efeito acrescenta (echo/reverb). Saída COMPLETA: toca a música processada (silencie o app de origem). Veja a aba Validação."
                    SourceKind.MIC -> "Processa o microfone do celular em tempo real (use fone para evitar microfonia)."
                    SourceKind.TEST -> "Sinal de teste INTERNO gerado pelo app (não é o Spotify) — para testar os efeitos."
                    SourceKind.PADS -> "Os pads ficam no Modo Independente."
                    SourceKind.DJ -> "O DJ Mode fica na aba DJ."
                    SourceKind.STUDIO -> "O Remix fica na aba Estúdio."
                },
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall,
            )
            if (selected == SourceKind.TEST) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(NativeEngine.TEST_GROOVE to "Groove", NativeEngine.TEST_PINK to "Ruído rosa", NativeEngine.TEST_SINE to "Seno 440").forEach { (m, l) ->
                        GlowButton(l, settings.testSignal == m, Fx.Violet, Modifier.weight(1f)) {
                            graph.controller.updateSettings { it.copy(testSignal = m) }
                            if (NativeEngine.loaded) NativeEngine.nativeSetTestMode(m)
                        }
                    }
                }
            }
            if (selected == SourceKind.CAPTURE) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlowButton("Paralela", globals.parallel, Fx.Violet, Modifier.weight(1f)) {
                        graph.controller.updateGlobals { it.copy(parallel = true) }
                    }
                    GlowButton("Completa", !globals.parallel, Fx.Violet, Modifier.weight(1f)) {
                        graph.controller.updateGlobals { it.copy(parallel = false) }
                    }
                }
                val cap = AudioRuntime.capture
                if (runtime.running && runtime.source == SourceKind.CAPTURE && cap != null) {
                    var level by remember { mutableStateOf(-120f) }
                    LaunchedEffect(cap) { while (true) { level = cap.levelDb; kotlinx.coroutines.delay(150) } }
                    Spacer(Modifier.height(6.dp))
                    PeakMeter(10f.pow(level / 20f), "CAP")
                    if (level < -75f) Text("Captura em silêncio: o app de origem pode estar bloqueando a captura, ou não há nada tocando.",
                        color = Fx.Amber, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(10.dp))
            val running = runtime.running
            GlowButton(
                if (running) "PARAR MOTOR" else "INICIAR ${if (selected == SourceKind.CAPTURE) "CAPTURA" else "MOTOR"}",
                running, if (running) Fx.Red else Fx.Green, Modifier.fillMaxWidth(),
                icon = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
            ) {
                haptics.strong()
                if (running) actions.stopEngine() else {
                    if (selected == SourceKind.TEST && NativeEngine.loaded) NativeEngine.nativeSetTestMode(settings.testSignal)
                    actions.startSource(selected)
                }
            }
            if (selected == SourceKind.CAPTURE && !running) {
                Spacer(Modifier.height(6.dp))
                Text("Abrir Spotify", color = Fx.Cyan, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { actions.openSpotify() }.padding(4.dp))
            }
        }
    }
}

@Composable
private fun CompactTransport(running: Boolean, selected: SourceKind, actions: UiActions, testSignal: Int) {
    val haptics = LocalHaptics.current
    GlowButton(
        if (running) "PARAR MOTOR" else "INICIAR (${selected.label})", running, if (running) Fx.Red else Fx.Green, Modifier.fillMaxWidth(),
        icon = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
    ) {
        haptics.strong()
        if (running) actions.stopEngine() else {
            if (selected == SourceKind.TEST && NativeEngine.loaded) NativeEngine.nativeSetTestMode(testSignal)
            actions.startSource(selected)
        }
    }
}

@Composable
private fun GlobalPanel(graph: AppGraph) {
    val c = graph.controller
    val g by c.globals.collectAsState()
    val status by graph.status.collectAsState()
    var clipAt by remember { mutableLongStateOf(0L) }
    var lastClips by remember { mutableStateOf(status.clipEvents) }
    LaunchedEffect(status.clipEvents) {
        if (status.clipEvents > lastClips) clipAt = System.currentTimeMillis()
        lastClips = status.clipEvents
    }
    val clipping = System.currentTimeMillis() - clipAt < 900
    val haptics = LocalHaptics.current
    var expanded by rememberSaveable { mutableStateOf(true) }
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MASTER", color = Fx.TextDim, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(if (expanded) "▴" else "▾", color = Fx.Cyan, modifier = Modifier.clickable { expanded = !expanded }.padding(horizontal = 8.dp))
                Led(clipping, Fx.Red, size = 9.dp)
                Spacer(Modifier.width(4.dp))
                Text("CLIP", color = if (clipping) Fx.Red else Fx.TextFaint, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.width(10.dp))
                val gr = 20f * log10(status.limiterGain.coerceIn(1e-4f, 1f))
                Text("LIM ${"%.1f".format(gr)} dB", color = if (gr < -0.5f) Fx.Amber else Fx.TextFaint, fontFamily = Fx.Mono, fontSize = 10.sp)
            }
            Spacer(Modifier.height(6.dp))
            PeakMeter(status.inPeak, "IN")
            Spacer(Modifier.height(4.dp))
            PeakMeter(status.outPeak, "OUT")
            if (!expanded) return@Column
            Spacer(Modifier.height(10.dp))
            FxSlider((g.masterDb + 30f) / 36f, { v -> c.updateGlobals { it.copy(masterDb = v * 36f - 30f) } }, "Master Volume",
                "%+.1f dB".format(g.masterDb), Fx.Electric, onReset = { c.updateGlobals { it.copy(masterDb = 0f) } })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FxSlider(g.mix, { v -> c.updateGlobals { it.copy(mix = v) } }, "Wet/Dry global", "${(g.mix * 100).roundToInt()}%",
                    Fx.Violet, Modifier.weight(1f), onReset = { c.updateGlobals { it.copy(mix = 1f) } })
                FxSlider(g.intensity, { v -> c.updateGlobals { it.copy(intensity = v) } }, "Intensidade global", "${(g.intensity * 100).roundToInt()}%",
                    Fx.Magenta, Modifier.weight(1f), onReset = { c.updateGlobals { it.copy(intensity = 1f) } })
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton("MASTER BYPASS", g.bypass, Fx.Amber, Modifier.weight(1f), Icons.Rounded.PowerSettingsNew) {
                    c.updateGlobals { it.copy(bypass = !it.bypass) }; haptics.strong()
                }
                GlowButton("ALL OFF", false, Fx.Red, Modifier.weight(1f), Icons.Rounded.Close) { c.allOff(); haptics.strong() }
            }
        }
    }
}

@Composable
private fun ChainStrip(graph: AppGraph, chain: List<String>, slotStates: IntArray) {
    val c = graph.controller
    Column {
        SectionLabel("Cadeia ativa (${chain.size})")
        if (chain.isEmpty()) {
            Text("Nenhum efeito ativo. Toque em um efeito para ligar; vários podem ficar ativos ao mesmo tempo.",
                color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(chain, key = { it }) { id ->
                    val d = c.def(id) ?: return@items
                    val col = Fx.category(FxCategory.of(d.category))
                    Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(col.copy(alpha = 0.14f))
                            .border(1.dp, col.copy(alpha = 0.6f), RoundedCornerShape(10.dp)).padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { c.moveInChain(id, -1) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Rounded.ChevronLeft, "Antes", tint = Fx.TextDim) }
                        Led(true, if (slotStates.getOrElse(d.slot) { 0 } == 2) Fx.Amber else col, size = 7.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(d.name, color = Fx.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        IconButton(onClick = { c.moveInChain(id, 1) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Rounded.ChevronRight, "Depois", tint = Fx.TextDim) }
                    }
                }
            }
        }
    }
}

@Composable
fun FxPad(
    def: EffectDef,
    state: EffectState,
    slotState: Int,
    compact: Boolean,
    onToggle: () -> Unit,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
) {
    val cat = FxCategory.of(def.category)
    val col = Fx.category(cat)
    val on = state.enabled
    val releasing = !on && slotState == 2
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "padScale")
    val border by animateColorAsState(if (on) col else if (releasing) Fx.Amber.copy(alpha = 0.6f) else Fx.Line, label = "padBorder")
    val hold = state.mode == ActivationMode.HOLD
    Box(
        Modifier
            .scale(scale)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (on) Brush.verticalGradient(listOf(col.copy(alpha = 0.32f), col.copy(alpha = 0.10f)))
                else Brush.verticalGradient(listOf(Fx.Panel2, Fx.Panel)),
            )
            .border(if (on) 1.5.dp else 1.dp, border, RoundedCornerShape(14.dp))
            .pointerInput(hold) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        if (hold) {
                            onPress()
                            tryAwaitRelease()
                            onRelease()
                        } else {
                            tryAwaitRelease()
                        }
                        pressed = false
                    },
                    onTap = { if (!hold) onToggle() },
                    onLongPress = if (hold) null else { _ -> onOpen() },
                )
            }
            .heightIn(min = if (compact) 76.dp else 96.dp)
            .padding(9.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Led(on || releasing, if (releasing) Fx.Amber else col, pulsing = releasing, size = 8.dp)
                Spacer(Modifier.width(5.dp))
                Text(if (hold) "HOLD" else "TGL", color = if (hold) Fx.Magenta else Fx.TextFaint, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Icon(if (state.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorito",
                    tint = if (state.favorite) Fx.Amber else Fx.TextFaint, modifier = Modifier.size(16.dp).clickable(onClick = onFavorite))
            }
            Spacer(Modifier.height(4.dp))
            Text(def.name, color = if (on) Color.White else Fx.Text, fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
            if (!compact) Text(cat.label, color = col.copy(alpha = 0.8f), fontSize = 9.sp, maxLines = 1)
            Spacer(Modifier.weight(1f, fill = false))
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Fx.Line)) {
                    Box(Modifier.fillMaxWidth(state.intensity.coerceIn(0f, 1f)).height(3.dp).background(if (on) col else Fx.TextFaint))
                }
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.Tune, "Parâmetros", tint = Fx.TextDim, modifier = Modifier.size(18.dp).clickable(onClick = onOpen))
            }
        }
    }
}
