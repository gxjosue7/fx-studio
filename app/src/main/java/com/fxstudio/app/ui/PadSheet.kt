package com.fxstudio.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.engine.PadCatalog
import com.fxstudio.app.engine.ParamDef
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.state.FxController
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Knob
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.theme.Fx
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PadSheet(graph: AppGraph, padId: String, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Fx.Panel, contentColor = Fx.Text) {
        PadSheetContent(graph, padId)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PadSheetContent(graph: AppGraph, padId: String) {
    val c = graph.controller
    val padStates by graph.padStates.collectAsState()
    val effects by c.effects.collectAsState()
    val pads by c.padStates.collectAsState()
    val haptics = LocalHaptics.current
    val sound = PadCatalog.isSoundPad(padId)
    val def = if (sound) null else graph.catalog.byId(padId)
    val col = def?.let { Fx.category(FxCategory.of(it.category)) } ?: Color(0xFF38D9FF)
    val idx = c.padIndex(padId)
    val state = if (idx >= 0) padStates.getOrElse(idx) { 0 } else 0
    val src = c.padSource(padId)
    val hold = if (sound) pads[padId]?.mode == ActivationMode.HOLD else effects[padId]?.mode == ActivationMode.HOLD
    val fav = if (sound) pads[padId]?.favorite == true else effects[padId]?.favorite == true
    val gain = pads[padId]?.gainDb ?: 0f

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.padDisplayName(padId), fontSize = 22.sp, fontWeight = FontWeight.Black, color = col)
                Text(if (sound) "Som sintetizado pelo FX Studio" else "Pad de efeito · ${FxCategory.of(def!!.category).label}",
                    color = Fx.TextDim, style = MaterialTheme.typography.labelMedium)
            }
            GlowButton(if (fav) "FAVORITO" else "FAVORITAR", fav, Fx.Amber, icon = if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder) {
                c.togglePadFavorite(padId)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text((if (sound) src?.description else def?.description).orEmpty(), color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val playing = state == FxController.PAD_PLAYING
            GlowButton(if (playing) "PARAR" else "TOCAR", playing, col, Modifier.weight(1f), if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow) {
                if (playing) c.padStop(padId) else {
                    val r = AudioRuntime.state.value
                    if (!r.running || r.source != SourceKind.PADS) graph.requestPadsEngine()
                    c.padDown(padId, FxController.PAD_IDLE)
                }
                haptics.tick()
            }
            GlowButton("TOGGLE", !hold, Fx.Electric, Modifier.weight(0.8f)) { c.setPadMode(padId, ActivationMode.TOGGLE) }
            GlowButton("HOLD", hold, Fx.Magenta, Modifier.weight(0.8f), Icons.Rounded.TouchApp) { c.setPadMode(padId, ActivationMode.HOLD) }
        }
        Text(
            if (hold) "HOLD: soa enquanto o dedo estiver no pad; ao soltar, para (ecos e reverbs terminam naturalmente)."
            else "TOGGLE: um toque inicia, outro para. Sons curtos terminam sozinhos.",
            color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(12.dp))
        FxSlider((gain + 24f) / 36f, { v -> c.setPadGain(padId, v * 36f - 24f) }, "Volume do pad", "%+.1f dB".format(gain), col,
            onReset = { c.setPadGain(padId, 0f) })

        if (!sound) {
            Spacer(Modifier.height(12.dp))
            SectionLabel("Fonte sonora do pad")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                c.pads.sources.forEach { s -> GlowButton(s.name, s.id == src?.id, Fx.Cyan) { c.setPadSource(padId, s.id); haptics.tick() } }
            }
        }
        if (src != null) {
            Spacer(Modifier.height(10.dp))
            SectionLabel("Parâmetros do som · ${src.name}")
            ParamGrid(src.params, col, value = { c.padSourceParam(padId, it.id) }, set = { p, v -> c.setPadSourceParam(padId, p.id, v) })
            GlowButton("Restaurar som", false, Fx.Amber, Modifier.fillMaxWidth().padding(top = 8.dp), Icons.Rounded.RestartAlt) { c.resetPadSource(padId) }
        }
        if (def != null) {
            val s = effects[padId]
            Spacer(Modifier.height(12.dp))
            SectionLabel("Efeito · ${def.name}")
            FxSlider(s?.intensity ?: 1f, { c.setIntensity(padId, it) }, "Intensidade do efeito", "${((s?.intensity ?: 1f) * 100).roundToInt()}%", col,
                onReset = { c.setIntensity(padId, 1f) })
            Spacer(Modifier.height(8.dp))
            ParamGrid(def.params, col, value = { c.paramValue(padId, it.id) }, set = { p, v -> c.setParam(padId, p.id, v) })
            Text("Os parâmetros do efeito são os mesmos do modo Processar (um ajuste vale para os dois).",
                color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            GlowButton("Restaurar efeito", false, Fx.Amber, Modifier.fillMaxWidth().padding(top = 8.dp), Icons.Rounded.RestartAlt) { c.resetParams(padId) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ParamGrid(params: List<ParamDef>, col: Color, value: (ParamDef) -> Float, set: (ParamDef, Float) -> Unit) {
    val haptics = LocalHaptics.current
    params.filter { it.isChoice }.forEach { p ->
        val v = value(p).roundToInt()
        Text(p.name.uppercase(), color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            p.choices.forEachIndexed { i, label -> GlowButton(label, v == i, col) { set(p, i.toFloat()); haptics.tick() } }
        }
        Spacer(Modifier.height(8.dp))
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 3) {
        params.filterNot { it.isChoice }.forEach { p ->
            val v = value(p)
            Knob(value = p.toNormalized(v), onChange = { t -> set(p, p.fromNormalized(t)) }, label = p.name, valueText = p.format(v),
                color = col, modifier = Modifier.width(96.dp), diameter = 64.dp, onReset = { set(p, p.def) })
        }
    }
}
