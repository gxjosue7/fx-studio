package com.fxstudio.app

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.RuntimeState
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.state.DjCmd
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.ui.AppRoot
import com.fxstudio.app.ui.Tab
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.FxTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * The real DJ screen in landscape (Redmi Note 13 4G: 873×393 dp) with a fake engine: the controls must
 * reach the engine, entering must not play, and leaving must give the previous tab back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w873dp-h393dp-land-xxhdpi")
class DjUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val outDir = File("build/screenshots").apply { mkdirs() }
    private val bridge = FakeDjBridge { System.nanoTime() }
    private val started = mutableListOf<SourceKind>()
    private var stops = 0
    private val actions = UiActions({ started += it }, { stops++ }, { it(false) }, {}, {}, {})

    /** dj.json is written before the graph exists: exactly what the app finds after a restart. */
    private fun graph(seed: DjState? = null): AppGraph {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val f = File(app.filesDir, "dj.json")
        if (seed != null) DjStore(f, null).save(seed) else f.delete()
        return AppGraph(app, loadCatalog(), loadPads(), loadDrums(),
            djBridgeOverride = bridge, djDecoderOverride = FakeDecoder(frames = 44100 * 200, music = true), djLibraryOverride = FakeLibrary())
    }

    private val tracks: DjState = DjState(library = listOf("Noite Quente" to "DJ Lua", "Groove Paulista" to "Bruno K", "Céu de Abril" to "Mar Azul")
        .mapIndexed { i, (t, a) ->
            val uri = "content://docs/$i.mp3"
            DjTrackEntry(DjLibrary.idFor(uri), uri, t, a, "", 200_000L, addedAt = i.toLong(), bpm = listOf(124f, 126f, 0f)[i])
        })

    /** As if the service had started the DJ source (the real service needs a device). */
    private fun engineRunning() = AudioRuntime.update(RuntimeState(running = true, source = SourceKind.DJ))

    @After fun reset() = AudioRuntime.update(RuntimeState())

    private fun render(g: AppGraph, nav: MutableStateFlow<Tab?> = MutableStateFlow(Tab.DJ)) {
        compose.setContent { FxTheme { AppRoot(g, actions, nav) } }
        compose.waitForIdle()
    }

    private fun waitLoaded(g: AppGraph, deck: Int) {
        compose.waitUntil(10_000) { g.dj.loads.value[deck].let { it.trackId != null && !it.decoding } }
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bmp.width > bmp.height)
    }

    @Test fun enteringStartsTheEngineButNeverPlays() {
        val id = tracks.library[0].id
        // a deck that was loaded in the previous session is restored, paused
        val g = graph(tracks.copy(loaded = listOf(id, null)))
        render(g)
        assertTrue(g.djVisible.value)
        assertEquals(listOf(SourceKind.DJ), started)
        waitLoaded(g, 0)
        assertEquals(id, g.dj.loads.value[0].trackId)
        assertEquals(0, bridge.commands.count { it.second == DjCmd.PLAY })
        assertFalse(bridge.decks[0].playing)
        compose.onNodeWithTag("dj_screen").assertExists()
    }

    @Test fun transportJogAndMixerReachTheEngine() {
        val g = graph(tracks)
        engineRunning()
        render(g)
        assertTrue("engine already running: not started again", started.isEmpty())
        g.dj.load(0, g.dj.state.value.library[0].id)
        waitLoaded(g, 0)
        // PLAY acts on touch-down
        compose.onNodeWithTag("dj_play_0").performTouchInput { down(center); up() }
        assertTrue(bridge.decks[0].playing)
        compose.onNodeWithTag("dj_play_0").performTouchInput { down(center); up() }
        assertFalse(bridge.decks[0].playing)
        // CUE: down + up
        compose.onNodeWithTag("dj_cue_0").performTouchInput { down(center); up() }
        assertTrue(bridge.commands.any { it.second == DjCmd.CUE_DOWN } && bridge.commands.any { it.second == DjCmd.CUE_UP })
        // Jog: finger on the platter turning a quarter clockwise = scratch forward
        bridge.commands.clear()
        compose.onNodeWithTag("dj_jog_0").performTouchInput {
            val r = width * 0.3f
            down(center + Offset(0f, -r))
            for (k in 1..12) { val a = -Math.PI / 2 + k * (Math.PI / 2) / 12; moveTo(center + Offset((r * cos(a)).toFloat(), (r * sin(a)).toFloat())) }
            up()
        }
        val touch = bridge.commands.filter { it.second == DjCmd.JOG_TOUCH }.map { it.third }
        assertEquals(listOf(1.0, 0.0), touch)
        val turns = bridge.commands.filter { it.second == DjCmd.JOG_MOVE }.sumOf { it.third }
        assertEquals("a quarter turn", 0.25, turns, 0.04)
        // Rim: no touch event (pitch bend / scrub), still moves
        bridge.commands.clear()
        compose.onNodeWithTag("dj_jog_0").performTouchInput {
            val r = width * 0.46f
            down(center + Offset(0f, -r))
            for (k in 1..6) { val a = -Math.PI / 2 - k * 0.05; moveTo(center + Offset((r * cos(a)).toFloat(), (r * sin(a)).toFloat())) }
            up()
        }
        assertTrue(bridge.commands.none { it.second == DjCmd.JOG_TOUCH })
        assertTrue(bridge.commands.filter { it.second == DjCmd.JOG_MOVE }.sumOf { it.third } < 0)
        // Hot cue pad: empty -> set at the position
        bridge.decks[0].pos = 21.0
        compose.onNodeWithTag("dj_pad_0_1").performTouchInput { down(center); up() }
        assertEquals(21.0, bridge.decks[0].hot[1], 1e-9)
        // Channel fader: relative drag down lowers the level
        compose.onNodeWithTag("dj_fader_0").performTouchInput { down(center); moveBy(Offset(0f, height * 0.3f)); up() }
        assertTrue(g.dj.state.value.decks[0].fader < 0.9f)
        // Crossfader towards B
        compose.onNodeWithTag("dj_xfader").performTouchInput { down(center); moveBy(Offset(width * 0.3f, 0f)); up() }
        assertTrue(g.dj.state.value.crossfader > 0.3f)
        // Tempo fader: down = faster (Pioneer convention)
        compose.onNodeWithTag("dj_pitch_0").performTouchInput { down(center); moveBy(Offset(0f, height * 0.2f)); up() }
        assertTrue(g.dj.state.value.decks[0].pitch > 0f)
        compose.onAllNodesWithTag("dj_knob_LOW").onFirst().performTouchInput { down(center); moveBy(Offset(0f, 400f)); up() }
        assertEquals(-1f, g.dj.state.value.decks[0].eqLow, 1e-6f)
    }

    @Test fun libraryLoadsOnTheChosenDeck() {
        val g = graph(tracks)
        render(g)
        compose.onNodeWithTag("dj_library").performClick()
        compose.onNodeWithTag("dj_library_panel").assertExists()
        compose.onAllNodesWithTag("dj_load_1").onFirst().performClick()
        waitLoaded(g, 1)
        assertEquals("Céu de Abril", g.dj.loads.value[1].title)  // "Recentes": last added first
        compose.onNodeWithTag("dj_library_panel").assertDoesNotExist()
    }

    @Test fun touchesOnTheLibraryPanelNeverReachTheDecks() {
        val g = graph(tracks.copy(loaded = listOf(tracks.library[0].id, tracks.library[1].id)))
        engineRunning()
        render(g)
        waitLoaded(g, 0); waitLoaded(g, 1)
        compose.onNodeWithTag("dj_library").performClick()
        compose.onNodeWithText("PASTAS (0)").performClick()  // mostly empty panel: nothing of its own under the pads
        compose.waitForIdle()
        bridge.commands.clear()
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_play_1").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_cue_0").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_jog_0").performTouchInput { down(center + Offset(0f, -60f)); moveBy(Offset(80f, 40f)); up() }
        compose.onNodeWithTag("dj_xfader").performTouchInput { down(center); moveBy(Offset(200f, 0f)); up() }
        assertTrue("no command leaked through the library panel: ${bridge.commands}", bridge.commands.isEmpty())
        assertEquals(0f, g.dj.state.value.crossfader, 1e-6f)
        assertFalse(bridge.decks[1].playing)
    }

    @Test fun exitGivesThePreviousTabBack() {
        val g = graph()
        engineRunning()
        val nav = MutableStateFlow<Tab?>(Tab.PRESETS)
        render(g, nav)
        assertFalse(g.djVisible.value)
        nav.value = Tab.DJ
        compose.waitForIdle()
        assertTrue(g.djVisible.value)
        compose.onNodeWithTag("dj_exit").performClick()
        compose.waitForIdle()
        assertFalse(g.djVisible.value)
        compose.onNodeWithTag("dj_screen").assertDoesNotExist()
        assertTrue("decks paused on exit", bridge.commands.any { it.first == -1 && it.second == DjCmd.PAUSE })
        assertEquals("DJ engine stopped on exit", 1, stops)
    }

    @Test fun screenshotDjMode() {
        val g = graph(tracks)
        engineRunning()
        val lib = g.dj.state.value.library
        g.dj.load(0, lib[0].id); g.dj.load(1, lib[1].id)
        val t0 = System.currentTimeMillis()
        while (g.dj.loads.value.any { it.decoding } && System.currentTimeMillis() - t0 < 15_000) Thread.sleep(20)
        bridge.decks[0].apply { pos = 74.3; playing = true; cue = 32.0; hot[0] = 32.0; hot[1] = 64.1; hot[2] = 96.0; hot[4] = 128.5 }
        bridge.decks[1].apply { pos = 41.7; cue = 8.0; hot[0] = 8.0; hot[3] = 72.0; loop = true }
        g.dj.setPitch(0, 0.016f); g.dj.setPitch(1, -0.032f)
        g.dj.setEq(1, 0, -0.6f); g.dj.setFilter(1, 0.35f); g.dj.setCrossfader(-0.25f); g.dj.setFader(1, 0.7f)
        g.dj.poll()
        render(g)
        shot("30-dj-mode")
        compose.onNodeWithTag("dj_library").performClick()
        shot("31-dj-biblioteca")
    }
}
