package com.fxstudio.app

import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjDeckSettings
import com.fxstudio.app.state.DjKeys
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjTrackEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class KeyAnalysisTests {
    private var ns = 1_000_000_000L
    private val bridge = FakeDjBridge { ns }.also { it.analysis = doubleArrayOf(124.0, 0.1, 0.9, 0.0, 124.0, 124.0, 4.0, 1.0, 21.0, 0.6) }
    private val decoder = FakeDecoder()
    private val dir: File = Files.createTempDirectory("key").toFile()
    private var latency = 0.0

    private fun TestScope.controller(initial: DjState) = DjController(bridge, initial, {}, decoder, FakeLibrary(), DjCache(File(dir, "c")), this,
        io = StandardTestDispatcher(testScheduler), nanoClock = { ns }, outputLatencyS = { latency })

    private fun lib(vararg names: String) = DjState(library = names.mapIndexed { i, n ->
        val uri = "content://docs/$n.mp3"
        DjTrackEntry(DjLibrary.idFor(uri), uri, n, "", "", 3_000L, addedAt = i.toLong())
    })

    @Test fun keysAndCamelot() {
        assertEquals("8B", DjKeys.camelot(0)); assertEquals("C", DjKeys.name(0))
        assertEquals("8A", DjKeys.camelot(21)); assertEquals("Am", DjKeys.name(21))
        assertEquals("9B", DjKeys.camelot(7)); assertEquals("7B", DjKeys.camelot(5)); assertEquals("1B", DjKeys.camelot(11))
        assertEquals("—", DjKeys.camelot(-1))
        assertEquals(24, (0 until 24).map(DjKeys::camelot).toSet().size)
        // +6 % speed without key lock = +1 semitone; with key lock unchanged
        assertEquals(1, DjKeys.shifted(0, 0.06f, false))
        assertEquals(0, DjKeys.shifted(0, 0.06f, true))
        assertEquals(12 + 8, DjKeys.shifted(21, -0.06f, false))
        assertEquals(0, DjKeys.shifted(0, 0.02f, false))
        // harmonic mixing
        assertTrue(DjKeys.compatible(0, 7))      // 8B – 9B
        assertTrue(DjKeys.compatible(0, 5))      // 8B – 7B
        assertTrue(DjKeys.compatible(0, 21))     // 8B – 8A (relative)
        assertFalse(DjKeys.compatible(0, 2))     // 8B – 10B
        assertFalse(DjKeys.compatible(0, 12 + 4))  // 8B – 9A
        assertTrue(DjKeys.compatible(11, 6))     // 1B – 2B
        assertTrue(DjKeys.compatible(11, 4))     // 1B – 12B (wraps)
    }

    @Test fun preAnalysisAnalysesTheWholeLibraryAndFillsTheCache() = runTest {
        val dj = controller(lib("a", "b", "c"))
        dj.startPreAnalysis()
        advanceUntilIdle()
        assertEquals(3, decoder.decodes)
        dj.state.value.library.forEach { e ->
            assertEquals(DjController.ANALYSIS_VERSION, e.analysisVersion)
            assertEquals(21, e.key); assertEquals(0.6f, e.keyConfidence, 1e-6f); assertEquals(124f, e.bpm)
            assertTrue("decoded track kept in the cache", File(File(dir, "c"), DjLibrary.cacheKey(e) + ".pcm").exists())
        }
        val p = dj.preAnalysis.value
        assertFalse(p.running); assertEquals(3, p.done); assertEquals(3, p.total)
        // a second run has nothing to do; a load afterwards comes from the cache (no decode)
        dj.startPreAnalysis(); advanceUntilIdle()
        assertEquals(3, decoder.decodes)
        dj.load(0, dj.state.value.library[0].id); advanceUntilIdle()
        assertEquals(3, decoder.decodes)
    }

    @Test fun preAnalysisWaitsWhileADeckPlaysAndRetriesAnInterruptedDecode() = runTest {
        val dj = controller(lib("x", "y"))
        // deck A playing (engine snapshot)
        bridge.decks[0].track = 99; bridge.tracks[99] = FakeDjBridge.Track("t", 44100f, frames = 1000, finished = true); bridge.decks[0].playing = true
        dj.poll()
        dj.startPreAnalysis()
        advanceTimeBy(10_000); runCurrent()
        assertEquals("nothing decoded while a deck plays", 0, decoder.decodes)
        assertTrue(dj.preAnalysis.value.waiting)
        bridge.decks[0].playing = false; dj.poll()
        decoder.gate = CompletableDeferred()
        advanceTimeBy(2_000); runCurrent()
        assertEquals(1, decoder.decodes)  // stuck after the first chunk
        bridge.decks[0].playing = true; dj.poll()
        advanceTimeBy(500); runCurrent()
        assertTrue("decode abandoned when playback starts", dj.state.value.library.all { it.analysisVersion < DjController.ANALYSIS_VERSION })
        assertTrue(dj.preAnalysis.value.running)
        bridge.decks[0].playing = false; dj.poll()
        decoder.gate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(dj.state.value.library.all { it.analysisVersion == DjController.ANALYSIS_VERSION && it.key == 21 })
        assertEquals("the interrupted track was decoded again", 3, decoder.decodes)
        assertTrue("no leftover part files", File(dir, "c").listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test fun deckKeyFollowsPitchAndLatencyShiftsThePlayhead() = runTest {
        val s = lib("k").let { it.copy(library = it.library.map { e -> e.copy(key = 0, analysisVersion = DjController.ANALYSIS_VERSION) },
            decks = listOf(DjDeckSettings(pitch = 0.06f), DjDeckSettings())) }
        val dj = controller(s)
        dj.load(0, s.library[0].id); advanceUntilIdle()
        dj.poll()
        assertEquals(1, dj.deckKey(0))
        dj.setKeyLock(0, true)
        assertEquals(0, dj.deckKey(0))
        // playhead: 100 ms of output latency is subtracted while playing
        bridge.decks[0].pos = 1.0; bridge.decks[0].playing = true
        latency = 0.1
        assertEquals(0.9, dj.position(0), 1e-6)
        bridge.decks[0].playing = false
        assertEquals("paused: exact position", 1.0, dj.position(0), 1e-9)
    }
}
