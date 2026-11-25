package com.fxstudio.app.engine

/**
 * JNI bridge to the C++ engine (app/src/main/cpp). Every call is non-blocking on the audio
 * thread side: setters only write atomics read by the audio callback.
 */
object NativeEngine {
    const val SOURCE_TEST = 0
    const val SOURCE_EXTERNAL = 1   // AudioPlaybackCapture frames pushed from Kotlin
    const val SOURCE_MIC = 2
    const val SOURCE_PADS = 3       // Independent Mode: FX Studio's own sources, no input/capture
    const val SOURCE_DJ = 4         // DJ Mode: two decks + DJ mixer
    const val SOURCE_STUDIO = 5     // Remix Studio: 4 stems (+ drum machine on the remix clock)

    const val TEST_GROOVE = 0
    const val TEST_PINK = 1
    const val TEST_CLICKS = 2
    const val TEST_SINE = 3

    // Global parameter ids (must match fx::GlobalParam)
    const val G_MASTER_DB = 0
    const val G_MIX = 1
    const val G_INTENSITY = 2
    const val G_BYPASS = 3
    const val G_PARALLEL = 4
    const val G_INPUT_DB = 5
    const val G_LIMITER = 6

    @Volatile
    var loaded: Boolean = false
        private set

    fun load(): Boolean {
        if (loaded) return true
        loaded = runCatching { System.loadLibrary("fxstudio") }
            // desktop app: the launcher passes the library's full path (packaged next to the app)
            .recoverCatching { e -> System.getProperty("fxstudio.library")?.let(System::load) ?: throw e }
            .isSuccess
        return loaded
    }

    external fun nativeCatalog(): String
    external fun nativeStart(source: Int, sampleRate: Int): Int
    external fun nativeStop()
    external fun nativeSetEnabled(slot: Int, on: Boolean)
    external fun nativeSetIntensity(slot: Int, value: Float)
    external fun nativeSetParam(slot: Int, param: Int, value: Float)
    external fun nativeSetOrder(order: IntArray)
    external fun nativeSetGlobal(id: Int, value: Float)
    external fun nativeAllOff()
    external fun nativeSetTestMode(mode: Int)
    external fun nativeResetCaptureClock()
    external fun nativePushCapture(data: ShortArray, frames: Int, framePos: Long, timeNs: Long)
    external fun nativeStatus(out: FloatArray)
    external fun nativeSlotStates(out: IntArray)
    external fun nativeLastClickNs(): Long
    external fun nativeInjectClick()
    external fun nativeBenchmark(sampleRate: Int, seconds: Float): String
    external fun nativeGccPhat(ref: FloatArray, sig: FloatArray, sampleRate: Int, maxLagMs: Float, minSepMs: Float, maxPeaks: Int): FloatArray
    external fun nativeDetectClicks(rec: FloatArray, sampleRate: Int): FloatArray
    external fun nativeBandRmsDb(x: FloatArray, sampleRate: Int, lo: Float, hi: Float): Float

    // Independent Mode (pads). Pad index: 0..59 = effect pads (== effect slot), 60.. = sound pads.
    external fun nativePadCatalog(): String
    external fun nativePadConfigure(pad: Int): Boolean
    external fun nativePadSetSource(pad: Int, source: Int)
    external fun nativePadSetSourceParam(pad: Int, index: Int, value: Float)
    external fun nativePadSetEffectParam(pad: Int, index: Int, value: Float)
    external fun nativePadSetIntensity(pad: Int, value: Float)
    external fun nativePadSetGain(pad: Int, db: Float)
    external fun nativePadSetHold(pad: Int, hold: Boolean)
    external fun nativePadTrigger(pad: Int)
    external fun nativePadRelease(pad: Int)
    external fun nativePadStopAll(cutTails: Boolean)
    external fun nativePadStates(out: IntArray)

    // Drums: drum pads, kits, drum machine (see DrumEngine.h). Slot targets: pad index,
    // 100 + group, 200 = drum master. Sounds: 0..44 synthesised, 1000 + k = user sample k.
    external fun nativeDrumCatalog(): String
    external fun nativeDrumSetSound(pad: Int, sound: Int)
    external fun nativeDrumSetParam(pad: Int, param: Int, value: Float)
    external fun nativeDrumTrigger(pad: Int, velocity: Float)
    external fun nativeDrumRelease(pad: Int)
    external fun nativeDrumStopAll()
    external fun nativeDrumResetPadStates()
    external fun nativeDrumPerform(action: Int, velocity: Float)
    external fun nativeDrumSetSlot(target: Int, slot: Int, effect: Int): Boolean
    external fun nativeDrumSetSlotEnabled(target: Int, slot: Int, on: Boolean)
    external fun nativeDrumSetSlotMix(target: Int, slot: Int, mix: Float)
    external fun nativeDrumSetSlotParam(target: Int, slot: Int, param: Int, value: Float)
    external fun nativeDrumSetGlobal(id: Int, value: Float)
    external fun nativeDrumSetStep(track: Int, step: Int, velocity: Int)
    external fun nativeDrumSetPattern(values: IntArray)
    external fun nativeDrumGetPattern(out: IntArray)
    external fun nativeDrumSetTrack(track: Int, mute: Boolean, solo: Boolean)
    external fun nativeDrumLoadSample(slot: Int, data: FloatArray, frames: Int, channels: Int, sampleRate: Float): Boolean
    external fun nativeDrumClearSample(slot: Int)
    external fun nativeDrumPoll(out: FloatArray)

    // DJ Mode (DjEngine.h). Tracks: decoded PCM cache files, referenced by native handles.
    external fun nativeDjTrackCreate(path: String, sampleRate: Float, capacityFrames: Long): Long
    external fun nativeDjTrackOpen(path: String): Long
    external fun nativeDjTrackAppend(handle: Long, data: ShortArray, frames: Int): Int
    external fun nativeDjTrackFinish(handle: Long)
    external fun nativeDjTrackFrames(handle: Long): Long
    external fun nativeDjTrackRelease(handle: Long)
    external fun nativeDjTrackSetMarks(handle: Long, cue: Double, hotCues: DoubleArray)
    external fun nativeDjLoad(deck: Int, handle: Long)
    external fun nativeDjSetParam(deck: Int, param: Int, value: Float)
    external fun nativeDjSetGlobal(id: Int, value: Float)
    external fun nativeDjCommand(deck: Int, cmd: Int, index: Int, value: Double)
    external fun nativeDjSetFx(target: Int, slot: Int, effect: Int): Boolean
    external fun nativeDjSetFxEnabled(target: Int, slot: Int, on: Boolean)
    external fun nativeDjSetFxMix(target: Int, slot: Int, mix: Float)
    external fun nativeDjSetFxParam(target: Int, slot: Int, param: Int, value: Float)
    external fun nativeDjPauseAll()
    external fun nativeDjCollect()
    external fun nativeDjState(deck: Int, out: DoubleArray)
    external fun nativeDjAnalyze(handle: Long, out: DoubleArray): Boolean
    external fun nativeDjSetSamplerGain(db: Float)
    // ---- Studio: sound packs, DJ loops, stems, remix ----
    external fun nativeSoundRender(genre: Int, type: Int, bpm: Float, bars: Int, root: Int, minor: Boolean, variant: Int, seed: Int, sampleRate: Float): FloatArray
    external fun nativeSoundGenreBpm(genre: Int): Float
    external fun nativeWavWrite(path: String, data: FloatArray, channels: Int, sampleRate: Int): Boolean
    external fun nativeLoopSet(slot: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float)
    external fun nativeLoopPlay(slot: Int, quant: Int)
    external fun nativeLoopStop(slot: Int, atEnd: Boolean)
    external fun nativeLoopGain(slot: Int, db: Float)
    external fun nativeLoopKeyLock(slot: Int, on: Boolean)
    external fun nativeLoopState(out: FloatArray)
    external fun nativeStemSeparate(mix: Long, paths: Array<String>): Boolean
    external fun nativeStemProgress(): Float
    external fun nativeStemCancel()
    external fun nativeTrackToWav(handle: Long, path: String): Boolean
    external fun nativeStemMixToWav(stems: LongArray, gains: FloatArray, path: String): Boolean
    external fun nativeRemixLoad(mix: Long, stems: LongArray?)
    external fun nativeRemixSet(id: Int, stem: Int, value: Float, value2: Double)
    external fun nativeRemixSetFx(stem: Int, effect: Int): Boolean
    external fun nativeRemixFxParam(stem: Int, param: Int, value: Float)
    external fun nativeRemixPlay(on: Boolean)
    external fun nativeRemixSeek(seconds: Double)
    external fun nativeRemixCollect()
    external fun nativeRemixState(out: DoubleArray)
    // ---- DJ Sound FX sampler ----
    external fun nativeSfxCatalog(): String
    external fun nativeSfxRender(id: String, sampleRate: Float): FloatArray
    external fun nativeSfxLoad(pad: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float)
    external fun nativeSfxPad(pad: Int, mode: Int, quant: Int, gainDb: Float, pitch: Float, length: Float, reverb: Float, delay: Float, choke: Int)
    external fun nativeSfxTrigger(pad: Int)
    external fun nativeSfxRelease(pad: Int)
    external fun nativeSfxStopAll()
    external fun nativeSfxMaster(db: Float)
    external fun nativeSfxState(out: FloatArray)
    /** Device self-test of 1.4 (cue, key, stems, remix, loops, sounds); 13 values, see JniBridge.cpp. */
    external fun nativeStudioSelfTest(out: DoubleArray)
    /** Output device (0 = default) and channel count (2/4) for the stream; reopens a running stream. */
    external fun nativeSetOutputRoute(deviceId: Int, channels: Int)
    external fun nativeDjSelfTest(tmpDir: String, out: DoubleArray): String
    external fun nativeRecStart(path: String): Int
    external fun nativeRecPause(on: Boolean)
    external fun nativeRecStop(): Long
    external fun nativeRecCancel()
    external fun nativeRecStatus(out: LongArray)
}
