package com.fxstudio.app.validation

import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjFx
import com.fxstudio.app.state.DjRecorder
import com.fxstudio.app.state.DrumController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * Validation Lab, mode J (DJ Mode). Automatic steps run the engine for real on the phone (offline
 * self-test and a live session with both decks, effects, sampler and recording); physical steps
 * measure what happens while the user changes the route, leaves the app, turns the screen off or
 * takes a call. Every step restores the mixer and leaves the decks paused. Nothing is simulated.
 */
class DjLab(
    private val context: Context,
    private val dj: DjController,
    private val recorder: DjRecorder,
    private val drums: DrumController?,
    private val focusHeld: () -> Boolean,
    private val uiVisible: () -> Boolean,
    private val status: () -> EngineStatus,
    private val startEngine: () -> Unit,
    private val routeLabel: () -> String,
) {
    private fun engineOn(): Boolean = AudioRuntime.state.value.let { it.running && it.source == SourceKind.DJ }

    private suspend fun ensureEngine(): Boolean {
        if (engineOn()) return true
        // the start may ask for the notification permission: posted to the UI thread, never awaited there
        android.os.Handler(android.os.Looper.getMainLooper()).post { startEngine() }
        repeat(40) { if (engineOn()) { delay(300); return true }; delay(100) }
        return engineOn()
    }

    private fun loadedBoth(): Boolean = dj.loads.value.all { it.trackId != null && !it.decoding && it.error == null }

    /** Runs [block] on a scratch session and always puts the mixer and the decks back as they were. */
    private suspend fun <T> session(block: suspend () -> T): T {
        val saved = dj.state.value
        val pos = (0..1).map { dj.fresh(it).position }
        try {
            return block()
        } finally {
            // DjController calls are thread-safe (atomics / timestamped events on the native side)
            dj.pauseAll()
            for (d in 0..1) dj.rollEnd(d)
            for (d in 0..1) dj.loopExit(d)
            dj.restoreSession(saved)
            for (d in 0..1) dj.seek(d, pos[d])
        }
    }

    private suspend fun playBoth(fromFraction: Double = 0.3) {
        for (d in 0..1) {
            val len = max(dj.loads.value[d].durationS, dj.fresh(d).length)
            dj.seek(d, len * fromFraction)
        }
        dj.setCrossfader(0f)
        dj.setFader(0, 0.8f); dj.setFader(1, 0.8f)
        if (dj.hasGrid(0) && dj.hasGrid(1)) { dj.setSyncMaster(0); dj.setSync(1, true) }
        delay(50)
        dj.play(0); dj.play(1)
    }

    private fun mb(b: Long) = "%.1f MB".format(b / 1048576.0)
    private fun nativeHeap() = Debug.getNativeHeapAllocatedSize()
    private fun javaHeap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    // ------------------------------------------------------------------ prep
    fun prep(): StepResult {
        val loads = dj.loads.value
        val d = linkedMapOf<String, String>()
        for (k in 0..1) {
            val e = dj.entry(loads[k].trackId)
            d["deck_${if (k == 0) "a" else "b"}"] = if (e == null) "vazio" else
                "${e.title} · ${if (e.bpm > 0f) "%.2f BPM (%s)".format(e.bpm, if (e.bpmSource == 2) "manual" else "conf. ${(e.bpmConfidence * 100).toInt()}%") else "sem BPM"}"
        }
        d["motor_dj"] = if (engineOn()) "ligado" else "desligado (o teste liga)"
        d["foco_de_audio"] = if (focusHeld()) "com o FX Studio (Spotify pausado)" else "não solicitado ainda"
        d["saida"] = routeLabel()
        val problems = mutableListOf<String>()
        if (!loadedBoth()) problems += "carregue uma música em cada deck (aba DJ)"
        if (!(dj.hasGrid(0) && dj.hasGrid(1))) problems += "sem BPM nos dois decks: SYNC não será medido"
        return if (problems.isEmpty()) StepResult("prep", Verdict.PASS, "Pronto: dois decks carregados com BPM.", d)
        else StepResult("prep", Verdict.WARN, "Pendências: ${problems.joinToString("; ")}", d)
    }

    // ------------------------------------------------------------------ self-test
    suspend fun selfTest(): StepResult {
        if (!NativeEngine.loaded) return StepResult("dj_selftest", Verdict.SKIPPED, "Biblioteca nativa indisponível")
        val out = DoubleArray(19)
        val failedFx = withContext(Dispatchers.Default) { NativeEngine.nativeDjSelfTest(context.cacheDir.path, out) }
        val d = linkedMapOf(
            "bpm_detectado" to "%.3f (erro %.3f; real 124)".format(out[0], out[1]),
            "grade_erro_max_ms" to "%.1f".format(out[2]),
            "posicao_erro_ms_10s" to "%.2f".format(out[4]),
            "sync_erro_max_ms_20s" to "%.2f".format(out[5]),
            "eq_kill_low_db" to "%.1f".format(out[6]),
            "crossfader_centro_db" to "%.2f".format(out[7]),
            "efeitos_testados" to "%.0f (falhas %.0f%s)".format(out[8], out[9], if (failedFx.isNotBlank()) ": $failedFx" else ""),
            "sampler_quantize_erro_ms" to "%.2f".format(out[10]),
            "gravacao" to "%.0f/%.0f quadros, perdidos %.0f, cabeçalho %s".format(out[11], out[12], out[13], if (out[14] > 0.5) "ok" else "INVÁLIDO"),
            "cpu_carga_dj_completa" to "%.1fx tempo real (≈%.0f%% de um núcleo)".format(out[15], if (out[15] > 0) 100.0 / out[15] else 100.0),
            "key_lock" to "tom %.2f%% fora a +8%%; pior callback com 2 decks %.0f us (orçamento ~4000 us)".format(out[17], out[18]),
            "duracao_ms" to "%.0f".format(out[16]),
        )
        val problems = mutableListOf<String>()
        if (out[1] >= 0.05 || out[2] >= 10.0) problems += "análise de BPM imprecisa"
        if (out[4] >= 2.0) problems += "posição imprecisa"
        if (out[5] >= 5.0) problems += "SYNC fora de fase"
        if (out[6] > -40.0) problems += "EQ não corta"
        if (abs(out[7] + 3.01) > 0.5) problems += "curva do crossfader errada"
        if (out[9] > 0) problems += "efeitos com falha"
        if (out[10] >= 2.0) problems += "quantize do sampler fora do tempo"
        if (out[11] != out[12] || out[13] > 0 || out[14] < 0.5) problems += "gravação incompleta"
        if (out[15] < 3.0) problems += "pouca folga de CPU"
        if (out[17] >= 0.5) problems += "key lock muda o tom"
        if (out[18] > 1500.0) problems += "key lock pesado demais neste aparelho (desative o KEY)"
        return if (problems.isEmpty()) StepResult("dj_selftest", Verdict.PASS,
            "Motor do DJ correto neste aparelho (CPU da carga completa: %.1fx tempo real).".format(out[15]), d)
        else StepResult("dj_selftest", Verdict.FAIL, problems.joinToString("; "), d)
    }

    // ------------------------------------------------------------------ 1.4: cue, key, stems, remix, loops
    suspend fun studioSelfTest(): StepResult {
        if (!NativeEngine.loaded) return StepResult("studio_selftest", Verdict.SKIPPED, "Biblioteca nativa indisponível")
        val o = DoubleArray(19)
        withContext(Dispatchers.Default) { NativeEngine.nativeStudioSelfTest(o) }
        val d = linkedMapOf(
            "pre_escuta_isolamento_db" to "%.1f (deck do master dentro do fone)".format(o[0]),
            "tom_detectado" to "${com.fxstudio.app.state.DjKeys.name(o[1].toInt())} (esperado ${com.fxstudio.app.state.DjKeys.name(o[2].toInt())}) em %.0f ms".format(o[3]),
            "stems_velocidade" to "%.1fx tempo real (faixa de 5 min ≈ %.0f s)".format(o[4], if (o[4] > 0) 300.0 / o[4] else -1.0),
            "stems_soma_erro_lsb" to "%.0f".format(o[5]),
            "remix_4stems_keylock_fx" to "%.1fx tempo real, pior callback %.0f us (orçamento ~4000 us)".format(o[6], o[7]),
            "loop_fase_erro_ms" to "%.3f".format(o[8]),
            "sons_de_fabrica" to "%.0f gerados (%.0f com problema) em %.0f ms".format(o[9], o[10], o[11]),
            "sound_fx" to "%.0f sons (%.0f com problema) em %.0f ms".format(o[13], o[14], o[15]),
            "sampler_16_vozes" to "pior callback %.0f us (orçamento ~4000 us)".format(o[16]),
            "brake_e_echo_out" to "brake ${if (o[17] > 0.5) "ok" else "FALHOU"} · echo out ${if (o[18] > 0.5) "ok" else "FALHOU"}",
            "duracao_ms" to "%.0f".format(o[12]),
        )
        val problems = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (o[0] > -60.0) problems += "a pré-escuta vaza o master"
        if (o[1] != o[2]) problems += "detecção de tom errada"
        if (o[5] > 3.0) problems += "stems não somam a faixa"
        if (o[4] < 1.0) problems += "separação mais lenta que o tempo real"
        else if (o[4] < 3.0) warnings += "separação lenta (%.1fx tempo real)".format(o[4])
        if (o[6] < 2.0) problems += "Remix sem folga de CPU"
        if (o[7] > 2000.0) warnings += "pior callback do Remix com key lock alto (%.0f us): use sem KEY LOCK se houver falhas".format(o[7])
        if (o[8] >= 2.0) problems += "loop fora da grade do deck"
        if (o[10] > 0) problems += "sons de fábrica com problema"
        if (o[14] > 0) problems += "sound FX com problema"
        if (o[17] < 0.5 || o[18] < 0.5) problems += "efeitos de performance (brake / echo out) falharam"
        if (o[16] > 2000.0) warnings += "sampler de sound FX pesado (%.0f us com 16 vozes)".format(o[16])
        return when {
            problems.isNotEmpty() -> StepResult("studio_selftest", Verdict.FAIL, problems.joinToString("; "), d)
            warnings.isNotEmpty() -> StepResult("studio_selftest", Verdict.WARN, warnings.joinToString("; "), d)
            else -> StepResult("studio_selftest", Verdict.PASS, "Pré-escuta, tom, stems, Remix e loops corretos neste aparelho (stems %.1fx tempo real).".format(o[4]), d)
        }
    }

    // ------------------------------------------------------------------ live session
    suspend fun live(): StepResult {
        if (!ensureEngine()) return StepResult("dj_live", Verdict.FAIL, "Não foi possível ligar o motor do DJ (foco de áudio ocupado?).")
        if (!loadedBoth()) return StepResult("dj_live", Verdict.FAIL, "Carregue uma música em cada deck na aba DJ.")
        val tmp = File(context.cacheDir, "lab_dj_rec.wav")
        return session {
            playBoth()
            dj.setFxEffect(0, 0, "echo"); dj.setFxMix(0, 0, 0.3f); dj.setFxEnabled(0, 0, true)
            dj.setFxEffect(1, 0, "flanger"); dj.setFxMix(1, 0, 0.5f); dj.setFxEnabled(1, 0, true)
            dj.setFxEffect(DjFx.MASTER, 0, "hall_reverb"); dj.setFxMix(DjFx.MASTER, 0, 0.2f); dj.setFxEnabled(DjFx.MASTER, 0, true)
            val recWanted = !recorder.active
            val recRc = if (recWanted) NativeEngine.nativeRecStart(tmp.path) else -16
            val synced = dj.hasGrid(0) && dj.hasGrid(1)
            val samplerPad = if ((drums?.pads?.size ?: 0) > 0) 0 else -1
            delay(500)
            val heap0 = nativeHeap(); val jheap0 = javaHeap()
            val st0 = status()
            val p0 = (0..1).map { dj.fresh(it) }
            val t0 = SystemClock.elapsedRealtimeNanos()
            var cpuMax = 0f; var cpuSum = 0f; var n = 0
            var phaseMax = 0f
            var bothPlaying = true
            var hits = 0
            for (i in 0 until 120) {  // 30 s
                delay(250)
                val st = status()
                cpuMax = max(cpuMax, st.cpuLoadPercent); cpuSum += st.cpuLoadPercent; n++
                val l1 = dj.fresh(1)
                if (synced && i > 8 && l1.synced) phaseMax = max(phaseMax, abs(l1.phaseError))
                if (!dj.fresh(0).playing || !l1.playing) bothPlaying = false
                if (samplerPad >= 0 && i % 8 == 4) { drums?.trigger(samplerPad, 0.8f); hits++ }
            }
            val elapsed = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
            val p1 = (0..1).map { dj.fresh(it) }
            val st1 = status()
            val heap1 = nativeHeap(); val jheap1 = javaHeap()
            var recFrames = 0L; var recSecs = 0.0; var recDropped = 0L
            if (recRc == 0) {
                recFrames = NativeEngine.nativeRecStop()
                val stt = LongArray(6).also { NativeEngine.nativeRecStatus(it) }
                recDropped = stt[2]
                recSecs = DjRecorder.wavSeconds(tmp)
                tmp.delete()
            }
            val posErr = (0..1).map { d ->
                val expected = elapsed * (1.0 + p1[d].effPitch)
                abs((p1[d].position - p0[d].position) - expected) / expected * 100.0
            }
            val underruns = st1.underruns - st0.underruns
            val xruns = if (st1.xruns >= 0 && st0.xruns >= 0) st1.xruns - st0.xruns else -1
            val d = linkedMapOf(
                "duracao_s" to "%.1f".format(elapsed),
                "decks_tocando_juntos" to if (bothPlaying) "sim, os 30 s" else "NÃO (um deck parou)",
                "erro_posicao_deck_a" to "%.2f%%".format(posErr[0]),
                "erro_posicao_deck_b" to "%.2f%%".format(posErr[1]),
                "sync" to if (synced) "fase máx. %.3f batida (%.1f ms)".format(phaseMax, phaseMax * 60.0 / max(1f, dj.deckBpm(0))) else "não medido (falta BPM)",
                "cpu_callback" to "média %.0f%% · máx %.0f%%".format(if (n > 0) cpuSum / n else 0f, cpuMax),
                "underruns" to underruns.toString(),
                "xruns" to if (xruns >= 0) xruns.toString() else "indisponível",
                "efeitos" to "Echo (A), Flanger (B), Hall Reverb (master)",
                "pads_do_sampler" to if (samplerPad >= 0) "$hits toques" else "kit sem pads",
                "gravacao" to when {
                    !recWanted -> "não testada (uma gravação sua estava em andamento)"
                    recRc != 0 -> "falhou ao iniciar (erro ${-recRc})"
                    else -> "%.1f s gravados de %.1f s, %d amostras perdidas".format(recSecs, recFrames / 48000.0, recDropped)
                },
                "memoria_nativa" to "${mb(heap0)} → ${mb(heap1)}",
                "memoria_java" to "${mb(jheap0)} → ${mb(jheap1)}",
                "saida" to routeLabel(),
            )
            val problems = mutableListOf<String>()
            if (!bothPlaying) problems += "os dois decks não tocaram juntos o tempo todo"
            if (posErr.any { it > 1.5 }) problems += "posição dos decks fora do tempo"
            if (synced && phaseMax > 0.03f) problems += "SYNC perdeu a fase"
            if (underruns > 0 || xruns > 0) problems += "falhas de buffer (underruns $underruns, xruns $xruns)"
            if (cpuMax > 85f) problems += "CPU do áudio acima de 85%"
            if (recWanted && (recRc != 0 || recDropped > 0 || abs(recSecs - recFrames / 48000.0) > 0.2 || recSecs < elapsed * 0.9)) problems += "gravação incompleta"
            if (problems.isEmpty()) StepResult("dj_live", Verdict.PASS,
                "Dois decks + efeitos + sampler + gravação por 30 s sem falhas (CPU máx. %.0f%%).".format(cpuMax), d)
            else StepResult("dj_live", if (problems.size == 1 && (cpuMax > 85f)) Verdict.WARN else Verdict.FAIL, problems.joinToString("; "), d)
        }
    }

    // ------------------------------------------------------------------ physical steps
    private class Sample(val tMs: Long, val st: EngineStatus, val pos: List<Double>, val playing: List<Boolean>, val visible: Boolean,
                         val interactive: Boolean, val route: String)

    private suspend fun record(seconds: Int, periodMs: Long = 250): List<Sample> {
        val pm = context.getSystemService(PowerManager::class.java)
        val out = ArrayList<Sample>()
        val t0 = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t0 < seconds * 1000L) {
            val l = (0..1).map { dj.fresh(it) }
            out += Sample(SystemClock.elapsedRealtime() - t0, status(), l.map { it.position }, l.map { it.playing }, uiVisible(),
                pm?.isInteractive ?: true, routeLabel())
            delay(periodMs)
        }
        return out
    }

    /** Seconds of audio the decks advanced while [cond] held (playing samples only). */
    private fun advanced(samples: List<Sample>, cond: (Sample) -> Boolean): Pair<Double, Double> {
        var adv = 0.0; var wall = 0.0
        for (i in 1 until samples.size) {
            val a = samples[i - 1]; val b = samples[i]
            if (!cond(a) || !cond(b)) continue
            wall += (b.tMs - a.tMs) / 1000.0
            if (a.playing[0] && b.playing[0]) adv += b.pos[0] - a.pos[0]
        }
        return adv to wall
    }

    suspend fun route(): StepResult {
        if (!ensureEngine()) return StepResult("route", Verdict.FAIL, "Não foi possível ligar o motor do DJ.")
        if (!loadedBoth()) return StepResult("route", Verdict.FAIL, "Carregue uma música em cada deck na aba DJ.")
        return session {
            playBoth()
            val s = record(40)
            val routes = s.map { it.route }.distinct()
            val restarts = s.last().st.restarts - s.first().st.restarts
            val failed = s.any { it.st.failed }
            val pausedOnChange = s.zipWithNext().any { (a, b) -> a.route != b.route && a.playing.any { it } } && s.any { !it.playing[0] && !it.playing[1] }
            val d = linkedMapOf("rotas" to routes.joinToString(" → "), "reaberturas_do_fluxo" to restarts.toString(),
                "pausa_de_seguranca" to if (pausedOnChange) "sim (decks pausaram na troca)" else "não observada",
                "motor_no_fim" to if (s.last().st.running) "rodando" else "parado")
            when {
                failed -> StepResult("route", Verdict.FAIL, "O motor não conseguiu reabrir a saída após a troca de rota.", d)
                routes.size < 2 && restarts <= 0 -> StepResult("route", Verdict.WARN, "Nenhuma troca de rota observada nos 40 s (a saída foi trocada?).", d)
                !s.last().st.running && !s.last().st.restarting -> StepResult("route", Verdict.FAIL, "O motor terminou parado após a troca.", d)
                else -> StepResult("route", Verdict.PASS, "O motor acompanhou a troca de rota" +
                    if (pausedOnChange) " e os decks pausaram com segurança ao desconectar." else ".", d)
            }
        }
    }

    suspend fun background(screenOff: Boolean): StepResult {
        val id = if (screenOff) "dj_screen_off" else "dj_background"
        if (!ensureEngine()) return StepResult(id, Verdict.FAIL, "Não foi possível ligar o motor do DJ.")
        if (!loadedBoth()) return StepResult(id, Verdict.FAIL, "Carregue uma música em cada deck na aba DJ.")
        return session {
            playBoth(0.1)
            val s = record(40, 500)
            val cond: (Sample) -> Boolean = if (screenOff) { x -> !x.interactive } else { x -> !x.visible && x.interactive }
            val (adv, wall) = advanced(s, cond)
            val rate = 1.0 + dj.fresh(0).effPitch
            val d = linkedMapOf("tempo_na_condicao_s" to "%.1f".format(wall), "audio_avancou_s" to "%.1f".format(adv),
                "esperado_s" to "%.1f".format(wall * rate), "underruns" to (s.last().st.underruns - s.first().st.underruns).toString())
            val what = if (screenOff) "com a tela apagada" else "em segundo plano"
            when {
                wall < 8.0 -> StepResult(id, Verdict.WARN, if (screenOff) "A tela não ficou apagada por tempo suficiente (≥ 10 s)." else
                    "O FX Studio não ficou em segundo plano por tempo suficiente (≥ 10 s em outro app).", d)
                adv < wall * rate * 0.9 -> StepResult(id, Verdict.FAIL, "A reprodução parou ou atrasou $what.", d)
                else -> StepResult(id, Verdict.PASS, "Os decks seguiram tocando %.0f s $what.".format(wall), d)
            }
        }
    }

    suspend fun interruption(): StepResult {
        if (!ensureEngine()) return StepResult("interruption", Verdict.FAIL, "Não foi possível ligar o motor do DJ.")
        if (!loadedBoth()) return StepResult("interruption", Verdict.FAIL, "Carregue uma música em cada deck na aba DJ.")
        return session {
            playBoth()
            val mark = dj.focusLog.size
            val s = record(40)
            val ev = dj.focusLog.drop(mark)
            val transient = ev.any { it.second.startsWith("perda temporária") }
            val permanent = ev.any { it.second.startsWith("perda definitiva") }
            val resumed = ev.any { it.second.startsWith("retomou") }
            val d = linkedMapOf("eventos" to if (ev.isEmpty()) "nenhum" else ev.joinToString(" | ") { "%.1f s: %s".format((it.first - (ev.first().first)) / 1000.0, it.second) },
                "decks_tocando_no_fim" to if (s.last().playing.any { it }) "sim" else "não")
            when {
                ev.isEmpty() -> StepResult("interruption", Verdict.WARN, "Nenhuma interrupção aconteceu nos 40 s (ligação ou outro player).", d)
                transient && !resumed && !permanent -> StepResult("interruption", Verdict.FAIL, "Depois da ligação os decks não voltaram sozinhos.", d)
                permanent && s.last().playing.any { it } && !transient -> StepResult("interruption", Verdict.FAIL, "Outro player começou e os decks continuaram tocando.", d)
                else -> StepResult("interruption", Verdict.PASS, buildString {
                    if (transient) append("Ligação/aviso: pausou e ${if (resumed) "voltou sozinho" else "aguardou"}. ")
                    if (permanent) append("Outro player: pausou sem voltar sozinho.")
                }.trim(), d)
            }
        }
    }

    suspend fun soak(minutes: Int = 10): StepResult {
        if (!ensureEngine()) return StepResult("dj_soak", Verdict.FAIL, "Não foi possível ligar o motor do DJ.")
        if (!loadedBoth()) return StepResult("dj_soak", Verdict.FAIL, "Carregue uma música em cada deck na aba DJ.")
        return session {
            playBoth()
            for (k in 0..1) dj.autoLoop(k, 16.0)  // keeps both decks playing for the whole session
            dj.setFxEffect(0, 0, "echo"); dj.setFxMix(0, 0, 0.25f); dj.setFxEnabled(0, 0, true)
            dj.setFxEffect(1, 0, "phaser"); dj.setFxMix(1, 0, 0.4f); dj.setFxEnabled(1, 0, true)
            val heap0 = nativeHeap()
            val st0 = status()
            var cpuMax = 0f; var cpuSum = 0f; var n = 0
            var stopped = 0
            val firstMin = ArrayList<Float>(); val lastMin = ArrayList<Float>()
            val total = minutes * 60
            for (sec in 0 until total) {
                delay(1000)
                val st = status()
                cpuMax = max(cpuMax, st.cpuLoadPercent); cpuSum += st.cpuLoadPercent; n++
                if (sec < 60) firstMin += st.cpuLoadPercent
                if (sec >= total - 60) lastMin += st.cpuLoadPercent
                if (!dj.fresh(0).playing || !dj.fresh(1).playing) stopped++
                if (sec % 4 == 2 && (drums?.pads?.size ?: 0) > 0) drums?.trigger(0, 0.7f)
            }
            val st1 = status()
            val heapGrowth = nativeHeap() - heap0
            val underruns = st1.underruns - st0.underruns
            val d = linkedMapOf(
                "duracao_min" to minutes.toString(),
                "cpu" to "média %.0f%% · máx %.0f%% · 1º min %.0f%% · último min %.0f%%".format(cpuSum / max(1, n), cpuMax,
                    firstMin.average().toFloat(), lastMin.average().toFloat()),
                "underruns" to underruns.toString(),
                "crescimento_memoria_nativa" to mb(heapGrowth),
                "segundos_com_deck_parado" to stopped.toString(),
                "aquecimento" to "não mensurável pelo app: avalie ao toque e no questionário",
            )
            val problems = mutableListOf<String>()
            if (stopped > 3) problems += "um deck parou durante a sessão"
            if (underruns > 2) problems += "$underruns falhas de buffer"
            if (heapGrowth > 15L * 1048576) problems += "memória cresceu ${mb(heapGrowth)}"
            if (cpuMax > 85f) problems += "CPU acima de 85%"
            if (problems.isEmpty()) StepResult("dj_soak", Verdict.PASS, "$minutes min estáveis: sem falhas, memória estável (CPU máx. %.0f%%).".format(cpuMax), d)
            else StepResult("dj_soak", Verdict.FAIL, problems.joinToString("; "), d)
        }
    }
}
