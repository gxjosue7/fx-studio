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
    @Test fun revLivesOnTheEighthFxPadAndSurvivesSaving() = runTest {
        val dj = controller()
        assertEquals("REV is the default 8th FX pad", DjFx.REV, dj.quickFxId(0, 7))
        assertEquals("REV", dj.quickFxLabel(DjFx.REV))
        dj.quickFx(0, DjFx.REV)  // not a switch on an effect slot: nothing is turned on
        assertFalse(dj.quickFxActive(0, DjFx.REV))
        dj.setQuickFx(1, 3, DjFx.REV)  // any pad can hold it (SHIFT + pad menu)
        assertEquals(DjFx.REV, dj.quickFxId(1, 3))
        assertEquals(DjFx.REV, DjController(bridge, DjStore.decode(DjStore.encode(dj.state.value)), {}, FakeDecoder(), FakeLibrary(), DjCache(File(dir, "c2")), this,
            io = StandardTestDispatcher(testScheduler), fxCatalog = fxCat).quickFxId(1, 3))
    }

    @Test fun anOldSavedEighthPadThatIsStillBrakeBecomesRevOnce() = runTest {
        val old = DjState(quickFx = listOf(List(8) { DjFx.QUICK[it].first }.toMutableList().also { it[7] = "tape_stop" }, List(8) { DjFx.QUICK[it].first }.toMutableList().also { it[7] = "stutter" }))
        val dj = controller(old)
        assertEquals("the old default 8th pad is replaced by REV", DjFx.REV, dj.quickFxId(0, 7))
        assertEquals("a pad the user chose is kept", "stutter", dj.quickFxId(1, 7))
        // migrated state is marked: choosing BRAKE on pad 8 afterwards sticks
        dj.setQuickFx(0, 7, "tape_stop")
        val dj2 = controller(DjStore.decode(DjStore.encode(dj.state.value)))
        assertEquals("tape_stop", dj2.quickFxId(0, 7))
    }

    @Test fun midiFxPadOnRevReversesWhileHeld() = runTest {
        val dj = controller()
        val ports = object : MidiPorts {
            override val devices: StateFlow<List<MidiDeviceInfo>> = MutableStateFlow(emptyList())
            override val scanning: StateFlow<Boolean> = MutableStateFlow(false)
        }
        val midi = MidiController(dj, MidiMap(), {}, ports)
        midi.learn(MidiTarget(MidiAction.FX_PAD, 0, 7))
        bridge.commands.clear()
        midi.onBytes("c", byteArrayOf(0x90.toByte(), 41, 127), 0, 3)
        midi.onBytes("c", byteArrayOf(0x80.toByte(), 41, 0), 0, 3)
        // no track on the deck: the press is ignored (as for the old ROLL pad), the release always reaches the engine
        assertTrue("REV is momentary: the release ends the reverse", bridge.commands.any { it.second == com.fxstudio.app.state.DjCmd.REVERSE && it.third == 0.0 })
        assertFalse("and nothing was switched on as an effect", dj.quickFxActive(0, DjFx.REV))
    }

    @Test fun fxPadsBlinkOnlyWhileTheEffectReallyRuns() {
        // an effect: only when it is on AND the deck is playing
        assertTrue(com.fxstudio.app.ui.fxPadBlinking(isMomentary = false, momentaryActive = false, effectOn = true, deckPlaying = true))
        assertFalse("on but nothing plays through it", com.fxstudio.app.ui.fxPadBlinking(false, false, true, false))
        assertFalse("off: stops blinking", com.fxstudio.app.ui.fxPadBlinking(false, false, false, true))
        // REV: only while reversing, whatever the effect flags say
        assertTrue(com.fxstudio.app.ui.fxPadBlinking(true, true, false, false))
        assertFalse("released: stops blinking", com.fxstudio.app.ui.fxPadBlinking(true, false, true, true))
    }
    @Test fun freeBankStartsEmptyAndKeepsWhatEachDeckGets() = runTest {
        val dj = controller()
        assertTrue("every pad of both decks starts empty", (0..1).all { d -> (0 until 8).all { dj.customPadId(d, it) == "" } })
        dj.setCustomPad(0, 0, "flanger")
        dj.setCustomPad(0, 1, DjFx.REV)
        dj.setCustomPad(0, 2, DjController.PERF_PREFIX + "7")       // Backspin
        dj.setCustomPad(1, 0, "phaser")                              // deck B has its own pads
        assertEquals("flanger", dj.customPadId(0, 0)); assertEquals(DjFx.REV, dj.customPadId(0, 1)); assertEquals("perf:7", dj.customPadId(0, 2))
        assertEquals("phaser", dj.customPadId(1, 0)); assertEquals("", dj.customPadId(1, 1))
        assertEquals(7, dj.customPerfId("perf:7")); assertEquals(-1, dj.customPerfId("flanger")); assertEquals(-1, dj.customPerfId("perf:999"))
        // nonsense is refused and the pad keeps what it had
        dj.setCustomPad(0, 0, "no_such_effect"); dj.setCustomPad(0, 0, "perf:999"); dj.setCustomPad(0, 16, "flanger"); dj.setCustomPad(5, 0, "flanger")
        assertEquals("flanger", dj.customPadId(0, 0))
        // saved and restored; an old dj.json has the bank empty
        val back = controller(DjStore.decode(DjStore.encode(dj.state.value)))
        assertEquals("flanger", back.customPadId(0, 0)); assertEquals("perf:7", back.customPadId(0, 2)); assertEquals("phaser", back.customPadId(1, 0))
        assertEquals("", controller(DjStore.decode("{}")).customPadId(0, 0))
        // leaving the pad switches the effect off; clearing a deck empties its 8 pads and leaves the other deck alone
        dj.setCustomPad(0, 4, "stutter")
        dj.quickFx(0, "stutter")
        assertTrue(dj.quickFxActive(0, "stutter"))
        dj.setCustomPad(0, 4, "")
        assertFalse("the effect that left the pad is off", dj.quickFxActive(0, "stutter"))
        // a second page of 8 (SHIFT in the app): pads 9-16, empty until used
        assertTrue((8 until 16).all { dj.customPadId(0, it) == "" })
        dj.setCustomPad(0, 8, "vinyl"); dj.setCustomPad(0, 15, DjFx.REV)
        assertEquals("vinyl", dj.customPadId(0, 8)); assertEquals(DjFx.REV, dj.customPadId(0, 15))
        assertEquals("the second page survives saving", "vinyl", controller(DjStore.decode(DjStore.encode(dj.state.value))).customPadId(0, 8))
        dj.setCustomPad(0, 3, "stutter")
        dj.clearCustomPads(0)
        assertTrue("clearing empties both pages", (0 until 16).all { dj.customPadId(0, it) == "" })
        assertEquals("phaser", dj.customPadId(1, 0))
    }
}
