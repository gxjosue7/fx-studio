package com.fxstudio.app.validation

import android.content.Context
import android.os.Build
import com.fxstudio.app.BuildConfig
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.MicRecorder
import com.fxstudio.app.audio.PlaybackMonitor
import com.fxstudio.app.audio.RouteMonitor
import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.sessionfx.DirectFilter
import com.fxstudio.app.sessionfx.DirectFxEngine
import com.fxstudio.app.sessionfx.SPOTIFY_PACKAGE
import com.fxstudio.app.sessionfx.SessionRegistry
import com.fxstudio.app.state.FxController
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Executes the Validation Lab protocol. Automatic steps measure what reaches the JBL using the
 * phone microphone; manual steps record what the user heard. Nothing here simulates a result.
 */
class LabEngine(
    private val context: Context,
    private val fx: FxController,
    private val direct: DirectFxEngine,
    private val routes: RouteMonitor,
    private val playback: PlaybackMonitor,
    private val drums: com.fxstudio.app.state.DrumController? = null,
    private val uiVisible: () -> Boolean = { true },
    private val djLab: DjLab? = null,
) {
    private val mic = MicRecorder(context)
    private val sr = 48000
    private val _run = MutableStateFlow<LabRun?>(null)
    val run: StateFlow<LabRun?> = _run.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    fun newRun(mode: LabMode) { _run.value = LabRun(mode, System.currentTimeMillis(), deviceInfo()) }

    fun answer(id: String, a: Answer) = _run.update { it?.copy(answers = it.answers + (id to a)) }
    fun heard(effect: String, h: Heard) = _run.update { it?.copy(heard = it.heard + (effect to h)) }
    fun quality(q: Int) = _run.update { it?.copy(quality = q.coerceIn(0, 5)) }
    fun notes(n: String) = _run.update { it?.copy(notes = n.take(2000)) }

    suspend fun execute(stepId: String) {
        val r = _run.value ?: return
        _busy.value = stepId
        val result = try {
            if (r.mode == LabMode.J_DJ) djStep(stepId) else when (stepId) {
                "prep" -> prep(r.mode)
                "control" -> captureSignal(r.mode, control = true)
                "capture_signal" -> captureSignal(r.mode)
                "multi_pads" -> multiPads()
                "route" -> routeStep(useDrums = r.mode == LabMode.D_DRUMS)
                "drum_idle" -> drumIdle()
                "drum_stress" -> drumStress()
                "drum_background" -> drumBackground()
                "interruption" -> interruption()
                "persistence" -> persistence()
                "duplication" -> duplication(r.mode)
                "latency" -> latency()
                "effect_audible" -> when (r.mode) {
                    LabMode.A_PARALLEL -> echoAudibleParallel(r)
                    LabMode.B_REPLACE -> lowpassAudible("Low Pass do FX Studio na cópia", { on -> nativeLowpass(on) })
                    LabMode.C_DIRECT -> directLowpass("sessão do Spotify")
                    LabMode.I_INDEPENDENT, LabMode.D_DRUMS, LabMode.J_DJ -> StepResult(stepId, Verdict.SKIPPED, "Não se aplica")
                }
                "session" -> sessionStep()
                "attach" -> attachStep()
                "global0" -> global0Step()
                else -> StepResult(stepId, Verdict.SKIPPED, "Etapa manual")
            }
        } catch (t: Throwable) {
            StepResult(stepId, Verdict.FAIL, "Erro durante a medição: ${t.javaClass.simpleName}: ${t.message}")
        }.copy(stepId = stepId, atMs = System.currentTimeMillis())
        _run.update { it?.copy(steps = it.steps + (stepId to result)) }
        _busy.value = null
    }

    private suspend fun djStep(stepId: String): StepResult {
        val lab = djLab ?: return StepResult(stepId, Verdict.SKIPPED, "DJ Mode indisponível")
        return when (stepId) {
            "prep" -> lab.prep()
            "dj_selftest" -> lab.selfTest()
            "studio_selftest" -> lab.studioSelfTest()
            "dj_live" -> lab.live()
            "latency" -> latency()
            "route" -> lab.route()
            "dj_background" -> lab.background(screenOff = false)
            "dj_screen_off" -> lab.background(screenOff = true)
            "interruption" -> lab.interruption()
            "dj_soak" -> lab.soak()
            else -> StepResult(stepId, Verdict.SKIPPED, "Etapa manual")
        }
    }

    // ------------------------------------------------------------------ steps
    private fun prep(mode: LabMode): StepResult {
        routes.refresh(); playback.refresh()
        val route = routes.route.value
        val pb = playback.info.value
        val spotify = spotifyVersion()
        val running = AudioRuntime.state.value
        val d = linkedMapOf(
            "saida" to route.label,
            "saida_determinada_por" to route.source,
            "saida_observacoes" to route.note.ifBlank { "-" },
            "spotify" to (spotify ?: "não instalado"),
            "players_registrados_qualquer_estado" to pb.registeredMediaPlayers.toString(),
            "players_com_politica_restritiva" to "${pb.playersWithRestrictedPolicy} (não detecta bloqueio declarado no manifesto)",
            "midia_tocando" to if (pb.musicActive) "sim (inclui o FX Studio)" else "não",
            "motor" to if (running.running) "rodando (${running.source?.label})" else "parado",
        )
        val problems = mutableListOf<String>()
        if (!route.bluetooth) problems += "saída não identificada como Bluetooth (${route.label})"
        if (!route.micCanHear) problems += "a saída parece ser fone de ouvido: o microfone não consegue ouvir"
        if (spotify == null) problems += "Spotify oficial não encontrado"
        if (!pb.musicActive) problems += "nenhuma mídia tocando no momento"
        when (mode) {
            LabMode.I_INDEPENDENT, LabMode.D_DRUMS ->
                if (!running.running || running.source != com.fxstudio.app.audio.SourceKind.PADS) problems += "mesa independente não está ativa (ATIVAR MESA)"
            LabMode.C_DIRECT -> Unit
            else -> if (AudioRuntime.capture == null) problems += "captura não está ativa (toque em Iniciar captura)"
        }
        when (mode) {
            LabMode.A_PARALLEL -> fx.updateGlobals { it.copy(parallel = true, bypass = false) }
            LabMode.B_REPLACE -> fx.updateGlobals { it.copy(parallel = false, bypass = false) }
            else -> Unit
        }
        if (mode == LabMode.D_DRUMS) drums?.let { dc ->
            d["kit"] = dc.kit.name
            d["pads_no_kit"] = dc.pads.size.toString()
            d["random_percussion"] = "${(dc.state.value.seq.randomPerc * 100).toInt()}%"
        }
        if (mode == LabMode.A_PARALLEL || mode == LabMode.B_REPLACE) d["modo_saida"] = if (mode == LabMode.A_PARALLEL) "paralelo (só o efeito)" else "completo (substituição)"
        return if (problems.isEmpty()) StepResult("prep", Verdict.PASS, "Ambiente pronto: ${route.label}, Spotify $spotify", d)
        else StepResult("prep", Verdict.WARN, "Pendências: ${problems.joinToString("; ")}", d)
    }

    private suspend fun captureSignal(mode: LabMode, control: Boolean = false): StepResult {
        val id = if (control) "control" else "capture_signal"
        val cap = AudioRuntime.capture ?: return StepResult(id, Verdict.FAIL, "Captura não está ativa.")
        val levels = mutableListOf<Float>()
        val f0 = cap.framesRead
        val c0 = cap.chunks
        val nz0 = cap.nonZeroChunks
        repeat(50) { delay(100); levels += cap.levelDb }
        val maxDb = levels.maxOrNull() ?: -120f
        val avg = levels.average().toFloat()
        val frames = cap.framesRead - f0
        val chunks = cap.chunks - c0
        val nonZero = cap.nonZeroChunks - nz0
        val digitalSilence = chunks > 0 && nonZero == 0L
        val pb = playback.info.value
        val d = linkedMapOf(
            "nivel_max_dbfs" to if (digitalSilence) "silêncio digital (todas as amostras = 0)" else "%.1f".format(maxDb),
            "nivel_medio_dbfs" to if (digitalSilence) "-" else "%.1f".format(avg),
            "frames_capturados_5s" to "$frames (${"%.0f".format(frames / 5.0)} por segundo)",
            "blocos_com_amostra_nao_nula" to "$nonZero de $chunks",
            "players_registrados_qualquer_estado" to pb.registeredMediaPlayers.toString(),
            "erro_captura" to (cap.error ?: "-"),
        )
        if (frames < sr * 3) return StepResult(id, Verdict.FAIL, "A captura parou de entregar áudio ($frames frames em 5 s).", d)
        if (control) {
            return when {
                digitalSilence -> StepResult(id, Verdict.FAIL,
                    "Zeros também com o outro app: a captura não recebe áudio de nenhum app (restrição do sistema/HyperOS, ou nada tocando).", d)
                maxDb > -60f -> StepResult(id, Verdict.PASS,
                    "Captura funciona com outro app (pico %.1f dBFS). Zeros com o Spotify indicam bloqueio pela política do próprio Spotify.".format(maxDb), d)
                else -> StepResult(id, Verdict.WARN, "Sinal muito baixo (pico %.1f dBFS): confira se o outro app estava tocando.".format(maxDb), d)
            }
        }
        val ctx = if (mode == LabMode.B_REPLACE) " com o Spotify silenciado" else ""
        return when {
            digitalSilence -> StepResult(id, Verdict.FAIL,
                (if (mode == LabMode.B_REPLACE) "Buffers digitalmente zerados com o Spotify silenciado. "
                else "Buffers digitalmente zerados: a sessão de captura funciona, mas nenhum áudio capturável está sendo mixado. ") +
                    "Causa mais provável: o app de origem não permite captura por terceiros. Compare com o Controle positivo.", d)
            maxDb > -50f -> StepResult(id, Verdict.PASS, "Música capturada$ctx (pico %.1f dBFS).".format(maxDb), d)
            maxDb > -75f -> StepResult(id, Verdict.WARN, "Sinal capturado muito baixo$ctx (pico %.1f dBFS).".format(maxDb), d)
            else -> StepResult(id, Verdict.FAIL, "Sinal capturado praticamente inaudível$ctx (pico %.1f dBFS).".format(maxDb), d)
        }
    }

    private class Peak(val delayMs: Float, val snr: Float)

    private suspend fun recordWithTap(seconds: Float): Triple<MicRecorder.Recording, FloatArray, Long> = coroutineScope {
        val cap = AudioRuntime.capture ?: error("captura inativa")
        val rec = mic.record(seconds) { cap.startTap(seconds) }
        withTimeoutOrNull(1500) { while (!cap.tapComplete()) delay(20) }
        val (tap, tapStart) = cap.takeTap() ?: error("sem dados da captura")
        Triple(rec, tap, tapStart)
    }

    private fun peaks(mic: MicRecorder.Recording, tap: FloatArray, tapStartNs: Long): List<Peak> {
        val flat = NativeEngine.nativeGccPhat(tap, mic.samples, sr, 1500f, 20f, 3)
        val deltaMs = (mic.startNs - tapStartNs) / 1e6f
        return (0 until flat.size / 3).map { Peak(flat[3 * it] + deltaMs, flat[3 * it + 2]) }.filter { it.snr >= 6f && it.delayMs > -50f }
            .sortedBy { it.delayMs }
    }

    private fun rmsDb(x: FloatArray): Float {
        var a = 0.0
        for (v in x) a += v * v
        return (10 * log10(a / max(1, x.size) + 1e-20)).toFloat()
    }

    private suspend fun duplication(mode: LabMode): StepResult {
        if (AudioRuntime.capture == null) return StepResult("duplication", Verdict.FAIL, "Captura não está ativa.")
        val saved = fx.globals.value
        try {
            fx.updateGlobals { it.copy(masterDb = -60f) }
            delay(400)
            val (micA, tapA, tA) = recordWithTap(6f)
            if (tapA.none { it != 0f }) {
                return StepResult("duplication", Verdict.FAIL,
                    "Impossível medir: a captura entregou somente zeros, então não há referência para encontrar a música no microfone. " +
                        "(Isso não significa que o microfone falhou.)", mapOf("mic_fonte" to micA.source, "nivel_mic_db" to "%.1f".format(rmsDb(micA.samples))))
            }
            fx.updateGlobals { saved.copy(masterDb = 0f, bypass = true, parallel = false) }
            delay(600)
            val (micB, tapB, tB) = recordWithTap(6f)
            val pa = peaks(micA, tapA, tA)
            val pb = peaks(micB, tapB, tB)
            val d = linkedMapOf(
                "mic_fonte" to micA.source,
                "nivel_mic_copia_muda_db" to "%.1f".format(rmsDb(micA.samples)),
                "nivel_mic_copia_ativa_db" to "%.1f".format(rmsDb(micB.samples)),
                "picos_copia_muda" to pa.joinToString { "%.0f ms (snr %.0f)".format(it.delayMs, it.snr) }.ifEmpty { "nenhum" },
                "picos_copia_ativa" to pb.joinToString { "%.0f ms (snr %.0f)".format(it.delayMs, it.snr) }.ifEmpty { "nenhum" },
            )
            return if (mode == LabMode.A_PARALLEL) {
                val orig = pa.firstOrNull() ?: return StepResult("duplication", Verdict.WARN,
                    "O microfone não identificou a música original vinda da JBL (aproxime o celular e aumente o volume).", d)
                val copy = pb.firstOrNull { it.delayMs > orig.delayMs + 15f }
                d["atraso_original_ms"] = "%.0f".format(orig.delayMs)
                if (copy != null) {
                    d["atraso_copia_ms"] = "%.0f".format(copy.delayMs)
                    d["defasagem_copia_ms"] = "%.0f".format(copy.delayMs - orig.delayMs)
                    StepResult("duplication", Verdict.INFO,
                        "Duplicação medida: a cópia chega %.0f ms depois do original. Por isso o modo A só serve para efeitos aditivos.".format(copy.delayMs - orig.delayMs), d)
                } else StepResult("duplication", Verdict.WARN, "Original detectado, mas a cópia não foi identificada no microfone.", d)
            } else {
                val origAudible = pa.isNotEmpty()
                val copy = pb.firstOrNull()
                copy?.let { d["atraso_copia_ms"] = "%.0f".format(it.delayMs) }
                when {
                    origAudible -> StepResult("duplication", Verdict.FAIL,
                        "O original do Spotify AINDA é audível na JBL (pico em %.0f ms): haverá duplicação.".format(pa.first().delayMs), d)
                    copy == null -> StepResult("duplication", Verdict.WARN, "Nem o original nem a cópia foram identificados no microfone.", d)
                    pb.size > 1 -> StepResult("duplication", Verdict.WARN, "Mais de uma versão detectada com a cópia ativa.", d)
                    else -> StepResult("duplication", Verdict.PASS,
                        "Original silenciado; apenas a versão do FX Studio chega à JBL (atraso total %.0f ms após a captura).".format(copy.delayMs), d)
                }
            }
        } finally {
            fx.updateGlobals { saved }
        }
    }

    private suspend fun latency(): StepResult = coroutineScope {
        if (!AudioRuntime.state.value.running) return@coroutineScope StepResult("latency", Verdict.FAIL, "Motor parado: inicie uma fonte (captura ou sinal de teste).")
        val clicks = mutableListOf<Long>()
        val job = async { mic.record(7.5f) }
        delay(700)
        repeat(5) {
            val before = NativeEngine.nativeLastClickNs()
            NativeEngine.nativeInjectClick()
            val t = withTimeoutOrNull(600) {
                var v = NativeEngine.nativeLastClickNs()
                while (v == before) { delay(5); v = NativeEngine.nativeLastClickNs() }
                v
            }
            if (t != null) clicks += t
            delay(1200)
        }
        val rec = job.await()
        val onsets = NativeEngine.nativeDetectClicks(rec.samples, sr).map { rec.startNs + (it * 1e9).toLong() }
        val lat = clicks.mapNotNull { c -> onsets.firstOrNull { it > c && it - c < 1_000_000_000L }?.let { (it - c) / 1e6f } }
        val st = status()
        val d = linkedMapOf(
            "cliques_emitidos" to clicks.size.toString(), "cliques_detectados" to lat.size.toString(),
            "latencias_ms" to lat.joinToString { "%.0f".format(it) },
            "latencia_reportada_oboe_ms" to if (st.outputLatencyMs >= 0) "%.0f".format(st.outputLatencyMs) else "indisponível",
            "api" to st.audioApi, "buffer_frames" to st.bufferFrames.toString(), "saida" to routes.route.value.label,
        )
        if (lat.size < 3) return@coroutineScope StepResult("latency", Verdict.WARN,
            "Só ${lat.size}/5 cliques detectados pelo microfone (aumente o volume / aproxime da JBL).", d)
        val sorted = lat.sorted()
        val median = sorted[sorted.size / 2]
        d["mediana_ms"] = "%.0f".format(median)
        StepResult("latency", Verdict.INFO, "Latência de saída medida: %.0f ms (mediana; inclui Bluetooth).".format(median), d)
    }

    private suspend fun echoAudibleParallel(run: LabRun): StepResult {
        if (AudioRuntime.capture == null) return StepResult("effect_audible", Verdict.FAIL, "Captura não está ativa.")
        val echo = fx.def("echo") ?: return StepResult("effect_audible", Verdict.FAIL, "Echo indisponível")
        val savedG = fx.globals.value
        val savedE = fx.effects.value[echo.id]
        try {
            fx.updateGlobals { it.copy(parallel = true, bypass = false, masterDb = 0f, mix = 1f, intensity = 1f) }
            fx.setParam("echo", "time", 400f); fx.setParam("echo", "feedback", 0f); fx.setParam("echo", "mix", 0.5f)
            fx.setParam("echo", "width", 0f); fx.setIntensity("echo", 1f)
            fx.setEnabled("echo", true)
            delay(800)
            val (m, tap, t0) = recordWithTap(6f)
            val p = peaks(m, tap, t0)
            val orig = run.steps["duplication"]?.details?.get("atraso_original_ms")?.toFloatOrNull() ?: p.firstOrNull()?.delayMs
            val offset = run.steps["duplication"]?.details?.get("defasagem_copia_ms")?.toFloatOrNull()
            val d = linkedMapOf("picos" to p.joinToString { "%.0f ms (snr %.0f)".format(it.delayMs, it.snr) }.ifEmpty { "nenhum" })
            if (orig == null) return StepResult("effect_audible", Verdict.WARN, "Original não identificado no microfone.", d)
            val expected = orig + (offset ?: 0f) + 400f
            d["esperado_ms"] = "%.0f".format(expected)
            val hit = p.firstOrNull { abs(it.delayMs - expected) < 35f } ?: p.firstOrNull { offset == null && it.delayMs > orig + 380f }
            return if (hit != null) StepResult("effect_audible", Verdict.PASS,
                "Repetição do Echo detectada na JBL em %.0f ms (esperado ~%.0f ms).".format(hit.delayMs, expected), d)
            else StepResult("effect_audible", Verdict.FAIL, "A repetição do Echo não foi detectada no som da JBL.", d)
        } finally {
            fx.updateGlobals { savedG }
            fx.setEnabled("echo", savedE?.enabled ?: false)
            savedE?.params?.forEach { (k, v) -> fx.setParam("echo", k, v) }
            if (savedE?.params?.isEmpty() != false) fx.resetParams("echo")
        }
    }

    private suspend fun nativeLowpass(on: Boolean) {
        if (on) {
            fx.updateGlobals { it.copy(parallel = false, bypass = false, masterDb = 0f, mix = 1f, intensity = 1f) }
            fx.setParam("low_pass", "cutoff", 400f); fx.setParam("low_pass", "resonance", 0.707f); fx.setParam("low_pass", "slope", 1f)
            fx.setIntensity("low_pass", 1f)
        }
        fx.setEnabled("low_pass", on)
    }

    private suspend fun lowpassAudible(what: String, toggle: suspend (Boolean) -> Unit): StepResult {
        val savedG = fx.globals.value
        val savedLp = fx.effects.value["low_pass"]
        try {
            toggle(true)
            delay(500)
            val rec = coroutineScope {
                val job = async { mic.record(8.5f) }
                delay(4250)
                toggle(false)
                job.await()
            }
            return hfDropResult(rec, what)
        } finally {
            if (what.contains("FX Studio")) {
                fx.updateGlobals { savedG }
                fx.setEnabled("low_pass", savedLp?.enabled ?: false)
                if (savedLp != null) savedLp.params.forEach { (k, v) -> fx.setParam("low_pass", k, v) } else fx.resetParams("low_pass")
            }
        }
    }

    private fun hfDropResult(rec: MicRecorder.Recording, what: String): StepResult {
        val s = rec.samples
        val half = s.size / 2
        val skip = sr / 2
        if (half <= skip * 2) return StepResult("effect_audible", Verdict.FAIL, "Gravação curta demais.")
        val on = s.copyOfRange(skip, half - skip / 2)
        val off = s.copyOfRange(half + skip, s.size)
        fun ratio(x: FloatArray) = NativeEngine.nativeBandRmsDb(x, sr, 2000f, 8000f) - NativeEngine.nativeBandRmsDb(x, sr, 150f, 600f)
        val rOn = ratio(on)
        val rOff = ratio(off)
        val drop = rOff - rOn
        val d = mapOf(
            "agudos_vs_graves_ligado_db" to "%.1f".format(rOn), "agudos_vs_graves_desligado_db" to "%.1f".format(rOff),
            "queda_de_agudos_db" to "%.1f".format(drop), "nivel_mic_db" to "%.1f".format(rmsDb(s)), "mic_fonte" to rec.source,
        )
        return when {
            rmsDb(s) < -75f -> StepResult("effect_audible", Verdict.FAIL, "Microfone praticamente mudo: a JBL estava tocando?", d)
            drop >= 8f -> StepResult("effect_audible", Verdict.PASS, "$what modificou o som da JBL: −%.1f dB de agudos com o efeito ligado.".format(drop), d)
            drop >= 3f -> StepResult("effect_audible", Verdict.WARN, "Efeito fraco no som da JBL (−%.1f dB de agudos).".format(drop), d)
            else -> StepResult("effect_audible", Verdict.FAIL, "Nenhuma mudança mensurável no som da JBL (%.1f dB).".format(drop), d)
        }
    }

    private suspend fun directLowpass(what: String): StepResult {
        if (!direct.status.value.attached) return StepResult("effect_audible", Verdict.FAIL, "Efeitos diretos não estão anexados a nenhuma sessão.")
        val saved = direct.settings.value
        try {
            return lowpassAudible("Low Pass direto na $what") { on ->
                direct.update { it.copy(filter = if (on) DirectFilter.LOW_PASS else DirectFilter.OFF, cutoff = 400f, resonance = 0.707f, autoFilterOn = false) }
            }
        } finally {
            direct.update { saved }
        }
    }

    private fun padsRunning(): Boolean {
        val rt = AudioRuntime.state.value
        return rt.running && rt.source == com.fxstudio.app.audio.SourceKind.PADS
    }

    /** Independent Mode: 10 pads at once for 8 s; measures CPU, XRuns, clipping, limiter, NaN resets. */
    private suspend fun multiPads(): StepResult {
        if (!padsRunning()) return StepResult("multi_pads", Verdict.FAIL, "Ative a mesa independente (Modo Independente › ATIVAR MESA).")
        val padIds = listOf("src:drone", "src:groove", "src:siren", "src:riser", "src:explosion", "src:airhorn", "echo", "hall_reverb", "flanger", "scratch")
            .filter { fx.padIndex(it) >= 0 }
        val before = status()
        val saved = fx.globals.value
        fx.updateGlobals { it.copy(masterDb = saved.masterDb - 12f) }
        padIds.forEach { fx.padDown(it, com.fxstudio.app.state.FxController.PAD_IDLE) }
        var cpuMax = 0f
        var cpuSum = 0f
        var n = 0
        var padsMax = 0
        var minGain = 1f
        try {
            repeat(32) {
                delay(250)
                val s = status()
                cpuMax = max(cpuMax, s.cpuLoadPercent)
                cpuSum += s.cpuLoadPercent
                n++
                padsMax = max(padsMax, s.padsActive)
                minGain = kotlin.math.min(minGain, s.limiterGain)
            }
        } finally {
            fx.padsAllOff()
            fx.updateGlobals { saved }
        }
        val after = status()
        val xruns = if (before.xruns >= 0 && after.xruns >= 0) after.xruns - before.xruns else -1
        val d = linkedMapOf(
            "pads_disparados" to padIds.size.toString(), "pads_ativos_max" to padsMax.toString(),
            "cpu_callback_media" to "%.1f%%".format(if (n > 0) cpuSum / n else 0f), "cpu_callback_max" to "%.1f%%".format(cpuMax),
            "xruns_durante_teste" to if (xruns >= 0) xruns.toString() else "indisponível",
            "eventos_clipping" to (after.clipEvents - before.clipEvents).toString(),
            "limitador_reducao_max_db" to "%.1f".format(20 * log10(minGain.coerceIn(1e-4f, 1f))),
            "resets_nan" to (after.nanResets - before.nanResets).toString(),
            "api" to after.audioApi, "compartilhado" to if (after.sharedMode) "sim" else "não",
        )
        val problems = mutableListOf<String>()
        if (xruns > 0) problems += "$xruns falhas de buffer (XRuns)"
        if (cpuMax >= 80f) problems += "CPU do callback chegou a %.0f%%".format(cpuMax)
        if (padsMax < padIds.size - 1) problems += "só $padsMax de ${padIds.size} pads soaram juntos"
        if (after.nanResets > before.nanResets) problems += "resets de NaN"
        return if (problems.isEmpty()) StepResult("multi_pads", Verdict.PASS,
            "${padIds.size} pads simultâneos sem falhas (CPU máx. %.0f%%).".format(cpuMax), d)
        else StepResult("multi_pads", Verdict.WARN, problems.joinToString("; "), d)
    }

    /** Independent Mode: a drone plays for 40 s while the user switches the output; checks recovery. */
    private suspend fun routeStep(useDrums: Boolean = false): StepResult {
        if (!padsRunning()) return StepResult("route", Verdict.FAIL, "Ative a mesa independente (Modo Independente › ATIVAR MESA).")
        if (useDrums) return drumRun("route", 40) { start, end, samples ->
            val changes = samples.map { it.deviceId }.filter { it > 0 }.distinct().size - 1
            val d = linkedMapOf(
                "rotas_observadas" to samples.map { it.deviceId }.filter { it > 0 }.distinct().joinToString(" → ") { "id $it" },
                "reaberturas_do_stream" to (end.status.restarts - start.status.restarts).toString(),
                "estado_reconectando_visto" to if (samples.any { it.restarting }) "sim" else "não",
                "falha_de_reabertura" to if (samples.any { it.failed }) "sim" else "não",
                "sequenciador_avancando_no_fim" to if (advancedAtEnd(samples)) "sim" else "não",
            )
            when {
                samples.any { it.failed } -> StepResult("route", Verdict.FAIL, "O motor não conseguiu reabrir a saída após a troca de rota.", d)
                !end.status.running || !advancedAtEnd(samples) -> StepResult("route", Verdict.FAIL, "A Drum Machine não voltou a tocar após a troca.", d)
                changes <= 0 -> StepResult("route", Verdict.WARN, "Nenhuma troca de rota foi observada durante os 40 s (a saída foi trocada?).", d)
                else -> StepResult("route", Verdict.PASS, "A Drum Machine acompanhou $changes troca(s) de rota e seguiu tocando.", d)
            }
        }
        val start = status()
        val seen = mutableListOf("${routes.route.value.label} (id ${start.deviceId})")
        var lastDev = start.deviceId
        var sawRestarting = false
        var failed = false
        fx.padDown("src:drone", com.fxstudio.app.state.FxController.PAD_IDLE)
        try {
            repeat(80) {
                delay(500)
                val s = status()
                if (s.restarting) sawRestarting = true
                if (s.failed) failed = true
                if (s.deviceId > 0 && s.deviceId != lastDev) {
                    lastDev = s.deviceId
                    routes.updateFromStream(s.deviceId)
                    seen += "${routes.route.value.label} (id ${s.deviceId})"
                }
            }
        } finally {
            fx.padStop("src:drone")
        }
        val end = status()
        val changes = seen.size - 1
        val d = linkedMapOf(
            "rotas_observadas" to seen.joinToString(" → "),
            "reaberturas_do_stream" to (end.restarts - start.restarts).toString(),
            "estado_reconectando_visto" to if (sawRestarting) "sim" else "não",
            "falha_de_reabertura" to if (failed) "sim" else "não",
            "motor_ativo_no_fim" to if (end.running) "sim" else "não",
        )
        return when {
            failed -> StepResult("route", Verdict.FAIL, "O motor não conseguiu reabrir a saída após a troca de rota.", d)
            !end.running -> StepResult("route", Verdict.FAIL, "O motor terminou o teste parado.", d)
            changes == 0 -> StepResult("route", Verdict.WARN, "Nenhuma troca de rota foi observada durante os 40 s (a saída foi trocada?).", d)
            else -> StepResult("route", Verdict.PASS, "O FX Studio acompanhou $changes troca(s) de rota e seguiu tocando.", d)
        }
    }

    private fun sessionStep(): StepResult {
        val all = SessionRegistry.sessions.value
        val log = SessionRegistry.log.value.take(15)
        val d = linkedMapOf("sessoes" to all.joinToString { "${it.packageName}#${it.sessionId}${if (it.open) "" else " (fechada)"} via ${it.via}" }.ifEmpty { "nenhuma" },
            "registro" to log.joinToString(" | ").ifEmpty { "vazio" })
        val sp = all.firstOrNull { it.isSpotify && it.open }
        return when {
            sp != null -> StepResult("session", Verdict.PASS, "Spotify anunciou a sessão ${sp.sessionId} (${sp.via}).", d)
            all.any { it.open } -> StepResult("session", Verdict.WARN,
                "Sessões de outros apps foram anunciadas, mas nenhuma do Spotify.", d)
            else -> StepResult("session", Verdict.FAIL,
                "Nenhuma sessão anunciada. Coerente com relatos de que o Spotify 9.1.6+ deixou de anunciar a sessão a equalizadores de terceiros.", d)
        }
    }

    private fun attachStep(): StepResult {
        val target = SessionRegistry.sessions.value.firstOrNull { it.isSpotify && it.open } ?: SessionRegistry.bestTarget()
            ?: return StepResult("attach", Verdict.FAIL, "Nenhuma sessão disponível para anexar.")
        direct.attach(target.sessionId, target.packageName)
        val st = direct.status.value
        val d = st.components
        val okCount = d.values.count { it == "ok" }
        val dpOk = d.entries.firstOrNull { it.key.startsWith("DynamicsProcessing") }?.value == "ok"
        val who = if (target.packageName == SPOTIFY_PACKAGE) "Spotify" else target.packageName
        return when {
            okCount == 0 -> StepResult("attach", Verdict.FAIL, "Nenhum efeito pôde ser anexado à sessão de $who.", d)
            !dpOk -> StepResult("attach", Verdict.WARN, "$okCount efeitos anexados a $who, mas sem DynamicsProcessing (filtros).", d)
            else -> StepResult("attach", Verdict.PASS, "$okCount efeitos da plataforma anexados à sessão ${target.sessionId} de $who, com controle.", d)
        }
    }

    private suspend fun global0Step(): StepResult {
        val previous = direct.status.value
        direct.attach(0, "global (sessão 0)")
        val comps = direct.status.value.components
        if (comps.values.none { it == "ok" }) {
            restoreDirect(previous)
            return StepResult("global0", Verdict.FAIL, "O Android recusou efeitos na sessão global 0.", comps)
        }
        val r = directLowpass("sessão global 0")
        restoreDirect(previous)
        return r.copy(stepId = "global0", details = r.details + comps)
    }

    private fun restoreDirect(previous: com.fxstudio.app.sessionfx.DirectStatus) {
        val s = previous.session
        if (previous.attached && s != null) direct.attach(s, previous.packageName ?: "") else direct.release()
    }

    // ------------------------------------------------------------------ verdict & report
    // ------------------------------------------------------------------ Drums (mode D)
    private class DrumSample(val tMs: Long, val step: Int, val playing: Boolean, val triggers: Int, val visible: Boolean,
                             val deviceId: Int, val restarting: Boolean, val failed: Boolean, val running: Boolean, val cpu: Float)
    private class DrumSnap(val status: EngineStatus, val poll: com.fxstudio.app.state.DrumPoll)

    private fun drumPollNow(): com.fxstudio.app.state.DrumPoll {
        val n = drums?.catalog?.limits?.maxPads ?: 64
        val b = FloatArray(6 + 3 * n)
        if (NativeEngine.loaded) NativeEngine.nativeDrumPoll(b)
        return com.fxstudio.app.state.DrumPoll.from(b, n)
    }

    private fun snap() = DrumSnap(status(), drumPollNow())

    /** Steps advanced between consecutive samples (unwrapped modulo the pattern length). */
    private fun advance(samples: List<DrumSample>, steps: Int, from: Long = 0, to: Long = Long.MAX_VALUE, onlyHidden: Boolean = false): Int {
        var adv = 0
        for (i in 1 until samples.size) {
            val a = samples[i - 1]; val b = samples[i]
            if (b.tMs < from || b.tMs > to || a.step < 0 || b.step < 0) continue
            if (onlyHidden && (a.visible || b.visible)) continue
            adv += ((b.step - a.step) % steps + steps) % steps
        }
        return adv
    }

    private fun advancedAtEnd(samples: List<DrumSample>): Boolean {
        val tail = samples.takeLast(10)
        return tail.size >= 2 && tail.zipWithNext().any { (a, b) -> a.step >= 0 && b.step >= 0 && a.step != b.step }
    }

    /** A dense test groove on the current kit (restored afterwards). */
    private fun testGroove(dc: com.fxstudio.app.state.DrumController): Map<String, List<Int>> =
        dc.pads.filter { dc.catalog.sound(it.sound)?.phrase != true }.take(16).withIndex().associate { (i, p) ->
            p.id to List(32) { s -> if (((s * 7 + i * 3) % 5) < 2) 100 else 0 }
        }

    /** Plays the Drum Machine for [seconds] (test groove if the pattern is empty) and samples the engine. */
    private suspend fun drumRun(id: String, seconds: Int, periodMs: Long = 250, onSample: (Long) -> Unit = {},
                                evaluate: (DrumSnap, DrumSnap, List<DrumSample>) -> StepResult): StepResult {
        val dc = drums ?: return StepResult(id, Verdict.SKIPPED, "Drums indisponíveis")
        if (!padsRunning()) return StepResult(id, Verdict.FAIL, "Ative a mesa (Drums › ATIVAR).")
        val saved = dc.snapshot()
        if (dc.state.value.pattern.tracks.values.none { t -> t.take(dc.state.value.seq.steps).any { it > 0 } }) dc.setPatternTracks(testGroove(dc))
        val start = snap()
        val samples = mutableListOf<DrumSample>()
        val t0 = System.currentTimeMillis()
        dc.play()
        try {
            while (System.currentTimeMillis() - t0 < seconds * 1000L) {
                delay(periodMs)
                val t = System.currentTimeMillis() - t0
                onSample(t)
                val st = status(); val p = drumPollNow()
                samples += DrumSample(t, p.step, p.playing, p.triggers.sum(), uiVisible(), st.deviceId, st.restarting, st.failed, st.running, st.cpuLoadPercent)
            }
        } finally {
            dc.stop()
            dc.restore(saved)
        }
        return evaluate(start, snap(), samples)
    }

    /** Ghost-trigger check: 20 s with nothing playing must produce zero pad hits. */
    private suspend fun drumIdle(): StepResult {
        val dc = drums ?: return StepResult("drum_idle", Verdict.SKIPPED, "Drums indisponíveis")
        if (!padsRunning()) return StepResult("drum_idle", Verdict.FAIL, "Ative a mesa (Drums › ATIVAR).")
        dc.stop()
        dc.stopAll()
        delay(800)
        val start = drumPollNow()
        val repeating = start.repeating.withIndex().filter { it.value }.map { it.index }
        var last = start
        val fired = linkedMapOf<Int, Int>()
        repeat(80) {
            delay(250)
            val p = drumPollNow()
            for (i in p.triggers.indices) {
                val dlt = p.triggers[i] - last.triggers.getOrElse(i) { 0 }
                if (dlt > 0) fired[i] = (fired[i] ?: 0) + dlt
            }
            last = p
        }
        val names = fired.entries.joinToString { (i, n) -> "${dc.pads.getOrNull(i)?.let { dc.displayName(it) } ?: "pad ${i + 1}"} ×$n" }
        val d = linkedMapOf(
            "pads_que_dispararam" to names.ifEmpty { "nenhum" },
            "repeat_ativo_no_inicio" to if (repeating.isEmpty()) "nenhum" else repeating.joinToString { "pad ${it + 1}" },
            "random_percussion" to "${(dc.state.value.seq.randomPerc * 100).toInt()}% (só age com PLAY)",
            "toques_descartados_por_atraso" to last.stale.toString(),
            "vozes_no_fim" to last.voices.toString(),
        )
        return if (fired.isEmpty()) StepResult("drum_idle", Verdict.PASS, "Nenhum pad disparou em 20 s sem interação.", d)
        else StepResult("drum_idle", Verdict.FAIL, "Disparo sem interação: $names", d)
    }

    /** Dense groove + kit effects at 140 → 90 → 170 BPM; tempo accuracy, CPU, XRuns, lost events. */
    private suspend fun drumStress(): StepResult {
        val dc = drums ?: return StepResult("drum_stress", Verdict.SKIPPED, "Drums indisponíveis")
        if (!padsRunning()) return StepResult("drum_stress", Verdict.FAIL, "Ative a mesa (Drums › ATIVAR).")
        val saved = dc.snapshot()
        dc.setPatternTracks(testGroove(dc))
        val segments = listOf(140f, 90f, 170f)
        dc.setSeq { it.copy(bpm = segments[0], steps = 16, loop = true, swing = 0f, humanize = 0f) }
        var seg = 0
        val bounds = mutableListOf(0L)
        val result = drumRun("drum_stress", 30, periodMs = 200, onSample = { t ->
            val want = (t / 10_000L).toInt().coerceAtMost(2)
            if (want != seg) { seg = want; bounds += t; dc.setSeq { it.copy(bpm = segments[seg]) } }
        }) { start, end, samples ->
            val acc = segments.indices.map { k ->
                val from = (k * 10_000L) + 1_000L
                val to = (k + 1) * 10_000L
                val got = advance(samples, 16, from, to)
                val expected = segments[k] / 60f * 4f * ((to - from) / 1000f)
                got / expected
            }
            val xruns = if (start.status.xruns >= 0 && end.status.xruns >= 0) end.status.xruns - start.status.xruns else -1
            val cpuMax = samples.maxOfOrNull { it.cpu } ?: 0f
            val lost = end.poll.dropped - start.poll.dropped
            val d = linkedMapOf(
                "precisao_140_bpm" to "%.1f%%".format(acc[0] * 100), "precisao_90_bpm" to "%.1f%%".format(acc[1] * 100),
                "precisao_170_bpm" to "%.1f%%".format(acc[2] * 100),
                "batidas_no_teste" to (samples.lastOrNull()?.triggers?.minus(start.poll.triggers.sum()) ?: 0).toString(),
                "cpu_callback_max" to "%.1f%%".format(cpuMax),
                "xruns_durante_teste" to if (xruns >= 0) xruns.toString() else "indisponível",
                "underruns" to (end.status.underruns - start.status.underruns).toString(),
                "eventos_perdidos" to lost.toString(),
                "clipping" to (end.status.clipEvents - start.status.clipEvents).toString(),
                "resets_nan" to (end.status.nanResets - start.status.nanResets).toString(),
            )
            val problems = mutableListOf<String>()
            acc.forEachIndexed { k, a -> if (a < 0.95f || a > 1.05f) problems += "andamento a ${segments[k].toInt()} BPM com %.0f%% do esperado".format(a * 100) }
            if (xruns > 0) problems += "$xruns falhas de buffer (XRuns)"
            if (cpuMax >= 80f) problems += "CPU do callback chegou a %.0f%%".format(cpuMax)
            if (lost > 0) problems += "$lost eventos perdidos"
            if (end.status.nanResets > start.status.nanResets) problems += "resets de NaN"
            if (problems.isEmpty()) StepResult("drum_stress", Verdict.PASS, "Ritmo estável nas 3 velocidades, sem falhas (CPU máx. %.0f%%).".format(cpuMax), d)
            else StepResult("drum_stress", Verdict.WARN, problems.joinToString("; "), d)
        }
        dc.restore(saved)
        return result
    }

    /** The sequencer must keep playing with the app in the background / screen locked. */
    private suspend fun drumBackground(): StepResult = drumRun("drum_background", 40, periodMs = 500) { start, end, samples ->
        val hiddenMs = samples.zipWithNext().filter { (a, b) -> !a.visible && !b.visible }.sumOf { (a, b) -> b.tMs - a.tMs }
        val bpm = drums?.state?.value?.seq?.bpm ?: 120f
        val steps = drums?.state?.value?.seq?.steps ?: 16
        val got = advance(samples, steps, onlyHidden = true)
        val expected = bpm / 60f * 4f * hiddenMs / 1000f
        val d = linkedMapOf(
            "tempo_em_segundo_plano" to "%.1f s".format(hiddenMs / 1000f),
            "passos_em_segundo_plano" to "$got (esperado ~%.0f)".format(expected),
            "xruns" to if (start.status.xruns >= 0 && end.status.xruns >= 0) (end.status.xruns - start.status.xruns).toString() else "indisponível",
            "motor_ativo_no_fim" to if (end.status.running) "sim" else "não",
        )
        when {
            hiddenMs < 8000 -> StepResult("drum_background", Verdict.WARN, "O app ficou visível quase todo o tempo: saia do FX Studio por ~20 s durante o teste.", d)
            got < expected * 0.9f -> StepResult("drum_background", Verdict.FAIL, "O sequenciador parou ou atrasou em segundo plano.", d)
            else -> StepResult("drum_background", Verdict.PASS, "A Drum Machine seguiu tocando %.0f s em segundo plano.".format(hiddenMs / 1000f), d)
        }
    }

    /** Interruptions (other apps' audio, calls, notifications, route glitches): audio and sequencer must continue/recover. */
    private suspend fun interruption(): StepResult = drumRun("interruption", 40, periodMs = 250) { start, end, samples ->
        val restarts = end.status.restarts - start.status.restarts
        val d = linkedMapOf(
            "reaberturas_do_stream" to restarts.toString(),
            "estado_reconectando_visto" to if (samples.any { it.restarting }) "sim" else "não",
            "underruns" to (end.status.underruns - start.status.underruns).toString(),
            "passos_sem_avancar_max" to "%.1f s".format(longestStall(samples) / 1000f),
            "sequenciador_avancando_no_fim" to if (advancedAtEnd(samples)) "sim" else "não",
            "observacao" to "O FX Studio não pede foco de áudio: o som de outros apps é mixado, não interrompe a Drum Machine.",
        )
        when {
            samples.any { it.failed } || !end.status.running -> StepResult("interruption", Verdict.FAIL, "O áudio não voltou após a interrupção.", d)
            !advancedAtEnd(samples) -> StepResult("interruption", Verdict.FAIL, "O sequenciador não estava avançando no fim do teste.", d)
            else -> StepResult("interruption", Verdict.PASS,
                if (restarts > 0) "O motor se reabriu $restarts vez(es) e a Drum Machine seguiu tocando." else "A Drum Machine seguiu tocando durante o teste.", d)
        }
    }

    private fun longestStall(samples: List<DrumSample>): Long {
        var best = 0L; var since = samples.firstOrNull()?.tMs ?: 0L
        for (i in 1 until samples.size) {
            if (samples[i].step != samples[i - 1].step) since = samples[i].tMs else best = max(best, samples[i].tMs - since)
        }
        return best
    }

    /** Persistence across a real app restart: compares a signature of kit, pads, pattern and tempo. */
    private fun persistence(): StepResult {
        val dc = drums ?: return StepResult("persistence", Verdict.SKIPPED, "Drums indisponíveis")
        val s = dc.state.value
        val sig = (com.fxstudio.app.state.DrumStore.encode(s.copy(patterns = emptyList(), kits = emptyList()))).hashCode().toString(16)
        val prefs = context.getSharedPreferences("lab_drums", Context.MODE_PRIVATE)
        val prevSig = prefs.getString("sig", null)
        val prevPid = prefs.getInt("pid", -1)
        val prevAt = prefs.getLong("at", 0L)
        val pid = android.os.Process.myPid()
        val file = File(context.filesDir, "drums.json")
        val d = linkedMapOf(
            "kit" to (s.working?.name ?: "-"), "pads" to (s.working?.pads?.size ?: 0).toString(),
            "padrao" to dc.patternName(), "bpm" to s.seq.bpm.toInt().toString(),
            "arquivo_drums_json" to if (file.exists()) "${file.length()} bytes" else "ainda não gravado",
            "assinatura" to sig,
        )
        prefs.edit().putString("sig", sig).putInt("pid", pid).putLong("at", System.currentTimeMillis()).apply()
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.US)
        return when {
            prevSig == null -> StepResult("persistence", Verdict.INFO,
                "Assinatura registrada. Feche o FX Studio (remova dos recentes), reabra e execute esta etapa de novo.", d)
            prevPid == pid -> StepResult("persistence", Verdict.INFO,
                "O app ainda não foi reaberto desde o registro de ${fmt.format(Date(prevAt))}: feche-o (remova dos recentes) e reabra.", d)
            prevSig == sig -> StepResult("persistence", Verdict.PASS,
                "Após reabrir o app, kit, pads, padrão e BPM são idênticos ao registro de ${fmt.format(Date(prevAt))}.", d)
            else -> StepResult("persistence", Verdict.WARN,
                "Estado diferente do registrado em ${fmt.format(Date(prevAt))} (algo foi alterado antes de fechar?). Novo registro feito.", d)
        }
    }

    fun verdict(r: LabRun): Pair<Verdict, String> = VerdictRules.evaluate(r)

    fun report(r: LabRun, catalog: Catalog): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        val (v, why) = verdict(r)
        sb.appendLine("# FX Studio — Relatório de validação: Modo ${r.mode.code} (${r.mode.title})")
        sb.appendLine()
        sb.appendLine("- Data: ${fmt.format(Date(r.startedAtMs))}")
        r.device.forEach { (k, x) -> sb.appendLine("- $k: $x") }
        sb.appendLine()
        sb.appendLine("## Veredito: ${v.label}")
        sb.appendLine(why)
        sb.appendLine()
        val all = LabProtocol.steps(r.mode)
        val groups = if (r.mode == LabMode.J_DJ) listOf(
            "## Etapas automáticas (executadas pelo app neste aparelho)" to all.filter { !it.physical },
            "## Etapas físicas (dependem de você: rota, tela, ligação, escuta)" to all.filter { it.physical },
        ) else listOf("## Etapas" to all)
        for ((title, steps) in groups) {
            sb.appendLine(title)
            for (step in steps) {
                val res = r.steps[step.id]
                sb.appendLine("### ${step.title} — ${res?.verdict?.label ?: Verdict.SKIPPED.label}")
                if (res != null) {
                    sb.appendLine(res.summary)
                    res.details.forEach { (k, x) -> sb.appendLine("- `$k`: $x") }
                }
                sb.appendLine()
            }
        }
        if (r.mode == LabMode.J_DJ) {
            sb.appendLine("> Testes de desenvolvimento (computador, não neste aparelho): suíte nativa e testes JVM/Robolectric descritos em docs/TESTING.md. " +
                "\"NÃO EXECUTADO\" significa que a etapa não foi rodada neste relatório.")
            sb.appendLine()
        }
        sb.appendLine("## Questionário (escuta na JBL)")
        LabProtocol.questionsFor(r.mode).forEach { q -> sb.appendLine("- ${q.text} **${r.answers[q.id]?.label ?: "-"}**") }
        sb.appendLine("- Qualidade percebida (1–5): **${if (r.quality > 0) r.quality else "-"}**")
        if (r.notes.isNotBlank()) sb.appendLine("- Observações: ${r.notes}")
        sb.appendLine()
        sb.appendLine("## Escuta guiada por efeito")
        LabProtocol.guidedEffects(r.mode).forEach { id ->
            val name = when {
                id.startsWith("src:") -> fx.padDisplayName(id)
                id.startsWith("drum:") || id.startsWith("perf:") -> drumGuidedLabel(id)
                else -> catalog.byId(id)?.name ?: directLabel(id)
            }
            sb.appendLine("- $name: **${r.heard[id]?.label ?: "não testado"}**")
        }
        sb.appendLine()
        sb.appendLine("## Matriz efeito × modo ${r.mode.code} (teórica; confirmar com a escuta)")
        sb.appendLine("| Efeito | Compatibilidade | Observação |")
        sb.appendLine("|---|---|---|")
        catalog.effects.forEach { e ->
            val (c, note) = Compatibility.of(e, r.mode)
            sb.appendLine("| ${e.name} | ${c.label} | $note |")
        }
        val st = status()
        sb.appendLine()
        sb.appendLine("## Saúde do motor no fim do teste")
        sb.appendLine("- API ${st.audioApi}, ${st.sampleRate} Hz, buffer ${st.bufferFrames} frames, CPU ${"%.1f".format(st.cpuLoadPercent)}%")
        sb.appendLine("- underruns ${st.underruns}, descartes ${st.skips}, clipping ${st.clipEvents}, resets NaN ${st.nanResets}, reinícios ${st.restarts}")
        return sb.toString()
    }

    fun save(r: LabRun, catalog: Catalog): File {
        val dir = File(context.filesDir, "reports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(r.startedAtMs))
        File(dir, "validacao-${r.mode.code}-$stamp.json").writeText(reportJson.encodeToString(LabRun.serializer(), r))
        val md = File(dir, "validacao-${r.mode.code}-$stamp.md")
        md.writeText(report(r, catalog))
        return md
    }

    /** Pad index in the current kit for a guided id "drum:<role>" (-1 when the kit has no such instrument). */
    fun drumGuidedPad(id: String): Int {
        val dc = drums ?: return -1
        val role = id.removePrefix("drum:")
        val padId = com.fxstudio.app.state.DrumFactory.resolveRole(role, dc.kit, dc.catalog) ?: return -1
        return dc.pads.indexOfFirst { it.id == padId }
    }

    fun drumGuidedLabel(id: String): String {
        if (id == "perf:fill") return "Drum Fill (performance)"
        val dc = drums ?: return id
        val i = drumGuidedPad(id)
        return if (i >= 0) dc.displayName(dc.pads[i]) else "${id.removePrefix("drum:")} (não existe neste kit)"
    }

    fun savedReports(): List<File> = File(context.filesDir, "reports").listFiles { f -> f.extension == "md" }?.sortedByDescending { it.lastModified() } ?: emptyList()

    private fun status(): EngineStatus {
        val a = FloatArray(EngineStatus.SIZE)
        if (NativeEngine.loaded) NativeEngine.nativeStatus(a)
        return EngineStatus.from(a)
    }

    private fun spotifyVersion(): String? = runCatching {
        context.packageManager.getPackageInfo(SPOTIFY_PACKAGE, 0).versionName
    }.getOrNull()

    private fun deviceInfo(): Map<String, String> = linkedMapOf(
        "Aparelho" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "Build" to Build.DISPLAY,
        "Spotify" to (spotifyVersion() ?: "não instalado"),
        "FX Studio" to "${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})",
        "Saída" to routes.route.value.label,
    )

    companion object {
        private val reportJson = Json { prettyPrint = true }

        fun directLabel(id: String) = when (id) {
            "d_lowpass" -> "Low Pass (direto)"
            "d_highpass" -> "High Pass (direto)"
            "d_reverb" -> "Reverb (direto)"
            "d_tremolo" -> "Tremolo (direto)"
            "d_autopan" -> "Auto Pan (direto)"
            "d_autofilter" -> "Auto Filter (direto)"
            else -> id
        }
    }
}

