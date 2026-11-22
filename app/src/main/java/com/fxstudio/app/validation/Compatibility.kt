package com.fxstudio.app.validation

import com.fxstudio.app.engine.EffectDef

enum class Compat(val label: String) { YES("Compatível"), PARTIAL("Parcial"), NO("Incompatível") }

/**
 * Theoretical effect × mode compatibility, derived from WHAT each mode can technically do.
 * It is a hypothesis until confirmed by a Validation Lab run on the device (the report shows
 * the confirmed results next to it).
 */
object Compatibility {
    /** Effects that have a platform (AudioEffect) equivalent usable in mode C. */
    val directEquivalents: Map<String, Pair<Compat, String>> = mapOf(
        "low_pass" to (Compat.PARTIAL to "DynamicsProcessing: EQ de 24 bandas aproximando o filtro; ressonância simulada."),
        "high_pass" to (Compat.PARTIAL to "DynamicsProcessing: EQ de 24 bandas aproximando o filtro."),
        "band_pass" to (Compat.PARTIAL to "DynamicsProcessing: EQ de 24 bandas."),
        "notch" to (Compat.PARTIAL to "DynamicsProcessing: notch limitado à resolução das bandas."),
        "dj_filter" to (Compat.PARTIAL to "DynamicsProcessing: LP/HP por EQ."),
        "auto_filter" to (Compat.PARTIAL to "Varredura do EQ em taxa de controle (~30 Hz)."),
        "tremolo" to (Compat.PARTIAL to "Ganho de entrada do DynamicsProcessing modulado a ~30 Hz (taxa máx. útil ~8 Hz)."),
        "auto_pan" to (Compat.PARTIAL to "Ganho por canal do DynamicsProcessing modulado a ~30 Hz."),
        "room_reverb" to (Compat.PARTIAL to "EnvironmentalReverb da plataforma (não é o reverb do FX Studio)."),
        "hall_reverb" to (Compat.PARTIAL to "EnvironmentalReverb da plataforma."),
        "plate_reverb" to (Compat.PARTIAL to "EnvironmentalReverb da plataforma."),
        "large_space" to (Compat.PARTIAL to "EnvironmentalReverb (decaimento máx. 20 s)."),
        "cathedral_reverb" to (Compat.PARTIAL to "EnvironmentalReverb da plataforma."),
    )

    fun of(def: EffectDef, mode: LabMode): Pair<Compat, String> = when (mode) {
        LabMode.I_INDEPENDENT ->
            Compat.YES to "Processa as fontes sonoras do próprio FX Studio (pad); toca por cima de qualquer áudio, sem captura."
        LabMode.D_DRUMS ->
            Compat.YES to "Pode entrar na cadeia de efeitos dos Drum Pads (por pad, por grupo ou no master dos Drums)."
        LabMode.J_DJ ->
            Compat.YES to "Pode ser usado nos slots de efeito do DJ Mode (deck A, deck B e master), com BPM quando aplicável."
        LabMode.A_PARALLEL ->
            if (def.parallelSafe) Compat.YES to "Aditivo: o efeito soma-se ao original que continua tocando (com o atraso medido no teste)."
            else Compat.NO to "Transforma o sinal: o original continua tocando sem o efeito, então o resultado seria duplicação."
        LabMode.B_REPLACE ->
            Compat.YES to "Processamento completo do FX Studio; depende do modo B ser validado no aparelho (captura com Spotify mudo)."
        LabMode.C_DIRECT ->
            directEquivalents[def.id] ?: (Compat.NO to "Não existe efeito equivalente embutido no Android; DSP próprio não pode ser inserido na sessão de outro app.")
    }
}
