package com.fxstudio.app.studio

import com.fxstudio.app.state.DecodedAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** A Sound FX pad: which sound and how it plays. */
@Serializable
data class SfxPadConf(
    /** SoundItem id (factory "sfx_…", a pack sound or an imported one); null = empty pad. */
    val sound: String? = null,
    /** 0 ONE SHOT, 1 HOLD, 2 TOGGLE, 3 LOOP (native SfxPlayer::Mode). */
    val mode: Int = 0,
    /** 0 off, 1 = 1/16, 2 = beat, 3 = bar (native SfxPlayer::Quant). */
    val quant: Int = 0,
    val gainDb: Float = 0f,
    val pitch: Float = 0f,
    /** Max seconds (0 = whole sound). */
    val lengthS: Float = 0f,
    val reverb: Float = 0f,
    val delay: Float = 0f,
    /** Pads with the same group > 0 cut each other. */
    val choke: Int = 0,
)

@Serializable
data class SfxBank(val id: String, val name: String, val pads: List<SfxPadConf> = List(16) { SfxPadConf() }, val factory: Boolean = false)

@Serializable
data class SfxBankState(val banks: List<SfxBank> = SfxFactoryBanks.all, val current: String = SfxFactoryBanks.all.first().id,
    /** Level of the whole SFX bus. Default 0 dB (it was -3 dB, which left the Sound FX under the music). */
    val masterDb: Float = 0f,
    /** False in files written before the level rework (1.7.1): their -3 dB default is moved to 0 dB once. */
    val levelsMigrated: Boolean = false)

object SfxModes {
    val MODES = listOf("ONE SHOT", "HOLD", "TOGGLE", "LOOP")
    val QUANTS = listOf("LIVRE", "1/16", "TEMPO", "COMP.")
}

/** Factory banks (16 pads each), chosen per style. Sounds are factory Sound FX (always available). */
object SfxFactoryBanks {
    private fun p(id: String, mode: Int = 0, quant: Int = 0, gain: Float = 0f, rev: Float = 0f, dly: Float = 0f, choke: Int = 0) =
        SfxPadConf(SfxPacks.itemId(id), mode, quant, gain, 0f, 0f, rev, dly, choke)
    private fun bank(id: String, name: String, vararg pads: SfxPadConf) = SfxBank(id, name, (pads.toList() + List(16) { SfxPadConf() }).take(16), factory = true)
    private const val SIREN = 1
    val all: List<SfxBank> = listOf(
        bank("funk_submundo", "FUNK SUBMUNDO",
            p("sino_submundo", rev = 0.3f), p("grave_808_mtg"), p("whip_low"), p("impact_low"), p("reverse_impact", quant = 3), p("radio_static", mode = 1),
            p("glitch_fx"), p("cocking_fx"), p("trigger_click"), p("metal_mechanism"), p("explosion"), p("sub_drop"),
            p("vocal_uh", dly = 0.3f), p("montagem"), p("downlifter_2", quant = 2), p("crash_reverse_1", quant = 2)),
        bank("mandelao", "MANDELÃO",
            p("grave_808_mtg"), p("tuin"), p("pontinho"), p("pontinho_duplo"), p("whip_crack"), p("gun_cock"), p("shot_short"), p("marcador_ta"),
            p("montagem"), p("vocal_ah_chop", quant = 2), p("siren_yelp", mode = 1, choke = SIREN), p("impact_low"), p("bass_drop"),
            p("snare_roll_2", quant = 2), p("riser_4", quant = 3), p("crash_reverse_1", quant = 2)),
        bank("funk_150", "FUNK 150",
            p("tamborzao_hit"), p("pontinho"), p("corneta_funk"), p("whip_crack"), p("air_horn"), p("dj_call_hey"), p("grito_uu"),
            p("virada_voz", quant = 2), p("snare_build_4", quant = 3), p("snare_roll_2", quant = 2), p("crash_reverse_1", quant = 2), p("impact_low"),
            p("siren_police", mode = 2, choke = SIREN), p("whistle_samba"), p("bolha"), p("beat_vocal_hey_echo")),
        bank("funk_rave", "FUNK RAVE",
            p("rave_stab"), p("synth_hit"), p("laser"), p("zap"), p("electro_sweep"), p("riser_4", quant = 3), p("sweep_up_noise_2", quant = 2),
            p("digital_impact"), p("sub_hit"), p("bass_drop"), p("glitch_fx"), p("siren_electronic", mode = 2, choke = SIREN),
            p("alarm", mode = 1, choke = SIREN), p("whip_reverb"), p("cinematic_boom"), p("downlifter_2", quant = 2)),
        bank("transitions", "TRANSITIONS",
            p("riser_4", quant = 3), p("downlifter_2", quant = 2), p("sweep_up_noise_2", quant = 2), p("snare_build_4", quant = 3),
            p("snare_roll_2", quant = 2), p("crash_reverse_1", quant = 2), p("reverse_impact"), p("filter_drop_fx"), p("impact_low"), p("sub_drop"),
            p("cinematic_boom"), p("whip_reverb"), p("electro_sweep"), p("radio_static", mode = 1), p("explosion"), p("impact_metal")),
        bank("dj_signature", "DJ SIGNATURE FX",
            p("air_horn"), p("air_horn_triple"), p("dj_call_hey", dly = 0.25f), p("shout_oh"), p("vocal_uh"), p("grito_uu"), p("assobio"), p("whistle", mode = 1),
            p("corneta_baile"), p("trompete"), p("sax_stab"), p("gaita"), p("beat_vocal_hey_echo"), p("laser"), p("whip_crack"), p("bass_drop")),
        bank("sirens_impacts", "SIRENS & IMPACTS",
            p("siren_police", mode = 2, choke = SIREN), p("siren_yelp", mode = 2, choke = SIREN), p("siren_electronic", mode = 2, choke = SIREN),
            p("alarm", mode = 1, choke = SIREN), p("buzzer", mode = 1), p("car_horn", mode = 1), p("engine_rev"), p("turbo"), p("skid"), p("brake_squeal"),
            p("car_pass"), p("moto_rev"), p("explosion"), p("impact_metal"), p("metal_hit"), p("cinematic_boom")),
        bank("personal", "PERSONAL SOUNDS"),
    )
    fun byId(id: String) = all.firstOrNull { it.id == id }
}

/**
 * The DJ Sound FX bank: 16 pads over the music (native SfxPlayer). Loads the current bank's sounds
 * into the engine off the UI thread (rendered / decoded through the [SoundLibrary]), triggers,
 * releases, STOP ALL, pad editing (sound, mode, quantize, level, pitch, length, sends, choke),
 * custom banks, saved in sfx.json.
 */
class SfxController(
    private val bridge: StudioBridge,
    private val sounds: SoundLibrary,
    initial: SfxBankState,
    private val persist: (SfxBankState) -> Unit,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(normalize(initial))
    val state: StateFlow<SfxBankState> = _state.asStateFlow()
    data class PadLive(val loaded: Boolean = false, val playing: Boolean = false, val waiting: Boolean = false, val level: Float = 0f)
    private val _live = MutableStateFlow(List(16) { PadLive() })
    val live: StateFlow<List<PadLive>> = _live.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val loadedSound = arrayOfNulls<String>(16)
    private val buf = FloatArray(33)

    fun consumeMessage() { _message.value = null }

    private fun normalize(s: SfxBankState): SfxBankState {
        // factory banks missing from an older file come back; pads always 16
        val banks = (s.banks + SfxFactoryBanks.all.filter { f -> s.banks.none { it.id == f.id } })
            .map { b -> b.copy(pads = (b.pads + List(16) { SfxPadConf() }).take(16)) }
        // 1.7.1 level rework: the old default master (-3 dB) becomes 0 dB once; any other value the user chose is kept
        val master = if (!s.levelsMigrated && s.masterDb == -3f) 0f else s.masterDb
        return s.copy(banks = banks, current = if (banks.any { it.id == s.current }) s.current else banks.first().id, masterDb = master, levelsMigrated = true)
    }

    val bank: SfxBank get() = _state.value.banks.first { it.id == _state.value.current }

    private fun edit(f: (SfxBankState) -> SfxBankState) {
        val n = f(_state.value)
        if (n == _state.value) return
        _state.value = n
        persist(n)
    }

    /** Sends the current bank to the engine (sounds that changed are re-rendered / re-decoded). */
    fun pushAll() {
        bridge.sfxMaster(_state.value.masterDb)
        val b = bank
        for (i in 0 until 16) pushPad(i, b.pads[i])
    }

    private fun pushPad(i: Int, c: SfxPadConf) {
        bridge.sfxPad(i, c.mode, c.quant, c.gainDb, c.pitch, c.lengthS, c.reverb, c.delay, c.choke)
        if (loadedSound[i] == c.sound) return
        loadedSound[i] = c.sound
        val item = sounds.item(c.sound)
        if (item == null) { bridge.sfxLoad(i, null, 0, 0f, 0f); return }
        scope.launch {
            val a: DecodedAudio = sounds.audio(item) ?: run { _message.value = "Som indisponível: ${item.name}"; return@launch }
            if (loadedSound[i] != c.sound) return@launch  // replaced meanwhile
            val st = if (a.channels == 2) a.data else FloatArray(a.frames * 2) { a.data[it / 2] }
            bridge.sfxLoad(i, st, a.frames, a.sampleRate, item.sfxBeats)
        }
    }

    fun selectBank(id: String) {
        if (_state.value.banks.none { it.id == id }) return
        edit { it.copy(current = id) }
        pushAll()
    }

    fun trigger(i: Int) { if (bank.pads.getOrNull(i)?.sound != null) bridge.sfxTrigger(i) }
    fun release(i: Int) { if (i in 0 until 16) bridge.sfxRelease(i) }
    fun stopAll() = bridge.sfxStopAll()

    fun setMaster(db: Float) { val v = db.coerceIn(-40f, 6f); edit { it.copy(masterDb = v) }; bridge.sfxMaster(v) }

    fun updatePad(i: Int, f: (SfxPadConf) -> SfxPadConf) {
        if (i !in 0 until 16) return
        val id = _state.value.current
        var changed: SfxPadConf? = null
        edit { s -> s.copy(banks = s.banks.map { b -> if (b.id != id) b else b.copy(pads = b.pads.mapIndexed { k, p -> if (k == i) f(p).also { changed = it } else p }) }) }
        changed?.let { pushPad(i, it) }
    }

    /** Puts a sound on a pad (beat-synced sounds get quantize to the beat by default). */
    fun setPadSound(i: Int, item: SoundItem?) = updatePad(i) { p ->
        if (item == null) SfxPadConf() else p.copy(sound = item.id, quant = if (item.sfxBeats > 0f && p.quant == 0) 2 else p.quant, lengthS = 0f, pitch = 0f)
    }

    fun createBank(name: String): String? {
        val n = name.trim().take(24).uppercase()
        if (n.isEmpty()) return null
        val id = "user_${System.nanoTime().toString(36)}"
        edit { it.copy(banks = it.banks + SfxBank(id, n), current = id) }
        pushAll()
        return id
    }

    /** Copy of the current bank (to customise a factory bank and keep the original). */
    fun duplicateBank(): String {
        val b = bank
        val id = "user_${System.nanoTime().toString(36)}"
        edit { it.copy(banks = it.banks + b.copy(id = id, name = (b.name + " (MEU)").take(24), factory = false), current = id) }
        return id
    }

    fun deleteBank(id: String) {
        val b = _state.value.banks.firstOrNull { it.id == id } ?: return
        if (b.factory) { _message.value = "Bancos de fábrica não são apagados (use RESTAURAR)"; return }
        edit { s -> s.copy(banks = s.banks.filterNot { it.id == id }, current = if (s.current == id) s.banks.first().id else s.current) }
        pushAll()
    }

    /** A factory bank back to its original pads. */
    fun restoreBank() {
        val f = SfxFactoryBanks.byId(bank.id) ?: return
        edit { s -> s.copy(banks = s.banks.map { if (it.id == f.id) f else it }) }
        pushAll()
    }

    fun poll() {
        bridge.sfxState(buf)
        val n = List(16) { k ->
            val f = buf[k * 2].toInt()
            PadLive(f and 1 != 0, f and 2 != 0, f and 4 != 0, buf[k * 2 + 1])
        }
        if (n != _live.value) _live.value = n
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun encode(s: SfxBankState): String = json.encodeToString(SfxBankState.serializer(), s)
        fun decode(text: String): SfxBankState = runCatching { json.decodeFromString(SfxBankState.serializer(), text) }.getOrDefault(SfxBankState())
        fun load(file: File): SfxBankState = if (file.exists()) decode(file.readText()) else SfxBankState()
        fun save(file: File, s: SfxBankState) = runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp"); tmp.writeText(encode(s)); com.fxstudio.app.state.moveReplacing(tmp, file)
        }
    }
}
