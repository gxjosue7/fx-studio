package com.fxstudio.app

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.audio.RuntimeState
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.state.DjCueRouting
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjParam
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.studio.SoundPreview
import com.fxstudio.app.ui.AppRoot
import com.fxstudio.app.ui.Tab
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.FxTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Work started on Dispatchers.IO resumes on the main looper: run it (Robolectric's looper is paused) until [cond]. */
internal fun pumpUntil(timeoutMs: Long = 10_000, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!cond() && System.currentTimeMillis() < end) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }
}

/** Estúdio tab (phone portrait) with fake engines: remix flow, sound browser, previews. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h873dp-xxhdpi")
class StudioUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val outDir = File("build/screenshots").apply { mkdirs() }
    private val dj = FakeDjBridge { System.nanoTime() }
    private val studio = FakeStudioBridge()
    private val started = mutableListOf<SourceKind>()
    private val actions = UiActions({ started += it }, {}, { it(false) }, {}, {}, {})
    private class CountingPreview : SoundPreview { var plays = 0; override fun play(data: FloatArray, frames: Int, sampleRate: Int) { plays++ } }
    private val preview = CountingPreview()

    private fun graph(): AppGraph {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val uri = "content://docs/remix.mp3"
        val e = DjTrackEntry(DjLibrary.idFor(uri), uri, "Batida de Teste", "DJ Lua", "", 30_000L, bpm = 128f, firstBeat = 0.1,
            analysisVersion = com.fxstudio.app.state.DjController.ANALYSIS_VERSION, key = 21)
        DjStore(File(app.filesDir, "dj.json"), null).save(DjState(library = listOf(e)))
        File(app.filesDir, "sounds.json").delete()
        File(app.filesDir, "stems").deleteRecursively()
        return AppGraph(app, loadCatalog(), loadPads(), loadDrums(), drumBridgeOverride = FakeDrumBridge(), djBridgeOverride = dj,
            djDecoderOverride = FakeDecoder(frames = 44100 * 30, music = true), djLibraryOverride = FakeLibrary(),
            studioBridgeOverride = studio, previewOverride = preview)
    }

    @After fun reset() = AudioRuntime.update(RuntimeState())

    private fun shot(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun remixFlowFromTheLibraryToReplacedDrums() {
        val g = graph()
        g.requestStudioEngineHandler = { started += SourceKind.STUDIO }  // what MainActivity registers
        compose.setContent { FxTheme { AppRoot(g, actions, MutableStateFlow(Tab.STUDIO)) } }
        compose.waitForIdle()
        compose.onNodeWithTag("studio_screen").assertExists()
        assertTrue(g.studioVisible.value)
        compose.onNodeWithTag("remix_pick").performClick()
        compose.onNodeWithText("Batida de Teste · 128 BPM").performClick()
        pumpUntil { g.remix.state.value.let { it.trackId != null && !it.preparing } }
        try { compose.waitUntil(10_000) { g.remix.state.value.let { it.trackId != null && !it.preparing } } }
        catch (t: Throwable) { throw AssertionError("remix state: ${g.remix.state.value} loads=${g.dj.loads.value}", t) }
        pumpUntil { g.remix.state.value.stemsReady }  // separation starts by itself
        compose.waitForIdle()
        assertEquals(1, studio.separations)
        compose.onNodeWithTag("remix_mute_0").performClick()
        assertEquals(1f, studio.last(com.fxstudio.app.studio.StudioBridge.R_MUTE, 0))
        compose.onNodeWithText("150").performClick()
        assertEquals(150f, g.remix.state.value.targetBpm)
        compose.onNodeWithTag("remix_replace").performClick()
        assertTrue(g.remix.state.value.replaceDrums)
        assertEquals(1f, studio.last(com.fxstudio.app.studio.StudioBridge.R_DRUMS))
        compose.onNodeWithTag("remix_play").performClick()
        assertEquals("pressing play starts the Studio engine", listOf(SourceKind.STUDIO), started)
        shot("40_studio_remix")
        g.remix.close()
    }

    @Test fun soundBrowserSearchesPreviewsAndFilters() {
        val g = graph()
        compose.setContent { FxTheme { AppRoot(g, actions, MutableStateFlow(Tab.STUDIO)) } }
        compose.waitForIdle()
        compose.onNodeWithTag("studio_tab_sounds").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag("sound_row").fetchSemanticsNodes().isNotEmpty())
        shot("41_studio_sounds")
        compose.onNodeWithTag("sounds_search").performTextInput("funk kick")
        compose.waitForIdle()
        assertEquals(2, compose.onAllNodesWithTag("sound_row").fetchSemanticsNodes().size)
        g.sounds.preview(g.sounds.results().first())
        pumpUntil { preview.plays == 1 }
        assertEquals(1, preview.plays)
        assertTrue(studio.renders.isNotEmpty())
    }
}

/** DJ Mode panels added in 1.4 (landscape): headphone cue routing, MIDI, loops. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w873dp-h393dp-land-xxhdpi")
class DjNewPanelsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val outDir = File("build/screenshots").apply { mkdirs() }
    private val dj = FakeDjBridge { System.nanoTime() }
    private val studio = FakeStudioBridge()
    private val actions = UiActions({}, {}, { it(false) }, {}, {}, {})

    @After fun reset() = AudioRuntime.update(RuntimeState())

    private fun shot(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun cueMidiAndLoopPanels() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "dj.json").delete()
        val g = AppGraph(app, loadCatalog(), loadPads(), loadDrums(), drumBridgeOverride = FakeDrumBridge(), djBridgeOverride = dj,
            djDecoderOverride = FakeDecoder(), djLibraryOverride = FakeLibrary(), studioBridgeOverride = studio)
        AudioRuntime.update(RuntimeState(running = true, source = SourceKind.DJ))
        compose.setContent { FxTheme { AppRoot(g, actions, MutableStateFlow(Tab.DJ)) } }
        compose.waitForIdle()
        // per-channel headphone cue key
        compose.onNodeWithTag("dj_pfl_1").performClick()
        assertEquals(1f, dj.params[1 to DjParam.PFL])
        compose.onNodeWithTag("dj_panel").performClick()
        compose.onNodeWithTag("dj_tab_cue").performClick()
        compose.onNodeWithTag("dj_cue_split").performClick()
        assertEquals(DjCueRouting.SPLIT.toFloat(), dj.globals[DjParam.G_CUE_MODE])
        compose.onNodeWithTag("dj_cue_multi").performClick()
        assertEquals("no 4-channel USB device in the test: back to OFF", DjCueRouting.OFF.toFloat(), dj.globals[DjParam.G_CUE_MODE])
        shot("36_dj_cue")
        compose.onNodeWithTag("dj_tab_midi").performClick()
        compose.onNodeWithTag("midi_t_PLAY_0_0").performClick()
        assertEquals(com.fxstudio.app.midi.MidiAction.PLAY, g.midi.learning.value?.action)
        g.midi.onMessage(com.fxstudio.app.midi.MidiMsg(com.fxstudio.app.midi.MidiMsg.NOTE_ON, 0, 11, 127))
        compose.waitForIdle()
        compose.onNodeWithText("nota 11 ch1").assertExists()
        shot("37_dj_midi")
        compose.onNodeWithTag("dj_tab_loops").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("dj_loop_0").assertExists()
        g.sounds.loadLoop(g.sounds.results(com.fxstudio.app.studio.SoundFilter(category = com.fxstudio.app.studio.SoundKind.Category.LOOPS)).first(), 0)
        pumpUntil { g.sounds.loops.value[0].itemId != null }
        compose.waitForIdle()
        compose.onNodeWithTag("dj_loop_play_0").performClick()
        assertEquals(0, studio.loopPlays.single().first)
        shot("38_dj_loops")
    }

    @Test fun perfAndSoundFxPadsAndPanels() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "dj.json").delete()
        File(app.filesDir, "sfx.json").delete()
        val uri = "content://docs/p.mp3"
        val e = DjTrackEntry(DjLibrary.idFor(uri), uri, "Perf", "", "", 30_000L, bpm = 130f, analysisVersion = com.fxstudio.app.state.DjController.ANALYSIS_VERSION)
        DjStore(File(app.filesDir, "dj.json"), null).save(DjState(library = listOf(e), loaded = listOf(e.id, null)))
        val g = AppGraph(app, loadCatalog(), loadPads(), loadDrums(), drumBridgeOverride = FakeDrumBridge(), djBridgeOverride = dj,
            djDecoderOverride = FakeDecoder(), djLibraryOverride = FakeLibrary(), studioBridgeOverride = studio)
        AudioRuntime.update(RuntimeState(running = true, source = SourceKind.DJ))
        compose.setContent { FxTheme { AppRoot(g, actions, MutableStateFlow(Tab.DJ)) } }
        pumpUntil { g.dj.loads.value[0].trackId != null && !g.dj.loads.value[0].decoding }
        compose.waitForIdle()
        // PERF pads on deck A: BACKSPIN on pad 2 by default
        compose.onAllNodesWithText("PERF")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("BACKSPIN").assertExists()
        compose.onNodeWithTag("dj_pad_0_1").performClick()
        assertTrue(dj.perfCmds.contains(Triple(0, com.fxstudio.app.state.DjPerf.DEFAULT_PADS[1], true)))
        shot("39_dj_perf_pads")
        // SFX pads: deck A shows pads 1–8 of the current bank (FUNK SUBMUNDO), deck B 9–16
        compose.onAllNodesWithText("SFX")[0].performClick()
        compose.onAllNodesWithText("SFX")[1].performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("dj_pad_1_0").performClick()
        compose.onNodeWithTag("dj_pad_0_0").performClick()
        assertEquals(listOf(8, 0), studio.sfxTriggers.filter { it == 8 || it == 0 })
        // panels
        compose.onNodeWithTag("dj_panel").performClick()
        compose.onNodeWithTag("dj_tab_sfx").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("sfx_bank_mandelao").performClick()
        assertEquals("mandelao", g.sfx.state.value.current)
        compose.onNodeWithTag("sfx_pad_3").performClick()
        compose.onNodeWithTag("sfx_stop_all").performClick()
        assertTrue(studio.sfxStops >= 1)
        shot("42_dj_sound_fx")
        compose.onNodeWithTag("sfx_browse").performClick()
        compose.waitForIdle()
        shot("43_dj_sound_fx_catalog")
        compose.onNodeWithTag("dj_tab_perf").performClick()
        compose.onNodeWithTag("perf_latch").performClick()
        assertTrue(g.dj.state.value.perfLatch)
        shot("44_dj_performance")
    }

    /**
     * Regression (1.5.0/1.5.1 crash on the phone): with the real Sound FX catalog the bank's sounds are
     * rendered while the AppGraph is being built; a lambda read a property declared further down (null).
     */
    @Test fun startupLoadsTheSoundFxBankWithoutCrashing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "sfx.json").delete()
        val bank = com.fxstudio.app.studio.SfxFactoryBanks.all.first()
        studio.sfxCatalogText = bank.pads.mapNotNull { it.sound?.removePrefix("sfx_") }.joinToString("\n") { "$it|$it|funk|0" }
        val g = AppGraph(app, loadCatalog(), loadPads(), loadDrums(), drumBridgeOverride = FakeDrumBridge(), djBridgeOverride = dj,
            djDecoderOverride = FakeDecoder(), djLibraryOverride = FakeLibrary(), studioBridgeOverride = studio)
        pumpUntil { studio.sfxLoads.count { it.value > 0 } == 16 }
        assertEquals("all 16 pads of ${bank.name} loaded at startup", 16, studio.sfxLoads.count { it.value > 0 })
        assertEquals(bank.id, g.sfx.state.value.current)
    }
}
