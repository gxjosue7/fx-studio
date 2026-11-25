package com.fxstudio.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.state.DeckLive
import com.fxstudio.app.state.DeckLoad
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjDeckSettings
import com.fxstudio.app.state.DjFx
import com.fxstudio.app.state.DjPerf
import com.fxstudio.app.state.DjRecState
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.Waveform
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** DJ Mode palette (deck colours, performance pads). */
object DjColors {
    val deck = listOf(Color(0xFF38D9FF), Color(0xFFFF9F43))
    val cue = Color(0xFFFF8A00)
    val play = Color(0xFF2EE58C)
    val pads = listOf(
        Color(0xFFFF4D5E), Color(0xFFFF9442), Color(0xFF3D8BFF), Color(0xFFF5D547),
        Color(0xFF3DDC84), Color(0xFFB57BFF), Color(0xFF2FD3E6), Color(0xFF8A7CFF),
    )
    val loop = Color(0xFF3DDC84)
    val surface = Color(0xFF0B0D12)
    val metal = Color(0xFF15181F)
}

private enum class PadMode(val label: String) { HOT_CUE("HOT"), LOOP("LOOP"), ROLL("ROLL"), JUMP("JUMP"), FX("FX"), SAMPLER("SMPL"), PERF("PERF"), SFX("SFX") }

/** Roll sizes (beats) of pads 1–7; pad 8 is REVERSE (censor) while held. */
private val ROLL_PADS = doubleArrayOf(0.0625, 0.125, 0.25, 0.5, 1.0, 2.0, 4.0)

/** BPM text of a deck and its tag: "≈" uncertain, "~" variable tempo, "M" manual. */
private fun perfColor(f: DjPerf.Family?): Color = when (f) {
    DjPerf.Family.BRAKE -> Color(0xFFF43F5E)
    DjPerf.Family.SPIN -> Color(0xFFFB923C)
    DjPerf.Family.PITCH -> Color(0xFFFBBF24)
    DjPerf.Family.OUT -> Color(0xFF38D9FF)
    DjPerf.Family.FILTER -> Color(0xFF8B5CF6)
    DjPerf.Family.TEXTURE -> Color(0xFF34D399)
    null -> Fx.TextFaint
}

internal fun sfxColor(category: String): Color = when (category) {
    "whips_impacts" -> Color(0xFFF43F5E)
    "mechanical" -> Color(0xFF94A3B8)
    "sirens_calls" -> Color(0xFF38D9FF)
    "automotive" -> Color(0xFFFB923C)
    "electronic" -> Color(0xFF8B5CF6)
    "transitions" -> Color(0xFF34D399)
    "funk" -> Color(0xFFFBBF24)
    else -> Color(0xFFE879F9)
}

private fun bpmText(dj: DjController, d: Int, load: DeckLoad): Pair<String, String> {
    val bpm = dj.deckBpm(d)
    val e = dj.entry(load.trackId)
    if (load.analyzing) return "…" to "ANALISANDO"
    if (bpm <= 0f || e == null) return "--.-" to ""
    val tag = when {
        e.bpmSource == 2 -> "M"
        e.variableTempo -> "~"
        e.bpmConfidence < 0.6f -> "≈"
        else -> ""
    }
    return "%.1f".format(bpm) to tag
}

private val LOOP_PADS = doubleArrayOf(0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0, 32.0)
private val JUMP_PADS = doubleArrayOf(-16.0, -8.0, -4.0, -1.0, 1.0, 4.0, 8.0, 16.0)

/** Per-frame positions of both decks, updated by the screen's frame loop (draw-phase only). */
private class DjFrame(val tick: MutableLongState, val pos: DoubleArray)

@Composable
fun DjScreen(graph: AppGraph, actions: UiActions, onExit: () -> Unit) {
    val dj = graph.dj
    val state by dj.state.collectAsState()
    val loads by dj.loads.collectAsState()
    val liveState = dj.live.collectAsState()
    val runtime by AudioRuntime.state.collectAsState()
    val message by dj.message.collectAsState()
    val engineOn = runtime.running && runtime.source == SourceKind.DJ
    var showLibrary by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf<DjPanelTab?>(null) }
    var panelDeck by rememberSaveable { mutableIntStateOf(0) }
    val rec by graph.djRecorder.state.collectAsState()
    var confirmExit by remember { mutableStateOf(false) }
    var confirmLoad by remember { mutableStateOf<Pair<Int, String>?>(null) }

    LaunchedEffect(Unit) {
        dj.restoreDecks()
        val r = AudioRuntime.state.value
        if (!(r.running && r.source == SourceKind.DJ)) actions.startSource(SourceKind.DJ)
    }
    LaunchedEffect(message) { if (message != null) { delay(3200); dj.consumeMessage() } }

    // One frame loop for the whole screen: positions are read once per frame and only the drawing
    // is invalidated (no recomposition); nothing is redrawn while both decks stand still.
    val frame = remember { DjFrame(mutableLongStateOf(0L), DoubleArray(2)) }
    LaunchedEffect(Unit) {
        while (true) {
            val a = dj.position(0)
            val b = dj.position(1)
            if (a != frame.pos[0] || b != frame.pos[1]) {
                frame.pos[0] = a; frame.pos[1] = b
                frame.tick.longValue++
            }
            withInfiniteAnimationFrameNanos { }
        }
    }

    fun exit() {
        dj.pauseAll()
        val r = AudioRuntime.state.value
        if (r.running && r.source == SourceKind.DJ) actions.stopEngine()
        onExit()
    }
    fun requestExit() { if ((0..1).any { dj.fresh(it).playing }) confirmExit = true else exit() }
    BackHandler { if (showLibrary) showLibrary = false else if (panel != null) panel = null else requestExit() }
    val load: (Int, String) -> Unit = { d, id -> if (!dj.load(d, id)) { if (dj.fresh(d).playing) confirmLoad = d to id } else showLibrary = false }

    // Dense control surface: small labels must not inherit the theme's tall body line height.
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.2.em)) {
    Box(Modifier.fillMaxSize().background(DjColors.surface).testTag("dj_screen")) {
        // Landscape puts the camera hole on a side edge: keep every control out of it.
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 6.dp, vertical = 3.dp)) {
            val mixerW = (maxWidth * 0.27f).coerceIn(196.dp, 290.dp)
            Column(Modifier.fillMaxSize()) {
                DjTopBar(dj, loads, engineOn, runtime.error, state.quantize, rec, onExit = ::requestExit, onLibrary = { showLibrary = true },
                    onStart = { actions.startSource(SourceKind.DJ) },
                    onRec = {
                        if (rec.state == 0) {
                            if (!engineOn) dj.showMessage("Inicie o motor do DJ antes de gravar")
                            else graph.djRecorder.start()?.let { dj.showMessage(it) } ?: dj.showMessage("Gravando a mixagem")
                        } else panel = DjPanelTab.REC
                    },
                    onPanel = { panel = it },
                    onBpm = { d -> panelDeck = d; panel = DjPanelTab.GRID })
                for (d in 0..1) {
                    val e = dj.entry(loads[d].trackId)
                    ZoomWave(d, loads[d], liveState, frame, e?.bpm ?: 0f, e?.firstBeat ?: 0.0,
                        Modifier.fillMaxWidth().height(34.dp).padding(vertical = 1.dp))
                }
                Spacer(Modifier.height(3.dp))
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    DeckPanel(graph, 0, state.decks[0], loads[0], liveState, frame, state.syncMaster, Modifier.weight(1f).fillMaxHeight())
                    MixerPanel(dj, state.decks, state.crossfader, state.crossfaderCurve, state.masterDb, state.sampler.gainDb, liveState,
                        Modifier.width(mixerW).fillMaxHeight().padding(horizontal = 4.dp))
                    DeckPanel(graph, 1, state.decks[1], loads[1], liveState, frame, state.syncMaster, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        panel?.let { tab ->
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                DjPanel(graph, actions, tab, panelDeck, onTab = { panel = it }, onDeck = { panelDeck = it }, onClose = { panel = null }, onLoad = load)
            }
        }
        if (showLibrary) Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            DjLibraryPanel(dj, actions, loads, onClose = { showLibrary = false }, onLoad = load)
        }
        message?.let { m ->
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).clip(RoundedCornerShape(8.dp))
                .background(Fx.Panel3).border(1.dp, Fx.Line, RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(m, color = Fx.Text, fontSize = 13.sp)
            }
        }
    }
    }

    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("Sair do DJ Mode?") },
        text = { Text("Os decks serão pausados e o motor de áudio do DJ será desligado.") },
        confirmButton = { TextButton({ confirmExit = false; exit() }) { Text("SAIR") } },
        dismissButton = { TextButton({ confirmExit = false }) { Text("CONTINUAR") } },
    )
    confirmLoad?.let { (d, id) ->
        AlertDialog(
            onDismissRequest = { confirmLoad = null },
            title = { Text("Deck ${deckName(d)} está tocando") },
            text = { Text("Carregar \"${dj.entry(id)?.title ?: ""}\" vai parar a música que está no ar neste deck.") },
            confirmButton = { TextButton({ confirmLoad = null; dj.load(d, id, force = true); showLibrary = false }) { Text("CARREGAR") } },
            dismissButton = { TextButton({ confirmLoad = null }) { Text("CANCELAR") } },
        )
    }
}

private fun deckName(d: Int) = if (d == 0) "A" else "B"

// ==================================================================================== top bar
@Composable
private fun DjTopBar(dj: DjController, loads: List<DeckLoad>, engineOn: Boolean, error: String?, quantize: Boolean, rec: DjRecState,
                     onExit: () -> Unit, onLibrary: () -> Unit, onStart: () -> Unit, onRec: () -> Unit, onPanel: (DjPanelTab) -> Unit,
                     onBpm: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallKey("‹ SAIR", Fx.TextDim, Modifier.testTag("dj_exit"), onClick = onExit)
        Spacer(Modifier.width(6.dp))
        DeckTitle(dj, 0, loads[0], Modifier.weight(1f), onBpm = { onBpm(0) })
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val (txt, col) = when {
                engineOn -> "● AO VIVO" to DjColors.play
                error != null -> "ERRO · TOCAR P/ INICIAR" to Fx.Red
                else -> "MOTOR PARADO · INICIAR" to Fx.Amber
            }
            Text(txt, color = col, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(enabled = !engineOn, onClick = onStart).padding(horizontal = 6.dp, vertical = 3.dp))
            val ducked by dj.ducked.collectAsState()
            if (ducked) Text("DUCK", color = Fx.Amber, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp))
            Spacer(Modifier.width(4.dp))
            ToggleKey("Q", quantize, Fx.Amber, Modifier.testTag("dj_quantize")) { dj.setQuantize(!quantize) }
            Spacer(Modifier.width(4.dp))
            val recOn = rec.state == 1 || rec.state == 2
            SmallKey(if (recOn) "● " + DjLibrary.time(rec.seconds) + if (rec.state == 2) " ❚❚" else "" else "● REC",
                if (recOn) Fx.Red else Fx.TextDim, Modifier.testTag("dj_rec"), onClick = onRec)
            Spacer(Modifier.width(4.dp))
            SmallKey("FX · SAMPLER", Fx.Violet, Modifier.testTag("dj_panel"), onClick = { onPanel(DjPanelTab.FX) })
            Spacer(Modifier.width(4.dp))
            SmallKey("BIBLIOTECA", Fx.Cyan, Modifier.testTag("dj_library"), onClick = onLibrary)
        }
        DeckTitle(dj, 1, loads[1], Modifier.weight(1f), onBpm = { onBpm(1) })
    }
}

@Composable
private fun DeckTitle(dj: DjController, d: Int, load: DeckLoad, modifier: Modifier, onBpm: () -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(DjColors.deck[d]), contentAlignment = Alignment.Center) {
            Text(deckName(d), color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.width(6.dp))
        if (load.trackId == null) {
            Text("Vazio · carregue pela biblioteca", color = Fx.TextFaint, fontSize = 11.sp, maxLines = 1)
        } else {
            Column(Modifier.weight(1f)) {
                Text(load.title, color = Fx.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    load.error != null -> "⚠ " + load.error
                    load.decoding -> "Carregando ${(load.progress * 100).toInt()}%" + if (load.artist.isNotBlank()) " · ${load.artist}" else ""
                    else -> load.artist.ifBlank { " " }
                }
                Text(sub, color = if (load.error != null) Fx.Red else Fx.TextDim, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val key = dj.deckKey(d)
            if (key >= 0) {
                val other = dj.deckKey(1 - d)
                val match = com.fxstudio.app.state.DjKeys.compatible(key, other)
                Text(com.fxstudio.app.state.DjKeys.camelot(key), color = if (match) DjColors.play else Fx.TextDim, fontFamily = Fx.Mono, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 3.dp).testTag("dj_key_$d"))
            }
            val (bt, tag) = bpmText(dj, d, load)
            Row(Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onBpm).padding(horizontal = 4.dp).testTag("dj_bpm_$d"),
                verticalAlignment = Alignment.CenterVertically) {
                if (tag.isNotEmpty()) Text(tag + " ", color = Fx.Amber, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(bt, color = DjColors.deck[d], fontFamily = Fx.Mono, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(" BPM", color = Fx.TextFaint, fontSize = 8.sp)
            }
        }
    }
}

// ==================================================================================== waveforms
private fun peakAt(load: DeckLoad, idx: Double): Float {
    if (load.peakCount == 0 || idx < 0) return 0f
    val i = idx.toInt()
    if (i >= load.peakCount - 1) return if (i < load.peakCount) (load.peaks[i].toInt() and 0xFF) / 255f else 0f
    val f = (idx - i).toFloat()
    val a = (load.peaks[i].toInt() and 0xFF) / 255f
    val b = (load.peaks[i + 1].toInt() and 0xFF) / 255f
    return a + (b - a) * f
}

private fun linePaint(c: Color, w: Float) = android.graphics.Paint().apply { color = c.toArgb(); strokeWidth = w; isAntiAlias = false }

/** Scrolling (zoomed) waveform with the playhead in the centre; double tap changes the zoom. */
@Composable
private fun ZoomWave(d: Int, load: DeckLoad, live: State<List<DeckLive>>, frame: DjFrame, bpm: Float, firstBeat: Double, modifier: Modifier) {
    var windowS by rememberSaveable { mutableFloatStateOf(8f) }
    val color = DjColors.deck[d]
    val played = remember(d) { linePaint(color.copy(alpha = 0.45f), 2f) }
    val ahead = remember(d) { linePaint(color, 2f) }
    val bufPlayed = remember { FloatArray(4 * 2400) }
    val bufAhead = remember { FloatArray(4 * 2400) }
    Canvas(modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFF06070A))
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { windowS = when (windowS) { 4f -> 8f; 8f -> 16f; else -> 4f } }) }
        .testTag("dj_wave_$d")) {
        frame.tick.longValue  // redraw every frame the position changes
        val l = live.value[d]
        val pos = frame.pos[d]
        val w = size.width; val h = size.height; val cy = h / 2f; val cx = w / 2f
        val secPerPx = windowS / w
        val pps = load.sampleRate / Waveform.FRAMES_PER_PEAK
        // beat grid: thin beat lines, bright bar lines (every 4 beats from the first downbeat)
        if (bpm > 0f && load.trackId != null) {
            val beatS = 60.0 / bpm
            val t0 = pos - cx * secPerPx
            var k = kotlin.math.ceil((t0 - firstBeat) / beatS).toLong()
            while (true) {
                val t = firstBeat + k * beatS
                val x = cx + ((t - pos) / secPerPx).toFloat()
                if (x > w) break
                val bar = Math.floorMod(k, 4L) == 0L
                drawLine(if (bar) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f), Offset(x, 0f), Offset(x, h), if (bar) 2f else 1f)
                k++
            }
        }
        // loop region
        if (l.loopIn >= 0 && l.loopOut > l.loopIn) {
            val x0 = cx + ((l.loopIn - pos) / secPerPx).toFloat()
            val x1 = cx + ((l.loopOut - pos) / secPerPx).toFloat()
            drawRect(DjColors.loop.copy(alpha = if (l.loopActive) 0.22f else 0.08f), Offset(max(0f, x0), 0f), Size(min(w, x1) - max(0f, x0), h))
        }
        if (load.peakCount > 0) {
            var np = 0; var na = 0
            var x = 0f
            val step = 2f
            while (x < w && np < bufPlayed.size - 4 && na < bufAhead.size - 4) {
                val t = pos + (x - cx) * secPerPx
                if (t >= 0) {
                    val a = peakAt(load, t * pps) * (h * 0.48f)
                    if (a > 0.5f) {
                        val buf = if (x < cx) bufPlayed else bufAhead
                        var n = if (x < cx) np else na
                        buf[n++] = x; buf[n++] = cy - a; buf[n++] = x; buf[n++] = cy + a
                        if (x < cx) np = n else na = n
                    }
                }
                x += step
            }
            drawIntoCanvas { c ->
                if (np > 0) c.nativeCanvas.drawLines(bufPlayed, 0, np, played)
                if (na > 0) c.nativeCanvas.drawLines(bufAhead, 0, na, ahead)
            }
        } else if (load.trackId != null) {
            drawLine(Fx.Line, Offset(0f, cy), Offset(w, cy), 1f)
        }
        // hot cues + cue
        for ((i, hc) in l.hotCues.withIndex()) if (hc >= 0) {
            val x = cx + ((hc - pos) / secPerPx).toFloat()
            if (x in 0f..w) { drawLine(DjColors.pads[i], Offset(x, 0f), Offset(x, h), 2f); drawRect(DjColors.pads[i], Offset(x, 0f), Size(7f, 7f)) }
        }
        if (l.loaded) {
            val xc = cx + ((l.cue - pos) / secPerPx).toFloat()
            if (xc in 0f..w) drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(xc - 6f, h); lineTo(xc + 6f, h); lineTo(xc, h - 9f); close() }, DjColors.cue)
        }
        drawLine(Color.White, Offset(cx, 0f), Offset(cx, h), 2.5f)
        if (l.buffering) drawRect(Fx.Amber.copy(alpha = 0.18f), size = size)
        // bar counter (which beat of the bar is playing), top-left
        val b = l.beat
        if (b != null) {
            val beatInBar = Math.floorMod(kotlin.math.floor(b + 1e-6).toLong(), 4L).toInt()
            for (i in 0 until 4) {
                drawRect(if (i == beatInBar) color else color.copy(alpha = 0.18f), Offset(6f + i * 16f, 4f), Size(12f, 6f))
            }
            if (l.synced) drawRect(DjColors.play, Offset(6f + 4 * 16f + 4f, 4f), Size(6f, 6f))
        }
    }
}

/** Whole-track overview: tap to jump (paused); while playing a long press is needed (no accidental jumps). */
@Composable
private fun Overview(dj: DjController, d: Int, load: DeckLoad, live: State<List<DeckLive>>, frame: DjFrame, modifier: Modifier) {
    val color = DjColors.deck[d]
    val env = remember { FloatArray(4 * 1400) }
    var envKey by remember { mutableStateOf(Triple(-1, -1f, 0.0)) }
    var envCount by remember { mutableIntStateOf(0) }
    val paint = remember(d) { linePaint(color.copy(alpha = 0.85f), 2f) }
    val length = { max(load.durationS, live.value[d].length).coerceAtLeast(0.001) }
    Canvas(modifier.clip(RoundedCornerShape(3.dp)).background(Color(0xFF06070A))
        .pointerInput(load.trackId) {
            detectTapGestures(
                onTap = { o -> if (!dj.fresh(d).playing) dj.seek(d, o.x / size.width * length()) },
                onLongPress = { o -> dj.seek(d, o.x / size.width * length()) },
            )
        }.testTag("dj_overview_$d")) {
        frame.tick.longValue
        val l = live.value[d]
        val w = size.width; val h = size.height
        val len = length()
        val key = Triple(load.peakCount, w, len)
        if (key != envKey) {  // envelope recomputed only when the data or the size changes
            val pps = load.sampleRate / Waveform.FRAMES_PER_PEAK
            var n = 0
            var x = 0f
            while (x < w && n < env.size - 4) {
                val i0 = (x / w * len * pps).toInt(); val i1 = max(i0 + 1, ((x + 2f) / w * len * pps).toInt())
                var m = 0
                for (i in i0 until min(i1, load.peakCount)) m = max(m, load.peaks[i].toInt() and 0xFF)
                val a = m / 255f * h * 0.5f
                env[n++] = x; env[n++] = h / 2 - a; env[n++] = x; env[n++] = h / 2 + a
                x += 2f
            }
            envCount = n; envKey = key
        }
        drawIntoCanvas { if (envCount > 0) it.nativeCanvas.drawLines(env, 0, envCount, paint) }
        val px = (frame.pos[d] / len * w).toFloat()
        drawRect(Color.Black.copy(alpha = 0.45f), size = Size(px.coerceIn(0f, w), h))
        if (l.loopIn >= 0 && l.loopOut > l.loopIn) {
            drawRect(DjColors.loop.copy(alpha = 0.35f), Offset((l.loopIn / len * w).toFloat(), 0f), Size(max(2f, ((l.loopOut - l.loopIn) / len * w).toFloat()), h))
        }
        for ((i, hc) in l.hotCues.withIndex()) if (hc >= 0) drawRect(DjColors.pads[i], Offset((hc / len * w).toFloat() - 1f, 0f), Size(3f, h * 0.4f))
        if (l.loaded) drawRect(DjColors.cue, Offset((l.cue / len * w).toFloat() - 1f, h * 0.6f), Size(3f, h * 0.4f))
        if (load.decoding && load.progress in 0f..0.999f) drawRect(Color(0x55000000), Offset(load.progress * w, 0f), Size(w - load.progress * w, h))
        drawLine(Color.White, Offset(px, 0f), Offset(px, h), 2f)
    }
}

// ==================================================================================== deck
@Composable
private fun DeckPanel(graph: AppGraph, d: Int, settings: DjDeckSettings, load: DeckLoad, live: State<List<DeckLive>>, frame: DjFrame,
                      syncMaster: Int, modifier: Modifier) {
    val dj = graph.dj
    var mode by rememberSaveable { mutableStateOf(PadMode.HOT_CUE) }
    var shift by remember { mutableStateOf(false) }
    val haptics = LocalHaptics.current
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(DjColors.metal).border(1.dp, Fx.Line, RoundedCornerShape(8.dp)).padding(4.dp)) {
        Overview(dj, d, load, live, frame, Modifier.fillMaxWidth().height(16.dp))
        Spacer(Modifier.height(3.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val leftW = 60.dp; val rightW = 44.dp
            val padH = 30.dp; val modeH = 16.dp
            val jog = min((maxWidth - leftW - rightW - 10.dp).value, (maxHeight - padH * 2 - modeH - 10.dp).value).coerceAtLeast(80f).dp
            Row(Modifier.fillMaxSize()) {
                // ---- left: loop, beat jump, shift, CUE, PLAY ----
                Column(Modifier.width(leftW).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        RoundKey("IN", DjColors.cue, 26.dp) { dj.loopIn(d); haptics.tick() }
                        RoundKey("OUT", DjColors.cue, 26.dp) { dj.loopOut(d); haptics.tick() }
                    }
                    Spacer(Modifier.height(4.dp))
                    val loopOn by remember(d) { derivedStateOf { live.value[d].loopActive } }
                    SmallKey(if (loopOn) "EXIT" else "4 BEAT", if (loopOn) DjColors.loop else DjColors.cue, Modifier.fillMaxWidth()) {
                        if (loopOn) dj.loopExit(d) else dj.autoLoop(d, 4.0)
                        haptics.tick()
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("BEAT JUMP", color = Fx.TextFaint, fontSize = 7.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        RoundKey("◀", Fx.TextDim, 24.dp) { dj.beatJump(d, if (shift) -1.0 else -4.0) }
                        RoundKey("▶", Fx.TextDim, 24.dp) { dj.beatJump(d, if (shift) 1.0 else 4.0) }
                    }
                    Spacer(Modifier.height(4.dp))
                    PressKey(onDown = { shift = true }, onUp = { shift = false }, modifier = Modifier.fillMaxWidth().height(20.dp)
                        .clip(RoundedCornerShape(4.dp)).background(if (shift) Fx.Text.copy(alpha = 0.85f) else Fx.Panel3)) {
                        Text("SHIFT", color = if (shift) Color.Black else Fx.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.weight(1f))
                    CueButton(dj, d, live, Modifier.testTag("dj_cue_$d"))
                    Spacer(Modifier.height(6.dp))
                    PlayButton(dj, d, live, Modifier.testTag("dj_play_$d"))
                }
                // ---- centre: jog + performance pads ----
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    JogWheel(dj, d, settings, load, live, frame, Modifier.size(jog).testTag("dj_jog_$d"))
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth().height(modeH), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        PadMode.entries.forEach { m ->
                            val on = m == mode
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(if (on) Fx.Panel3 else Color.Transparent)
                                .border(1.dp, if (on) Fx.Text.copy(alpha = 0.6f) else Fx.Line, RoundedCornerShape(3.dp)).clickable { mode = m },
                                contentAlignment = Alignment.Center) {
                                Text(m.label, color = if (on) Fx.Text else Fx.TextDim, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    for (row in 0..1) {
                        Row(Modifier.fillMaxWidth().height(padH).padding(vertical = 1.5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (col in 0..3) {
                                val i = row * 4 + col
                                PerformancePad(graph, d, i, mode, shift, live, Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                }
                // ---- right: tap, tempo fader, range ----
                Column(Modifier.width(rightW).fillMaxHeight().padding(start = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val synced by remember(d) { derivedStateOf { live.value[d].synced } }
                    val effPitch by remember(d) { derivedStateOf { live.value[d].effPitch } }
                    ToggleKey("SYNC", settings.sync, DjColors.play, Modifier.fillMaxWidth().testTag("dj_sync_$d")) { dj.setSync(d, !settings.sync); haptics.tick() }
                    Spacer(Modifier.height(3.dp))
                    ToggleKey("MASTER", syncMaster == d, Fx.Amber, Modifier.fillMaxWidth().testTag("dj_master_$d"), small = true) { dj.setSyncMaster(d) }
                    Spacer(Modifier.height(3.dp))
                    ToggleKey("KEY", settings.keyLock, Fx.Cyan, Modifier.fillMaxWidth().testTag("dj_key_$d"), small = true) { dj.setKeyLock(d, !settings.keyLock) }
                    Spacer(Modifier.height(3.dp))
                    // while following, the fader shows the tempo SYNC applies and does not move it
                    PitchFader(if (synced) settings.copy(pitch = effPitch.coerceIn(-settings.pitchRange, settings.pitchRange)) else settings,
                        locked = synced,
                        onChange = { if (!synced) dj.setPitch(d, it) }, onReset = { if (!synced) dj.resetPitch(d) },
                        modifier = Modifier.weight(1f).fillMaxWidth().testTag("dj_pitch_$d"))
                    Spacer(Modifier.height(4.dp))
                    SmallKey("±${(settings.pitchRange * 100).toInt()}%", Fx.TextDim, Modifier.fillMaxWidth()) { dj.cyclePitchRange(d) }
                }
            }
        }
    }
}

@Composable
private fun CueButton(dj: DjController, d: Int, live: State<List<DeckLive>>, modifier: Modifier) {
    val atCue by remember(d) { derivedStateOf { val l = live.value[d]; l.loaded && !l.playing && abs(l.position - l.cue) < 0.02 } }
    val haptics = LocalHaptics.current
    PressKey(onDown = { dj.cueDown(d); haptics.tick() }, onUp = { dj.cueUp(d) },
        modifier = modifier.size(46.dp).clip(CircleShape).background(DjColors.metal)
            .border(3.dp, if (atCue) DjColors.cue else DjColors.cue.copy(alpha = 0.35f), CircleShape)) {
        Text("CUE", color = Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PlayButton(dj: DjController, d: Int, live: State<List<DeckLive>>, modifier: Modifier) {
    val playing by remember(d) { derivedStateOf { live.value[d].playing } }
    val haptics = LocalHaptics.current
    PressKey(onDown = { dj.playPause(d); haptics.tick() },
        modifier = modifier.size(46.dp).clip(CircleShape).background(DjColors.metal)
            .border(3.dp, if (playing) DjColors.play else DjColors.play.copy(alpha = 0.35f), CircleShape)) {
        Text(if (playing) "❚❚" else "▶", color = Fx.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PerformancePad(graph: AppGraph, d: Int, i: Int, mode: PadMode, shift: Boolean, live: State<List<DeckLive>>, modifier: Modifier) {
    val dj = graph.dj
    val haptics = LocalHaptics.current
    val shiftNow by rememberUpdatedState(shift)
    val djState by dj.state.collectAsState()
    val drumState by graph.drums.state.collectAsState()
    val drumPoll = graph.drumPoll.collectAsState()
    val samplerPad = i + if (shift) 8 else 0
    val sfxLive by graph.sfx.live.collectAsState()
    val sfxBanks by graph.sfx.state.collectAsState()
    val sfxIdx = d * 8 + i  // deck A = SFX pads 1–8, deck B = 9–16: the 16 pads in view at once
    val perfId = if (mode == PadMode.PERF) dj.perfPad(d, samplerPad) else -1
    var pressedPerf by remember { mutableStateOf(-1) }
    val lit by remember(d, i, mode, samplerPad, perfId) {
        derivedStateOf {
            val l = live.value[d]
            when (mode) {
                PadMode.HOT_CUE -> l.hotCues[i] >= 0
                PadMode.LOOP -> l.loopActive && !l.rolling && l.loopOut > l.loopIn && dj.trackBpm(d).let { b ->
                    val bb = if (b > 0f) b else 120f  // the engine counts beats at 120 BPM while the tempo is unknown
                    abs((l.loopOut - l.loopIn) * bb / 60.0 - LOOP_PADS[i]) < 0.03 * LOOP_PADS[i] + 0.005
                }
                PadMode.ROLL -> if (i == 7) l.reverse else l.rolling
                PadMode.JUMP -> false
                PadMode.FX -> false
                PadMode.SAMPLER -> (drumPoll.value.levels.getOrNull(samplerPad) ?: 0f) > 0.02f
                PadMode.PERF -> l.perfActive(perfId) || (perfId in 17..20 && l.tail)
                PadMode.SFX -> false
            }
        }
    }
    val sfxPad = if (mode == PadMode.SFX) sfxBanks.banks.firstOrNull { it.id == sfxBanks.current }?.pads?.getOrNull(sfxIdx) else null
    val sfxItem = sfxPad?.sound?.let { graph.sounds.item(it) }
    val sfxOn = mode == PadMode.SFX && sfxLive.getOrNull(sfxIdx)?.let { it.playing || it.waiting } == true
    val fxId = if (mode == PadMode.FX) dj.quickFxId(d, i) else ""
    val fxOn = mode == PadMode.FX && dj.quickFxActive(d, fxId) && djState.fx.isNotEmpty()
    var fxMenu by remember { mutableStateOf(false) }
    val kitPad = drumState.working?.pads?.getOrNull(samplerPad)
    val base = when (mode) {
        PadMode.HOT_CUE -> DjColors.pads[i]
        PadMode.LOOP -> DjColors.loop
        PadMode.ROLL -> if (i == 7) Fx.Red else DjColors.pads[2]
        PadMode.JUMP -> Fx.Violet
        PadMode.FX -> DjColors.pads[5]
        PadMode.SAMPLER -> if (kitPad == null) Fx.TextFaint else DjColors.pads[(samplerPad + 3) % 8]
        PadMode.PERF -> perfColor(DjPerf.def(perfId)?.family)
        PadMode.SFX -> if (sfxItem == null) Fx.TextFaint else sfxColor(sfxItem.sfx?.let { graph.sounds.item(sfxPad?.sound)?.tags?.lastOrNull() } ?: "user")
    }
    val label = when (mode) {
        PadMode.HOT_CUE -> "${'A' + i}"
        PadMode.LOOP -> LOOP_PADS[i].let { if (it < 1) "1/${(1 / it).toInt()}" else it.toInt().toString() }
        PadMode.ROLL -> if (i == 7) "REV" else ROLL_PADS[i].let { if (it < 1) "1/${(1 / it).toInt()}" else it.toInt().toString() }
        PadMode.JUMP -> JUMP_PADS[i].let { (if (it < 0) "◀" else "▶") + abs(it).toInt() }
        PadMode.FX -> dj.quickFxLabel(fxId)
        PadMode.SAMPLER -> kitPad?.let { graph.drums.displayName(it).take(7).uppercase() } ?: "—"
        PadMode.PERF -> DjPerf.def(perfId)?.short ?: "—"
        PadMode.SFX -> sfxItem?.name?.uppercase()?.take(9) ?: "—"
    }
    val on = lit || fxOn || sfxOn
    PressKey(
        onDown = {
            haptics.tick()
            when (mode) {
                PadMode.HOT_CUE -> if (shiftNow) dj.deleteHotCue(d, i) else dj.hotCue(d, i)
                PadMode.LOOP -> if (dj.fresh(d).loopActive && lit) dj.loopExit(d) else dj.autoLoop(d, LOOP_PADS[i])
                PadMode.ROLL -> if (i == 7) dj.reverse(d, true) else dj.rollStart(d, ROLL_PADS[i])
                PadMode.JUMP -> dj.beatJump(d, JUMP_PADS[i])
                PadMode.FX -> if (shiftNow) fxMenu = true else dj.quickFx(d, fxId)  // SHIFT + pad: choose the effect
                PadMode.SAMPLER -> if (kitPad != null) graph.drums.trigger(samplerPad, 1f)
                PadMode.PERF -> { pressedPerf = perfId; dj.perfDown(d, perfId) }
                PadMode.SFX -> if (shiftNow) graph.sfx.stopAll() else graph.sfx.trigger(sfxIdx)  // SHIFT + SFX pad = STOP ALL
            }
        },
        onUp = {  // momentary modes end on release (always, even if the finger slid off)
            when (mode) {
                PadMode.ROLL -> if (i == 7) dj.reverse(d, false) else dj.rollEnd(d)
                PadMode.SAMPLER -> if (kitPad != null) graph.drums.release(samplerPad)
                PadMode.PERF -> if (pressedPerf >= 0) { dj.perfUp(d, pressedPerf); pressedPerf = -1 }
                PadMode.SFX -> graph.sfx.release(sfxIdx)
                else -> {}
            }
        },
        modifier = modifier.clip(RoundedCornerShape(5.dp))
            .background(Brush.verticalGradient(if (on) listOf(base, base.copy(alpha = 0.75f)) else listOf(base.copy(alpha = 0.22f), base.copy(alpha = 0.12f))))
            .border(1.dp, base.copy(alpha = if (on) 1f else 0.45f), RoundedCornerShape(5.dp))
            .testTag("dj_pad_${d}_$i"),
    ) {
        Text(label, color = if (on) Color.Black else base.copy(alpha = 0.9f), fontSize = if (mode == PadMode.SAMPLER || mode == PadMode.FX || mode == PadMode.PERF || mode == PadMode.SFX) 7.5.sp else 10.sp,
            fontWeight = FontWeight.Bold, maxLines = 1)
        if (mode == PadMode.FX) {
            androidx.compose.material3.DropdownMenu(fxMenu, onDismissRequest = { fxMenu = false }, modifier = Modifier.testTag("dj_fx_menu_${d}_$i")) {
                Text("FX PAD ${i + 1} · DECK ${if (d == 0) "A" else "B"}", color = Fx.TextDim, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                androidx.compose.material3.DropdownMenuItem({ Text("Restaurar os 8 padrões deste deck") }, onClick = { fxMenu = false; dj.resetQuickFx(d) })
                dj.fxCatalog?.ordered.orEmpty().forEach { def ->
                    androidx.compose.material3.DropdownMenuItem({ Text(def.name + if (def.id == fxId) "  ✓" else "") },
                        onClick = { fxMenu = false; dj.setQuickFx(d, i, def.id) })
                }
            }
        }
    }
}

/**
 * Jog wheel. Platter (inner 78 %): touch = scratch (the track follows the finger; paused it is a
 * precise scrub). Rim: pitch bend while playing. One turn = 1.8 s of audio (a 33⅓ rpm record).
 */
@Composable
private fun JogWheel(dj: DjController, d: Int, settings: DjDeckSettings, load: DeckLoad, live: State<List<DeckLive>>, frame: DjFrame, modifier: Modifier) {
    val color = DjColors.deck[d]
    var touching by remember { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().pointerInput(d) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val c = Offset(size.width / 2f, size.height / 2f)
                val r = min(size.width, size.height) / 2f
                val dist = (down.position - c).getDistance()
                if (dist > r * 1.05f) return@awaitEachGesture
                val platter = dist < r * 0.78f
                down.consume()
                if (platter) { dj.jogTouch(d, true); touching = true }
                var last = atan2(down.position.y - c.y, down.position.x - c.x)
                try {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        if ((ch.position - c).getDistance() < r * 0.12f) continue  // angle is unstable at the centre
                        val a = atan2(ch.position.y - c.y, ch.position.x - c.x)
                        var da = a - last
                        if (da > PI) da -= (2 * PI).toFloat() else if (da < -PI) da += (2 * PI).toFloat()
                        last = a
                        if (da != 0f) dj.jogMove(d, da / (2 * PI))
                    }
                } finally {
                    if (platter) { dj.jogTouch(d, false); touching = false }
                }
            }
        }) {
            frame.tick.longValue
            val l = live.value[d]
            val r = size.minDimension / 2f
            // rim
            drawCircle(Brush.radialGradient(listOf(Color(0xFF2A2E38), Color(0xFF14161C)), center, r), r)
            for (k in 0 until 48) {
                val a = k / 48f * 2 * PI
                val p1 = Offset(center.x + (r * 0.86f) * cos(a).toFloat(), center.y + (r * 0.86f) * sin(a).toFloat())
                val p2 = Offset(center.x + (r * 0.96f) * cos(a).toFloat(), center.y + (r * 0.96f) * sin(a).toFloat())
                drawLine(Color(0xFF3A3F4C), p1, p2, 2f)
            }
            // platter
            val pr = r * 0.78f
            drawCircle(Brush.radialGradient(listOf(Color(0xFF1C1F27), Color(0xFF0C0D11)), center, pr), pr)
            drawCircle(if (touching) color else color.copy(alpha = if (l.playing) 0.8f else 0.3f), pr, center, style = Stroke(if (touching) 4f else 2.5f))
            // rotating marker (follows the record position)
            val turns = frame.pos[d] / DjController.FRAMES_PER_REV_S
            rotate(((turns % 1.0) * 360.0).toFloat(), center) {
                drawLine(Color.White, Offset(center.x, center.y - pr * 0.98f), Offset(center.x, center.y - pr * 0.62f), 5f, cap = StrokeCap.Round)
            }
            // progress ring of the centre display
            val dr = r * 0.5f
            drawCircle(Color(0xFF07080B), dr, center)
            val len = max(load.durationS, l.length)
            if (len > 0) drawArc(color.copy(alpha = 0.8f), -90f, (360f * (frame.pos[d] / len).toFloat()).coerceIn(0f, 360f), false,
                Offset(center.x - dr, center.y - dr), Size(dr * 2, dr * 2), style = Stroke(3f))
        }
        JogDisplay(dj, d, settings, load, live, frame)
    }
}

@Composable
private fun JogDisplay(dj: DjController, d: Int, settings: DjDeckSettings, load: DeckLoad, live: State<List<DeckLive>>, frame: DjFrame) {
    val tenths by remember(d) { derivedStateOf { frame.tick.longValue; (frame.pos[d] * 10).toLong() } }
    val len = max(load.durationS, live.value[d].length)
    val (bt, tag) = bpmText(dj, d, load)
    val synced by remember(d) { derivedStateOf { live.value[d].synced } }
    val pitch = if (synced) live.value[d].effPitch else settings.pitch
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (tag.isNotEmpty() && tag != "ANALISANDO") Text(tag, color = Fx.Amber, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(bt, color = Fx.Text, fontFamily = Fx.Mono, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Text((if (synced) "SYNC " else "") + "%+.1f%% ±%d".format(pitch * 100, (settings.pitchRange * 100).toInt()),
            color = if (synced) DjColors.play else Fx.TextDim, fontSize = 8.sp)
        Text(tenthsText(tenths / 10.0), color = Fx.Text, fontFamily = Fx.Mono, fontSize = 10.sp)
        Text("-" + tenthsText(max(0.0, len - tenths / 10.0)), color = DjColors.deck[d], fontFamily = Fx.Mono, fontSize = 10.sp)
    }
}

private fun tenthsText(s: Double): String {
    val t = (s * 10).toLong().coerceAtLeast(0)
    return "%02d:%02d.%d".format(t / 600, (t / 10) % 60, t % 10)
}

/** Tempo fader (Pioneer convention: down = faster). Relative drag, centre detent, double tap = 0. */
@Composable
private fun PitchFader(settings: DjDeckSettings, onChange: (Float) -> Unit, onReset: () -> Unit, modifier: Modifier, locked: Boolean = false) {
    val cur by rememberUpdatedState(settings)
    val change by rememberUpdatedState(onChange)
    var acc by remember { mutableFloatStateOf(0f) }
    // systemGestureExclusion: deck B's fader sits on the screen edge, where a drag would be "back".
    Canvas(modifier.systemGestureExclusion().pointerInput(Unit) {
        detectDragGestures(onDragStart = { acc = cur.pitch }) { ch, drag ->
            ch.consume()
            val range = cur.pitchRange
            acc = (acc + drag.y / (size.height * 0.9f) * 2 * range).coerceIn(-range, range)
            change(if (abs(acc) < range * 0.015f) 0f else acc)  // detent
        }
    }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }) }) {
        val w = size.width; val h = size.height
        val top = 10f; val bottom = h - 10f
        drawRoundRect(Color(0xFF07080B), Offset(w / 2 - 4f, top), Size(8f, bottom - top), androidx.compose.ui.geometry.CornerRadius(4f))
        for (k in 0..8) { val y = top + (bottom - top) * k / 8f; drawLine(Fx.Line, Offset(w * 0.12f, y), Offset(w * 0.3f, y), 1.5f); drawLine(Fx.Line, Offset(w * 0.7f, y), Offset(w * 0.88f, y), 1.5f) }
        drawLine(DjColors.play.copy(alpha = 0.6f), Offset(w * 0.05f, (top + bottom) / 2), Offset(w * 0.95f, (top + bottom) / 2), 2f)
        val v = (cur.pitch / cur.pitchRange).coerceIn(-1f, 1f)
        val y = (top + bottom) / 2 + v * (bottom - top) / 2
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFDADDE5), Color(0xFF8A8F9C)), startY = y - 12f, endY = y + 12f),
            Offset(w * 0.1f, y - 12f), Size(w * 0.8f, 24f), androidx.compose.ui.geometry.CornerRadius(4f))
        drawLine(if (cur.pitch == 0f) DjColors.play else Color.Black, Offset(w * 0.1f, y), Offset(w * 0.9f, y), 2f)
        if (locked) drawRect(DjColors.play.copy(alpha = 0.18f), size = size)  // following the master: tempo set by SYNC
    }
}

// ==================================================================================== mixer
@Composable
private fun MixerPanel(dj: DjController, decks: List<DjDeckSettings>, crossfader: Float, curve: Int, masterDb: Float, samplerDb: Float,
                       live: State<List<DeckLive>>, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF101318)).border(1.dp, Fx.Line, RoundedCornerShape(8.dp)).padding(4.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            ChannelStrip(dj, 0, decks[0], live, Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(48.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                DjKnob("MASTER", (masterDb + 24f) / 30f, bipolar = false, color = Fx.Text, onChange = { dj.setMasterDb(it * 30f - 24f) },
                    onReset = { dj.setMasterDb(0f) }, size = 30.dp)
                Text("%+.0f dB".format(masterDb), color = Fx.TextDim, fontSize = 7.sp)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Meter({ live.value[0].masterPeak }, Modifier.width(6.dp).fillMaxHeight())
                    Meter({ live.value[0].masterPeak }, Modifier.width(6.dp).fillMaxHeight())
                }
                Spacer(Modifier.height(4.dp))
                val curveName = listOf("SUAVE", "LINEAR", "CORTE")[curve.coerceIn(0, 2)]
                DjKnob("SAMPLER", (samplerDb + 40f) / 46f, bipolar = false, color = DjColors.pads[3], onChange = { dj.setSamplerGain(it * 46f - 40f) },
                    onReset = { dj.setSamplerGain(0f) }, size = 24.dp)
                Spacer(Modifier.height(2.dp))
                Text("CURVA", color = Fx.TextFaint, fontSize = 7.sp)
                SmallKey(curveName, Fx.TextDim, Modifier.fillMaxWidth()) { dj.setCurve((curve + 1) % 3) }
            }
            ChannelStrip(dj, 1, decks[1], live, Modifier.weight(1f).fillMaxHeight())
        }
        Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (d in 0..1) AssignSwitch(decks[d].assign(d)) { dj.setXfAssign(d, it) }
        }
        Crossfader(crossfader, onChange = dj::setCrossfader, Modifier.fillMaxWidth().height(34.dp).padding(top = 2.dp).testTag("dj_xfader"))
    }
}

@Composable
private fun ChannelStrip(dj: DjController, d: Int, k: DjDeckSettings, live: State<List<DeckLive>>, modifier: Modifier) {
    Row(modifier.padding(horizontal = 2.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            DjKnob("TRIM", (k.trimDb + 24f) / 36f, bipolar = false, color = Fx.TextDim, onChange = { dj.setTrim(d, it * 36f - 24f) }, onReset = { dj.setTrim(d, 0f) })
            DjKnob("HI", (k.eqHigh + 1f) / 2f, bipolar = true, color = Fx.Text, onChange = { dj.setEq(d, 2, it * 2f - 1f) }, onReset = { dj.setEq(d, 2, 0f) })
            DjKnob("MID", (k.eqMid + 1f) / 2f, bipolar = true, color = Fx.Text, onChange = { dj.setEq(d, 1, it * 2f - 1f) }, onReset = { dj.setEq(d, 1, 0f) })
            DjKnob("LOW", (k.eqLow + 1f) / 2f, bipolar = true, color = Fx.Text, onChange = { dj.setEq(d, 0, it * 2f - 1f) }, onReset = { dj.setEq(d, 0, 0f) })
            DjKnob("FILTER", (k.filter + 1f) / 2f, bipolar = true, color = DjColors.deck[d], onChange = { dj.setFilter(d, it * 2f - 1f) }, onReset = { dj.setFilter(d, 0f) })
            ToggleKey("🎧 CUE", k.pfl, DjColors.deck[d], Modifier.fillMaxWidth().testTag("dj_pfl_$d"), small = true) { dj.togglePfl(d) }
        }
        Meter({ live.value[d].peak }, Modifier.width(5.dp).fillMaxHeight().padding(vertical = 4.dp))
        Spacer(Modifier.width(2.dp))
        ChannelFader(k.fader, onChange = { dj.setFader(d, it) }, color = DjColors.deck[d], modifier = Modifier.width(26.dp).fillMaxHeight().testTag("dj_fader_$d"))
    }
}

/** Compact rotary control: vertical drag (full range over ~150 dp), double tap resets. [value] 0..1. */
@Composable
internal fun DjKnob(label: String, value: Float, bipolar: Boolean, color: Color, onChange: (Float) -> Unit, onReset: () -> Unit, size: Dp = 26.dp) {
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    var acc by remember { mutableFloatStateOf(0f) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Fx.TextFaint, fontSize = 7.sp, maxLines = 1)
        Canvas(Modifier.size(size).pointerInput(Unit) {
            detectDragGestures(onDragStart = { acc = cur }) { ch, drag ->
                ch.consume()
                acc = (acc - drag.y / (150.dp.toPx())).coerceIn(0f, 1f)
                change(if (bipolar && abs(acc - 0.5f) < 0.02f) 0.5f else acc)  // centre detent
            }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }) }.testTag("dj_knob_$label")) {
            val s = this.size.minDimension
            val stroke = s * 0.11f
            val tl = Offset(stroke, stroke); val sz = Size(s - 2 * stroke, s - 2 * stroke)
            drawArc(Fx.Line, 135f, 270f, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
            val v = value.coerceIn(0f, 1f)
            if (bipolar) {
                val start = 270f; val sweep = (v - 0.5f) * 270f
                val c = if (v < 0.02f) Fx.Red else color
                drawArc(c, start, sweep, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
            } else drawArc(color, 135f, 270f * v, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
            val r = s / 2f - stroke * 1.9f
            drawCircle(Color(0xFF22262F), r, center)
            val ang = Math.toRadians(135.0 + 270.0 * v)
            drawLine(Color.White, center + Offset((r * 0.25f) * cos(ang).toFloat(), (r * 0.25f) * sin(ang).toFloat()),
                center + Offset((r * 0.95f) * cos(ang).toFloat(), (r * 0.95f) * sin(ang).toFloat()), stroke * 0.6f, cap = StrokeCap.Round)
        }
    }
}

/** Channel fader (0..1), relative drag so touching it never jumps the level. */
@Composable
internal fun ChannelFader(value: Float, onChange: (Float) -> Unit, color: Color, modifier: Modifier) {
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    var acc by remember { mutableFloatStateOf(0f) }
    Canvas(modifier.pointerInput(Unit) {
        detectDragGestures(onDragStart = { acc = cur }) { ch, drag ->
            ch.consume()
            acc = (acc - drag.y / (size.height - 24f)).coerceIn(0f, 1f)
            change(acc)
        }
    }) {
        val w = size.width; val h = size.height
        val top = 12f; val bottom = h - 12f
        drawRoundRect(Color(0xFF05060A), Offset(w / 2 - 3f, top), Size(6f, bottom - top), androidx.compose.ui.geometry.CornerRadius(3f))
        for (k in 0..10) { val y = bottom - (bottom - top) * k / 10f; drawLine(Fx.Line, Offset(0f, y), Offset(w * 0.25f, y), 1f) }
        val y = bottom - (bottom - top) * value.coerceIn(0f, 1f)
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFE2E4EA), Color(0xFF8F94A0)), startY = y - 11f, endY = y + 11f),
            Offset(w * 0.08f, y - 11f), Size(w * 0.84f, 22f), androidx.compose.ui.geometry.CornerRadius(3f))
        drawLine(color, Offset(w * 0.08f, y), Offset(w * 0.92f, y), 2.5f)
    }
}

@Composable
private fun Crossfader(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    var acc by remember { mutableFloatStateOf(0f) }
    Canvas(modifier.pointerInput(Unit) {
        detectDragGestures(onDragStart = { acc = cur }) { ch, drag ->
            ch.consume()
            acc = (acc + drag.x / ((size.width - 40f) / 2f)).coerceIn(-1f, 1f)
            change(if (abs(acc) < 0.02f) 0f else acc)
        }
    }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(0f) }) }) {
        val w = size.width; val h = size.height; val cy = h / 2
        val left = 20f; val right = w - 20f
        drawRoundRect(Color(0xFF05060A), Offset(left, cy - 3f), Size(right - left, 6f), androidx.compose.ui.geometry.CornerRadius(3f))
        drawLine(Fx.Line, Offset((left + right) / 2, cy - h * 0.4f), Offset((left + right) / 2, cy + h * 0.4f), 1.5f)
        val x = (left + right) / 2 + value.coerceIn(-1f, 1f) * (right - left) / 2
        drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF8F94A0), Color(0xFFE2E4EA), Color(0xFF8F94A0)), startX = x - 14f, endX = x + 14f),
            Offset(x - 14f, cy - h * 0.38f), Size(28f, h * 0.76f), androidx.compose.ui.geometry.CornerRadius(3f))
        drawLine(Color.Black, Offset(x, cy - h * 0.3f), Offset(x, cy + h * 0.3f), 2f)
        drawText("A", Offset(4f, cy + 6f), DjColors.deck[0]); drawText("B", Offset(w - 14f, cy + 6f), DjColors.deck[1])
    }
}

private fun DrawScope.drawText(t: String, at: Offset, c: Color) = drawIntoCanvas {
    it.nativeCanvas.drawText(t, at.x, at.y, android.graphics.Paint().apply { color = c.toArgb(); textSize = 26f; isFakeBoldText = true; isAntiAlias = true })
}

@Composable
private fun AssignSwitch(value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(4.dp)).border(1.dp, Fx.Line, RoundedCornerShape(4.dp))) {
        listOf("A", "THRU", "B").forEachIndexed { i, s ->
            Box(Modifier.background(if (i == value) Fx.Panel3 else Color.Transparent).clickable { onChange(i) }.padding(horizontal = 5.dp, vertical = 2.dp)) {
                Text(s, color = if (i == value) Fx.Text else Fx.TextFaint, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Vertical segmented meter, linear peak → dB (-48..+3). Reads [peak] in the draw phase only. */
@Composable
private fun Meter(peak: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val p = peak()
        val db = if (p > 1e-5f) 20f * log10(p) else -96f
        val v = ((db + 48f) / 51f).coerceIn(0f, 1f)
        val segs = 16
        val gap = 2f
        val sh = (size.height - gap * (segs - 1)) / segs
        for (k in 0 until segs) {
            val on = (k + 1) / segs.toFloat() <= v + 1e-3f
            val c = when { k >= segs - 2 -> Fx.Red; k >= segs - 5 -> Fx.Amber; else -> DjColors.play }
            val y = size.height - (k + 1) * sh - k * gap
            drawRect(if (on) c else c.copy(alpha = 0.12f), Offset(0f, y), Size(size.width, sh))
        }
    }
}

// ==================================================================================== small keys
@Composable
internal fun SmallKey(text: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(20.dp).clip(RoundedCornerShape(4.dp)).background(Fx.Panel3).border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
        .clickable(onClick = onClick).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun ToggleKey(text: String, on: Boolean, color: Color, modifier: Modifier = Modifier, small: Boolean = false, onClick: () -> Unit) {
    Box(modifier.height(if (small) 16.dp else 20.dp).clip(RoundedCornerShape(4.dp)).background(if (on) color else Fx.Panel3)
        .border(1.dp, color.copy(alpha = if (on) 1f else 0.45f), RoundedCornerShape(4.dp))
        .clickable(onClick = onClick).padding(horizontal = if (small) 1.dp else 5.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (on) Color.Black else color, fontSize = if (small) 6.5.sp else 9.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            softWrap = false)
    }
}

@Composable
private fun RoundKey(text: String, color: Color, size: Dp, fontSize: TextUnit = 8.sp, onDown: () -> Unit) {
    PressKey(onDown = onDown, modifier = Modifier.size(size).clip(CircleShape).background(Fx.Panel3).border(1.5.dp, color.copy(alpha = 0.7f), CircleShape)) {
        Text(text, color = color, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Acts on touch-down (no tap delay: DJ timing), with a guaranteed release callback. */
@Composable
internal fun PressKey(onDown: () -> Unit, onUp: () -> Unit = {}, modifier: Modifier, content: @Composable () -> Unit) {
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    Box(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown()
            d.consume()
            down()
            try { waitForUpOrCancellation() } finally { up() }
        }
    }, contentAlignment = Alignment.Center) { content() }
}
