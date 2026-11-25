package com.fxstudio.app

import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.DesktopDjLibrary
import com.fxstudio.app.audio.DesktopDjOutputs
import com.fxstudio.app.audio.DesktopSampleDecoder
import com.fxstudio.app.audio.DesktopTrackDecoder
import com.fxstudio.app.audio.JavaSoundPreview
import com.fxstudio.app.audio.RuntimeState
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.desktop.DesktopMidi
import com.fxstudio.app.desktop.DesktopPaths
import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.DrumCatalog
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.midi.MidiController
import com.fxstudio.app.midi.MidiStore
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjFxCatalog
import com.fxstudio.app.state.DjRecorder
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DrumController
import com.fxstudio.app.state.DrumPoll
import com.fxstudio.app.state.DrumStore
import com.fxstudio.app.state.FileSampleStore
import com.fxstudio.app.studio.NativeStudioBridge
import com.fxstudio.app.studio.RemixController
import com.fxstudio.app.studio.RemixDrums
import com.fxstudio.app.studio.SfxController
import com.fxstudio.app.studio.SfxEntry
import com.fxstudio.app.studio.SoundLibrary
import com.fxstudio.app.studio.SoundStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Desktop dependency graph: the same controllers as the phone (com.fxstudio.app.AppGraph on Android)
 * for the DJ Mode, Library and Studio, wired to the Windows platform pieces. No Independent Mode,
 * capture or Validation Lab on the desktop.
 */
class AppGraph(private val paths: DesktopPaths = DesktopPaths.default()) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Declared before the controllers: their lambdas read it during construction (see the Android graph).
    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()
    val nativeOk = NativeEngine.load()
    val catalog: Catalog = if (nativeOk) Catalog.parse(NativeEngine.nativeCatalog()) else Catalog(1, emptyList())
    val drumCatalog: DrumCatalog = if (nativeOk) DrumCatalog.parse(NativeEngine.nativeDrumCatalog()) else DrumCatalog.EMPTY
    private val data = paths.data
    private val drumStore = DrumStore(File(data, "drums.json"), scope)
    val drums = DrumController(drumCatalog, catalog, NativeDrumBridge, drumStore.load(), drumStore::save, FileSampleStore(File(data, "samples")))
    private val _drumPoll = MutableStateFlow(DrumPoll())
    val drumPoll: StateFlow<DrumPoll> = _drumPoll.asStateFlow()

    // ---- DJ Mode ----
    private val djStore = DjStore(File(data, "dj.json"), scope)
    val dj: DjController = DjController(
        bridge = NativeDjBridge,
        initial = djStore.load(),
        persist = djStore::save,
        decoder = DesktopTrackDecoder(),
        library = DesktopDjLibrary(),
        cache = DjCache(File(paths.cache, "dj")),
        scope = scope,
        engineRunning = { AudioRuntime.state.value.let { it.running && it.source == SourceKind.DJ } },
        startEngine = { startSource(SourceKind.DJ) },
        fxCatalog = DjFxCatalog(catalog, drumCatalog).takeIf { !it.isEmpty },
        setDrumGlobal = { id, v -> drumCatalog.global(id).let { i -> if (i >= 0) NativeDrumBridge.setGlobal(i, v) } },
        outputs = DesktopDjOutputs(),
        onBluetooth = { false },
        outputLatencyS = { status.value.outputLatencyMs.toDouble().coerceAtLeast(0.0) / 1000.0 },
    )
    private val midiStore = MidiStore(File(data, "midi.json"))
    private var midiRef: MidiController? = null
    val midi: MidiController = MidiController(dj, midiStore.load(), midiStore::save,
        ports = DesktopMidi { dev, b, o, n -> midiRef?.onBytes(dev, b, o, n) },
        post = { block -> scope.launch { block() } },
        samplerPad = { pad, on -> if (on) NativeDrumBridge.trigger(pad, 1f) else NativeDrumBridge.release(pad) },
        sfxPad = { pad, on -> if (pad < 0) sfx.stopAll() else if (on) sfx.trigger(pad) else sfx.release(pad) },
    ).also { midiRef = it }

    // ---- Studio (Sound Packs + Remix) ----
    private val soundStore = SoundStore(File(data, "sounds.json"))
    val sounds = SoundLibrary(NativeStudioBridge, soundStore.load(), soundStore::save, File(data, "sounds/user"), JavaSoundPreview(), scope,
        toPad = { name, audio, pad -> drums.importSample(name, audio, pad) },
        readWav = { f -> runCatching { DesktopSampleDecoder.decode(f, SoundLibrary.MAX_IMPORT_S) }.getOrNull() },
        sampleRate = { status.value.sampleRate.takeIf { it > 0 } ?: 48000 },
        sfxCatalog = if (nativeOk) SfxEntry.parse(NativeStudioBridge.sfxCatalog()) else emptyList())
    private val sfxFile = File(data, "sfx.json")
    val sfx = SfxController(NativeStudioBridge, sounds, SfxController.load(sfxFile),
        { s -> scope.launch(Dispatchers.IO) { SfxController.save(sfxFile, s) } }, scope)
    val djRecorder = DjRecorder(NativeDjBridge, paths.recordings)
    val remix = RemixController(NativeStudioBridge, NativeDjBridge, dj, File(paths.cache, "stems"), paths.recordings, scope,
        drums = object : RemixDrums {
            override fun patterns() = drums.state.value.patterns.map { it.id to it.name }
            override fun loadPattern(id: String) = drums.loadPattern(id)
            override fun setFollowClock(on: Boolean) {
                val v = if (on) 1f else if (dj.state.value.sampler.syncMachine) 1f else 0f
                drumCatalog.global("sync_deck").let { i -> if (i >= 0) NativeDrumBridge.setGlobal(i, v) }
            }
            override fun play() = drums.play()
            override fun stop() = drums.stop()
        },
        fxIndex = { id -> dj.fxCatalog?.chainIndex(id)?.takeIf { it >= 0 } },
        startEngine = { startSource(SourceKind.STUDIO) },
        engineRunning = { AudioRuntime.state.value.let { it.running && it.source == SourceKind.STUDIO } })
    /** The Studio tab is shown (fast poll of the remix and loops). */
    val studioVisible = MutableStateFlow(false)
    /** The DJ tab is shown. */
    val djVisible = MutableStateFlow(false)

    // ---- audio engine (no service on the desktop: the window owns it) ----
    @Synchronized fun startSource(kind: SourceKind) {
        if (!nativeOk) { AudioRuntime.update(RuntimeState(error = "Biblioteca nativa (fxstudio.dll) não carregou")); return }
        val cur = AudioRuntime.state.value
        if (cur.running && cur.source == kind) return
        if (cur.running) leave(cur.source)
        val source = when (kind) {
            SourceKind.DJ -> NativeEngine.SOURCE_DJ
            SourceKind.STUDIO -> NativeEngine.SOURCE_STUDIO
            SourceKind.PADS -> NativeEngine.SOURCE_PADS
            SourceKind.TEST -> NativeEngine.SOURCE_TEST
        }
        val rc = NativeEngine.nativeStart(source, 0)
        AudioRuntime.update(if (rc == 0) RuntimeState(running = true, source = kind, startedAtMs = System.currentTimeMillis())
            else RuntimeState(error = "Falha ao abrir a saída de áudio (WASAPI $rc). Confira o dispositivo de saída do Windows."))
    }

    @Synchronized fun stopEngine() {
        val cur = AudioRuntime.state.value
        if (cur.running) leave(cur.source)
        if (nativeOk) NativeEngine.nativeStop()
        AudioRuntime.update(RuntimeState())
    }

    private fun leave(src: SourceKind?) {
        runCatching { drums.stop() }
        runCatching { djRecorder.stop() }  // a recording is always finalised
        if (src == SourceKind.DJ) runCatching { dj.pauseAll() }
        if (src == SourceKind.STUDIO) runCatching { remix.onEngineStopped() }
    }

    fun shutdown() {
        stopEngine()
        runCatching { sounds.stopPreview() }
    }

    init {
        sfx.pushAll()  // only now: every property of the graph is initialised
        if (nativeOk && drumCatalog.limits.sampleSlots > 0) scope.launch(Dispatchers.IO) { drums.loadStoredSamples() }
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
            while (true) {
                if (nativeOk) {
                    NativeEngine.nativeStatus(buf)
                    _status.value = EngineStatus.from(buf)
                    val src = AudioRuntime.state.value.source
                    if (djVisible.value || src == SourceKind.DJ)
                        launch(Dispatchers.Main) { dj.poll(); djRecorder.poll()?.let { dj.showMessage(it) }; sounds.poll(); sfx.poll() }
                    if (studioVisible.value || src == SourceKind.STUDIO)
                        launch(Dispatchers.Main) { remix.poll(); djRecorder.poll()?.let { remix.showMessage(it) } }
                    if (!drumCatalog.isEmpty) {
                        NativeEngine.nativeDrumPoll(drumBuf)
                        val dp = DrumPoll.from(drumBuf, maxPads)
                        if (dp != _drumPoll.value) { _drumPoll.value = dp; launch(Dispatchers.Main) { drums.onPoll(dp) } }
                    }
                }
                delay(if (_status.value.running || djVisible.value || studioVisible.value) 50 else 500)
            }
        }
    }
}
