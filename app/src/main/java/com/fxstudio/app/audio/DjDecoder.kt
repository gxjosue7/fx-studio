package com.fxstudio.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.fxstudio.app.state.Waveform
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder

/** MediaExtractor + MediaCodec decoder for any format the phone supports (MP3, AAC/M4A, FLAC, OGG, Opus, WAV...). */
class MediaCodecTrackDecoder(private val context: Context) : TrackDecoder {
    override suspend fun decode(uri: String, sink: TrackSink): DecodeResult {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, Uri.parse(uri), null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IllegalStateException("O arquivo não contém áudio")
            ex.selectTrack(track)
            val inFmt = ex.getTrackFormat(track)
            val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
            var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else -1L
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inFmt, null, null, 0)
            codec.start()
            var floatPcm = false
            var begun = false
            var frames = 0L
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var scratch = ShortArray(0)
            var stereo = ShortArray(0)
            try {
                while (!outDone) {
                    currentCoroutineContext().ensureActive()  // a new load on this deck cancels the decode
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(5_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        if (!begun) {
                            if (!sink.begin(rate, Pcm.capacityFrames(durUs, rate))) { codec.releaseOutputBuffer(o, false); break }
                            begun = true
                        }
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val n = if (floatPcm) info.size / 4 / ch else info.size / 2 / ch
                        if (n > 0) {
                            if (scratch.size < n * ch) scratch = ShortArray(n * ch)
                            if (floatPcm) { val fb = buf.asFloatBuffer(); for (k in 0 until n * ch) scratch[k] = Pcm.floatToShort(fb.get()) }
                            else buf.asShortBuffer().get(scratch, 0, n * ch)
                            if (stereo.size < n * 2) stereo = ShortArray(n * 2)
                            Pcm.toStereo(scratch, n, ch, stereo)
                            sink.write(stereo, n)
                            frames += n
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            return DecodeResult(frames, rate, outDone)
        } finally {
            ex.release()
        }
    }
}
