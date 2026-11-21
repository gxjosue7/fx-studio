package com.fxstudio.app.state

/** The 10 factory presets. Effect/param ids must exist in the native catalog (unit-tested). */
object FactoryPresets {
    private fun fx(id: String, intensity: Float = 1f, vararg params: Pair<String, Float>) = PresetEffect(id, intensity, params.toMap())

    val all: List<Preset> = listOf(
        Preset("f_ambient", "Ambient Space", listOf(
            fx("stereo_chorus", 0.8f, "mix" to 0.3f, "rate" to 0.3f),
            fx("ping_pong", 1f, "time" to 450f, "feedback" to 0.45f, "mix" to 0.25f, "tone" to 4500f),
            fx("shimmer_reverb", 1f, "decay" to 8f, "shimmer" to 0.45f, "mix" to 0.35f),
            fx("ambient_reverb", 1f, "decay" to 12f, "mix" to 0.3f),
        ), builtIn = true),
        Preset("f_deep_echo", "Deep Echo", listOf(
            fx("tape_delay", 1f, "time" to 520f, "feedback" to 0.65f, "mix" to 0.45f),
            fx("dub_delay", 0.8f, "time" to 780f, "feedback" to 0.6f, "mix" to 0.3f, "filter" to 900f),
            fx("hall_reverb", 1f, "mix" to 0.2f),
        ), builtIn = true),
        Preset("f_psychedelic", "Psychedelic", listOf(
            fx("phaser", 1f, "rate" to 0.3f, "depth" to 0.9f, "feedback" to 0.7f),
            fx("flanger", 0.8f, "rate" to 0.15f, "mix" to 0.4f),
            fx("auto_pan", 1f, "rate" to 0.3f, "depth" to 0.7f),
            fx("echo", 1f, "time" to 333f, "feedback" to 0.5f, "mix" to 0.35f),
        ), builtIn = true),
        Preset("f_retro_tape", "Retro Tape", listOf(
            fx("tape_saturation", 1f, "drive" to 10f, "wow_flutter" to 0.35f),
            fx("vinyl", 1f, "crackle" to 0.3f, "noise" to 0.15f),
            fx("low_pass", 1f, "cutoff" to 7000f, "slope" to 0f),
            fx("tape_delay", 1f, "mix" to 0.25f),
        ), builtIn = true),
        Preset("f_dreamy", "Dreamy", listOf(
            fx("stereo_chorus", 1f, "mix" to 0.45f),
            fx("echo", 1f, "time" to 450f, "feedback" to 0.4f, "mix" to 0.3f, "tone" to 4000f),
            fx("plate_reverb", 1f, "decay" to 3.5f, "mix" to 0.35f),
        ), builtIn = true),
        Preset("f_electronic", "Electronic", listOf(
            fx("bitcrusher", 0.5f, "bits" to 10f),
            fx("auto_filter", 1f, "rate" to 2f, "depth" to 0.7f, "cutoff" to 900f, "resonance" to 5f),
            fx("ping_pong", 1f, "time" to 250f, "feedback" to 0.45f, "mix" to 0.3f),
            fx("room_reverb", 1f, "mix" to 0.2f),
        ), builtIn = true),
        Preset("f_lofi", "Lo-Fi", listOf(
            fx("saturation", 1f, "drive" to 6f),
            fx("lofi", 1f, "bandwidth" to 4500f, "bits" to 12f, "rate" to 16000f, "noise" to 0.12f, "wobble" to 0.35f),
            fx("vinyl", 1f, "crackle" to 0.35f),
            fx("low_pass", 1f, "cutoff" to 6000f),
        ), builtIn = true),
        Preset("f_massive", "Massive Reverb", listOf(
            fx("cathedral_reverb", 1f, "decay" to 10f, "mix" to 0.3f),
            fx("large_space", 1f, "decay" to 25f, "mix" to 0.5f),
        ), builtIn = true),
        Preset("f_flanger_waves", "Flanger Waves", listOf(
            fx("flanger", 1f, "rate" to 0.12f, "depth" to 0.9f, "feedback" to 0.75f, "mix" to 0.5f),
            fx("stereo_chorus", 0.7f, "mix" to 0.3f),
            fx("hall_reverb", 1f, "mix" to 0.2f),
        ), builtIn = true),
        Preset("f_glitch", "Glitch Mode", listOf(
            fx("glitch", 1f, "density" to 0.6f, "slice" to 125f),
            fx("bitcrusher", 0.5f, "bits" to 8f),
            fx("downsampler", 0.5f, "rate" to 11025f),
            fx("ping_pong", 1f, "time" to 125f, "mix" to 0.25f),
        ), builtIn = true),
    )
}
