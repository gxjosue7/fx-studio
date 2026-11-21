package com.fxstudio.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.sessionfx.DirectFilter
import com.fxstudio.app.sessionfx.DirectSettings
import com.fxstudio.app.sessionfx.SessionRegistry
import com.fxstudio.app.ui.components.FxSlider
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.theme.Fx
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.roundToInt

private fun logNorm(v: Float, lo: Float, hi: Float) = ((ln(v) - ln(lo)) / (ln(hi) - ln(lo))).coerceIn(0f, 1f)
private fun logDenorm(t: Float, lo: Float, hi: Float) = exp(ln(lo) + (ln(hi) - ln(lo)) * t)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DirectScreen(graph: AppGraph, actions: UiActions) {
    val direct = graph.direct
    val sessions by SessionRegistry.sessions.collectAsState()
    val log by SessionRegistry.log.collectAsState()
    val status by direct.status.collectAsState()
    val s by direct.settings.collectAsState()
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    fun upd(t: (DirectSettings) -> DirectSettings) = direct.update(t)

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("MODO DIRETO", style = MaterialTheme.typography.titleLarge, color = Fx.Text)
            Text(
                "Aplica efeitos EMBUTIDOS do Android na própria sessão de áudio do player — no caminho original, sem cópia e sem " +
                    "duplicação. Limitação da plataforma: só filtros/EQ, reverb, graves, largura e loudness; DSP próprio (echo, flanger, " +
                    "pitch…) não pode ser inserido no áudio de outro app. Requer que o player anuncie a sessão.",
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Sessões anunciadas (${sessions.size})")
                    if (sessions.isEmpty()) {
                        Text("Nenhuma sessão recebida ainda. Com o FX Studio aberto: pause e retome a música no Spotify, ou abra " +
                            "Spotify › Configurações › Reprodução › Equalizador (se o FX Studio abrir, a sessão é entregue).",
                            color = Fx.Amber, style = MaterialTheme.typography.bodySmall)
                    }
                    sessions.take(6).forEach { si ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("${si.packageName} · sessão ${si.sessionId}", color = if (si.isSpotify) Fx.Green else Fx.Text,
                                    fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("${fmt.format(Date(si.openedAtMs))} via ${si.via}${if (si.open) "" else " · fechada"}",
                                    color = Fx.TextFaint, style = MaterialTheme.typography.labelSmall)
                            }
                            GlowButton(if (status.session == si.sessionId && status.attached) "ANEXADO" else "ANEXAR",
                                status.session == si.sessionId && status.attached, Fx.Green) { direct.attach(si.sessionId, si.packageName) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlowButton("Sessão global 0 (experimental)", status.session == 0 && status.attached, Fx.Amber, Modifier.weight(1f)) {
                            direct.attach(0, "global")
                        }
                        GlowButton("Desanexar", false, Fx.Red, Modifier.weight(0.6f)) { direct.release() }
                    }
                    GlowButton("Abrir Spotify", false, Fx.Cyan, Modifier.fillMaxWidth().padding(top = 8.dp)) { actions.openSpotify() }
                    if (status.components.isNotEmpty()) {
                        SectionLabel("Componentes")
                        status.components.forEach { (k, v) ->
                            Text("• $k: $v", color = if (v == "ok") Fx.Green else Fx.Amber, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    status.error?.let { Text(it, color = Fx.Red, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Filtro (DynamicsProcessing · EQ 24 bandas)")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DirectFilter.entries.forEach { f -> GlowButton(f.label, s.filter == f, Fx.Cyan) { upd { it.copy(filter = f) } } }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (s.filter == DirectFilter.DJ) {
                        FxSlider((s.dj + 1f) / 2f, { v -> upd { it.copy(dj = v * 2f - 1f) } }, "DJ (esq. LP · dir. HP)", "%+.2f".format(s.dj), Fx.Cyan,
                            onReset = { upd { it.copy(dj = 0f) } })
                    } else {
                        FxSlider(logNorm(s.cutoff, 40f, 16000f), { v -> upd { it.copy(cutoff = logDenorm(v, 40f, 16000f)) } }, "Cutoff",
                            "${s.cutoff.roundToInt()} Hz", Fx.Cyan)
                        Spacer(Modifier.height(6.dp))
                        FxSlider((s.resonance - 0.5f) / 7.5f, { v -> upd { it.copy(resonance = 0.5f + v * 7.5f) } }, "Resonance",
                            "%.2f".format(s.resonance), Fx.Cyan)
                    }
                    ToggleRow("Auto Filter (varredura ~30 Hz)", s.autoFilterOn) { on -> upd { it.copy(autoFilterOn = on) } }
                    if (s.autoFilterOn) {
                        FxSlider(s.autoRate / 4f, { v -> upd { it.copy(autoRate = (v * 4f).coerceAtLeast(0.05f)) } }, "Rate", "%.2f Hz".format(s.autoRate), Fx.Cyan)
                        FxSlider(s.autoDepth, { v -> upd { it.copy(autoDepth = v) } }, "Depth", "${(s.autoDepth * 100).roundToInt()}%", Fx.Cyan)
                    }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Modulação (ganho do DynamicsProcessing)")
                    ToggleRow("Tremolo", s.tremoloOn) { on -> upd { it.copy(tremoloOn = on) } }
                    if (s.tremoloOn) {
                        FxSlider(s.tremRate / 10f, { v -> upd { it.copy(tremRate = (v * 10f).coerceAtLeast(0.1f)) } }, "Rate", "%.1f Hz".format(s.tremRate), Fx.Electric)
                        FxSlider(s.tremDepth, { v -> upd { it.copy(tremDepth = v) } }, "Depth", "${(s.tremDepth * 100).roundToInt()}%", Fx.Electric)
                    }
                    ToggleRow("Auto Pan", s.autoPanOn) { on -> upd { it.copy(autoPanOn = on) } }
                    if (s.autoPanOn) {
                        FxSlider(s.panRate / 4f, { v -> upd { it.copy(panRate = (v * 4f).coerceAtLeast(0.05f)) } }, "Rate", "%.2f Hz".format(s.panRate), Fx.Electric)
                        FxSlider(s.panDepth, { v -> upd { it.copy(panDepth = v) } }, "Depth", "${(s.panDepth * 100).roundToInt()}%", Fx.Electric)
                    }
                    Text("Modulação em taxa de controle (~30 atualizações/s): pode soar levemente \"granulada\" em taxas altas.",
                        color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Reverb (EnvironmentalReverb)")
                    ToggleRow("Reverb", s.reverbOn) { on -> upd { it.copy(reverbOn = on) } }
                    FxSlider(s.reverbSize, { v -> upd { it.copy(reverbSize = v) } }, "Room Size", "${(s.reverbSize * 100).roundToInt()}%", Fx.Violet)
                    FxSlider((s.reverbDecay - 0.1f) / 9.9f, { v -> upd { it.copy(reverbDecay = 0.1f + v * 9.9f) } }, "Decay", "%.1f s".format(s.reverbDecay), Fx.Violet)
                    FxSlider(s.reverbDamping, { v -> upd { it.copy(reverbDamping = v) } }, "Damping", "${(s.reverbDamping * 100).roundToInt()}%", Fx.Violet)
                    FxSlider(s.reverbLevel, { v -> upd { it.copy(reverbLevel = v) } }, "Wet/Dry", "${(s.reverbLevel * 100).roundToInt()}%", Fx.Violet)
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Graves, largura e volume")
                    ToggleRow("Bass Boost", s.bassOn) { on -> upd { it.copy(bassOn = on) } }
                    FxSlider(s.bassStrength, { v -> upd { it.copy(bassStrength = v) } }, "Intensidade", "${(s.bassStrength * 100).roundToInt()}%", Fx.Amber)
                    ToggleRow("Largura estéreo (Virtualizer)", s.widthOn) { on -> upd { it.copy(widthOn = on) } }
                    FxSlider(s.widthStrength, { v -> upd { it.copy(widthStrength = v) } }, "Intensidade", "${(s.widthStrength * 100).roundToInt()}%", Fx.Amber)
                    ToggleRow("Loudness", s.loudOn) { on -> upd { it.copy(loudOn = on) } }
                    FxSlider(s.loudGainDb / 12f, { v -> upd { it.copy(loudGainDb = v * 12f) } }, "Ganho", "%.1f dB".format(s.loudGainDb), Fx.Amber)
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel("Registro de eventos")
                    if (log.isEmpty()) Text("vazio", color = Fx.TextFaint, style = MaterialTheme.typography.bodySmall)
                    log.take(25).forEach { Text(it, color = Fx.TextDim, fontFamily = Fx.Mono, fontSize = 10.sp) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Fx.Text, modifier = Modifier.weight(1f), fontSize = 14.sp)
        Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Fx.Electric))
    }
}
