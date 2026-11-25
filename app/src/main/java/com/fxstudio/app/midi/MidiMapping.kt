package com.fxstudio.app.midi

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a control does. [kind]: how the incoming value is read. */
enum class MidiAction(val label: String, val kind: Kind, val perDeck: Boolean = true, val indexed: Int = 0) {
    PLAY("PLAY/PAUSE", Kind.BUTTON),
    CUE("CUE", Kind.BUTTON),
    SYNC("SYNC", Kind.BUTTON),
    PFL("🎧 CUE (pré-escuta)", Kind.BUTTON),
    KEY_LOCK("KEY LOCK", Kind.BUTTON),
    HOT_CUE("HOT CUE", Kind.BUTTON, indexed = 8),
    SAMPLER_PAD("PAD SAMPLER", Kind.BUTTON, perDeck = false, indexed = 8),
    AUTO_LOOP("LOOP 4", Kind.BUTTON),
    LOOP_EXIT("SAIR DO LOOP", Kind.BUTTON),
    FX_TOGGLE("FX liga/desliga", Kind.BUTTON, indexed = 2),
    FX_PAD("FX PAD", Kind.BUTTON, indexed = 8),
    PERF_PAD("PERF PAD", Kind.BUTTON, indexed = 16),
    SFX_PAD("SOUND FX PAD", Kind.BUTTON, perDeck = false, indexed = 16),
    SFX_STOP("SOUND FX: PARAR TUDO", Kind.BUTTON, perDeck = false),
    JOG_TOUCH("JOG (toque)", Kind.BUTTON),
    JOG("JOG (giro)", Kind.RELATIVE),
    PITCH("PITCH", Kind.ABSOLUTE),
    FADER("FADER do canal", Kind.ABSOLUTE),
    TRIM("TRIM", Kind.ABSOLUTE),
    EQ_HIGH("EQ HI", Kind.ABSOLUTE),
    EQ_MID("EQ MID", Kind.ABSOLUTE),
    EQ_LOW("EQ LOW", Kind.ABSOLUTE),
    FILTER("FILTRO", Kind.ABSOLUTE),
    CROSSFADER("CROSSFADER", Kind.ABSOLUTE, perDeck = false),
    MASTER("MASTER", Kind.ABSOLUTE, perDeck = false),
    CUE_MIX("MIX DA PRÉ-ESCUTA", Kind.ABSOLUTE, perDeck = false);

    enum class Kind { BUTTON, ABSOLUTE, RELATIVE }
}

/** One mapped function (action + deck + index), independent of the control bound to it. */
data class MidiTarget(val action: MidiAction, val deck: Int = 0, val index: Int = 0) {
    val label: String get() = buildString {
        append(action.label)
        if (action.indexed > 0) append(" ${index + 1}")
        if (action.perDeck) append(" · deck ${if (deck == 0) "A" else "B"}")
    }
}

@Serializable
data class MidiBinding(
    val action: String,
    val deck: Int = 0,
    val index: Int = 0,
    /** [MidiMsg.NOTE_ON] (note), [MidiMsg.CC] or [MidiMsg.PITCH_BEND]. */
    val kind: Int,
    val channel: Int,
    val number: Int,
    /** Relative encoders: [ENC_TWOS] (1..63 = +, 65..127 = −) or [ENC_OFFSET] (64 = 0). */
    val encoding: Int = ENC_TWOS,
    val invert: Boolean = false,
) {
    val target: MidiTarget? get() = runCatching { MidiTarget(MidiAction.valueOf(action), deck, index) }.getOrNull()
    val control: Int get() = (kind shl 16) or (channel shl 8) or number
    companion object { const val ENC_TWOS = 0; const val ENC_OFFSET = 1 }
}

@Serializable
data class MidiMap(val version: Int = 1, val name: String = "Meu controlador", val bindings: List<MidiBinding> = emptyList(),
                   /** Absolute knobs only act after reaching the software value (no jumps). */
                   val softTakeover: Boolean = true) {
    fun encode(): String = json.encodeToString(serializer(), this)
    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(text: String): MidiMap = runCatching { json.decodeFromString(serializer(), text) }.getOrDefault(MidiMap())
    }
}

/** A decoded control movement for the dispatcher. value: 0..1 (absolute), ±steps (relative), 1/0 (button). */
data class MidiCommand(val target: MidiTarget, val value: Float)

/**
 * Message → commands, and MIDI LEARN (pure, unit-tested).
 *  - LEARN: [learn] arms a target; the next note / CC / pitch bend binds to it (replacing that
 *    target's previous control and any other binding of the same control). For relative targets the
 *    encoder style is guessed from the first value (63/65 → offset 64, else two's complement).
 *  - Buttons send press (1) and release (0); a CC button presses at ≥ 64.
 *  - Absolute: 7-bit CC or 14-bit pitch bend scaled to 0..1; with soft takeover a knob that does
 *    not match the software value (from [current]) is ignored until it gets within 3 %, or crosses it.
 */
class MidiMapper(initial: MidiMap = MidiMap(), private val current: (MidiTarget) -> Float? = { null }) {
    var map: MidiMap = initial
        private set
    var learning: MidiTarget? = null
        private set
    private val index = HashMap<Int, MutableList<MidiBinding>>()
    private val lastAbs = HashMap<MidiTarget, Float>()
    private val pickedUp = HashSet<MidiTarget>()

    init { reindex() }

    private fun reindex() {
        index.clear()
        for (b in map.bindings) index.getOrPut(b.control) { mutableListOf() }.add(b)
    }

    fun setMap(m: MidiMap) { map = m; pickedUp.clear(); lastAbs.clear(); reindex() }
    fun learn(t: MidiTarget?) { learning = t }
    fun clear(t: MidiTarget) = setMap(map.copy(bindings = map.bindings.filterNot { it.target == t }))
    fun clearAll() = setMap(map.copy(bindings = emptyList()))
    fun binding(t: MidiTarget): MidiBinding? = map.bindings.firstOrNull { it.target == t }

    /** Returns the commands to run; when LEARN binds, [onLearned] gets the new binding (no command runs). */
    fun handle(m: MidiMsg, onLearned: (MidiBinding) -> Unit = {}): List<MidiCommand> {
        if (m.kind == MidiMsg.PROGRAM) return emptyList()
        val kind = if (m.kind == MidiMsg.NOTE_OFF) MidiMsg.NOTE_ON else m.kind
        learning?.let { t ->
            if (m.kind == MidiMsg.NOTE_OFF) return emptyList()  // the release of the learned press
            val enc = if (m.value in 60..68 && kind == MidiMsg.CC) MidiBinding.ENC_OFFSET else MidiBinding.ENC_TWOS
            val b = MidiBinding(t.action.name, t.deck, t.index, kind, m.channel, m.number, encoding = enc)
            setMap(map.copy(bindings = map.bindings.filterNot { it.target == t || it.control == b.control } + b))
            learning = null
            onLearned(b)
            return emptyList()
        }
        val list = index[m.control] ?: return emptyList()
        val out = ArrayList<MidiCommand>(list.size)
        for (b in list) {
            val t = b.target ?: continue
            when (t.action.kind) {
                MidiAction.Kind.BUTTON -> out += MidiCommand(t, if (m.pressed) 1f else 0f)
                MidiAction.Kind.RELATIVE -> {
                    if (m.kind != MidiMsg.CC) continue
                    var steps = if (b.encoding == MidiBinding.ENC_OFFSET) m.value - 64 else if (m.value < 64) m.value else m.value - 128
                    if (b.invert) steps = -steps
                    if (steps != 0) out += MidiCommand(t, steps.toFloat())
                }
                MidiAction.Kind.ABSOLUTE -> {
                    var v = if (m.kind == MidiMsg.PITCH_BEND) m.value / 16383f else m.value / 127f
                    if (b.invert) v = 1f - v
                    if (map.softTakeover && !takeover(t, v)) continue
                    out += MidiCommand(t, v)
                }
            }
        }
        return out
    }

    private fun takeover(t: MidiTarget, v: Float): Boolean {
        val prev = lastAbs.put(t, v)
        if (t in pickedUp) return true
        val sw = current(t) ?: run { pickedUp += t; return true }
        val crossed = prev != null && (prev - sw) * (v - sw) <= 0f
        if (kotlin.math.abs(v - sw) <= 0.03f || crossed) { pickedUp += t; return true }
        return false
    }

    /** The software moved a value (UI touch): absolute knobs must pick it up again. */
    fun releaseTakeover(t: MidiTarget) { pickedUp -= t }
}


/** midi.json: the user's mapping. */
class MidiStore(private val file: java.io.File) {
    fun load(): MidiMap = runCatching { if (file.exists()) MidiMap.decode(file.readText()) else MidiMap() }.getOrDefault(MidiMap())
    fun save(m: MidiMap) {
        runCatching {
            val tmp = java.io.File(file.parentFile, file.name + ".tmp")
            tmp.writeText(m.encode())
            com.fxstudio.app.state.moveReplacing(tmp, file)
        }
    }
}
