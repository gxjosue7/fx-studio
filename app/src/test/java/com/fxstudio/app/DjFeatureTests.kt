package com.fxstudio.app

import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjCmd
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjFx
import com.fxstudio.app.state.DjFxCatalog
import com.fxstudio.app.state.DjFxSlot
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjParam
import com.fxstudio.app.state.DjRecorder
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DjTrackEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** DJ Mode features on top of the decks: beat grid, sync, quantize, roll/reverse, effects, sampler, recording. */
@OptIn(ExperimentalCoroutinesApi::class)
class DjFeatureTests {
    private var ns = 1_000_000_000L
    private val bridge = FakeDjBridge { ns }
    private val decoder = FakeDecoder()
    private val dir: File = Files.createTempDirectory("djf").toFile()
    private val drumGlobals = HashMap<String, Float>()
    private val saved = mutableListOf<DjState>()
    private val fxCat = DjFxCatalog(loadCatalog(), loadDrums())

    private fun TestScope.controller(initial: DjState = tracks()): DjController = DjController(
        bridge, initial, { saved += it }, decoder, FakeLibrary(), DjCache(File(dir, "cache")), this,
        io = StandardTestDispatcher(testScheduler), nanoClock = { ns },
        fxCatalog = fxCat, setDrumGlobal = { id, v -> drumGlobals[id] = v },
    )

    private fun tracks(vararg names: String = arrayOf("a", "b")) = DjState(library = names.mapIndexed { i, n ->
        val uri = "content://docs/$n.mp3"
        DjTrackEntry(DjLibrary.idFor(uri), uri, n, "", "", 180_000L, addedAt = i.toLong())
    })

    private fun id(n: String) = DjLibrary.idFor("content://docs/$n.mp3")

    // ------------------------------------------------------------------ analysis and grid
    @Test fun analysisOnFirstLoadSetsTheGridAndIsReused() = runTest {
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        val e = dj.entry(id("a"))!!
        assertEquals(126.5f, e.bpm, 1e-4f)
        assertEquals(0.42, e.firstBeat, 1e-9)
        assertEquals(1, e.bpmSource)
        assertEquals(DjController.ANALYSIS_VERSION, e.analysisVersion)
        assertEquals(126.5f, bridge.params[0 to DjParam.BPM]!!, 1e-4f)
        assertEquals(0.42f, bridge.params[0 to DjParam.FIRST_BEAT]!!, 1e-6f)
        assertEquals(1, bridge.analyses)
        dj.load(1, id("a")); advanceUntilIdle()  // cache hit, analysis stored: not run again
        assertEquals(1, bridge.analyses)
        assertEquals(126.5f, bridge.params[1 to DjParam.BPM]!!, 1e-4f)
    }

    @Test fun uncertainDetectionIsNotPresentedAsATempo() = runTest {
        bridge.analysis = doubleArrayOf(0.0, 0.0, 0.08, 0.0, 0.0, 0.0, 4.0, 1.0)
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        val e = dj.entry(id("a"))!!
        assertEquals(0f, e.bpm, 0f)
        assertEquals(0, e.bpmSource)
        assertEquals(0f, bridge.params[0 to DjParam.BPM]!!, 0f)  // no grid: quantize/sync off for this deck
        assertFalse(dj.hasGrid(0))
    }

    @Test fun manualTempoAndEditedGridSurviveAnalysis() = runTest {
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        dj.scaleBpm(0, 0.5f)
        assertEquals(63.25f, dj.entry(id("a"))!!.bpm, 1e-4f)
        assertEquals(2, dj.entry(id("a"))!!.bpmSource)
        dj.setDeckBpm(0, 128f)
        dj.nudgeBpm(0, 0.01f)
        assertEquals(128.01f, dj.entry(id("a"))!!.bpm, 1e-4f)
        assertEquals(128.01f, bridge.params[0 to DjParam.BPM]!!, 1e-4f)
        // downbeat here: the playhead at 10.3 s becomes a bar line (bar = 4 beats)
        bridge.decks[0].pos = 10.3
        dj.setDownbeatHere(0)
        val bar = 4 * 60.0 / 128.01
        assertEquals(10.3 % bar, dj.entry(id("a"))!!.firstBeat, 1e-6)
        assertTrue(dj.entry(id("a"))!!.gridEdited)
        val fb = dj.entry(id("a"))!!.firstBeat
        dj.shiftGrid(0, ms = 5.0)
        assertEquals(fb + 0.005, dj.entry(id("a"))!!.firstBeat, 1e-6)
        dj.shiftGrid(0, beats = 1)
        assertEquals((fb + 0.005 + 60.0 / 128.01) % bar, dj.entry(id("a"))!!.firstBeat, 1e-6)
        // re-analysis of a manually tempo'd track keeps nothing manual (back to automatic)
        dj.reanalyze(0); advanceUntilIdle()
        val e = dj.entry(id("a"))!!
        assertEquals(126.5f, e.bpm, 1e-4f)
        assertEquals(1, e.bpmSource)
        assertFalse(e.gridEdited)
        assertEquals(0.42, e.firstBeat, 1e-9)
        // an edited grid is kept by a later analysis of the same track with a newer version
        dj.shiftGrid(0, ms = 10.0)
        val kept = dj.entry(id("a"))!!.firstBeat
        val st = dj.state.value.copy(library = dj.state.value.library.map { it.copy(analysisVersion = 0) })
        val dj2 = controller(st)
        dj2.load(1, id("a")); advanceUntilIdle()
        assertEquals(kept, dj2.entry(id("a"))!!.firstBeat, 1e-9)
    }

    @Test fun tapTempoIsManualAndUsesTheAppliedPitch() = runTest {
        var ms = 0L
        val dj = DjController(bridge, tracks(), { saved += it }, decoder, FakeLibrary(), DjCache(File(dir, "c2")), this,
            io = StandardTestDispatcher(testScheduler), nanoClock = { ns }, clock = { ms }, fxCatalog = fxCat)
        dj.load(0, id("a")); advanceUntilIdle()
        repeat(6) { dj.tap(0); ms += 500 }
        assertEquals(120f, dj.entry(id("a"))!!.bpm, 0.05f)
        assertEquals(2, dj.entry(id("a"))!!.bpmSource)
    }

    // ------------------------------------------------------------------ sync and quantize
    @Test fun syncFollowsTheOtherDeckAndOffKeepsTheTempo() = runTest {
        bridge.analysis = doubleArrayOf(128.0, 0.1, 0.9, 0.0, 128.0, 128.0, 4.0, 1.0)
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        bridge.analysis = doubleArrayOf(120.0, 0.3, 0.9, 0.0, 120.0, 120.0, 4.0, 1.0)
        dj.load(1, id("b")); advanceUntilIdle()
        dj.setSyncMaster(1)
        dj.setSync(1, true)  // B follows A: A becomes master
        assertEquals(0f, bridge.globals[DjParam.G_SYNC_MASTER]!!, 0f)
        assertEquals(1f, bridge.params[1 to DjParam.SYNC]!!, 0f)
        assertTrue(dj.state.value.decks[1].sync)
        dj.poll()
        assertEquals(128f, dj.deckBpm(1), 0.01f)  // shows the synced tempo
        assertEquals(128f / 120f - 1f, dj.live.value[1].effPitch, 1e-5f)
        dj.setSync(1, false)
        val k = dj.state.value.decks[1]
        assertFalse(k.sync)
        assertEquals(128f / 120f - 1f, k.pitch, 1e-5f)  // no tempo jump when SYNC goes off
        assertEquals(0.08f, k.pitchRange, 1e-6f)        // 6.7 % fits in the ±8 % range
        assertEquals(k.pitch, bridge.params[1 to DjParam.PITCH]!!, 1e-6f)
    }

    @Test fun keyLockReachesTheEngineAndIsSaved() = runTest {
        val dj = controller()
        assertEquals(0f, bridge.params[0 to DjParam.KEY_LOCK] ?: 0f, 0f)  // off by default
        dj.setKeyLock(0, true)
        assertEquals(1f, bridge.params[0 to DjParam.KEY_LOCK]!!, 0f)
        assertEquals(0f, bridge.params[1 to DjParam.KEY_LOCK] ?: 0f, 0f)  // per deck
        assertTrue(dj.state.value.decks[0].keyLock)
        assertTrue(saved.last().decks[0].keyLock)
        dj.setKeyLock(0, false)
        assertEquals(0f, bridge.params[0 to DjParam.KEY_LOCK]!!, 0f)
        assertFalse(saved.last().decks[0].keyLock)
    }

    @Test fun syncNeedsABeatGrid() = runTest {
        bridge.analysis = null
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        dj.setSync(0, true)
        assertFalse(dj.state.value.decks[0].sync)
        assertTrue(dj.message.value!!.contains("BPM"))
    }

    @Test fun quantizeRollAndReverseReachTheEngine() = runTest {
        val dj = controller()
        assertEquals(1f, bridge.globals[DjParam.G_QUANTIZE]!!, 0f)  // on by default
        dj.setQuantize(false)
        assertEquals(0f, bridge.globals[DjParam.G_QUANTIZE]!!, 0f)
        assertFalse(saved.last().quantize)
        dj.load(0, id("a")); advanceUntilIdle()
        dj.rollStart(0, 0.25)
        assertTrue(bridge.decks[0].rolling)
        assertEquals(0.25, bridge.commands.last { it.second == DjCmd.ROLL_START }.third, 0.0)
        dj.rollEnd(0)
        assertFalse(bridge.decks[0].rolling)
        dj.reverse(0, true)
        assertTrue(bridge.decks[0].reverse)
        dj.reverse(0, false)
        assertFalse(bridge.decks[0].reverse)
        dj.rollEnd(1)  // a release on an empty deck is harmless
    }

    // ------------------------------------------------------------------ effects
    @Test fun effectsOnDecksAndMasterWithBpmSync() = runTest {
        bridge.analysis = doubleArrayOf(120.0, 0.0, 0.9, 0.0, 120.0, 120.0, 4.0, 1.0)
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        val echo = fxCat.def("echo")!!
        dj.setFxEffect(0, 0, "echo")
        assertEquals(echo.slot, bridge.fx[0 to 0])
        assertEquals("echo", dj.fxSlot(0, 0).effectId)
        assertFalse(dj.fxSlot(0, 0).enabled)
        dj.setFxEnabled(0, 0, true)
        assertTrue(bridge.fxOn[0 to 0]!!)
        // time synced to 1/2 beat at 120 BPM = 250 ms
        dj.setFxBeats(0, 0, 0.5f)
        val ti = echo.paramIndex("time")
        assertEquals(250f, bridge.fxParams[Triple(0, 0, ti)]!!, 0.01f)
        dj.setPitch(0, 0.05f)
        dj.poll()
        assertEquals(250f / 1.05f, bridge.fxParams[Triple(0, 0, ti)]!!, 0.05f)
        // a manual time value stops the sync
        dj.setFxParam(0, 0, ti, 400f)
        assertEquals(0f, dj.fxSlot(0, 0).beats, 0f)
        assertEquals(400f, bridge.fxParams[Triple(0, 0, ti)]!!, 0f)
        dj.setFxMix(0, 0, 0.3f)
        assertEquals(0.3f, bridge.fxMix[0 to 0]!!, 0f)
        // master slot (engine target 100), tempo-native effect keeps its own division
        dj.setFxEffect(DjFx.MASTER, 1, "beat_repeat")
        assertEquals(fxCat.def("beat_repeat")!!.slot, bridge.fx[100 to 1])
        assertEquals(0f, dj.fxSlot(DjFx.MASTER, 1).beats, 0f)
        // empty a slot
        dj.setFxEffect(0, 0, null)
        assertEquals(-1, bridge.fx[0 to 0])
        assertFalse(bridge.fxOn[0 to 0]!!)
    }

    @Test fun fxPadsToggleAndEffectsAreNeverRestoredOn() = runTest {
        val dj = controller()
        dj.load(1, id("b")); advanceUntilIdle()
        dj.quickFx(1, "flanger")
        assertTrue(dj.quickFxActive(1, "flanger"))
        dj.quickFx(1, "bitcrusher")
        assertTrue(dj.quickFxActive(1, "bitcrusher") && dj.quickFxActive(1, "flanger"))
        dj.quickFx(1, "tape_stop")  // both slots on: replaces the second
        assertTrue(dj.quickFxActive(1, "tape_stop") && dj.quickFxActive(1, "flanger") && !dj.quickFxActive(1, "bitcrusher"))
        dj.quickFx(1, "flanger")
        assertFalse(dj.quickFxActive(1, "flanger"))
        // after a restart the slots keep their effect but come back OFF
        val st = DjStore.decode(DjStore.encode(saved.last()))
        val fresh = FakeDjBridge { ns }
        val dj2 = DjController(fresh, st, {}, decoder, FakeLibrary(), DjCache(File(dir, "c3")), this, io = StandardTestDispatcher(testScheduler),
            fxCatalog = fxCat)
        assertEquals("tape_stop", dj2.fxSlot(1, 1).effectId)
        assertFalse(dj2.fxSlot(1, 1).enabled)
        assertFalse(fresh.fxOn[1 to 1]!!)
        assertEquals(fxCat.def("tape_stop")!!.slot, fresh.fx[1 to 1])
    }

    @Test fun samplerSettingsReachTheDrumEngine() = runTest {
        val dj = controller()
        assertEquals(2f, drumGlobals["pad_quantize"]!!, 0f)  // default 1/8
        assertEquals(1f, drumGlobals["sync_deck"]!!, 0f)
        dj.setSamplerQuantize(0)
        dj.setSamplerSyncMachine(false)
        dj.setSamplerGain(-6f)
        assertEquals(0f, drumGlobals["pad_quantize"]!!, 0f)
        assertEquals(0f, drumGlobals["sync_deck"]!!, 0f)
        assertEquals(-6f, bridge.samplerDb, 0f)
        assertEquals(-6f, saved.last().sampler.gainDb, 0f)
    }

    // ------------------------------------------------------------------ recording
    @Test fun recorderLifecycleAndErrors() {
        val recDir = File(dir, "rec")
        var now = 1_700_000_000_000L
        val r = DjRecorder(bridge, recDir, clock = { now }, minFreeBytes = 1)
        assertNull(r.start())
        assertTrue(r.active)
        assertTrue(File(bridge.recPath!!).name.startsWith("FXStudio-Mix-") && bridge.recPath!!.endsWith(".wav"))
        bridge.rec[1] = 48000L * 75  // 75 s recorded
        assertNull(r.poll())
        assertEquals(75.0, r.state.value.seconds, 1e-9)
        r.pause(true)
        assertEquals(DjRecorder.PAUSED, r.state.value.state)
        r.pause(false)
        // storage full: the recording stops itself and keeps the file
        bridge.rec[0] = 3; bridge.rec[3] = 28
        val msg = r.poll()
        assertTrue(msg!!.contains("armazenamento cheio"))
        assertFalse(r.active)
        assertEquals(1, r.recordings.value.size)
        // start errors are explained
        bridge.recStartRc = -13
        now += 1000
        assertTrue(r.start()!!.contains("permissão"))
        bridge.recStartRc = 0
        // too little space
        val tight = DjRecorder(bridge, recDir, minFreeBytes = Long.MAX_VALUE)
        assertTrue(tight.start()!!.contains("espaço"))
        // cancel removes the file
        now += 1000
        assertNull(r.start())
        val p = bridge.recPath!!
        r.cancel()
        assertFalse(File(p).exists())
        // duration from a real header
        val f = File(recDir, "x.wav")
        val h = ByteArray(44)
        fun le32(o: Int, v: Int) { h[o] = v.toByte(); h[o + 1] = (v shr 8).toByte(); h[o + 2] = (v shr 16).toByte(); h[o + 3] = (v shr 24).toByte() }
        le32(28, 48000 * 4); le32(40, 48000 * 4 * 10)
        f.writeBytes(h)
        assertEquals(10.0, DjRecorder.wavSeconds(f), 1e-9)
        r.refresh()
        assertNotNull(r.recordings.value.firstOrNull { it.name == "x.wav" })
        r.delete(f.path)
        assertNull(r.recordings.value.firstOrNull { it.name == "x.wav" })
    }

    @Test fun oldStateFilesLoadWithTheNewFields() {
        val old = """{"library":[{"id":"x","uri":"u","title":"t","bpm":124.0}],"decks":[{"pitch":0.02}],"crossfader":0.5}"""
        val st = DjStore.decode(old)
        assertEquals(124f, st.library[0].bpm, 0f)
        assertEquals(0.0, st.library[0].firstBeat, 0.0)
        assertTrue(st.quantize)
        assertEquals(6, st.fx.size)
        assertEquals(DjFxSlot(), st.fx[0])
        assertEquals(2, st.sampler.quantize)
    }
}
