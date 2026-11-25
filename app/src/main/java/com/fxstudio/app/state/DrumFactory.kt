package com.fxstudio.app.state

import com.fxstudio.app.engine.DrumCatalog

/**
 * Factory drum kits and rhythm presets. Every sound is synthesised by the native engine
 * (DrumSynth.cpp): no third-party samples are bundled. Kits differ in sound selection, tuning,
 * envelopes, sends and effect chains. Pads use standard ids (kick, snare, hh, oh, ...) so a pattern
 * keeps playing the matching instrument when the user switches between factory kits.
 */
object DrumFactory {
    private fun p(
        id: String, sound: String, name: String? = null, vol: Float = 0f, pan: Float = 0f, pitch: Float = 0f, decay: Float = 1f,
        tone: Float = 0f, rev: Float = 0f, dly: Float = 0f, mode: DrumPadMode = DrumPadMode.ONE_SHOT, repeat: Int = 3,
        note: NoteFx = NoteFx.NONE, noteRate: Int = 5, noteAmount: Float = 0.5f, velSens: Float = 0.7f, chain: List<FxSlotState> = emptyList(),
    ) = DrumPadState(id = id, sound = sound, name = name, volumeDb = vol, pan = pan, pitch = pitch, decay = decay, tone = tone,
        reverbSend = rev, delaySend = dly, mode = mode, repeatRate = repeat, noteFx = note, noteRate = noteRate, noteAmount = noteAmount,
        velSens = velSens, chain = chain)

    private fun fx(id: String, vararg params: Pair<String, Float>, mix: Float = 1f) = FxSlotState(id, true, mix, params.toMap())
    private fun bus(vararg chain: FxSlotState, db: Float = 0f) = DrumBusState(volumeDb = db, chain = chain.toList())

    private val G = DrumCatalog

    val kits: List<DrumKit> = listOf(
        DrumKit("acoustic", "Acoustic Drum Kit", true, "Bateria acústica com ambiência de sala", bpm = 100f,
            pads = listOf(
                p("kick", "kick_acoustic"), p("snare", "snare_acoustic", rev = 0.22f), p("rim", "rimshot", vol = -3f, rev = 0.15f),
                p("hh", "hat_closed", pan = 0.25f), p("oh", "hat_open", pan = 0.25f), p("ph", "hat_pedal", pan = 0.2f, vol = -3f),
                p("tom1", "tom_high", pan = -0.2f, rev = 0.18f), p("tom2", "tom_mid", pan = 0.05f, rev = 0.18f), p("tom3", "tom_low", pan = 0.3f, rev = 0.18f),
                p("crash", "crash", pan = -0.35f, rev = 0.1f), p("ride", "ride", pan = 0.4f), p("splash", "splash", pan = -0.15f),
                p("perc1", "tambourine", vol = -4f), p("perc2", "cowbell", vol = -5f), p("fx1", "drum_fill"), p("fx2", "snare_roll"),
            ),
            groups = mapOf("${G.G_SNARE}" to bus(fx("transient", "attack" to 0.3f, "sustain" to 0.2f))),
            master = bus(fx("drum_comp", "threshold" to -16f, "ratio" to 3f, "makeup" to 2f)),
            sends = DrumSends(reverbSize = 0.35f, reverbDecay = 1.0f)),
        DrumKit("electronic", "Electronic Drum Kit", true, "Bateria eletrônica clássica, timbres sintéticos", bpm = 124f,
            pads = listOf(
                p("kick", "kick_electronic"), p("snare", "snare_electronic", rev = 0.15f), p("clap", "clap", rev = 0.25f),
                p("hh", "hat_electronic"), p("oh", "hat_open", tone = 0.3f), p("rim", "rimshot", dly = 0.2f),
                p("tom1", "tom_electronic", pitch = 7f), p("tom2", "tom_electronic"), p("tom3", "tom_electronic", pitch = -7f),
                p("crash", "crash", tone = 0.2f), p("perc1", "cowbell", pitch = -3f), p("perc2", "electronic_hit", dly = 0.25f),
                p("fx1", "glitch_perc"), p("fx2", "impact", vol = -3f), p("fx3", "kick_roll"), p("fx4", "transition"),
            ),
            master = bus(fx("drum_comp", "threshold" to -14f, "ratio" to 4f, "makeup" to 3f)),
            sends = DrumSends(delayDivision = 1, delayFeedback = 0.3f)),
        DrumKit("hiphop", "Hip-Hop Kit", true, "Boom bap: bumbo encorpado, caixa grave, chimbal escuro", bpm = 90f,
            pads = listOf(
                p("kick", "kick_punch", decay = 1.4f, tone = -0.3f), p("snare", "snare_deep", tone = -0.2f, rev = 0.15f), p("clap", "clap", vol = -2f),
                p("rim", "rimshot", vol = -4f), p("hh", "hat_closed", tone = -0.35f, velSens = 0.9f), p("oh", "hat_open", tone = -0.3f),
                p("perc1", "shaker", vol = -6f), p("perc2", "snap", vol = -3f), p("kick2", "kick_sub", name = "808", pitch = -2f),
                p("crash", "crash", tone = -0.3f), p("tom3", "tom_low", tone = -0.3f), p("fx1", "reverse_cymbal", vol = -4f),
            ),
            master = bus(fx("tape_saturation", "drive" to 6f, "hiss" to 0.02f), fx("drum_comp", "threshold" to -18f, "ratio" to 3f, "makeup" to 3f)),
            sends = DrumSends(reverbSize = 0.3f, reverbDecay = 0.9f)),
        DrumKit("trap", "Trap Kit", true, "808 longo, hi-hat em Retrigger (segure para rolos)", bpm = 140f,
            pads = listOf(
                p("kick", "kick_sub", name = "808 Sub", decay = 1.3f, pitch = -2f), p("kick2", "kick_punch", name = "Kick Punch"),
                p("snare", "snare_clap", rev = 0.12f), p("clap", "clap", rev = 0.2f),
                p("hh", "hat_tight", mode = DrumPadMode.RETRIGGER, repeat = 5, velSens = 0.9f), p("oh", "hat_open", decay = 0.8f),
                p("rim", "rimshot", vol = -3f), p("perc1", "snap", vol = -2f), p("crash", "crash", vol = -3f),
                p("fx1", "impact", vol = -2f), p("fx2", "transition", vol = -4f), p("fx3", "reverse_cymbal", vol = -3f),
                p("fx4", "electronic_hit", dly = 0.3f), p("perc2", "hat_closed", name = "Hat 1/16 Repeat", mode = DrumPadMode.REPEAT, repeat = 3),
            ),
            groups = mapOf("${G.G_KICK}" to bus(fx("soft_clip", "drive" to 4f, "ceiling" to -1f))),
            master = bus(fx("drum_limiter", "input" to 3f, "ceiling" to -0.5f)),
            sends = DrumSends(delayDivision = 3, delayFeedback = 0.25f)),
        DrumKit("house", "House Kit", true, "Bumbo 4x4, palmas com reverb, percussão latina", bpm = 124f,
            pads = listOf(
                p("kick", "kick_electronic", decay = 0.9f), p("clap", "clap", rev = 0.3f), p("snare", "snare_electronic", vol = -3f),
                p("hh", "hat_closed", tone = 0.2f), p("oh", "hat_open", decay = 0.7f), p("shaker", "shaker", vol = -4f),
                p("rim", "rimshot", dly = 0.25f, vol = -2f), p("perc1", "conga"), p("perc2", "bongo"), p("perc3", "cowbell", vol = -6f),
                p("ride", "ride", vol = -4f), p("crash", "crash", vol = -2f), p("perc4", "tambourine", vol = -5f), p("fx1", "transition", vol = -4f),
            ),
            groups = mapOf("${G.G_PERC}" to bus(fx("stereo_spread", "width" to 1.5f))),
            master = bus(fx("drum_comp", "threshold" to -15f, "ratio" to 4f, "makeup" to 3f, "attack" to 10f)),
            sends = DrumSends(reverbSize = 0.5f, reverbDecay = 1.6f, delayDivision = 2)),
        DrumKit("techno", "Techno Kit", true, "Bumbo duro, rimshot com delay, texturas industriais", bpm = 130f,
            pads = listOf(
                p("kick", "kick_hard", decay = 1.1f, tone = -0.2f), p("kick2", "kick_electronic", name = "Kick Low", pitch = -3f),
                p("clap", "clap", rev = 0.25f, chain = listOf(fx("drum_delay", "division" to 2f, "feedback" to 0.35f, mix = 0.8f))),
                p("hh", "hat_electronic"), p("oh", "hat_open", tone = 0.4f), p("ride", "ride", tone = 0.3f, vol = -3f),
                p("rim", "rimshot", dly = 0.35f), p("tom1", "tom_electronic", decay = 0.7f), p("snare", "snare_tight"),
                p("perc1", "electronic_hit"), p("fx1", "glitch_perc"), p("fx2", "impact", vol = -3f),
            ),
            master = bus(fx("hard_clip", "drive" to 3f, "ceiling" to -1f), fx("drum_comp", "threshold" to -14f, "ratio" to 4f, "makeup" to 2f)),
            sends = DrumSends(reverbSize = 0.55f, reverbDecay = 2.2f, delayDivision = 2, delayFeedback = 0.45f)),
        DrumKit("edm", "EDM Kit", true, "Bumbo com drive, risers, impactos e rolos de caixa", bpm = 128f,
            pads = listOf(
                p("kick", "kick_punch", chain = listOf(fx("saturation", "drive" to 6f))), p("kick2", "kick_sub", name = "Sub Layer", vol = -3f),
                p("snare", "snare_clap", rev = 0.25f), p("clap", "clap", rev = 0.3f), p("hh", "hat_closed"), p("oh", "hat_open"),
                p("crash", "crash"), p("fx1", "reverse_cymbal"), p("fx2", "impact"), p("fx3", "transition"),
                p("fx4", "snare_roll"), p("perc1", "electronic_hit", dly = 0.3f), p("tom1", "tom_electronic"),
            ),
            master = bus(fx("punch", "amount" to 0.4f), fx("drum_limiter", "input" to 4f, "ceiling" to -0.5f)),
            sends = DrumSends(reverbSize = 0.6f, reverbDecay = 2.0f, delayDivision = 1)),
        DrumKit("rock", "Rock Kit", true, "Bateria de rock com caixa estalada e pratos abertos", bpm = 120f,
            pads = listOf(
                p("kick", "kick_acoustic", chain = listOf(fx("punch", "amount" to 0.5f))),
                p("snare", "snare_acoustic", rev = 0.28f, chain = listOf(fx("transient", "attack" to 0.6f))),
                p("hh", "hat_closed", pan = 0.3f), p("oh", "hat_open", pan = 0.3f), p("ph", "hat_pedal", pan = 0.25f),
                p("crash", "crash", pan = -0.4f, rev = 0.12f), p("ride", "ride", pan = 0.45f), p("china", "china", pan = -0.5f), p("splash", "splash", pan = 0.1f),
                p("tom1", "tom_high", pan = -0.25f, rev = 0.2f), p("tom2", "tom_mid", rev = 0.2f), p("tom3", "tom_low", pan = 0.35f, rev = 0.2f),
                p("fx1", "tom_fill"), p("fx2", "drum_fill"), p("perc1", "cowbell", vol = -4f),
            ),
            master = bus(fx("parallel_comp", "blend" to 0.4f), fx("drum_limiter", "input" to 2f)),
            sends = DrumSends(reverbSize = 0.5f, reverbDecay = 1.5f)),
        DrumKit("lofi", "Lo-Fi Kit", true, "Sons abafados, saturação de fita e reduções de bits", bpm = 80f,
            pads = listOf(
                p("kick", "kick_deep", tone = -0.5f), p("snare", "snare_deep", tone = -0.45f, rev = 0.2f), p("rim", "rimshot", tone = -0.4f),
                p("hh", "hat_closed", tone = -0.6f, velSens = 0.9f), p("oh", "hat_open", tone = -0.55f, decay = 0.7f), p("shaker", "shaker", tone = -0.3f, vol = -4f),
                p("perc1", "snap", tone = -0.3f), p("perc2", "conga", tone = -0.4f), p("perc3", "woodblock", tone = -0.3f, vol = -4f),
                p("perc4", "triangle", vol = -8f, rev = 0.3f), p("fx1", "reverse_drum", vol = -3f),
            ),
            master = bus(fx("lofi", "bits" to 12f, "rate" to 22000f, "noise" to 0.08f), fx("vinyl", "crackle" to 0.25f, mix = 0.6f)),
            sends = DrumSends(reverbSize = 0.4f, reverbDecay = 1.3f, reverbDamping = 0.8f)),
        DrumKit("industrial", "Industrial Kit", true, "Metal, distorção e bitcrusher", bpm = 135f,
            pads = listOf(
                p("kick", "kick_hard", chain = listOf(fx("distortion", "drive" to 12f, mix = 0.6f))), p("snare", "snare_distorted", rev = 0.2f),
                p("clap", "clap", chain = listOf(fx("bitcrusher", "bits" to 5f))), p("hh", "hat_electronic", tone = 0.3f),
                p("crash", "china", name = "Metal Crash"), p("perc1", "cowbell", name = "Anvil", pitch = -12f, decay = 0.6f),
                p("tom1", "tom_electronic", pitch = -5f), p("fx1", "impact"), p("fx2", "glitch_perc"), p("fx3", "reverse_drum"),
                p("fx4", "electronic_hit", chain = listOf(fx("ring_mod", "freq" to 180f, "mix" to 0.6f))),
            ),
            groups = mapOf("${G.G_SNARE}" to bus(fx("hard_clip", "drive" to 8f, "ceiling" to -2f))),
            master = bus(fx("saturation", "drive" to 8f), fx("drum_limiter", "input" to 3f)),
            sends = DrumSends(reverbSize = 0.7f, reverbDecay = 2.5f, reverbDamping = 0.2f)),
        DrumKit("percussion", "Percussion Kit", true, "Congas, bongôs, shaker, pandeiro e madeiras", bpm = 105f,
            pads = listOf(
                p("perc1", "conga", name = "Conga Alta", pitch = 4f, pan = -0.3f), p("perc2", "conga", name = "Conga Baixa", pitch = -4f, pan = -0.1f),
                p("perc3", "bongo", name = "Bongô Alto", pitch = 3f, pan = 0.25f), p("perc4", "bongo", name = "Bongô Baixo", pitch = -3f, pan = 0.4f),
                p("shaker", "shaker", pan = 0.5f), p("perc5", "tambourine", pan = -0.5f), p("perc6", "cowbell", vol = -3f),
                p("perc7", "woodblock", name = "Wood Alto", pitch = 5f), p("perc8", "woodblock", name = "Wood Baixo", pitch = -2f),
                p("perc9", "triangle", vol = -6f, rev = 0.25f), p("clap", "clap", rev = 0.2f), p("rim", "snap"),
                p("kick", "kick_acoustic", name = "Surdo", pitch = -2f, decay = 1.3f),
            ),
            groups = mapOf("${G.G_PERC}" to bus(fx("stereo_spread", "width" to 1.3f))),
            sends = DrumSends(reverbSize = 0.45f, reverbDecay = 1.2f)),
        DrumKit("experimental", "Experimental Kit", true, "Sons invertidos, glitch, ring mod e pitch drops", bpm = 110f,
            pads = listOf(
                p("kick", "kick_sub", chain = listOf(fx("pitch_bend", "direction" to 0f, "semis" to 12f, "time" to 400f))),
                p("snare", "snare_distorted", chain = listOf(fx("beat_repeat", "division" to 3f), fx("filter_sweep", "type" to 1f))),
                p("hh", "hat_electronic", note = NoteFx.TRIPLE, noteRate = 5), p("perc1", "cowbell", chain = listOf(fx("freq_shifter", "shift" to 230f))),
                p("fx1", "glitch_perc", chain = listOf(fx("stutter"))), p("fx2", "reverse_drum"), p("fx3", "reverse_cymbal"),
                p("fx4", "transition"), p("perc2", "electronic_hit", note = NoteFx.ECHO, noteRate = 2, noteAmount = 0.5f),
                p("perc3", "triangle", chain = listOf(fx("ring_mod", "freq" to 333f))), p("crash", "impact"),
                p("tom1", "tom_electronic", chain = listOf(fx("pitch_bend", "direction" to 1f, "semis" to 7f, "time" to 250f))),
            ),
            master = bus(fx("drum_reverb", "type" to 1f, "mix" to 0.2f)),
            sends = DrumSends(delayDivision = 4, delayFeedback = 0.5f)),
    )

    /** Every instrument once ("Completo"), with the standard ids for the main ones. */
    fun allSoundsKit(catalog: DrumCatalog): DrumKit {
        val std = mapOf("kick_punch" to "kick", "snare_acoustic" to "snare", "clap" to "clap", "rimshot" to "rim", "hat_closed" to "hh",
            "hat_open" to "oh", "hat_pedal" to "ph", "crash" to "crash", "ride" to "ride", "tom_high" to "tom1", "tom_mid" to "tom2",
            "tom_low" to "tom3", "shaker" to "shaker", "conga" to "perc1", "bongo" to "perc2", "cowbell" to "perc3")
        return DrumKit("all", "Todos os instrumentos (${catalog.sounds.size})", true, "Os ${catalog.sounds.size} instrumentos sintetizados, um por pad",
            pads = catalog.sounds.map { s -> p(std[s.id] ?: s.id, s.id) }, bpm = 120f)
    }

    fun allKits(catalog: DrumCatalog): List<DrumKit> = if (catalog.isEmpty) kits else kits + allSoundsKit(catalog)

    // ---------------------------------------------------------------- rhythm presets
    private const val N = 100
    private const val A = 127
    private const val S = 60

    private fun track(vararg hits: Pair<Int, Int>): List<Int> = IntArray(32).also { a -> hits.forEach { (s, v) -> a[s] = v } }.toList()
    private fun every(step: Int, from: Int = 0, vel: Int = N, until: Int = 16) = (from until until step step).map { it to vel }.toTypedArray()
    private fun at(vel: Int, vararg steps: Int) = steps.map { it to vel }.toTypedArray()

    val patterns: List<DrumPattern> = listOf(
        DrumPattern("rock", "Rock básico", true, 16, 112f, 0f, mapOf(
            "role:kick" to track(*at(A, 0, 8), *at(N, 10)), "role:snare" to track(*at(N, 4, 12)),
            "role:hh" to track(*every(2)), "role:crash" to track(*at(N, 0))), "Bumbo e caixa no 2 e 4"),
        DrumPattern("four", "Four on the floor", true, 16, 124f, 0f, mapOf(
            "role:kick" to track(*every(4)), "role:clap" to track(*at(N, 4, 12)), "role:oh" to track(*every(4, 2)),
            "role:hh" to track(*every(2, 1, 70)), "role:shaker" to track(*every(1, 0, 55))), "House / disco 4x4"),
        DrumPattern("boombap", "Boom Bap", true, 16, 90f, 0.3f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 7, 10)), "role:snare" to track(*at(N, 4, 12)),
            "role:hh" to track(*every(2), *at(S, 15)), "role:rim" to track(*at(S, 11))), "Hip-hop clássico com swing"),
        DrumPattern("trap", "Trap", true, 16, 140f, 0f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 7, 11)), "role:snare" to track(*at(N, 8)),
            "role:hh" to track(*every(1, 0, 80), *at(A, 4, 12)), "role:oh" to track(*at(N, 14))), "808, caixa no 3 e chimbal em semicolcheias"),
        DrumPattern("techno", "Techno", true, 16, 130f, 0f, mapOf(
            "role:kick" to track(*every(4)), "role:oh" to track(*every(4, 2)), "role:rim" to track(*at(N, 3, 11)),
            "role:clap" to track(*at(80, 4, 12)), "role:hh" to track(*every(1, 0, 55))), "Bumbo contínuo e chimbal aberto no contratempo"),
        DrumPattern("break", "Breakbeat", true, 16, 128f, 0.1f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 10)), "role:snare" to track(*at(N, 4, 12), *at(S, 7, 9, 15)),
            "role:hh" to track(*every(2))), "Quebrado, com caixas fantasmas"),
        DrumPattern("funk", "Funk", true, 16, 104f, 0.15f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 3, 10)), "role:snare" to track(*at(N, 4, 12), *at(S, 7, 9, 14)),
            "role:hh" to track(*every(1, 0, 75), *at(A, 0, 8))), "Groove com semicolcheias no chimbal"),
        DrumPattern("dembow", "Dembow", true, 16, 96f, 0f, mapOf(
            "role:kick" to track(*every(4)), "role:snare" to track(*at(N, 3, 6, 11, 14)),
            "role:hh" to track(*every(2, 0, 70))), "Reggaeton"),
        DrumPattern("dnb", "Drum & Bass", true, 16, 172f, 0f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 10)), "role:snare" to track(*at(N, 4, 12)),
            "role:hh" to track(*every(2, 0, 80)), "role:ride" to track(*at(70, 2, 6, 10, 14))), "Breakbeat rápido"),
        DrumPattern("lofi", "Lo-Fi Chill", true, 16, 80f, 0.4f, mapOf(
            "role:kick" to track(*at(N, 0, 9)), "role:snare" to track(*at(N, 4, 12)),
            "role:hh" to track(*every(2, 0, 75)), "role:shaker" to track(*at(S, 3, 7, 11, 15))), "Relaxado, com bastante swing"),
        DrumPattern("latin", "Percussão latina", true, 16, 105f, 0.1f, mapOf(
            "role:perc1" to track(*at(N, 0, 3, 6, 10, 12)), "role:perc2" to track(*at(N, 2, 8, 14)),
            "role:shaker" to track(*every(1, 0, 60)), "role:kick" to track(*at(N, 0, 8)), "role:rim" to track(*at(80, 4, 12))), "Congas e bongôs"),
        DrumPattern("tamborzao", "Funk Tamborzão", true, 16, 130f, 0f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 3, 6, 10, 13)), "role:clap" to track(*at(N, 4, 12)),
            "role:perc1" to track(*at(80, 2, 7, 10, 14)), "role:hh" to track(*every(2, 0, 50))), "Funk carioca: bumbo 3+3+2 e palma no 2 e 4"),
        DrumPattern("mandelao", "Funk Mandelão 150", true, 16, 150f, 0f, mapOf(
            "role:kick" to track(*at(A, 0), *at(N, 3, 6, 8, 11, 14)), "role:clap" to track(*at(N, 4, 12)),
            "role:hh" to track(*every(2, 0, 60)), "role:perc3" to track(*at(70, 6, 14))), "Funk de São Paulo, pesado, a 150 BPM"),
        DrumPattern("rock32", "Rock com virada (32 passos)", true, 32, 116f, 0f, mapOf(
            "role:kick" to track(*at(A, 0, 16), *at(N, 8, 10, 24)), "role:snare" to track(*at(N, 4, 12, 20), *at(N, 26, 27, 28, 29)),
            "role:hh" to track(*every(2, 0, N, 26)), "role:tom1" to track(*at(N, 28)), "role:tom2" to track(*at(N, 29, 30)),
            "role:tom3" to track(*at(N, 31)), "role:crash" to track(*at(N, 0))), "Dois compassos, virada no final"),
        DrumPattern("empty", "Vazio", true, 16, 120f, 0f, emptyMap(), "Começar do zero"),
    )

    /**
     * Maps a role of a factory pattern to a pad of [kit]: the pad with the same standard id, else the
     * best match by sound or group. Returns null when the kit has no suitable instrument.
     */
    fun resolveRole(role: String, kit: DrumKit, catalog: DrumCatalog, taken: Set<String> = emptySet()): String? {
        kit.pads.firstOrNull { it.id == role }?.let { return it.id }
        val free = kit.pads.filter { it.id !in taken }
        fun bySound(vararg ids: String) = ids.firstNotNullOfOrNull { s -> free.firstOrNull { it.sound == s }?.id }
        fun groupOf(p: DrumPadState): Int = if (p.group >= 0) p.group else catalog.sound(p.sound)?.group ?: DrumCatalog.G_PERC
        fun phrase(p: DrumPadState) = catalog.sound(p.sound)?.phrase == true
        fun byGroup(g: Int, nth: Int = 0) = free.filter { groupOf(it) == g && !phrase(it) }.getOrNull(nth)?.id
        return when (role) {
            "kick" -> byGroup(DrumCatalog.G_KICK)
            "snare" -> bySound("snare_acoustic", "snare_electronic", "snare_deep", "snare_tight", "snare_clap", "snare_distorted") ?: byGroup(DrumCatalog.G_SNARE)
            "clap" -> bySound("clap", "snare_clap") ?: byGroup(DrumCatalog.G_SNARE)
            "rim" -> bySound("rimshot", "snap", "woodblock")
            "hh" -> bySound("hat_closed", "hat_tight", "hat_electronic", "hat_pedal") ?: byGroup(DrumCatalog.G_HIHAT)
            "oh" -> bySound("hat_open") ?: byGroup(DrumCatalog.G_HIHAT, 1)
            "crash" -> bySound("crash", "splash", "china")
            "ride" -> bySound("ride") ?: bySound("crash")
            "shaker" -> bySound("shaker", "tambourine")
            "tom1" -> free.filter { groupOf(it) == DrumCatalog.G_TOM && !phrase(it) }.getOrNull(0)?.id
            "tom2" -> free.filter { groupOf(it) == DrumCatalog.G_TOM && !phrase(it) }.let { it.getOrNull(1) ?: it.getOrNull(0) }?.id
            "tom3" -> free.filter { groupOf(it) == DrumCatalog.G_TOM && !phrase(it) }.let { it.getOrNull(2) ?: it.lastOrNull() }?.id
            "perc1", "perc2", "perc3" -> {
                val n = role.last() - '1'
                free.filter { groupOf(it) == DrumCatalog.G_PERC && it.sound !in setOf("clap", "snap", "rimshot", "shaker") }.getOrNull(n)?.id
            }
            else -> null
        }
    }

    /** Converts a factory (role-based) pattern into one keyed by the pad ids of [kit]. */
    fun resolvePattern(pattern: DrumPattern, kit: DrumKit, catalog: DrumCatalog): DrumPattern {
        val out = LinkedHashMap<String, List<Int>>()
        val taken = HashSet<String>()
        for ((key, steps) in pattern.tracks) {
            if (!key.startsWith("role:")) { out[key] = steps; continue }
            val pad = resolveRole(key.removePrefix("role:"), kit, catalog, taken) ?: continue
            taken += pad
            out[pad] = out[pad]?.zip(steps) { a, b -> maxOf(a, b) } ?: steps
        }
        return pattern.copy(tracks = out)
    }
}
