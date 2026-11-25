package com.fxstudio.app.studio

/** Native side of the Studio (sound packs, DJ loops, stems, remix). Fake in JVM tests. */
interface StudioBridge {
    fun render(genre: Int, type: Int, bpm: Float, bars: Int, root: Int, minor: Boolean, variant: Int, seed: Int, sampleRate: Float): FloatArray = FloatArray(0)
    fun writeWav(path: String, data: FloatArray, channels: Int, sampleRate: Int): Boolean = false
    fun loopSet(slot: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float) {}
    fun loopPlay(slot: Int, quant: Int) {}
    fun loopStop(slot: Int, atEnd: Boolean) {}
    fun loopGain(slot: Int, db: Float) {}
    fun loopKeyLock(slot: Int, on: Boolean) {}
    /** Per slot: [flags (1 loaded, 2 playing, 4 waiting), phase 0..1, beats]. */
    fun loopState(out: FloatArray) {}
    fun stemSeparate(mix: Long, paths: Array<String>): Boolean = false
    fun stemProgress(): Float = 0f
    fun stemCancel() {}
    fun trackToWav(handle: Long, path: String): Boolean = false
    fun stemMixToWav(stems: LongArray, gains: FloatArray, path: String): Boolean = false
    fun remixLoad(mix: Long, stems: LongArray?) {}
    fun remixSet(id: Int, stem: Int, value: Float, value2: Double = 0.0) {}
    fun remixSetFx(stem: Int, effect: Int): Boolean = true
    fun remixFxParam(stem: Int, param: Int, value: Float) {}
    fun remixPlay(on: Boolean) {}
    fun remixSeek(seconds: Double) {}
    fun remixCollect() {}
    /** [flags (1 loaded, 2 stems, 4 playing), position s, length s, rate, peak]. */
    fun remixState(out: DoubleArray) {}

    // ---- DJ Sound FX sampler ----
    /** "id|name|category|beats" lines. */
    fun sfxCatalog(): String = ""
    fun renderSfx(id: String, sampleRate: Float): FloatArray = FloatArray(0)
    fun sfxLoad(pad: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float) {}
    fun sfxPad(pad: Int, mode: Int, quant: Int, gainDb: Float, pitch: Float, length: Float, reverb: Float, delay: Float, choke: Int) {}
    fun sfxTrigger(pad: Int) {}
    fun sfxRelease(pad: Int) {}
    fun sfxStopAll() {}
    fun sfxMaster(db: Float) {}
    /** [flags, level] × 16 (flags: 1 loaded, 2 playing, 4 waiting), then active voices. */
    fun sfxState(out: FloatArray) {}

    companion object {
        const val R_GAIN = 0; const val R_MUTE = 1; const val R_SOLO = 2; const val R_FX_ON = 3; const val R_FX_MIX = 4
        const val R_TARGET_BPM = 10; const val R_KEY_LOCK = 11; const val R_VOLUME = 12; const val R_GRID = 13; const val R_DRUMS = 14
    }
}

/** Short preview of a sound (AudioTrack on the phone, fake in tests). */
interface SoundPreview {
    fun play(data: FloatArray, frames: Int, sampleRate: Int) {}
    fun stop() {}
}
