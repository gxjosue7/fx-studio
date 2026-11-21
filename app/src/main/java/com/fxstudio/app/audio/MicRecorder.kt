package com.fxstudio.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Records the phone microphone for the Validation Lab: it "listens" to what actually comes out
 * of the JBL. Each recording carries the CLOCK_MONOTONIC time of its first sample, so it can be
 * aligned with the engine's click times and with the playback-capture tap.
 */
class MicRecorder(private val context: Context) {
    val sampleRate = 48000

    class Recording(val samples: FloatArray, val startNs: Long, val source: String)

    @SuppressLint("MissingPermission")
    suspend fun record(seconds: Float, onStarted: () -> Unit = {}): Recording = withContext(Dispatchers.IO) {
        val am = context.getSystemService(AudioManager::class.java)
        val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 2, 9600))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microfone indisponível" }
        val total = (seconds * sampleRate).toInt()
        val out = FloatArray(total)
        val buf = ShortArray(480)
        val ts = AudioTimestamp()
        var pos = 0
        var startNs = 0L
        try {
            rec.startRecording()
            onStarted()
            while (pos < total && coroutineContext.isActive) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (startNs == 0L) {
                    startNs = if (rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                        // Time of frame 0 = time of the timestamped frame minus its position.
                        ts.nanoTime - ts.framePosition * 1_000_000_000L / sampleRate
                    } else {
                        System.nanoTime() - (n.toLong() * 1_000_000_000L / sampleRate)
                    }
                }
                var i = 0
                while (i < n && pos < total) { out[pos++] = buf[i] / 32768f; i++ }
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
        Recording(out.copyOf(pos), startNs, if (unprocessed) "UNPROCESSED" else "MIC")
    }
}
