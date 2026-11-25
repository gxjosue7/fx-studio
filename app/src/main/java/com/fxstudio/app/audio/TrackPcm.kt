package com.fxstudio.app.audio

import com.fxstudio.app.state.Waveform

// Platform-neutral track decoding contracts and PCM helpers (shared by the Android and desktop apps).

/** Receives decoded PCM (interleaved stereo int16). Implemented by the DJ controller. */
interface TrackSink {
    /** Called once before the first frames. Return false to abort. */
    fun begin(sampleRate: Int, capacityFrames: Long): Boolean
    fun write(stereo: ShortArray, frames: Int)
}

class DecodeResult(val frames: Long, val sampleRate: Int, val complete: Boolean)

/** Decodes a whole track, streaming to a sink (runs on a background dispatcher, never the audio thread). */
fun interface TrackDecoder {
    suspend fun decode(uri: String, sink: TrackSink): DecodeResult
}

/** Pure helpers (unit-tested on the JVM). */
object Pcm {
    /** Interleaved n-channel int16 → interleaved stereo int16 (mono duplicated, >2 channels: first two). */
    fun toStereo(src: ShortArray, frames: Int, channels: Int, out: ShortArray = ShortArray(frames * 2)): ShortArray {
        for (f in 0 until frames) {
            val l = src[f * channels]
            val r = if (channels >= 2) src[f * channels + 1] else l
            out[f * 2] = l
            out[f * 2 + 1] = r
        }
        return out
    }

    fun floatToShort(x: Float): Short = (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

    /** Estimated cache capacity: duration + 3 % + 2 s (metadata durations are approximate). */
    fun capacityFrames(durationUs: Long, sampleRate: Int): Long {
        val d = if (durationUs > 0) durationUs else 20L * 60 * 1_000_000  // unknown: 20 min
        return (d / 1_000_000.0 * sampleRate * 1.03).toLong() + 2L * sampleRate
    }
}

/** Incremental waveform: one peak (0..255) per [Waveform.FRAMES_PER_PEAK] stereo frames. */
class WaveformBuilder {
    private var data = ByteArray(4096)
    var count = 0
        private set
    private var acc = 0
    private var inBlock = 0

    fun add(stereo: ShortArray, frames: Int) {
        for (f in 0 until frames) {
            val a = maxOf(kotlin.math.abs(stereo[f * 2].toInt()), kotlin.math.abs(stereo[f * 2 + 1].toInt()))
            if (a > acc) acc = a
            if (++inBlock == Waveform.FRAMES_PER_PEAK) push()
        }
    }

    fun finish() { if (inBlock > 0) push() }

    private fun push() {
        if (count == data.size) data = data.copyOf(data.size * 2)
        data[count++] = (minOf(255, acc * 255 / 32767)).toByte()
        acc = 0
        inBlock = 0
    }

    fun snapshot(): ByteArray = data.copyOf(count)
}
