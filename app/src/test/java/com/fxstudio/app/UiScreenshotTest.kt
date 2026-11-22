package com.fxstudio.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.hasText
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.fxstudio.app.ui.EffectSheetContent
import com.fxstudio.app.ui.theme.Fx
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.ui.AppRoot
import com.fxstudio.app.ui.Tab
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.FxTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real Compose UI (no device needed) and saves PNG screenshots to
 * app/build/screenshots/. It also proves every screen composes without crashing.
 * Redmi Note 13 4G: 1080×2400 px, ~393×873 dp.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h873dp-xxhdpi")
class UiScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val outDir = File("build/screenshots").apply { mkdirs() }
    private val actions = UiActions({}, {}, { it(false) }, {}, {}, {})

    private fun graph(): AppGraph {
        val g = AppGraph(ApplicationProvider.getApplicationContext(), loadCatalog(), loadPads(), loadDrums())
        g.controller.toggle("echo")
        g.controller.toggle("hall_reverb")
        g.controller.toggle("flanger")
        g.controller.toggle("low_pass")
        g.controller.toggleFavorite("echo")
        g.controller.toggleFavorite("tape_stop")
        g.controller.toggleFavorite("dj_filter")
        g.controller.setMode("tape_stop", ActivationMode.HOLD)
        return g
    }

    /** Draws the activity's root view into a bitmap (Robolectric native graphics). */
    private fun shot(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bmp.width > 0 && bmp.height > 0)
    }

    private fun processGraph(): AppGraph = graph().also {
        it.controller.updateSettings { s -> s.copy(appMode = com.fxstudio.app.state.AppMode.PROCESS) }
    }

    private fun render(tab: Tab?, g: AppGraph = graph()) {
        val nav = MutableStateFlow(tab)
        compose.setContent { FxTheme { AppRoot(g, actions, nav) } }
    }

    @Test fun independent() { render(Tab.RACK); shot("00-modo-independente") }

    @Config(qualifiers = "w393dp-h2600dp-xxhdpi")
    @Test fun independentFull() { render(Tab.RACK); shot("00b-modo-independente-longa") }

    @Config(qualifiers = "w393dp-h1300dp-xxhdpi")
    @Test fun padSheetEffect() {
        val g = graph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Panel)) { com.fxstudio.app.ui.PadSheetContent(g, "echo") } } }
        shot("00c-pad-echo")
    }

    @Config(qualifiers = "w393dp-h1000dp-xxhdpi")
    @Test fun padSheetSound() {
        val g = graph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Panel)) { com.fxstudio.app.ui.PadSheetContent(g, "src:explosion") } } }
        shot("00d-pad-explosion")
    }

    private fun drumGraph(): AppGraph = graph().also { g ->
        g.drums.selectKit("trap")
        g.drums.loadPattern("trap")
        g.drums.updatePad(0) { it.copy(noteFx = com.fxstudio.app.state.NoteFx.ROLL) }
    }

    @Test fun drumPadsAllInstrumentsPlaying() {
        val g = graph()
        g.drums.selectKit("all")
        g.drums.play()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Bg)) { com.fxstudio.app.ui.IndependentScreen(g, actions, com.fxstudio.app.ui.IndSection.DRUMS) } } }
        shot("08b-drum-pads-45-tocando")
    }

    @Test fun drumPads() {
        val g = drumGraph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Bg)) { com.fxstudio.app.ui.IndependentScreen(g, actions, com.fxstudio.app.ui.IndSection.DRUMS) } } }
        shot("08-drum-pads")
    }

    @Config(qualifiers = "w393dp-h2100dp-xxhdpi")
    @Test fun drumMachine() {
        val g = drumGraph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Bg)) { com.fxstudio.app.ui.IndependentScreen(g, actions, com.fxstudio.app.ui.IndSection.MACHINE) } } }
        shot("09-drum-machine")
    }

    @Config(qualifiers = "w393dp-h2600dp-xxhdpi")
    @Test fun drumKits() {
        val g = drumGraph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Bg)) { com.fxstudio.app.ui.IndependentScreen(g, actions, com.fxstudio.app.ui.IndSection.KITS) } } }
        shot("10-kits")
    }

    @Config(qualifiers = "w393dp-h2600dp-xxhdpi")
    @Test fun drumPadSheet() {
        val g = drumGraph()
        g.drums.setSlotEffect(com.fxstudio.app.state.SlotTarget.Pad(2), 0, "drum_comp")
        g.drums.setSlotEffect(com.fxstudio.app.state.SlotTarget.Pad(2), 1, "drum_reverb")
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Panel)) { com.fxstudio.app.ui.DrumPadSheetContent(g, actions, 2) } } }
        shot("11-drum-pad-config")
    }

    @Test fun rack() { render(Tab.RACK, processGraph()); shot("01-rack") }

    @Config(qualifiers = "w393dp-h2600dp-xxhdpi")
    @Test fun rackFull() { render(Tab.RACK, processGraph()); shot("02-rack-longa") }

    @Config(qualifiers = "w393dp-h1150dp-xxhdpi")
    @Test fun effectSheet() {
        val g = graph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Panel)) { EffectSheetContent(g, g.controller.def("echo")!!) } } }
        shot("03-parametros-echo")
    }

    @Config(qualifiers = "w393dp-h1150dp-xxhdpi")
    @Test fun effectSheetPhaser() {
        val g = graph()
        compose.setContent { FxTheme { Box(Modifier.background(Fx.Panel)) { EffectSheetContent(g, g.controller.def("auto_filter")!!) } } }
        shot("03b-parametros-auto-filter")
    }

    @Test fun presets() { render(Tab.PRESETS); shot("04-presets") }

    @Test fun direct() { render(Tab.DIRECT); shot("05-direto") }

    @Config(qualifiers = "w393dp-h1700dp-xxhdpi")
    @Test fun labModeB() {
        val g = graph()
        g.lab.newRun(com.fxstudio.app.validation.LabMode.B_REPLACE)
        render(Tab.LAB, g)
        compose.onNode(hasText("B")).performClick()
        compose.waitForIdle()
        shot("06-validacao-modo-b")
    }

    @Config(qualifiers = "w393dp-h2400dp-xxhdpi")
    @Test fun labModeD() {
        val g = graph()
        g.lab.newRun(com.fxstudio.app.validation.LabMode.D_DRUMS)
        render(Tab.LAB, g)
        compose.onNode(hasText("D")).performClick()
        compose.waitForIdle()
        shot("12-validacao-modo-d")
    }

    @Config(qualifiers = "w393dp-h2600dp-xxhdpi")
    @Test fun labModeJ() {
        val g = graph()
        g.lab.newRun(com.fxstudio.app.validation.LabMode.J_DJ)
        render(Tab.LAB, g)
        compose.onNode(hasText("J")).performClick()
        compose.waitForIdle()
        // steps executed without a device engine: none may pass (no simulated success)
        // off the main thread (as in the app); waitUntil keeps the Robolectric main looper turning for withContext(Main)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            g.lab.execute("prep"); g.lab.execute("dj_selftest"); g.lab.execute("dj_live")
        }
        compose.waitUntil(30_000) { g.lab.run.value?.steps?.containsKey("dj_live") == true }
        val st = g.lab.run.value!!.steps
        assertTrue(st["dj_selftest"]!!.verdict == com.fxstudio.app.validation.Verdict.SKIPPED)
        assertTrue(st["dj_live"]!!.verdict == com.fxstudio.app.validation.Verdict.FAIL)
        val report = g.lab.report(g.lab.run.value!!, g.catalog)
        assertTrue(report.contains("Etapas automáticas") && report.contains("Etapas físicas") && report.contains("NÃO EXECUTADO"))
        compose.waitForIdle()
        shot("13-validacao-modo-j")
    }

    @Test fun labMatrix() {
        render(Tab.LAB)
        compose.onNode(hasText("Matriz")).performClick()
        shot("07-matriz")
    }
}
