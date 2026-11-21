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
data class AppSettings(
    val haptics: Boolean = true,
    val testSignal: Int = 0,
    val keepScreenOn: Boolean = false,
)

@Serializable
data class PersistedState(
    val effects: Map<String, EffectState> = emptyMap(),
    val order: List<String> = emptyList(),
    val globals: GlobalsState = GlobalsState(),
    val settings: AppSettings = AppSettings(),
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
}
