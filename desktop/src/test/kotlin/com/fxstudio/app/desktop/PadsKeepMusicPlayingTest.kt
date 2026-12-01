package com.fxstudio.app.desktop

import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Firing SMPL / SFX pads over a playing deck (real engine) must never stop or move the music; PERF stop effects stop it only by design. */
class PadsKeepMusicPlayingTest {
    companion object {
        private lateinit var root: File
        private lateinit var graph: AppGraph
        @BeforeClass @JvmStatic fun setUp() { root = Files.createTempDirectory("fxpads").toFile(); graph = AppGraph(DesktopPaths(File(root, "data"), File(root, "cache"), File(root, "rec"))) }
        @AfterClass @JvmStatic fun tearDown() { graph.shutdown(); root.deleteRecursively() }
    }
    private fun main(b: () -> Unit) { graph.scope.launch(Dispatchers.Main) { b() } }

    @Test fun samplerAndSfxPadsDoNotStopTheDeck() {
        val f = File(root, "A - T.wav").also { DesktopEngineTest.writeTestTrack(it, 40) }
        main { graph.dj.addFiles(listOf(f.absolutePath)) }
        DesktopEngineTest.waitFor(10_000, "lib") { graph.dj.state.value.library.isNotEmpty() }
        graph.startSource(SourceKind.DJ)
        DesktopEngineTest.waitFor(5_000, "engine") { AudioRuntime.state.value.running }
        val id = graph.dj.state.value.library.first().id
        main { graph.dj.load(0, id) }
        DesktopEngineTest.waitFor(15_000, "loaded") { graph.dj.fresh(0).length > 30.0 }
        main { graph.dj.play(0) }
        DesktopEngineTest.waitFor(5_000, "playing") { graph.dj.fresh(0).playing }
        main { graph.sfx.pushAll() }
        Thread.sleep(1500)
        val p0 = graph.dj.fresh(0).position
        // sampler pads (kit sounds) and SFX pads, several times, held and released
        for (round in 0 until 3) {
            for (pad in 0 until 8) { main { graph.drums.trigger(pad, 1f) }; Thread.sleep(60); main { graph.drums.release(pad) } }
            for (pad in 0 until 8) { main { graph.sfx.trigger(pad) }; Thread.sleep(60); main { graph.sfx.release(pad) } }
            Thread.sleep(300)
        }
        Thread.sleep(1500)
        val s = graph.dj.fresh(0)
        println("PADCHECK playing=${s.playing} pos ${p0} -> ${s.position} running=${AudioRuntime.state.value.running} err=${AudioRuntime.state.value.error}")
        assertTrue("deck still playing after SMPL and SFX pads", s.playing)
        assertTrue("and the track kept advancing in real time (${s.position - p0} s)", s.position - p0 > 4.0)
        assertTrue("engine still running", AudioRuntime.state.value.running)
    }
}
