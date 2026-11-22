package com.fxstudio.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeRight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import com.fxstudio.app.ui.IndSection
import com.fxstudio.app.ui.IndependentScreen
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.Fx
import com.fxstudio.app.ui.theme.FxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * UI-level guard against involuntary drum triggers: entering screens, switching sections, loading
 * kits/patterns, recompositions and scroll gestures must never reach trigger/perform/play.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h873dp-xxhdpi")
class DrumInvoluntaryTriggerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val actions = UiActions({}, {}, { it(false) }, {}, {}, {})
    private lateinit var bridge: FakeDrumBridge
    private lateinit var graph: AppGraph

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        File(ctx.filesDir, "drums.json").delete()
        bridge = FakeDrumBridge()
        graph = AppGraph(ctx, loadCatalog(), loadPads(), loadDrums(), bridge)
    }

    private fun playCalls() = bridge.calls.filter {
        it.startsWith("trigger:") || it.startsWith("perform:") || (it == "global:${graph.drumCatalog.global("playing")}" && bridge.globals[graph.drumCatalog.global("playing")] == 1f)
    }

    private fun show(section: IndSection) {
        compose.setContent { FxTheme { Box(Modifier.fillMaxSize().background(Fx.Bg)) { IndependentScreen(graph, actions, section) } } }
        compose.waitForIdle()
    }

    @Test fun enteringSectionsAndLoadingKitsNeverTriggers() {
        show(IndSection.DRUMS)
        for (k in graph.drums.state.value.kits) {
            compose.runOnIdle { graph.drums.selectKit(k.id) }
            compose.waitForIdle()
        }
        compose.onNodeWithText("DRUM MACHINE").performClick()
        compose.waitForIdle()
        for (p in graph.drums.state.value.patterns) {
            compose.runOnIdle { graph.drums.loadPattern(p.id) }
            compose.waitForIdle()
        }
        compose.onNodeWithText("KITS").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("DRUM PADS").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("FX PADS").performClick()
        compose.waitForIdle()
        // engine snapshots arriving (levels / trigger counters / steps) only recompose
        compose.onNodeWithText("DRUM PADS").performClick()
        compose.waitForIdle()
        assertEquals("no trigger/perform/play without a user action: ${playCalls()}", 0, playCalls().size)
    }

    @Test fun verticalScrollOverSlidersDoesNotChangeThem() {
        show(IndSection.MACHINE)
        val before = graph.drums.state.value.seq
        // scroll the screen with the finger starting on each slider of the transport panel
        compose.onAllNodesWithTag("fxslider").fetchSemanticsNodes().indices.forEach { i ->
            runCatching { compose.onAllNodesWithTag("fxslider")[i].performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX + 6f, centerY - 300f), 250) } }
            compose.waitForIdle()
        }
        val after = graph.drums.state.value.seq
        assertEquals("random percussion changed by a vertical scroll", before.randomPerc, after.randomPerc, 0f)
        assertEquals("BPM changed by a vertical scroll", before.bpm, after.bpm, 0f)
        assertEquals("swing changed by a vertical scroll", before.swing, after.swing, 0f)
        assertEquals("humanize changed by a vertical scroll", before.humanize, after.humanize, 0f)
    }

    @Test fun padGridDoesNotScrollUnderTheFinger() {
        show(IndSection.DRUMS)
        val pad = compose.onAllNodesWithTag("drumpad")[0]
        val top0 = pad.fetchSemanticsNode().boundsInRoot.top
        val n0 = bridge.calls.count { it.startsWith("trigger:") }
        // a deliberate touch is one hit, wherever the finger then moves...
        pad.performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(n0 + 1, bridge.calls.count { it.startsWith("trigger:") })
        // ...and the grid stays still, so nobody has to drag over pads to reach other pads
        val top1 = compose.onAllNodesWithTag("drumpad")[0].fetchSemanticsNode().boundsInRoot.top
        assertEquals("pad grid moved under the finger", top0, top1, 0.5f)
    }

    @Test fun horizontalDragStillMovesSliders() {
        show(IndSection.MACHINE)
        val before = graph.drums.state.value.seq.bpm
        compose.onAllNodesWithTag("fxslider")[0].performTouchInput { swipeRight(startX = left + 10f, endX = right - 10f) }
        compose.waitForIdle()
        assertTrue("BPM slider must still follow a horizontal drag", graph.drums.state.value.seq.bpm > before + 50f)
    }

    @Test fun heldRetriggerPadIsReleasedWhenItLeavesTheScreen() {
        compose.runOnIdle { graph.drums.selectKit("trap") }
        val hh = graph.drums.pads.indexOfFirst { it.mode == com.fxstudio.app.state.DrumPadMode.RETRIGGER }
        assertTrue(hh >= 0)
        var visible by mutableStateOf(true)
        compose.setContent { FxTheme { Box(Modifier.fillMaxSize().background(Fx.Bg)) { if (visible) IndependentScreen(graph, actions, IndSection.DRUMS) } } }
        compose.waitForIdle()
        compose.onAllNodesWithTag("drumpad")[hh].performTouchInput { down(center) }  // finger stays down
        compose.waitForIdle()
        assertTrue(bridge.calls.contains("trigger:$hh:${bridge.calls.last { it.startsWith("trigger:$hh:") }.substringAfterLast(":")}"))
        visible = false                                                                 // screen changes while held
        compose.waitForIdle()
        assertTrue("lost finger must still release the Retrigger pad: ${bridge.calls.takeLast(5)}", bridge.calls.contains("release:$hh"))
    }
}
