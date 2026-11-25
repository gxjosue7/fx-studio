package com.fxstudio.app.audio

import com.fxstudio.app.engine.EngineStatus

/** What the persistent notification shows. Pure function of the engine state (unit-tested). */
data class NotificationContent(val title: String, val text: String, val state: State) {
    enum class State { STARTING, ACTIVE, RECONNECTING, FAILED }
}

object EngineNotificationText {
    fun build(
        source: SourceKind?,
        status: EngineStatus,
        activeEffects: Int,
        routeLabel: String,
        bypass: Boolean,
        drumMachineBpm: Int = 0,  // > 0 while the drum machine is playing
        drumVoices: Int = 0,
        djText: String = "",  // DJ Mode: "A ▶ Title · B ⏸ Title"
    ): NotificationContent {
        if (status.failed) {
            return NotificationContent("FX Studio · Áudio interrompido",
                "A saída não pôde ser reaberta após a troca de rota. Toque para abrir.", NotificationContent.State.FAILED)
        }
        if (status.restarting) {
            return NotificationContent("FX Studio · Reconectando áudio…", "Nova rota: $routeLabel", NotificationContent.State.RECONNECTING)
        }
        if (!status.running) {
            return NotificationContent("FX Studio · Iniciando…", source?.label ?: "", NotificationContent.State.STARTING)
        }
        val what = when (source) {
            SourceKind.PADS -> "Modo Independente · " + when {
                drumMachineBpm > 0 -> "Drum Machine $drumMachineBpm BPM" + if (status.padsActive > 0) " + " + plural(status.padsActive, "pad", "pads") else ""
                drumVoices > 0 && status.padsActive == 0 -> "Drums tocando"
                else -> plural(status.padsActive, "pad tocando", "pads tocando")
            }
            SourceKind.CAPTURE -> "Captura · " + plural(activeEffects, "efeito", "efeitos")
            SourceKind.MIC -> "Microfone · " + plural(activeEffects, "efeito", "efeitos")
            SourceKind.TEST -> "Sinal de teste · " + plural(activeEffects, "efeito", "efeitos")
            SourceKind.DJ -> "DJ Mode · " + djText.ifBlank { "decks parados" }
            SourceKind.STUDIO -> "Estúdio · Remix"
            null -> ""
        }
        val text = buildString {
            append(what)
            if (routeLabel.isNotBlank()) append(" · ").append(routeLabel)
            if (bypass) append(" · BYPASS")
        }
        return NotificationContent("FX Studio · Motor ativo", text, NotificationContent.State.ACTIVE)
    }

    private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
}
