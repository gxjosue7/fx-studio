package com.fxstudio.app.studio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.fxstudio.app.engine.NativeEngine
import kotlinx.serialization.json.Json
import java.io.File

object NativeStudioBridge : StudioBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun render(genre: Int, type: Int, bpm: Float, bars: Int, root: Int, minor: Boolean, variant: Int, seed: Int, sampleRate: Float): FloatArray =
        if (NativeEngine.loaded) NativeEngine.nativeSoundRender(genre, type, bpm, bars, root, minor, variant, seed, sampleRate) else FloatArray(0)
    override fun writeWav(path: String, data: FloatArray, channels: Int, sampleRate: Int) =
        NativeEngine.loaded && NativeEngine.nativeWavWrite(path, data, channels, sampleRate)
    override fun loopSet(slot: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float) = ok { NativeEngine.nativeLoopSet(slot, data, frames, sampleRate, beats) }
    override fun loopPlay(slot: Int, quant: Int) = ok { NativeEngine.nativeLoopPlay(slot, quant) }
    override fun loopStop(slot: Int, atEnd: Boolean) = ok { NativeEngine.nativeLoopStop(slot, atEnd) }
    override fun loopGain(slot: Int, db: Float) = ok { NativeEngine.nativeLoopGain(slot, db) }
    override fun loopKeyLock(slot: Int, on: Boolean) = ok { NativeEngine.nativeLoopKeyLock(slot, on) }
    override fun loopState(out: FloatArray) = ok { NativeEngine.nativeLoopState(out) }
    override fun stemSeparate(mix: Long, paths: Array<String>) = NativeEngine.loaded && NativeEngine.nativeStemSeparate(mix, paths)
    override fun stemProgress() = if (NativeEngine.loaded) NativeEngine.nativeStemProgress() else 0f
    override fun stemCancel() = ok { NativeEngine.nativeStemCancel() }
    override fun trackToWav(handle: Long, path: String) = NativeEngine.loaded && handle != 0L && NativeEngine.nativeTrackToWav(handle, path)
    override fun stemMixToWav(stems: LongArray, gains: FloatArray, path: String) =
        NativeEngine.loaded && stems.all { it != 0L } && NativeEngine.nativeStemMixToWav(stems, gains, path)
    override fun remixLoad(mix: Long, stems: LongArray?) = ok { NativeEngine.nativeRemixLoad(mix, stems) }
    override fun remixSet(id: Int, stem: Int, value: Float, value2: Double) = ok { NativeEngine.nativeRemixSet(id, stem, value, value2) }
    override fun remixSetFx(stem: Int, effect: Int) = !NativeEngine.loaded || NativeEngine.nativeRemixSetFx(stem, effect)
    override fun remixFxParam(stem: Int, param: Int, value: Float) = ok { NativeEngine.nativeRemixFxParam(stem, param, value) }
    override fun remixPlay(on: Boolean) = ok { NativeEngine.nativeRemixPlay(on) }
    override fun remixSeek(seconds: Double) = ok { NativeEngine.nativeRemixSeek(seconds) }
    override fun remixCollect() = ok { NativeEngine.nativeRemixCollect() }
    override fun remixState(out: DoubleArray) = ok { NativeEngine.nativeRemixState(out) }
    override fun sfxCatalog(): String = if (NativeEngine.loaded) NativeEngine.nativeSfxCatalog() else ""
    override fun renderSfx(id: String, sampleRate: Float): FloatArray = if (NativeEngine.loaded) NativeEngine.nativeSfxRender(id, sampleRate) else FloatArray(0)
    override fun sfxLoad(pad: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float) = ok { NativeEngine.nativeSfxLoad(pad, data, frames, sampleRate, beats) }
    override fun sfxPad(pad: Int, mode: Int, quant: Int, gainDb: Float, pitch: Float, length: Float, reverb: Float, delay: Float, choke: Int) =
        ok { NativeEngine.nativeSfxPad(pad, mode, quant, gainDb, pitch, length, reverb, delay, choke) }
    override fun sfxTrigger(pad: Int) = ok { NativeEngine.nativeSfxTrigger(pad) }
    override fun sfxRelease(pad: Int) = ok { NativeEngine.nativeSfxRelease(pad) }
    override fun sfxStopAll() = ok { NativeEngine.nativeSfxStopAll() }
    override fun sfxMaster(db: Float) = ok { NativeEngine.nativeSfxMaster(db) }
    override fun sfxState(out: FloatArray) = ok { NativeEngine.nativeSfxState(out) }
}

/** Preview through a static AudioTrack (independent of the Oboe stream; mixes with whatever plays). */
class AudioTrackPreview : SoundPreview {
    private var track: AudioTrack? = null

    @Synchronized override fun play(data: FloatArray, frames: Int, sampleRate: Int) {
        stop()
        if (frames <= 0) return
        val n = minOf(frames, sampleRate * 30)  // previews up to 30 s
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(n * 2 * 4)
                .build()
        }.getOrNull() ?: return
        t.write(data, 0, n * 2, AudioTrack.WRITE_BLOCKING)
        t.play()
        track = t
    }

    @Synchronized override fun stop() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }
}

/** sounds.json: user packs, imported items and favourites. */
class SoundStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun load(): SoundStoreState = runCatching { if (file.exists()) json.decodeFromString(SoundStoreState.serializer(), file.readText()) else SoundStoreState() }
        .getOrDefault(SoundStoreState())
    fun save(s: SoundStoreState) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(SoundStoreState.serializer(), s))
            tmp.renameTo(file)
        }
    }
}
