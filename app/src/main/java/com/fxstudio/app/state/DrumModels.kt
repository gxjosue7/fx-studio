package com.fxstudio.app.state

import kotlinx.serialization.Serializable

/** How a drum pad reacts. Drum pads fire once by default (not the Toggle/Hold of the FX pads). */
@Serializable
enum class DrumPadMode(val label: String, val hint: String) {
    ONE_SHOT("One-shot", "Toca o som inteiro a cada toque"),
    GATE("Gate", "Soa enquanto o dedo está no pad"),
    REPEAT("Repeat", "Um toque liga a repetição no BPM; outro desliga"),
    RETRIGGER("Retrigger", "Repete no BPM enquanto o pad está pressionado"),
}

/** Event-based (rhythmic) effects applied to every hit of a pad. */
@Serializable
enum class NoteFx(val label: String) {
    NONE("Nenhum"),
    DOUBLE("Double Hit"),
    TRIPLE("Triple Hit"),
    ROLL("Roll Generator"),
    ECHO("Rhythmic Delay"),
}

/** One effect slot (per pad, per group bus or on the drum master). */
@Serializable
data class FxSlotState(
    val effectId: String? = null,
    val enabled: Boolean = true,
    val mix: Float = 1f,
    val params: Map<String, Float> = emptyMap(),
)

@Serializable
data class DrumPadState(
    /** Stable id inside the kit; sequencer tracks are keyed by it. */
    val id: String,
    /** Drum sound id ("kick_punch") or "sample:<slot>". */
    val sound: String,
    val name: String? = null,
    val volumeDb: Float = 0f,
    val pan: Float = 0f,
    val pitch: Float = 0f,
    val decay: Float = 1f,
    val tone: Float = 0f,
    val attackMs: Float = 0f,
    val velSens: Float = 0.7f,
    /** -1 = the sound's default (hi-hats share group 1). */
    val choke: Int = -1,
    val mode: DrumPadMode = DrumPadMode.ONE_SHOT,
    val repeatRate: Int = 3,
    val reverbSend: Float = 0f,
    val delaySend: Float = 0f,
    /** -1 = the sound's group. */
    val group: Int = -1,
    val noteFx: NoteFx = NoteFx.NONE,
    val noteRate: Int = 5,
    val noteAmount: Float = 0.5f,
    val chain: List<FxSlotState> = emptyList(),
)

@Serializable
data class DrumBusState(val volumeDb: Float = 0f, val mute: Boolean = false, val chain: List<FxSlotState> = emptyList())

@Serializable
data class DrumSends(
    val reverbReturn: Float = 0.7f,
    val reverbSize: Float = 0.45f,
    val reverbDecay: Float = 1.4f,
    val reverbDamping: Float = 0.5f,
    val delayReturn: Float = 0.6f,
    val delayDivision: Int = 2,
    val delayFeedback: Float = 0.35f,
    val delayTone: Float = 5000f,
)

@Serializable
data class DrumKit(
    val id: String,
    val name: String,
    val builtIn: Boolean = false,
    val description: String = "",
    val pads: List<DrumPadState> = emptyList(),
    /** Group buses keyed by group index ("0".."6"). */
    val groups: Map<String, DrumBusState> = emptyMap(),
    val master: DrumBusState = DrumBusState(),
    val sends: DrumSends = DrumSends(),
    val bpm: Float = 120f,
)

@Serializable
data class DrumPattern(
    val id: String,
    val name: String,
    val builtIn: Boolean = false,
    val steps: Int = 16,
    val bpm: Float = 120f,
    val swing: Float = 0f,
    /** Velocities (0..127, 32 entries) per track key: a pad id, or "role:<role>" in factory patterns. */
    val tracks: Map<String, List<Int>> = emptyMap(),
    val description: String = "",
)

@Serializable
data class UserSample(val slot: Int, val name: String, val file: String, val frames: Int, val channels: Int, val sampleRate: Float)

@Serializable
data class SequencerSettings(
    val bpm: Float = 120f,
    val swing: Float = 0f,
    val steps: Int = 16,
    val loop: Boolean = true,
    /** 0 = 1/16, 1 = 1/8, 2 = 1/4 (live recording grid). */
    val quantize: Int = 0,
    val humanize: Float = 0f,
    val randomPerc: Float = 0f,
)

/** Everything the Drums section persists (separate file: the rack state and presets are untouched). */
@Serializable
data class DrumState(
    /** 2: values possibly changed by the slider/scroll bug of 1.0 (random percussion, humanize) were reset. */
    val version: Int = 1,
    val kits: List<DrumKit> = emptyList(),
    val kitId: String = "",
    /** The kit being played and edited; "Salvar" copies it into [kits]. */
    val working: DrumKit? = null,
    val patterns: List<DrumPattern> = emptyList(),
    val patternId: String? = null,
    val pattern: DrumPattern = DrumPattern("work", "Padrão"),
    val seq: SequencerSettings = SequencerSettings(),
    val mute: Set<String> = emptySet(),
    val solo: Set<String> = emptySet(),
    val samples: List<UserSample> = emptyList(),
    val masterVolumeDb: Float = 0f,
    /** Touch position sets the velocity (top of the pad = loud). */
    val touchVelocity: Boolean = true,
)

/** Where a drum effect slot lives. */
sealed interface SlotTarget {
    data class Pad(val index: Int) : SlotTarget
    data class Group(val group: Int) : SlotTarget
    data object Master : SlotTarget
}

/** Abstraction of the native drum engine (JVM tests use a recording fake). */
interface DrumBridge {
    fun setSound(pad: Int, sound: Int) {}
    fun setParam(pad: Int, param: Int, value: Float) {}
    fun trigger(pad: Int, velocity: Float) {}
    fun release(pad: Int) {}
    fun stopAll() {}
    /** Stops every Repeat/Retrigger and pending scheduled pad hit (pad layout changed / finger lost). */
    fun resetPadStates() {}
    fun perform(action: Int, velocity: Float) {}
    fun setSlot(target: Int, slot: Int, effect: Int): Boolean = true
    fun setSlotEnabled(target: Int, slot: Int, on: Boolean) {}
    fun setSlotMix(target: Int, slot: Int, mix: Float) {}
    fun setSlotParam(target: Int, slot: Int, param: Int, value: Float) {}
    fun setGlobal(id: Int, value: Float) {}
    fun setPattern(values: IntArray) {}
    fun getPattern(out: IntArray) {}
    fun setTrack(track: Int, mute: Boolean, solo: Boolean) {}
    fun loadSample(slot: Int, data: FloatArray, frames: Int, channels: Int, sampleRate: Float): Boolean = true
    fun clearSample(slot: Int) {}
}

/** Snapshot of the native drum engine (polled while the UI is visible). */
data class DrumPoll(
    val step: Int = -1,
    val playing: Boolean = false,
    val patternVersion: Int = 0,
    val voices: Int = 0,
    val dropped: Int = 0,
    val levels: FloatArray = FloatArray(0),
    val triggers: IntArray = IntArray(0),
    /** Pads whose Repeat/Retrigger is currently running in the engine. */
    val repeating: BooleanArray = BooleanArray(0),
    /** Live taps the engine discarded because they arrived too late (no stream / reconnecting). */
    val stale: Int = 0,
) {
    companion object {
        fun from(buf: FloatArray, pads: Int): DrumPoll {
            if (buf.size < 5) return DrumPoll()
            val lv = FloatArray(pads) { buf.getOrElse(5 + it) { 0f } }
            val tr = IntArray(pads) { buf.getOrElse(5 + pads + it) { 0f }.toInt() }
            val rp = BooleanArray(pads) { buf.getOrElse(5 + 2 * pads + it) { 0f } > 0.5f }
            return DrumPoll(buf[0].toInt(), buf[1] > 0.5f, buf[2].toInt(), buf[3].toInt(), buf[4].toInt(), lv, tr, rp,
                buf.getOrElse(5 + 3 * pads) { 0f }.toInt())
        }
    }

    override fun equals(other: Any?): Boolean = other is DrumPoll && step == other.step && playing == other.playing &&
        patternVersion == other.patternVersion && voices == other.voices && dropped == other.dropped && stale == other.stale &&
        levels.contentEquals(other.levels) && triggers.contentEquals(other.triggers) && repeating.contentEquals(other.repeating)

    override fun hashCode(): Int = step * 31 + voices + triggers.contentHashCode()
}
