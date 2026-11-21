package com.fxstudio.app.state

import kotlinx.serialization.Serializable

@Serializable
enum class ActivationMode { TOGGLE, HOLD }

@Serializable
data class EffectState(
    val enabled: Boolean = false,
    val intensity: Float = 1f,
    val params: Map<String, Float> = emptyMap(),
    val mode: ActivationMode = ActivationMode.TOGGLE,
    val favorite: Boolean = false,
)

@Serializable
data class GlobalsState(
    val masterDb: Float = 0f,
    val mix: Float = 1f,
    val intensity: Float = 1f,
    val bypass: Boolean = false,
    val parallel: Boolean = false,
    val inputDb: Float = 0f,
    val limiter: Boolean = true,
)

@Serializable
enum class AppMode { INDEPENDENT, PROCESS }

@Serializable
data class AppSettings(
    val haptics: Boolean = true,
    val testSignal: Int = 0,
    val keepScreenOn: Boolean = false,
    /** INDEPENDENT (priority): pads play FX Studio's own sounds over any audio. PROCESS: effects on captured/mic/test input. */
    val appMode: AppMode = AppMode.INDEPENDENT,
    /** Independent Mode: All Off also cuts effect tails (true) or lets echoes/reverbs ring (false). */
    val allOffCutsTails: Boolean = true,
    /** Independent Mode: when Bluetooth/headphones disconnect, stop all pads (avoids blasting on the phone speaker). */
    val stopOnNoisy: Boolean = true,
)

/** Independent Mode per-pad state. For effect pads, mode/favorite/params live in [EffectState]. */
@Serializable
data class PadState(
    val sourceId: String? = null,
    /** Parameter values per source id (so switching sources keeps each one's settings). */
    val sourceParams: Map<String, Map<String, Float>> = emptyMap(),
    val gainDb: Float = 0f,
    val mode: ActivationMode = ActivationMode.TOGGLE,   // sound pads only
    val favorite: Boolean = false,                      // sound pads only
)

@Serializable
data class PersistedState(
    val effects: Map<String, EffectState> = emptyMap(),
    val order: List<String> = emptyList(),
    val globals: GlobalsState = GlobalsState(),
    val settings: AppSettings = AppSettings(),
    val pads: Map<String, PadState> = emptyMap(),
)

@Serializable
data class PresetEffect(val id: String, val intensity: Float = 1f, val params: Map<String, Float> = emptyMap())

@Serializable
data class Preset(
    val id: String,
    val name: String,
    val effects: List<PresetEffect>,
    val builtIn: Boolean = false,
    val createdAt: Long = 0L,
    val globals: GlobalsState? = null,
)

/** Abstraction of the native engine so state logic is unit-testable on the JVM. */
interface EngineBridge {
    fun setEnabled(slot: Int, on: Boolean)
    fun setIntensity(slot: Int, value: Float)
    fun setParam(slot: Int, param: Int, value: Float)
    fun setOrder(order: IntArray)
    fun setGlobal(id: Int, value: Float)
    fun allOff()

    // Independent Mode pads (default no-ops keep simple fakes working)
    fun padConfigure(pad: Int) {}
    fun padSetSource(pad: Int, source: Int) {}
    fun padSetSourceParam(pad: Int, index: Int, value: Float) {}
    fun padSetEffectParam(pad: Int, index: Int, value: Float) {}
    fun padSetIntensity(pad: Int, value: Float) {}
    fun padSetGain(pad: Int, db: Float) {}
    fun padSetHold(pad: Int, hold: Boolean) {}
    fun padTrigger(pad: Int) {}
    fun padRelease(pad: Int) {}
    fun padStopAll(cutTails: Boolean) {}
}
