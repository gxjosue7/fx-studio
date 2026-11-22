package com.fxstudio.app.ui

import android.os.Debug
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.sessionfx.DirectFilter
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.components.StatusChip
import com.fxstudio.app.ui.theme.Fx
import com.fxstudio.app.validation.Answer
import com.fxstudio.app.validation.Compat
import com.fxstudio.app.validation.Compatibility
import com.fxstudio.app.validation.Heard
import com.fxstudio.app.validation.LabEngine
import com.fxstudio.app.validation.LabMode
import com.fxstudio.app.validation.LabProtocol
import com.fxstudio.app.validation.Verdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private enum class LabTab(val label: String) { I("I"), D("D"), J("J"), A("A"), B("B"), C("C"), MATRIX("Matriz"), ENGINE("Motor") }

fun verdictColor(v: Verdict?): Color = when (v) {
    Verdict.PASS -> Fx.Green
    Verdict.FAIL -> Fx.Red
    Verdict.WARN -> Fx.Amber
    Verdict.INFO -> Fx.Cyan
    else -> Fx.TextFaint
}

@Composable
fun LabScreen(graph: AppGraph, actions: UiActions) {
    var tab by rememberSaveable { mutableStateOf(LabTab.I) }
    Column {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
            Text("VALIDAÇÃO", style = MaterialTheme.typography.titleLarge, color = Fx.Text)
            Text("Testes reproduzíveis no aparelho real. Um modo só é considerado funcional com evidência medida na JBL + sua escuta.",
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LabTab.entries.forEach { t ->
                    GlowButton(t.label, tab == t, Fx.Cyan, Modifier.weight(if (t.label.length == 1) 0.7f else 1.3f)) { tab = t }
                }
            }
        }
        when (tab) {
            LabTab.I -> ModeLab(graph, actions, LabMode.I_INDEPENDENT)
            LabTab.D -> ModeLab(graph, actions, LabMode.D_DRUMS)
            LabTab.J -> ModeLab(graph, actions, LabMode.J_DJ)
            LabTab.A -> ModeLab(graph, actions, LabMode.A_PARALLEL)
            LabTab.B -> ModeLab(graph, actions, LabMode.B_REPLACE)
            LabTab.C -> ModeLab(graph, actions, LabMode.C_DIRECT)
            LabTab.MATRIX -> MatrixTab(graph)
            LabTab.ENGINE -> EngineTab(graph)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeLab(graph: AppGraph, actions: UiActions, mode: LabMode) {
    val lab = graph.lab
    val run by lab.run.collectAsState()
    val busy by lab.busy.collectAsState()
    val runtime by AudioRuntime.state.collectAsState()
    val effects by graph.controller.effects.collectAsState()
    val directSettings by graph.direct.settings.collectAsState()
    val padStates by graph.padStates.collectAsState()
    val scope = rememberCoroutineScope()
    var savedPath by remember { mutableStateOf<String?>(null) }
    val current = run?.takeIf { it.mode == mode }

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    Text("Modo ${mode.code} — ${mode.title}", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Fx.Cyan)
                    Spacer(Modifier.height(4.dp))
                    Text(mode.summary, color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    if (mode == LabMode.J_DJ) {
                        val on = runtime.running && runtime.source == com.fxstudio.app.audio.SourceKind.DJ
                        val djLoads by graph.dj.loads.collectAsState()
                        val n = djLoads.count { it.trackId != null }
                        StatusChip((if (on) "Motor do DJ ligado" else "Motor do DJ desligado (os testes ligam)") + " · decks carregados: $n/2",
                            if (on && n == 2) Fx.Green else Fx.Amber)
                        Spacer(Modifier.height(4.dp))
                        Text("Testes automáticos rodam sozinhos no aparelho; os marcados como físicos pedem uma ação sua (rota, tela, ligação).",
                            color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                    } else if (mode == LabMode.I_INDEPENDENT || mode == LabMode.D_DRUMS) {
                        val on = runtime.running && runtime.source == com.fxstudio.app.audio.SourceKind.PADS
                        StatusChip(if (on) "Mesa independente ativa" else "Mesa inativa — ative em Efeitos › Modo Independente",
                            if (on) Fx.Green else Fx.Amber)
                        Spacer(Modifier.height(8.dp))
                    } else if (mode != LabMode.C_DIRECT) {
                        val capOn = runtime.running && AudioRuntime.capture != null
                        StatusChip(if (capOn) "Captura ativa" else "Captura inativa — inicie na aba Efeitos (fonte Captura)",
                            if (capOn) Fx.Green else Fx.Amber)
                        Spacer(Modifier.height(8.dp))
                    }
                    GlowButton(if (current == null) "INICIAR NOVO TESTE" else "REINICIAR TESTE", current == null, Fx.Green, Modifier.fillMaxWidth(),
                        Icons.Rounded.PlayArrow) { lab.newRun(mode); savedPath = null }
                }
            }
        }
        if (current != null) {
            items(LabProtocol.steps(mode), key = { it.id }) { step ->
                val res = current.steps[step.id]
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(step.title, fontWeight = FontWeight.Bold, color = Fx.Text, modifier = Modifier.weight(1f))
                            if (mode == LabMode.J_DJ) Text(if (step.physical) "FÍSICO" else "AUTOMÁTICO", fontSize = 9.sp, fontWeight = FontWeight.Bold,
                                color = if (step.physical) Fx.Amber else Fx.Cyan, modifier = Modifier.padding(end = 6.dp))
                            if (res != null) StatusChip(res.verdict.label, verdictColor(res.verdict))
                        }
                        Text(step.instructions, color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
                        if (step.needsMic) Text("Usa o microfone: deixe o celular perto da JBL e evite falar durante a medição.",
                            color = Fx.TextFaint, style = MaterialTheme.typography.labelSmall)
                        if (res != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(res.summary, color = verdictColor(res.verdict), style = MaterialTheme.typography.bodyMedium)
                            res.details.forEach { (k, v) -> Text("$k: $v", color = Fx.TextFaint, fontFamily = Fx.Mono, fontSize = 10.sp) }
                        }
                        if (step.automatic) {
                            Spacer(Modifier.height(8.dp))
                            if (busy == step.id) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(18.dp), color = Fx.Cyan, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Medindo…", color = Fx.Cyan)
                                }
                            } else {
                                GlowButton(if (res == null) "EXECUTAR" else "REPETIR", false, Fx.Electric, Modifier.fillMaxWidth()) {
                                    val go = { scope.launch { lab.execute(step.id) } }
                                    if (step.needsMic) actions.withMic { ok -> if (ok) go() } else go()
                                }
                            }
                        } else if (step.id == "guided") {
                            Spacer(Modifier.height(8.dp))
                            if (mode == LabMode.J_DJ) LabProtocol.djGuided.forEach { (id, label) ->
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text(label, color = Fx.Text, fontWeight = FontWeight.SemiBold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Heard.entries.forEach { h ->
                                            GlowButton(h.label, current.heard[id] == h, if (h == Heard.HEARD) Fx.Green else Fx.Amber) { lab.heard(id, h) }
                                        }
                                    }
                                }
                            } else if (mode == LabMode.D_DRUMS) LabProtocol.guidedEffects(mode).forEach { id ->
                                val padIdx = lab.drumGuidedPad(id)
                                val available = id.startsWith("perf:") || padIdx >= 0
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(lab.drumGuidedLabel(id), color = if (available) Fx.Text else Fx.TextFaint, modifier = Modifier.weight(1f),
                                            fontWeight = FontWeight.SemiBold)
                                        if (available) GlowButton("TOCAR", false, Fx.Cyan) {
                                            ensurePadsEngine(actions)
                                            if (id == "perf:fill") graph.drums.perform(com.fxstudio.app.engine.DrumCatalog.PERF_FILL)
                                            else graph.drums.trigger(padIdx, 1f)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Heard.entries.forEach { h ->
                                            GlowButton(h.label, current.heard[id] == h, if (h == Heard.HEARD) Fx.Green else Fx.Amber) { lab.heard(id, h) }
                                        }
                                    }
                                }
                            } else LabProtocol.guidedEffects(mode).forEach { id ->
                                val name = when {
                                    mode == LabMode.I_INDEPENDENT -> graph.controller.padDisplayName(id)
                                    else -> graph.controller.def(id)?.name ?: LabEngine.directLabel(id)
                                }
                                val padIdx = graph.controller.padIndex(id)
                                val on = when (mode) {
                                    LabMode.C_DIRECT -> directOn(id, directSettings)
                                    LabMode.I_INDEPENDENT -> padIdx >= 0 && padStates.getOrElse(padIdx) { 0 } != 0
                                    else -> effects[id]?.enabled == true
                                }
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(name, color = Fx.Text, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                        GlowButton(if (mode == LabMode.I_INDEPENDENT) (if (on) "TOCANDO" else "TOCAR") else if (on) "LIGADO" else "LIGAR", on, Fx.Cyan) {
                                            when (mode) {
                                                LabMode.C_DIRECT -> toggleDirect(graph, id, !on)
                                                LabMode.I_INDEPENDENT -> {
                                                    val r = AudioRuntime.state.value
                                                    if (!r.running || r.source != com.fxstudio.app.audio.SourceKind.PADS) graph.requestPadsEngine()
                                                    graph.controller.padDown(id, if (padIdx >= 0) padStates.getOrElse(padIdx) { 0 } else 0)
                                                }
                                                else -> graph.controller.toggle(id)
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Heard.entries.forEach { h ->
                                            GlowButton(h.label, current.heard[id] == h, if (h == Heard.HEARD) Fx.Green else Fx.Amber) { lab.heard(id, h) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        SectionLabel("Questionário — o que você ouviu na JBL")
                        LabProtocol.questionsFor(mode).forEach { q ->
                            Text(q.text, color = Fx.Text, style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                                Answer.entries.forEach { a ->
                                    GlowButton(a.label, current.answers[q.id] == a, if (a == q.goodAnswer) Fx.Green else Fx.Amber, Modifier.weight(1f)) {
                                        lab.answer(q.id, a)
                                    }
                                }
                            }
                        }
                        Text("Qualidade percebida", color = Fx.Text)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                            (1..5).forEach { n -> GlowButton("$n", current.quality == n, Fx.Violet, Modifier.weight(1f)) { lab.quality(n) } }
                        }
                        OutlinedTextField(current.notes, { lab.notes(it) }, label = { Text("Observações (opcional)") }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            item {
                val (v, why) = lab.verdict(current)
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("VEREDITO", style = MaterialTheme.typography.titleSmall, color = Fx.TextDim, modifier = Modifier.weight(1f))
                            StatusChip(v.label, verdictColor(v))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(why, color = verdictColor(v))
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlowButton("SALVAR", savedPath != null, Fx.Green, Modifier.weight(1f), Icons.Rounded.Save) {
                                savedPath = lab.save(current, graph.catalog).absolutePath
                            }
                            GlowButton("COMPARTILHAR", false, Fx.Cyan, Modifier.weight(1f), Icons.Rounded.Share) {
                                actions.share(lab.report(current, graph.catalog))
                            }
                        }
                        savedPath?.let { Text("Salvo em: $it", color = Fx.TextFaint, fontSize = 10.sp, fontFamily = Fx.Mono) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private fun directOn(id: String, s: com.fxstudio.app.sessionfx.DirectSettings) = when (id) {
    "d_lowpass" -> s.filter == DirectFilter.LOW_PASS && !s.autoFilterOn
    "d_highpass" -> s.filter == DirectFilter.HIGH_PASS
    "d_reverb" -> s.reverbOn
    "d_tremolo" -> s.tremoloOn
    "d_autopan" -> s.autoPanOn
    "d_autofilter" -> s.autoFilterOn
    else -> false
}

private fun toggleDirect(graph: AppGraph, id: String, on: Boolean) = graph.direct.update { s ->
    when (id) {
        "d_lowpass" -> s.copy(filter = if (on) DirectFilter.LOW_PASS else DirectFilter.OFF, cutoff = 600f, autoFilterOn = false)
        "d_highpass" -> s.copy(filter = if (on) DirectFilter.HIGH_PASS else DirectFilter.OFF, cutoff = 1500f, autoFilterOn = false)
        "d_reverb" -> s.copy(reverbOn = on, reverbLevel = 0.6f, reverbDecay = 3f)
        "d_tremolo" -> s.copy(tremoloOn = on, tremRate = 4f, tremDepth = 0.7f)
        "d_autopan" -> s.copy(autoPanOn = on, panRate = 0.4f, panDepth = 0.9f)
        "d_autofilter" -> s.copy(filter = if (on) DirectFilter.LOW_PASS else DirectFilter.OFF, cutoff = 900f, autoFilterOn = on, autoRate = 0.4f, autoDepth = 0.7f)
        else -> s
    }
}

@Composable
private fun MatrixTab(graph: AppGraph) {
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Text("Compatibilidade teórica efeito × modo. Ela é confirmada (ou não) pelos relatórios de cada modo, que registram o que foi medido e ouvido.",
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Row {
                Text("Efeito", color = Fx.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                LabMode.entries.forEach { Text(it.code, color = Fx.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(42.dp)) }
            }
        }
        items(graph.catalog.effects, key = { it.id }) { d ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Text(d.name, color = Fx.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                LabMode.entries.forEach { m ->
                    val (c, _) = Compatibility.of(d, m)
                    val col = when (c) { Compat.YES -> Fx.Green; Compat.PARTIAL -> Fx.Amber; Compat.NO -> Fx.Line }
                    Box(Modifier.width(42.dp)) {
                        Box(Modifier.size(width = 30.dp, height = 16.dp).clip(RoundedCornerShape(4.dp)).background(col.copy(alpha = if (c == Compat.NO) 0.6f else 0.85f)))
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            Text("Verde = compatível · Âmbar = parcial (aproximação da plataforma) · Cinza = incompatível.", color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EngineTab(graph: AppGraph) {
    val st by graph.status.collectAsState()
    val scope = rememberCoroutineScope()
    var bench by remember { mutableStateOf<List<Pair<String, Float>>?>(null) }
    var chainCpu by remember { mutableStateOf<Float?>(null) }
    var running by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Estado do motor")
                    listOf(
                        "Rodando" to (if (st.running) "sim" else "não"),
                        "API / compartilhamento" to "${st.audioApi} / ${if (st.exclusive) "exclusivo" else "compartilhado"}",
                        "Taxa de amostragem" to "${st.sampleRate} Hz",
                        "Burst / buffer" to "${st.framesPerBurst} / ${st.bufferFrames} frames",
                        "Latência de saída (Oboe)" to if (st.outputLatencyMs >= 0) "%.1f ms".format(st.outputLatencyMs) else "indisponível",
                        "Atraso interno da cópia" to if (st.internalDelayMs >= 0) "%.0f ms".format(st.internalDelayMs) else "n/a",
                        "Buffer de entrada" to "%.0f ms".format(st.ringFillMs),
                        "CPU do callback" to "%.1f %%".format(st.cpuLoadPercent),
                        "Efeitos ativos" to "${st.activeCount}",
                        "Underruns / descartes / XRuns" to "${st.underruns} / ${st.skips} / ${st.xruns}",
                        "Clipping / resets NaN / reinícios" to "${st.clipEvents} / ${st.nanResets} / ${st.restarts}",
                        "Memória nativa alocada" to "%.1f MB".format(Debug.getNativeHeapAllocatedSize() / 1048576.0),
                    ).forEach { (k, v) ->
                        Row { Text(k, color = Fx.TextDim, modifier = Modifier.weight(1f), fontSize = 13.sp); Text(v, color = Fx.Text, fontFamily = Fx.Mono, fontSize = 12.sp) }
                    }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Benchmark de CPU neste aparelho")
                    Text("Processa 1 s de áudio por efeito (e a cadeia com os 60 efeitos) e mede o custo real no processador do celular.",
                        color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    GlowButton(if (running) "EXECUTANDO…" else "EXECUTAR BENCHMARK", running, Fx.Electric, Modifier.fillMaxWidth(), Icons.Rounded.Speed) {
                        if (!running && NativeEngine.loaded) {
                            running = true
                            scope.launch {
                                val json = withContext(Dispatchers.Default) { NativeEngine.nativeBenchmark(48000, 1f) }
                                val root = Json.parseToJsonElement(json).jsonObject
                                bench = root["effects"]!!.jsonArray.map {
                                    val o = it.jsonObject
                                    o["id"]!!.jsonPrimitive.content to o["cpuPercent"]!!.jsonPrimitive.content.toFloat()
                                }.sortedByDescending { it.second }
                                chainCpu = root["allSixtyChainCpuPercent"]!!.jsonPrimitive.content.toFloat()
                                running = false
                            }
                        }
                    }
                    chainCpu?.let {
                        Spacer(Modifier.height(8.dp))
                        Text("60 efeitos simultâneos: %.1f%% de um núcleo".format(it), color = if (it < 70) Fx.Green else Fx.Amber, fontWeight = FontWeight.Bold)
                    }
                    bench?.forEach { (id, pct) ->
                        Row {
                            Text(graph.controller.def(id)?.name ?: id, color = Fx.TextDim, modifier = Modifier.weight(1f), fontSize = 12.sp)
                            Text("%.2f %%".format(pct), color = Fx.Text, fontFamily = Fx.Mono, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            val reports = graph.lab.savedReports()
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Relatórios salvos (${reports.size})")
                    reports.take(10).forEach { Text(it.name, color = Fx.TextDim, fontFamily = Fx.Mono, fontSize = 11.sp) }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Preferências")
                    val settings by graph.controller.settings.collectAsState()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlowButton("Vibração ${if (settings.haptics) "ON" else "OFF"}", settings.haptics, Fx.Violet, Modifier.weight(1f)) {
                            graph.controller.updateSettings { it.copy(haptics = !it.haptics) }
                        }
                        GlowButton("Tela sempre ligada ${if (settings.keepScreenOn) "ON" else "OFF"}", settings.keepScreenOn, Fx.Violet, Modifier.weight(1f)) {
                            graph.controller.updateSettings { it.copy(keepScreenOn = !it.keepScreenOn) }
                        }
                    }
                    val g by graph.controller.globals.collectAsState()
                    Spacer(Modifier.height(8.dp))
                    GlowButton("Limitador de saída ${if (g.limiter) "ON" else "OFF"}", g.limiter, Fx.Amber, Modifier.fillMaxWidth()) {
                        graph.controller.updateGlobals { it.copy(limiter = !it.limiter) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
