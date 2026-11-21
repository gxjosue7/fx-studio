package com.fxstudio.app

import android.app.Application
import android.content.Context
import android.content.IntentFilter
import android.media.audiofx.AudioEffect
import androidx.core.content.ContextCompat
import com.fxstudio.app.audio.PlaybackMonitor
import com.fxstudio.app.audio.RouteMonitor
import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.sessionfx.AudioSessionReceiver
import com.fxstudio.app.sessionfx.DirectFxEngine
import com.fxstudio.app.state.EngineBridge
import com.fxstudio.app.state.FxController
import com.fxstudio.app.state.PresetRepository
import com.fxstudio.app.state.StateStore
import com.fxstudio.app.validation.LabEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
        // Runtime receiver: implicit broadcasts reach it while the process is alive (manifest
        // receivers no longer get most implicit broadcasts since Android 8).
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, AudioSessionReceiver(), filter, ContextCompat.RECEIVER_EXPORTED)
    }
}

object NativeBridge : EngineBridge {
    override fun setEnabled(slot: Int, on: Boolean) { if (NativeEngine.loaded) NativeEngine.nativeSetEnabled(slot, on) }
    override fun setIntensity(slot: Int, value: Float) { if (NativeEngine.loaded) NativeEngine.nativeSetIntensity(slot, value) }
    override fun setParam(slot: Int, param: Int, value: Float) { if (NativeEngine.loaded) NativeEngine.nativeSetParam(slot, param, value) }
    override fun setOrder(order: IntArray) { if (NativeEngine.loaded) NativeEngine.nativeSetOrder(order) }
    override fun setGlobal(id: Int, value: Float) { if (NativeEngine.loaded) NativeEngine.nativeSetGlobal(id, value) }
    override fun allOff() { if (NativeEngine.loaded) NativeEngine.nativeAllOff() }
}

/** Manual dependency graph (small app: no DI framework needed). */
class AppGraph(app: Application, catalogOverride: Catalog? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val nativeOk = NativeEngine.load()
    val catalog: Catalog = catalogOverride ?: if (nativeOk) Catalog.parse(NativeEngine.nativeCatalog()) else Catalog(1, emptyList())
    private val store = StateStore(File(app.filesDir, "state.json"), scope)
    val controller = FxController(catalog, NativeBridge, store.load(), store::save)
    val presets = PresetRepository(File(app.filesDir, "presets.json"))
    val routes = RouteMonitor(app)
    val playback = PlaybackMonitor(app)
    val direct = DirectFxEngine(scope)
    val lab = LabEngine(app, controller, direct, routes, playback)

    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()
    private val _slots = MutableStateFlow(IntArray(catalog.effects.size))
    val slotStates: StateFlow<IntArray> = _slots.asStateFlow()

    @Volatile var uiVisible = false

    init {
        scope.launch(Dispatchers.Default) {
            val buf = FloatArray(EngineStatus.SIZE)
            val slots = IntArray(catalog.effects.size)
            while (true) {
                if (nativeOk) {
                    NativeEngine.nativeStatus(buf)
                    val s = EngineStatus.from(buf)
                    _status.value = s
                    NativeEngine.nativeSlotStates(slots)
                    if (!slots.contentEquals(_slots.value)) _slots.value = slots.copyOf()
                }
                // Fast refresh only while the UI is visible (meters); slow otherwise (battery).
                delay(if (uiVisible && _status.value.running) 70 else 600)
            }
        }
    }
}

val Context.graph: AppGraph get() = (applicationContext as FxStudioApp).graph
