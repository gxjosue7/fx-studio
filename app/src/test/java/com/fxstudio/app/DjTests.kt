package com.fxstudio.app

import com.fxstudio.app.audio.DecodeResult
import com.fxstudio.app.audio.EngineNotificationText
import com.fxstudio.app.audio.Pcm
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.audio.TrackDecoder
import com.fxstudio.app.audio.TrackSink
import com.fxstudio.app.audio.WaveformBuilder
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.state.DeckLive
import com.fxstudio.app.state.DjBridge
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjCmd
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjDeckSettings
import com.fxstudio.app.state.DjFocusPolicy
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjLibrarySource
import com.fxstudio.app.state.DjParam
import com.fxstudio.app.state.DjSort
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.state.DjTrackMarks
import com.fxstudio.app.state.DjWave
import com.fxstudio.app.state.TapTempo
import com.fxstudio.app.state.Waveform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

/** Emulates the native DjEngine closely enough for the controller: tracks, decks, commands, state. */
class FakeDjBridge(private val nowNs: () -> Long) : DjBridge {
    class Track(val path: String, val sr: Float, var frames: Long = 0, var finished: Boolean = false, var refs: Int = 1,
                var cue: Double = 0.0, var hot: DoubleArray = DoubleArray(8) { -1.0 })
    class Deck(var track: Long = 0, var playing: Boolean = false, var pos: Double = 0.0, var cue: Double = 0.0,
               val hot: DoubleArray = DoubleArray(8) { -1.0 }, var scratching: Boolean = false, var loop: Boolean = false,
               var rolling: Boolean = false, var reverse: Boolean = false)
    val tracks = HashMap<Long, Track>()
    val decks = Array(2) { Deck() }
    val params = HashMap<Pair<Int, Int>, Float>()
    val globals = HashMap<Int, Float>()
    val commands = mutableListOf<Triple<Int, Int, Double>>()
    val loads = mutableListOf<Pair<Int, Long>>()
    val perfPost = IntArray(2)
    val motion = intArrayOf(-1, -1)
    val perfCmds = mutableListOf<Triple<Int, Int, Boolean>>()
    private var next = 1L
    var opens = 0
    var collects = 0

    override fun trackCreate(path: String, sampleRate: Float, capacityFrames: Long): Long {
        File(path).writeBytes(ByteArray(64))
        val h = next++
        tracks[h] = Track(path, sampleRate)
        return h
    }
    override fun trackOpen(path: String): Long {
        if (!File(path).exists()) return 0L
        opens++
        val h = next++
        tracks[h] = Track(path, 44100f, frames = 1000, finished = true)
        return h
    }
    override fun trackAppend(handle: Long, data: ShortArray, frames: Int): Int { tracks[handle]!!.frames += frames; return frames }
    override fun trackFinish(handle: Long) { tracks[handle]!!.finished = true }
    override fun trackRelease(handle: Long) { tracks[handle]!!.refs-- }
    override fun trackSetMarks(handle: Long, cue: Double, hotCues: DoubleArray) { tracks[handle]!!.cue = cue; tracks[handle]!!.hot = hotCues.copyOf() }
    override fun load(deck: Int, handle: Long) {
        loads += deck to handle
        val d = decks[deck]
        if (d.track != 0L) tracks[d.track]!!.refs--
        d.track = handle
        d.playing = false; d.pos = 0.0
        if (handle != 0L) {
            val t = tracks[handle]!!
            t.refs++
            d.cue = t.cue
            t.hot.copyInto(d.hot)
        } else { d.cue = 0.0; d.hot.fill(-1.0) }
    }
    override fun setParam(deck: Int, param: Int, value: Float) { params[deck to param] = value }
    override fun setGlobal(id: Int, value: Float) { globals[id] = value }
    override fun command(deck: Int, cmd: Int, index: Int, value: Double) {
        commands += Triple(deck, cmd, value)
        val d = decks[deck]
        when (cmd) {
            DjCmd.PLAY -> if (d.track != 0L) d.playing = true
            DjCmd.PAUSE -> d.playing = false
            DjCmd.CUE_DOWN -> if (d.playing) { d.pos = d.cue; d.playing = false } else { d.cue = d.pos; d.playing = true }
            DjCmd.CUE_UP -> {}
            DjCmd.HOT_SET -> d.hot[index] = if (value >= 0) value else d.pos
            DjCmd.HOT_JUMP -> if (d.hot[index] >= 0) { d.pos = d.hot[index]; d.playing = true }
            DjCmd.HOT_DELETE -> d.hot[index] = -1.0
            DjCmd.SEEK -> d.pos = value
            DjCmd.JOG_TOUCH -> d.scratching = value > 0.5
            DjCmd.ROLL_START -> d.rolling = true
            DjCmd.ROLL_END -> d.rolling = false
            DjCmd.REVERSE -> d.reverse = value > 0.5
            DjCmd.PERF -> {
                val on = value > 0.5
                if (index >= 21) perfPost[deck] = if (on) perfPost[deck] or (1 shl (index - 21)) else perfPost[deck] and (1 shl (index - 21)).inv()
                else motion[deck] = if (on) index else if (motion[deck] == index) -1 else motion[deck]
                perfCmds += Triple(deck, index, on)
            }
        }
    }
    override fun pauseAll() { decks.forEach { it.playing = false }; commands += Triple(-1, DjCmd.PAUSE, 0.0) }
    override fun collect() { collects++ }
    // sync emulation (tempo only): a follower takes the master's tempo
    private fun p(deck: Int, id: Int) = params[deck to id] ?: 0f
    fun effPitch(deck: Int): Float {
        val m = (globals[DjParam.G_SYNC_MASTER] ?: 0f).toInt()
        if (deck == m || p(deck, DjParam.SYNC) < 0.5f || p(deck, DjParam.BPM) <= 0f || p(m, DjParam.BPM) <= 0f) return p(deck, DjParam.PITCH)
        return p(m, DjParam.BPM) * (1f + p(m, DjParam.PITCH)) / p(deck, DjParam.BPM) - 1f
    }
    override fun state(deck: Int, out: DoubleArray) {
        val d = decks[deck]
        val t = tracks[d.track]
        val synced = p(deck, DjParam.SYNC) > 0.5f && effPitch(deck) != p(deck, DjParam.PITCH)
        out[0] = d.pos
        out[1] = (t?.frames ?: 0) / (t?.sr?.toDouble() ?: 44100.0)
        out[2] = ((if (d.track != 0L) 1 else 0) or (if (d.playing) 2 else 0) or (if (t?.finished == true) 4 else 0) or
            (if (d.scratching) 8 else 0) or (if (d.loop) 16 else 0) or (if (synced) 64 else 0) or (if (d.rolling) 128 else 0) or
            (if (d.reverse) 256 else 0)).toDouble()
        out[3] = d.cue; out[4] = -1.0; out[5] = -1.0
        out[6] = if (d.playing) 1.0 else 0.0
        out[7] = 0.0; out[8] = nowNs().toDouble(); out[9] = 0.0
        for (i in 0 until 8) out[10 + i] = d.hot[i]
        if (out.size >= 22) {
            val bpm = p(deck, DjParam.BPM)
            out[18] = if (bpm > 0f && d.track != 0L) (d.pos - p(deck, DjParam.FIRST_BEAT)) * bpm / 60.0 else -1e9
            out[19] = effPitch(deck).toDouble()
            out[20] = -1.0; out[21] = 0.0
        }
        if (out.size >= 25) { out[22] = (motion[deck] + 1).toDouble(); out[23] = perfPost[deck].toDouble(); out[24] = 0.0 }
    }
    // analysis / FX / recorder
    var analysis: DoubleArray? = doubleArrayOf(126.5, 0.42, 0.9, 0.0, 126.5, 126.5, 4.0, 1.0)
    var analyses = 0
    override fun analyze(handle: Long, out: DoubleArray): Boolean {
        analyses++
        val a = analysis ?: return false
        a.copyInto(out)
        return true
    }
    val fx = HashMap<Pair<Int, Int>, Int>()
    val fxOn = HashMap<Pair<Int, Int>, Boolean>()
    val fxMix = HashMap<Pair<Int, Int>, Float>()
    val fxParams = HashMap<Triple<Int, Int, Int>, Float>()
    override fun setFx(target: Int, slot: Int, effect: Int): Boolean { fx[target to slot] = effect; return true }
    override fun setFxEnabled(target: Int, slot: Int, on: Boolean) { fxOn[target to slot] = on }
    override fun setFxMix(target: Int, slot: Int, mix: Float) { fxMix[target to slot] = mix }
    override fun setFxParam(target: Int, slot: Int, param: Int, value: Float) { fxParams[Triple(target, slot, param)] = value }
    var samplerDb = 0f
    override fun setSamplerGain(db: Float) { samplerDb = db }
    val rec = LongArray(6).also { it[4] = 48000 }
    var recPath: String? = null
    var recStartRc = 0
    override fun recStart(path: String): Int { if (recStartRc != 0) return recStartRc; recPath = path; java.io.File(path).writeBytes(ByteArray(44)); rec[0] = 1; return 0 }
    override fun recPause(on: Boolean) { rec[0] = if (on) 2 else 1 }
    override fun recStop(): Long { rec[0] = 0; return rec[1] }
    override fun recCancel() { rec[0] = 0; recPath?.let { java.io.File(it).delete() } }
    override fun recStatus(out: LongArray) { rec.copyInto(out) }
    fun played(deck: Int) = commands.count { it.first == deck && it.second == DjCmd.PLAY }
}

/** Streams a sine to the sink in chunks; can pause on a gate to test progressive loading / cancellation. */
class FakeDecoder(var frames: Int = 44100 * 3, var sampleRate: Int = 44100, private val chunk: Int = 4410, private val music: Boolean = false) : TrackDecoder {
    var gate: CompletableDeferred<Unit>? = null
    var decodes = 0
    var failWith: Throwable? = null
    override suspend fun decode(uri: String, sink: TrackSink): DecodeResult {
        decodes++
        failWith?.let { throw it }
        if (!sink.begin(sampleRate, Pcm.capacityFrames(frames * 1_000_000L / sampleRate, sampleRate))) return DecodeResult(0, sampleRate, false)
        var done = 0
        val buf = ShortArray(chunk * 2)
        while (done < frames) {
            val n = minOf(chunk, frames - done)
            for (i in 0 until n) {
                val t = (done + i).toDouble() / sampleRate
                // music-like envelope for screenshots: a kick every beat (124 BPM) over a slowly moving bed
                val amp = if (!music) 0.5 else {
                    val beat = (t * 124 / 60) % 1.0
                    0.18 + 0.12 * sin(2 * PI * t / 23) * sin(2 * PI * t / 7) + 0.6 * kotlin.math.exp(-beat * 9)
                }
                val v = (sin(2 * PI * 440 * t) * 32000 * amp.coerceIn(0.0, 1.0)).toInt().toShort(); buf[i * 2] = v; buf[i * 2 + 1] = v
            }
            sink.write(buf, n)
            done += n
            if (done == chunk) gate?.await()
            yield()
        }
        return DecodeResult(done.toLong(), sampleRate, true)
    }
}

class FakeLibrary : DjLibrarySource {
    val taken = mutableListOf<String>()
    val released = mutableListOf<String>()
    var tree: List<String> = emptyList()
    var unreadable = setOf<String>()
    override fun takePermission(uri: String, tree: Boolean): Boolean { taken += uri; return true }
    override fun releasePermission(uri: String) { released += uri }
    override suspend fun describe(uri: String, folder: String?): DjTrackEntry? =
        if (uri in unreadable) null else DjTrackEntry(DjLibrary.idFor(uri), uri, uri.substringAfterLast('/').substringBeforeLast('.'), "Artista", "", 180_000L)
    override suspend fun listTree(tree: String, limit: Int): List<String> = this.tree.take(limit)
}

@OptIn(ExperimentalCoroutinesApi::class)
class DjTests {
    private var ns = 1_000_000_000L
    private var ms = 1_700_000_000_000L
    private val bridge = FakeDjBridge { ns }
    private val decoder = FakeDecoder()
    private val lib = FakeLibrary()
    private val saved = mutableListOf<DjState>()
    private val dir: File = Files.createTempDirectory("dj").toFile()
    private var focusOk = true
    private var engineOn = true
    private var starts = 0

    private fun TestScope.controller(initial: DjState = DjState()): DjController = DjController(
        bridge, initial, { saved += it }, decoder, lib, DjCache(File(dir, "cache")), this,
        io = StandardTestDispatcher(testScheduler),
        requestFocus = { focusOk }, engineRunning = { engineOn }, startEngine = { starts++ },
        nanoClock = { ns }, clock = { ms },
    )

    private fun lib(vararg names: String) = DjState(library = names.mapIndexed { i, n ->
        val uri = "content://docs/$n.mp3"
        DjTrackEntry(DjLibrary.idFor(uri), uri, n, "Artista $i", "", 180_000L, addedAt = i.toLong())
    })

    private fun id(name: String) = DjLibrary.idFor("content://docs/$name.mp3")

    // ------------------------------------------------------------------ loading
    @Test fun loadDecodesProgressivelyThenUsesTheCache() = runTest {
        val dj = controller(lib("one"))
        assertTrue(dj.load(0, id("one")))
        decoder.gate = CompletableDeferred()
        runCurrent()
        // The deck has the track while it is still decoding (plays progressively).
        val h = bridge.decks[0].track
        assertTrue("track installed before the decode ends", h != 0L)
        assertTrue(dj.loads.value[0].decoding)
        decoder.gate!!.complete(Unit)
        advanceUntilIdle()
        val l = dj.loads.value[0]
        assertFalse(l.decoding)
        assertNull(l.error)
        assertEquals(1f, l.progress)
        assertEquals((44100 * 3 + Waveform.FRAMES_PER_PEAK - 1) / Waveform.FRAMES_PER_PEAK, l.peakCount)
        assertTrue(bridge.tracks[h]!!.finished)
        assertEquals("decoder reference released, deck keeps one", 1, bridge.tracks[h]!!.refs)
        val key = DjLibrary.cacheKey(dj.entry(id("one"))!!)
        assertTrue(File(dir, "cache/$key.pcm").exists())
        assertTrue(File(dir, "cache/$key.wf").exists())
        assertTrue("no .part left", File(dir, "cache").listFiles()!!.none { it.name.endsWith(".part") })
        // Second load: cache hit, no decode.
        assertTrue(dj.load(1, id("one")))
        advanceUntilIdle()
        assertEquals(1, decoder.decodes)
        assertEquals(1, bridge.opens)
        assertEquals(l.peakCount, dj.loads.value[1].peakCount)
        assertEquals(listOf(id("one"), id("one")), dj.state.value.loaded)
    }

    @Test fun newerLoadWinsOverASlowerOne() = runTest {
        val dj = controller(lib("slow", "fast"))
        decoder.gate = CompletableDeferred()  // first decode stalls after its first chunk
        dj.load(0, id("slow"))
        runCurrent()
        val first = bridge.decks[0].track
        decoder.gate = null
        dj.load(0, id("fast"))
        advanceUntilIdle()
        val cur = bridge.decks[0].track
        assertTrue(cur != first)
        assertEquals("fast", dj.loads.value[0].title)
        assertEquals(id("fast"), dj.loads.value[0].trackId)
        assertEquals("first track released by everyone", 0, bridge.tracks[first]!!.refs)
        assertTrue("cancelled decode leaves no part file", File(dir, "cache").listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test fun playingDeckIsNotReplacedWithoutConfirmation() = runTest {
        val dj = controller(lib("a", "b"))
        dj.load(0, id("a")); advanceUntilIdle()
        dj.play(0)
        assertFalse(dj.load(0, id("b")))
        assertEquals(id("a"), dj.loads.value[0].trackId)
        assertFalse(dj.eject(0))
        assertTrue(dj.load(0, id("b"), force = true))
        assertFalse("forced load pauses the deck first", bridge.decks[0].playing)
        advanceUntilIdle()
        assertEquals(id("b"), dj.loads.value[0].trackId)
        assertFalse(bridge.decks[0].playing)
        assertTrue(dj.eject(0))
        assertEquals(0L, bridge.decks[0].track)
        assertNull(dj.state.value.loaded[0])
    }

    @Test fun decodeFailureIsReported() = runTest {
        val dj = controller(lib("bad"))
        decoder.failWith = SecurityException("no access")
        dj.load(0, id("bad"))
        advanceUntilIdle()
        val l = dj.loads.value[0]
        assertFalse(l.decoding)
        assertTrue(l.error!!.contains("Sem acesso"))
    }

    // ------------------------------------------------------------------ marks
    @Test fun hotCuesAndCueArePersistedAndRestoredOnLoad() = runTest {
        val dj = controller(lib("t"))
        dj.load(0, id("t")); advanceUntilIdle()
        bridge.decks[0].pos = 12.5
        dj.hotCue(0, 2)  // empty pad: set
        ns += 10_000_000
        dj.poll()
        assertNull("not copied before the engine snapshot is newer than the action", dj.state.value.marks[id("t")])
        ns += 50_000_000
        dj.poll()
        assertEquals(12.5, dj.state.value.marks[id("t")]!!.hotCues[2], 1e-9)
        // paused CUE sets the cue point
        bridge.decks[0].pos = 3.25
        dj.cueDown(0); dj.cueUp(0)
        ns += 50_000_000
        dj.poll()
        assertEquals(3.25, dj.state.value.marks[id("t")]!!.cue, 1e-9)
        // set pad: jump (plays)
        dj.hotCue(0, 2)
        assertEquals(12.5, bridge.decks[0].pos, 1e-9)
        assertTrue(bridge.decks[0].playing)
        // delete
        dj.deleteHotCue(0, 2)
        ns += 50_000_000
        dj.poll()
        assertEquals(-1.0, dj.state.value.marks[id("t")]!!.hotCues[2], 1e-9)
        // a fresh controller (app restart) sends the saved marks with the track
        val st = dj.state.value.copy(marks = mapOf(id("t") to DjTrackMarks(4.0, listOf(1.0, -1.0, 7.5, -1.0, -1.0, -1.0, -1.0, 30.0))))
        val dj2 = controller(st)
        dj2.load(1, id("t")); advanceUntilIdle()
        val tr = bridge.tracks[bridge.decks[1].track]!!
        assertEquals(4.0, tr.cue, 1e-9)
        assertEquals(7.5, tr.hot[2], 1e-9)
        assertEquals(30.0, tr.hot[7], 1e-9)
    }

    @Test fun marksOfAnOldTrackNeverLandOnTheNewOne() = runTest {
        val dj = controller(lib("x", "y"))
        dj.load(0, id("x")); advanceUntilIdle()
        bridge.decks[0].pos = 5.0
        dj.hotCue(0, 0)
        dj.load(0, id("y")); advanceUntilIdle()  // loaded before the engine snapshot settled
        ns += 100_000_000
        dj.poll()
        assertNull(dj.state.value.marks[id("y")])
    }

    // ------------------------------------------------------------------ transport / engine
    @Test fun playWhileTheEngineStartsIsDeliveredOnce() = runTest {
        val dj = controller(lib("a"))
        dj.load(0, id("a")); advanceUntilIdle()
        engineOn = false
        dj.play(0)
        assertEquals(1, starts)
        assertEquals(0, bridge.played(0))
        engineOn = true
        ns += 500_000_000
        dj.onEngineStarted()
        assertEquals(1, bridge.played(0))
        dj.onEngineStarted()
        assertEquals("delivered once", 1, bridge.played(0))
        // too old: dropped (never plays seconds later)
        engineOn = false
        dj.pause(0)
        dj.play(0)
        engineOn = true
        ns += 4_000_000_000
        dj.onEngineStarted()
        assertEquals(1, bridge.played(0))
        assertEquals("history counted once per load", listOf(id("a")), dj.state.value.history)
        assertEquals(1, dj.entry(id("a"))!!.playCount)
    }

    @Test fun nothingPlaysWithoutAudioFocusOrWithoutATrack() = runTest {
        val dj = controller(lib("a"))
        dj.play(0)
        assertEquals(0, bridge.played(0))
        dj.load(0, id("a")); advanceUntilIdle()
        focusOk = false
        dj.play(0)
        assertEquals(0, bridge.played(0))
        assertTrue(dj.message.value!!.contains("ocupado"))
        focusOk = true
        dj.play(0)
        assertEquals(1, bridge.played(0))
    }

    @Test fun focusLossPausesAndOnlyATransientLossResumes() = runTest {
        val dj = controller(lib("a", "b"))
        dj.load(0, id("a")); dj.load(1, id("b")); advanceUntilIdle()
        dj.play(0)  // only A plays
        dj.onFocusChange(DjFocusPolicy.LOSS_TRANSIENT)
        assertFalse(bridge.decks[0].playing)
        dj.onFocusChange(DjFocusPolicy.GAIN)
        assertTrue("A resumes after the call", bridge.decks[0].playing)
        assertFalse("B was paused before: stays paused", bridge.decks[1].playing)
        dj.onFocusChange(DjFocusPolicy.LOSS)
        assertFalse(bridge.decks[0].playing)
        dj.onFocusChange(DjFocusPolicy.GAIN)
        assertFalse("permanent loss never resumes by itself", bridge.decks[0].playing)
        dj.setMasterDb(-3f)
        dj.onFocusChange(DjFocusPolicy.LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(-15f, bridge.globals[DjParam.G_MASTER]!!, 1e-4f)
        assertTrue(dj.ducked.value)
        dj.onFocusChange(DjFocusPolicy.GAIN)
        assertEquals(-3f, bridge.globals[DjParam.G_MASTER]!!, 1e-4f)
        assertFalse(dj.ducked.value)
    }

    @Test fun becomingNoisyPausesPlayingDecks() = runTest {
        val dj = controller(lib("a"))
        dj.load(0, id("a")); advanceUntilIdle()
        dj.play(0)
        dj.onBecomingNoisy()
        assertFalse(bridge.decks[0].playing)
        assertNotNull(dj.message.value)
    }

    @Test fun jogTouchAndMoveReachTheEngine() = runTest {
        val dj = controller(lib("a"))
        dj.load(0, id("a")); advanceUntilIdle()
        dj.jogTouch(0, true)
        assertTrue(bridge.decks[0].scratching)
        dj.jogMove(0, 0.25)
        dj.jogMove(0, Double.NaN)
        dj.jogMove(0, 0.0)
        dj.jogTouch(0, false)
        assertFalse(bridge.decks[0].scratching)
        assertEquals(listOf(0.25), bridge.commands.filter { it.second == DjCmd.JOG_MOVE }.map { it.third })
    }

    // ------------------------------------------------------------------ mixer
    @Test fun mixerValuesReachTheEngineAndPersist() = runTest {
        val dj = controller(DjState(decks = listOf(DjDeckSettings(pitch = 0.05f), DjDeckSettings(xfAssign = 1)), crossfader = -0.5f))
        // pushAll at start
        assertEquals(0.05f, bridge.params[0 to DjParam.PITCH]!!, 1e-6f)
        assertEquals(0f, bridge.params[0 to DjParam.XF_ASSIGN]!!, 1e-6f)
        assertEquals(1f, bridge.params[1 to DjParam.XF_ASSIGN]!!, 1e-6f)
        assertEquals(-0.5f, bridge.globals[DjParam.G_CROSSFADER]!!, 1e-6f)
        dj.setPitch(0, 0.2f)
        assertEquals("clamped to ±8 %", 0.08f, bridge.params[0 to DjParam.PITCH]!!, 1e-6f)
        dj.cyclePitchRange(0)
        assertEquals(0.16f, dj.state.value.decks[0].pitchRange, 1e-6f)
        dj.setPitch(0, 0.12f)
        dj.cyclePitchRange(0); dj.cyclePitchRange(0)  // 50 % then back to 8 %
        assertEquals(0.08f, dj.state.value.decks[0].pitch, 1e-6f)
        dj.setEq(1, 0, -1f); dj.setEq(1, 1, 0.5f); dj.setEq(1, 2, 3f)
        assertEquals(-1f, bridge.params[1 to DjParam.EQ_LOW]!!, 1e-6f)
        assertEquals(0.5f, bridge.params[1 to DjParam.EQ_MID]!!, 1e-6f)
        assertEquals(1f, bridge.params[1 to DjParam.EQ_HIGH]!!, 1e-6f)
        dj.setTrim(1, 30f); dj.setFilter(1, -0.4f); dj.setFader(1, 0.3f); dj.setXfAssign(0, 2)
        assertEquals(12f, bridge.params[1 to DjParam.TRIM]!!, 1e-6f)
        assertEquals(-0.4f, bridge.params[1 to DjParam.FILTER]!!, 1e-6f)
        assertEquals(0.3f, bridge.params[1 to DjParam.FADER]!!, 1e-6f)
        assertEquals(2f, bridge.params[0 to DjParam.XF_ASSIGN]!!, 1e-6f)
        dj.setCrossfader(2f); dj.setCurve(2); dj.setMasterDb(-6f)
        assertEquals(1f, bridge.globals[DjParam.G_CROSSFADER]!!, 1e-6f)
        assertEquals(2f, bridge.globals[DjParam.G_CURVE]!!, 1e-6f)
        assertEquals(-6f, bridge.globals[DjParam.G_MASTER]!!, 1e-6f)
        val last = saved.last()
        assertEquals(0.3f, last.decks[1].fader, 1e-6f)
        assertEquals(2, last.crossfaderCurve)
        // survives a JSON round trip
        assertEquals(last, DjStore.decode(DjStore.encode(last)))
    }

    @Test fun tapTempoStoresTheTrackTempoWithoutPitch() = runTest {
        val dj = controller(lib("a"))
        dj.load(0, id("a")); advanceUntilIdle()
        dj.setPitch(0, 0.05f)
        var bpm: Float? = null
        repeat(6) { bpm = dj.tap(0); ms += 500 }  // 120 BPM as heard
        assertEquals(120f, bpm!!, 0.05f)
        assertEquals(114.3f, dj.entry(id("a"))!!.bpm, 0.05f)
        assertEquals(114.3f, bridge.params[0 to DjParam.BPM]!!, 0.05f)
        assertEquals(120f, dj.deckBpm(0), 0.1f)
    }

    // ------------------------------------------------------------------ library
    @Test fun importFilesAndFolderWithoutDuplicates() = runTest {
        val dj = controller()
        dj.addFiles(listOf("content://docs/b.mp3", "content://docs/a.mp3", "content://docs/b.mp3", "content://docs/bad.mp3").also { lib.unreadable = setOf(it[3]) })
        advanceUntilIdle()
        assertEquals(listOf("b", "a"), dj.state.value.library.map { it.title })
        assertTrue(lib.taken.containsAll(listOf("content://docs/a.mp3", "content://docs/b.mp3")))
        assertTrue(dj.message.value!!.contains("2 faixas") && dj.message.value!!.contains("1 não"))
        lib.tree = listOf("content://tree/x/c.flac", "content://docs/a.mp3", "content://tree/x/d.wav")
        dj.addFolder("content://tree/x")
        advanceUntilIdle()
        assertEquals(4, dj.state.value.library.size)
        assertEquals(listOf("content://tree/x"), dj.state.value.folders)
        assertEquals(2, dj.state.value.library.count { it.folder == "content://tree/x" })
        assertNull(dj.import.value)
        dj.removeFolder("content://tree/x")
        advanceUntilIdle()  // the permission is released off the UI thread
        assertEquals(2, dj.state.value.library.size)
        assertTrue("content://tree/x" in lib.released)
        val a = dj.state.value.library.first { it.title == "a" }
        dj.removeTrack(a.id)
        advanceUntilIdle()
        assertEquals(listOf("b"), dj.state.value.library.map { it.title })
        assertTrue(a.uri in lib.released)
    }

    @Test fun restoreDecksLoadsPausedOnce() = runTest {
        val st = lib("a", "b").let { it.copy(loaded = listOf(id("b"), null)) }
        val dj = controller(st)
        dj.restoreDecks(); dj.restoreDecks()
        advanceUntilIdle()
        assertEquals(id("b"), dj.loads.value[0].trackId)
        assertNull(dj.loads.value[1].trackId)
        assertEquals(1, decoder.decodes)
        assertEquals(0, bridge.played(0))
        assertFalse(bridge.decks[0].playing)
    }

    @Test fun libraryFilterAndSort() {
        val l = listOf(
            DjTrackEntry("1", "u1", "Ação Total", "Zeca", "", 200_000, addedAt = 3, bpm = 128f, playCount = 1),
            DjTrackEntry("2", "u2", "beat", "Ana", "Noite", 100_000, addedAt = 1, bpm = 0f, playCount = 5),
            DjTrackEntry("3", "u3", "Cidade", "", "", 300_000, addedAt = 2, bpm = 90f),
        )
        assertEquals(listOf("1"), DjLibrary.filter(l, "acao", DjSort.RECENT).map { it.id })
        assertEquals(listOf("2"), DjLibrary.filter(l, "noite ana", DjSort.RECENT).map { it.id })
        assertEquals(listOf("1", "3", "2"), DjLibrary.filter(l, "", DjSort.RECENT).map { it.id })
        assertEquals(listOf("1", "2", "3"), DjLibrary.filter(l, "", DjSort.TITLE).map { it.id })
        assertEquals(listOf("2", "1", "3"), DjLibrary.filter(l, "", DjSort.ARTIST).map { it.id })
        assertEquals(listOf("3", "1", "2"), DjLibrary.filter(l, "", DjSort.BPM).map { it.id })
        assertEquals(listOf("2", "1", "3"), DjLibrary.filter(l, "", DjSort.DURATION).map { it.id })
        assertEquals(listOf("2", "1", "3"), DjLibrary.filter(l, "", DjSort.PLAYED).map { it.id })
        assertEquals(DjLibrary.idFor("content://x"), DjLibrary.idFor("content://x"))
        assertTrue(DjLibrary.idFor("content://x") != DjLibrary.idFor("content://y"))
        assertTrue(DjLibrary.isAudio("set.FLAC", null) && DjLibrary.isAudio("x", "audio/mpeg") && !DjLibrary.isAudio("cover.jpg", "image/jpeg"))
        assertEquals("3:05", DjLibrary.time(185.4))
        assertEquals("1:01:01", DjLibrary.time(3661.0))
    }

    // ------------------------------------------------------------------ helpers
    @Test fun pcmAndWaveformHelpers() {
        val mono = shortArrayOf(1, 2, 3)
        assertArrayEquals(shortArrayOf(1, 1, 2, 2, 3, 3), Pcm.toStereo(mono, 3, 1))
        val six = ShortArray(12) { it.toShort() }
        assertArrayEquals(shortArrayOf(0, 1, 6, 7), Pcm.toStereo(six, 2, 6))
        assertEquals(32767, Pcm.floatToShort(2f).toInt())
        assertEquals(-32767, Pcm.floatToShort(-1f).toInt())
        assertEquals((180 * 44100 * 1.03).toLong() + 88200, Pcm.capacityFrames(180_000_000L, 44100))
        assertEquals((1200 * 48000 * 1.03).toLong() + 96000, Pcm.capacityFrames(-1, 48000))
        val wb = WaveformBuilder()
        val loud = ShortArray(Waveform.FRAMES_PER_PEAK * 2) { 32767 }
        val quiet = ShortArray(Waveform.FRAMES_PER_PEAK * 2)
        wb.add(loud, Waveform.FRAMES_PER_PEAK); wb.add(quiet, Waveform.FRAMES_PER_PEAK); wb.add(loud, 10); wb.finish()
        val p = wb.snapshot()
        assertEquals(3, p.size)
        assertEquals(255, p[0].toInt() and 0xFF)
        assertEquals(0, p[1].toInt())
        assertEquals(255, p[2].toInt() and 0xFF)
        val big = WaveformBuilder()
        repeat(10_000) { big.add(quiet, Waveform.FRAMES_PER_PEAK) }
        assertEquals("grows past its initial buffer", 10_000, big.count)
    }

    @Test fun tapTempo() {
        var t = 0L
        val tap = TapTempo { t }
        assertNull(tap.tap()); t += 469; assertNull(tap.tap()); t += 469; assertNull(tap.tap()); t += 469
        assertEquals(127.9f, tap.tap()!!, 0.11f)
        t += 3000
        assertNull("a long pause starts over", tap.tap())
    }

    @Test fun cacheWaveRoundTripAndTrim() {
        val c = DjCache(File(dir, "c"), maxBytes = 2500)
        val w = DjWave(48000, 123456, ByteArray(300) { it.toByte() })
        assertTrue(c.writeWave("k", w))
        val r = c.readWave("k")!!
        assertEquals(48000, r.sampleRate); assertEquals(123456L, r.frames); assertArrayEquals(w.peaks, r.peaks)
        for ((i, k) in listOf("old", "mid", "new").withIndex()) {
            c.pcm(k).writeBytes(ByteArray(1000)); c.pcm(k).setLastModified(1_000_000L + i * 10_000)
        }
        c.trim(keep = setOf("old"))
        assertTrue("kept even if oldest (loaded)", c.pcm("old").exists())
        assertFalse(c.pcm("mid").exists())
        assertTrue(c.pcm("new").exists())
        c.part("z", 1).writeBytes(ByteArray(1)); c.clearParts()
        assertTrue(File(dir, "c").listFiles()!!.none { it.name.endsWith(".part") })
        assertNull(c.readWave("missing"))
    }

    @Test fun storeRoundTripAndCorruptFile() {
        val f = File(dir, "dj.json")
        val st = lib("a").copy(marks = mapOf("x" to DjTrackMarks(1.5, List(8) { if (it == 3) 9.0 else -1.0 })), history = listOf("x"), masterDb = -2f)
        DjStore(f, null).save(st)
        assertEquals(st, DjStore(f, null).load())
        f.writeText("{not json")
        assertEquals(DjState(), DjStore(f, null).load())
    }

    @Test fun focusPolicyAndLiveDecode() {
        assertEquals(listOf(DjFocusPolicy.Action.Pause(true)), DjFocusPolicy.onChange(DjFocusPolicy.LOSS_TRANSIENT, false))
        assertEquals(listOf(DjFocusPolicy.Action.Pause(false)), DjFocusPolicy.onChange(DjFocusPolicy.LOSS, false))
        assertEquals(listOf(DjFocusPolicy.Action.Duck(true)), DjFocusPolicy.onChange(DjFocusPolicy.LOSS_TRANSIENT_CAN_DUCK, false))
        assertEquals(listOf(DjFocusPolicy.Action.Duck(false), DjFocusPolicy.Action.Resume), DjFocusPolicy.onChange(DjFocusPolicy.GAIN, true))
        assertEquals(listOf(DjFocusPolicy.Action.Resume), DjFocusPolicy.onChange(DjFocusPolicy.GAIN, false))
        val a = DoubleArray(18) { -1.0 }.also { it[0] = 10.0; it[1] = 200.0; it[2] = (1 or 2 or 16).toDouble(); it[3] = 2.0; it[6] = 1.04; it[8] = 5.0; it[12] = 33.0 }
        val l = DeckLive.from(a)
        assertTrue(l.loaded && l.playing && l.loopActive && !l.scratching && !l.buffering)
        assertEquals(33.0, l.hotCues[2], 1e-9)
        assertEquals(1.04f, l.rate, 1e-6f)
    }

    @Test fun djNotificationText() {
        val running = EngineStatus(running = true)
        val c = EngineNotificationText.build(SourceKind.DJ, running, 0, "BT · JBL", false, djText = "A ▶ Song · B vazio")
        assertEquals("DJ Mode · A ▶ Song · B vazio · BT · JBL", c.text)
        assertEquals("DJ Mode · decks parados", EngineNotificationText.build(SourceKind.DJ, running, 0, "", false).text)
    }

    @Test fun positionIsExtrapolatedOnlyWhilePlaying() = runTest {
        val dj = controller(lib("a"))
        dj.load(0, id("a")); advanceUntilIdle()
        bridge.decks[0].pos = 1.0
        assertEquals(1.0, dj.position(0), 1e-9)
        dj.play(0)
        assertEquals("stamp == now: no extrapolation", 1.0, dj.position(0), 1e-9)
        assertTrue(dj.notificationText().startsWith("A ▶ a"))
    }
}
