package com.fxstudio.app

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.layout.boundsInRoot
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
    private val drums = FakeDrumBridge()
    private val started = mutableListOf<SourceKind>()
    private var stops = 0
    private val actions = UiActions({ started += it }, { stops++ }, { it(false) }, {}, {}, {})

    /** dj.json is written before the graph exists: exactly what the app finds after a restart. */
    private fun graph(seed: DjState? = null): AppGraph {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val f = File(app.filesDir, "dj.json")
        if (seed != null) DjStore(f, null).save(seed) else f.delete()
        return AppGraph(app, loadCatalog(), loadPads(), loadDrums(), drumBridgeOverride = drums,
            djBridgeOverride = bridge, djDecoderOverride = FakeDecoder(frames = 44100 * 200, music = true), djLibraryOverride = FakeLibrary())
    }

    private val tracks: DjState = DjState(library = listOf("Noite Quente" to "DJ Lua", "Groove Paulista" to "Bruno K", "Céu de Abril" to "Mar Azul")
        .mapIndexed { i, (t, a) ->
            val uri = "content://docs/$i.mp3"
            DjTrackEntry(DjLibrary.idFor(uri), uri, t, a, "", 200_000L, addedAt = i.toLong(), bpm = listOf(124f, 126f, 0f)[i],
                firstBeat = listOf(0.1, 0.3, 0.0)[i], bpmSource = if (i < 2) 1 else 0, bpmConfidence = listOf(0.95f, 0.55f, 0f)[i],
                analysisVersion = com.fxstudio.app.state.DjController.ANALYSIS_VERSION)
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

    private fun shotAny(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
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

    private fun swipeRowRight(index: Int = 0) {
        compose.onAllNodesWithTag("dj_lib_row")[index].performTouchInput {
            down(Offset(width * 0.15f, height / 2f)); moveTo(Offset(width * 0.35f, height / 2f)); moveTo(Offset(width * 0.7f, height / 2f)); up()
        }
        compose.waitForIdle()
    }

    @Test fun swipingATrackSendsItToTheDeckThatIsNotPlaying() {
        val g = graph(tracks.copy(loaded = listOf(tracks.library[0].id, tracks.library[1].id)))
        render(g)
        waitLoaded(g, 0); waitLoaded(g, 1)
        bridge.decks[0].playing = true
        compose.onNodeWithTag("dj_library").performClick()
        val first = g.dj.state.value.library.maxByOrNull { it.addedAt }!!  // "Recentes": the first row
        swipeRowRight(0)
        waitLoaded(g, 1)
        assertEquals(first.id, g.dj.loads.value[1].trackId)
        assertEquals(tracks.library[0].id, g.dj.loads.value[0].trackId)  // the playing deck is untouched
        compose.onNodeWithTag("dj_library_panel").assertExists()  // the library stays open for the next swipe
        compose.onNodeWithTag("dj_library_message").assertExists()
    }

    @Test fun aShortSwipeDoesNothingAndBothDecksPlayingNeverLoads() {
        val g = graph(tracks.copy(loaded = listOf(tracks.library[0].id, tracks.library[1].id)))
        render(g)
        waitLoaded(g, 0); waitLoaded(g, 1)
        compose.onNodeWithTag("dj_library").performClick()
        compose.onAllNodesWithTag("dj_lib_row")[0].performTouchInput { down(Offset(10f, height / 2f)); moveTo(Offset(60f, height / 2f)); up() }
        compose.waitForIdle()
        assertEquals(tracks.library[1].id, g.dj.loads.value[1].trackId)
        assertEquals(tracks.library[0].id, g.dj.loads.value[0].trackId)
        bridge.decks[0].playing = true; bridge.decks[1].playing = true
        swipeRowRight(0)
        assertEquals(tracks.library[1].id, g.dj.loads.value[1].trackId)
        assertEquals(tracks.library[0].id, g.dj.loads.value[0].trackId)
        compose.onNodeWithTag("dj_library_message").assertExists()
    }

    @Test fun verticalScrollingOnRowsIsNotAnAccidentalSwipe() {
        val many = DjState(library = List(40) { i ->
            val uri = "content://docs/t$i.mp3"
            DjTrackEntry(DjLibrary.idFor(uri), uri, "Faixa $i", "Artista", "", 180_000L, addedAt = i.toLong())
        })
        val g = graph(many)
        render(g)
        compose.onNodeWithTag("dj_library").performClick()
        compose.onAllNodesWithTag("dj_lib_row")[0].performTouchInput { down(center); moveBy(Offset(12f, -150f)); moveBy(Offset(30f, -150f)); up() }
        compose.waitForIdle()
        assertTrue(g.dj.loads.value.all { it.trackId == null })
    }

    @Test fun foldersCanBeCreatedNamedFilledAndFiltered() {
        val g = graph(tracks)
        render(g)
        compose.onNodeWithTag("dj_library").performClick()
        compose.onNodeWithTag("dj_new_folder").performClick()
        compose.onNodeWithTag("dj_name_field").performTextInput("Funk 150")
        compose.onNodeWithTag("dj_name_ok").performClick()
        compose.waitForIdle()
        assertEquals("Funk 150", g.dj.state.value.collections.single().name)
        // file the first track through its menu
        compose.onAllNodesWithTag("dj_track_menu")[0].performClick()
        compose.onNodeWithTag("dj_track_move").performClick()
        compose.onAllNodesWithText("Funk 150").onLast().performClick()  // the dialog (the list behind shows the folder too)
        compose.waitForIdle()
        val key = g.dj.state.value.collections.single().id
        assertEquals(key, DjLibrary.collectionOf(g.dj.state.value.library.maxByOrNull { it.addedAt }!!))
        // TODOS: the folder first, then the two loose tracks
        assertEquals(1, compose.onAllNodesWithTag("dj_folder_row").fetchSemanticsNodes().size)
        assertEquals(2, compose.onAllNodesWithTag("dj_lib_row").fetchSemanticsNodes().size)
        compose.onNodeWithTag("dj_filter_folders").performClick()
        assertEquals(0, compose.onAllNodesWithTag("dj_lib_row").fetchSemanticsNodes().size)
        compose.onNodeWithTag("dj_filter_files").performClick()
        assertEquals(0, compose.onAllNodesWithTag("dj_folder_row").fetchSemanticsNodes().size)
        assertEquals(3, compose.onAllNodesWithTag("dj_lib_row").fetchSemanticsNodes().size)
        // open the folder
        compose.onNodeWithTag("dj_filter_all").performClick()
        compose.onNodeWithTag("dj_folder_row").performClick()
        assertEquals(1, compose.onAllNodesWithTag("dj_lib_row").fetchSemanticsNodes().size)
        compose.onNodeWithTag("dj_folder_back").performClick()
        assertEquals(1, compose.onAllNodesWithTag("dj_folder_row").fetchSemanticsNodes().size)
        // rename the folder and a track
        compose.onNodeWithTag("dj_folder_menu").performClick()
        compose.onNodeWithTag("dj_folder_rename").performClick()
        compose.onNodeWithTag("dj_name_field").performTextReplacement("Mandelão")
        compose.onNodeWithTag("dj_name_ok").performClick()
        compose.waitForIdle()
        assertEquals("Mandelão", g.dj.state.value.collections.single().name)
        compose.onAllNodesWithTag("dj_track_menu")[0].performClick()
        compose.onNodeWithTag("dj_track_rename").performClick()
        compose.onNodeWithTag("dj_name_field").performTextReplacement("Nome novo")
        compose.onNodeWithTag("dj_name_ok").performClick()
        compose.waitForIdle()
        assertTrue(g.dj.state.value.library.any { it.title == "Nome novo" })
    }

    @Test fun pressAndDragATrackOntoAFolder() {
        val g = graph(tracks)
        val key = g.dj.createFolder("Sets")!!
        render(g)
        compose.onNodeWithTag("dj_library").performClick()
        val track = g.dj.state.value.library.maxByOrNull { it.addedAt }!!
        compose.onAllNodesWithTag("dj_lib_row")[0].performTouchInput { down(Offset(width * 0.3f, height / 2f)) }
        compose.mainClock.advanceTimeBy(900)  // long press
        compose.onAllNodesWithTag("dj_lib_row")[0].performTouchInput { moveBy(Offset(0f, 4f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("dj_drop_strip").assertExists()
        val target = compose.onNodeWithTag("dj_drop_$key").fetchSemanticsNode().boundsInRoot
        val rowTop = compose.onAllNodesWithTag("dj_lib_row")[0].fetchSemanticsNode().boundsInRoot.topLeft
        compose.onAllNodesWithTag("dj_lib_row")[0].performTouchInput { moveTo(target.center - rowTop) }
        compose.waitForIdle()
        compose.onAllNodesWithTag("dj_lib_row")[0].performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(key, DjLibrary.collectionOf(g.dj.entry(track.id)!!))
        compose.onNodeWithTag("dj_drop_strip").assertDoesNotExist()
        assertTrue(g.dj.loads.value.all { it.trackId == null })  // dragging never loads a deck
    }

    @Test fun theLibraryAlsoLivesOutsideTheDjMode() {
        val g = graph(tracks)
        render(g, MutableStateFlow(Tab.LIBRARY))
        compose.onNodeWithTag("library_screen").assertExists()
        compose.onNodeWithTag("dj_library_panel").assertExists()
        compose.onNodeWithTag("dj_library_close").assertDoesNotExist()
        assertEquals(3, compose.onAllNodesWithTag("dj_lib_row").fetchSemanticsNodes().size)
        swipeRowRight(0)  // same controller: the swipe fills a free deck
        waitLoaded(g, 0)
        assertEquals(tracks.library.maxByOrNull { it.addedAt }!!.id, g.dj.loads.value[0].trackId)
        shotAny("33-biblioteca-fora-do-dj")
    }

    @Test fun touchesOnTheLibraryPanelNeverReachTheDecks() {
        val g = graph(tracks.copy(loaded = listOf(tracks.library[0].id, tracks.library[1].id)))
        engineRunning()
        render(g)
        waitLoaded(g, 0); waitLoaded(g, 1)
        compose.onNodeWithTag("dj_library").performClick()
        compose.onNodeWithTag("dj_filter_folders").performClick()  // mostly empty panel: nothing of its own under the pads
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

    /** Taps the pad-mode tab [label] of a deck (two decks: the n-th node is deck n). */
    private fun padMode(deck: Int, label: String) {
        compose.onAllNodesWithText(label, useUnmergedTree = true)[deck].performClick()
        compose.waitForIdle()
    }

    private fun loadBoth(g: AppGraph) {
        g.dj.load(0, tracks.library[0].id); waitLoaded(g, 0)
        g.dj.load(1, tracks.library[1].id); waitLoaded(g, 1)
    }

    @Test fun syncQuantizeAndRecordFromTheScreen() {
        val g = graph(tracks)
        engineRunning()
        render(g)
        loadBoth(g)
        compose.onNodeWithTag("dj_sync_1").performClick()
        compose.waitForIdle()
        assertEquals(1f, bridge.params[1 to com.fxstudio.app.state.DjParam.SYNC]!!, 0f)
        assertEquals(0f, bridge.globals[com.fxstudio.app.state.DjParam.G_SYNC_MASTER]!!, 0f)  // A leads
        compose.onNodeWithTag("dj_quantize").performClick()
        compose.waitForIdle()
        assertEquals(0f, bridge.globals[com.fxstudio.app.state.DjParam.G_QUANTIZE]!!, 0f)
        compose.onNodeWithTag("dj_rec").performClick()
        compose.waitForIdle()
        assertTrue("recording started", g.djRecorder.active && bridge.recPath != null)
        compose.onNodeWithTag("dj_rec").performClick()  // while recording: opens the recordings panel (never stops by accident)
        compose.waitForIdle()
        compose.onNodeWithTag("dj_panel_rec").assertExists()
        assertTrue(g.djRecorder.active)
        compose.onNodeWithTag("dj_rec_stop").performClick()
        compose.waitForIdle()
        assertFalse(g.djRecorder.active)
    }

    @Test fun rollReverseFxAndSamplerPads() {
        val g = graph(tracks)
        engineRunning()
        render(g)
        loadBoth(g)
        // REV lives on the 8th FX pad (the ROLL bank is gone): the deck plays backwards while the pad is held
        padMode(0, "FX")
        bridge.commands.clear()
        compose.onNodeWithTag("dj_pad_0_7").performTouchInput { down(center) }
        assertTrue(bridge.decks[0].reverse)
        compose.onNodeWithTag("dj_pad_0_7").performTouchInput { up() }
        assertFalse("REV ends on release", bridge.decks[0].reverse)
        // a finger sliding off the pad still ends the reverse
        compose.onNodeWithTag("dj_pad_0_7").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(400f, 300f)); up() }
        assertFalse(bridge.decks[0].reverse)
        assertTrue("no ROLL bank any more", compose.onAllNodesWithText("ROLL").fetchSemanticsNodes().isEmpty())
        padMode(1, "FX")
        compose.onNodeWithTag("dj_pad_1_2").performTouchInput { down(center); up() }  // FLANGER
        assertTrue(g.dj.quickFxActive(1, "flanger"))
        assertEquals(g.dj.fxCatalog!!.def("flanger")!!.slot, bridge.fx[1 to 0])
        assertTrue(bridge.fxOn[1 to 0]!!)
        compose.onNodeWithTag("dj_pad_1_2").performTouchInput { down(center); up() }
        assertFalse(g.dj.quickFxActive(1, "flanger"))
        padMode(0, "SMPL")
        drums.calls.clear()
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        assertEquals(listOf("trigger:0:1.0", "release:0"), drums.calls.filter { it.startsWith("trigger") || it.startsWith("release") })
    }

    /** SHIFT is a latch: one tap holds it (no finger kept on it), the next tap releases it. */
    @Test fun shiftIsALatchTapOnTapOff() {
        val g = graph(tracks)
        engineRunning()
        render(g)
        loadBoth(g)
        bridge.commands.clear()
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }  // no SHIFT: sets the hot cue
        assertEquals(1, bridge.commands.count { it.second == DjCmd.HOT_SET })
        compose.onNodeWithTag("dj_shift_0").performClick()  // latched on
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }  // still shifted: deletes again
        assertEquals("SHIFT stays on after the tap", 2, bridge.commands.count { it.second == DjCmd.HOT_DELETE })
        compose.onNodeWithTag("dj_shift_0").performClick()  // latched off
        bridge.commands.clear()
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        assertEquals(0, bridge.commands.count { it.second == DjCmd.HOT_DELETE })
        assertEquals(1, bridge.commands.count { it.second == DjCmd.HOT_SET || it.second == DjCmd.HOT_JUMP })
    }

    /** The free bank (MEUS): an empty pad opens the list, then the pad does what its effect does; 2 pages (SHIFT); EDIT; each deck has its own. */
    @Test fun freeBankLetsEachDeckHoldAnyEffectOnTwoPages() {
        val g = graph(tracks)
        engineRunning()
        render(g)
        loadBoth(g)
        padMode(0, "MEUS")
        assertEquals("", g.dj.customPadId(0, 0))
        // an empty pad: a tap opens the list (nothing to trigger yet); choose REV
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_user_menu_rev").performClick()
        compose.waitForIdle()
        assertEquals(com.fxstudio.app.state.DjFx.REV, g.dj.customPadId(0, 0))
        assertEquals("deck B is untouched", "", g.dj.customPadId(1, 0))
        // REV behaves exactly like the old ROLL REV pad: held = reverse, released = back
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center) }
        assertTrue(bridge.decks[0].reverse)
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { up() }
        assertFalse(bridge.decks[0].reverse)
        // SHIFT (latch) shows the second page of 8: empty pads, assigned from their own list
        compose.onNodeWithTag("dj_shift_0").performClick()
        compose.onNodeWithTag("dj_pad_0_1").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_user_menu_fx_flanger").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("flanger", g.dj.customPadId(0, 9))
        assertEquals("the first page keeps its pad 2 empty", "", g.dj.customPadId(0, 1))
        compose.onNodeWithTag("dj_pad_0_1").performTouchInput { down(center); up() }  // an assigned effect: fires (no list)
        assertTrue(g.dj.quickFxActive(0, "flanger"))
        compose.onNodeWithTag("dj_pad_0_1").performTouchInput { down(center); up() }
        assertFalse(g.dj.quickFxActive(0, "flanger"))
        compose.onNodeWithTag("dj_shift_0").performClick()  // latch off: back to the first page
        // EDIT: tap the MEUS tab again, then even an assigned pad opens its list instead of firing
        padMode(0, "MEUS")
        compose.onAllNodesWithText("EDIT", useUnmergedTree = true)[0].assertExists()
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        assertFalse("EDIT: REV did not fire", bridge.decks[0].reverse)
        compose.onNodeWithTag("dj_user_menu_empty").performClick()
        compose.waitForIdle()
        assertEquals("", g.dj.customPadId(0, 0))
    }

    @Test fun samplerPadsNeverFireWithoutATouch() {
        val g = graph(tracks)
        engineRunning()
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val nav = MutableStateFlow<Tab?>(Tab.DJ)
        restore.setContent { FxTheme { AppRoot(g, actions, nav) } }
        compose.waitForIdle()
        loadBoth(g)
        padMode(0, "SMPL"); padMode(1, "SMPL")
        drums.calls.clear()
        // recompositions from engine updates, mixer moves and state restoration must not trigger anything
        repeat(20) { bridge.decks[0].pos += 0.5; g.dj.poll(); g.dj.setFader(1, 0.5f + it * 0.01f); compose.waitForIdle() }
        restore.emulateSavedInstanceStateRestore()  // rotation / process-kept restore: SMPL mode comes back
        compose.waitForIdle()
        compose.onAllNodesWithText("SMPL", useUnmergedTree = true)[0].assertExists()
        repeat(5) { g.dj.poll(); compose.waitForIdle() }
        // panels over the pads swallow touches
        compose.onNodeWithTag("dj_panel").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("dj_pad_0_0").performTouchInput { down(center); up() }
        compose.onNodeWithTag("dj_pad_1_5").performTouchInput { down(center); up() }
        assertTrue("no involuntary drum hit: ${drums.calls}", drums.calls.none { it.startsWith("trigger") })
        assertTrue(bridge.commands.none { it.second == DjCmd.PLAY })
    }

    @Test fun panelsEditEffectsGridAndSampler() {
        val g = graph(tracks)
        engineRunning()
        render(g)
        loadBoth(g)
        compose.onNodeWithTag("dj_panel").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("dj_panel_fx").assertExists()
        compose.onNodeWithTag("dj_fx_slot_2_0").performClick()  // master slot 1
        compose.waitForIdle()
        compose.onNodeWithTag("dj_fx_pick_echo").performClick()
        compose.waitForIdle()
        assertEquals(g.dj.fxCatalog!!.def("echo")!!.slot, bridge.fx[100 to 0])
        compose.onNodeWithTag("dj_fx_on_2_0").performClick()
        compose.waitForIdle()
        assertTrue(bridge.fxOn[100 to 0]!!)
        // beat grid tab: x2, 1 here
        compose.onNodeWithTag("dj_tab_grid").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("×2")[0].performClick()
        compose.waitForIdle()
        assertEquals(248f, g.dj.entry(tracks.library[0].id)!!.bpm, 0.01f)
        bridge.decks[0].pos = 9.0
        compose.onNodeWithTag("dj_grid_down_0").performClick()
        compose.waitForIdle()
        val bar = 4 * 60.0 / 248.0
        assertEquals(9.0 % bar, g.dj.entry(tracks.library[0].id)!!.firstBeat, 1e-6)
        // sampler tab: quantize 1/4
        compose.onNodeWithTag("dj_tab_sampler").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("dj_smp_q_3").performClick()
        compose.waitForIdle()
        assertEquals(3, g.dj.state.value.sampler.quantize)
        compose.onNodeWithTag("dj_panel_close").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("dj_panel_fx").assertDoesNotExist()
    }

    @Test fun screenshotPanels() {
        val g = graph(tracks)
        engineRunning()
        g.dj.load(0, tracks.library[0].id); g.dj.load(1, tracks.library[1].id)
        val t0 = System.currentTimeMillis()
        while (g.dj.loads.value.any { it.decoding } && System.currentTimeMillis() - t0 < 15_000) Thread.sleep(20)
        g.dj.setFxEffect(0, 0, "drum_delay"); g.dj.setFxEnabled(0, 0, true)
        g.dj.setFxEffect(0, 1, "flanger"); g.dj.setFxBeats(0, 1, 2f)
        g.dj.setFxEffect(com.fxstudio.app.state.DjFx.MASTER, 0, "hall_reverb"); g.dj.setFxEnabled(com.fxstudio.app.state.DjFx.MASTER, 0, true)
        g.dj.setFxEffect(1, 0, "filter_sweep")
        render(g)
        compose.onNodeWithTag("dj_panel").performClick()
        shot("32-dj-efeitos")
        compose.onNodeWithTag("dj_tab_sampler").performClick()
        shot("33-dj-sampler")
        compose.onNodeWithTag("dj_tab_grid").performClick()
        shot("34-dj-bpm-grade")
        compose.onNodeWithTag("dj_tab_rec").performClick()
        shot("35-dj-gravacoes")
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
        g.dj.setSync(1, true)
        g.dj.poll()
        render(g)
        shot("30-dj-mode")
        compose.onNodeWithTag("dj_library").performClick()
        shot("31-dj-biblioteca")
    }
}
