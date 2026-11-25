package com.fxstudio.app.validation

import kotlinx.serialization.Serializable

@Serializable
enum class LabMode(val code: String, val title: String, val summary: String) {
    I_INDEPENDENT(
        "I", "Modo Independente",
        "O FX Studio toca os próprios sons (pads) por cima de qualquer música, sem captura e sem tocar no Spotify.",
    ),
    D_DRUMS(
        "D", "Drums",
        "Drum Pads e Drum Machine do FX Studio tocando junto com a música (Spotify), pela mesma saída, sem captura.",
    ),
    J_DJ(
        "J", "DJ Mode",
        "Dois decks com músicas do celular, mixer, efeitos, sampler e gravação. Ao entrar, o Spotify pausa (foco de áudio).",
    ),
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
    /** Depends on the user doing something with the phone (route, screen, calls) vs fully automatic. */
    val physical: Boolean = false,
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

    val independentQuestions = listOf(
        LabQuestion("q_both", "1. Você ouviu a música do Spotify E o som do FX Studio ao mesmo tempo, na JBL?", Answer.YES),
        LabQuestion("q_continuous", "2. O Spotify continuou tocando sem pausar nem abaixar o volume?", Answer.YES),
        LabQuestion("q_realtime", "3. O som saiu logo ao tocar no pad (sem atraso incômodo)?", Answer.YES),
        LabQuestion("q_combine", "4. Vários pads ao mesmo tempo soaram bem, sem cortes ou estalos?", Answer.YES),
        LabQuestion("q_route", "5. Ao trocar alto-falante ↔ Bluetooth, o FX Studio acompanhou e o Spotify seguiu tocando?", Answer.YES),
        LabQuestion("q_notification", "6. A notificação do FX Studio apareceu, mostrou o estado, sumiu ao parar, e os controles do Spotify funcionaram?", Answer.YES),
    )

    val drumQuestions = listOf(
        LabQuestion("q_both", "1. Você ouviu a música do Spotify E a bateria do FX Studio juntas, na JBL?", Answer.YES),
        LabQuestion("q_continuous", "2. O Spotify continuou tocando sem pausar nem abaixar o volume?", Answer.YES),
        LabQuestion("q_realtime", "3. Os Drum Pads soaram no momento do toque (sem atraso incômodo)?", Answer.YES),
        LabQuestion("q_steady", "4. A Drum Machine manteve o ritmo estável (sem acelerar, atrasar ou falhar)?", Answer.YES),
        LabQuestion("q_bpm", "5. Mudar o BPM com a Drum Machine tocando foi suave, sem cortes?", Answer.YES),
        LabQuestion("q_artifacts", "6. Houve estalos, cortes ou falhas com vários pads e efeitos ao mesmo tempo?", Answer.NO),
        LabQuestion("q_ghost", "7. Algum pad tocou sozinho, sem você tocar nele nem dar PLAY?", Answer.NO),
        LabQuestion("q_background", "8. Com o FX Studio em segundo plano ou a tela bloqueada, a bateria continuou?", Answer.YES),
        LabQuestion("q_persist", "9. Depois de fechar e reabrir o app, kit, pads, padrão e BPM estavam como você deixou?", Answer.YES),
    )

    val djQuestions = listOf(
        LabQuestion("q_spotify", "1. Ao entrar no DJ Mode, o Spotify pausou (sem misturar com os decks)?", Answer.YES),
        LabQuestion("q_two_decks", "2. Os dois decks tocaram juntos sem cortes, estalos ou falhas?", Answer.YES),
        LabQuestion("q_sync", "3. Com SYNC ligado, as batidas das duas músicas ficaram alinhadas?", Answer.YES),
        LabQuestion("q_jog", "4. Scratch e pitch bend no jog responderam bem, sem atraso incômodo?", Answer.YES),
        LabQuestion("q_fx", "5. Os efeitos (nos decks e no master) soaram como esperado e ligaram/desligaram sem estalos?", Answer.YES),
        LabQuestion("q_sampler", "6. Os pads do sampler tocaram no tempo das músicas (com quantize)?", Answer.YES),
        LabQuestion("q_rec", "7. A gravação reproduzida soou igual ao que você ouviu?", Answer.YES),
        LabQuestion("q_artifacts", "8. Houve estalos, cortes, travamentos ou falhas em algum momento?", Answer.NO),
        LabQuestion("q_ghost", "9. Alguma música ou som começou a tocar sozinho, sem você tocar?", Answer.NO),
        LabQuestion("q_heat", "10. Depois de 15 min de uso o celular esquentou de forma preocupante ou ficou lento?", Answer.NO),
    )

    /** What the user checks by ear in the DJ screen (guided step of mode J). */
    val djGuided = listOf(
        "dj:deck_a" to "Deck A tocando", "dj:deck_b" to "Deck B tocando", "dj:xfader" to "Crossfader passando de A para B",
        "dj:eq" to "EQ LOW todo à esquerda corta o grave", "dj:filter" to "FILTER (passa-baixas / passa-altas)",
        "dj:sync" to "SYNC: batidas alinhadas", "dj:fx_deck" to "Efeito num deck (FX pad)", "dj:fx_master" to "Efeito no master",
        "dj:roll" to "ROLL (segurar e soltar)", "dj:scratch" to "Scratch no jog", "dj:sampler" to "Pad do sampler",
        "dj:rec" to "Gravação tocada de volta",
        "cue:split" to "PRÉ-ESCUTA SPLIT com fone com fio: L = mix, R = deck com 🎧",
        "cue:usb4" to "Interface USB 4 canais: caixa em 1/2, fone em 3/4 (se tiver uma)",
        "midi:learn" to "Controlador MIDI (USB/Bluetooth): LEARN de PLAY e de um fader (se tiver um)",
        "dj:key" to "Tom (Camelot) aparece no deck após ANALISAR TUDO",
        "dj:loop" to "LOOP de pack entra no compasso do deck",
        "studio:remix" to "Estúdio: stems separados, MUTE/SOLO e trocar bateria em sincronia",
    )

    fun questionsFor(mode: LabMode): List<LabQuestion> = when (mode) {
        LabMode.I_INDEPENDENT -> independentQuestions
        LabMode.D_DRUMS -> drumQuestions
        LabMode.J_DJ -> djQuestions
        else -> questions
    }

    /** Effects played in the guided listening step of each mode (the most relevant per mode). */
    fun guidedEffects(mode: LabMode): List<String> = when (mode) {
        LabMode.I_INDEPENDENT -> listOf("src:explosion", "src:airhorn", "echo", "hall_reverb", "scratch", "glitch")
        LabMode.D_DRUMS -> listOf("drum:kick", "drum:snare", "drum:hh", "drum:oh", "drum:clap", "drum:crash", "drum:tom1", "perf:fill")
        LabMode.J_DJ -> djGuided.map { it.first }
        LabMode.A_PARALLEL -> listOf("echo", "hall_reverb", "ping_pong", "tape_delay", "shimmer_reverb")
        LabMode.B_REPLACE -> listOf("flanger", "phaser", "low_pass", "distortion", "pitch_shifter", "tape_stop")
        LabMode.C_DIRECT -> listOf("d_lowpass", "d_highpass", "d_reverb", "d_tremolo", "d_autopan", "d_autofilter")
    }

    private val controlStep = LabStep("control", "Controle positivo (outro app)",
        "Toque um MP3 local (VLC, app Arquivos) ou um vídeo no navegador — NÃO o Spotify — e execute. Se houver sinal, a captura do " +
            "FX Studio funciona e eventuais zeros com o Spotify vêm da política do próprio Spotify. Depois volte a tocar o Spotify.",
        automatic = true, needsCapture = true)

    fun steps(mode: LabMode): List<LabStep> = when (mode) {
        LabMode.I_INDEPENDENT -> listOf(
            LabStep("prep", "Preparação",
                "Conecte a JBL (alto-falante, não fone — o microfone precisa ouvir a saída). Toque música no Spotify. " +
                    "No FX Studio, aba Efeitos › Modo Independente › ATIVAR MESA. Celular a ~30 cm da JBL.", automatic = true),
            LabStep("latency", "Latência app → JBL (microfone)",
                "Emite 5 cliques pela saída do FX Studio e mede quando chegam ao microfone (inclui o Bluetooth). " +
                    "O tempo do dedo até o app (~20–40 ms) não é mensurável por software e não está incluído.",
                automatic = true, needsMic = true),
            LabStep("multi_pads", "Vários pads simultâneos",
                "Dispara 10 pads ao mesmo tempo por 8 s e mede CPU, falhas de buffer (underruns), clipping e o limitador.", automatic = true),
            LabStep("route", "Mudança de rota",
                "Ao executar, um drone toca por 40 s. Durante esse tempo, troque a saída (desligue o Bluetooth da JBL e religue, " +
                    "ou mude no seletor de saída). Mede se o motor acompanha a nova rota e se recupera.", automatic = true),
            LabStep("guided", "Escuta guiada", "Toque cada pad com o Spotify tocando e marque o que ouviu na JBL.", automatic = false),
        )
        LabMode.D_DRUMS -> listOf(
            LabStep("prep", "Preparação",
                "Conecte a JBL (alto-falante). Toque música no Spotify. No FX Studio: Efeitos › Modo Independente › DRUM PADS › ATIVAR. " +
                    "Escolha um kit com bumbo, caixa e chimbal (ex.: Trap ou Rock). Celular a ~30 cm da JBL.", automatic = true),
            LabStep("latency", "Latência app → JBL (microfone)",
                "Emite 5 cliques pela saída do FX Studio e mede quando chegam ao microfone (inclui o Bluetooth).", automatic = true, needsMic = true),
            LabStep("drum_idle", "Nenhum pad toca sozinho",
                "NÃO toque em nada por 20 s. Com a mesa ativa e a Drum Machine parada, nenhum pad pode disparar. " +
                    "Lista qualquer pad que disparar, Repeat ativo e Random Percussion ligada.", automatic = true),
            LabStep("drum_stress", "Drum Machine + efeitos + mudança de BPM",
                "Toca por 30 s um padrão denso com até 16 pads e os efeitos do kit: 140 BPM, depois 90 e 170 BPM sem parar. " +
                    "Mede a precisão do andamento, CPU, falhas de buffer e eventos perdidos. Seu padrão é restaurado no fim.", automatic = true),
            LabStep("drum_background", "Segundo plano",
                "Ao executar, a Drum Machine começa a tocar. Em até 5 s saia do FX Studio (botão Início) ou bloqueie a tela, " +
                    "espere ~20 s e volte. Mede se o sequenciador continuou tocando sem a tela.", automatic = true),
            LabStep("route", "Mudança de rota com a Drum Machine tocando",
                "Durante 40 s a Drum Machine toca. Desligue e religue o Bluetooth da JBL (ou troque a saída). Mede se o motor acompanha e se recupera.",
                automatic = true),
            LabStep("interruption", "Recuperação após interrupção",
                "Durante 40 s a Drum Machine toca. Provoque uma interrupção: toque um vídeo em outro app por alguns segundos, " +
                    "receba uma notificação ou ligação. Mede se o áudio e o sequenciador seguem/voltam sozinhos.", automatic = true),
            LabStep("persistence", "Persistência de kits e padrões",
                "1ª execução: registra a assinatura do kit, pads, padrão e BPM. Depois feche o FX Studio (remova dos recentes), " +
                    "reabra e execute de novo: os dois registros precisam ser iguais.", automatic = true),
            LabStep("guided", "Escuta guiada", "Toque cada pad com o Spotify tocando e marque o que ouviu na JBL.", automatic = false),
        )
        LabMode.J_DJ -> listOf(
            LabStep("prep", "Preparação",
                "Na aba DJ, carregue uma música em cada deck (de preferência com batida marcada) e volte para cá. " +
                    "Conecte a JBL (alto-falante, para o microfone ouvir) e deixe o celular a ~30 cm dela. " +
                    "O motor do DJ é ligado pelo próprio teste; os decks voltam pausados no fim de cada etapa.", automatic = true),
            LabStep("dj_selftest", "Autoteste do motor no aparelho",
                "Roda no processador do celular, fora do áudio ao vivo: análise de BPM, precisão de posição, SYNC, EQ, crossfader, " +
                    "os ${com.fxstudio.app.state.DjFx.CURATED.size} efeitos do DJ em deck e master, quantize do sampler, gravação e folga de CPU.",
                automatic = true),
            LabStep("studio_selftest", "Autoteste 1.4: pré-escuta, tom, stems, Remix e loops",
                "Roda no processador do celular, fora do áudio ao vivo: isolamento do fone (CUE), detecção de tom, velocidade e exatidão da " +
                    "separação em 4 stems, Remix com key lock e efeitos (pior callback), loops na grade do deck e os 154 sons de fábrica.",
                automatic = true),
            LabStep("dj_live", "Sessão ao vivo de 30 s",
                "Toca os DOIS decks ao mesmo tempo (com SYNC se houver BPM), efeitos em cada deck e no master, pads do sampler e grava a saída. " +
                    "Mede posição, sincronia, CPU, falhas de buffer, memória e a gravação. Abaixe o volume se preferir: o teste usa o seu som.",
                automatic = true),
            LabStep("latency", "Latência app → JBL (microfone)",
                "Emite 5 cliques pela saída do DJ e mede quando chegam ao microfone (inclui o Bluetooth). Base para avaliar CUE e scratch pela JBL.",
                automatic = true, needsMic = true, physical = true),
            LabStep("route", "Troca de rota com os decks tocando",
                "Durante 40 s os decks tocam. Desligue o Bluetooth da JBL (os decks devem PAUSAR, sem ir para o alto-falante), religue e dê PLAY " +
                    "na aba DJ se quiser continuar. Mede se o motor acompanhou a rota e se a pausa de segurança aconteceu.",
                automatic = true, physical = true),
            LabStep("dj_background", "Segundo plano",
                "Ao executar, os decks começam a tocar. Em até 5 s abra OUTRO app (botão Início) e fique nele ~20 s; depois volte. " +
                    "Mede se a reprodução continuou sem a tela do FX Studio.", automatic = true, physical = true),
            LabStep("dj_screen_off", "Tela apagada",
                "Ao executar, os decks tocam. Em até 5 s APAGUE a tela (botão liga/desliga), espere ~20 s e desbloqueie. " +
                    "Mede se a reprodução continuou com a tela desligada.", automatic = true, physical = true),
            LabStep("interruption", "Interrupções (foco de áudio)",
                "Durante 40 s os decks tocam. Receba uma ligação (ou peça uma) e desligue; ou dê play num vídeo em outro app. " +
                    "Ligação: os decks pausam e voltam sozinhos. Outro player: pausam e NÃO voltam sozinhos.", automatic = true, physical = true),
            LabStep("dj_soak", "Sessão longa (10 min)",
                "Os dois decks tocam em loop com efeitos e sampler por 10 minutos. Deixe o celular parado (pode apagar a tela). " +
                    "Mede CPU, falhas de buffer e crescimento de memória ao longo do tempo (aquecimento: observe você).",
                automatic = true, physical = true),
            LabStep("guided", "Escuta guiada (na aba DJ)", "Faça cada ação na aba DJ e marque o que ouviu na JBL.", automatic = false, physical = true),
        )
        LabMode.A_PARALLEL -> listOf(
            LabStep("prep", "Preparação",
                "Conecte a JBL por Bluetooth. Abra o Spotify oficial e toque uma música com batida marcada. " +
                    "Volte ao FX Studio, toque em \"Iniciar captura\" e autorize. Deixe o celular a ~30 cm da JBL.", automatic = true),
            controlStep,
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
            controlStep,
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
