package com.fxstudio.app.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.ui.BackDispatcher
import com.fxstudio.app.ui.DjScreen
import com.fxstudio.app.ui.LocalBackDispatcher
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.FxTheme
import kotlinx.coroutines.launch
import org.jetbrains.skia.EncodedImageFormat
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Renders the real DJ screen (shared with the phone) offscreen at several window sizes and saves PNGs
 * to build/screenshots: visual review of the controller look, no display needed. Automatic (computer)
 * check only: it proves the screen composes and draws at every size.
 */
private fun kotlinx.coroutines.CoroutineScope.onMain(block: () -> Unit) { launch(kotlinx.coroutines.Dispatchers.Main) { block() } }

class DjScreenshotTest {
    companion object {
        private lateinit var root: File
        private lateinit var graph: AppGraph
        private val out = File("build/screenshots").apply { mkdirs() }

        @BeforeClass @JvmStatic fun setUp() {
            root = Files.createTempDirectory("fxshot").toFile()
            graph = AppGraph(DesktopPaths(File(root, "data"), File(root, "cache"), File(root, "rec")))
        }

        @AfterClass @JvmStatic fun tearDown() { graph.shutdown(); root.deleteRecursively() }
    }

    private fun prepareDecks() {
        val a = File(root, "Artista A - Faixa A.wav").also { DesktopEngineTest.writeTestTrack(it, 30) }
        val b = File(root, "Artista B - Faixa B.wav").also { DesktopEngineTest.writeTestTrack(it, 30) }
        graph.scope.onMain { graph.dj.addFiles(listOf(a.absolutePath, b.absolutePath)) }
        DesktopEngineTest.waitFor(10_000, "library") { graph.dj.state.value.library.size >= 2 }
        graph.startSource(SourceKind.DJ)
        val lib = graph.dj.state.value.library
        graph.scope.onMain { graph.dj.load(0, lib.first { it.title == "Faixa A" }.id); graph.dj.load(1, lib.first { it.title == "Faixa B" }.id) }
        DesktopEngineTest.waitFor(20_000, "decks") { graph.dj.fresh(0).length > 20.0 && graph.dj.fresh(1).length > 20.0 }
        graph.scope.onMain {
            graph.dj.seek(0, 9.0); graph.dj.seek(1, 4.0)
            graph.dj.hotCue(0, 0); graph.dj.hotCue(0, 2); graph.dj.hotCue(1, 1)
            graph.dj.play(0)
        }
        DesktopEngineTest.waitFor(5_000, "playing") { graph.dj.fresh(0).playing }
        Thread.sleep(400)
    }

    private fun shot(name: String, wDp: Int, hDp: Int, density: Float, desktopRoot: Boolean = false) {
        val actions = UiActions(startSource = { graph.startSource(it) }, stopEngine = {})
        val scene = ImageComposeScene(width = (wDp * density).toInt(), height = (hDp * density).toInt(), density = Density(density)) {
            CompositionLocalProvider(LocalBackDispatcher provides BackDispatcher()) { FxTheme { if (desktopRoot) DesktopRoot(graph, actions) else DjScreen(graph, actions, onExit = {}) } }
        }
        var t = 0L
        repeat(25) { scene.render(t); t += 33_000_000L; Thread.sleep(16) }
        val img = scene.render(t)
        val data = img.encodeToData(EncodedImageFormat.PNG)!!
        File(out, "$name.png").writeBytes(data.bytes)
        scene.close()
        assertTrue(data.bytes.size > 5000)
    }

    @Test fun phonesAreNeverScaledAndDesktopsScaleUniformly() {
        assertEquals(1f, com.fxstudio.app.ui.hwScale(873f, 393f), 0f)
        assertEquals(1f, com.fxstudio.app.ui.hwScale(999f, 900f), 0f)
        assertEquals(1.25f, com.fxstudio.app.ui.hwScale(1100f, 610f), 0.01f)
        assertEquals(1.545f, com.fxstudio.app.ui.hwScale(1360f, 770f), 0.01f)
        assertTrue(com.fxstudio.app.ui.hwScale(5000f, 3000f) <= 2.6f)
    }

    @Test fun renderAllSizes() {
        prepareDecks()
        shot("dj-mobile-873x393", 873, 393, 2.75f)
        shot("dj-mobile-small-740x360", 740, 360, 2.0f)
        shot("dj-mobile-tall-915x412", 915, 412, 2.6f)
        shot("dj-desktop-1360x800", 1360, 800, 1.0f, desktopRoot = true)
        shot("dj-desktop-1100x640", 1100, 640, 1.0f, desktopRoot = true)
        shot("dj-desktop-1920x1080", 1920, 1080, 1.0f, desktopRoot = true)
        shot("dj-desktop-2560x1440", 2560, 1440, 1.0f, desktopRoot = true)
        shot("dj-desktop-ultrawide-2560x1080", 2560, 1080, 1.0f, desktopRoot = true)
        shot("dj-desktop-4-3-1280x1024", 1280, 1024, 1.0f, desktopRoot = true)
    }
}
