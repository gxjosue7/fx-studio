package com.fxstudio.app.validation

/**
 * Acceptance rules from the specification: a mode is only declared functional with MEASURED
 * evidence at the speaker (microphone) AND the listener's confirmation (questionnaire).
 */
object VerdictRules {
    fun evaluate(r: LabRun): Pair<Verdict, String> {
        val a = r.answers
        fun step(id: String) = r.steps[id]?.verdict
        val reasons = mutableListOf<String>()
        fun need(cond: Boolean, why: String) { if (!cond) reasons += why }
        if (LabProtocol.questionsFor(r.mode).any { it.id !in a }) return Verdict.INFO to "Incompleto: responda o questionário após a escuta guiada."
        if (r.mode == LabMode.I_INDEPENDENT) {
            need(a["q_both"] == Answer.YES, "a música e o som do FX Studio não foram ouvidos juntos")
            need(a["q_continuous"] == Answer.YES, "o Spotify pausou ou abaixou o volume")
            need(a["q_realtime"] == Answer.YES, "o som não saiu imediatamente ao tocar no pad")
            need(a["q_combine"] == Answer.YES, "vários pads simultâneos apresentaram problemas")
            need(a["q_route"] == Answer.YES, "a mudança de rota não foi acompanhada")
            need(a["q_notification"] == Answer.YES, "a notificação ou os controles do Spotify não se comportaram como esperado")
            val lat = step("latency")
            need(lat == Verdict.INFO || lat == Verdict.PASS, "a latência não foi medida")
            need(step("multi_pads") == Verdict.PASS, "o teste de vários pads não passou (CPU/underruns)")
            need(step("route") == Verdict.PASS, "a mudança de rota não foi verificada com sucesso")
            return if (reasons.isEmpty()) Verdict.PASS to ("FUNCIONAL neste aparelho: os sons do FX Studio tocam junto com a música, " +
                "sem interferir no Spotify (latência medida: ${r.steps["latency"]?.details?.get("mediana_ms") ?: "?"} ms).")
            else Verdict.FAIL to "NÃO FUNCIONAL: ${reasons.joinToString("; ")}."
        }
        if (r.mode == LabMode.D_DRUMS) {
            need(a["q_both"] == Answer.YES, "a música e a bateria não foram ouvidas juntas")
            need(a["q_continuous"] == Answer.YES, "o Spotify pausou ou abaixou o volume")
            need(a["q_realtime"] == Answer.YES, "os pads não soaram no momento do toque")
            need(a["q_steady"] == Answer.YES, "o ritmo da Drum Machine não ficou estável")
            need(a["q_bpm"] == Answer.YES, "a mudança de BPM não foi suave")
            need(a["q_artifacts"] == Answer.NO, "houve estalos, cortes ou falhas")
            need(a["q_ghost"] == Answer.NO, "um pad tocou sozinho")
            need(a["q_background"] == Answer.YES, "a bateria parou em segundo plano")
            need(a["q_persist"] == Answer.YES, "kit/padrão não persistiram após reabrir o app")
            val lat = step("latency")
            need(lat == Verdict.INFO || lat == Verdict.PASS, "a latência não foi medida")
            need(step("drum_idle") == Verdict.PASS, "o teste 'nenhum pad toca sozinho' não passou")
            need(step("drum_stress") == Verdict.PASS, "o teste de Drum Machine/efeitos/BPM não passou")
            need(step("drum_background") == Verdict.PASS, "o segundo plano não foi verificado com sucesso")
            need(step("route") == Verdict.PASS, "a mudança de rota não foi verificada com sucesso")
            need(step("interruption") == Verdict.PASS, "a recuperação após interrupção não foi verificada")
            need(step("persistence") == Verdict.PASS, "a persistência não foi comparada após reabrir o app")
            return if (reasons.isEmpty()) Verdict.PASS to ("FUNCIONAL neste aparelho: Drum Pads e Drum Machine tocam junto com a música, " +
                "sem disparos involuntários (latência medida: ${r.steps["latency"]?.details?.get("mediana_ms") ?: "?"} ms).")
            else Verdict.FAIL to "NÃO FUNCIONAL: ${reasons.joinToString("; ")}."
        }
        if (r.mode == LabMode.J_DJ) {
            need(a["q_spotify"] == Answer.YES, "o Spotify não pausou ao entrar no DJ Mode")
            need(a["q_two_decks"] == Answer.YES, "os dois decks não tocaram juntos sem falhas")
            need(a["q_sync"] == Answer.YES, "o SYNC não alinhou as batidas")
            need(a["q_jog"] == Answer.YES, "o jog não respondeu bem")
            need(a["q_fx"] == Answer.YES, "os efeitos não soaram como esperado")
            need(a["q_sampler"] == Answer.YES, "os pads do sampler não tocaram no tempo")
            need(a["q_rec"] == Answer.YES, "a gravação não ficou igual ao ouvido")
            need(a["q_artifacts"] == Answer.NO, "houve estalos, cortes ou travamentos")
            need(a["q_ghost"] == Answer.NO, "algo tocou sozinho")
            need(a["q_heat"] == Answer.NO, "aquecimento ou lentidão após uso prolongado")
            val lat = step("latency")
            need(lat == Verdict.INFO || lat == Verdict.PASS, "a latência não foi medida")
            val st = step("studio_selftest")
            need(st == Verdict.PASS || st == Verdict.WARN, "o autoteste 1.4 (pré-escuta, tom, stems, Remix, loops) não passou (ou não foi executado)")
            for ((id, why) in listOf("dj_selftest" to "o autoteste do motor", "dj_live" to "a sessão ao vivo de 30 s", "route" to "a troca de rota",
                    "dj_background" to "o segundo plano", "dj_screen_off" to "a tela apagada", "interruption" to "as interrupções",
                    "dj_soak" to "a sessão longa")) need(step(id) == Verdict.PASS, "$why não passou (ou não foi executado)")
            return if (reasons.isEmpty()) Verdict.PASS to ("FUNCIONAL neste aparelho: dois decks, efeitos, sampler e gravação estáveis, " +
                "em segundo plano e com a tela apagada (latência medida: ${r.steps["latency"]?.details?.get("mediana_ms") ?: "?"} ms).")
            else Verdict.FAIL to "NÃO VALIDADO: ${reasons.joinToString("; ")}."
        }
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
            LabMode.I_INDEPENDENT, LabMode.D_DRUMS, LabMode.J_DJ -> Verdict.INFO to "-"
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
}
