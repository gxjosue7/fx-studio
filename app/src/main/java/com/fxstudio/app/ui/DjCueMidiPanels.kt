package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.midi.MidiController
import com.fxstudio.app.state.DjCueRouting
import com.fxstudio.app.ui.theme.Fx

@Composable
private fun Hint(text: String, color: Color = Fx.TextFaint) = Text(text, color = color, fontSize = 9.sp, maxLines = 6)

/** Headphone cue: routing (OFF / SPLIT / USB 4 channels), cue/master mix, level, per-deck CUE. */
@Composable
internal fun DjCueTab(graph: AppGraph) {
    val dj = graph.dj
    val s by dj.state.collectAsState()
    val st by graph.status.collectAsState()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint("SAÍDA DA PRÉ-ESCUTA")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ToggleKey("DESLIGADA", s.cue.mode == DjCueRouting.OFF, Fx.TextDim, Modifier.testTag("dj_cue_off")) { dj.setCueMode(DjCueRouting.OFF) }
                ToggleKey("SPLIT (L master · R fone)", s.cue.mode == DjCueRouting.SPLIT, Fx.Amber, Modifier.testTag("dj_cue_split")) { dj.setCueMode(DjCueRouting.SPLIT) }
                ToggleKey("USB 4 CANAIS", s.cue.mode == DjCueRouting.MULTI, Fx.Cyan, Modifier.testTag("dj_cue_multi")) { dj.setCueMode(DjCueRouting.MULTI) }
            }
            Text(DjCueRouting.describe(s.cue.mode, st.outLayout, st.outChannels) + " · saída com ${st.outChannels} canais",
                color = Fx.Text, fontSize = 11.sp, modifier = Modifier.testTag("dj_cue_status"))
            Hint("SPLIT: um fone com fio (ou cabo Y) — esquerdo = mixagem (mono), direito = o que você está pré-escutando (mono). " +
                "USB 4 CANAIS: interface de áudio USB com 4 saídas — 1/2 = master para a caixa, 3/4 = fone. " +
                "Bluetooth: o Android não oferece duas saídas independentes de forma confiável, então a pré-escuta separada não é prometida nele.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                DjKnob("MIX", s.cue.mix, bipolar = false, color = Fx.Amber, size = 34.dp, onChange = dj::setCueMix, onReset = { dj.setCueMix(0f) })
                Spacer(Modifier.width(6.dp))
                Hint("CUE ◀ ${(100 - s.cue.mix * 100).toInt()}% · ${(s.cue.mix * 100).toInt()}% ▶ MASTER")
                Spacer(Modifier.width(12.dp))
                DjKnob("NÍVEL", (s.cue.levelDb + 40f) / 46f, bipolar = false, color = Fx.Text, size = 34.dp,
                    onChange = { dj.setCueLevel(it * 46f - 40f) }, onReset = { dj.setCueLevel(0f) })
                Spacer(Modifier.width(6.dp))
                Hint("%+.0f dB".format(s.cue.levelDb))
            }
        }
        Column(Modifier.width(200.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint("DECKS NO FONE (pré-fader, depois do EQ/FX)")
            for (d in 0..1) ToggleKey("🎧 DECK ${if (d == 0) "A" else "B"}", s.decks[d].pfl, DjColors.deck[d], Modifier.fillMaxWidth()) { dj.togglePfl(d) }
            Hint("O botão 🎧 CUE também fica em cada canal do mixer.")
        }
    }
}

/** MIDI controllers: devices, LEARN per function, monitor. */
@Composable
internal fun DjMidiTab(graph: AppGraph, actions: UiActions) {
    val midi: MidiController = graph.midi
    val devices by midi.ports.devices.collectAsState()
    val scanning by midi.ports.scanning.collectAsState()
    val map by midi.map.collectAsState()
    val learning by midi.learning.collectAsState()
    val last by midi.lastMessage.collectAsState()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.width(230.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Hint("CONTROLADORES (USB conecta sozinho)")
            if (devices.isEmpty()) Hint("Nenhum dispositivo MIDI. Conecte um controlador USB (OTG) ou procure um Bluetooth.", Fx.TextDim)
            for (dv in devices) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(dv.name, color = Fx.Text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(dv.transport)
                    }
                    ToggleKey(if (dv.connected) "CONECTADO" else "CONECTAR", dv.connected, DjColors.play) {
                        if (dv.connected) midi.ports.disconnect(dv.id) else midi.ports.connect(dv.id)
                    }
                }
            }
            SmallKey(if (scanning) "PROCURANDO BLUETOOTH…" else "PROCURAR BLUETOOTH MIDI", Fx.Cyan, Modifier.testTag("midi_scan")) {
                actions.withBluetoothScan { ok -> if (ok) midi.ports.scanBluetooth() else graph.dj.showMessage("Permissão de Bluetooth negada") }
            }
            Spacer(Modifier.padding(2.dp))
            Hint("MONITOR")
            Text(last ?: "—", color = Fx.Amber, fontSize = 11.sp, modifier = Modifier.testTag("midi_last"))
            ToggleKey("SOFT TAKEOVER (sem saltos)", map.softTakeover, Fx.Violet) { midi.setSoftTakeover(!map.softTakeover) }
            SmallKey("APAGAR TODO O MAPEAMENTO", Fx.Red) { midi.clearAll() }
            Hint("LEARN: toque em uma função e mexa no botão/knob do controlador. Jog: gire o prato (o tipo de encoder é detectado).")
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
            items(midi.targets, key = { "${it.action}_${it.deck}_${it.index}" }) { t ->
                val b = map.bindings.firstOrNull { it.target == t }
                val armed = learning == t
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (armed) Fx.Amber.copy(alpha = 0.25f) else Fx.Panel).clickable { midi.learn(if (armed) null else t) }
                    .padding(horizontal = 8.dp, vertical = 4.dp).testTag("midi_t_${t.action}_${t.deck}_${t.index}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(t.label, color = Fx.Text, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(if (armed) "mexa no controle…" else b?.let { MidiController.describeControl(it) } ?: "—",
                        color = if (armed) Fx.Amber else if (b != null) Fx.Cyan else Fx.TextFaint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    if (b != null) {
                        Spacer(Modifier.width(6.dp))
                        ToggleKey("INV", b.invert, Fx.TextDim, small = true) { midi.setInvert(t, !b.invert) }
                        Spacer(Modifier.width(4.dp))
                        SmallKey("✕", Fx.Red) { midi.clear(t) }
                    }
                }
            }
        }
    }
}
