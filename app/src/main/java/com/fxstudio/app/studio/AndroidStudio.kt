package com.fxstudio.app.studio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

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
