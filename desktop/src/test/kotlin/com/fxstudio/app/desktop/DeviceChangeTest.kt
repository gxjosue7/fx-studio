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

/**
 * Switching the output (Bluetooth headphones, speakers, wired headphones) can stop the audio device. The deck must come back by
 * itself: the engine's watchdog reopens the output, and CUE / play keep working (they used to stay dead until the app was restarted).
 */
class DeviceChangeTest {
    companion object {
        private lateinit var root: File
        private lateinit var graph: AppGraph
        @BeforeClass @JvmStatic fun setUp() { root = Files.createTempDirectory("fxdev").toFile(); graph = AppGraph(DesktopPaths(File(root, "data"), File(root, "cache"), File(root, "rec"))) }
        @AfterClass @JvmStatic fun tearDown() { graph.shutdown(); root.deleteRecursively() }
    }
    private fun main(b: () -> Unit) { graph.scope.launch(Dispatchers.Main) { b() } }

    @Test fun theDeckSurvivesTheOutputDeviceBeingStopped() {
        val f = File(root, "A - T.wav").also { DesktopEngineTest.writeTestTrack(it, 60) }
        main { graph.dj.addFiles(listOf(f.absolutePath)) }
        DesktopEngineTest.waitFor(10_000, "lib") { graph.dj.state.value.library.isNotEmpty() }
        graph.startSource(SourceKind.DJ)
        DesktopEngineTest.waitFor(5_000, "engine") { AudioRuntime.state.value.running }
        main { graph.dj.load(0, graph.dj.state.value.library.first().id) }
        DesktopEngineTest.waitFor(15_000, "loaded") { graph.dj.fresh(0).length > 50.0 }
        main { graph.dj.play(0) }
        DesktopEngineTest.waitFor(5_000, "playing") { graph.dj.fresh(0).playing }
        Thread.sleep(800)
        val before = DesktopNative.nativeDeviceRestarts()
        // the device is stopped behind the engine's back, as when Windows switches the default output
        assertTrue("device stopped", DesktopNative.nativeDebugStopDevice())
        DesktopEngineTest.waitFor(8_000, "the watchdog reopens the output") { DesktopNative.nativeDeviceRestarts() > before }
        // the deck keeps playing in real time and still obeys CUE / pause / play
        val p0 = graph.dj.fresh(0).position
        Thread.sleep(1500)
        assertTrue("the track advances again (${graph.dj.fresh(0).position - p0} s)", graph.dj.fresh(0).position - p0 > 1.0)
        main { graph.dj.pause(0) }
        DesktopEngineTest.waitFor(3_000, "pause works after the device change") { !graph.dj.fresh(0).playing }
        main { graph.dj.play(0) }
        DesktopEngineTest.waitFor(3_000, "play works after the device change") { graph.dj.fresh(0).playing }
    }
}
