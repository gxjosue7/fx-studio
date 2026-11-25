package com.fxstudio.app.studio

import com.fxstudio.app.state.DjBridge
import com.fxstudio.app.state.DjController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.CoroutineContext

enum class Stem(val label: String) { VOCALS("Vocal"), DRUMS("Bateria"), BASS("Baixo"), OTHER("Outros") }

data class StemSettings(val gainDb: Float = 0f, val mute: Boolean = false, val solo: Boolean = false,
                        val fxId: String? = null, val fxOn: Boolean = false, val fxMix: Float = 1f)

data class RemixState(
    val trackId: String? = null,
    val title: String = "",
    val bpm: Float = 0f,
    val firstBeat: Double = 0.0,
    /** 0 = not separated, 0..1 separating, 1 = stems ready */
    val progress: Float = 0f,
    val separating: Boolean = false,
    val stemsReady: Boolean = false,
    val preparing: Boolean = false,
    val error: String? = null,
    val stems: List<StemSettings> = List(4) { StemSettings() },
    val targetBpm: Float = 0f,
    val keyLock: Boolean = true,
    /** Drum stem muted and the Drum Machine playing on the remix clock. */
    val replaceDrums: Boolean = false,
    val drumPattern: String? = null,
    val volumeDb: Float = 0f,
    // live
    val playing: Boolean = false,
    val position: Double = 0.0,
    val length: Double = 0.0,
    val rate: Float = 1f,
)

/** The Drum Machine as the remix needs it (DrumController on the phone, fake in tests). */
interface RemixDrums {
    fun patterns(): List<Pair<String, String>> = emptyList()   // id to name
    fun loadPattern(id: String) {}
    fun setFollowClock(on: Boolean) {}
    fun play() {}
    fun stop() {}
}

/**
 * Remix Studio: a library track → 4 stems (DSP separation, cached next to the track) → played in
 * lockstep with volume, mute/solo, one effect per stem, tempo (target BPM, key lock) and drum
 * replacement: the drum stem is muted and the Drum Machine (same kits and patterns as the Drums
 * tab) plays on the remix's beat clock. Exports: each stem as WAV, the stem mix (gains/mute/solo,
 * no FX) as WAV offline, and the full result (FX + drums) in real time through the DJ recorder.
 */
class RemixController(
    private val bridge: StudioBridge,
    private val dj: DjBridge,
    private val library: DjController,
    private val stemsDir: File,
    private val exportDir: File,
    private val scope: CoroutineScope,
    private val io: CoroutineContext = Dispatchers.IO,
    private val drums: RemixDrums = object : RemixDrums {},
    /** Effects for the stem FX slots: id → engine chain index (null = unknown). */
    private val fxIndex: (String) -> Int? = { null },
    private val startEngine: () -> Unit = {},
    private val engineRunning: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow(RemixState())
    val state: StateFlow<RemixState> = _state.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private var job: Job? = null
    private var mixHandle = 0L
    private val stemHandles = LongArray(4)
    private val buf = DoubleArray(6)

    fun consumeMessage() { _message.value = null }
    fun showMessage(text: String) { _message.value = text }
    private fun update(f: (RemixState) -> RemixState) { _state.value = f(_state.value) }

    // v2 = two-stage HPSS (1.5.1): stems made by the old separator are not reused
    private fun stemFiles(key: String) = Stem.entries.map { File(File(File(stemsDir, key), STEMS_VERSION), "${it.name.lowercase()}.pcm") }

    /** Opens a library track: decodes it if needed and loads the stems if they were separated before. */
    fun open(trackId: String) {
        val e = library.entry(trackId) ?: return
        job?.cancel()
        bridge.remixPlay(false)
        releaseHandles()
        _state.value = RemixState(trackId = trackId, title = e.title, bpm = e.bpm, firstBeat = e.firstBeat, targetBpm = e.bpm, preparing = true,
            keyLock = _state.value.keyLock, drumPattern = _state.value.drumPattern)
        job = scope.launch {
            val path = library.ensureDecoded(trackId)
            if (path == null) { update { it.copy(preparing = false, error = "Não foi possível decodificar a faixa") }; return@launch }
            mixHandle = withContext(io) { dj.trackOpen(path) }
            if (mixHandle == 0L) { update { it.copy(preparing = false, error = "Cache da faixa inválido") }; return@launch }
            val key = library.cacheKeyOf(trackId) ?: return@launch
            val ready = openStems(key)
            pushLoad()
            pushAll()
            update { it.copy(preparing = false, stemsReady = ready, progress = if (ready) 1f else 0f) }
            // the controls of vocal / drums / bass only make sense with stems: separate right away
            if (!ready) separate()
        }
    }

    private suspend fun openStems(key: String): Boolean = withContext(io) {
        val files = stemFiles(key)
        if (!files.all { it.exists() }) return@withContext false
        val hs = files.map { dj.trackOpen(it.path) }
        if (hs.any { it == 0L }) { hs.filter { it != 0L }.forEach(dj::trackRelease); files.forEach { it.delete() }; return@withContext false }
        hs.forEachIndexed { i, h -> stemHandles[i] = h }
        true
    }

    private fun pushLoad() = bridge.remixLoad(mixHandle, if (stemHandles.all { it != 0L }) stemHandles.copyOf() else null)

    /** Separates the open track into 4 stems (background, with progress; cancel with [cancelSeparation]). */
    fun separate() {
        val s = _state.value
        val id = s.trackId ?: return
        if (s.separating || s.stemsReady || mixHandle == 0L) return
        val key = library.cacheKeyOf(id) ?: return
        update { it.copy(separating = true, progress = 0f, error = null) }
        job = scope.launch {
            val files = stemFiles(key)
            files.first().parentFile?.mkdirs()
            val poll = launch { while (true) { update { it.copy(progress = bridge.stemProgress().coerceIn(0f, 0.999f)) }; delay(200) } }
            val ok = try { withContext(io) { bridge.stemSeparate(mixHandle, files.map { it.path }.toTypedArray()) } } finally { poll.cancel() }
            if (!ok) {
                files.forEach { it.delete() }
                update { it.copy(separating = false, progress = 0f, error = "Separação cancelada ou sem espaço") }
                return@launch
            }
            val ready = openStems(key)
            pushLoad()
            pushAll()
            update { it.copy(separating = false, stemsReady = ready, progress = if (ready) 1f else 0f) }
            _message.value = if (ready) "Stems prontos" else "Falha ao abrir os stems"
        }
    }

    fun cancelSeparation() { if (_state.value.separating) bridge.stemCancel() }

    private fun releaseHandles() {
        bridge.remixLoad(0L, null)
        if (mixHandle != 0L) dj.trackRelease(mixHandle)
        mixHandle = 0L
        for (i in 0 until 4) { if (stemHandles[i] != 0L) dj.trackRelease(stemHandles[i]); stemHandles[i] = 0L }
        bridge.remixCollect()
    }

    // ------------------------------------------------------------------ mixer
    private fun stem(i: Int, f: (StemSettings) -> StemSettings) {
        if (i !in 0 until 4) return
        update { s -> s.copy(stems = s.stems.toMutableList().also { it[i] = f(it[i]) }) }
        pushStem(i)
    }

    /** Vocal / drums / bass exist only after the separation (before it, the whole track plays on "Outros"). */
    private fun needsStems(i: Int): Boolean {
        if (i == Stem.OTHER.ordinal || _state.value.stemsReady) return false
        _message.value = if (_state.value.separating) "Separando os stems (${(_state.value.progress * 100).toInt()}%): os canais funcionam quando terminar"
            else "Separe os stems primeiro"
        return true
    }
    fun setGain(i: Int, db: Float) { if (!needsStems(i)) stem(i) { it.copy(gainDb = db.coerceIn(-40f, 6f)) } }
    fun toggleMute(i: Int) { if (!needsStems(i)) stem(i) { it.copy(mute = !it.mute) } }
    fun toggleSolo(i: Int) { if (!needsStems(i)) stem(i) { it.copy(solo = !it.solo) } }
    fun setFx(i: Int, id: String?) {
        val idx = id?.let(fxIndex)
        if (id != null && idx == null) { _message.value = "Efeito indisponível"; return }
        if (!bridge.remixSetFx(i, idx ?: -1)) { _message.value = "Não foi possível carregar o efeito"; return }
        stem(i) { it.copy(fxId = id, fxOn = id != null) }
    }
    fun toggleFx(i: Int) = stem(i) { it.copy(fxOn = it.fxId != null && !it.fxOn) }
    fun setFxMix(i: Int, m: Float) = stem(i) { it.copy(fxMix = m.coerceIn(0f, 1f)) }

    private fun pushStem(i: Int) {
        val st = _state.value.stems[i]
        // drum replacement keeps the drum stem silent whatever its own mute says
        val mute = st.mute || (i == Stem.DRUMS.ordinal && _state.value.replaceDrums)
        bridge.remixSet(StudioBridge.R_GAIN, i, st.gainDb)
        bridge.remixSet(StudioBridge.R_MUTE, i, if (mute) 1f else 0f)
        bridge.remixSet(StudioBridge.R_SOLO, i, if (st.solo) 1f else 0f)
        bridge.remixSet(StudioBridge.R_FX_ON, i, if (st.fxOn) 1f else 0f)
        bridge.remixSet(StudioBridge.R_FX_MIX, i, st.fxMix)
    }

    private fun pushAll() {
        val s = _state.value
        bridge.remixSet(StudioBridge.R_GRID, 0, s.bpm, s.firstBeat)
        bridge.remixSet(StudioBridge.R_TARGET_BPM, 0, s.targetBpm)
        bridge.remixSet(StudioBridge.R_KEY_LOCK, 0, if (s.keyLock) 1f else 0f)
        bridge.remixSet(StudioBridge.R_VOLUME, 0, s.volumeDb)
        bridge.remixSet(StudioBridge.R_DRUMS, 0, if (s.replaceDrums) 1f else 0f)
        for (i in 0 until 4) pushStem(i)
    }

    /** Target tempo (0 or the track's BPM = original). Needs the track's BPM (grid) to change speed. */
    fun setTargetBpm(bpm: Float) {
        if (_state.value.bpm <= 0f && bpm > 0f) { _message.value = "A faixa não tem BPM: analise-a na biblioteca"; return }
        val v = if (bpm <= 0f) _state.value.bpm else bpm.coerceIn(40f, 220f)
        update { it.copy(targetBpm = v) }
        bridge.remixSet(StudioBridge.R_TARGET_BPM, 0, v)
    }
    fun setKeyLock(on: Boolean) { update { it.copy(keyLock = on) }; bridge.remixSet(StudioBridge.R_KEY_LOCK, 0, if (on) 1f else 0f) }
    fun setVolume(db: Float) { val v = db.coerceIn(-40f, 6f); update { it.copy(volumeDb = v) }; bridge.remixSet(StudioBridge.R_VOLUME, 0, v) }

    /**
     * Drum replacement: mutes the drum stem and plays the Drum Machine pattern on the remix clock
     * (it follows tempo changes and seeks). Requires the stems and the track's beat grid.
     */
    fun setReplaceDrums(on: Boolean, patternId: String? = _state.value.drumPattern) {
        val s = _state.value
        if (on && !s.stemsReady) { _message.value = "Separe os stems primeiro"; return }
        if (on && s.bpm <= 0f) { _message.value = "A faixa precisa de BPM e grade para a bateria seguir o tempo"; return }
        if (on) patternId?.let(drums::loadPattern)
        drums.setFollowClock(on)
        update { it.copy(replaceDrums = on, drumPattern = patternId) }
        bridge.remixSet(StudioBridge.R_DRUMS, 0, if (on) 1f else 0f)
        pushStem(Stem.DRUMS.ordinal)
        if (on && s.playing) drums.play() else if (!on) drums.stop()
    }

    fun drumPatterns() = drums.patterns()

    // ------------------------------------------------------------------ transport
    fun play() {
        if (mixHandle == 0L) return
        if (!engineRunning()) startEngine()
        bridge.remixPlay(true)
        if (_state.value.replaceDrums) drums.play()
        update { it.copy(playing = true) }
    }
    fun pause() {
        bridge.remixPlay(false)
        if (_state.value.replaceDrums) drums.stop()
        update { it.copy(playing = false) }
    }
    fun togglePlay() = if (_state.value.playing) pause() else play()
    fun seek(seconds: Double) = bridge.remixSeek(seconds.coerceAtLeast(0.0))

    /** The engine source changed or the user left (never keeps playing silently). */
    fun onEngineStopped() { if (_state.value.playing) pause() }

    fun poll() {
        bridge.remixState(buf)
        val f = buf[0].toInt()
        val playing = f and 4 != 0
        update { s ->
            val n = s.copy(position = buf[1], length = buf[2], rate = buf[3].toFloat(), playing = if (s.playing && !playing && buf[2] > 0 && buf[1] >= buf[2] - 0.05) false else s.playing)
            if (n == s) s else n
        }
    }

    // ------------------------------------------------------------------ export
    fun exportStems(done: (List<String>) -> Unit = {}) {
        val s = _state.value
        if (!s.stemsReady) { _message.value = "Separe os stems primeiro"; return }
        scope.launch {
            exportDir.mkdirs()
            val base = safeName(s.title)
            val out = withContext(io) {
                Stem.entries.mapNotNull { st ->
                    val f = File(exportDir, "${base}_${st.name.lowercase()}.wav")
                    if (bridge.trackToWav(stemHandles[st.ordinal], f.path)) f.path else null
                }
            }
            _message.value = if (out.size == 4) "4 stems exportados em ${exportDir.name}" else "Falha ao exportar (espaço?)"
            done(out)
        }
    }

    /** Stem mix as WAV (current gains, mute and solo; no FX, no drum machine). */
    fun exportMix(done: (String?) -> Unit = {}) {
        val s = _state.value
        if (!s.stemsReady) { _message.value = "Separe os stems primeiro"; return }
        val anySolo = s.stems.any { it.solo }
        val gains = FloatArray(4) { i ->
            val st = s.stems[i]
            val on = if (anySolo) st.solo else !st.mute && !(i == Stem.DRUMS.ordinal && s.replaceDrums)
            if (on) Math.pow(10.0, st.gainDb / 20.0).toFloat() else 0f
        }
        scope.launch {
            exportDir.mkdirs()
            val f = File(exportDir, "${safeName(s.title)}_remix.wav")
            val ok = withContext(io) { bridge.stemMixToWav(stemHandles.copyOf(), gains, f.path) }
            _message.value = if (ok) "Mix exportado: ${f.name}" else "Falha ao exportar o mix"
            done(if (ok) f.path else null)
        }
    }

    fun close() {
        job?.cancel()
        pause()
        if (_state.value.replaceDrums) setReplaceDrums(false)
        releaseHandles()
        _state.value = RemixState(keyLock = _state.value.keyLock)
    }

    companion object { const val STEMS_VERSION = "v2" }

    private fun safeName(t: String) = t.replace(Regex("[^A-Za-z0-9À-ÿ _-]"), "").trim().take(40).ifEmpty { "remix" }.replace(' ', '_')
}
