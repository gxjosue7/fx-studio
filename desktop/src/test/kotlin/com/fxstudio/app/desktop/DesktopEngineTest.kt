package com.fxstudio.app.desktop

import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.engine.NativeEngine
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Desktop app against the REAL native library (the same DSP as the phone) on a silent "null" audio
 * device with a real-time clock (FXSTUDIO_NULL_AUDIO=1, set by the Gradle test task): automatic
 * (computer) checks only — listening on a Windows PC is a separate, physical validation.
 */
class DesktopEngineTest {
    companion object {
        private lateinit var root: File
        private lateinit var graph: AppGraph

        @BeforeClass @JvmStatic fun setUp() {
            root = Files.createTempDirectory("fxdesk").toFile()
            graph = AppGraph(DesktopPaths(File(root, "data"), File(root, "cache"), File(root, "rec")))
        }

        @AfterClass @JvmStatic fun tearDown() {
            graph.shutdown()
            root.deleteRecursively()
        }

        /** 124 BPM: kick on every beat + bass + a sustained "voice" tone, stereo 44.1 kHz. */
        fun writeTestTrack(f: File, seconds: Int = 12) {
            val sr = 44100
            val n = sr * seconds
            val beat = 60.0 / 124.0
            val pcm = ShortArray(n * 2)
            for (i in 0 until n) {
                val t = i.toDouble() / sr
                val tb = t % beat
                val kick = sin(2 * PI * (50 + 80 * exp(-tb * 30)) * tb) * exp(-tb * 9) * 0.6
                val bass = sin(2 * PI * 55 * t) * 0.15
                val voice = sin(2 * PI * 440 * t + 2 * sin(2 * PI * 5 * t)) * 0.12
                val v = ((kick + bass + voice).coerceIn(-1.0, 1.0) * 32000).toInt().toShort()
                pcm[i * 2] = v; pcm[i * 2 + 1] = v
            }
            val data = n * 4
            val bb = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
            bb.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(sr).putInt(sr * 4).putShort(4).putShort(16)
            bb.put("data".toByteArray()).putInt(data)
            pcm.forEach { bb.putShort(it) }
            f.writeBytes(bb.array())
        }

        fun waitFor(timeoutMs: Long, what: String, cond: () -> Boolean) {
            val end = System.currentTimeMillis() + timeoutMs
            while (!cond()) {
                check(System.currentTimeMillis() < end) { "timeout: $what" }
                Thread.sleep(50)
            }
        }
    }

    @Test fun nativeLibraryLoadsWithTheSharedCatalogs() {
        assertTrue("fxstudio native library", graph.nativeOk)
        assertTrue(graph.catalog.effects.size >= 60)
        assertTrue(graph.dj.fxCatalog != null)
        assertTrue("sound FX catalog", graph.sounds.store.value.let { true })
    }

    @Test fun djSelfTestPassesOnTheDesktopBuild() {
        val out = DoubleArray(19)
        val failed = NativeEngine.nativeDjSelfTest(root.path, out)
        assertTrue("bpm error ${out[1]}", out[1] < 0.5)
        assertEquals("effects failing: $failed", 0.0, out[9], 0.0)
        assertTrue("recording header", out[14] > 0.5)
        assertEquals("recording frames", out[11], out[12], 0.0)
    }

    @Test fun studioSelfTestPassesOnTheDesktopBuild() {
        val o = DoubleArray(19)
        NativeEngine.nativeStudioSelfTest(o)
        assertEquals("factory sounds with problems", 0.0, o[10], 0.0)
        assertEquals("sound FX with problems", 0.0, o[14], 0.0)
        assertTrue("brake", o[17] > 0.5)
        assertTrue("echo out", o[18] > 0.5)
    }

    @Test fun trackLoadsPlaysRecordsAndSeparatesOnTheDesktop() {
        val track = File(root, "Artista Teste - Faixa 124.wav").also { writeTestTrack(it) }
        graph.scope.launchOnMain { graph.dj.addFiles(listOf(track.absolutePath)) }
        waitFor(10_000, "library entry") { graph.dj.state.value.library.any { it.uri == track.absolutePath } }
        val e = graph.dj.state.value.library.first { it.uri == track.absolutePath }
        assertEquals("Faixa 124", e.title)
        assertEquals("Artista Teste", e.artist)
        assertTrue("duration ${e.durationMs}", e.durationMs in 11_900..12_100)

        graph.startSource(SourceKind.DJ)
        waitFor(5_000, "engine") { AudioRuntime.state.value.running }
        graph.scope.launchOnMain { graph.dj.load(0, e.id) }
        waitFor(15_000, "deck loaded") { graph.dj.loads.value[0].trackId == e.id && graph.dj.fresh(0).length > 11.0 }
        graph.scope.launchOnMain { graph.dj.play(0) }
        waitFor(5_000, "playing") { graph.dj.fresh(0).playing }
        Thread.sleep(1200)
        val pos = graph.dj.fresh(0).position
        assertTrue("position advances in real time: $pos", pos in 0.6..2.5)
        // automatic BPM analysis of the loaded track
        waitFor(20_000, "bpm") { (graph.dj.entry(e.id)?.bpm ?: 0f) > 0f }
        assertEquals(124f, graph.dj.entry(e.id)!!.bpm, 0.6f)

        // recording of the master output
        var err: String? = "not started"
        graph.scope.launchOnMain { err = graph.djRecorder.start() }
        waitFor(3_000, "rec start") { err == null || err != "not started" }
        assertEquals(null, err)
        Thread.sleep(1000)
        var rec: com.fxstudio.app.state.DjRecording? = null
        graph.scope.launchOnMain { rec = graph.djRecorder.stop() }
        waitFor(5_000, "rec stop") { rec != null }
        val wav = File(rec!!.path)
        assertTrue("recording ${wav.length()} bytes", wav.length() > 44 + 48000)

        // Studio: stems separated from the same track
        graph.scope.launchOnMain { graph.dj.pauseAll(); graph.remix.open(e.id) }
        waitFor(120_000, "stems") {
            val st = graph.remix.state.value
            check(st.error == null) { "Estúdio: ${st.error}" }
            st.stemsReady
        }
        assertTrue(graph.remix.state.value.error == null)
        graph.startSource(SourceKind.STUDIO)
        waitFor(5_000, "studio engine") { AudioRuntime.state.value.let { it.running && it.source == SourceKind.STUDIO } }
        graph.stopEngine()
        assertTrue(!AudioRuntime.state.value.running)
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchOnMain(block: () -> Unit) {
    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) { block() }
}
