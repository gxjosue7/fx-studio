package com.fxstudio.app.state

import com.fxstudio.app.audio.TrackDecoder
import com.fxstudio.app.audio.TrackSink
import com.fxstudio.app.audio.WaveformBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext

/** Access to the user's files through the Storage Access Framework (fake in JVM tests). */
interface DjLibrarySource {
    /** Keeps read access across reboots (persistable URI permission). */
    fun takePermission(uri: String, tree: Boolean): Boolean = true
    fun releasePermission(uri: String) {}
    /** Metadata of one audio document; null if it cannot be read. */
    suspend fun describe(uri: String, folder: String?): DjTrackEntry?
    /** Audio documents under a folder (tree URI), recursively. */
    suspend fun listTree(tree: String, limit: Int): List<String> = emptyList()
}

/**
 * State and actions of the DJ Mode: library, the two decks (loading, transport, marks), mixer,
 * crossfader and audio focus. Every engine call is thread-safe (atomics and timestamped events on the
 * native side), so actions may come from the UI thread and loads run on IO.
 */
class DjController(
    private val bridge: DjBridge,
    initial: DjState,
    private val persist: (DjState) -> Unit,
    private val decoder: TrackDecoder,
    private val library: DjLibrarySource,
    private val cache: DjCache,
    private val scope: CoroutineScope,
    private val io: CoroutineContext = Dispatchers.IO,
    /** Asks for audio focus (pauses Spotify). False: another app holds the audio (a call). */
    private val requestFocus: () -> Boolean = { true },
    /** True while the audio engine runs with the DJ source. */
    private val engineRunning: () -> Boolean = { true },
    /** Starts the audio engine with the DJ source (foreground service). */
    private val startEngine: () -> Unit = {},
    private val nanoClock: () -> Long = System::nanoTime,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Effects for the FX section (null: FX unavailable, e.g. native library missing). */
    val fxCatalog: DjFxCatalog? = null,
    /** Sets a DrumEngine global by id (sampler quantize / drum machine sync). */
    private val setDrumGlobal: (String, Float) -> Unit = { _, _ -> },
    /** Output latency of the stream in seconds (the playhead is drawn where the audio is HEARD). */
    private val outputLatencyS: () -> Double = { 0.0 },
    /** Output devices for the headphone cue (USB 4 channels). */
    private val outputs: DjOutputs = object : DjOutputs {},
    /** True when the current output route is Bluetooth (SPLIT warning). */
    private val onBluetooth: () -> Boolean = { false },
) {
    private val lock = Any()
    private val _state = MutableStateFlow(normalize(initial))
    val state: StateFlow<DjState> = _state.asStateFlow()
    private val _loads = MutableStateFlow(List(DECKS) { DeckLoad() })
    val loads: StateFlow<List<DeckLoad>> = _loads.asStateFlow()
    private val _live = MutableStateFlow(List(DECKS) { DeckLive() })
    val live: StateFlow<List<DeckLive>> = _live.asStateFlow()
    private val _import = MutableStateFlow<DjImport?>(null)
    val import: StateFlow<DjImport?> = _import.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    /** Short notice for the UI (snackbar); cleared with [consumeMessage]. */
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _ducked = MutableStateFlow(false)
    val ducked: StateFlow<Boolean> = _ducked.asStateFlow()

    private val loadJobs = arrayOfNulls<Job>(DECKS)
    private val loadGen = LongArray(DECKS)
    private val counted = BooleanArray(DECKS)
    private val deferredPlay = LongArray(DECKS)  // nanoTime of a PLAY pressed while the engine was starting
    private class Dirty(val trackId: String, val atNs: Long)
    private val dirty = arrayOfNulls<Dirty>(DECKS)
    private var resumeAfterFocus = emptySet<Int>()
    private val taps = Array(DECKS) { TapTempo(clock) }
    private val importMutex = Mutex()
    private val buf = DoubleArray(DeckLive.SIZE)
    private val fxTempoPushed = FloatArray(6)
    private var restored = false

    init {
        cache.clearParts()
        pushAll()
    }

    // ================================================================ state
    private fun normalize(s: DjState): DjState {
        val decks = (s.decks + List(DECKS) { DjDeckSettings() }).take(DECKS)
        val loaded = (s.loaded + List(DECKS) { null }).take(DECKS)
        val marks = s.marks.mapValues { (_, m) -> m.copy(hotCues = (m.hotCues + List(HOT_CUES) { -1.0 }).take(HOT_CUES)) }
        // effects are never restored switched on (a brake or a kill must not greet the next session)
        val fx = (s.fx + List(6) { DjFxSlot() }).take(6).map { it.copy(enabled = false) }
        val valid = s.collections.map { it.id }.toHashSet() + s.folders
        val library = if (s.library.none { it.collection != null && it.collection != "" && it.collection !in valid }) s.library
            else s.library.map { e -> if (e.collection != null && e.collection != "" && e.collection !in valid) e.copy(collection = null) else e }
        val quick = if (s.quickFxVersion >= 1) s.quickFx
            else s.quickFx.map { l -> l.mapIndexed { i, id -> if (i == 7 && id == "tape_stop") DjFx.REV else id } }
        return s.copy(library = library, decks = decks, loaded = loaded, marks = marks, crossfaderCurve = s.crossfaderCurve.coerceIn(0, 2), fx = fx,
            syncMaster = s.syncMaster.coerceIn(0, 1), quickFx = quick, quickFxVersion = 1)
    }

    private fun edit(f: (DjState) -> DjState) {
        val n: DjState
        synchronized(lock) {
            val old = _state.value
            n = f(old)
            if (n == old) return
            _state.value = n
        }
        persist(n)
    }

    fun entry(id: String?): DjTrackEntry? = id?.let { i -> _state.value.library.firstOrNull { it.id == i } }

    fun consumeMessage() { _message.value = null }
    fun showMessage(text: String) { _message.value = text }
    private fun notice(text: String) { _message.value = text }

    // ================================================================ engine sync
    /** Sends every mixer value (process start; the native values live as long as the process). */
    fun pushAll() {
        val s = _state.value
        for (d in 0 until DECKS) pushDeck(d, s.decks[d])
        bridge.setGlobal(DjParam.G_CROSSFADER, s.crossfader)
        bridge.setGlobal(DjParam.G_CURVE, s.crossfaderCurve.toFloat())
        pushMaster()
        bridge.setGlobal(DjParam.G_QUANTIZE, if (s.quantize) 1f else 0f)
        bridge.setGlobal(DjParam.G_SYNC_MASTER, s.syncMaster.toFloat())
        for (d in 0 until DECKS) pushGrid(d)
        for (t in 0..DjFx.MASTER) for (sl in 0 until DjFx.SLOTS) pushFxSlot(t, sl)
        bridge.setSamplerGain(s.sampler.gainDb)
        setDrumGlobal("pad_quantize", s.sampler.quantize.toFloat())
        setDrumGlobal("sync_deck", if (s.sampler.syncMachine) 1f else 0f)
        bridge.setGlobal(DjParam.G_CUE_MIX, s.cue.mix)
        bridge.setGlobal(DjParam.G_CUE_LEVEL, s.cue.levelDb)
        applyCueRoute(s.cue.mode, announce = false)
    }

    /** Beat grid of the track on a deck (BPM 0 = no grid: quantize and sync are off for it). */
    private fun pushGrid(d: Int) {
        val e = entry(_loads.value.getOrNull(d)?.trackId)
        bridge.setParam(d, DjParam.BPM, if (e != null && e.bpm > 0f) e.bpm else 0f)
        bridge.setParam(d, DjParam.FIRST_BEAT, (e?.firstBeat ?: 0.0).toFloat())
    }

    private fun pushDeck(d: Int, k: DjDeckSettings) {
        bridge.setParam(d, DjParam.PITCH, k.pitch)
        bridge.setParam(d, DjParam.TRIM, k.trimDb)
        bridge.setParam(d, DjParam.EQ_LOW, k.eqLow)
        bridge.setParam(d, DjParam.EQ_MID, k.eqMid)
        bridge.setParam(d, DjParam.EQ_HIGH, k.eqHigh)
        bridge.setParam(d, DjParam.FILTER, k.filter)
        bridge.setParam(d, DjParam.FADER, k.fader)
        bridge.setParam(d, DjParam.XF_ASSIGN, k.assign(d).toFloat())
        bridge.setParam(d, DjParam.SYNC, if (k.sync) 1f else 0f)
        bridge.setParam(d, DjParam.KEY_LOCK, if (k.keyLock) 1f else 0f)
        bridge.setParam(d, DjParam.PFL, if (k.pfl) 1f else 0f)
    }

    private fun pushMaster() = bridge.setGlobal(DjParam.G_MASTER, _state.value.masterDb + if (_ducked.value) DUCK_DB else 0f)

    // ================================================================ mixer
    private fun deck(d: Int, f: (DjDeckSettings) -> DjDeckSettings) {
        if (d !in 0 until DECKS) return
        var changed: DjDeckSettings? = null
        edit { s ->
            val n = f(s.decks[d])
            changed = n
            s.copy(decks = s.decks.toMutableList().also { it[d] = n })
        }
        changed?.let { pushDeck(d, it) }
    }

    fun setPitch(d: Int, v: Float) = deck(d) { it.copy(pitch = v.coerceIn(-it.pitchRange, it.pitchRange)) }
    fun resetPitch(d: Int) = deck(d) { it.copy(pitch = 0f) }
    /** Fader range ±8 %, ±16 % or ±50 % (the pitch is clamped to the new range). */
    fun setPitchRange(d: Int, r: Float) = deck(d) { it.copy(pitchRange = r, pitch = it.pitch.coerceIn(-r, r)) }
    fun cyclePitchRange(d: Int) = _state.value.decks.getOrNull(d)?.let { k ->
        val i = PITCH_RANGES.indexOfFirst { kotlin.math.abs(it - k.pitchRange) < 1e-4f }
        setPitchRange(d, PITCH_RANGES[(i + 1).mod(PITCH_RANGES.size)])
    }
    fun setTrim(d: Int, db: Float) = deck(d) { it.copy(trimDb = db.coerceIn(-24f, 12f)) }
    /** band: 0 low, 1 mid, 2 high; -1 = kill … 0 flat … +1 = +6 dB. */
    fun setEq(d: Int, band: Int, v: Float) = deck(d) {
        val x = v.coerceIn(-1f, 1f)
        when (band) { 0 -> it.copy(eqLow = x); 1 -> it.copy(eqMid = x); else -> it.copy(eqHigh = x) }
    }
    fun setFilter(d: Int, v: Float) = deck(d) { it.copy(filter = v.coerceIn(-1f, 1f)) }
    fun setFader(d: Int, v: Float) = deck(d) { it.copy(fader = v.coerceIn(0f, 1f)) }
    fun setXfAssign(d: Int, a: Int) = deck(d) { it.copy(xfAssign = a.coerceIn(0, 2)) }
    fun setKeyLock(d: Int, on: Boolean) = deck(d) { it.copy(keyLock = on) }

    // ================================================================ headphone cue
    /** Deck in the headphones (pre-fader listen). Several decks may be cued at once. */
    fun setPfl(d: Int, on: Boolean) = deck(d) { it.copy(pfl = on) }
    fun togglePfl(d: Int) { if (d in 0 until DECKS) setPfl(d, !_state.value.decks[d].pfl) }
    fun setCueMix(v: Float) {
        val x = v.coerceIn(0f, 1f)
        edit { it.copy(cue = it.cue.copy(mix = x)) }
        bridge.setGlobal(DjParam.G_CUE_MIX, x)
    }
    fun setCueLevel(db: Float) {
        val x = db.coerceIn(-40f, 6f)
        edit { it.copy(cue = it.cue.copy(levelDb = x)) }
        bridge.setGlobal(DjParam.G_CUE_LEVEL, x)
    }
    /** Routing of the cue; MULTI without a 4-channel USB device falls back to OFF (with a notice). */
    fun setCueMode(mode: Int) {
        val plan = applyCueRoute(mode.coerceIn(DjCueRouting.OFF, DjCueRouting.MULTI), announce = true)
        edit { it.copy(cue = it.cue.copy(mode = plan.layout)) }
    }
    /** Re-plans the route (USB device attached / removed). */
    fun onOutputDevicesChanged() {
        val mode = _state.value.cue.mode
        if (mode == DjCueRouting.OFF) return
        val plan = applyCueRoute(mode, announce = true)
        if (plan.layout != mode) edit { it.copy(cue = it.cue.copy(mode = plan.layout)) }
    }
    private fun applyCueRoute(mode: Int, announce: Boolean): DjCueRouting.Plan {
        val plan = DjCueRouting.plan(mode, if (mode == DjCueRouting.MULTI) outputs.devices() else emptyList(), onBluetooth())
        bridge.setGlobal(DjParam.G_CUE_MODE, plan.layout.toFloat())
        outputs.apply(plan.deviceId, plan.channels)
        if (announce) plan.note?.let { notice(it) }
        return plan
    }

    fun setCrossfader(v: Float) {
        val x = v.coerceIn(-1f, 1f)
        edit { it.copy(crossfader = x) }
        bridge.setGlobal(DjParam.G_CROSSFADER, x)
    }

    fun setCurve(c: Int) {
        val x = c.coerceIn(0, 2)
        edit { it.copy(crossfaderCurve = x) }
        bridge.setGlobal(DjParam.G_CURVE, x.toFloat())
    }

    fun setMasterDb(db: Float) {
        edit { it.copy(masterDb = db.coerceIn(-24f, 6f)) }
        pushMaster()
    }

    // ================================================================ live state
    /** Reads both decks from the engine and frees retired tracks (UI thread, 20 Hz while visible). */
    fun poll() {
        bridge.collect()
        val l = List(DECKS) { fresh(it) }
        _live.value = l
        for (d in 0 until DECKS) syncMarks(d, l[d])
        refreshSyncedFx()
    }

    fun fresh(d: Int): DeckLive = synchronized(buf) { bridge.state(d, buf); DeckLive.from(buf) }

    /** Position for drawing (once per frame): the engine snapshot extrapolated to now. */
    fun position(d: Int): Double = synchronized(buf) {
        bridge.state(d, buf)
        val pos = buf[0]
        val flags = buf[2].toInt()
        val playing = flags and 2 != 0 && flags and 8 == 0
        if (!playing || buf[8] <= 0.0) return pos
        val dt = ((nanoClock() - buf[8].toLong()) / 1e9).coerceIn(0.0, 0.08)
        // the engine position is what is being rendered now; it reaches the ears one output latency later
        val lat = outputLatencyS().coerceIn(0.0, 0.4)
        (pos + (dt - lat) * buf[6]).coerceIn(0.0, buf[1])
    }

    private fun markDirty(d: Int) {
        val id = _loads.value[d].trackId ?: return
        dirty[d] = Dirty(id, nanoClock())
    }

    /**
     * Cue / hot cues are changed by the engine (they are taken at the exact playing position); the
     * controller copies them into the library once a snapshot newer than the user action arrives.
     */
    private fun syncMarks(d: Int, l: DeckLive) {
        val dt = dirty[d] ?: return
        if (_loads.value[d].trackId != dt.trackId) { dirty[d] = null; return }
        if (l.stampNs <= dt.atNs + MARK_SETTLE_NS) return
        dirty[d] = null
        val m = DjTrackMarks(l.cue, l.hotCues)
        edit { s -> if (s.marks[dt.trackId] == m) s else s.copy(marks = s.marks + (dt.trackId to m)) }
    }

    // ================================================================ transport
    private fun loaded(d: Int) = d in 0 until DECKS && _loads.value[d].trackId != null

    /** Focus + running engine before anything audible. Starts the engine if needed (returns false then). */
    private fun ready(d: Int, deferPlay: Boolean = false): Boolean {
        if (!loaded(d)) return false
        if (!requestFocus()) { notice("O áudio está ocupado por outro app (ligação em andamento?)"); return false }
        if (!engineRunning()) {
            if (deferPlay) deferredPlay[d] = nanoClock()
            startEngine()
            return false
        }
        return true
    }

    fun play(d: Int) {
        if (!ready(d, deferPlay = true)) { if (deferredPlay[d] != 0L) countPlay(d); return }
        bridge.command(d, DjCmd.PLAY)
        countPlay(d)
    }

    fun pause(d: Int) {
        if (d !in 0 until DECKS) return
        deferredPlay[d] = 0L
        bridge.command(d, DjCmd.PAUSE)
    }

    fun playPause(d: Int) { if (fresh(d).playing || deferredPlay[d] != 0L) pause(d) else play(d) }

    /** CDJ cue: paused → sets the cue here and previews while held; playing → back to the cue, paused. */
    fun cueDown(d: Int) {
        if (!ready(d)) return
        val l = fresh(d)
        bridge.command(d, DjCmd.CUE_DOWN)
        if (!l.playing) markDirty(d)
    }

    fun cueUp(d: Int) { if (d in 0 until DECKS) bridge.command(d, DjCmd.CUE_UP) }

    /** Empty pad: stores a hot cue at the playing position. Set pad: jumps there and plays. */
    fun hotCue(d: Int, i: Int) {
        if (!loaded(d) || i !in 0 until HOT_CUES) return
        if (fresh(d).hotCues[i] < 0) {
            bridge.command(d, DjCmd.HOT_SET, i)
            markDirty(d)
        } else if (ready(d)) {
            bridge.command(d, DjCmd.HOT_JUMP, i)
            countPlay(d)
        }
    }

    fun deleteHotCue(d: Int, i: Int) {
        if (!loaded(d) || i !in 0 until HOT_CUES) return
        bridge.command(d, DjCmd.HOT_DELETE, i)
        markDirty(d)
    }

    fun seek(d: Int, seconds: Double) { if (loaded(d)) bridge.command(d, DjCmd.SEEK, 0, seconds.coerceAtLeast(0.0)) }
    fun loopIn(d: Int) { if (loaded(d)) bridge.command(d, DjCmd.LOOP_IN) }
    fun loopOut(d: Int) { if (loaded(d)) bridge.command(d, DjCmd.LOOP_OUT) }
    fun loopExit(d: Int) { if (loaded(d)) bridge.command(d, DjCmd.LOOP_EXIT) }
    fun reloop(d: Int) { if (loaded(d)) bridge.command(d, DjCmd.RELOOP) }
    fun autoLoop(d: Int, beats: Double) { if (loaded(d)) bridge.command(d, DjCmd.AUTO_LOOP, 0, beats) }
    fun beatJump(d: Int, beats: Double) { if (loaded(d)) bridge.command(d, DjCmd.BEAT_JUMP, 0, beats) }

    /** Platter touched (scratch) / released. */
    fun jogTouch(d: Int, on: Boolean) {
        if (!loaded(d)) return
        if (on && !ready(d)) return
        bridge.command(d, DjCmd.JOG_TOUCH, 0, if (on) 1.0 else 0.0)
    }

    /** Jog turned by [revolutions] (scratch while touched, pitch bend on the rim while playing, scrub when paused). */
    fun jogMove(d: Int, revolutions: Double) {
        if (loaded(d) && revolutions.isFinite() && revolutions != 0.0) bridge.command(d, DjCmd.JOG_MOVE, 0, revolutions)
    }

    fun pauseAll() {
        deferredPlay.fill(0L)
        bridge.pauseAll()
    }

    /** The DJ source just started: PLAY pressed while it was starting is delivered now (if recent). */
    fun onEngineStarted() {
        val now = nanoClock()
        for (d in 0 until DECKS) {
            val t = deferredPlay[d]
            deferredPlay[d] = 0L
            if (t != 0L && now - t < DEFER_MAX_NS && loaded(d)) bridge.command(d, DjCmd.PLAY)
        }
    }

    /** Headphones / Bluetooth disconnected: never jump to the phone speaker playing. */
    fun onBecomingNoisy() {
        if ((0 until DECKS).any { fresh(it).playing }) {
            pauseAll()
            notice("Saída de áudio desconectada: decks pausados")
        }
    }

    /** Focus changes and what was done (Validation Lab, mode J), most recent last. */
    val focusLog: MutableList<Pair<Long, String>> = java.util.Collections.synchronizedList(ArrayList())
    private fun logFocus(text: String) { focusLog += clock() to text; while (focusLog.size > 50) focusLog.removeAt(0) }

    /** Audio focus changes (see [DjFocusPolicy]). */
    fun onFocusChange(change: Int) {
        logFocus(when (change) {
            DjFocusPolicy.LOSS_TRANSIENT -> "perda temporária (ligação/aviso)"
            DjFocusPolicy.LOSS -> "perda definitiva (outro player)"
            DjFocusPolicy.LOSS_TRANSIENT_CAN_DUCK -> "duck (aviso curto)"
            DjFocusPolicy.GAIN -> "foco de volta"
            else -> "mudança $change"
        })
        for (a in DjFocusPolicy.onChange(change, _ducked.value)) when (a) {
            is DjFocusPolicy.Action.Pause -> {
                val playing = (0 until DECKS).filter { fresh(it).playing || deferredPlay[it] != 0L }.toSet()
                if (playing.isNotEmpty()) logFocus("pausou decks ${playing.joinToString { if (it == 0) "A" else "B" }}")
                resumeAfterFocus = if (a.remember) playing else emptySet()
                if (playing.isNotEmpty()) {
                    pauseAll()
                    notice(if (a.remember) "Interrupção (ligação/aviso): decks pausados" else "Outro app começou a tocar: decks pausados")
                }
            }
            DjFocusPolicy.Action.Resume -> {
                val r = resumeAfterFocus
                resumeAfterFocus = emptySet()
                if (engineRunning()) for (d in r) if (loaded(d)) bridge.command(d, DjCmd.PLAY)
                if (r.isNotEmpty()) logFocus("retomou decks ${r.joinToString { if (it == 0) "A" else "B" }}")
            }
            is DjFocusPolicy.Action.Duck -> { _ducked.value = a.on; pushMaster() }
            DjFocusPolicy.Action.None -> {}
        }
    }

    private fun countPlay(d: Int) {
        if (counted[d]) return
        val id = _loads.value[d].trackId ?: return
        counted[d] = true
        val now = clock()
        edit { s ->
            s.copy(
                history = (listOf(id) + s.history.filter { it != id }).take(DjLibrary.MAX_HISTORY),
                library = s.library.map { if (it.id == id) it.copy(playCount = it.playCount + 1, lastPlayedAt = now) else it },
            )
        }
    }

    // ================================================================ tempo
    /** Manual tempo (typed, tapped, ×2, ÷2); 0 clears it. The grid anchor (first beat) is kept. */
    fun setTrackBpm(id: String, bpm: Float) {
        val b = if (bpm in 40f..250f) bpm else 0f
        editTrack(id) { it.copy(bpm = b, bpmSource = if (b > 0f) 2 else 0, bpmConfidence = if (b > 0f) it.bpmConfidence else 0f) }
    }

    private fun editTrack(id: String, f: (DjTrackEntry) -> DjTrackEntry) {
        edit { s -> s.copy(library = s.library.map { if (it.id == id) f(it) else it }) }
        for (d in 0 until DECKS) if (_loads.value[d].trackId == id) pushGrid(d)
    }

    private fun deckTrack(d: Int): DjTrackEntry? = entry(_loads.value.getOrNull(d)?.trackId)
    fun hasGrid(d: Int): Boolean = (deckTrack(d)?.bpm ?: 0f) > 0f

    fun setDeckBpm(d: Int, bpm: Float) { deckTrack(d)?.let { setTrackBpm(it.id, bpm) } }
    fun scaleBpm(d: Int, factor: Float) { deckTrack(d)?.let { if (it.bpm > 0f) setTrackBpm(it.id, it.bpm * factor) } }
    fun nudgeBpm(d: Int, delta: Float) { deckTrack(d)?.let { if (it.bpm > 0f) setTrackBpm(it.id, Math.round((it.bpm + delta) * 100f) / 100f) } }

    private fun barSeconds(e: DjTrackEntry) = 4.0 * 60.0 / e.bpm

    /** The playhead is on a downbeat: the grid is moved so that a bar starts exactly here. */
    fun setDownbeatHere(d: Int) {
        val e = deckTrack(d) ?: return
        if (e.bpm <= 0f) { notice("Defina o BPM antes (TAP ou análise)"); return }
        val pos = fresh(d).position
        val bar = barSeconds(e)
        editTrack(e.id) { it.copy(firstBeat = ((pos % bar) + bar) % bar, gridEdited = true) }
    }

    /** Moves the grid by [ms] (fine alignment) or by whole beats (which beat is "1"). */
    fun shiftGrid(d: Int, ms: Double = 0.0, beats: Int = 0) {
        val e = deckTrack(d) ?: return
        if (e.bpm <= 0f) return
        val bar = barSeconds(e)
        val nf = e.firstBeat + ms / 1000.0 + beats * 60.0 / e.bpm
        editTrack(e.id) { it.copy(firstBeat = ((nf % bar) + bar) % bar, gridEdited = true) }
    }

    /** Back to the automatic tempo and grid (analysis again from the decoded cache). */
    fun reanalyze(d: Int) {
        val e = deckTrack(d) ?: return
        val gen = loadGen[d]
        editTrack(e.id) { it.copy(analysisVersion = 0, gridEdited = false, bpmSource = if (it.bpmSource == 2) 0 else it.bpmSource) }
        val key = DjLibrary.cacheKey(e)
        scope.launch(io) {
            val h = bridge.trackOpen(cache.pcm(key).path)
            if (h == 0L) { notice("A faixa ainda está carregando: a análise roda ao terminar"); return@launch }
            try { analyze(d, gen, e.id, h, force = true) } finally { bridge.trackRelease(h) }
        }
    }

    /** Runs the beat analysis on a loaded track (IO thread) when the stored one is missing or old. */
    private fun analyze(d: Int, gen: Long, id: String, handle: Long, force: Boolean = false) {
        val e = entry(id) ?: return
        if (!force && e.analysisVersion >= ANALYSIS_VERSION) return
        publish(d, gen) { it.copy(analyzing = true) }
        val out = DoubleArray(10).also { it[8] = -1.0 }
        val ok = try { bridge.analyze(handle, out) } finally { publish(d, gen) { it.copy(analyzing = false) } }
        storeAnalysis(id, ok, out)
    }

    private fun storeAnalysis(id: String, ok: Boolean, out: DoubleArray) {
        val bpm = if (ok) out[0].toFloat() else 0f
        val conf = if (ok) out[2].toFloat() else 0f
        val key = if (ok) out[8].toInt().takeIf { it in 0..23 } ?: -1 else -1
        editTrack(id) { t ->
            val manual = t.bpmSource == 2 && t.bpm > 0f
            t.copy(
                bpm = if (manual) t.bpm else bpm,
                bpmSource = if (manual) 2 else if (bpm > 0f) 1 else 0,
                firstBeat = if (t.gridEdited || !ok) t.firstBeat else out[1],
                bpmConfidence = conf,
                variableTempo = ok && out[3] > 0.5,
                analysisVersion = ANALYSIS_VERSION,
                key = key,
                keyConfidence = if (key >= 0) out[9].toFloat() else 0f,
            )
        }
    }

    /** Puts back a saved mixer/FX/sampler state (after a Validation Lab session). Never plays anything. */
    fun restoreSession(s: DjState) {
        edit { it.copy(decks = s.decks, crossfader = s.crossfader, crossfaderCurve = s.crossfaderCurve, masterDb = s.masterDb,
            quantize = s.quantize, syncMaster = s.syncMaster, fx = s.fx, sampler = s.sampler) }
        pushAll()
    }

    // ================================================================ sync / quantize
    fun setQuantize(on: Boolean) {
        edit { it.copy(quantize = on) }
        bridge.setGlobal(DjParam.G_QUANTIZE, if (on) 1f else 0f)
    }

    fun setSyncMaster(d: Int) {
        val m = d.coerceIn(0, 1)
        edit { it.copy(syncMaster = m) }
        bridge.setGlobal(DjParam.G_SYNC_MASTER, m.toFloat())
    }

    /**
     * SYNC on: the deck follows the other one (tempo and beat phase), which becomes the master.
     * SYNC off: the deck keeps the tempo it had (its pitch fader takes that value: no jump).
     */
    fun setSync(d: Int, on: Boolean) {
        if (d !in 0 until DECKS) return
        if (on) {
            if (!hasGrid(d)) { notice("SYNC precisa do BPM desta faixa (análise ou TAP)"); return }
            val other = 1 - d
            if (!hasGrid(other)) notice("O outro deck ainda não tem BPM: o SYNC começa quando tiver")
            val s = _state.value
            if (s.syncMaster == d && !(s.decks[other].sync)) setSyncMaster(other)
            deck(d) { it.copy(sync = true) }
        } else {
            val eff = fresh(d).effPitch
            val synced = fresh(d).synced
            deck(d) { k ->
                if (!synced) k.copy(sync = false)
                else {
                    val range = maxOf(k.pitchRange, PITCH_RANGES.firstOrNull { kotlin.math.abs(eff) <= it + 1e-4f } ?: 0.5f)
                    k.copy(sync = false, pitchRange = range, pitch = eff.coerceIn(-range, range))
                }
            }
        }
    }

    // ================================================================ roll / reverse
    fun rollStart(d: Int, beats: Double) { if (loaded(d)) bridge.command(d, DjCmd.ROLL_START, 0, beats) }
    fun rollEnd(d: Int) { if (d in 0 until DECKS) bridge.command(d, DjCmd.ROLL_END) }
    /** Reverse while held; with [slip] the track resumes where it would have been (censor). */
    fun reverse(d: Int, on: Boolean, slip: Boolean = true) {
        if (d in 0 until DECKS && (loaded(d) || !on)) bridge.command(d, DjCmd.REVERSE, if (slip) 1 else 0, if (on) 1.0 else 0.0)
    }

    // ================================================================ effects
    fun fxSlot(target: Int, slot: Int): DjFxSlot = _state.value.fx[DjFx.slotIndex(target, slot)]

    private fun editFx(target: Int, slot: Int, f: (DjFxSlot) -> DjFxSlot) {
        val i = DjFx.slotIndex(target, slot)
        edit { s -> s.copy(fx = s.fx.toMutableList().also { it[i] = f(it[i]) }) }
    }

    /** Puts an effect in a slot (null empties it). The slot keeps its on/off state. */
    fun setFxEffect(target: Int, slot: Int, id: String?) {
        val cat = fxCatalog ?: return
        val def = cat.def(id)
        if (id != null && def == null) return
        if (!bridge.setFx(DjFx.engineTarget(target), slot, def?.slot ?: -1)) { notice("Não foi possível carregar o efeito"); return }
        val mix = def?.params?.firstOrNull { it.id == "mix" }?.def ?: 1f
        val beats = if (def != null && (def.id in DjFx.TEMPO_NATIVE || DjFx.syncedParam(def) < 0)) 0f else 0.5f
        editFx(target, slot) { it.copy(effectId = def?.id, params = emptyMap(), mix = if (def == null) 1f else maxOf(mix, 0.5f), beats = beats) }
        pushFxSlot(target, slot, reinstall = false)
    }

    fun setFxEnabled(target: Int, slot: Int, on: Boolean) {
        if (fxSlot(target, slot).effectId == null && on) return
        editFx(target, slot) { it.copy(enabled = on) }
        bridge.setFxEnabled(DjFx.engineTarget(target), slot, on)
    }

    fun setFxMix(target: Int, slot: Int, mix: Float) {
        val m = mix.coerceIn(0f, 1f)
        editFx(target, slot) { it.copy(mix = m) }
        bridge.setFxMix(DjFx.engineTarget(target), slot, m)
    }

    fun setFxParam(target: Int, slot: Int, param: Int, value: Float) {
        val def = fxCatalog?.def(fxSlot(target, slot).effectId) ?: return
        val p = def.params.getOrNull(param) ?: return
        val v = value.coerceIn(p.min, p.max)
        editFx(target, slot) { it.copy(params = it.params + (p.id to v), beats = if (param == DjFx.syncedParam(def)) 0f else it.beats) }
        bridge.setFxParam(DjFx.engineTarget(target), slot, param, v)
    }

    /** BPM sync of the time/rate parameter: [beats] per delay / per LFO cycle (0 = free). */
    fun setFxBeats(target: Int, slot: Int, beats: Float) {
        editFx(target, slot) { it.copy(beats = beats.coerceAtLeast(0f)) }
        fxTempoPushed[DjFx.slotIndex(target, slot)] = 0f
        refreshSyncedFx()
    }

    /** FX pad: toggles an effect on a deck (uses a free slot, else replaces the second one). */
    fun quickFx(d: Int, id: String) {
        if (id == DjFx.REV) return  // REV is momentary (reverse(d, on)), not a switch on an effect slot
        if (fxCatalog?.def(id) == null || d !in 0 until DECKS) return
        val slots = (0 until DjFx.SLOTS).map { fxSlot(d, it) }
        val on = slots.indexOfFirst { it.effectId == id && it.enabled }
        if (on >= 0) { setFxEnabled(d, on, false); return }
        val slot = slots.indexOfFirst { it.effectId == id }.takeIf { it >= 0 }
            ?: slots.indexOfFirst { it.effectId == null || !it.enabled }.takeIf { it >= 0 } ?: 1
        if (fxSlot(d, slot).effectId != id) setFxEffect(d, slot, id)
        setFxEnabled(d, slot, true)
    }

    // ================================================================ performance effects
    /** Performance effect on PERF pad [i] (0..15) of deck [d]. */
    fun perfPad(d: Int, i: Int): Int = _state.value.perfPads.getOrNull(d)?.getOrNull(i)?.takeIf { DjPerf.def(it) != null }
        ?: DjPerf.DEFAULT_PADS[i.coerceIn(0, 15)]

    fun setPerfPad(d: Int, i: Int, id: Int) {
        if (d !in 0 until DECKS || i !in 0..15 || DjPerf.def(id) == null) return
        edit { s ->
            val all = List(DECKS) { k -> List(16) { j -> s.perfPads.getOrNull(k)?.getOrNull(j) ?: DjPerf.DEFAULT_PADS[j] } }
            s.copy(perfPads = all.mapIndexed { k, l -> if (k == d) l.mapIndexed { j, x -> if (j == i) id else x } else l })
        }
    }

    fun resetPerfPads(d: Int) = edit { s -> s.copy(perfPads = s.perfPads.mapIndexed { k, l -> if (k == d) emptyList() else l }) }
    fun setPerfLatch(on: Boolean) = edit { it.copy(perfLatch = on) }

    /** Pad pressed: one-shots fire, HOLD effects start (or toggle with LATCH), TOGGLE effects flip. */
    fun perfDown(d: Int, id: Int) {
        val def = DjPerf.def(id) ?: return
        if (d !in 0 until DECKS) return
        if (def.family != DjPerf.Family.FILTER && def.family != DjPerf.Family.TEXTURE && !loaded(d)) return
        val toggles = def.kind == DjPerf.Kind.TOGGLE || (def.kind == DjPerf.Kind.HOLD && _state.value.perfLatch)
        if (toggles && fresh(d).perfActive(id)) { bridge.command(d, DjCmd.PERF, id, 0.0); return }
        bridge.command(d, DjCmd.PERF, id, 1.0)
    }

    /** Pad released: HOLD effects end (unless latched). */
    fun perfUp(d: Int, id: Int) {
        val def = DjPerf.def(id) ?: return
        if (def.kind == DjPerf.Kind.HOLD && !_state.value.perfLatch) bridge.command(d, DjCmd.PERF, id, 0.0)
    }

    /** Effect id on FX pad [i] of deck [d] (the user's choice, else the default list). */
    fun quickFxId(d: Int, i: Int): String =
        _state.value.quickFx.getOrNull(d)?.getOrNull(i)?.takeIf { it == DjFx.REV || fxCatalog?.def(it) != null } ?: DjFx.QUICK[i.coerceIn(0, DjFx.QUICK.size - 1)].first

    /** Short pad label of an effect (the default label for the default effects, else its name). */
    fun quickFxLabel(id: String): String = DjFx.QUICK.firstOrNull { it.first == id }?.second ?: (fxCatalog?.def(id)?.name ?: id).uppercase().take(8)

    /** Puts effect [id] on FX pad [i] of deck [d] (each deck has its own 8 pads). */
    fun setQuickFx(d: Int, i: Int, id: String) {
        if (d !in 0 until DECKS || i !in DjFx.QUICK.indices || (id != DjFx.REV && fxCatalog?.def(id) == null)) return
        val old = quickFxId(d, i)
        if (old != id && quickFxActive(d, old)) quickFx(d, old)  // the effect leaving the pad is switched off
        edit { s ->
            val all = List(DECKS) { k -> List(DjFx.QUICK.size) { j -> s.quickFx.getOrNull(k)?.getOrNull(j) ?: DjFx.QUICK[j].first } }
            s.copy(quickFx = all.mapIndexed { k, l -> if (k == d) l.mapIndexed { j, x -> if (j == i) id else x } else l })
        }
    }

    /** Back to the default 8 effects on a deck's FX pads. */
    fun resetQuickFx(d: Int) = edit { s -> s.copy(quickFx = s.quickFx.mapIndexed { k, l -> if (k == d) emptyList() else l }) }

    // ---- the free bank (MEUS): any effect on any of the 8 pads of each deck
    /** What pad [i] of deck [d] holds: a chain effect id, [DjFx.REV], "perf:<id>", or "" when it is empty. */
    fun customPadId(d: Int, i: Int): String = _state.value.customPads.getOrNull(d)?.getOrNull(i) ?: ""

    /** The performance effect id of a "perf:<id>" pad entry, or -1. */
    fun customPerfId(entry: String): Int = if (entry.startsWith(PERF_PREFIX)) entry.removePrefix(PERF_PREFIX).toIntOrNull()?.takeIf { DjPerf.def(it) != null } ?: -1 else -1

    fun setCustomPad(d: Int, i: Int, entry: String) {
        if (d !in 0 until DECKS || i !in 0 until DjController.CUSTOM_PADS) return
        val valid = entry.isEmpty() || entry == DjFx.REV || customPerfId(entry) >= 0 || fxCatalog?.def(entry) != null
        if (!valid) return
        val old = customPadId(d, i)
        // the effect leaving the pad is switched off (unless another pad of the deck still holds it)
        if (old != entry && old.isNotEmpty() && fxCatalog?.def(old) != null && quickFxActive(d, old) &&
            (0 until CUSTOM_PADS).none { it != i && customPadId(d, it) == old } && (0 until 8).none { quickFxId(d, it) == old }) quickFx(d, old)
        edit { s ->
            val all = List(DECKS) { k -> List(CUSTOM_PADS) { j -> s.customPads.getOrNull(k)?.getOrNull(j) ?: "" } }
            s.copy(customPads = all.mapIndexed { k, l -> if (k == d) l.mapIndexed { j, x -> if (j == i) entry else x } else l })
        }
    }

    fun clearCustomPads(d: Int) {
        if (d !in 0 until DECKS) return
        for (i in 0 until CUSTOM_PADS) setCustomPad(d, i, "")
    }

    fun quickFxActive(d: Int, id: String): Boolean = (0 until DjFx.SLOTS).any { fxSlot(d, it).let { s -> s.effectId == id && s.enabled } }

    /** Tempo the effects of a target follow (deck tempo; master FX follow the sync master). */
    fun fxTempo(target: Int): Float {
        val d = if (target == DjFx.MASTER) _state.value.syncMaster else target
        val b = deckTrack(d)?.bpm ?: 0f
        return if (b > 0f) b * (1f + _live.value[d].effPitch.let { if (it != 0f) it else _state.value.decks[d].pitch }) else 120f
    }

    private fun pushFxSlot(target: Int, slot: Int, reinstall: Boolean = true) {
        val cat = fxCatalog ?: return
        val st = fxSlot(target, slot)
        val et = DjFx.engineTarget(target)
        val def = cat.def(st.effectId)
        if (reinstall) bridge.setFx(et, slot, def?.slot ?: -1)
        if (def != null) {
            def.params.forEachIndexed { k, p -> bridge.setFxParam(et, slot, k, (st.params[p.id] ?: p.def).coerceIn(p.min, p.max)) }
        }
        bridge.setFxMix(et, slot, st.mix)
        bridge.setFxEnabled(et, slot, st.enabled && def != null)
        fxTempoPushed[DjFx.slotIndex(target, slot)] = 0f
    }

    /** Re-sends BPM-synced time/rate parameters when a tempo changes (pitch, sync, new track). */
    private fun refreshSyncedFx() {
        val cat = fxCatalog ?: return
        for (t in 0..DjFx.MASTER) for (sl in 0 until DjFx.SLOTS) {
            val st = fxSlot(t, sl)
            val def = cat.def(st.effectId) ?: continue
            if (st.beats <= 0f || def.id in DjFx.TEMPO_NATIVE) continue
            val pi = DjFx.syncedParam(def)
            if (pi < 0) continue
            val tempo = fxTempo(t)
            val i = DjFx.slotIndex(t, sl)
            if (kotlin.math.abs(tempo - fxTempoPushed[i]) < 0.01f) continue
            fxTempoPushed[i] = tempo
            bridge.setFxParam(DjFx.engineTarget(t), sl, pi, DjFx.syncedValue(def.params[pi], tempo, st.beats))
        }
    }

    // ================================================================ sampler
    fun setSamplerGain(db: Float) {
        val v = db.coerceIn(-40f, 6f)
        edit { it.copy(sampler = it.sampler.copy(gainDb = v)) }
        bridge.setSamplerGain(v)
    }

    fun setSamplerQuantize(q: Int) {
        val v = q.coerceIn(0, 4)
        edit { it.copy(sampler = it.sampler.copy(quantize = v)) }
        setDrumGlobal("pad_quantize", v.toFloat())
    }

    fun setSamplerSyncMachine(on: Boolean) {
        edit { it.copy(sampler = it.sampler.copy(syncMachine = on)) }
        setDrumGlobal("sync_deck", if (on) 1f else 0f)
    }

    /** Tap tempo on a deck: the tapped tempo is the pitched one, the track keeps its original BPM. */
    fun tap(d: Int): Float? {
        val id = _loads.value.getOrNull(d)?.trackId ?: return null
        val bpm = taps[d].tap() ?: return null
        val base = bpm / (1f + _live.value[d].effPitch.let { if (it != 0f) it else _state.value.decks[d].pitch })
        setTrackBpm(id, (Math.round(base * 10) / 10f))
        return bpm
    }

    /** Original tempo of the track on a deck, 0 when unknown. */
    /** Key heard on a deck (the track's key moved by the speed change unless key lock is on); -1 = unknown. */
    fun deckKey(d: Int): Int {
        val e = entry(_loads.value.getOrNull(d)?.trackId) ?: return -1
        val k = _state.value.decks.getOrNull(d) ?: return -1
        val l = _live.value.getOrNull(d)
        return DjKeys.shifted(e.key, if (l != null && l.loaded) l.effPitch else k.pitch, k.keyLock)
    }

    fun trackBpm(d: Int): Float = entry(_loads.value.getOrNull(d)?.trackId)?.bpm ?: 0f

    /** Current tempo of a deck (track BPM × applied pitch, the master's while synced), 0 when unknown. */
    fun deckBpm(d: Int): Float {
        val b = entry(_loads.value.getOrNull(d)?.trackId)?.bpm ?: 0f
        val l = _live.value.getOrNull(d)
        val pitch = if (l != null && l.synced) l.effPitch else _state.value.decks[d].pitch
        return if (b > 0f) b * (1f + pitch) else 0f
    }

    // ================================================================ loading
    /**
     * Loads a library track on a deck. A playing deck is never replaced unless [force] (the UI asks
     * first). Cached tracks load instantly; others are decoded in the background and can be played
     * while decoding (the deck reports "buffering" if the playhead reaches the decoded end).
     */
    fun load(d: Int, trackId: String, force: Boolean = false): Boolean {
        if (d !in 0 until DECKS) return false
        val e = entry(trackId) ?: return false
        val wasPlaying = fresh(d).playing
        if (wasPlaying && !force) return false
        if (wasPlaying) bridge.command(d, DjCmd.PAUSE)
        val gen: Long
        synchronized(lock) {
            loadJobs[d]?.cancel()
            gen = ++loadGen[d]
        }
        counted[d] = false
        dirty[d] = null
        deferredPlay[d] = 0L
        _loads.update { l -> l.toMutableList().also { it[d] = DeckLoad(e.id, e.title, e.artist, decoding = true, durationS = e.durationMs / 1000.0) } }
        edit { s -> s.copy(loaded = s.loaded.toMutableList().also { it[d] = e.id }) }
        pushGrid(d)
        val marks = _state.value.marks[e.id] ?: DjTrackMarks()
        loadJobs[d] = scope.launch(io) {
            if (wasPlaying) delay(30)  // let the 4 ms pause ramp finish before the track is swapped
            runLoad(d, gen, e, marks)
        }
        return true
    }

    fun eject(d: Int, force: Boolean = false): Boolean {
        if (d !in 0 until DECKS) return false
        if (fresh(d).playing && !force) return false
        synchronized(lock) {
            loadJobs[d]?.cancel()
            loadGen[d]++
            bridge.load(d, 0L)
        }
        dirty[d] = null
        deferredPlay[d] = 0L
        _loads.update { l -> l.toMutableList().also { it[d] = DeckLoad() } }
        edit { s -> s.copy(loaded = s.loaded.toMutableList().also { it[d] = null }) }
        return true
    }

    /** Puts back the tracks that were on the decks (paused, at the start): first entry in the DJ Mode. */
    fun restoreDecks() {
        if (restored) return
        restored = true
        val s = _state.value
        for (d in 0 until DECKS) {
            val id = s.loaded[d] ?: continue
            if (_loads.value[d].trackId == null && entry(id) != null) load(d, id)
        }
    }

    /** Installs [handle] on the deck only if this load is still the current one (a newer load wins). */
    private fun install(d: Int, gen: Long, handle: Long): Boolean = synchronized(lock) {
        if (loadGen[d] != gen) return false
        bridge.load(d, handle)
        true
    }

    private fun publish(d: Int, gen: Long, f: (DeckLoad) -> DeckLoad) {
        if (loadGen[d] != gen) return
        _loads.update { l -> l.toMutableList().also { it[d] = f(it[d]) } }
    }

    private fun hotArray(m: DjTrackMarks) = DoubleArray(HOT_CUES) { m.hotCues.getOrElse(it) { -1.0 } }

    private suspend fun runLoad(d: Int, gen: Long, e: DjTrackEntry, marks: DjTrackMarks) {
        val key = DjLibrary.cacheKey(e)
        // ---- cache hit: instant ----
        val wave = if (cache.pcm(key).exists()) cache.readWave(key) else null
        if (wave != null) {
            val h = bridge.trackOpen(cache.pcm(key).path)
            if (h != 0L) {
                try {
                    bridge.trackSetMarks(h, marks.cue, hotArray(marks))
                    if (install(d, gen, h)) {
                        cache.touch(key)
                        publish(d, gen) {
                            it.copy(progress = 1f, decoding = false, error = null, peaks = wave.peaks, peakCount = wave.peaks.size,
                                sampleRate = wave.sampleRate.toFloat(), durationS = wave.frames / wave.sampleRate.toDouble())
                        }
                        analyze(d, gen, e.id, h)  // only when this track was never analysed (or with an old version)
                    }
                } finally { bridge.trackRelease(h) }
                return
            }
            cache.delete(key)  // invalid / truncated cache: decode again
        }
        // ---- decode (progressive) ----
        val part = cache.part(key, nanoClock())
        var handle = 0L
        var written = 0L
        var truncated = false
        var rate = 44100
        var lastPublish = 0L
        val wb = WaveformBuilder()
        val expected = { r: Int -> if (e.durationMs > 0) e.durationMs / 1000.0 * r else 0.0 }
        try {
            val sink = object : TrackSink {
                override fun begin(sampleRate: Int, capacityFrames: Long): Boolean {
                    rate = sampleRate
                    val need = capacityFrames * 4 + 32L * 1024 * 1024
                    if (cache.dir.apply { mkdirs() }.usableSpace in 1 until need) {
                        publish(d, gen) { it.copy(decoding = false, error = "Espaço insuficiente para carregar a faixa") }
                        return false
                    }
                    handle = bridge.trackCreate(part.path, sampleRate.toFloat(), capacityFrames)
                    if (handle == 0L) return false
                    bridge.trackSetMarks(handle, marks.cue, hotArray(marks))
                    if (!install(d, gen, handle)) return false
                    publish(d, gen) { it.copy(sampleRate = sampleRate.toFloat()) }
                    return true
                }

                override fun write(stereo: ShortArray, frames: Int) {
                    if (handle == 0L) return
                    val w = bridge.trackAppend(handle, stereo, frames)
                    if (w < frames) truncated = true
                    if (w > 0) { wb.add(stereo, w); written += w }
                    val now = nanoClock()
                    if (now - lastPublish > PUBLISH_NS) {
                        lastPublish = now
                        val exp = expected(rate)
                        val peaks = wb.snapshot()
                        publish(d, gen) {
                            it.copy(progress = if (exp > 0) (written / exp).toFloat().coerceIn(0f, 0.99f) else 0f, peaks = peaks, peakCount = peaks.size,
                                durationS = maxOf(it.durationS, written / rate.toDouble()))
                        }
                    }
                }
            }
            val r = decoder.decode(e.uri, sink)
            if (handle == 0L) {
                publish(d, gen) { if (it.error != null) it else it.copy(decoding = false, error = "Não foi possível preparar a faixa") }
                part.delete()
                return
            }
            wb.finish()
            bridge.trackFinish(handle)
            val peaks = wb.snapshot()
            val ok = r.complete && !truncated && written > 0
            if (ok && moveReplacing(part, cache.pcm(key))) {
                cache.writeWave(key, DjWave(rate, written, peaks))
                cache.trim(_state.value.loaded.mapNotNull { id -> entry(id)?.let(DjLibrary::cacheKey) }.toSet() + key)
            } else part.delete()
            publish(d, gen) {
                it.copy(progress = 1f, decoding = false, peaks = peaks, peakCount = peaks.size, sampleRate = rate.toFloat(),
                    durationS = written / rate.toDouble(),
                    error = when { written == 0L -> "A faixa não tem áudio decodificável"; truncated -> "Faixa mais longa que o previsto: final cortado"; else -> null })
            }
            if (written > 0) analyze(d, gen, e.id, handle)
        } catch (c: CancellationException) {
            part.delete()
            throw c
        } catch (t: Throwable) {
            if (handle != 0L) bridge.trackFinish(handle)  // keep what was decoded playable
            part.delete()
            val msg = if (t is SecurityException) "Sem acesso ao arquivo: adicione-o de novo à biblioteca" else "Falha ao decodificar: ${t.message ?: t.javaClass.simpleName}"
            publish(d, gen) { it.copy(decoding = false, error = msg) }
        } finally {
            if (handle != 0L) bridge.trackRelease(handle)
        }
    }

    // ================================================================ library pre-analysis
    /** Progress of the background analysis of the whole library (BPM, grid, key). */
    data class PreAnalysis(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val waiting: Boolean = false,
                           val current: String? = null, val failed: Int = 0)
    private val _pre = MutableStateFlow(PreAnalysis())
    val preAnalysis: StateFlow<PreAnalysis> = _pre.asStateFlow()
    private var preJob: Job? = null

    private fun anyDeckPlaying(): Boolean = engineRunning() && _live.value.any { it.playing || it.scratching }

    /**
     * Analyses every library track without a current analysis, one at a time, on the IO dispatcher.
     * It never competes with playback: it waits while any deck plays, and a decode in progress is
     * abandoned (and retried later) as soon as a deck starts. Decoded tracks stay in the cache, so a
     * later load is instant (the cache keeps its size limit; loaded tracks are never evicted).
     */
    fun startPreAnalysis() {
        if (preJob?.isActive == true) return
        preJob = scope.launch(io) {
            val failed = HashSet<String>()
            while (true) {
                val todo = _state.value.library.filter { it.analysisVersion < ANALYSIS_VERSION && it.id !in failed }
                val total = _state.value.library.size
                if (todo.isEmpty()) { _pre.value = _pre.value.copy(running = false, waiting = false, current = null, done = total - failed.size, total = total); break }
                val e = todo.first()
                _pre.value = PreAnalysis(true, total - todo.size - failed.size, total, waiting = anyDeckPlaying(), current = e.title, failed = failed.size)
                while (anyDeckPlaying()) { _pre.value = _pre.value.copy(waiting = true); delay(PRE_WAIT_MS) }
                _pre.value = _pre.value.copy(waiting = false)
                when (preAnalyzeOne(e)) {
                    PreResult.OK -> {}
                    PreResult.FAILED -> failed += e.id
                    PreResult.INTERRUPTED -> delay(PRE_WAIT_MS)
                }
            }
        }
    }

    fun stopPreAnalysis() {
        preJob?.cancel()
        preJob = null
        _pre.value = _pre.value.copy(running = false, waiting = false, current = null)
    }

    private enum class PreResult { OK, FAILED, INTERRUPTED }

    private suspend fun preAnalyzeOne(e: DjTrackEntry): PreResult {
        val key = DjLibrary.cacheKey(e)
        val out = DoubleArray(10).also { it[8] = -1.0 }
        if (cache.pcm(key).exists()) {
            val h = bridge.trackOpen(cache.pcm(key).path)
            if (h != 0L) {
                try {
                    val ok = bridge.analyze(h, out)
                    storeAnalysis(e.id, ok, out)
                    return if (ok) PreResult.OK else PreResult.FAILED
                } finally { bridge.trackRelease(h) }
            }
            cache.delete(key)
        }
        val d = decodeToCache(e, interruptOnPlay = true)
        if (d.handle == 0L) return if (d.interrupted) PreResult.INTERRUPTED else PreResult.FAILED
        try {
            val ok = bridge.analyze(d.handle, out)
            storeAnalysis(e.id, ok, out)
            return if (ok) PreResult.OK else PreResult.FAILED
        } finally { bridge.trackRelease(d.handle) }
    }

    private class Decoded(val handle: Long, val interrupted: Boolean)

    /**
     * Decodes a library track straight into the cache (no deck involved). On success the returned
     * handle holds one reference (release it) and the PCM is in the cache when it was complete.
     * interruptOnPlay: the decode is abandoned as soon as a deck plays (background work).
     */
    private suspend fun decodeToCache(e: DjTrackEntry, interruptOnPlay: Boolean): Decoded {
        val key = DjLibrary.cacheKey(e)
        val part = cache.part(key, nanoClock())
        var handle = 0L
        var written = 0L
        var rate = 44100
        var truncated = false
        val wb = WaveformBuilder()
        var interrupted = false
        try {
            val r = coroutineScope {
                val decodeJob = async {
                    decoder.decode(e.uri, object : TrackSink {
                        override fun begin(sampleRate: Int, capacityFrames: Long): Boolean {
                            rate = sampleRate
                            if (cache.dir.apply { mkdirs() }.usableSpace in 1 until capacityFrames * 4 + 64L * 1024 * 1024) return false
                            handle = bridge.trackCreate(part.path, sampleRate.toFloat(), capacityFrames)
                            return handle != 0L
                        }
                        override fun write(stereo: ShortArray, frames: Int) {
                            if (handle == 0L) return
                            val w = bridge.trackAppend(handle, stereo, frames)
                            if (w < frames) truncated = true
                            if (w > 0) { wb.add(stereo, w); written += w }
                        }
                    })
                }
                val watch = if (!interruptOnPlay) null else launch {
                    while (true) { if (anyDeckPlaying()) { interrupted = true; decodeJob.cancel(); break }; delay(PRE_WATCH_MS) }
                }
                try { decodeJob.await() } catch (c: CancellationException) { if (interrupted) null else throw c } finally { watch?.cancel() }
            }
            if (interrupted || r == null || handle == 0L || written == 0L) {
                part.delete()
                if (handle != 0L) { bridge.trackRelease(handle); handle = 0L }
                return Decoded(0L, interrupted)
            }
            bridge.trackFinish(handle)
            wb.finish()
            if (r.complete && !truncated && moveReplacing(part, cache.pcm(key))) {
                cache.writeWave(key, DjWave(rate, written, wb.snapshot()))
                cache.trim(_state.value.loaded.mapNotNull { id -> entry(id)?.let(DjLibrary::cacheKey) }.toSet() + key)
            } else part.delete()
            val h = handle
            handle = 0L
            return Decoded(h, false)
        } catch (c: CancellationException) {
            part.delete()
            throw c
        } catch (t: Throwable) {
            part.delete()
            return Decoded(0L, false)
        } finally {
            if (handle != 0L) bridge.trackRelease(handle)
        }
    }

    /** Path of the decoded PCM of a library track (decoding it now if needed); null if it cannot be decoded. */
    suspend fun ensureDecoded(id: String): String? = kotlinx.coroutines.withContext(io) {
        val e = entry(id) ?: return@withContext null
        val f = cache.pcm(DjLibrary.cacheKey(e))
        if (f.exists()) { cache.touch(DjLibrary.cacheKey(e)); return@withContext f.path }
        val d = decodeToCache(e, interruptOnPlay = false)
        if (d.handle == 0L) return@withContext null
        bridge.trackRelease(d.handle)
        if (f.exists()) f.path else null
    }

    /** Cache key of a library track (stems are stored under the same key). */
    fun cacheKeyOf(id: String): String? = entry(id)?.let(DjLibrary::cacheKey)

    // ================================================================ library
    fun addFiles(uris: List<String>) {
        if (uris.isEmpty()) return
        scope.launch(io) { importUris(uris.map { it to null }) }
    }

    fun addFolder(tree: String) {
        scope.launch(io) {
            library.takePermission(tree, tree = true)
            edit { s -> if (tree in s.folders) s else s.copy(folders = s.folders + tree) }
            _import.value = DjImport(0, 0, "Lendo a pasta…")
            val docs = runCatching { library.listTree(tree, DjLibrary.MAX_TRACKS) }.getOrElse { emptyList() }
            if (docs.isEmpty()) { _import.value = null; notice("Nenhum arquivo de áudio na pasta"); return@launch }
            importUris(docs.map { it to tree })
        }
    }

    private suspend fun importUris(items: List<Pair<String, String?>>) = importMutex.withLock {
        val known = _state.value.library.map { it.id }.toHashSet()
        val batch = ArrayList<DjTrackEntry>()
        var added = 0
        var failed = 0
        fun flush() {
            if (batch.isEmpty()) return
            val b = batch.toList()
            batch.clear()
            edit { s -> s.copy(library = (s.library + b).take(DjLibrary.MAX_TRACKS)) }
        }
        try {
            for ((i, item) in items.withIndex()) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val (uri, folder) = item
                _import.value = DjImport(i, items.size, "Importando ${i + 1} de ${items.size}…")
                val id = DjLibrary.idFor(uri)
                if (id in known) continue
                if (known.size >= DjLibrary.MAX_TRACKS) { notice("Limite de ${DjLibrary.MAX_TRACKS} faixas na biblioteca"); break }
                if (folder == null) library.takePermission(uri, tree = false)
                val en = runCatching { library.describe(uri, folder) }.getOrNull()
                if (en == null) { failed++; continue }
                batch += en.copy(id = id, uri = uri, folder = folder, addedAt = clock() + i)  // keeps the picked order in "Recentes"
                known += id
                added++
                if (batch.size >= 25) flush()
            }
        } finally {
            flush()
            _import.value = null
        }
        notice(buildString {
            append(if (added == 1) "1 faixa adicionada" else "$added faixas adicionadas")
            if (failed > 0) append(" · $failed não puderam ser lidas")
        })
    }

    /** A file of the app (a mix recording) on a deck: added to the library as a normal track. */
    fun loadFile(path: String, title: String, durationMs: Long, d: Int): Boolean {
        val uri = "file://$path"
        val id = DjLibrary.idFor(uri)
        if (entry(id) == null) edit { s -> s.copy(library = s.library + DjTrackEntry(id, uri, title, "FX Studio", "", durationMs, addedAt = clock())) }
        return load(d, id)
    }

    fun removeTrack(id: String) {
        val e = entry(id) ?: return
        edit { s -> s.copy(library = s.library.filter { it.id != id }, marks = s.marks - id, history = s.history.filter { it != id }) }
        // Android's permission bookkeeping and the cache files are I/O: never on the UI thread (a
        // removal used to stall the list's scrolling for a moment).
        val drop = _loads.value.none { it.trackId == id }
        scope.launch(io) {
            if (e.folder == null) library.releasePermission(e.uri)
            if (drop) cache.delete(DjLibrary.cacheKey(e))
        }
    }

    /** Removes an imported folder and its tracks (the files stay on the phone). Tracks filed in from elsewhere only leave it. */
    fun removeFolder(tree: String) {
        val gone = _state.value.library.filter { it.folder == tree }.map { it.id }.toSet()
        edit { s ->
            s.copy(
                folders = s.folders - tree, folderNames = s.folderNames - tree,
                library = s.library.filter { it.id !in gone }.map { if (it.collection == tree) it.copy(collection = null) else it },
                marks = s.marks - gone, history = s.history.filter { it !in gone },
            )
        }
        scope.launch(io) { library.releasePermission(tree) }
    }

    // ---- folders of the user, names, filing ----

    /** Creates a folder; returns its key, or null for an empty name. */
    fun createFolder(name: String): String? {
        val n = name.trim().take(MAX_NAME)
        if (n.isEmpty()) return null
        var id: String
        synchronized(lock) {
            var k = 0
            do { id = "c" + clock().toString(36) + (if (k == 0) "" else k.toString()); k++ } while (_state.value.collections.any { it.id == id })
            val c = DjCollection(id, n, clock())
            _state.value = _state.value.copy(collections = _state.value.collections + c)
            persist(_state.value)
        }
        return id
    }

    /** Renames a folder of the user or an imported one (the real folder on the phone keeps its name). */
    fun renameFolder(key: String, name: String) {
        val n = name.trim().take(MAX_NAME)
        edit { s ->
            when {
                n.isEmpty() -> s
                s.collections.any { it.id == key } -> s.copy(collections = s.collections.map { if (it.id == key) it.copy(name = n) else it })
                key in s.folders -> s.copy(folderNames = s.folderNames + (key to n))
                else -> s
            }
        }
    }

    /** Deletes a folder of the user (its tracks stay in the library, loose) or removes an imported one with its tracks. */
    fun deleteFolder(key: String) {
        if (key in _state.value.folders) { removeFolder(key); return }
        edit { s ->
            s.copy(collections = s.collections.filter { it.id != key },
                library = s.library.map { if (it.collection == key) it.copy(collection = null) else it })
        }
    }

    /** Files tracks in a folder ([key]) or takes them out of any folder (null). Nothing is copied or moved on the phone. */
    fun moveTracks(ids: Collection<String>, key: String?) {
        val want = ids.toHashSet()
        if (want.isEmpty()) return
        edit { s ->
            if (key != null && !DjLibrary.isFolderKey(s, key)) return@edit s
            s.copy(library = s.library.map { e ->
                if (e.id !in want) e else e.copy(collection = when (key) { null -> ""; e.folder -> null; else -> key })
            })
        }
    }

    fun renameTrack(id: String, title: String) {
        val n = title.trim().take(MAX_NAME)
        if (n.isEmpty()) return
        edit { s -> s.copy(library = s.library.map { if (it.id == id) it.copy(title = n) else it }) }
        _loads.update { l -> l.map { if (it.trackId == id) it.copy(title = n) else it } }
    }

    // ---- send to a deck ----

    /** The deck a track can go to without cutting anything live: one that is not playing (an empty one first). Null: both play. */
    fun freeDeck(): Int? {
        val idle = (0 until DECKS).filter { !fresh(it).playing }
        if (idle.isEmpty()) return null
        idle.firstOrNull { _loads.value[it].trackId == null }?.let { return it }
        if (idle.size == 1) return idle[0]
        // both stopped with tracks: the one whose track was played longer ago (B on a tie)
        val last = { d: Int -> entry(_loads.value[d].trackId)?.lastPlayedAt ?: 0L }
        return if (last(0) < last(1)) 0 else 1
    }

    /** Swipe in the library: puts the track on the deck that is not playing. Returns that deck, or null (and says why). */
    fun loadOnFreeDeck(trackId: String): Int? {
        val e = entry(trackId) ?: return null
        val d = freeDeck()
        if (d == null) { notice("Os dois decks estão tocando: pare um para carregar"); return null }
        if (!load(d, trackId)) return null
        notice("“${e.title}” no deck ${if (d == 0) "A" else "B"}")
        return d
    }

    /** One-line state for the notification ("A ▶ Title · B ⏸"). */
    fun notificationText(): String {
        val l = _loads.value
        return (0 until DECKS).joinToString(" · ") { d ->
            val name = if (d == 0) "A" else "B"
            val t = l[d].title
            when {
                l[d].trackId == null -> "$name vazio"
                fresh(d).playing -> "$name ▶ $t"
                else -> "$name ⏸ $t"
            }
        }
    }

    companion object {
        const val PERF_PREFIX = "perf:"
        /** Pads of the free bank (MEUS) per deck: two pages of 8 (SHIFT = the second page). */
        const val CUSTOM_PADS = 16
        const val DECKS = 2
        const val HOT_CUES = 8
        const val DUCK_DB = -12f
        const val MAX_NAME = 80
        /** Analysis version (DjAnalysis kDjAnalysisVersion): older results are recomputed on load. */
        const val PRE_WAIT_MS = 1500L
        const val PRE_WATCH_MS = 200L
        const val ANALYSIS_VERSION = 2  // 2: + musical key
        /** Audio under one jog turn (must match DjEngine::kFramesPerRevSeconds). */
        const val FRAMES_PER_REV_S = 1.8
        val PITCH_RANGES = floatArrayOf(0.08f, 0.16f, 0.5f)
        private const val MARK_SETTLE_NS = 30_000_000L
        private const val DEFER_MAX_NS = 3_000_000_000L
        private const val PUBLISH_NS = 150_000_000L
    }
}
