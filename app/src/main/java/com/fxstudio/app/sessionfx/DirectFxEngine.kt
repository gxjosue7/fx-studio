package com.fxstudio.app.sessionfx

import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class DirectFilter(val label: String) { OFF("Desligado"), LOW_PASS("Low Pass"), HIGH_PASS("High Pass"), BAND_PASS("Band Pass"), NOTCH("Notch"), DJ("DJ Filter") }

data class DirectSettings(
    val filter: DirectFilter = DirectFilter.OFF,
    val cutoff: Float = 800f,
    val resonance: Float = 1.0f,
    val dj: Float = -0.4f,
    val autoFilterOn: Boolean = false,
    val autoRate: Float = 0.5f,
    val autoDepth: Float = 0.6f,
    val tremoloOn: Boolean = false,
    val tremRate: Float = 4f,
    val tremDepth: Float = 0.6f,
    val autoPanOn: Boolean = false,
    val panRate: Float = 0.4f,
    val panDepth: Float = 0.8f,
    val reverbOn: Boolean = false,
    val reverbSize: Float = 0.6f,
    val reverbDecay: Float = 2.5f,
    val reverbDamping: Float = 0.5f,
    val reverbLevel: Float = 0.5f,
    val bassOn: Boolean = false,
    val bassStrength: Float = 0.6f,
    val widthOn: Boolean = false,
    val widthStrength: Float = 0.6f,
    val loudOn: Boolean = false,
    val loudGainDb: Float = 4f,
)

data class DirectStatus(
    val session: Int? = null,
    val packageName: String? = null,
    val attached: Boolean = false,
    val components: Map<String, String> = emptyMap(),
    val error: String? = null,
)

/**
 * "Modo Direto": platform AudioEffects attached to the player's own audio session. Unlike capture,
 * this modifies the ORIGINAL stream in place (no duplication), but only built-in effect types are
 * available — custom DSP cannot be inserted into another app's session.
 */
class DirectFxEngine(private val scope: CoroutineScope) {
    private val _settings = MutableStateFlow(DirectSettings())
    val settings: StateFlow<DirectSettings> = _settings.asStateFlow()
    private val _status = MutableStateFlow(DirectStatus())
    val status: StateFlow<DirectStatus> = _status.asStateFlow()

    private var dp: DynamicsProcessing? = null
    private var env: EnvironmentalReverb? = null
    private var preset: PresetReverb? = null
    private var bass: BassBoost? = null
    private var virt: Virtualizer? = null
    private var loud: LoudnessEnhancer? = null
    private var modJob: Job? = null
    private val sentGains = FloatArray(BANDS) { Float.NaN }
    private var lastTremDb = Float.NaN
    private var lastPan = Float.NaN

    @Synchronized
    fun attach(session: Int, pkg: String) {
        release()
        val comps = linkedMapOf<String, String>()
        dp = create("DynamicsProcessing (filtros/trem/pan)", comps) {
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                true, BANDS, false, 0, false, 0, true,
            ).build()
            DynamicsProcessing(PRIORITY, session, cfg).also { d ->
                d.setPreEqAllChannelsTo(DynamicsProcessing.Eq(true, true, BANDS))
                for (i in 0 until BANDS) d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, EDGES[i], 0f))
                d.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
                d.setInputGainAllChannelsTo(0f)
            }
        }
        env = create("EnvironmentalReverb", comps) { EnvironmentalReverb(PRIORITY, session) }
        if (env == null) preset = create("PresetReverb (alternativa)", comps) { PresetReverb(PRIORITY, session) }
        bass = create("BassBoost", comps) { BassBoost(PRIORITY, session) }
        @Suppress("DEPRECATION")
        virt = create("Virtualizer (largura)", comps) { Virtualizer(PRIORITY, session) }
        loud = create("LoudnessEnhancer", comps) { LoudnessEnhancer(session) }
        for (e in listOfNotNull(dp, env, preset, bass, virt, loud)) {
            e.setControlStatusListener { effect, controlGranted ->
                SessionRegistry.addLog("controle ${if (controlGranted) "obtido" else "PERDIDO"}: ${effect.descriptor.name}")
                refreshControl()
            }
        }
        val anyOk = listOfNotNull(dp, env, preset, bass, virt, loud).isNotEmpty()
        _status.value = DirectStatus(session, pkg, anyOk, comps, if (anyOk) null else "Nenhum efeito pôde ser anexado à sessão $session")
        SessionRegistry.addLog("anexado à sessão $session ($pkg): ${comps.entries.joinToString { "${it.key}=${it.value}" }}")
        sentGains.fill(Float.NaN)
        lastTremDb = Float.NaN
        lastPan = Float.NaN
        applyStatic()
        modJob = scope.launch { modulationLoop() }
    }

    private inline fun <T : AudioEffect> create(name: String, comps: MutableMap<String, String>, block: () -> T): T? =
        try {
            val e = block()
            comps[name] = if (e.hasControl()) "ok" else "sem controle (outro app tem prioridade)"
            e
        } catch (t: Throwable) {
            comps[name] = "erro: ${t.javaClass.simpleName}${t.message?.let { " – $it" } ?: ""}"
            null
        }

    private fun refreshControl() {
        val s = _status.value
        val comps = s.components.toMutableMap()
        listOf("DynamicsProcessing (filtros/trem/pan)" to dp, "EnvironmentalReverb" to env, "PresetReverb (alternativa)" to preset,
            "BassBoost" to bass, "Virtualizer (largura)" to virt, "LoudnessEnhancer" to loud).forEach { (k, e) ->
            if (e != null) comps[k] = runCatching { if (e.hasControl()) "ok" else "sem controle (outro app tem prioridade)" }.getOrDefault("liberado")
        }
        _status.value = s.copy(components = comps)
    }

    @Synchronized
    fun release() {
        modJob?.cancel()
        modJob = null
        for (e in listOfNotNull(dp, env, preset, bass, virt, loud)) runCatching { e.enabled = false; e.release() }
        dp = null; env = null; preset = null; bass = null; virt = null; loud = null
        _status.value = DirectStatus()
    }

    fun update(transform: (DirectSettings) -> DirectSettings) {
        _settings.update(transform)
        applyStatic()
    }

    @Synchronized
    private fun applyStatic() {
        val s = _settings.value
        dp?.let { d ->
            val needed = s.filter != DirectFilter.OFF || s.tremoloOn || s.autoPanOn
            runCatching { d.enabled = needed }
            if (!s.autoFilterOn) sendBands(d, s, s.cutoff)
            if (!s.tremoloOn && !s.autoPanOn) { runCatching { d.setInputGainAllChannelsTo(0f) }; lastTremDb = Float.NaN; lastPan = Float.NaN }
        }
        env?.let { r ->
            runCatching {
                r.decayTime = (s.reverbDecay * 1000).toInt().coerceIn(100, 20000)
                r.decayHFRatio = (1000 - s.reverbDamping * 800).toInt().toShort()
                r.roomLevel = (-4000 * (1 - s.reverbLevel)).toInt().toShort()
                r.roomHFLevel = (-1500 * s.reverbDamping).toInt().toShort()
                r.reverbLevel = (-1500 + 2500 * s.reverbLevel).toInt().coerceIn(-9000, 2000).toShort()
                r.reverbDelay = (10 + 60 * s.reverbSize).toInt()
                r.reflectionsDelay = (5 + 40 * s.reverbSize).toInt()
                r.reflectionsLevel = (-1500).toShort()
                r.diffusion = 1000
                r.density = (400 + 600 * s.reverbSize).toInt().toShort()
                r.enabled = s.reverbOn
            }
        }
        preset?.let { p ->
            runCatching {
                p.preset = when {
                    s.reverbSize < 0.2f -> PresetReverb.PRESET_SMALLROOM
                    s.reverbSize < 0.4f -> PresetReverb.PRESET_MEDIUMROOM
                    s.reverbSize < 0.6f -> PresetReverb.PRESET_LARGEROOM
                    s.reverbSize < 0.8f -> PresetReverb.PRESET_MEDIUMHALL
                    else -> PresetReverb.PRESET_LARGEHALL
                }
                p.enabled = s.reverbOn
            }
        }
        bass?.let { b -> runCatching { if (b.strengthSupported) b.setStrength((s.bassStrength * 1000).toInt().toShort()); b.enabled = s.bassOn } }
        @Suppress("DEPRECATION")
        virt?.let { v -> runCatching { if (v.strengthSupported) v.setStrength((s.widthStrength * 1000).toInt().toShort()); v.enabled = s.widthOn } }
        loud?.let { l -> runCatching { l.setTargetGain((s.loudGainDb * 100).toInt()); l.enabled = s.loudOn } }
    }

    private fun sendBands(d: DynamicsProcessing, s: DirectSettings, fc: Float) {
        for (i in 0 until BANDS) {
            val g = bandGain(s, fc, CENTERS[i])
            if (sentGains[i].isNaN() || abs(sentGains[i] - g) > 0.75f) {
                runCatching { d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, EDGES[i], g)) }
                sentGains[i] = g
            }
        }
    }

    /** Control-rate modulation (~30 Hz) of the platform effect for auto-filter, tremolo, auto-pan. */
    private suspend fun modulationLoop() {
        var tA = 0.0
        var tT = 0.0
        var tP = 0.0
        val dt = 1.0 / 30.0
        while (scope.isActive) {
            delay(33)
            val s = _settings.value
            val d = dp ?: continue
            if (s.autoFilterOn && s.filter != DirectFilter.OFF) {
                tA += dt * s.autoRate
                val fc = (s.cutoff * 2.0.pow(3.0 * s.autoDepth * sin(2 * PI * tA))).toFloat()
                synchronized(this) { sendBands(d, s, fc) }
            }
            if (s.tremoloOn || s.autoPanOn) {
                tT += dt * s.tremRate
                tP += dt * s.panRate
                val trem = if (s.tremoloOn) (1.0 - s.tremDepth * (0.5 + 0.5 * sin(2 * PI * tT))) else 1.0
                val pos = if (s.autoPanOn) 0.5 + 0.5 * s.panDepth * sin(2 * PI * tP) else 0.5
                val gl = trem * cos(0.5 * PI * pos) * sqrt(2.0)
                val gr = trem * sin(0.5 * PI * pos) * sqrt(2.0)
                val dl = (20 * log10(gl.coerceAtLeast(0.03))).toFloat()
                val dr = (20 * log10(gr.coerceAtLeast(0.03))).toFloat()
                if (lastTremDb.isNaN() || abs(dl - lastTremDb) > 0.3f || abs(dr - lastPan) > 0.3f) {
                    synchronized(this) {
                        runCatching { d.setInputGainbyChannel(0, dl); d.setInputGainbyChannel(1, dr) }
                    }
                    lastTremDb = dl
                    lastPan = dr
                }
            }
        }
    }

    companion object {
        const val BANDS = 24
        private const val PRIORITY = 100
        val EDGES = FloatArray(BANDS) { i -> (30.0 * (20000.0 / 30.0).pow((i + 1).toDouble() / BANDS)).toFloat() }
        val CENTERS = FloatArray(BANDS) { i -> sqrt((if (i == 0) 20f else EDGES[i - 1]) * EDGES[i]) }

        private fun expMap(t: Float, lo: Float, hi: Float) = (lo * (hi / lo).toDouble().pow(t.coerceIn(0f, 1f).toDouble())).toFloat()

        /** Magnitude (dB) of the target filter at frequency f, approximated by the EQ bands. */
        fun bandGain(s: DirectSettings, fc: Float, f: Float): Float {
            fun lp(fc: Float) = -10f * log10(1f + (f / fc).toDouble().pow(8.0).toFloat())
            fun hp(fc: Float) = -10f * log10(1f + (fc / f).toDouble().pow(8.0).toFloat())
            fun bump(fc: Float): Float {
                if (s.resonance <= 0.75f) return 0f
                val oct = (log10(f / fc) / log10(2f))
                return (20f * log10(s.resonance / 0.707f)) * kotlin.math.exp(-(oct * oct) / (2f * 0.18f * 0.18f))
            }
            val g = when (s.filter) {
                DirectFilter.OFF -> 0f
                DirectFilter.LOW_PASS -> lp(fc) + bump(fc)
                DirectFilter.HIGH_PASS -> hp(fc) + bump(fc)
                DirectFilter.BAND_PASS -> {
                    val q = s.resonance.coerceAtLeast(0.5f)
                    val x = f / fc - fc / f
                    -10f * log10(1f + q * q * x * x) + 6f
                }
                DirectFilter.NOTCH -> {
                    val q = s.resonance.coerceAtLeast(0.5f)
                    val r = f / fc
                    val num = abs(1f - r * r)
                    val den = sqrt((1f - r * r) * (1f - r * r) + (r / q) * (r / q))
                    20f * log10((num / den).coerceAtLeast(0.001f))
                }
                DirectFilter.DJ -> when {
                    s.dj < -0.02f -> lp(expMap(1f + s.dj, 80f, 20000f))
                    s.dj > 0.02f -> hp(expMap(s.dj, 20f, 9000f))
                    else -> 0f
                }
            }
            return g.coerceIn(-60f, 12f)
        }
    }
}
