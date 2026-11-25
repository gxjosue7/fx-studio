package com.fxstudio.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.fxstudio.app.state.DecodedAudio
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes a user-chosen audio file into float PCM for a drum pad (runs on a background thread,
 * never on the audio thread). WAV is parsed directly; other formats (MP3, OGG, M4A/AAC, FLAC)
 * go through the platform MediaCodec decoders. Longer files are cut at [MAX_SECONDS].
 */
object SampleDecoder {
    const val MAX_SECONDS = 10f

    class DecodeException(message: String) : Exception(message)

    fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.substringBeforeLast('.') ?: "Sample"

    fun decode(context: Context, uri: Uri, maxSeconds: Float = MAX_SECONDS): DecodedAudio {
        val head = context.contentResolver.openInputStream(uri)?.use { s -> ByteArray(12).also { s.read(it) } }
            ?: throw DecodeException("Não foi possível abrir o arquivo")
        if (String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WAVE") {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw DecodeException("Leitura falhou")
            return parseWav(bytes, maxSeconds)
        }
        return decodeWithMediaCodec(context, uri, maxSeconds)
    }

    /** PCM 8/16/24/32-bit integer and 32-bit float WAV (any rate, mono/stereo; >2 channels keep the first two). */
    fun parseWav(bytes: ByteArray, maxSeconds: Float = MAX_SECONDS): DecodedAudio {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 44) throw DecodeException("WAV muito curto")
        var pos = 12
        var fmt = -1; var ch = 0; var rate = 0; var bits = 0
        var dataOff = -1; var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = bb.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                fmt = bb.getShort(body).toInt() and 0xFFFF
                ch = bb.getShort(body + 2).toInt()
                rate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt()
                if (fmt == 0xFFFE && len >= 26) fmt = bb.getShort(body + 24).toInt() and 0xFFFF  // WAVE_FORMAT_EXTENSIBLE
            } else if (id == "data") {
                dataOff = body
                dataLen = minOf(len.toLong() and 0xFFFFFFFFL, (bytes.size - body).toLong()).toInt()
                break
            }
            pos = body + len + (len and 1)
        }
        if (dataOff < 0 || ch <= 0 || rate <= 0) throw DecodeException("WAV sem dados válidos")
        if (fmt != 1 && fmt != 3) throw DecodeException("Formato WAV não suportado ($fmt)")
        val bps = bits / 8
        if (bps !in 1..4 || (fmt == 3 && bits != 32)) throw DecodeException("Resolução WAV não suportada ($bits bits)")
        val outCh = minOf(ch, 2)
        val total = dataLen / (bps * ch)
        val frames = minOf(total, (maxSeconds * rate).toInt())
        val out = FloatArray(frames * outCh)
        for (f in 0 until frames) for (c in 0 until outCh) {
            val o = dataOff + (f * ch + c) * bps
            out[f * outCh + c] = when {
                fmt == 3 -> bb.getFloat(o)
                bps == 1 -> ((bytes[o].toInt() and 0xFF) - 128) / 128f
                bps == 2 -> bb.getShort(o) / 32768f
                bps == 3 -> ((bytes[o].toInt() and 0xFF) or ((bytes[o + 1].toInt() and 0xFF) shl 8) or (bytes[o + 2].toInt() shl 16)) / 8388608f
                else -> bb.getInt(o) / 2147483648f
            }.let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
        }
        if (frames < 2) throw DecodeException("Áudio vazio")
        return DecodedAudio(out, frames, outCh, rate.toFloat())
    }

    private fun decodeWithMediaCodec(context: Context, uri: Uri, maxSeconds: Float = MAX_SECONDS): DecodedAudio {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw DecodeException("O arquivo não contém áudio")
            ex.selectTrack(track)
            val inFmt = ex.getTrackFormat(track)
            val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inFmt, null, null, 0)
            codec.start()
            var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val samples = ArrayList<Float>()
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var limit = (maxSeconds * rate).toInt()
            try {
                while (!outDone) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            limit = (maxSeconds * rate).toInt()
                        }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val outCh = minOf(ch, 2)
                            if (floatPcm) {
                                val fb = buf.asFloatBuffer()
                                while (fb.remaining() >= ch && samples.size / outCh < limit) { val fr = FloatArray(ch) { fb.get() }; for (c in 0 until outCh) samples += fr[c] }
                            } else {
                                val sb = buf.asShortBuffer()
                                while (sb.remaining() >= ch && samples.size / outCh < limit) { val fr = ShortArray(ch) { sb.get() }; for (c in 0 until outCh) samples += fr[c] / 32768f }
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || samples.size / outCh >= limit) outDone = true
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            val outCh = minOf(ch, 2)
            val frames = samples.size / outCh
            if (frames < 2) throw DecodeException("Áudio vazio")
            return DecodedAudio(FloatArray(frames * outCh) { samples[it] }, frames, outCh, rate.toFloat())
        } finally {
            ex.release()
        }
    }
}
