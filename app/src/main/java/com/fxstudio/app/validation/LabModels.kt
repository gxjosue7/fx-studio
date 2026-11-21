package com.fxstudio.app.validation

import kotlinx.serialization.Serializable

@Serializable
enum class LabMode(val code: String, val title: String, val summary: String) {
    A_PARALLEL(
        "A", "Captura paralela",
        "O Spotify continua tocando o original; o FX Studio captura uma cópia e toca SOMENTE o que o efeito acrescenta (ecos, reverb).",
    ),
    B_REPLACE(
        "B", "Captura com substituição",
        "O Spotify fica mudo pelo volume por app do HyperOS; o FX Studio captura e toca a versão processada completa.",
    ),
    C_DIRECT(
        "C", "Direto (AudioEffect na sessão)",
        "Efeitos embutidos do Android aplicados na própria sessão de áudio do Spotify — sem cópia, sem duplicação.",
    ),
}

@Serializable
enum class Verdict(val label: String) { PASS("APROVADO"), FAIL("REPROVADO"), WARN("ATENÇÃO"), INFO("INFO"), SKIPPED("NÃO EXECUTADO") }

@Serializable
data class StepResult(
    val stepId: String,
    val verdict: Verdict,
    val summary: String,
    val details: Map<String, String> = emptyMap(),
    val atMs: Long = 0L,
)

@Serializable
enum class Answer(val label: String) { YES("Sim"), NO("Não"), UNSURE("Não sei") }

@Serializable
enum class Heard(val label: String) { HEARD("Ouvi"), NOT_HEARD("Não ouvi"), PROBLEM("Com problema") }

@Serializable
data class LabRun(
    val mode: LabMode,
    val startedAtMs: Long,
    val device: Map<String, String> = emptyMap(),
    val steps: Map<String, StepResult> = emptyMap(),
    val answers: Map<String, Answer> = emptyMap(),
    val quality: Int = 0,
    val heard: Map<String, Heard> = emptyMap(),
    val notes: String = "",
)

data class LabStep(
    val id: String,
    val title: String,
    val instructions: String,
    val automatic: Boolean,
    val needsMic: Boolean = false,
    val needsCapture: Boolean = false,
)

data class LabQuestion(val id: String, val text: String, val goodAnswer: Answer)

object LabProtocol {
    val questions = listOf(
        LabQuestion("q_continuous", "1. O Spotify continuou tocando normalmente, sem interromper a música?", Answer.YES),
        LabQuestion("q_duplication", "2. Você ouviu a música duplicada, \"embolada\" ou com eco que você NÃO ativou?", Answer.NO),
        LabQuestion("q_audible", "3. Os efeitos modificaram claramente o som ouvido na JBL?", Answer.YES),
        LabQuestion("q_realtime", "4. Ligar/desligar efeitos respondeu na hora (menos de ~0,5 s)?", Answer.YES),
        LabQuestion("q_combine", "5. Foi possível combinar 2 ou mais efeitos ao mesmo tempo?", Answer.YES),
        LabQuestion("q_artifacts", "6. Houve estalos, chiados, cortes ou falhas de áudio?", Answer.NO),
    )

    /** Effects played in the guided listening step of each mode (the most relevant per mode). */
    fun guidedEffects(mode: LabMode): List<String> = when (mode) {
        LabMode.A_PARALLEL -> listOf("echo", "hall_reverb", "ping_pong", "tape_delay", "shimmer_reverb")
        LabMode.B_REPLACE -> listOf("flanger", "phaser", "low_pass", "distortion", "pitch_shifter", "tape_stop")
        LabMode.C_DIRECT -> listOf("d_lowpass", "d_highpass", "d_reverb", "d_tremolo", "d_autopan", "d_autofilter")
    }

    fun steps(mode: LabMode): List<LabStep> = when (mode) {
        LabMode.A_PARALLEL -> listOf(
            LabStep("prep", "Preparação",
                "Conecte a JBL por Bluetooth. Abra o Spotify oficial e toque uma música com batida marcada. " +
                    "Volte ao FX Studio, toque em \"Iniciar captura\" e autorize. Deixe o celular a ~30 cm da JBL.", automatic = true),
            LabStep("capture_signal", "Sinal capturado",
                "Mede por 5 s o nível do áudio capturado enquanto o Spotify toca. Silêncio = o Spotify bloqueia a captura neste aparelho.",
                automatic = true, needsCapture = true),
            LabStep("duplication", "Duplicação e atraso (microfone)",
                "Grava a JBL duas vezes: com a cópia do FX Studio muda e audível. Mede o atraso da cópia em relação ao original.",
                automatic = true, needsMic = true, needsCapture = true),
            LabStep("latency", "Latência de saída (microfone)",
                "Emite 5 cliques curtos pela saída e mede quando chegam ao microfone (inclui Bluetooth).",
                automatic = true, needsMic = true),
            LabStep("effect_audible", "Efeito audível (microfone)",
                "Liga um Echo de 400 ms em modo paralelo e procura a repetição no som gravado da JBL.",
                automatic = true, needsMic = true, needsCapture = true),
            LabStep("guided", "Escuta guiada", "Ative cada efeito da lista pelo botão e marque o que ouviu na JBL.", automatic = false),
        )
        LabMode.B_REPLACE -> listOf(
            LabStep("prep", "Preparação",
                "Com a captura ativa, silencie SOMENTE o Spotify no volume por app do HyperOS " +
                    "(Configurações › Som e vibração › Assistente de som › Ajustar som de mídia em vários apps — o nome pode variar). " +
                    "Mantenha o volume de mídia do sistema alto.", automatic = true),
            LabStep("capture_signal", "Captura com o Spotify mudo",
                "Mede se a captura continua recebendo a música com o Spotify silenciado. Se cair para silêncio, este modo é inviável no aparelho.",
                automatic = true, needsCapture = true),
            LabStep("duplication", "Original realmente silenciado? (microfone)",
                "Grava a JBL com a cópia muda (deve haver silêncio) e com a cópia ativa (deve haver uma única versão da música).",
                automatic = true, needsMic = true, needsCapture = true),
            LabStep("latency", "Latência de saída (microfone)", "Mede a latência acústica da saída do FX Studio (inclui Bluetooth).",
                automatic = true, needsMic = true),
            LabStep("effect_audible", "Efeito audível (microfone)",
                "Alterna um Low Pass de 400 Hz (4 s ligado / 4 s desligado) e mede a queda de agudos no som da JBL.",
                automatic = true, needsMic = true, needsCapture = true),
            LabStep("guided", "Escuta guiada", "Ative cada efeito e marque o que ouviu.", automatic = false),
        )
        LabMode.C_DIRECT -> listOf(
            LabStep("prep", "Preparação",
                "Toque música no Spotify. Para o Spotify anunciar a sessão de áudio: pause e retome a música com o FX Studio aberto, " +
                    "ou abra Spotify › Configurações › Reprodução › Equalizador (se abrir o FX Studio, a sessão é entregue diretamente).",
                automatic = true),
            LabStep("session", "Sessão do Spotify detectada", "Verifica se o Spotify anunciou uma sessão de áudio (registro com horário).",
                automatic = true),
            LabStep("attach", "Anexar efeitos à sessão", "Cria os efeitos da plataforma na sessão e verifica se o FX Studio tem o controle.",
                automatic = true),
            LabStep("effect_audible", "Efeito audível (microfone)",
                "Alterna um Low Pass de 400 Hz na sessão do Spotify e mede a queda de agudos no som da JBL.", automatic = true, needsMic = true),
            LabStep("global0", "Alternativa: sessão global 0 (API obsoleta)",
                "Repete o teste anexando à sessão 0 (mix global). Use apenas se a sessão do Spotify não foi detectada.",
                automatic = true, needsMic = true),
            LabStep("guided", "Escuta guiada", "Ative cada efeito direto e marque o que ouviu.", automatic = false),
        )
    }
}
