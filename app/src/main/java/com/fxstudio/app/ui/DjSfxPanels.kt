package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.state.DjPerf
import com.fxstudio.app.studio.SfxEntry
import com.fxstudio.app.studio.SfxModes
import com.fxstudio.app.studio.SoundFilter
import com.fxstudio.app.studio.SoundItem
import com.fxstudio.app.studio.SoundKind
import com.fxstudio.app.studio.SoundLibrary
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Cap(text: String, color: Color = Fx.TextFaint) = Text(text, color = color, fontSize = 9.sp, maxLines = 3)

private fun itemCategory(i: SoundItem?): String = i?.tags?.lastOrNull()?.takeIf { it in SfxEntry.CATEGORY_LABELS } ?: "user"

/** SOUND FX: banks of 16 pads over the music, the pad editor and the sound catalog. */
@Composable
internal fun DjSfxTab(graph: AppGraph, actions: UiActions) {
    val sfx = graph.sfx
    val lib = graph.sounds
    val st by sfx.state.collectAsState()
    val live by sfx.live.collectAsState()
    val msg by sfx.message.collectAsState()
    val libMsg by lib.message.collectAsState()
    val store by lib.store.collectAsState()
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var browse by rememberSaveable { mutableStateOf(false) }
    var newBank by remember { mutableStateOf(false) }
    val bank = st.banks.first { it.id == st.current }
    val pad = bank.pads[sel]
    val item = lib.item(pad.sound)
    LaunchedEffect(msg) { if (msg != null) { kotlinx.coroutines.delay(3000); sfx.consumeMessage() } }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // ---- banks ----
        Column(Modifier.width(150.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Cap("BANCOS (deck A = pads 1–8, deck B = 9–16 no modo SFX)")
            st.banks.forEach { b ->
                val on = b.id == st.current
                Text(b.name, color = if (on) Color.Black else Fx.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (on) Fx.Amber else Fx.Panel)
                        .clickable { sfx.selectBank(b.id) }.padding(horizontal = 6.dp, vertical = 5.dp).testTag("sfx_bank_${b.id}"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                SmallKey("+ NOVO", Fx.Cyan, Modifier.testTag("sfx_new_bank")) { newBank = true }
                SmallKey("DUPLICAR", Fx.TextDim) { sfx.duplicateBank() }
            }
            if (bank.factory) SmallKey("RESTAURAR", Fx.TextDim) { sfx.restoreBank() } else SmallKey("APAGAR BANCO", Fx.Red) { sfx.deleteBank(bank.id) }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DjKnob("NÍVEL SFX", (st.masterDb + 40f) / 46f, bipolar = false, color = Fx.Amber, size = 26.dp,
                    onChange = { sfx.setMaster(it * 46f - 40f) }, onReset = { sfx.setMaster(-3f) })
                Spacer(Modifier.width(6.dp))
                SmallKey("■ STOP ALL", Fx.Red, Modifier.testTag("sfx_stop_all")) { sfx.stopAll() }
            }
            Cap("SHIFT + pad SFX também para tudo.")
            (msg ?: libMsg)?.let { Cap(it, Fx.Amber) }
        }
        // ---- pads or catalog ----
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (browse) "ESCOLHER SOM PARA O PAD ${sel + 1}" else bank.name, color = Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                ToggleKey(if (browse) "◀ PADS" else "TROCAR SOM ▶", browse, Fx.Cyan, Modifier.testTag("sfx_browse")) { browse = !browse }
            }
            Spacer(Modifier.height(4.dp))
            if (browse) SfxCatalog(graph, actions, store.favorites) { chosen -> sfx.setPadSound(sel, chosen); browse = false }
            else for (r in 0 until 4) {
                Row(Modifier.fillMaxWidth().weight(1f).padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in 0 until 4) {
                        val k = r * 4 + c
                        val it = lib.item(bank.pads[k].sound)
                        val col = if (it == null) Fx.TextFaint else sfxColor(itemCategory(it))
                        val lv = live.getOrNull(k)
                        val playing = lv?.playing == true || lv?.waiting == true
                        PressKey(onDown = { sel = k; sfx.trigger(k) }, onUp = { sfx.release(k) },
                            modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                                .background(col.copy(alpha = if (playing) 0.7f else if (k == sel) 0.35f else 0.14f))
                                .border(if (k == sel) 2.dp else 1.dp, col, RoundedCornerShape(5.dp)).testTag("sfx_pad_$k")) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${k + 1}", color = Fx.TextDim, fontSize = 8.sp)
                                Text(it?.name ?: "—", color = if (playing) Color.Black else Fx.Text, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        // ---- pad editor ----
        Column(Modifier.width(230.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("PAD ${sel + 1}: ${item?.name ?: "vazio"}", color = Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.testTag("sfx_pad_title"))
            Cap(listOfNotNull(SfxEntry.CATEGORY_LABELS[itemCategory(item)], if ((item?.sfxBeats ?: 0f) > 0f) "${item!!.sfxBeats.toInt()} tempos (segue o BPM)" else null).joinToString(" · "))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                SfxModes.MODES.forEachIndexed { m, l -> ToggleKey(l, pad.mode == m, Fx.Cyan, small = true) { sfx.updatePad(sel) { it.copy(mode = m) } } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Cap("QUANTIZE")
                SfxModes.QUANTS.forEachIndexed { q, l -> ToggleKey(l, pad.quant == q, Fx.Amber, small = true) { sfx.updatePad(sel) { it.copy(quant = q) } } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DjKnob("VOL", (pad.gainDb + 40f) / 46f, bipolar = false, color = Fx.Text, size = 24.dp, onChange = { v -> sfx.updatePad(sel) { it.copy(gainDb = v * 46f - 40f) } },
                    onReset = { sfx.updatePad(sel) { it.copy(gainDb = 0f) } })
                DjKnob("PITCH", (pad.pitch + 12f) / 24f, bipolar = true, color = Fx.Amber, size = 24.dp, onChange = { v -> sfx.updatePad(sel) { it.copy(pitch = Math.round(v * 24f - 12f).toFloat()) } },
                    onReset = { sfx.updatePad(sel) { it.copy(pitch = 0f) } })
                DjKnob("DUR", pad.lengthS / 8f, bipolar = false, color = Fx.TextDim, size = 24.dp, onChange = { v -> sfx.updatePad(sel) { it.copy(lengthS = if (v < 0.01f) 0f else v * 8f) } },
                    onReset = { sfx.updatePad(sel) { it.copy(lengthS = 0f) } })
                DjKnob("REV", pad.reverb, bipolar = false, color = Fx.Violet, size = 24.dp, onChange = { v -> sfx.updatePad(sel) { it.copy(reverb = v) } }, onReset = { sfx.updatePad(sel) { it.copy(reverb = 0f) } })
                DjKnob("DLY", pad.delay, bipolar = false, color = Fx.Cyan, size = 24.dp, onChange = { v -> sfx.updatePad(sel) { it.copy(delay = v) } }, onReset = { sfx.updatePad(sel) { it.copy(delay = 0f) } })
            }
            Cap("%+.0f dB · %+.0f st · %s".format(pad.gainDb, pad.pitch, if (pad.lengthS > 0f) "%.1f s".format(pad.lengthS) else "inteiro"))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Cap("CORTE")
                listOf("—", "1", "2", "3").forEachIndexed { g, l -> ToggleKey(l, pad.choke == g, Fx.Red, small = true) { sfx.updatePad(sel) { it.copy(choke = g) } } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                SmallKey("TROCAR SOM", Fx.Cyan) { browse = true }
                SmallKey("LIMPAR", Fx.TextDim) { sfx.setPadSound(sel, null) }
            }
            Cap("ONE SHOT toca inteiro · HOLD enquanto segura · TOGGLE liga/desliga · LOOP repete no tempo. Quantize espera a divisão do deck que toca. Pads do mesmo CORTE se interrompem (sirenes).")
        }
    }
    if (newBank) NameBankDialog(onDismiss = { newBank = false }) { n -> sfx.createBank(n); newBank = false }
}

@Composable
private fun SfxCatalog(graph: AppGraph, actions: UiActions, favorites: Set<String>, onPick: (SoundItem) -> Unit) {
    val lib = graph.sounds
    var query by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf<String?>(null) }
    var favOnly by rememberSaveable { mutableStateOf(false) }
    var allSounds by rememberSaveable { mutableStateOf(false) }
    val previewing by lib.previewing.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val filter = SoundFilter(query = query, category = if (allSounds) null else SoundKind.Category.SFX, favoritesOnly = if (favOnly) favorites else null)
    val items = remember(query, cat, favOnly, allSounds, favorites, lib.store.collectAsState().value) {
        lib.results(filter).filter { cat == null || itemCategory(it) == cat || (cat == "user" && it.sfx == null) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(26.dp).clip(RoundedCornerShape(5.dp)).background(Fx.Panel).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Buscar (chicote, sirene, corneta…)", color = Fx.TextFaint, fontSize = 10.sp)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = Fx.Text, fontSize = 11.sp), cursorBrush = SolidColor(Fx.Cyan),
                    modifier = Modifier.fillMaxWidth().testTag("sfx_search"))
            }
            Spacer(Modifier.width(4.dp))
            ToggleKey("★", favOnly, Fx.Amber) { favOnly = !favOnly }
            Spacer(Modifier.width(4.dp))
            SmallKey("IMPORTAR", Fx.Cyan, Modifier.testTag("sfx_import")) {
                actions.pickAudio { uri ->
                    scope.launch {
                        val name = SampleDecoder.displayName(ctx, uri)
                        val r = withContext(Dispatchers.IO) { runCatching { SampleDecoder.decode(ctx, uri, SoundLibrary.MAX_IMPORT_S + 1f) } }
                        lib.import(name, r.getOrNull(), r.exceptionOrNull()?.message, null, asLoop = false)?.let(onPick)
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            ToggleKey("TODOS", cat == null, Fx.Text, small = true) { cat = null }
            SfxEntry.CATEGORY_LABELS.forEach { (k, l) -> ToggleKey(l.uppercase(), cat == k, sfxColor(k), small = true) { cat = if (cat == k) null else k } }
            ToggleKey("MEUS / PACKS", allSounds, Fx.TextDim, small = true) { allSounds = !allSounds; if (allSounds) cat = null }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(items, key = { it.id }) { i ->
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(4.dp)).background(Fx.Panel).padding(horizontal = 6.dp, vertical = 3.dp)
                    .testTag("sfx_row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleKey(if (previewing == i.id) "■" else "▶", previewing == i.id, Fx.Cyan) { lib.preview(i) }
                    Box(Modifier.width(4.dp).height(16.dp).background(sfxColor(itemCategory(i))))
                    Text(i.name, color = Fx.Text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    ToggleKey("★", i.id in favorites, Fx.Amber, small = true) { lib.toggleFavorite(i.id) }
                    SmallKey("USAR", Fx.Amber, Modifier.testTag("sfx_use")) { lib.stopPreview(); onPick(i) }
                }
            }
        }
    }
}

@Composable
private fun NameBankDialog(onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.clip(RoundedCornerShape(10.dp)).background(Fx.Panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nome do banco", color = Fx.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.width(220.dp).height(32.dp).clip(RoundedCornerShape(6.dp)).background(Fx.Panel).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(name, { name = it }, singleLine = true, textStyle = TextStyle(color = Fx.Text, fontSize = 13.sp), cursorBrush = SolidColor(Fx.Cyan),
                    modifier = Modifier.fillMaxWidth().testTag("sfx_bank_name"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallKey("CANCELAR", Fx.TextDim) { onDismiss() }
                SmallKey("CRIAR", Fx.Cyan, Modifier.testTag("sfx_bank_ok")) { if (name.isNotBlank()) onOk(name) }
            }
        }
    }
}

/** PERFORMANCE: which effect sits on each of the 16 PERF pads of each deck, and LATCH. */
@Composable
internal fun DjPerfTab(graph: AppGraph) {
    val dj = graph.dj
    val s by dj.state.collectAsState()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (d in 0..1) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("DECK ${if (d == 0) "A" else "B"} · pads PERF (SHIFT = 9–16)", color = Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    SmallKey("PADRÃO", Fx.TextDim) { dj.resetPerfPads(d) }
                }
                for (r in 0 until 4) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (c in 0 until 4) {
                        val k = r * 4 + c
                        val id = s.perfPads.getOrNull(d)?.getOrNull(k) ?: DjPerf.DEFAULT_PADS[k]
                        val def = DjPerf.def(id)
                        var open by remember { mutableStateOf(false) }
                        Box(Modifier.weight(1f)) {
                            Text("${k + 1} ${def?.short ?: "—"}", color = Fx.Text, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(Fx.Panel).clickable { open = true }
                                    .padding(horizontal = 4.dp, vertical = 6.dp).testTag("perf_slot_${d}_$k"))
                            DropdownMenu(open, onDismissRequest = { open = false }) {
                                DjPerf.ALL.forEach { e ->
                                    DropdownMenuItem({ Text("${e.name} · ${e.family.label}" + if (e.id == id) "  ✓" else "") },
                                        onClick = { open = false; dj.setPerfPad(d, k, e.id) })
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.width(230.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleKey(if (s.perfLatch) "LATCH LIGADO" else "LATCH DESLIGADO", s.perfLatch, Fx.Amber, Modifier.fillMaxWidth().testTag("perf_latch")) { dj.setPerfLatch(!s.perfLatch) }
            Cap("LATCH: efeitos de segurar (gate, sweeps, brake hold, pitch) ficam ligados até tocar de novo.")
            DjPerf.ALL.forEach { e -> Cap("${e.short} — ${e.name}: ${e.help}" + when (e.kind) { DjPerf.Kind.HOLD -> " (segurar)"; DjPerf.Kind.TOGGLE -> " (liga/desliga)"; else -> "" }) }
        }
    }
}
