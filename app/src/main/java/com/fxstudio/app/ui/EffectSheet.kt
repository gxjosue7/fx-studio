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
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.engine.EffectDef
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.state.EffectState
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Knob
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.components.StatusChip
import com.fxstudio.app.ui.theme.Fx
import com.fxstudio.app.validation.Compat
import com.fxstudio.app.validation.Compatibility
import com.fxstudio.app.validation.LabMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EffectSheet(graph: AppGraph, def: EffectDef, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Fx.Panel, contentColor = Fx.Text) {
        EffectSheetContent(graph, def)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EffectSheetContent(graph: AppGraph, def: EffectDef) {
    val c = graph.controller
    val effects by c.effects.collectAsState()
    val s = effects[def.id] ?: EffectState()
    val col = Fx.category(FxCategory.of(def.category))
    val haptics = LocalHaptics.current
    run {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(def.name, fontSize = 22.sp, fontWeight = FontWeight.Black, color = col)
                    Text(FxCategory.of(def.category).label, color = Fx.TextDim, style = MaterialTheme.typography.labelMedium)
                }
                GlowButton(if (s.favorite) "FAVORITO" else "FAVORITAR", s.favorite, Fx.Amber,
                    icon = if (s.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder) { c.toggleFavorite(def.id) }
            }
            Spacer(Modifier.height(6.dp))
            Text(def.description, color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LabMode.entries.forEach { m ->
                    val (compat, _) = Compatibility.of(def, m)
                    val cc = when (compat) { Compat.YES -> Fx.Green; Compat.PARTIAL -> Fx.Amber; Compat.NO -> Fx.TextFaint }
                    StatusChip("Modo ${m.code}: ${compat.label}", cc)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton(if (s.enabled) "LIGADO" else "DESLIGADO", s.enabled, col, Modifier.weight(1f), Icons.Rounded.PowerSettingsNew) {
                    c.toggle(def.id); haptics.tick()
                }
                GlowButton("TOGGLE", s.mode == ActivationMode.TOGGLE, Fx.Electric, Modifier.weight(0.8f)) { c.setMode(def.id, ActivationMode.TOGGLE) }
                GlowButton("HOLD", s.mode == ActivationMode.HOLD, Fx.Magenta, Modifier.weight(0.8f), Icons.Rounded.TouchApp) {
                    c.setMode(def.id, ActivationMode.HOLD)
                }
            }
            Text(
                if (s.mode == ActivationMode.HOLD) "HOLD: o efeito fica ativo apenas enquanto o dedo estiver pressionado no botão do efeito."
                else "TOGGLE: um toque liga, outro desliga.",
                color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(12.dp))
            FxSlider(s.intensity, { c.setIntensity(def.id, it) }, "Intensidade", "${(s.intensity * 100).roundToInt()}%", col,
                onReset = { c.setIntensity(def.id, 1f) })
            Spacer(Modifier.height(10.dp))
            SectionLabel("Parâmetros")
            val choiceParams = def.params.filter { it.isChoice }
            val knobParams = def.params.filterNot { it.isChoice }
            choiceParams.forEach { p ->
                val v = c.paramValue(def.id, p.id).roundToInt()
                Text(p.name.uppercase(), color = Fx.TextDim, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    p.choices.forEachIndexed { i, label ->
                        GlowButton(label, v == i, col) { c.setParam(def.id, p.id, i.toFloat()); haptics.tick() }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(12.dp),
                maxItemsInEachRow = 3,
            ) {
                knobParams.forEach { p ->
                    val v = c.paramValue(def.id, p.id)
                    Knob(
                        value = p.toNormalized(v), onChange = { t -> c.setParam(def.id, p.id, p.fromNormalized(t)) },
                        label = p.name, valueText = p.format(v), color = col, modifier = Modifier.width(96.dp),
                        diameter = 68.dp, onReset = { c.setParam(def.id, p.id, p.def) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("Arraste o knob para cima/baixo · toque duplo restaura o padrão.", color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton("Antes", false, Fx.Electric, Modifier.weight(1f), Icons.Rounded.ChevronLeft) { c.moveInChain(def.id, -1) }
                GlowButton("Depois", false, Fx.Electric, Modifier.weight(1f), Icons.Rounded.ChevronRight) { c.moveInChain(def.id, 1) }
                GlowButton("Padrões", false, Fx.Amber, Modifier.weight(1f), Icons.Rounded.RestartAlt) { c.resetParams(def.id) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
