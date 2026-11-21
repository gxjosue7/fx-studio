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
            when (stepId) {
                "prep" -> prep(r.mode)
                "capture_signal" -> captureSignal(r.mode)
                "duplication" -> duplication(r.mode)
                "latency" -> latency()
                "effect_audible" -> when (r.mode) {
                    LabMode.A_PARALLEL -> echoAudibleParallel(r)
                    LabMode.B_REPLACE -> lowpassAudible("Low Pass do FX Studio na cópia", { on -> nativeLowpass(on) })
                    LabMode.C_DIRECT -> directLowpass("sessão do Spotify")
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

    // ------------------------------------------------------------------ steps
    private fun prep(mode: LabMode): StepResult {
        routes.refresh(); playback.refresh()
        val route = routes.route.value
        val pb = playback.info.value
        val spotify = spotifyVersion()
        val running = AudioRuntime.state.value
        val d = linkedMapOf(
            "saida" to route.label,
            "spotify" to (spotify ?: "não instalado"),
            "players_ativos" to pb.activeMediaPlayers.toString(),
            "players_com_captura_bloqueada" to pb.captureBlockedPlayers.toString(),
            "motor" to if (running.running) "rodando (${running.source?.label})" else "parado",
        )
        val problems = mutableListOf<String>()
        if (!route.bluetooth) problems += "saída não é Bluetooth (${route.label})"
        if (spotify == null) problems += "Spotify oficial não encontrado"
        if (pb.activeMediaPlayers == 0) problems += "nenhuma reprodução de mídia ativa detectada"
        if (mode != LabMode.C_DIRECT && AudioRuntime.capture == null) problems += "captura não está ativa (toque em Iniciar captura)"
        when (mode) {
            LabMode.A_PARALLEL -> fx.updateGlobals { it.copy(parallel = true, bypass = false) }
            LabMode.B_REPLACE -> fx.updateGlobals { it.copy(parallel = false, bypass = false) }
            LabMode.C_DIRECT -> Unit
        }
        if (mode != LabMode.C_DIRECT) d["modo_saida"] = if (mode == LabMode.A_PARALLEL) "paralelo (só o efeito)" else "completo (substituição)"
        return if (problems.isEmpty()) StepResult("prep", Verdict.PASS, "Ambiente pronto: ${route.label}, Spotify $spotify", d)
        else StepResult("prep", Verdict.WARN, "Pendências: ${problems.joinToString("; ")}", d)
    }

    private suspend fun captureSignal(mode: LabMode): StepResult {
        val cap = AudioRuntime.capture ?: return StepResult("capture_signal", Verdict.FAIL, "Captura não está ativa.")
        val levels = mutableListOf<Float>()
        val f0 = cap.framesRead
        repeat(50) { delay(100); levels += cap.levelDb }
        val maxDb = levels.maxOrNull() ?: -120f
        val avg = levels.average().toFloat()
        val frames = cap.framesRead - f0
        val pb = playback.info.value
        val d = mapOf(
            "nivel_max_dbfs" to "%.1f".format(maxDb), "nivel_medio_dbfs" to "%.1f".format(avg),
            "frames_capturados_5s" to frames.toString(),
            "players_ativos" to pb.activeMediaPlayers.toString(),
            "players_com_captura_bloqueada" to pb.captureBlockedPlayers.toString(),
            "erro_captura" to (cap.error ?: "-"),
        )
        val ctx = if (mode == LabMode.B_REPLACE) " com o Spotify silenciado" else ""
        return when {
            frames < sr * 3 -> StepResult("capture_signal", Verdict.FAIL, "A captura parou de entregar áudio ($frames frames em 5 s).", d)
            maxDb > -50f -> StepResult("capture_signal", Verdict.PASS, "Música capturada$ctx (pico %.1f dBFS).".format(maxDb), d)
            maxDb > -75f -> StepResult("capture_signal", Verdict.WARN, "Sinal capturado muito baixo$ctx (pico %.1f dBFS).".format(maxDb), d)
            else -> StepResult("capture_signal", Verdict.FAIL,
                if (mode == LabMode.B_REPLACE) "Silêncio: ao silenciar o Spotify, a captura também ficou muda. Substituição inviável neste aparelho."
                else "Silêncio total: o Spotify (ou o sistema) não permite capturar o áudio dele neste aparelho.", d)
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
    fun verdict(r: LabRun): Pair<Verdict, String> {
        val a = r.answers
        fun step(id: String) = r.steps[id]?.verdict
        val reasons = mutableListOf<String>()
        fun need(cond: Boolean, why: String) { if (!cond) reasons += why }
        if (LabProtocol.questions.any { it.id !in a }) return Verdict.INFO to "Incompleto: responda o questionário após a escuta guiada."
        need(a["q_continuous"] == Answer.YES, "a música do Spotify foi interrompida")
        need(a["q_audible"] == Answer.YES, "os efeitos não foram claramente audíveis na JBL")
        need(a["q_realtime"] == Answer.YES, "ligar/desligar não respondeu em tempo real")
        return when (r.mode) {
            LabMode.A_PARALLEL -> {
                need(step("capture_signal") == Verdict.PASS, "a captura não recebeu a música")
                need(step("effect_audible") == Verdict.PASS, "o efeito não foi detectado no som da JBL")
                if (reasons.isEmpty()) Verdict.WARN to "PARCIAL: funciona apenas para efeitos aditivos (echo/delay/reverb). " +
                    "O original continua tocando, então efeitos que transformam o som (filtros, distorção, pitch) causariam duplicação."
                else Verdict.FAIL to "NÃO FUNCIONAL: ${reasons.joinToString("; ")}."
            }
            LabMode.B_REPLACE -> {
                need(step("capture_signal") == Verdict.PASS, "a captura emudece junto com o Spotify")
                need(step("duplication") == Verdict.PASS, "o original continua audível (duplicação medida)")
                need(step("effect_audible") == Verdict.PASS, "a mudança do efeito não foi medida na JBL")
                need(a["q_duplication"] == Answer.NO, "você ouviu duplicação")
                if (reasons.isEmpty()) Verdict.PASS to "FUNCIONAL neste aparelho: o som da JBL é o processado pelo FX Studio, todos os efeitos disponíveis. " +
                    "Latência extra: ${r.steps["latency"]?.details?.get("mediana_ms") ?: "?"} ms."
                else Verdict.FAIL to "NÃO FUNCIONAL: ${reasons.joinToString("; ")}."
            }
            LabMode.C_DIRECT -> {
                val viaSession = step("session") == Verdict.PASS && step("attach") == Verdict.PASS && step("effect_audible") == Verdict.PASS
                val viaGlobal = step("global0") == Verdict.PASS
                need(viaSession || viaGlobal, "não foi possível aplicar efeitos ao áudio do Spotify (sessão não anunciada / efeito não medido)")
                need(a["q_duplication"] == Answer.NO, "você ouviu duplicação")
                if (reasons.isEmpty()) Verdict.PASS to "FUNCIONAL ${if (viaSession) "na sessão do Spotify" else "via sessão global 0"}: " +
                    "efeitos da plataforma no caminho original (somente filtros/reverb/tremolo/pan/graves/largura)."
                else Verdict.FAIL to "NÃO FUNCIONAL: ${reasons.joinToString("; ")}."
            }
        }
    }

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
        sb.appendLine("## Etapas")
        for (step in LabProtocol.steps(r.mode)) {
            val res = r.steps[step.id]
            sb.appendLine("### ${step.title} — ${res?.verdict?.label ?: Verdict.SKIPPED.label}")
            if (res != null) {
                sb.appendLine(res.summary)
                res.details.forEach { (k, x) -> sb.appendLine("- `$k`: $x") }
            }
            sb.appendLine()
        }
        sb.appendLine("## Questionário (escuta na JBL)")
        LabProtocol.questions.forEach { q -> sb.appendLine("- ${q.text} **${r.answers[q.id]?.label ?: "-"}**") }
        sb.appendLine("- Qualidade percebida (1–5): **${if (r.quality > 0) r.quality else "-"}**")
        if (r.notes.isNotBlank()) sb.appendLine("- Observações: ${r.notes}")
        sb.appendLine()
        sb.appendLine("## Escuta guiada por efeito")
        LabProtocol.guidedEffects(r.mode).forEach { id ->
            val name = catalog.byId(id)?.name ?: directLabel(id)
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
        File(dir, "validacao-${r.mode.code}-$stamp.json").writeText(Json { prettyPrint = true }.encodeToString(LabRun.serializer(), r))
        val md = File(dir, "validacao-${r.mode.code}-$stamp.md")
        md.writeText(report(r, catalog))
        return md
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

@Suppress("unused")
private fun sqrtSafe(x: Double) = sqrt(max(0.0, x))
