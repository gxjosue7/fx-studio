package com.fxstudio.app

import com.fxstudio.app.midi.MidiAction
import com.fxstudio.app.midi.MidiController
import com.fxstudio.app.midi.MidiDeviceInfo
import com.fxstudio.app.midi.MidiMap
import com.fxstudio.app.midi.MidiPorts
import com.fxstudio.app.midi.MidiTarget
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjPerf
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.studio.SfxBankState
import com.fxstudio.app.studio.SfxController
import com.fxstudio.app.studio.SfxEntry
import com.fxstudio.app.studio.SfxFactoryBanks
import com.fxstudio.app.studio.SfxPacks
import com.fxstudio.app.studio.SoundFilter
import com.fxstudio.app.studio.SoundKind
import com.fxstudio.app.studio.SoundLibrary
import com.fxstudio.app.studio.SoundPreview
import com.fxstudio.app.studio.SoundStoreState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class PerfSfxTests {
    private val bridge = FakeDjBridge { 1_000_000_000L }
    private val studio = FakeStudioBridge()
    private val dir: File = Files.createTempDirectory("perfsfx").toFile()
    private val uri = "content://docs/t.mp3"
    private val track = DjTrackEntry(DjLibrary.idFor(uri), uri, "t", "", "", 3_000L)

    private fun TestScope.dj(s: DjState = DjState(library = listOf(track))) = DjController(bridge, s, {}, FakeDecoder(), FakeLibrary(),
        DjCache(File(dir, "c")), this, io = StandardTestDispatcher(testScheduler))

    // ------------------------------------------------------------------ performance effects
    @Test fun perfCatalogAndPads() {
        assertEquals(28, DjPerf.ALL.size)
        DjPerf.ALL.forEachIndexed { i, d -> assertEquals("ids follow the native order", i, d.id) }
        assertEquals(16, DjPerf.DEFAULT_PADS.size)
        assertTrue(DjPerf.DEFAULT_PADS.all { DjPerf.def(it) != null })
        assertEquals(DjPerf.Family.FILTER, DjPerf.def(DjPerf.GATE_8)!!.family)
    }

    @Test fun perfPadsSendPressReleaseAndLatch() = runTest {
        val dj = dj()
        // nothing loaded: transport effects do nothing
        dj.perfDown(0, 0)
        assertTrue(bridge.perfCmds.isEmpty())
        dj.load(0, track.id); advanceUntilIdle()
        dj.perfDown(0, 7); dj.perfUp(0, 7)            // backspin: one shot, release ignored
        assertEquals(listOf(Triple(0, 7, true)), bridge.perfCmds)
        bridge.perfCmds.clear()
        dj.perfDown(1, 14); dj.perfUp(1, 14)          // pitch drop on empty deck B: no press (a release is always safe to send)
        assertTrue(bridge.perfCmds.none { it.third })
        bridge.perfCmds.clear()
        dj.perfDown(0, 14); dj.perfUp(0, 14)
        assertEquals(listOf(Triple(0, 14, true), Triple(0, 14, false)), bridge.perfCmds)
        bridge.perfCmds.clear()
        dj.perfDown(1, 22); dj.perfUp(1, 22)          // gate works without a track (post effect)
        assertEquals(listOf(Triple(1, 22, true), Triple(1, 22, false)), bridge.perfCmds)
        bridge.perfCmds.clear()
        dj.setPerfLatch(true)
        dj.perfDown(0, 22); dj.perfUp(0, 22)
        assertEquals("latched: stays on", listOf(Triple(0, 22, true)), bridge.perfCmds)
        assertTrue(dj.fresh(0).perfActive(22))
        dj.perfDown(0, 22)
        assertEquals("second press turns it off", Triple(0, 22, false), bridge.perfCmds.last())
        bridge.perfCmds.clear()
        dj.perfDown(0, 27); dj.perfDown(0, 27)        // vinyl noise: toggle
        assertEquals(listOf(Triple(0, 27, true), Triple(0, 27, false)), bridge.perfCmds)
        // configurable per deck, saved
        dj.setPerfPad(1, 3, 19)
        assertEquals(19, dj.perfPad(1, 3)); assertEquals(DjPerf.DEFAULT_PADS[3], dj.perfPad(0, 3))
        dj.setPerfPad(1, 3, 99)
        assertEquals(19, dj.perfPad(1, 3))
        val back = DjStore.decode(DjStore.encode(dj.state.value))
        assertEquals(19, back.perfPads[1][3]); assertTrue(back.perfLatch)
        dj.resetPerfPads(1)
        assertEquals(DjPerf.DEFAULT_PADS[3], dj.perfPad(1, 3))
        assertEquals(DjPerf.DEFAULT_PADS[0], dj(DjStore.decode("{}")).perfPad(0, 0))
    }

    // ------------------------------------------------------------------ sound FX
    private val nativeIds: Set<String> by lazy {
        val src = File("src/main/cpp/dsp/SfxFactory.cpp").takeIf { it.exists() } ?: File("app/src/main/cpp/dsp/SfxFactory.cpp")
        Regex("""add\("([a-z0-9_]+)"""").findAll(src.readText()).map { it.groupValues[1] }.toSet()
    }

    @Test fun factoryBanksUseExistingSounds() {
        assertTrue("native catalog found", nativeIds.size >= 60)
        val names = SfxFactoryBanks.all.map { it.name }
        assertEquals(listOf("FUNK SUBMUNDO", "MANDELÃO", "FUNK 150", "FUNK RAVE", "TRANSITIONS", "DJ SIGNATURE FX", "SIRENS & IMPACTS", "PERSONAL SOUNDS"), names)
        for (b in SfxFactoryBanks.all) {
            assertEquals(16, b.pads.size)
            for (p in b.pads) p.sound?.let { assertTrue("${b.name}: $it exists", it.removePrefix("sfx_") in nativeIds) }
        }
        assertTrue(SfxFactoryBanks.all.dropLast(1).all { b -> b.pads.all { it.sound != null } })
        val parsed = SfxEntry.parse("a|A|funk|0\nbad\nb|B|transitions|2\n")
        assertEquals(2, parsed.size); assertEquals(2f, parsed[1].beats)
        val packs = SfxPacks.build(parsed)
        assertEquals(2, packs.size)
        assertEquals(SoundKind.SFX.name, packs[0].items[0].kind)
    }

    private class NoPreview : SoundPreview

    @Test fun sfxControllerLoadsTriggersEditsAndSaves() = runTest {
        val sounds = SoundLibrary(studio, SoundStoreState(), {}, File(dir, "u"), NoPreview(), this, StandardTestDispatcher(testScheduler),
            sfxCatalog = SfxEntry.parse(studio.sfxCatalogText))
        // the SFX are in the sound library: searchable, filterable, favourites
        assertEquals(3, sounds.results(SoundFilter(category = SoundKind.Category.SFX)).size)
        assertEquals("sfx_whip_crack", sounds.results(SoundFilter(query = "chicote")).single().id)
        sounds.toggleFavorite("sfx_siren_police")
        assertEquals(1, sounds.results(SoundFilter(favoritesOnly = sounds.store.value.favorites)).size)
        val saved = mutableListOf<SfxBankState>()
        val bankState = SfxBankState(banks = listOf(com.fxstudio.app.studio.SfxBank("t", "TESTE", List(16) { k ->
            com.fxstudio.app.studio.SfxPadConf(if (k == 0) "sfx_whip_crack" else if (k == 1) "sfx_siren_police" else null, mode = if (k == 1) 2 else 0, choke = if (k == 1) 1 else 0)
        })), current = "t")
        val sfx = SfxController(studio, sounds, bankState, { saved += it }, this)
        sfx.pushAll(); advanceUntilIdle()
        assertEquals(4800, studio.sfxLoads[0]); assertEquals(4800, studio.sfxLoads[1]); assertTrue((studio.sfxLoads[2] ?: 0) == 0)
        assertEquals(listOf(2, 0, 0f, 0f, 0f, 0f, 0f, 1), studio.sfxPads[1])
        assertEquals("factory banks are always present", 9, sfx.state.value.banks.size)
        sfx.trigger(0); sfx.trigger(2)
        assertEquals("empty pads do not fire", listOf(0), studio.sfxTriggers)
        sfx.stopAll()
        assertEquals(1, studio.sfxStops)
        // replace a sound: a beat-synced one gets quantize to the beat
        sfx.setPadSound(2, sounds.item("sfx_snare_roll_2")); advanceUntilIdle()
        assertEquals("sfx_snare_roll_2", sfx.bank.pads[2].sound); assertEquals(2, sfx.bank.pads[2].quant)
        assertEquals(4800, studio.sfxLoads[2])
        sfx.updatePad(2) { it.copy(gainDb = -6f, pitch = 3f, reverb = 0.4f) }
        assertEquals(-6f, studio.sfxPads[2]!![2]); assertEquals(3f, studio.sfxPads[2]!![3]); assertEquals(0.4f, studio.sfxPads[2]!![5])
        // banks
        val id = sfx.createBank("meu set")!!
        assertEquals("MEU SET", sfx.bank.name); assertEquals(id, sfx.state.value.current)
        assertEquals("the new bank is empty: pads cleared in the engine", 0, studio.sfxLoads[0])
        sfx.selectBank("t"); advanceUntilIdle()
        assertEquals(4800, studio.sfxLoads[0])
        sfx.selectBank("mandelao")
        sfx.updatePad(0) { it.copy(gainDb = -10f) }
        sfx.restoreBank()
        assertEquals(0f, sfx.bank.pads[0].gainDb)
        sfx.deleteBank("mandelao")
        assertTrue(sfx.state.value.banks.any { it.id == "mandelao" })
        sfx.deleteBank(id)
        assertFalse(sfx.state.value.banks.any { it.id == id })
        // persisted
        val back = SfxController.decode(SfxController.encode(saved.last()))
        assertEquals(saved.last(), back)
        assertEquals("garbage → factory banks", SfxBankState(), SfxController.decode("{oops"))
        // live state
        studio.sfxFlags[0] = 3f; studio.sfxFlags[1] = 0.5f
        sfx.poll()
        assertTrue(sfx.live.value[0].playing)
        assertNull(sounds.item("sfx_nope"))
    }

    /** The SFX bus used to default to -3 dB (Sound FX sat under the music): it is 0 dB now; the old default moves once, other values stay. */
    @Test fun sfxMasterLevelDefaultIsZeroAndTheOldDefaultMigrates() = runTest {
        val sounds = SoundLibrary(studio, SoundStoreState(), {}, File(dir, "u2"), NoPreview(), this, StandardTestDispatcher(testScheduler),
            sfxCatalog = SfxEntry.parse(studio.sfxCatalogText))
        assertEquals("fresh install", 0f, SfxBankState().masterDb, 0f)
        // a file written by 1.7.0 or older: no levelsMigrated flag, the old default -3
        val old = SfxController.decode("""{"current":"funk_150","masterDb":-3.0}""")
        assertFalse(old.levelsMigrated)
        val migrated = SfxController(studio, sounds, old, {}, this)
        assertEquals(0f, migrated.state.value.masterDb, 0f)
        assertTrue(migrated.state.value.levelsMigrated)
        migrated.pushAll()
        assertEquals("the controller pushes the new level to the engine", 0f, studio.sfxMasterDb, 0f)
        // a level the user chose is kept
        assertEquals(-6f, SfxController(studio, sounds, SfxController.decode("""{"masterDb":-6.0}"""), {}, this).state.value.masterDb, 0f)
        // after the migration a deliberate -3 dB sticks
        val again = SfxController(studio, sounds, SfxController.decode("""{"masterDb":-3.0,"levelsMigrated":true}"""), {}, this)
        assertEquals(-3f, again.state.value.masterDb, 0f)
    }

    @Test fun midiPerfAndSfxPads() = runTest {
        val dj = dj()
        dj.load(1, track.id); advanceUntilIdle()
        val sfxEvents = mutableListOf<Pair<Int, Boolean>>()
        val ports = object : MidiPorts {
            override val devices: StateFlow<List<MidiDeviceInfo>> = MutableStateFlow(emptyList())
            override val scanning: StateFlow<Boolean> = MutableStateFlow(false)
        }
        val midi = MidiController(dj, MidiMap(), {}, ports, sfxPad = { p, on -> sfxEvents += p to on })
        fun learn(t: MidiTarget, note: Int) { midi.learn(t); midi.onBytes("c", byteArrayOf(0x90.toByte(), note.toByte(), 127), 0, 3) }
        fun press(note: Int) = midi.onBytes("c", byteArrayOf(0x90.toByte(), note.toByte(), 127), 0, 3)
        fun rel(note: Int) = midi.onBytes("c", byteArrayOf(0x80.toByte(), note.toByte(), 0), 0, 3)
        dj.setPerfPad(1, 4, 14)  // pitch drop on deck B pad 5
        learn(MidiTarget(MidiAction.PERF_PAD, 1, 4), 50)
        learn(MidiTarget(MidiAction.SFX_PAD, 0, 9), 51)
        learn(MidiTarget(MidiAction.SFX_STOP), 52)
        press(50); rel(50)
        assertEquals(listOf(Triple(1, 14, true), Triple(1, 14, false)), bridge.perfCmds)
        press(51); rel(51); press(52)
        assertEquals(listOf(9 to true, 9 to false, -1 to true), sfxEvents)
    }
}
