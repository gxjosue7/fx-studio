package com.fxstudio.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import androidx.core.content.ContextCompat
import com.fxstudio.app.audio.AndroidDjLibrary
import com.fxstudio.app.audio.AndroidDjOutputs
import com.fxstudio.app.midi.AndroidMidi
import com.fxstudio.app.midi.MidiController
import com.fxstudio.app.midi.MidiPorts
import com.fxstudio.app.midi.MidiStore
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.DjAudioFocus
import com.fxstudio.app.audio.MediaCodecTrackDecoder
import com.fxstudio.app.audio.PlaybackMonitor
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.audio.TrackDecoder
import com.fxstudio.app.audio.RouteMonitor
import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.DrumCatalog
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.engine.PadCatalog
import com.fxstudio.app.sessionfx.AudioSessionReceiver
import com.fxstudio.app.sessionfx.DirectFxEngine
import com.fxstudio.app.state.AppMode
import com.fxstudio.app.state.DjBridge
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjFxCatalog
import com.fxstudio.app.state.DjRecorder
import com.fxstudio.app.audio.RecordingExport
import com.fxstudio.app.state.DjLibrarySource
import com.fxstudio.app.state.DjOutputs
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DrumBridge
import com.fxstudio.app.state.DrumController
import com.fxstudio.app.state.DrumPoll
import com.fxstudio.app.state.DrumStore
import com.fxstudio.app.state.FileSampleStore
import com.fxstudio.app.state.EngineBridge
import com.fxstudio.app.state.FxController
import com.fxstudio.app.state.PresetRepository
import com.fxstudio.app.state.StateStore
import com.fxstudio.app.validation.LabEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

class FxStudioApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        // Runtime receivers: implicit broadcasts reach them while the process is alive (manifest
        // receivers no longer get most implicit broadcasts since Android 8).
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, AudioSessionReceiver(), filter, ContextCompat.RECEIVER_EXPORTED)
        // Output fell back to the phone speaker (Bluetooth/headphones disconnected): system broadcast.
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { graph.onBecomingNoisy() }
        }, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}

object NativeBridge : EngineBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun setEnabled(slot: Int, on: Boolean) = ok { NativeEngine.nativeSetEnabled(slot, on) }
    override fun setIntensity(slot: Int, value: Float) = ok { NativeEngine.nativeSetIntensity(slot, value) }
    override fun setParam(slot: Int, param: Int, value: Float) = ok { NativeEngine.nativeSetParam(slot, param, value) }
    override fun setOrder(order: IntArray) = ok { NativeEngine.nativeSetOrder(order) }
    override fun setGlobal(id: Int, value: Float) = ok { NativeEngine.nativeSetGlobal(id, value) }
    override fun allOff() = ok { NativeEngine.nativeAllOff() }
    override fun padConfigure(pad: Int) = ok { NativeEngine.nativePadConfigure(pad) }
    override fun padSetSource(pad: Int, source: Int) = ok { NativeEngine.nativePadSetSource(pad, source) }
    override fun padSetSourceParam(pad: Int, index: Int, value: Float) = ok { NativeEngine.nativePadSetSourceParam(pad, index, value) }
    override fun padSetEffectParam(pad: Int, index: Int, value: Float) = ok { NativeEngine.nativePadSetEffectParam(pad, index, value) }
    override fun padSetIntensity(pad: Int, value: Float) = ok { NativeEngine.nativePadSetIntensity(pad, value) }
    override fun padSetGain(pad: Int, db: Float) = ok { NativeEngine.nativePadSetGain(pad, db) }
    override fun padSetHold(pad: Int, hold: Boolean) = ok { NativeEngine.nativePadSetHold(pad, hold) }
    override fun padTrigger(pad: Int) = ok { NativeEngine.nativePadTrigger(pad) }
    override fun padRelease(pad: Int) = ok { NativeEngine.nativePadRelease(pad) }
    override fun padStopAll(cutTails: Boolean) = ok { NativeEngine.nativePadStopAll(cutTails) }
}

object NativeDrumBridge : DrumBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun setSound(pad: Int, sound: Int) = ok { NativeEngine.nativeDrumSetSound(pad, sound) }
    override fun setParam(pad: Int, param: Int, value: Float) = ok { NativeEngine.nativeDrumSetParam(pad, param, value) }
    override fun trigger(pad: Int, velocity: Float) = ok { NativeEngine.nativeDrumTrigger(pad, velocity) }
    override fun release(pad: Int) = ok { NativeEngine.nativeDrumRelease(pad) }
    override fun stopAll() = ok { NativeEngine.nativeDrumStopAll() }
    override fun resetPadStates() = ok { NativeEngine.nativeDrumResetPadStates() }
    override fun perform(action: Int, velocity: Float) = ok { NativeEngine.nativeDrumPerform(action, velocity) }
    override fun setSlot(target: Int, slot: Int, effect: Int): Boolean = !NativeEngine.loaded || NativeEngine.nativeDrumSetSlot(target, slot, effect)
    override fun setSlotEnabled(target: Int, slot: Int, on: Boolean) = ok { NativeEngine.nativeDrumSetSlotEnabled(target, slot, on) }
    override fun setSlotMix(target: Int, slot: Int, mix: Float) = ok { NativeEngine.nativeDrumSetSlotMix(target, slot, mix) }
    override fun setSlotParam(target: Int, slot: Int, param: Int, value: Float) = ok { NativeEngine.nativeDrumSetSlotParam(target, slot, param, value) }
    override fun setGlobal(id: Int, value: Float) = ok { NativeEngine.nativeDrumSetGlobal(id, value) }
    override fun setPattern(values: IntArray) = ok { NativeEngine.nativeDrumSetPattern(values) }
    override fun getPattern(out: IntArray) = ok { NativeEngine.nativeDrumGetPattern(out) }
    override fun setTrack(track: Int, mute: Boolean, solo: Boolean) = ok { NativeEngine.nativeDrumSetTrack(track, mute, solo) }
    override fun loadSample(slot: Int, data: FloatArray, frames: Int, channels: Int, sampleRate: Float): Boolean =
        !NativeEngine.loaded || NativeEngine.nativeDrumLoadSample(slot, data, frames, channels, sampleRate)
    override fun clearSample(slot: Int) = ok { NativeEngine.nativeDrumClearSample(slot) }
}

object NativeDjBridge : DjBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun trackCreate(path: String, sampleRate: Float, capacityFrames: Long): Long =
        if (NativeEngine.loaded) NativeEngine.nativeDjTrackCreate(path, sampleRate, capacityFrames) else 0L
    override fun trackOpen(path: String): Long = if (NativeEngine.loaded) NativeEngine.nativeDjTrackOpen(path) else 0L
    override fun trackAppend(handle: Long, data: ShortArray, frames: Int): Int =
        if (NativeEngine.loaded) NativeEngine.nativeDjTrackAppend(handle, data, frames) else 0
    override fun trackFinish(handle: Long) = ok { NativeEngine.nativeDjTrackFinish(handle) }
    override fun trackRelease(handle: Long) = ok { NativeEngine.nativeDjTrackRelease(handle) }
    override fun trackSetMarks(handle: Long, cue: Double, hotCues: DoubleArray) = ok { NativeEngine.nativeDjTrackSetMarks(handle, cue, hotCues) }
    override fun load(deck: Int, handle: Long) = ok { NativeEngine.nativeDjLoad(deck, handle) }
    override fun setParam(deck: Int, param: Int, value: Float) = ok { NativeEngine.nativeDjSetParam(deck, param, value) }
    override fun setGlobal(id: Int, value: Float) = ok { NativeEngine.nativeDjSetGlobal(id, value) }
    override fun command(deck: Int, cmd: Int, index: Int, value: Double) = ok { NativeEngine.nativeDjCommand(deck, cmd, index, value) }
    override fun pauseAll() = ok { NativeEngine.nativeDjPauseAll() }
    override fun collect() = ok { NativeEngine.nativeDjCollect() }
    override fun state(deck: Int, out: DoubleArray) = ok { NativeEngine.nativeDjState(deck, out) }
    override fun analyze(handle: Long, out: DoubleArray): Boolean = NativeEngine.loaded && NativeEngine.nativeDjAnalyze(handle, out)
    override fun setFx(target: Int, slot: Int, effect: Int): Boolean = !NativeEngine.loaded || NativeEngine.nativeDjSetFx(target, slot, effect)
    override fun setFxEnabled(target: Int, slot: Int, on: Boolean) = ok { NativeEngine.nativeDjSetFxEnabled(target, slot, on) }
    override fun setFxMix(target: Int, slot: Int, mix: Float) = ok { NativeEngine.nativeDjSetFxMix(target, slot, mix) }
    override fun setFxParam(target: Int, slot: Int, param: Int, value: Float) = ok { NativeEngine.nativeDjSetFxParam(target, slot, param, value) }
    override fun setSamplerGain(db: Float) = ok { NativeEngine.nativeDjSetSamplerGain(db) }
    override fun recStart(path: String): Int = if (NativeEngine.loaded) NativeEngine.nativeRecStart(path) else -38
    override fun recPause(on: Boolean) = ok { NativeEngine.nativeRecPause(on) }
    override fun recStop(): Long = if (NativeEngine.loaded) NativeEngine.nativeRecStop() else 0L
    override fun recCancel() = ok { NativeEngine.nativeRecCancel() }
    override fun recStatus(out: LongArray) = ok { NativeEngine.nativeRecStatus(out) }
}

/** Manual dependency graph (small app: no DI framework needed). */
class AppGraph(
    app: Application,
    catalogOverride: Catalog? = null,
    padsOverride: PadCatalog? = null,
    drumsOverride: DrumCatalog? = null,
    drumBridgeOverride: DrumBridge? = null,
    djBridgeOverride: DjBridge? = null,
    djDecoderOverride: TrackDecoder? = null,
    djLibraryOverride: DjLibrarySource? = null,
    djOutputsOverride: DjOutputs? = null,
    midiPortsOverride: MidiPorts? = null,
    studioBridgeOverride: com.fxstudio.app.studio.StudioBridge? = null,
    previewOverride: com.fxstudio.app.studio.SoundPreview? = null,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Declared first: lambdas handed to the controllers below read it (a property declared later is still null
    // while the constructor runs — the 1.5.0/1.5.1 startup crash).
    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()
    val nativeOk = NativeEngine.load()
    val catalog: Catalog = catalogOverride ?: if (nativeOk) Catalog.parse(NativeEngine.nativeCatalog()) else Catalog(1, emptyList())
    val padCatalog: PadCatalog = padsOverride ?: if (nativeOk) PadCatalog.parse(NativeEngine.nativePadCatalog()) else PadCatalog.EMPTY
    private val store = StateStore(File(app.filesDir, "state.json"), scope)
    val controller = FxController(catalog, NativeBridge, store.load(), store::save, padCatalog)
    val presets = PresetRepository(File(app.filesDir, "presets.json"))
    val routes = RouteMonitor(app)
    val playback = PlaybackMonitor(app)
    val direct = DirectFxEngine(scope)
    val drumCatalog: DrumCatalog = drumsOverride ?: if (nativeOk) DrumCatalog.parse(NativeEngine.nativeDrumCatalog()) else DrumCatalog.EMPTY
    private val drumStore = DrumStore(File(app.filesDir, "drums.json"), scope)
    val drums = DrumController(drumCatalog, catalog, drumBridgeOverride ?: NativeDrumBridge, drumStore.load(), drumStore::save,
        FileSampleStore(File(app.filesDir, "samples")))
    private val _drumPoll = MutableStateFlow(DrumPoll())
    /** Native drum engine snapshot (current step, pad levels, trigger counters). */
    val drumPoll: StateFlow<DrumPoll> = _drumPoll.asStateFlow()

    // ---- DJ Mode ----
    private val djStore = DjStore(File(app.filesDir, "dj.json"), scope)
    /** Audio focus of the DJ Mode (Spotify pauses); requested by the service when the DJ source starts. */
    val djFocus = DjAudioFocus(app) { change -> scope.launch { dj.onFocusChange(change) } }
    private val djBridge: DjBridge = djBridgeOverride ?: NativeDjBridge
    private val drumBridge: DrumBridge = drumBridgeOverride ?: NativeDrumBridge
    val dj: DjController = DjController(
        bridge = djBridge,
        initial = djStore.load(),
        persist = djStore::save,
        decoder = djDecoderOverride ?: MediaCodecTrackDecoder(app),
        library = djLibraryOverride ?: AndroidDjLibrary(app),
        cache = DjCache(File(app.cacheDir, "dj")),
        scope = scope,
        requestFocus = { djFocus.request() },
        engineRunning = { AudioRuntime.state.value.let { it.running && it.source == SourceKind.DJ } },
        startEngine = { requestDjEngine() },
        fxCatalog = DjFxCatalog(catalog, drumCatalog).takeIf { !it.isEmpty },
        setDrumGlobal = { id, v -> drumCatalog.global(id).let { i -> if (i >= 0) drumBridge.setGlobal(i, v) } },
        outputs = djOutputsOverride ?: AndroidDjOutputs(app) { scope.launch { dj.onOutputDevicesChanged() } },
        onBluetooth = { routes.route.value.bluetooth },
        outputLatencyS = { status.value.outputLatencyMs.toDouble().coerceAtLeast(0.0) / 1000.0 },
    )
    /** MIDI controllers (USB / Bluetooth LE) mapped to the DJ Mode. */
    private val midiStore = MidiStore(File(app.filesDir, "midi.json"))
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var midiRef: MidiController? = null
    val midi: MidiController = MidiController(dj, midiStore.load(), midiStore::save,
        ports = midiPortsOverride ?: AndroidMidi(app) { dev, b, o, n -> midiRef?.onBytes(dev, b, o, n) },
        post = { block -> mainHandler.post(block) },
        samplerPad = { pad, on -> if (on) drumBridge.trigger(pad, 1f) else drumBridge.release(pad) },
        sfxPad = { pad, on -> if (pad < 0) sfx.stopAll() else if (on) sfx.trigger(pad) else sfx.release(pad) },
    ).also { midiRef = it }
    // ---- Studio (Sound Packs + Remix) ----
    private val soundStore = com.fxstudio.app.studio.SoundStore(File(app.filesDir, "sounds.json"))
    private val studioBridge: com.fxstudio.app.studio.StudioBridge = studioBridgeOverride ?: com.fxstudio.app.studio.NativeStudioBridge
    val sounds = com.fxstudio.app.studio.SoundLibrary(studioBridge, soundStore.load(), soundStore::save, File(app.filesDir, "sounds/user"),
        previewOverride ?: com.fxstudio.app.studio.AudioTrackPreview(), scope,
        toPad = { name, audio, pad -> drums.importSample(name, audio, pad) },
        readWav = { f -> runCatching { com.fxstudio.app.audio.SampleDecoder.parseWav(f.readBytes(), com.fxstudio.app.studio.SoundLibrary.MAX_IMPORT_S) }.getOrNull() },
        sampleRate = { status.value.sampleRate.takeIf { it > 0 } ?: 48000 },
        sfxCatalog = com.fxstudio.app.studio.SfxEntry.parse(studioBridge.sfxCatalog()))
    /** DJ Sound FX bank (16 pads over the music), saved in sfx.json. */
    private val sfxFile = File(app.filesDir, "sfx.json")
    val sfx = com.fxstudio.app.studio.SfxController(studioBridge, sounds, com.fxstudio.app.studio.SfxController.load(sfxFile),
        { s -> scope.launch(Dispatchers.IO) { com.fxstudio.app.studio.SfxController.save(sfxFile, s) } }, scope)
    val remix = com.fxstudio.app.studio.RemixController(studioBridge, djBridge, dj, File(app.filesDir, "stems"), RecordingExport.dir(app), scope,
        drums = object : com.fxstudio.app.studio.RemixDrums {
            override fun patterns() = drums.state.value.patterns.map { it.id to it.name }
            override fun loadPattern(id: String) = drums.loadPattern(id)
            override fun setFollowClock(on: Boolean) {
                val v = if (on) 1f else if (dj.state.value.sampler.syncMachine) 1f else 0f
                drumCatalog.global("sync_deck").let { i -> if (i >= 0) drumBridge.setGlobal(i, v) }
            }
            override fun play() = drums.play()
            override fun stop() = drums.stop()
        },
        fxIndex = { id -> dj.fxCatalog?.chainIndex(id)?.takeIf { it >= 0 } },
        startEngine = { requestStudioEngine() },
        engineRunning = { AudioRuntime.state.value.let { it.running && it.source == SourceKind.STUDIO } })
    /** Set by MainActivity: starts the Studio engine (service). */
    @Volatile var requestStudioEngineHandler: (() -> Unit)? = null
    fun requestStudioEngine() { requestStudioEngineHandler?.invoke() }
    /** The Studio tab is shown (fast poll of the remix and loops). */
    val studioVisible = MutableStateFlow(false)

    /** DJ mix recordings (WAV of the final DJ output). */
    val djRecorder = DjRecorder(djBridge, RecordingExport.dir(app))
    /** The DJ screen is shown (landscape, full screen). */
    val djVisible = MutableStateFlow(false)
    /** Orientation before the DJ Mode (restored on exit; survives Activity re-creation). */
    @Volatile var orientationBeforeDj: Int? = null
    /** Set by MainActivity: starts the DJ engine (service). */
    @Volatile var requestDjEngineHandler: (() -> Unit)? = null
    fun requestDjEngine() { requestDjEngineHandler?.invoke() }

    val lab = LabEngine(app, controller, direct, routes, playback, drums, uiVisible = { uiVisible },
        djLab = com.fxstudio.app.validation.DjLab(app, dj, djRecorder, drums, focusHeld = { djFocus.held }, uiVisible = { uiVisible },
            status = { _status.value }, startEngine = { requestDjEngine() }, routeLabel = { routes.route.value.label }))

    private val _slots = MutableStateFlow(IntArray(catalog.effects.size))
    val slotStates: StateFlow<IntArray> = _slots.asStateFlow()
    private val padCount = padCatalog.firstSourcePad + padCatalog.sources.size
    private val _padStates = MutableStateFlow(IntArray(padCount))
    /** Native pad states (0 idle, 1 playing, 2 tail), indexed like FxController.padIndex(). */
    val padStates: StateFlow<IntArray> = _padStates.asStateFlow()

    /** POST_NOTIFICATIONS granted and channel not blocked (updated by MainActivity.onResume). */
    val notificationsVisible = MutableStateFlow(true)

    @Volatile var uiVisible = false
    /** Set by MainActivity: starts the Independent Mode engine (handles permissions/service). */
    @Volatile var requestPadsEngineHandler: (() -> Unit)? = null
    fun requestPadsEngine() { requestPadsEngineHandler?.invoke() }
    private var warmUp: Job? = null

    init {
        sfx.pushAll()  // only now: every property of the graph is initialised
        if (nativeOk && drumCatalog.limits.sampleSlots > 0) scope.launch(Dispatchers.IO) { drums.loadStoredSamples() }
        // PLAY pressed while the DJ engine was starting is delivered once the stream runs.
        scope.launch {
            var wasDj = false
            AudioRuntime.state.collect { r ->
                val isDj = r.running && r.source == SourceKind.DJ
                if (isDj && !wasDj) dj.onEngineStarted()
                wasDj = isDj
            }
        }
        scope.launch(Dispatchers.Default) {
            val maxPads = drumCatalog.limits.maxPads
            val drumBuf = FloatArray(6 + 3 * maxPads)
            val buf = FloatArray(EngineStatus.SIZE)
            val slots = IntArray(catalog.effects.size)
            val pads = IntArray(padCount)
            while (true) {
                if (nativeOk) {
                    NativeEngine.nativeStatus(buf)
                    val s = EngineStatus.from(buf)
                    _status.value = s
                    routes.updateFromStream(if (s.running) s.deviceId else -1)
                    NativeEngine.nativeSlotStates(slots)
                    if (!slots.contentEquals(_slots.value)) _slots.value = slots.copyOf()
                    if (padCount > 0) {
                        NativeEngine.nativePadStates(pads)
                        if (!pads.contentEquals(_padStates.value)) _padStates.value = pads.copyOf()
                    }
                    val djActive = djVisible.value || AudioRuntime.state.value.source == SourceKind.DJ
                    if (djActive) launch(Dispatchers.Main) { dj.poll(); djRecorder.poll()?.let { dj.showMessage(it) }; sounds.poll(); sfx.poll() }
                    val studioActive = studioVisible.value || AudioRuntime.state.value.source == SourceKind.STUDIO
                    if (studioActive) launch(Dispatchers.Main) { remix.poll(); djRecorder.poll()?.let { remix.showMessage(it) } }
                    if (!drumCatalog.isEmpty) {
                        NativeEngine.nativeDrumPoll(drumBuf)
                        val dp = DrumPoll.from(drumBuf, maxPads)
                        if (dp != _drumPoll.value) {
                            _drumPoll.value = dp
                            launch(Dispatchers.Main) { drums.onPoll(dp) }
                        }
                    }
                }
                // Fast refresh only while the UI is visible (meters/LEDs); slow otherwise (battery).
                delay(if (uiVisible && (_status.value.running || djVisible.value || studioVisible.value)) 50 else 600)
            }
        }
    }

    /**
     * Pre-creates the effect instance of every effect pad in the background so the first press of a
     * pad never pays the allocation cost on the UI thread.
     */
    fun warmUpPads() {
        if (!nativeOk || warmUp?.isActive == true) return
        warmUp = scope.launch(Dispatchers.Default) {
            for (ep in padCatalog.effectPads) NativeEngine.nativePadConfigure(ep.slot)
        }
    }

    fun onBecomingNoisy() {
        dj.onBecomingNoisy()  // DJ decks never continue on the phone speaker
        val s = controller.settings.value
        if (s.appMode == AppMode.INDEPENDENT && s.stopOnNoisy && nativeOk) {
            NativeEngine.nativePadStopAll(true)
            drums.stop()
            NativeEngine.nativeDrumStopAll()
        }
    }
}

val Context.graph: AppGraph get() = (applicationContext as FxStudioApp).graph
