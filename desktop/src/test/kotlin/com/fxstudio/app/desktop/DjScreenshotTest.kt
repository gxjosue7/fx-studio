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

    private var decksReady = false
    private fun ensureDecks() { if (!decksReady) { prepareDecks(); decksReady = true } }

    /** FX pads: REV on pad 8, and the pad of an effect that is really running blinks red -> green -> blue; it stops when the effect ends. */
    @Test fun fxPadsBlinkRgbWhileTheEffectRunsAndStopAfter() {
        ensureDecks()
        val actions = UiActions(startSource = { graph.startSource(it) }, stopEngine = {})
        val density = 2.75f
        val scene = ImageComposeScene(width = (873 * density).toInt(), height = (393 * density).toInt(), density = Density(density)) {
            CompositionLocalProvider(LocalBackDispatcher provides BackDispatcher()) { FxTheme { DjScreen(graph, actions, onExit = {}) } }
        }
        var t = 0L
        fun frames(n: Int, stepMs: Int = 33) { repeat(n) { scene.render(t); t += stepMs * 1_000_000L; Thread.sleep(6) } }
        frames(10)
        // deck A mode row: HOT LOOP FX SMPL PERF SFX MEUS (ROLL and JUMP are gone): click FX (3rd of 7)
        val fxTab = androidx.compose.ui.geometry.Offset(((167 + 64.4f * 2.5f) / 2000f) * 2400f, (696f / 900f) * 1080f)
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, fxTab)
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, fxTab)
        frames(8)
        val pad1 = androidx.compose.ui.geometry.Offset((184f / 2000f) * 2400f, (743f / 900f) * 1080f)   // ECHO, top-left of the glass (the label is in the middle)
        val pad8 = androidx.compose.ui.geometry.Offset((528f / 2000f) * 2400f, (821f / 900f) * 1080f)   // REV, top-left of the glass
        fun px(p: androidx.compose.ui.geometry.Offset): Int {
            val img = scene.render(t); t += 33_000_000L
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
            return bmp.getColor(p.x.toInt(), p.y.toInt())
        }
        fun hue(c: Int): String {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return when { r > g + 40 && r > b + 40 -> "R"; g > r + 40 && g > b + 20 -> "G"; b > r + 40 && b > g + 20 -> "B"; else -> "-" }
        }
        fun save(name: String) { File(out, "$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        // the 30 s test track may have ended: put deck A back in the middle and play (blinking needs audio going through the effect)
        graph.scope.onMain { graph.dj.seek(0, 3.0); graph.dj.play(0) }
        DesktopEngineTest.waitFor(5_000, "deck A playing") { graph.dj.fresh(0).playing }
        // idle: not blinking (a purple FX pad stays one colour)
        val idle = (0 until 12).map { frames(1, 90); hue(px(pad1)) }.toSet()
        assertTrue("idle pad does not blink RGB: $idle", idle.size <= 2 && !(idle.contains("R") && idle.contains("G") && idle.contains("B")))
        // effect on over a deck that plays: blinks through R, G and B
        graph.scope.onMain { graph.dj.quickFx(0, "drum_delay") }
        DesktopEngineTest.waitFor(3_000, "fx on") { graph.dj.quickFxActive(0, "drum_delay") }
        frames(4)
        val raw = (0 until 40).map { frames(1, 60); px(pad1) }
        val seen = raw.map { hue(it) }.toSet()
        save("fx-pad-blink-on")
        assertTrue("running effect: the pad blinks red, green and blue (saw $seen; raw ${raw.take(8).map { Integer.toHexString(it) }}; playing=${graph.dj.fresh(0).playing} fxOn=${graph.dj.quickFxActive(0, "drum_delay")})", seen.containsAll(listOf("R", "G", "B")))
        // effect on but the deck stopped: lit, not blinking (nothing goes through the effect)
        graph.scope.onMain { graph.dj.pause(0) }
        DesktopEngineTest.waitFor(3_000, "deck A paused") { !graph.dj.fresh(0).playing }
        frames(10, 60)
        val stopped = (0 until 16).map { frames(1, 70); hue(px(pad1)) }.toSet()
        assertTrue("effect on over a stopped deck does not blink: $stopped", !(stopped.contains("R") && stopped.contains("G") && stopped.contains("B")))
        graph.scope.onMain { graph.dj.play(0) }
        DesktopEngineTest.waitFor(3_000, "deck A playing again") { graph.dj.fresh(0).playing }
        // REV held: pad 8 blinks while the deck reverses
        graph.scope.onMain { graph.dj.reverse(0, true) }
        DesktopEngineTest.waitFor(3_000, "reverse") { graph.dj.fresh(0).reverse }
        val seenRev = (0 until 40).map { frames(1, 60); hue(px(pad8)) }.toSet()
        save("fx-pad-blink-rev")
        assertTrue("REV blinks while reversing (saw $seenRev)", seenRev.count { it != "-" } >= 2)
        graph.scope.onMain { graph.dj.reverse(0, false) }
        DesktopEngineTest.waitFor(3_000, "reverse off") { !graph.dj.fresh(0).reverse }
        // effect off: the blinking ends
        graph.scope.onMain { graph.dj.quickFx(0, "drum_delay") }
        DesktopEngineTest.waitFor(3_000, "fx off") { !graph.dj.quickFxActive(0, "drum_delay") }
        frames(15, 60)
        val after = (0 until 12).map { frames(1, 90); hue(px(pad1)) }.toSet()
        assertTrue("after the effect ends the pad stops blinking: $after", !(after.contains("R") && after.contains("G") && after.contains("B")))
        scene.close()
    }

    /** The free bank (MEUS): empty by default, then whatever the user put there; one picture for the record. */
    @Test fun freeBankShowsEmptySlotsAndWhatTheUserPlacedThere() {
        ensureDecks()
        val actions = UiActions(startSource = { graph.startSource(it) }, stopEngine = {})
        val density = 2.75f
        val scene = ImageComposeScene(width = (873 * density).toInt(), height = (393 * density).toInt(), density = Density(density)) {
            CompositionLocalProvider(LocalBackDispatcher provides BackDispatcher()) { FxTheme { DjScreen(graph, actions, onExit = {}) } }
        }
        var t = 0L
        fun frames(n: Int) { repeat(n) { scene.render(t); t += 33_000_000L; Thread.sleep(6) } }
        graph.scope.onMain { graph.dj.setCustomPad(0, 1, "flanger"); graph.dj.setCustomPad(0, 2, com.fxstudio.app.state.DjFx.REV); graph.dj.setCustomPad(0, 3, "perf:7") }
        DesktopEngineTest.waitFor(3_000, "custom pads") { graph.dj.customPadId(0, 3) == "perf:7" }
        frames(10)
        val meus = androidx.compose.ui.geometry.Offset(((167 + 64.4f * 6.5f) / 2000f) * 2400f, (696f / 900f) * 1080f)
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, meus)
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, meus)
        frames(10)
        File(out, "dj-bank-meus.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        assertTrue(File(out, "dj-bank-meus.png").length() > 5000)
    }

    /** Keyboard on the MEUS pads: A S D F / Z X C V (deck A), U I O P / H J K L (deck B); SHIFT acts on the deck clicked last. */
    @Test fun keyboardPressesTheMeusPadsAndShiftActsOnTheLastClickedDeck() {
        ensureDecks()
        val keys = com.fxstudio.app.ui.components.PadKeyRegistry()
        val actions = UiActions(startSource = { graph.startSource(it) }, stopEngine = {})
        val density = 2.75f
        val scene = ImageComposeScene(width = (873 * density).toInt(), height = (393 * density).toInt(), density = Density(density)) {
            CompositionLocalProvider(LocalBackDispatcher provides BackDispatcher(), com.fxstudio.app.ui.components.LocalPadKeys provides keys) { FxTheme { DjScreen(graph, actions, onExit = {}) } }
        }
        var t = 0L
        fun frames(n: Int) { repeat(n) { scene.render(t); t += 33_000_000L; Thread.sleep(6) } }
        fun click(x: Float, y: Float) {
            val o = androidx.compose.ui.geometry.Offset((x / 2000f) * 2400f, (y / 900f) * 1080f)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, o)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, o)
            frames(6)
        }
        frames(8)
        graph.scope.onMain {
            graph.dj.clearCustomPads(0); graph.dj.clearCustomPads(1)
            graph.dj.setCustomPad(0, 0, "flanger"); graph.dj.setCustomPad(0, 8, "vinyl"); graph.dj.setCustomPad(1, 7, "stutter")
            for (d in 0..1) for (id in listOf("flanger", "vinyl", "stutter")) if (graph.dj.quickFxActive(d, id)) graph.dj.quickFx(d, id)
        }
        DesktopEngineTest.waitFor(3_000, "custom pads") { graph.dj.customPadId(1, 7) == "stutter" }
        // the MEUS bank on both decks (7th tab of each row) — a click on a deck also makes it the active one for the SHIFT key
        click(1418f + 64.4f * 6.5f, 696f); assertTrue("deck B clicked", keys.activeDeck == 1)
        click(167f + 64.4f * 6.5f, 696f); assertTrue("deck A clicked last", keys.activeDeck == 0)  // (a second click on MEUS would turn EDIT on)
        frames(6)
        fun K(k: androidx.compose.ui.input.key.Key, down: Boolean, shift: Boolean = false) = keys.onKey(k, down, shift, false)
        // deck A pad 1 = key A: flanger on, then off
        assertTrue(K(androidx.compose.ui.input.key.Key.A, true)); K(androidx.compose.ui.input.key.Key.A, false)
        DesktopEngineTest.waitFor(3_000, "flanger on by key A") { graph.dj.quickFxActive(0, "flanger") }
        assertTrue(K(androidx.compose.ui.input.key.Key.A, true)); K(androidx.compose.ui.input.key.Key.A, false)
        DesktopEngineTest.waitFor(3_000, "flanger off by key A") { !graph.dj.quickFxActive(0, "flanger") }
        // deck B pad 8 = key L: stutter on deck B
        assertTrue(K(androidx.compose.ui.input.key.Key.L, true)); K(androidx.compose.ui.input.key.Key.L, false)
        DesktopEngineTest.waitFor(3_000, "stutter on by key L") { graph.dj.quickFxActive(1, "stutter") }
        assertTrue("deck A keys did not touch deck B", !graph.dj.quickFxActive(0, "stutter"))
        // SHIFT held with deck A active (clicked last): second page of deck A -> key A is pad 9 (vinyl)
        K(androidx.compose.ui.input.key.Key.ShiftLeft, true, shift = true); frames(6)
        assertTrue(K(androidx.compose.ui.input.key.Key.A, true, shift = true)); K(androidx.compose.ui.input.key.Key.A, false, shift = true)
        DesktopEngineTest.waitFor(3_000, "vinyl on by SHIFT + A") { graph.dj.quickFxActive(0, "vinyl") }
        K(androidx.compose.ui.input.key.Key.ShiftLeft, false); frames(6)
        // SHIFT with deck B active: it acts on deck B only, so key A (deck A) stays on page 1 (flanger), not vinyl
        click(1418f + 64.4f * 0.5f, 696f); assertTrue(keys.activeDeck == 1)  // deck B (its HOT tab) clicked last
        K(androidx.compose.ui.input.key.Key.ShiftLeft, true, shift = true); frames(6)
        assertTrue(K(androidx.compose.ui.input.key.Key.A, true, shift = true)); K(androidx.compose.ui.input.key.Key.A, false, shift = true)
        DesktopEngineTest.waitFor(3_000, "flanger on: SHIFT did not move deck A to page 2") { graph.dj.quickFxActive(0, "flanger") }
        K(androidx.compose.ui.input.key.Key.ShiftLeft, false)
        File(out, "dj-meus-keyboard.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }

    @Test fun renderAllSizes() {
        ensureDecks()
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
