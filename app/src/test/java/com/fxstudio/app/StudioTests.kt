package com.fxstudio.app

import com.fxstudio.app.state.DecodedAudio
import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjTrackEntry
import com.fxstudio.app.studio.FactoryPacks
import com.fxstudio.app.studio.LoopSlot
import com.fxstudio.app.studio.PackGenre
import com.fxstudio.app.studio.PackManifest
import com.fxstudio.app.studio.PackOrigin
import com.fxstudio.app.studio.RemixController
import com.fxstudio.app.studio.RemixDrums
import com.fxstudio.app.studio.SoundFilter
import com.fxstudio.app.studio.SoundKind
import com.fxstudio.app.studio.SoundLibrary
import com.fxstudio.app.studio.SoundPreview
import com.fxstudio.app.studio.SoundStoreState
import com.fxstudio.app.studio.Stem
import com.fxstudio.app.studio.StudioBridge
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

class FakeStudioBridge : StudioBridge {
    var sfxMasterDb = Float.NaN
    override fun sfxMaster(db: Float) { sfxMasterDb = db }
    val renders = mutableListOf<List<Any>>()
    val loopSets = mutableListOf<Triple<Int, Int, Float>>()  // slot, frames, beats
    val loopPlays = mutableListOf<Pair<Int, Int>>()
    val loopStops = mutableListOf<Pair<Int, Boolean>>()
    val loopFlags = FloatArray(12)
    val remixSets = mutableListOf<Triple<Int, Int, Float>>()
    var remixLoads = mutableListOf<Pair<Long, LongArray?>>()
    var separateOk = true
    var separations = 0
    var playing: Boolean? = null
    val wavs = mutableListOf<String>()
    var lastMixGains: FloatArray? = null
    override fun render(genre: Int, type: Int, bpm: Float, bars: Int, root: Int, minor: Boolean, variant: Int, seed: Int, sampleRate: Float): FloatArray {
        renders += listOf(genre, type, bpm, bars, root, minor, variant, seed, sampleRate)
        val frames = if (SoundKind.entries[type].loop) (bars * 4 * 60f / bpm * sampleRate).toInt() else (sampleRate * 0.5f).toInt()
        return FloatArray(frames * 2) { 0.5f }
    }
    override fun writeWav(path: String, data: FloatArray, channels: Int, sampleRate: Int): Boolean { File(path).writeBytes(ByteArray(44)); wavs += path; return true }
    override fun loopSet(slot: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float) { loopSets += Triple(slot, frames, beats) }
    override fun loopPlay(slot: Int, quant: Int) { loopPlays += slot to quant }
    override fun loopStop(slot: Int, atEnd: Boolean) { loopStops += slot to atEnd }
    override fun loopState(out: FloatArray) { loopFlags.copyInto(out) }
    override fun stemSeparate(mix: Long, paths: Array<String>): Boolean {
        separations++
        if (separateOk) paths.forEach { File(it).writeBytes(ByteArray(64)) }
        return separateOk
    }
    override fun stemProgress() = 0.5f
    override fun trackToWav(handle: Long, path: String): Boolean { wavs += path; return handle != 0L }
    override fun stemMixToWav(stems: LongArray, gains: FloatArray, path: String): Boolean { lastMixGains = gains; wavs += path; return true }
    override fun remixLoad(mix: Long, stems: LongArray?) { remixLoads += mix to stems }
    override fun remixSet(id: Int, stem: Int, value: Float, value2: Double) { remixSets += Triple(id, stem, value) }
    override fun remixPlay(on: Boolean) { playing = on }
    // Sound FX
    var sfxCatalogText = "whip_crack|Chicote|whips_impacts|0\nsiren_police|Sirene policial|sirens_calls|0\nsnare_roll_2|Snare roll|transitions|2\n"
    val sfxLoads = HashMap<Int, Int>()          // pad -> frames (0 = cleared)
    val sfxPads = HashMap<Int, List<Any>>()
    val sfxTriggers = mutableListOf<Int>()
    var sfxStops = 0
    val sfxFlags = FloatArray(33)
    override fun sfxCatalog() = sfxCatalogText
    override fun renderSfx(id: String, sampleRate: Float) = FloatArray(4800 * 2) { 0.3f }
    override fun sfxLoad(pad: Int, data: FloatArray?, frames: Int, sampleRate: Float, beats: Float) { sfxLoads[pad] = if (data == null) 0 else frames }
    override fun sfxPad(pad: Int, mode: Int, quant: Int, gainDb: Float, pitch: Float, length: Float, reverb: Float, delay: Float, choke: Int) {
        sfxPads[pad] = listOf(mode, quant, gainDb, pitch, length, reverb, delay, choke)
    }
    override fun sfxTrigger(pad: Int) { sfxTriggers += pad }
    override fun sfxStopAll() { sfxStops++ }
    override fun sfxState(out: FloatArray) { sfxFlags.copyInto(out) }
    fun last(id: Int, stem: Int = 0): Float? = remixSets.lastOrNull { it.first == id && it.second == stem }?.third
}

@OptIn(ExperimentalCoroutinesApi::class)
class StudioTests {
    private val dir: File = Files.createTempDirectory("studio").toFile()
    private val bridge = FakeStudioBridge()

    // ------------------------------------------------------------------ factory packs
    @Test fun factoryPacksCoverEveryGenreAndType() {
        val packs = FactoryPacks.packs
        assertEquals(PackGenre.entries.size, packs.size)
        val items = packs.flatMap { it.items }
        assertEquals("unique ids", items.size, items.map { it.id }.toSet().size)
        assertTrue(packs.all { it.origin == PackOrigin.FACTORY && it.license.isNotBlank() })
        for (p in packs) {
            val kinds = p.items.mapNotNull { it.soundKind }.toSet()
            for (k in listOf(SoundKind.DRUM_LOOP, SoundKind.KICK, SoundKind.SNARE, SoundKind.CLAP, SoundKind.HAT, SoundKind.PERC, SoundKind.BASS_LOOP,
                SoundKind.VOCAL_CHOP, SoundKind.FILL, SoundKind.RISER, SoundKind.IMPACT, SoundKind.TRANSITION, SoundKind.FX_SHOT, SoundKind.PERC_LOOP))
                assertTrue("${p.name} has $k", k in kinds)
            assertTrue(p.items.filter { it.isLoop }.all { it.bpm > 0f && it.durationS > 0f })
        }
        // stable across calls (pads and loop slots refer to these ids)
        assertEquals(items.map { it.id }, FactoryPacks.packs.flatMap { it.items }.map { it.id })
        assertEquals(150f, packs.first { it.id == "factory_funk_mandelao" }.items.first { it.isLoop }.bpm)
    }

    @Test fun filtersAndSearch() {
        val all = FactoryPacks.packs.flatMap { p -> p.items.map { it to p.name } }
        fun n(f: SoundFilter) = all.count { (i, pn) -> f.matches(i, pn) }
        assertEquals(all.size, n(SoundFilter()))
        assertEquals(all.count { it.first.genre == "HOUSE" }, n(SoundFilter(genre = PackGenre.HOUSE)))
        assertTrue(n(SoundFilter(category = SoundKind.Category.LOOPS)) == all.count { it.first.isLoop })
        assertEquals(PackGenre.entries.size, n(SoundFilter(kind = SoundKind.KICK)))
        assertTrue("search 'funk kick'", n(SoundFilter(query = "funk kick")) == 2)
        assertTrue(n(SoundFilter(query = "mandelão loop")) >= 3)
        val fast = all.filter { (i, pn) -> SoundFilter(category = SoundKind.Category.LOOPS, bpmMin = 140.01f).matches(i, pn) }
        assertTrue(fast.isNotEmpty() && fast.all { it.first.bpm > 140f })
        assertEquals(0, n(SoundFilter(query = "xyzzy")))
    }

    @Test fun packManifestValidation() {
        val ok = """{"id":"off1","name":"Pack Oficial","origin":"OFFICIAL","license":"CC-BY 4.0","items":[{"id":"a","packId":"","name":"Kick","genre":"HOUSE","kind":"KICK","file":"kick.wav"}]}"""
        val r = PackManifest.parse(ok, "/data/packs/off1")
        assertTrue(r is PackManifest.Result.Ok)
        val item = (r as PackManifest.Result.Ok).pack.items.single()
        assertEquals("/data/packs/off1/kick.wav", item.file); assertEquals("off1", item.packId)
        fun bad(json: String) = PackManifest.parse(json, "/x") is PackManifest.Result.Invalid
        assertTrue("no license", bad(ok.replace("\"license\":\"CC-BY 4.0\",", "")))
        assertTrue("escapes its folder", bad(ok.replace("kick.wav", "../../etc/passwd")))
        assertTrue("absolute path", bad(ok.replace("kick.wav", "/sdcard/k.wav")))
        assertTrue("factory origin refused", bad(ok.replace("OFFICIAL", "FACTORY")))
        assertTrue("unknown kind", bad(ok.replace("\"KICK\"", "\"TUBA\"")))
        assertTrue("garbage", bad("{nope"))
    }

    // ------------------------------------------------------------------ sound library
    private class FakePreview : SoundPreview {
        var played = 0; var stopped = 0
        override fun play(data: FloatArray, frames: Int, sampleRate: Int) { played++ }
        override fun stop() { stopped++ }
    }

    private fun TestScope.library(state: SoundStoreState = SoundStoreState(), saved: MutableList<SoundStoreState> = mutableListOf(),
                                  pads: MutableList<Pair<String, Int>> = mutableListOf(), preview: FakePreview = FakePreview()) =
        SoundLibrary(bridge, state, { saved += it }, File(dir, "user"), preview, this, StandardTestDispatcher(testScheduler),
            toPad = { name, _, pad -> pads += name to pad; if (pad < 16) pad else -1 }, sampleRate = { 48000 })

    @Test fun libraryRendersPreviewsAssignsAndLoops() = runTest {
        val pads = mutableListOf<Pair<String, Int>>()
        val preview = FakePreview()
        val lib = library(pads = pads, preview = preview)
        val loop = FactoryPacks.packs.first { it.id == "factory_funk_mandelao" }.items.first { it.kind == "DRUM_LOOP" }
        lib.preview(loop); advanceUntilIdle()
        assertEquals(1, preview.played); assertEquals(loop.id, lib.previewing.value)
        assertEquals(listOf(PackGenre.FUNK_MANDELAO.ordinal, SoundKind.DRUM_LOOP.ordinal, 150f, 2), bridge.renders.single().take(4))
        lib.preview(loop)
        assertNull("second tap stops", lib.previewing.value); assertEquals(1, preview.stopped)
        lib.loadLoop(loop, 2); advanceUntilIdle()
        assertEquals("rendered once (cache)", 1, bridge.renders.size)
        assertEquals(2, bridge.loopSets.single().first); assertEquals(8f, bridge.loopSets.single().third)
        assertEquals(loop.id, lib.loops.value[2].itemId)
        lib.playLoop(2)
        assertEquals(2 to LoopSlot.QUANT_BAR, bridge.loopPlays.single())
        bridge.loopFlags[2 * 3] = 3f; bridge.loopFlags[2 * 3 + 1] = 0.25f
        lib.poll()
        assertTrue(lib.loops.value[2].playing); assertEquals(0.25f, lib.loops.value[2].phase)
        lib.toggleLoop(2)
        assertEquals("stop at the end of the loop", 2 to true, bridge.loopStops.single())
        lib.setLoopQuant(1, LoopSlot.QUANT_FREE)
        val kick = FactoryPacks.packs[0].items.first { it.kind == "KICK" }
        lib.loadLoop(kick, 1); advanceUntilIdle()
        assertTrue("one-shots do not go into loop slots", lib.message.value!!.contains("Só loops"))
        lib.assignToPad(kick, 5); advanceUntilIdle()
        assertEquals(kick.name to 5, pads.single())
        lib.assignToPad(kick, 99); advanceUntilIdle()
        assertTrue(lib.message.value!!.contains("Sem espaço"))
    }

    @Test fun importValidatesAndKeepsUserPacks() = runTest {
        val saved = mutableListOf<SoundStoreState>()
        val lib = library(saved = saved)
        fun audio(secs: Float, ch: Int = 2, v: Float = 0.3f) = DecodedAudio(FloatArray((secs * 44100).toInt() * ch) { v }, (secs * 44100).toInt(), ch, 44100f)
        assertNull(lib.import("x", null, "codec ausente", null, false)); assertTrue(lib.message.value!!.startsWith("Formato incompatível"))
        assertNull(lib.import("x", audio(0.01f), null, null, false)); assertTrue(lib.message.value!!.contains("curto"))
        assertNull(lib.import("x", audio(61f), null, null, true)); assertTrue(lib.message.value!!.contains("longo"))
        assertNull(lib.import("x", audio(1f, v = 0f), null, null, false)); assertTrue(lib.message.value!!.contains("silêncio"))
        assertNull(lib.import("x", audio(1f, ch = 6), null, null, false))
        val shot = lib.import("Meu kick", audio(0.4f, 1), null, null, false)!!
        assertEquals(SoundKind.PERC.name, shot.kind); assertTrue(File(shot.file!!).exists())
        val lp = lib.import("Meu loop", audio(4f), null, null, true)!!  // 4 s = 2 bars at 120
        assertEquals(120f, lp.bpm, 0.01f); assertEquals(2, lp.bars)
        assertEquals("one user pack created", 1, lib.store.value.packs.size)
        assertEquals(SoundLibrary.USER_PACK, lib.store.value.packs[0].name)
        assertEquals(2, lib.store.value.packs[0].items.size)
        assertEquals(lib.store.value, saved.last())
        val pid = lib.createPack("Set de sábado")!!
        val other = lib.import("Vinheta", audio(1f), null, pid, false)!!
        assertEquals(pid, other.packId)
        lib.deleteItem(shot.id)
        assertFalse(File(shot.file).exists())
        lib.deletePack(pid)
        assertFalse(File(other.file!!).exists())
        assertEquals(1, lib.store.value.packs.size)
        assertEquals(124f, SoundLibrary.guessBpm(240f * 4 / 124f), 0.01f)  // 4 bars at 124
        assertEquals(0f, SoundLibrary.guessBpm(0f))
        assertTrue(lib.results(SoundFilter(query = "meu loop")).single().id == lp.id)
    }

    // ------------------------------------------------------------------ remix controller
    private class FakeDrums : RemixDrums {
        var pattern: String? = null; var follow = false; var plays = 0; var stops = 0
        override fun patterns() = listOf("mandelao" to "Funk Mandelão 150", "four" to "Four on the floor")
        override fun loadPattern(id: String) { pattern = id }
        override fun setFollowClock(on: Boolean) { follow = on }
        override fun play() { plays++ }
        override fun stop() { stops++ }
    }

    @Test fun remixSeparatesMixesReplacesDrumsAndExports() = runTest {
        val djBridge = FakeDjBridge { 1_000_000_000L }
        val uri = "content://docs/song.mp3"
        val e = DjTrackEntry(DjLibrary.idFor(uri), uri, "Song", "", "", 3_000L, bpm = 128f, firstBeat = 0.2, analysisVersion = DjController.ANALYSIS_VERSION)
        val dj = DjController(djBridge, DjState(library = listOf(e)), {}, FakeDecoder(), FakeLibrary(), DjCache(File(dir, "cache")), this,
            io = StandardTestDispatcher(testScheduler))
        val drums = FakeDrums()
        val remix = RemixController(bridge, djBridge, dj, File(dir, "stems"), File(dir, "export"), this, StandardTestDispatcher(testScheduler),
            drums = drums, fxIndex = { if (it == "echo") 3 else null })
        remix.open(e.id); advanceUntilIdle()
        var s = remix.state.value
        assertEquals("Song", s.title); assertFalse(s.preparing); assertNull(s.error)
        assertEquals(128f, bridge.last(StudioBridge.R_GRID))
        // opening separates by itself: vocal / drums / bass work without an extra step
        assertTrue(s.stemsReady); assertEquals(1f, s.progress)
        assertEquals(1, bridge.separations)
        assertEquals(4, bridge.remixLoads.last().second!!.count { it != 0L })
        remix.separate(); advanceUntilIdle()
        assertEquals("already separated: nothing to do", 1, bridge.separations)
        // re-opening finds the stems on disk (no second separation)
        remix.open(e.id); advanceUntilIdle()
        assertTrue(remix.state.value.stemsReady); assertEquals(1, bridge.separations)
        // mixer
        remix.toggleMute(Stem.VOCALS.ordinal)
        assertEquals(1f, bridge.last(StudioBridge.R_MUTE, 0))
        remix.toggleSolo(Stem.BASS.ordinal)
        assertEquals(1f, bridge.last(StudioBridge.R_SOLO, 2))
        remix.setGain(Stem.OTHER.ordinal, -6f)
        assertEquals(-6f, bridge.last(StudioBridge.R_GAIN, 3))
        remix.setFx(Stem.OTHER.ordinal, "echo")
        assertEquals(1f, bridge.last(StudioBridge.R_FX_ON, 3))
        remix.setFx(Stem.OTHER.ordinal, "nope")
        assertTrue(remix.message.value!!.contains("indisponível"))
        // tempo and drum replacement: funk 150
        remix.setTargetBpm(150f)
        assertEquals(150f, bridge.last(StudioBridge.R_TARGET_BPM))
        remix.setReplaceDrums(true, "mandelao")
        assertEquals("mandelao", drums.pattern); assertTrue(drums.follow)
        assertEquals(1f, bridge.last(StudioBridge.R_DRUMS)); assertEquals("drum stem muted", 1f, bridge.last(StudioBridge.R_MUTE, 1))
        remix.play()
        assertEquals(true, bridge.playing); assertEquals(1, drums.plays)
        remix.pause()
        assertEquals(false, bridge.playing); assertEquals(1, drums.stops)
        // export: solo bass → only bass in the mix
        remix.exportMix(); advanceUntilIdle()
        assertEquals(listOf(0f, 0f, 1f, 0f), bridge.lastMixGains!!.toList())
        remix.toggleSolo(Stem.BASS.ordinal)
        remix.exportMix(); advanceUntilIdle()
        val g = bridge.lastMixGains!!
        assertEquals("muted vocals", 0f, g[0]); assertEquals("replaced drums", 0f, g[1]); assertEquals(1f, g[2]); assertEquals(0.501f, g[3], 0.001f)
        remix.exportStems(); advanceUntilIdle()
        assertEquals(4, bridge.wavs.count { it.contains("Song_") && !it.contains("remix") })
        remix.setReplaceDrums(false)
        assertFalse(drums.follow); assertEquals(0f, bridge.last(StudioBridge.R_MUTE, 1))
        remix.close()
        assertEquals(0L, bridge.remixLoads.last().first)
        assertTrue("every handle released", djBridge.tracks.values.all { it.refs <= 1 })
    }

    @Test fun remixWithoutBpmCannotChangeTempoAndFailedSeparationCleansUp() = runTest {
        val djBridge = FakeDjBridge { 1_000_000_000L }
        val uri = "content://docs/nobpm.mp3"
        val e = DjTrackEntry(DjLibrary.idFor(uri), uri, "NoBpm", "", "", 3_000L)
        val dj = DjController(djBridge, DjState(library = listOf(e)), {}, FakeDecoder(), FakeLibrary(), DjCache(File(dir, "cache2")), this,
            io = StandardTestDispatcher(testScheduler))
        val remix = RemixController(bridge, djBridge, dj, File(dir, "stems2"), File(dir, "export2"), this, StandardTestDispatcher(testScheduler))
        bridge.separateOk = false
        remix.open(e.id); advanceUntilIdle()
        remix.setTargetBpm(150f)
        assertTrue(remix.message.value!!.contains("BPM"))
        assertFalse(remix.state.value.stemsReady); assertNotNull(remix.state.value.error)
        // without stems the vocal / drums / bass controls refuse with a reason (they used to do nothing silently)
        val before = bridge.remixSets.size
        remix.toggleMute(Stem.VOCALS.ordinal)
        assertTrue(remix.message.value!!.contains("Separe"))
        assertFalse(remix.state.value.stems[0].mute)
        assertEquals(before, bridge.remixSets.size)
        remix.toggleMute(Stem.OTHER.ordinal)
        assertTrue("OTHER (the whole track before separation) still works", remix.state.value.stems[3].mute)
        assertTrue(File(dir, "stems2").walk().none { it.isFile })
    }
}
