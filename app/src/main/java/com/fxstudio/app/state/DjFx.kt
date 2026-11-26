package com.fxstudio.app.state

import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.DrumCatalog
import com.fxstudio.app.engine.EffectDef
import com.fxstudio.app.engine.ParamDef

/**
 * Effects of the DJ Mode FX section: the same DSP instances as the rack and the drums (no copies).
 * Any of the 74 chain effects can go in a slot; [CURATED] are listed first, [QUICK] are on the FX pads.
 */
object DjFx {
    /** Controller targets: 0 = deck A, 1 = deck B, 2 = master. */
    const val MASTER = 2
    const val SLOTS = 2

    /** Must match kDjFxIds in DjSelfTest.cpp (the device self-test checks exactly these). */
    val CURATED = listOf(
        "drum_delay", "echo", "ping_pong", "dub_delay", "hall_reverb", "plate_reverb", "flanger", "phaser",
        "filter_sweep", "auto_filter", "beat_repeat", "stutter", "glitch", "bitcrusher", "distortion",
        "lofi", "tape_stop", "reverse_delay", "reverse_reverb", "freeze", "tremolo", "vinyl",
    )

    /**
     * Special FX pad id: REVERSE (the old ROLL pad 8, moved here when the ROLL bank was removed). It is not a chain effect: held, the
     * deck plays backwards while the track keeps running underneath (slip); released, it lands where the music would be.
     */
    const val REV = "rev"

    /** FX pads of each deck (id to short label). The 8th pad is REV (it replaced BRAKE, which stays on the PERF pads and in the pad menu). */
    val QUICK = listOf(
        "drum_delay" to "ECHO", "hall_reverb" to "REVERB", "flanger" to "FLANGER", "phaser" to "PHASER",
        "filter_sweep" to "SWEEP", "beat_repeat" to "REPEAT", "bitcrusher" to "CRUSH", REV to "REV",
    )

    /** Effects that read the tempo themselves (Effect::setTempo): their own division parameter is used. */
    val TEMPO_NATIVE = setOf("beat_repeat", "drum_delay", "filter_sweep")

    /** Beat divisions offered for BPM-synced time/rate parameters. */
    val BEATS = floatArrayOf(0.125f, 0.25f, 0.5f, 0.75f, 1f, 2f, 4f, 8f)

    fun slotIndex(target: Int, slot: Int) = target * SLOTS + slot
    fun engineTarget(target: Int) = if (target == MASTER) 100 else target

    /** The parameter that follows the beat division: a delay/slice time (ms) or an LFO rate (Hz). */
    fun syncedParam(def: EffectDef): Int = def.params.indexOfFirst {
        (it.unit == "ms" && it.id in setOf("time", "length", "slice", "grain")) || (it.unit == "Hz" && it.id == "rate" && it.max <= 50f)
    }

    /** Value of [p] for [beats] at [bpm]: ms = the division's duration, Hz = one cycle per division. */
    fun syncedValue(p: ParamDef, bpm: Float, beats: Float): Float {
        val sec = 60f / bpm.coerceAtLeast(20f) * beats
        val v = when (p.unit) { "Hz" -> 1f / sec; "ms" -> sec * 1000f; else -> p.def }
        return v.coerceIn(p.min, p.max)
    }

    fun beatsLabel(b: Float): String = when {
        b <= 0f -> "LIVRE"
        b < 1f -> "1/${(1f / b).let { if (it == it.toInt().toFloat()) it.toInt().toString() else "%.1f".format(it) }}"
        else -> b.toInt().toString()
    }
}

/** All effects usable in a DJ FX slot, built from the native catalogs. */
class DjFxCatalog(private val rack: Catalog, private val drums: DrumCatalog) {
    val all: List<EffectDef> = rack.effects + drums.drumEffects
    fun def(id: String?): EffectDef? = id?.let { i -> all.firstOrNull { it.id == i } }
    fun chainIndex(id: String?): Int = def(id)?.slot ?: -1
    /** Curated first (in order), then every other effect by category. */
    val ordered: List<EffectDef> = DjFx.CURATED.mapNotNull { def(it) } + all.filter { it.id !in DjFx.CURATED }.sortedBy { it.category }
    val isEmpty get() = all.isEmpty()
}
