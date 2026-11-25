package com.fxstudio.app

import com.fxstudio.app.midi.MidiAction
import com.fxstudio.app.midi.MidiBinding
import com.fxstudio.app.midi.MidiController
import com.fxstudio.app.midi.MidiDeviceInfo
import com.fxstudio.app.midi.MidiMap
import com.fxstudio.app.midi.MidiMapper
import com.fxstudio.app.midi.MidiMsg
import com.fxstudio.app.midi.MidiParser
import com.fxstudio.app.midi.MidiPorts
import com.fxstudio.app.midi.MidiTarget
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjCmd
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjCueRouting
import com.fxstudio.app.state.DjOutputDevice
import com.fxstudio.app.state.DjOutputs
import com.fxstudio.app.state.DjParam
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class CueMidiTests {
    private val bridge = FakeDjBridge { 1_000_000_000L }
    private val dir: File = Files.createTempDirectory("cue").toFile()
    private class FakeOutputs(var list: List<DjOutputDevice>) : DjOutputs {
        val applied = mutableListOf<Pair<Int, Int>>()
        override fun devices() = list
        override fun apply(deviceId: Int, channels: Int) { applied += deviceId to channels }
    }
    private val usb4 = DjOutputDevice(17, "Interface 4x4", usb = true, bluetooth = false, channelCounts = listOf(2, 4))
    private val usb2 = DjOutputDevice(18, "Fone USB", usb = true, bluetooth = false, channelCounts = listOf(2))
    private val speaker = DjOutputDevice(2, "Alto-falante", usb = false, bluetooth = false, channelCounts = listOf(2))

    private fun TestScope.controller(outputs: DjOutputs = FakeOutputs(emptyList()), bt: Boolean = false, initial: DjState = DjState()) =
        DjController(bridge, initial, {}, FakeDecoder(), FakeLibrary(), DjCache(File(dir, "c")), this,
            io = StandardTestDispatcher(testScheduler), outputs = outputs, onBluetooth = { bt })

    // ------------------------------------------------------------------ cue routing (pure)
    @Test fun routingPlans() {
        assertEquals(DjCueRouting.OFF, DjCueRouting.plan(DjCueRouting.OFF, emptyList(), false).layout)
        val split = DjCueRouting.plan(DjCueRouting.SPLIT, emptyList(), false)
        assertEquals(DjCueRouting.SPLIT, split.layout); assertEquals(0, split.deviceId); assertEquals(2, split.channels)
        assertTrue(DjCueRouting.plan(DjCueRouting.SPLIT, emptyList(), true).note!!.contains("Bluetooth"))
        val multi = DjCueRouting.plan(DjCueRouting.MULTI, listOf(speaker, usb2, usb4), false)
        assertEquals(DjCueRouting.MULTI, multi.layout); assertEquals(17, multi.deviceId); assertEquals(4, multi.channels)
        val none = DjCueRouting.plan(DjCueRouting.MULTI, listOf(speaker, usb2), false)
        assertEquals("a 2-channel USB device is not a 4-channel interface", DjCueRouting.OFF, none.layout)
        assertNotNull(none.note)
        val unknown = DjOutputDevice(30, "USB", usb = true, bluetooth = false, channelCounts = emptyList())
        assertEquals(30, DjCueRouting.plan(DjCueRouting.MULTI, listOf(unknown), false).deviceId)
        assertTrue(DjCueRouting.describe(DjCueRouting.MULTI, 0, 2).contains("só o master"))
        assertTrue(DjCueRouting.describe(DjCueRouting.SPLIT, 1, 2).contains("SPLIT ativo"))
    }

    @Test fun cueControllerPushesEngineAndRoute() = runTest {
        val out = FakeOutputs(listOf(speaker, usb4))
        val dj = controller(out)
        dj.togglePfl(1)
        assertEquals(1f, bridge.params[1 to DjParam.PFL])
        assertTrue(dj.state.value.decks[1].pfl)
        dj.setCueMix(0.3f); dj.setCueLevel(-6f)
        assertEquals(0.3f, bridge.globals[DjParam.G_CUE_MIX]); assertEquals(-6f, bridge.globals[DjParam.G_CUE_LEVEL])
        dj.setCueMode(DjCueRouting.MULTI)
        assertEquals(2f, bridge.globals[DjParam.G_CUE_MODE]); assertEquals(17 to 4, out.applied.last())
        assertEquals(DjCueRouting.MULTI, dj.state.value.cue.mode)
        // interface unplugged: back to the default stereo output, mode OFF, user told
        out.list = listOf(speaker)
        dj.onOutputDevicesChanged()
        assertEquals(0 to 2, out.applied.last()); assertEquals(0f, bridge.globals[DjParam.G_CUE_MODE])
        assertEquals(DjCueRouting.OFF, dj.state.value.cue.mode)
        assertNotNull(dj.message.value)
        dj.setCueMode(DjCueRouting.SPLIT)
        assertEquals(1f, bridge.globals[DjParam.G_CUE_MODE]); assertEquals(0 to 2, out.applied.last())
        // persisted and restored
        val s = DjStore.decode(DjStore.encode(dj.state.value))
        assertEquals(DjCueRouting.SPLIT, s.cue.mode); assertEquals(0.3f, s.cue.mix); assertTrue(s.decks[1].pfl)
        val old = DjStore.decode("""{"crossfader":0.5}""")
        assertEquals("an old dj.json loads with the cue off", DjCueRouting.OFF, old.cue.mode)
    }

    // ------------------------------------------------------------------ MIDI parser
    private fun parse(vararg b: Int, p: MidiParser = MidiParser()): List<MidiMsg> {
        val out = mutableListOf<MidiMsg>()
        p.feed(ByteArray(b.size) { b[it].toByte() }) { out += it }
        return out
    }

    @Test fun parserHandlesRunningStatusRealtimeSysexAndSplits() {
        assertEquals(listOf(MidiMsg(MidiMsg.NOTE_ON, 0, 36, 100)), parse(0x90, 36, 100))
        assertEquals("velocity 0 = note off", MidiMsg.NOTE_OFF, parse(0x90, 36, 0)[0].kind)
        val rs = parse(0xB1, 7, 10, 7, 20, 8, 30)
        assertEquals(3, rs.size); assertEquals(1, rs[2].channel); assertEquals(8, rs[2].number); assertEquals(30, rs[2].value)
        val rt = parse(0x90, 0xF8, 40, 0xFE, 90)
        assertEquals("clock / active sensing inside a message", listOf(MidiMsg(MidiMsg.NOTE_ON, 0, 40, 90)), rt)
        assertEquals("sysex skipped", listOf(MidiMsg(MidiMsg.CC, 0, 1, 2)), parse(0xF0, 0x7E, 0x01, 0x02, 0xF7, 0xB0, 1, 2))
        assertEquals(8192, parse(0xE0, 0x00, 0x40)[0].value)
        val p = MidiParser()
        assertTrue(parse(0xB0, 5, p = p).isEmpty())
        assertEquals("a message split across packets", 64, parse(64, p = p)[0].value)
        assertTrue("data without status ignored", parse(10, 20).isEmpty())
        assertTrue("song position (system common) skipped", parse(0xF2, 1, 2).isEmpty())
    }

    // ------------------------------------------------------------------ mapper and LEARN
    @Test fun learnBindsAndReplaces() {
        val m = MidiMapper()
        val play = MidiTarget(MidiAction.PLAY, 0)
        m.learn(play)
        var learned: MidiBinding? = null
        assertTrue(m.handle(MidiMsg(MidiMsg.NOTE_ON, 0, 11, 127)) { learned = it }.isEmpty())
        assertNotNull(learned); assertNull(m.learning)
        assertTrue("release of the learned press runs nothing", m.handle(MidiMsg(MidiMsg.NOTE_OFF, 0, 11, 0)).single().value == 0f)
        assertEquals(1f, m.handle(MidiMsg(MidiMsg.NOTE_ON, 0, 11, 127)).single().value)
        // same control to another target: the old binding of that control goes
        val cue = MidiTarget(MidiAction.CUE, 0)
        m.learn(cue); m.handle(MidiMsg(MidiMsg.NOTE_ON, 0, 11, 127))
        assertEquals(cue, m.handle(MidiMsg(MidiMsg.NOTE_ON, 0, 11, 127)).single().target)
        assertNull(m.binding(play))
        // re-learning a target moves it
        m.learn(cue); m.handle(MidiMsg(MidiMsg.NOTE_ON, 1, 12, 127))
        assertTrue(m.handle(MidiMsg(MidiMsg.NOTE_ON, 0, 11, 127)).isEmpty())
        assertEquals(1, m.map.bindings.size)
        // persistence round trip
        val back = MidiMap.decode(m.map.encode())
        assertEquals(m.map, back)
        assertEquals("garbage → empty map", MidiMap(), MidiMap.decode("{not json"))
    }

    @Test fun relativeJogEncodings() {
        val m = MidiMapper()
        val jog = MidiTarget(MidiAction.JOG, 1)
        m.learn(jog); m.handle(MidiMsg(MidiMsg.CC, 0, 33, 1))
        assertEquals(MidiBinding.ENC_TWOS, m.binding(jog)!!.encoding)
        assertEquals(3f, m.handle(MidiMsg(MidiMsg.CC, 0, 33, 3)).single().value)
        assertEquals(-2f, m.handle(MidiMsg(MidiMsg.CC, 0, 33, 126)).single().value)
        val m2 = MidiMapper()
        m2.learn(jog); m2.handle(MidiMsg(MidiMsg.CC, 0, 34, 65))
        assertEquals(MidiBinding.ENC_OFFSET, m2.binding(jog)!!.encoding)
        assertEquals(-4f, m2.handle(MidiMsg(MidiMsg.CC, 0, 34, 60)).single().value)
        assertTrue("64 = no movement", m2.handle(MidiMsg(MidiMsg.CC, 0, 34, 64)).isEmpty())
    }

    @Test fun absoluteWithSoftTakeover() {
        var sw = 0.8f
        val fader = MidiTarget(MidiAction.FADER, 0)
        val m = MidiMapper(MidiMap(bindings = listOf(MidiBinding("FADER", 0, 0, MidiMsg.CC, 0, 7)))) { if (it == fader) sw else null }
        assertTrue("far from the software value: ignored", m.handle(MidiMsg(MidiMsg.CC, 0, 7, 10)).isEmpty())
        assertTrue(m.handle(MidiMsg(MidiMsg.CC, 0, 7, 60)).isEmpty())
        val got = m.handle(MidiMsg(MidiMsg.CC, 0, 7, 110))  // crosses 0.8 (101.6)
        assertEquals(110 / 127f, got.single().value, 1e-6f)
        assertEquals(20 / 127f, m.handle(MidiMsg(MidiMsg.CC, 0, 7, 20)).single().value, 1e-6f)
        m.releaseTakeover(fader); sw = 0.5f
        assertTrue(m.handle(MidiMsg(MidiMsg.CC, 0, 7, 0)).isEmpty())
        assertEquals("within 3 %", 1, m.handle(MidiMsg(MidiMsg.CC, 0, 7, 64)).size)
        val pb = MidiMapper(MidiMap(softTakeover = false, bindings = listOf(MidiBinding("PITCH", 1, 0, MidiMsg.PITCH_BEND, 2, 0, invert = true))))
        assertEquals("14-bit pitch bend, inverted", 1f - 16383 / 16383f, pb.handle(MidiMsg(MidiMsg.PITCH_BEND, 2, 0, 16383)).single().value, 1e-6f)
    }

    // ------------------------------------------------------------------ dispatcher → DJ controller
    private class FakePorts : MidiPorts {
        override val devices: StateFlow<List<MidiDeviceInfo>> = MutableStateFlow(emptyList())
        override val scanning: StateFlow<Boolean> = MutableStateFlow(false)
    }

    @Test fun midiDrivesTheDjController() = runTest {
        val uri = "content://docs/t.mp3"
        val track = com.fxstudio.app.state.DjTrackEntry(com.fxstudio.app.state.DjLibrary.idFor(uri), uri, "t", "", "", 3_000L)
        val dj = controller(initial = DjState(library = listOf(track),
            decks = listOf(com.fxstudio.app.state.DjDeckSettings(fader = 0f), com.fxstudio.app.state.DjDeckSettings())))
        dj.load(0, track.id)
        testScheduler.advanceUntilIdle()
        val saved = mutableListOf<MidiMap>()
        val pads = mutableListOf<Pair<Int, Boolean>>()
        val midi = MidiController(dj, MidiMap(), { saved += it }, FakePorts(), samplerPad = { p, on -> pads += p to on })
        fun learn(t: MidiTarget, vararg bytes: Int) { midi.learn(t); midi.onBytes("dev", ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size) }
        fun send(vararg bytes: Int) = midi.onBytes("dev", ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size)
        learn(MidiTarget(MidiAction.CUE, 0), 0x90, 1, 127)
        learn(MidiTarget(MidiAction.FADER, 0), 0xB0, 19, 0)
        learn(MidiTarget(MidiAction.JOG, 0), 0xB0, 33, 1)
        learn(MidiTarget(MidiAction.PFL, 1), 0x90, 2, 127)
        learn(MidiTarget(MidiAction.SAMPLER_PAD, 0, 3), 0x99, 40, 127)
        learn(MidiTarget(MidiAction.CROSSFADER), 0xB0, 8, 64)
        assertEquals(6, midi.map.value.bindings.size)
        assertEquals("every LEARN saved", 6, saved.size)
        send(0x90, 1, 127, 0x80, 1, 0)
        assertTrue(bridge.commands.any { it.first == 0 && it.second == DjCmd.CUE_DOWN })
        assertTrue(bridge.commands.any { it.first == 0 && it.second == DjCmd.CUE_UP })
        send(0xB0, 19, 127)
        assertEquals("soft takeover: the knob at the top does not jump the fader that is at 0", 0f, dj.state.value.decks[0].fader)
        send(0xB0, 19, 1); send(0xB0, 19, 127)
        assertEquals(1f, dj.state.value.decks[0].fader)
        send(0xB0, 33, 64 - 32)  // +32 ticks = a quarter turn at 128 ticks/rev
        assertTrue(bridge.commands.any { it.first == 0 && it.second == DjCmd.JOG_MOVE && kotlin.math.abs(it.third - 0.25) < 1e-9 })
        send(0x90, 2, 127)
        assertTrue(dj.state.value.decks[1].pfl)
        send(0x99, 40, 100, 0x89, 40, 0)
        assertEquals(listOf(3 to true, 3 to false), pads)
        send(0xB0, 8, 64)
        assertEquals("centre detent of a 7-bit crossfader is exactly 0", 0f, dj.state.value.crossfader)
        assertTrue(midi.lastMessage.value!!.contains("CC 8"))
        midi.clear(MidiTarget(MidiAction.FADER, 0))
        assertNull(midi.binding(MidiTarget(MidiAction.FADER, 0)))
        assertFalse(midi.targets.isEmpty())
    }
}
