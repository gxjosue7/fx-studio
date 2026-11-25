package com.fxstudio.app.audio

import com.fxstudio.app.desktop.DesktopNative
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.state.DecodedAudio
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjLibrarySource
import com.fxstudio.app.state.DjOutputDevice
import com.fxstudio.app.state.DjOutputs
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.studio.SoundPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

/** Formats the desktop decoder reads (miniaudio: WAV, MP3, FLAC). */
object DesktopFormats {
    val EXTENSIONS = setOf("wav", "mp3", "flac")
    fun supported(f: File) = f.extension.lowercase() in EXTENSIONS
}

/** Streams a whole track into the DJ cache (background thread; a new load cancels it). */
class DesktopTrackDecoder : TrackDecoder {
    override suspend fun decode(uri: String, sink: TrackSink): DecodeResult = withContext(Dispatchers.IO) {
        check(NativeEngine.loaded) { "Motor de áudio não carregado" }
        val info = LongArray(2)
        val h = DesktopNative.nativeDecOpen(File(uri).absolutePath, info)
        if (h == 0L) throw IllegalStateException("Formato não suportado (use WAV, MP3 ou FLAC)")
        try {
            val rate = info[0].toInt()
            val cap = if (info[1] > 0) info[1] + 2L * rate else Pcm.capacityFrames(-1, rate)
            if (!sink.begin(rate, cap)) return@withContext DecodeResult(0, rate, false)
            val buf = ShortArray(4096 * 2)
            var frames = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = DesktopNative.nativeDecRead(h, buf)
                if (n <= 0) break
                sink.write(buf, n)
                frames += n
            }
            DecodeResult(frames, rate, true)
        } finally {
            DesktopNative.nativeDecClose(h)
        }
    }
}

/** Short audio files (samples, Sound FX imports) decoded to float. */
object DesktopSampleDecoder {
    fun decode(file: File, maxSeconds: Float): DecodedAudio {
        check(NativeEngine.loaded) { "Motor de áudio não carregado" }
        val info = LongArray(2)
        val h = DesktopNative.nativeDecOpen(file.absolutePath, info)
        if (h == 0L) throw IllegalArgumentException("Formato não suportado (use WAV, MP3 ou FLAC)")
        try {
            val rate = info[0].toInt()
            val max = (maxSeconds * rate).toInt().coerceAtLeast(1)
            val out = FloatArray(max * 2)
            val buf = ShortArray(4096 * 2)
            var frames = 0
            while (frames < max) {
                val n = DesktopNative.nativeDecRead(h, buf)
                if (n <= 0) break
                val take = minOf(n, max - frames)
                for (i in 0 until take * 2) out[frames * 2 + i] = buf[i] / 32768f
                frames += take
            }
            if (frames == 0) throw IllegalArgumentException("Arquivo sem áudio")
            return DecodedAudio(out.copyOf(frames * 2), frames, 2, rate.toFloat())
        } finally {
            DesktopNative.nativeDecClose(h)
        }
    }
}

/** DJ library on the file system: "uri" = absolute file path, a folder is scanned recursively. */
class DesktopDjLibrary : DjLibrarySource {
    override suspend fun describe(uri: String, folder: String?): DjTrackEntry? = withContext(Dispatchers.IO) {
        val f = File(uri)
        if (!f.isFile || !DesktopFormats.supported(f)) return@withContext null
        val info = LongArray(2)
        val h = if (NativeEngine.loaded) DesktopNative.nativeDecOpen(f.absolutePath, info) else 0L
        if (h == 0L) return@withContext null
        DesktopNative.nativeDecClose(h)
        val durMs = if (info[0] > 0 && info[1] > 0) info[1] * 1000 / info[0] else 0L
        val (artist, title) = splitName(f.nameWithoutExtension.trim())
        DjTrackEntry(id = DjLibrary.idFor(f.absolutePath), uri = f.absolutePath, title = title, artist = artist,
            album = f.parentFile?.name.orEmpty(), durationMs = durMs, folder = folder)
    }

    override suspend fun listTree(tree: String, limit: Int): List<String> = withContext(Dispatchers.IO) {
        File(tree).walkTopDown().onEnter { !it.name.startsWith(".") }.filter { it.isFile && DesktopFormats.supported(it) }
            .take(limit).map { it.absolutePath }.toList()
    }

    /** "Artist - Title" file names (the usual way DJs name files). */
    private fun splitName(n: String): Pair<String, String> {
        val i = n.indexOf(" - ")
        return if (i > 0) n.substring(0, i).trim() to n.substring(i + 3).trim().ifEmpty { n } else "" to n.ifEmpty { "Faixa" }
    }
}

/** Output devices (WASAPI through the native engine) and the cue route. */
class DesktopDjOutputs : DjOutputs {
    override fun devices(): List<DjOutputDevice> = if (!NativeEngine.loaded) emptyList() else
        DesktopNative.nativeOutputDevices().lines().mapNotNull { l ->
            val p = l.split('|')
            if (p.size < 3) null else {
                val name = p[1]
                val lower = name.lowercase()
                DjOutputDevice(p[0].toIntOrNull() ?: return@mapNotNull null, name, usb = "usb" in lower || (p[2].toIntOrNull() ?: 2) >= 4,
                    bluetooth = "bluetooth" in lower || "hands-free" in lower || "a2dp" in lower, channelCounts = listOf(p[2].toIntOrNull() ?: 2))
            }
        }

    override fun apply(deviceId: Int, channels: Int) { if (NativeEngine.loaded) NativeEngine.nativeSetOutputRoute(deviceId, channels) }
}

/** Sound previews through Java Sound (a separate line, mixed by Windows with the engine output). */
class JavaSoundPreview : SoundPreview {
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var gen = 0

    @Synchronized override fun play(data: FloatArray, frames: Int, sampleRate: Int) {
        stop()
        val n = minOf(frames, sampleRate * 30)
        if (n <= 0) return
        val my = ++gen
        thread(name = "preview", isDaemon = true) {
            runCatching {
                val fmt = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)
                val l = AudioSystem.getSourceDataLine(fmt)
                l.open(fmt, sampleRate / 5 * 4)
                synchronized(this) { if (my != gen) { l.close(); return@thread }; line = l }
                l.start()
                val bytes = ByteArray(4096 * 4)
                var f = 0
                while (f < n && my == gen) {
                    val m = minOf(4096, n - f)
                    for (i in 0 until m * 2) {
                        val v = (data[(f * 2) + i].coerceIn(-1f, 1f) * 32767f).toInt()
                        bytes[i * 2] = v.toByte(); bytes[i * 2 + 1] = (v shr 8).toByte()
                    }
                    l.write(bytes, 0, m * 4)
                    f += m
                }
                if (my == gen) l.drain()
                l.close()
            }
        }
    }

    @Synchronized override fun stop() {
        gen++
        line?.let { runCatching { it.stop(); it.flush(); it.close() } }
        line = null
    }
}
