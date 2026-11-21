package com.fxstudio.app.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.projection.MediaProjection
import android.os.Process
import com.fxstudio.app.engine.NativeEngine
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Captures what other apps are playing (Android 10+ AudioPlaybackCapture) and pushes it into the
 * native engine. IMPORTANT: this is a COPY of the audio — the original app keeps playing it.
 */
class PlaybackCapture(private val projection: MediaProjection) {
    val sampleRate = 48000

    @Volatile var running = false
        private set
    @Volatile var levelDb = -120f
        private set
    @Volatile var peakDbSinceStart = -120f
        private set
    @Volatile var framesRead = 0L
        private set
    @Volatile var error: String? = null
        private set
    /** Number of 10 ms chunks received / chunks containing at least one non-zero sample. */
    @Volatile var chunks = 0L
        private set
    @Volatile var nonZeroChunks = 0L
        private set

    private var record: AudioRecord? = null
    private var thread: Thread? = null

    // Validation tap: mono copy of the captured signal with the capture time of its first frame.
    private val tapLock = Any()
    private var tap: FloatArray? = null
    private var tapPos = 0
    @Volatile private var tapStartNs = 0L

    @SuppressLint("MissingPermission")
    fun start(): Result<Unit> = runCatching {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid())
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(max(minBuf * 2, sampleRate / 10 * 4))
            .setAudioPlaybackCaptureConfig(config)
            .build()
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord (playback capture) não inicializou" }
        rec.startRecording()
        check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord não entrou em gravação" }
        record = rec
        running = true
        error = null
        thread = Thread({ loop(rec) }, "fx-playback-capture").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record?.let { runCatching { it.stop() }; it.release() }
        record = null
    }

    private fun loop(rec: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunkFrames = sampleRate / 100  // 10 ms
        val buf = ShortArray(chunkFrames * 2)
        val ts = AudioTimestamp()
        NativeEngine.nativeResetCaptureClock()
        var total = 0L
        var winPeak = 0.0
        var winFrames = 0
        while (running) {
            val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
            if (n < 0) { error = "AudioRecord.read = $n"; break }
            if (n == 0) continue
            val frames = n / 2
            var fp = -1L
            var tn = -1L
            if (rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                fp = ts.framePosition
                tn = ts.nanoTime
            }
            NativeEngine.nativePushCapture(buf, frames, fp, tn)
            var acc = 0.0
            var anyNonZero = false
            for (i in 0 until n) {
                val s = buf[i]
                if (s.toInt() != 0) anyNonZero = true
                val v = s / 32768.0
                acc += v * v
            }
            chunks++
            if (anyNonZero) nonZeroChunks++
            val rms = sqrt(acc / n)
            winPeak = max(winPeak, rms)
            winFrames += frames
            if (winFrames >= sampleRate / 5) {  // 200 ms window
                levelDb = (20 * log10(winPeak + 1e-9)).toFloat()
                if (levelDb > peakDbSinceStart) peakDbSinceStart = levelDb
                winPeak = 0.0
                winFrames = 0
            }
            synchronized(tapLock) {
                val t = tap
                if (t != null && tapPos < t.size) {
                    if (tapPos == 0) {
                        tapStartNs = if (fp >= 0 && tn > 0) tn + ((total - fp) * 1_000_000_000L / sampleRate) else System.nanoTime()
                    }
                    var i = 0
                    while (i < frames && tapPos < t.size) {
                        t[tapPos++] = (buf[2 * i] + buf[2 * i + 1]) / 65536f
                        i++
                    }
                }
            }
            total += frames
            framesRead = total
        }
        running = false
    }

    /** Starts copying [seconds] of captured mono audio for analysis. */
    fun startTap(seconds: Float) {
        synchronized(tapLock) {
            tap = FloatArray((seconds * sampleRate).toInt())
            tapPos = 0
            tapStartNs = 0L
        }
    }

    fun tapComplete(): Boolean = synchronized(tapLock) { tap?.let { tapPos >= it.size } ?: false }

    /** Returns (samples, monotonic time of the first sample) and clears the tap. */
    fun takeTap(): Pair<FloatArray, Long>? = synchronized(tapLock) {
        val t = tap ?: return null
        tap = null
        Pair(t.copyOf(tapPos), tapStartNs)
    }
}
