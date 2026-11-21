package com.fxstudio.app.state

import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.EffectDef
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.engine.NativeEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Single source of truth for the effect rack. Every mutation is mirrored to the engine through
 * [EngineBridge] (lock-free atomics on the native side) and persisted through [onPersist].
 */
class FxController(
    val catalog: Catalog,
    private val engine: EngineBridge,
    initial: PersistedState = PersistedState(),
    private val onPersist: (PersistedState) -> Unit = {},
) {
    private val defsById = catalog.effects.associateBy { it.id }

    private val _effects = MutableStateFlow(buildInitialEffects(initial))
    val effects: StateFlow<Map<String, EffectState>> = _effects.asStateFlow()

    private val _order = MutableStateFlow(sanitizeOrder(initial.order))
    val order: StateFlow<List<String>> = _order.asStateFlow()

    private val _globals = MutableStateFlow(initial.globals)
    val globals: StateFlow<GlobalsState> = _globals.asStateFlow()

    private val _settings = MutableStateFlow(initial.settings)
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init { pushAll() }

    fun def(id: String): EffectDef? = defsById[id]

    // ------------------------------------------------------------------ activation
    fun setEnabled(id: String, on: Boolean) {
        val d = defsById[id] ?: return
        _effects.update { it + (id to (it[id] ?: EffectState()).copy(enabled = on)) }
        engine.setEnabled(d.slot, on)
        persist()
    }

    /** TOGGLE mode: one tap on, next tap off. */
    fun toggle(id: String) = setEnabled(id, !(_effects.value[id]?.enabled ?: false))

    /** HOLD mode: active only while the finger is down. */
    fun press(id: String) = setEnabled(id, true)
    fun release(id: String) = setEnabled(id, false)

    fun setMode(id: String, mode: ActivationMode) {
        _effects.update { it + (id to (it[id] ?: EffectState()).copy(mode = mode)) }
        if (mode == ActivationMode.HOLD && _effects.value[id]?.enabled == true) setEnabled(id, false)
        persist()
    }

    fun toggleFavorite(id: String) {
        _effects.update { it + (id to (it[id] ?: EffectState()).let { s -> s.copy(favorite = !s.favorite) }) }
        persist()
    }

    // ------------------------------------------------------------------ parameters
    fun setIntensity(id: String, v: Float) {
        val d = defsById[id] ?: return
        val c = v.coerceIn(0f, 1f)
        _effects.update { it + (id to (it[id] ?: EffectState()).copy(intensity = c)) }
        engine.setIntensity(d.slot, c)
        persistLater()
    }

    fun setParam(id: String, paramId: String, v: Float) {
        val d = defsById[id] ?: return
        val idx = d.paramIndex(paramId)
        if (idx < 0) return
        val p = d.params[idx]
        val c = v.coerceIn(p.min, p.max)
        _effects.update { it + (id to (it[id] ?: EffectState()).let { s -> s.copy(params = s.params + (paramId to c)) }) }
        engine.setParam(d.slot, idx, c)
        persistLater()
    }

    fun paramValue(id: String, paramId: String): Float {
        val d = defsById[id] ?: return 0f
        return _effects.value[id]?.params?.get(paramId) ?: d.params.firstOrNull { it.id == paramId }?.def ?: 0f
    }

    fun resetParams(id: String) {
        val d = defsById[id] ?: return
        _effects.update { it + (id to (it[id] ?: EffectState()).copy(params = emptyMap(), intensity = 1f)) }
        d.params.forEachIndexed { i, p -> engine.setParam(d.slot, i, p.def) }
        engine.setIntensity(d.slot, 1f)
        persist()
    }

    // ------------------------------------------------------------------ chain order
    /** Active effects in processing order. */
    fun activeChain(): List<String> = _order.value.filter { _effects.value[it]?.enabled == true }

    /** Moves [id] one position earlier (-1) or later (+1) relative to the other ACTIVE effects. */
    fun moveInChain(id: String, delta: Int) {
        val active = activeChain()
        val pos = active.indexOf(id)
        if (pos < 0) return
        val target = pos + delta
        if (target !in active.indices) return
        val neighbor = active[target]
        val full = _order.value.toMutableList()
        full.remove(id)
        val ni = full.indexOf(neighbor)
        full.add(if (delta < 0) ni else ni + 1, id)
        _order.value = full
        pushOrder()
        persist()
    }

    // ------------------------------------------------------------------ globals
    fun updateGlobals(transform: (GlobalsState) -> GlobalsState) {
        _globals.update(transform)
        pushGlobals()
        persistLater()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _settings.update(transform)
        persist()
    }

    fun allOff() {
        _effects.update { m -> m.mapValues { it.value.copy(enabled = false) } }
        engine.allOff()
        persist()
    }

    // ------------------------------------------------------------------ presets
    fun applyPreset(p: Preset) {
        allOff()
        val ids = p.effects.mapNotNull { pe -> defsById[pe.id]?.let { pe } }
        _effects.update { m ->
            val n = m.toMutableMap()
            for (pe in ids) {
                val d = defsById.getValue(pe.id)
                val valid = pe.params.filterKeys { k -> d.paramIndex(k) >= 0 }
                n[pe.id] = (n[pe.id] ?: EffectState()).copy(enabled = true, intensity = pe.intensity.coerceIn(0f, 1f), params = valid)
            }
            n
        }
        // Preset effects come first in the chain, in the preset's order.
        val presetIds = ids.map { it.id }
        _order.value = presetIds + _order.value.filterNot { it in presetIds }
        p.globals?.let { g -> _globals.value = g.copy(bypass = false) }
        pushAll()
        persist()
    }

    fun snapshot(name: String, id: String, now: Long): Preset = Preset(
        id = id,
        name = name,
        effects = activeChain().map { eid ->
            val s = _effects.value.getValue(eid)
            PresetEffect(eid, s.intensity, s.params)
        },
        builtIn = false,
        createdAt = now,
        globals = _globals.value.copy(bypass = false),
    )

    // ------------------------------------------------------------------ engine sync
    /** Pushes the complete state into the engine (app start / engine (re)start). */
    fun pushAll() {
        for (d in catalog.effects) {
            val s = _effects.value[d.id] ?: EffectState()
            d.params.forEachIndexed { i, p -> engine.setParam(d.slot, i, s.params[p.id] ?: p.def) }
            engine.setIntensity(d.slot, s.intensity)
            engine.setEnabled(d.slot, s.enabled)
        }
        pushOrder()
        pushGlobals()
    }

    private fun pushOrder() {
        engine.setOrder(_order.value.mapNotNull { defsById[it]?.slot }.toIntArray())
    }

    private fun pushGlobals() {
        val g = _globals.value
        engine.setGlobal(NativeEngine.G_MASTER_DB, g.masterDb)
        engine.setGlobal(NativeEngine.G_MIX, g.mix)
        engine.setGlobal(NativeEngine.G_INTENSITY, g.intensity)
        engine.setGlobal(NativeEngine.G_BYPASS, if (g.bypass) 1f else 0f)
        engine.setGlobal(NativeEngine.G_PARALLEL, if (g.parallel) 1f else 0f)
        engine.setGlobal(NativeEngine.G_INPUT_DB, g.inputDb)
        engine.setGlobal(NativeEngine.G_LIMITER, if (g.limiter) 1f else 0f)
    }

    private fun buildInitialEffects(initial: PersistedState): Map<String, EffectState> =
        catalog.effects.associate { d ->
            val s = initial.effects[d.id] ?: EffectState()
            // HOLD effects can never start "pressed".
            d.id to if (s.mode == ActivationMode.HOLD) s.copy(enabled = false) else s
        }

    private fun sanitizeOrder(saved: List<String>): List<String> {
        val known = saved.filter { it in defsById }.distinct()
        return known + defaultOrder().filterNot { it in known }
    }

    /** Pedalboard-style default: drive → filters → pitch → modulation → delay → reverb. */
    fun defaultOrder(): List<String> {
        val rank = listOf(FxCategory.DISTORTION, FxCategory.FILTER, FxCategory.PITCH, FxCategory.MODULATION, FxCategory.DELAY, FxCategory.REVERB)
        return catalog.effects.sortedWith(compareBy({ rank.indexOf(FxCategory.of(it.category)) }, { it.slot })).map { it.id }
    }

    fun currentState() = PersistedState(_effects.value, _order.value, _globals.value, _settings.value)

    private var pendingPersist = false
    private fun persist() { pendingPersist = false; onPersist(currentState()) }
    /** For high-rate changes (sliders): the store debounces writes. */
    private fun persistLater() { pendingPersist = true; onPersist(currentState()) }
}
