package com.fxstudio.app.midi

import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjFx
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/** A MIDI device as the UI shows it. */
data class MidiDeviceInfo(val id: String, val name: String, val transport: String, val connected: Boolean)

/** Device access (android.media.midi on the phone, fake in tests). */
interface MidiPorts {
    val devices: StateFlow<List<MidiDeviceInfo>>
    fun connect(id: String) {}
    fun disconnect(id: String) {}
    /** Starts a Bluetooth LE MIDI scan (permissions checked by the caller); found devices join [devices]. */
    fun scanBluetooth() {}
    fun stopScan() {}
    val scanning: StateFlow<Boolean>
}

/**
 * MIDI control of the DJ Mode: bytes from any connected controller go through a per-device parser
 * and the [MidiMapper]; the resulting commands run on the main thread ([post]) against the
 * [DjController] (the same calls as the touch UI). The map is saved with [save] (JSON, midi.json).
 */
class MidiController(
    private val dj: DjController,
    initial: MidiMap,
    private val save: (MidiMap) -> Unit,
    val ports: MidiPorts,
    /** Runs a block on the main thread (immediate in tests). */
    private val post: (() -> Unit) -> Unit = { it() },
    private val samplerPad: (Int, Boolean) -> Unit = { _, _ -> },
    /** DJ Sound FX pad pressed (true) / released (false); index -1 = stop all. */
    private val sfxPad: (Int, Boolean) -> Unit = { _, _ -> },
) {
    private val heldPerf = HashMap<Pair<Int, Int>, Int>()
    private val mapper = MidiMapper(initial) { t -> currentValue(t) }
    private val parsers = HashMap<String, MidiParser>()
    private val _map = MutableStateFlow(initial)
    val map: StateFlow<MidiMap> = _map.asStateFlow()
    private val _learning = MutableStateFlow<MidiTarget?>(null)
    val learning: StateFlow<MidiTarget?> = _learning.asStateFlow()
    private val _last = MutableStateFlow<String?>(null)
    /** Last message received (monitor in the UI). */
    val lastMessage: StateFlow<String?> = _last.asStateFlow()
    /** Jog: encoder ticks per platter revolution (controllers differ: 128 is common for 7-bit jogs). */
    var jogTicksPerRev = 128f

    /** All mappable targets in UI order. */
    val targets: List<MidiTarget> = buildList {
        for (a in MidiAction.entries) {
            val decks = if (a.perDeck) 0..1 else 0..0
            for (d in decks) for (i in 0 until maxOf(1, a.indexed)) add(MidiTarget(a, d, i))
        }
    }

    fun binding(t: MidiTarget): MidiBinding? = mapper.binding(t)
    fun learn(t: MidiTarget?) { mapper.learn(t); _learning.value = t }
    fun clear(t: MidiTarget) { mapper.clear(t); publish() }
    fun clearAll() { mapper.clearAll(); publish() }
    fun setSoftTakeover(on: Boolean) { mapper.setMap(mapper.map.copy(softTakeover = on)); publish() }
    fun setInvert(t: MidiTarget, on: Boolean) {
        mapper.setMap(mapper.map.copy(bindings = mapper.map.bindings.map { if (it.target == t) it.copy(invert = on) else it }))
        publish()
    }
    private fun publish() { _map.value = mapper.map; save(mapper.map) }

    /** Raw bytes from a device's output port (MIDI thread). */
    fun onBytes(device: String, bytes: ByteArray, offset: Int, count: Int) {
        val p = synchronized(parsers) { parsers.getOrPut(device) { MidiParser() } }
        val msgs = ArrayList<MidiMsg>(4)
        synchronized(p) { p.feed(bytes, offset, count) { msgs += it } }
        if (msgs.isEmpty()) return
        post { msgs.forEach(::onMessage) }
    }

    /** One parsed message (main thread). */
    fun onMessage(m: MidiMsg) {
        _last.value = describe(m)
        var learned: MidiBinding? = null
        val cmds = mapper.handle(m) { learned = it }
        learned?.let { b ->
            _learning.value = null
            publish()
            dj.showMessage("MIDI: ${b.target?.label} ← ${describeControl(b)}")
            return
        }
        cmds.forEach(::run)
    }

    private fun run(c: MidiCommand) {
        val t = c.target
        val d = t.deck
        val on = c.value > 0.5f
        when (t.action) {
            MidiAction.PLAY -> if (on) dj.playPause(d)
            MidiAction.CUE -> if (on) dj.cueDown(d) else dj.cueUp(d)
            MidiAction.SYNC -> if (on) dj.setSync(d, !dj.state.value.decks[d].sync)
            MidiAction.PFL -> if (on) dj.togglePfl(d)
            MidiAction.KEY_LOCK -> if (on) dj.setKeyLock(d, !dj.state.value.decks[d].keyLock)
            MidiAction.HOT_CUE -> if (on) dj.hotCue(d, t.index)
            MidiAction.SAMPLER_PAD -> samplerPad(t.index, on)
            MidiAction.AUTO_LOOP -> if (on) dj.autoLoop(d, 4.0)
            MidiAction.LOOP_EXIT -> if (on) dj.loopExit(d)
            MidiAction.FX_TOGGLE -> if (on) dj.fxSlot(d, t.index).let { s -> dj.setFxEnabled(d, t.index, !s.enabled) }
            MidiAction.FX_PAD -> dj.quickFxId(d, t.index).let { id -> if (id == DjFx.REV) dj.reverse(d, on) else if (on) dj.quickFx(d, id) }
            MidiAction.PERF_PAD -> if (on) { val id = dj.perfPad(d, t.index); heldPerf[d to t.index] = id; dj.perfDown(d, id) }
                else heldPerf.remove(d to t.index)?.let { dj.perfUp(d, it) }
            MidiAction.SFX_PAD -> sfxPad(t.index, on)
            MidiAction.SFX_STOP -> if (on) sfxPad(-1, true)
            MidiAction.JOG_TOUCH -> dj.jogTouch(d, on)
            MidiAction.JOG -> dj.jogMove(d, c.value / jogTicksPerRev.toDouble())
            MidiAction.PITCH -> dj.setPitch(d, (c.value * 2f - 1f) * dj.state.value.decks[d].pitchRange)
            MidiAction.FADER -> dj.setFader(d, c.value)
            MidiAction.TRIM -> dj.setTrim(d, c.value * 36f - 24f)
            MidiAction.EQ_HIGH -> dj.setEq(d, 2, centred(c.value))
            MidiAction.EQ_MID -> dj.setEq(d, 1, centred(c.value))
            MidiAction.EQ_LOW -> dj.setEq(d, 0, centred(c.value))
            MidiAction.FILTER -> dj.setFilter(d, centred(c.value))
            MidiAction.CROSSFADER -> dj.setCrossfader(centred(c.value))
            MidiAction.MASTER -> dj.setMasterDb(c.value * 30f - 24f)
            MidiAction.CUE_MIX -> dj.setCueMix(c.value)
        }
    }

    /** 7-bit knobs have no exact centre (64/127 = 0.504): a small dead zone gives a true 0. */
    private fun centred(v: Float): Float { val x = v * 2f - 1f; return if (abs(x) < 0.02f) 0f else x }

    /** Software value of a target as 0..1 (soft takeover); null = no takeover for it. */
    private fun currentValue(t: MidiTarget): Float? {
        val s = dj.state.value
        val k = s.decks.getOrNull(t.deck) ?: return null
        return when (t.action) {
            MidiAction.PITCH -> ((k.pitch / k.pitchRange) + 1f) / 2f
            MidiAction.FADER -> k.fader
            MidiAction.TRIM -> (k.trimDb + 24f) / 36f
            MidiAction.EQ_HIGH -> (k.eqHigh + 1f) / 2f
            MidiAction.EQ_MID -> (k.eqMid + 1f) / 2f
            MidiAction.EQ_LOW -> (k.eqLow + 1f) / 2f
            MidiAction.FILTER -> (k.filter + 1f) / 2f
            MidiAction.CROSSFADER -> (s.crossfader + 1f) / 2f
            MidiAction.MASTER -> (s.masterDb + 24f) / 30f
            MidiAction.CUE_MIX -> s.cue.mix
            else -> null
        }
    }

    companion object {
        fun describe(m: MidiMsg): String = when (m.kind) {
            MidiMsg.NOTE_ON -> "Nota ${m.number} ch${m.channel + 1} vel ${m.value}"
            MidiMsg.NOTE_OFF -> "Nota ${m.number} ch${m.channel + 1} solta"
            MidiMsg.CC -> "CC ${m.number} ch${m.channel + 1} = ${m.value}"
            MidiMsg.PITCH_BEND -> "Pitch bend ch${m.channel + 1} = ${m.value}"
            else -> "Program ${m.number} ch${m.channel + 1}"
        }
        fun describeControl(b: MidiBinding): String = when (b.kind) {
            MidiMsg.NOTE_ON -> "nota ${b.number} ch${b.channel + 1}"
            MidiMsg.CC -> "CC ${b.number} ch${b.channel + 1}" + if (b.target?.action?.kind == MidiAction.Kind.RELATIVE)
                (if (b.encoding == MidiBinding.ENC_OFFSET) " (rel. 64)" else " (rel. ±)") else ""
            else -> "pitch bend ch${b.channel + 1}"
        }
    }
}
