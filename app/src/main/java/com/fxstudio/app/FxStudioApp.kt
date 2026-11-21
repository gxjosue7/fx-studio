package com.fxstudio.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import androidx.core.content.ContextCompat
import com.fxstudio.app.audio.PlaybackMonitor
import com.fxstudio.app.audio.RouteMonitor
import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.engine.PadCatalog
import com.fxstudio.app.sessionfx.AudioSessionReceiver
import com.fxstudio.app.sessionfx.DirectFxEngine
import com.fxstudio.app.state.AppMode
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

/** Manual dependency graph (small app: no DI framework needed). */
class AppGraph(app: Application, catalogOverride: Catalog? = null, padsOverride: PadCatalog? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val nativeOk = NativeEngine.load()
    val catalog: Catalog = catalogOverride ?: if (nativeOk) Catalog.parse(NativeEngine.nativeCatalog()) else Catalog(1, emptyList())
    val padCatalog: PadCatalog = padsOverride ?: if (nativeOk) PadCatalog.parse(NativeEngine.nativePadCatalog()) else PadCatalog.EMPTY
    private val store = StateStore(File(app.filesDir, "state.json"), scope)
    val controller = FxController(catalog, NativeBridge, store.load(), store::save, padCatalog)
    val presets = PresetRepository(File(app.filesDir, "presets.json"))
    val routes = RouteMonitor(app)
    val playback = PlaybackMonitor(app)
    val direct = DirectFxEngine(scope)
    val lab = LabEngine(app, controller, direct, routes, playback)

    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()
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
        scope.launch(Dispatchers.Default) {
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
                }
                // Fast refresh only while the UI is visible (meters/LEDs); slow otherwise (battery).
                delay(if (uiVisible && _status.value.running) 50 else 600)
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
        val s = controller.settings.value
        if (s.appMode == AppMode.INDEPENDENT && s.stopOnNoisy && nativeOk) NativeEngine.nativePadStopAll(true)
    }
}

val Context.graph: AppGraph get() = (applicationContext as FxStudioApp).graph
