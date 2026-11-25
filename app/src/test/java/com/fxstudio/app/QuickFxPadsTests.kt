package com.fxstudio.app

import com.fxstudio.app.midi.MidiAction
import com.fxstudio.app.midi.MidiController
import com.fxstudio.app.midi.MidiDeviceInfo
import com.fxstudio.app.midi.MidiMap
import com.fxstudio.app.midi.MidiPorts
import com.fxstudio.app.midi.MidiTarget
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjFx
import com.fxstudio.app.state.DjFxCatalog
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The 8 FX pads of each deck can hold any effect, chosen per deck, saved, and playable from MIDI. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickFxPadsTests {
    private val bridge = FakeDjBridge { 1_000_000_000L }
    private val dir: File = Files.createTempDirectory("qfx").toFile()
    private val fxCat = DjFxCatalog(loadCatalog(), loadDrums())

    private fun TestScope.controller(s: DjState = DjState()) = DjController(bridge, s, {}, FakeDecoder(), FakeLibrary(), DjCache(File(dir, "c")), this,
        io = StandardTestDispatcher(testScheduler), fxCatalog = fxCat)

    @Test fun perDeckChoiceIsSavedAndPlayed() = runTest {
        val dj = controller()
        assertEquals("defaults", DjFx.QUICK.map { it.first }, (0 until 8).map { dj.quickFxId(0, it) })
        assertEquals("ECHO", dj.quickFxLabel(dj.quickFxId(1, 0)))
        dj.setQuickFx(0, 2, "vinyl")
        dj.setQuickFx(1, 7, "stutter")
        assertEquals("vinyl", dj.quickFxId(0, 2))
        assertEquals("deck B keeps its own pad 3", DjFx.QUICK[2].first, dj.quickFxId(1, 2))
        assertEquals("stutter", dj.quickFxId(1, 7))
        assertEquals("VINYL EF", dj.quickFxLabel("vinyl"))
        dj.quickFx(0, dj.quickFxId(0, 2))
        assertTrue(dj.quickFxActive(0, "vinyl"))
        // replacing an active pad switches the old effect off
        dj.setQuickFx(0, 2, "phaser")
        assertFalse(dj.quickFxActive(0, "vinyl"))
        dj.setQuickFx(0, 3, "no_such_effect")
        assertEquals(DjFx.QUICK[3].first, dj.quickFxId(0, 3))
        // saved and restored
        val back = DjStore.decode(DjStore.encode(dj.state.value))
        val dj2 = controller(back)
        assertEquals("phaser", dj2.quickFxId(0, 2)); assertEquals("stutter", dj2.quickFxId(1, 7))
        dj2.resetQuickFx(0)
        assertEquals(DjFx.QUICK[2].first, dj2.quickFxId(0, 2)); assertEquals("stutter", dj2.quickFxId(1, 7))
        assertEquals("an old dj.json loads with the defaults", DjFx.QUICK[0].first, controller(DjStore.decode("{}")).quickFxId(0, 0))
    }

    @Test fun midiFxPadFollowsThePadChoice() = runTest {
        val dj = controller()
        dj.setQuickFx(1, 4, "bitcrusher")
        val ports = object : MidiPorts {
            override val devices: StateFlow<List<MidiDeviceInfo>> = MutableStateFlow(emptyList())
            override val scanning: StateFlow<Boolean> = MutableStateFlow(false)
        }
        val midi = MidiController(dj, MidiMap(), {}, ports)
        midi.learn(MidiTarget(MidiAction.FX_PAD, 1, 4))
        midi.onBytes("c", byteArrayOf(0x90.toByte(), 40, 127), 0, 3)
        midi.onBytes("c", byteArrayOf(0x90.toByte(), 40, 127), 0, 3)
        assertTrue(dj.quickFxActive(1, "bitcrusher"))
        assertTrue(midi.targets.count { it.action == MidiAction.FX_PAD } == 16)
    }
}
