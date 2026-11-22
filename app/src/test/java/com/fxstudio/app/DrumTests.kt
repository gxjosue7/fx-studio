package com.fxstudio.app

import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.engine.DrumCatalog
import com.fxstudio.app.state.DecodedAudio
import com.fxstudio.app.state.DrumBridge
import com.fxstudio.app.state.DrumController
import com.fxstudio.app.state.DrumFactory
import com.fxstudio.app.state.DrumPadMode
import com.fxstudio.app.state.DrumPoll
import com.fxstudio.app.state.DrumState
import com.fxstudio.app.state.DrumStore
import com.fxstudio.app.state.FileSampleStore
import com.fxstudio.app.state.NoteFx
import com.fxstudio.app.state.SampleStore
import com.fxstudio.app.state.SlotTarget
import com.fxstudio.app.state.UserSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

fun loadDrums(): DrumCatalog {
    val text = DrumTests::class.java.classLoader!!.getResource("drums.json")!!.readText()
    return DrumCatalog.parse(text)
}

/** Records every call that would reach the native DrumEngine. */
class FakeDrumBridge : DrumBridge {
    val calls = mutableListOf<String>()
    val sounds = HashMap<Int, Int>()
    val params = HashMap<Pair<Int, Int>, Float>()
    val slots = HashMap<Pair<Int, Int>, Int>()
    val slotEnabled = HashMap<Pair<Int, Int>, Boolean>()
    val slotParams = HashMap<Triple<Int, Int, Int>, Float>()
    val globals = HashMap<Int, Float>()
    var patternData = IntArray(64 * 32)
    var patternPushes = 0
    val tracks = HashMap<Int, Pair<Boolean, Boolean>>()
    val samples = HashMap<Int, Int>()
    override fun setSound(pad: Int, sound: Int) { calls += "sound:$pad"; sounds[pad] = sound }
    override fun setParam(pad: Int, param: Int, value: Float) { calls += "param:$pad:$param"; params[pad to param] = value }
    override fun trigger(pad: Int, velocity: Float) { calls += "trigger:$pad:$velocity" }
    override fun release(pad: Int) { calls += "release:$pad" }
    override fun stopAll() { calls += "stop" }
    override fun resetPadStates() { calls += "reset" }
    override fun perform(action: Int, velocity: Float) { calls += "perform:$action" }
    override fun setSlot(target: Int, slot: Int, effect: Int): Boolean {
        calls += "slot:$target:$slot:$effect"; slots[target to slot] = effect; slotEnabled.remove(target to slot); return true
    }
    override fun setSlotEnabled(target: Int, slot: Int, on: Boolean) { calls += "slotOn:$target:$slot:$on"; slotEnabled[target to slot] = on }
    override fun setSlotMix(target: Int, slot: Int, mix: Float) { calls += "slotMix:$target:$slot" }
    override fun setSlotParam(target: Int, slot: Int, param: Int, value: Float) { calls += "slotParam:$target:$slot:$param"; slotParams[Triple(target, slot, param)] = value }
    override fun setGlobal(id: Int, value: Float) { calls += "global:$id"; globals[id] = value }
    override fun setPattern(values: IntArray) { patternPushes++; patternData = values.copyOf() }
    override fun getPattern(out: IntArray) { patternData.copyInto(out) }
    override fun setTrack(track: Int, mute: Boolean, solo: Boolean) { tracks[track] = mute to solo }
    override fun loadSample(slot: Int, data: FloatArray, frames: Int, channels: Int, sampleRate: Float): Boolean { samples[slot] = frames; return true }
    override fun clearSample(slot: Int) { samples.remove(slot) }
}

class MemSampleStore : SampleStore {
    val files = HashMap<Int, DecodedAudio>()
    override fun write(slot: Int, audio: DecodedAudio): String { files[slot] = audio; return "mem$slot" }
    override fun read(sample: UserSample): DecodedAudio? = files[sample.slot]
    override fun delete(sample: UserSample) { files.remove(sample.slot) }
}

class DrumTests {
    private val cat = loadDrums()
    private val rack = loadCatalog()
    private var saved: DrumState? = null
    private fun controller(bridge: DrumBridge = FakeDrumBridge(), initial: DrumState = DrumState(), store: SampleStore? = MemSampleStore()) =
        DrumController(cat, rack, bridge, initial, { saved = it }, store)

    // ---------------------------------------------------------------- catalog
    @Test fun catalogHas45SoundsIn7Groups() {
        assertEquals(45, cat.sounds.size)
        assertEquals(7, cat.groups.size)
        assertEquals(listOf(6, 6, 5, 5, 4, 10, 9), (0..6).map { g -> cat.sounds.count { it.group == g } })
        assertEquals(45, cat.sounds.map { it.id }.toSet().size)
        assertEquals(16, cat.padParams.size)
        listOf("bpm", "swing", "steps", "loop", "playing", "record", "quantize", "master_volume", "random_perc", "humanize")
            .forEach { assertTrue(it, cat.global(it) >= 0) }
        assertEquals(64, cat.limits.maxPads)
        assertEquals(32, cat.limits.maxSteps)
    }

    @Test fun drumEffectsAreChainIndexedAfterTheRack() {
        assertEquals(14, cat.drumEffects.size)
        assertEquals((60 until 74).toList(), cat.drumEffects.map { it.slot })
        assertEquals(22, cat.library.size)
        for (e in cat.library) assertTrue(e.effect.id, cat.chainIndex(e.effect.id, rack) >= 0)
        assertEquals(rack.byId("saturation")!!.slot, cat.chainIndex("saturation", rack))
        assertEquals(-1, cat.chainIndex("nope", rack))
        val impact = cat.library.filter { it.group == "impact" }.map { it.effect.id }
        assertTrue(impact.containsAll(listOf("punch", "transient", "drum_comp", "drum_limiter", "parallel_comp", "soft_clip", "hard_clip", "saturation", "distortion")))
    }

    // ---------------------------------------------------------------- factory kits / patterns
    @Test fun factoryKitsAreValidAndDistinct() {
        val kits = DrumFactory.allKits(cat)
        assertEquals(13, kits.size)
        val genres = listOf("acoustic", "electronic", "hiphop", "trap", "house", "techno", "edm", "rock", "lofi", "industrial", "percussion", "experimental")
        assertTrue(kits.map { it.id }.containsAll(genres))
        val signatures = HashSet<String>()
        for (k in kits) {
            assertTrue(k.id, k.pads.size in 8..64)
            assertEquals(k.id, k.pads.size, k.pads.map { it.id }.toSet().size)
            for (p in k.pads) {
                assertNotNull("${k.id}/${p.id}: ${p.sound}", cat.sound(p.sound))
                assertTrue(p.chain.size <= cat.limits.padSlots)
                p.chain.forEach { s ->
                    val def = cat.effectDef(s.effectId, rack)
                    assertNotNull("${k.id}/${p.id}: ${s.effectId}", def)
                    s.params.keys.forEach { pid -> assertTrue("${s.effectId}.$pid", def!!.params.any { it.id == pid }) }
                }
            }
            (k.groups.values.map { it.chain } + listOf(k.master.chain)).flatten().forEach { s ->
                val def = cat.effectDef(s.effectId, rack)
                assertNotNull("${k.id}: ${s.effectId}", def)
                s.params.keys.forEach { pid -> assertTrue("${s.effectId}.$pid", def!!.params.any { it.id == pid }) }
            }
            signatures += k.pads.map { it.sound + "@" + it.pitch + "/" + it.decay + "/" + it.tone }.sorted().joinToString()
        }
        assertEquals("every kit has its own sound combination", kits.size, signatures.size)
        assertEquals(45, kits.first { it.id == "all" }.pads.size)
    }

    @Test fun rhythmPresetsResolveOnEveryDrumKit() {
        assertTrue(DrumFactory.patterns.size >= 12)
        for (p in DrumFactory.patterns) {
            p.tracks.values.forEach { t -> assertEquals(32, t.size); assertTrue(t.all { it in 0..127 }) }
            assertTrue(p.steps == 16 || p.steps == 32)
        }
        for (k in DrumFactory.allKits(cat).filter { it.id != "percussion" && it.id != "experimental" }) {
            val r = DrumFactory.resolvePattern(DrumFactory.patterns.first { it.id == "rock" }, k, cat)
            assertTrue("${k.id}: kick", r.tracks.keys.any { id -> cat.sound(k.pads.first { it.id == id }.sound)?.group == DrumCatalog.G_KICK })
            assertTrue("${k.id}: ${r.tracks.keys}", r.tracks.size >= 3)
        }
        val latin = DrumFactory.resolvePattern(DrumFactory.patterns.first { it.id == "latin" }, DrumFactory.kits.first { it.id == "percussion" }, cat)
        assertTrue(latin.tracks.size >= 4)
    }

    // ---------------------------------------------------------------- native sync by diff
    @Test fun initialPushSendsWholeKitThenOnlyDiffs() {
        val b = FakeDrumBridge()
        val c = controller(b)
        assertEquals(64, b.calls.count { it.startsWith("sound:") })
        val kick = c.pads.indexOfFirst { it.id == "kick" }
        assertEquals(cat.sound(c.pads[kick].sound)!!.index, b.sounds[kick])
        assertEquals(-1, b.sounds[c.pads.size])  // unused native pads are empty
        assertEquals(1, b.patternPushes)
        b.calls.clear()
        c.updatePad(kick) { it.copy(pitch = 5f) }
        assertEquals(listOf("param:$kick:${cat.param("pitch")}"), b.calls)
        assertEquals(5f, b.params[kick to cat.param("pitch")])
        b.calls.clear()
        c.updatePad(kick) { it.copy(pitch = 5f) }
        assertTrue("no change, no call", b.calls.isEmpty())
    }

    @Test fun slotEffectsCreatedOnceAndParamsDiffed() {
        val b = FakeDrumBridge()
        val c = controller(b)
        c.selectKit("electronic")
        b.calls.clear()
        val t = SlotTarget.Pad(0)
        c.setSlotEffect(t, 0, "drum_comp")
        val ci = cat.chainIndex("drum_comp", rack)
        assertEquals(ci, b.slots[0 to 0])
        assertTrue(b.calls.contains("slotOn:0:0:true"))
        assertEquals(cat.drumEffects.first { it.id == "drum_comp" }.params.size, b.calls.count { it.startsWith("slotParam:0:0:") })
        b.calls.clear()
        c.setSlotParam(t, 0, "ratio", 8f)
        assertEquals(listOf("slotParam:0:0:1"), b.calls)
        b.calls.clear()
        c.setSlotEnabled(t, 0, false)
        assertEquals(listOf("slotOn:0:0:false"), b.calls)
        b.calls.clear()
        c.updatePad(0) { it.copy(volumeDb = -3f) }
        assertFalse("unrelated edit must not recreate the effect", b.calls.any { it.startsWith("slot:") })
        c.setSlotEffect(t, 0, null)
        assertEquals(-1, b.slots[0 to 0])
        // group and master targets
        c.setSlotEffect(SlotTarget.Group(DrumCatalog.G_SNARE), 0, "transient")
        assertEquals(cat.chainIndex("transient", rack), b.slots[cat.limits.targetGroup + 1 to 0])
        c.setSlotEffect(SlotTarget.Master, 3, "lofi")  // appended after the kit's master compressor
        assertEquals(cat.chainIndex("drum_comp", rack), b.slots[cat.limits.targetMaster to 0])
        assertEquals(rack.byId("lofi")!!.slot, b.slots[cat.limits.targetMaster to 1])
    }

    @Test fun drumFxAllOffDisablesEverySlotAndNoteFx() {
        val b = FakeDrumBridge()
        val c = controller(b)
        c.selectKit("experimental")
        assertTrue(c.activeFxCount() > 0)
        c.drumFxAllOff()
        assertEquals(0, c.activeFxCount())
        assertTrue(b.slotEnabled.values.none { it })
        assertTrue(c.pads.all { it.noteFx == NoteFx.NONE })
        // settings are kept (only switched off)
        assertTrue(c.pads.any { it.chain.isNotEmpty() })
    }

    // ---------------------------------------------------------------- pads
    @Test fun padsAddDuplicateMoveDeleteReset() {
        val c = controller()
        val n = c.pads.size
        assertTrue(c.addPad("cowbell"))
        assertEquals(n + 1, c.pads.size)
        assertEquals("cowbell", c.pads.last().sound)
        assertTrue(c.duplicatePad(0))
        assertEquals(c.pads[0].sound, c.pads[1].sound)
        assertNotEquals(c.pads[0].id, c.pads[1].id)
        val first = c.pads[0].id
        c.movePad(0, 1)
        assertEquals(first, c.pads[1].id)
        c.updatePad(1) { it.copy(volumeDb = -20f, pitch = 7f) }
        c.resetPad(1)
        assertEquals(0f, c.pads[1].pitch)
        c.deletePad(1)
        assertFalse(c.pads.any { it.id == first })
        while (c.addPad("clap")) Unit
        assertEquals(64, c.pads.size)
        assertFalse(c.addPad("clap"))
    }

    @Test fun triggerVelocityIsClampedAndModesPushed() {
        val b = FakeDrumBridge()
        val c = controller(b)
        c.trigger(0, 3f)
        assertTrue(b.calls.last().startsWith("trigger:0:1.0"))
        c.trigger(99, 1f)
        assertFalse(b.calls.last().startsWith("trigger:99"))
        c.updatePad(0) { it.copy(mode = DrumPadMode.RETRIGGER, choke = 3) }
        assertEquals(DrumPadMode.RETRIGGER.ordinal.toFloat(), b.params[0 to cat.param("mode")])
        assertEquals(3f, b.params[0 to cat.param("choke")])
        // default choke comes from the sound (hi-hats share group 1)
        val hh = c.pads.indexOfFirst { it.sound == "hat_closed" }
        assertEquals(1f, b.params[hh to cat.param("choke")])
    }

    // ---------------------------------------------------------------- kits CRUD
    @Test fun kitsSaveRenameDuplicateDeleteRestore() {
        val c = controller()
        c.selectKit("rock")
        c.updatePad(0) { it.copy(volumeDb = -9f) }
        assertTrue(c.kitDirty())
        c.revertKit()
        assertFalse(c.kitDirty())
        c.updatePad(0) { it.copy(volumeDb = -9f) }
        val id = c.saveKitAs("Meu Rock")
        assertEquals(id, c.state.value.kitId)
        assertFalse(c.state.value.kits.first { it.id == id }.builtIn)
        assertEquals(-9f, c.state.value.kits.first { it.id == id }.pads[0].volumeDb)
        c.renameKit(id, "Rock Pesado")
        assertEquals("Rock Pesado", c.kit.name)
        val dup = c.duplicateKit(id)!!
        assertTrue(c.state.value.kits.first { it.id == dup }.name.startsWith("Rock Pesado"))
        assertTrue(c.deleteKit(dup))
        assertFalse("factory kits cannot be deleted", c.deleteKit("rock"))
        // modify + save a factory kit, then restore the originals
        c.selectKit("house")
        c.updatePad(0) { it.copy(pitch = 12f) }
        c.saveKit()
        assertEquals(12f, c.state.value.kits.first { it.id == "house" }.pads[0].pitch)
        c.restoreFactoryKits()
        assertEquals(0f, c.state.value.kits.first { it.id == "house" }.pads[0].pitch)
        assertNotNull("user kits survive", c.state.value.kits.firstOrNull { it.id == id })
        c.selectKit("trap")
        c.updatePad(0) { it.copy(decay = 3f) }
        c.saveKit()
        c.restoreOriginalKit()
        assertEquals(DrumFactory.kits.first { it.id == "trap" }.pads[0], c.pads[0])
        assertTrue(c.deleteKit(id))
    }

    // ---------------------------------------------------------------- sequencer
    @Test fun stepsCycleAndPatternReachesEngine() {
        val b = FakeDrumBridge()
        val c = controller(b)
        c.loadPattern("empty")
        val pid = c.pads[2].id
        c.cycleStep(pid, 5)
        assertEquals(100, c.stepValue(pid, 5))
        assertEquals(100, b.patternData[2 * 32 + 5])
        c.cycleStep(pid, 5); assertEquals(127, c.stepValue(pid, 5))
        c.cycleStep(pid, 5); assertEquals(60, c.stepValue(pid, 5))
        c.cycleStep(pid, 5); assertEquals(0, c.stepValue(pid, 5))
        assertEquals(0, b.patternData[2 * 32 + 5])
        c.toggleMute(pid)
        assertEquals(true to false, b.tracks[2])
        c.toggleSolo(c.pads[0].id)
        assertEquals(false to true, b.tracks[0])
        c.play()
        assertEquals(1f, b.globals[cat.global("playing")])
        c.setSeq { it.copy(bpm = 150f, swing = 0.4f, steps = 32) }
        assertEquals(150f, b.globals[cat.global("bpm")])
        assertEquals(32f, b.globals[cat.global("steps")])
        c.stop()
        assertEquals(0f, b.globals[cat.global("playing")])
        c.setSeq { it.copy(bpm = 999f) }
        assertEquals(300f, c.state.value.seq.bpm)
    }

    @Test fun patternsLoadSaveDeleteAndSurviveKitSwitch() {
        val c = controller()
        c.selectKit("electronic")
        c.loadPattern("four")
        assertEquals(124f, c.state.value.seq.bpm)
        val kickTrack = c.state.value.pattern.tracks["kick"]!!
        assertEquals(listOf(0, 4, 8, 12), kickTrack.withIndex().filter { it.value > 0 }.map { it.index })
        c.cycleStep("kick", 2)
        val id = c.savePatternAs("Minha batida")
        assertEquals(id, c.state.value.patternId)
        assertEquals(100, c.state.value.patterns.first { it.id == id }.tracks["kick"]!![2])
        c.selectKit("house")  // same standard pad ids: the groove keeps playing
        assertEquals(100, c.stepValue("kick", 2))
        c.loadPattern("rock")
        c.loadPattern(id)
        assertEquals(100, c.stepValue("kick", 2))
        assertFalse(c.deletePattern("rock"))
        assertTrue(c.deletePattern(id))
        assertNull(c.state.value.patterns.firstOrNull { it.id == id })
    }

    @Test fun recordedHitsArePulledBackFromTheEngine() {
        val b = FakeDrumBridge()
        val c = controller(b)
        c.loadPattern("empty")
        c.onPoll(DrumPoll(patternVersion = 1))
        b.patternData[0 * 32 + 3] = 110  // the audio thread recorded a hit on pad 0 / step 3
        c.onPoll(DrumPoll(patternVersion = 2))
        assertEquals(110, c.stepValue(c.pads[0].id, 3))
    }

    // ---------------------------------------------------------------- involuntary-trigger guards
    @Test fun padLayoutChangesResetRepeatsButEditsDoNot() {
        val b = FakeDrumBridge()
        val c = controller(b)
        fun resets() = b.calls.count { it == "reset" }
        val r0 = resets()
        c.updatePad(0) { it.copy(volumeDb = -2f, mode = DrumPadMode.REPEAT) }
        c.setSlotEffect(SlotTarget.Pad(0), 0, "drum_comp")
        c.setSeq { it.copy(bpm = 99f) }
        c.cycleStep(c.pads[0].id, 3)
        assertEquals("parameter / effect / sequencer edits keep running repeats", r0, resets())
        c.selectKit("techno"); assertEquals(r0 + 1, resets())
        c.movePad(0, 1); assertEquals(r0 + 2, resets())
        c.duplicatePad(0); assertEquals(r0 + 3, resets())
        c.deletePad(1); assertEquals(r0 + 4, resets())
        c.addPad("clap"); assertEquals(r0 + 5, resets())
        c.revertKit(); assertTrue(resets() >= r0 + 5)
        assertFalse("no edit ever triggers a pad", b.calls.any { it.startsWith("trigger:") || it.startsWith("perform:") })
    }

    @Test fun accidentalRandomPercFromOldVersionIsCleared() {
        val old = DrumState(version = 1, seq = com.fxstudio.app.state.SequencerSettings(randomPerc = 0.5f, humanize = 0.4f, bpm = 101f))
        val c = controller(initial = old)
        assertEquals(0f, c.state.value.seq.randomPerc)
        assertEquals(0f, c.state.value.seq.humanize)
        assertEquals(2, c.state.value.version)
        c.setSeq { it.copy(randomPerc = 0.3f) }
        val c2 = controller(initial = saved!!)
        assertEquals("a deliberate value set in v2 is kept", 0.3f, c2.state.value.seq.randomPerc)
    }

    @Test fun pollParsesRepeatFlagsAndStaleCount() {
        val pads = 64
        val buf = FloatArray(6 + 3 * pads)
        buf[5 + 2 * pads + 7] = 1f
        buf[5 + 3 * pads] = 12f
        val p = DrumPoll.from(buf, pads)
        assertTrue(p.repeating[7])
        assertFalse(p.repeating[6])
        assertEquals(12, p.stale)
    }

    // ---------------------------------------------------------------- persistence
    @Test fun stateRoundTripsThroughJsonAndFile() {
        val c = controller()
        c.selectKit("lofi")
        c.updatePad(1) { it.copy(pan = -0.4f, mode = DrumPadMode.GATE, noteFx = NoteFx.ECHO) }
        c.setSlotEffect(SlotTarget.Pad(1), 0, "bitcrusher")
        c.setSlotParam(SlotTarget.Pad(1), 0, "bits", 4f)
        c.setSeq { it.copy(bpm = 87f, swing = 0.3f) }
        c.savePatternAs("Chill")
        val s = saved!!
        val back = DrumStore.decode(DrumStore.encode(s))
        assertEquals(s, back)
        val dir = Files.createTempDirectory("drums").toFile()
        val f = File(dir, "drums.json")
        DrumStore(f, null).save(s)
        val loaded = DrumStore(f, null).load()
        assertEquals(s, loaded)
        // a restarted controller restores everything and re-pushes it
        val b2 = FakeDrumBridge()
        val c2 = controller(b2, loaded)
        assertEquals("lofi", c2.state.value.kitId)
        assertEquals(DrumPadMode.GATE, c2.pads[1].mode)
        assertEquals(87f, b2.globals[cat.global("bpm")])
        assertEquals(rack.byId("bitcrusher")!!.slot, b2.slots[1 to 0])
        assertEquals(4f, b2.slotParams[Triple(1, 0, 0)])
        assertFalse(File(dir, "presets.json").exists())
        dir.deleteRecursively()
    }

    @Test fun corruptFileFallsBackToFactory() {
        val dir = Files.createTempDirectory("drums").toFile()
        val f = File(dir, "drums.json").apply { writeText("{not json") }
        val st = DrumStore(f, null).load()
        val c = controller(initial = st)
        assertEquals(13, c.state.value.kits.size)
        dir.deleteRecursively()
    }

    // ---------------------------------------------------------------- samples
    @Test fun samplesImportAssignDelete() {
        val b = FakeDrumBridge()
        val store = MemSampleStore()
        val c = controller(b, store = store)
        val audio = DecodedAudio(FloatArray(2000) { (it % 50) / 50f }, 1000, 2, 44100f)
        val slot = c.importSample("Minha caixa", audio, assignToPad = 0)
        assertEquals(0, slot)
        assertEquals(1000, b.samples[0])
        assertEquals(cat.limits.sampleBase, b.sounds[0])
        assertEquals("Minha caixa", c.displayName(c.pads[0]))
        // reload at start-up
        val c2 = controller(FakeDrumBridge().also { fb -> c2Bridge = fb }, saved!!, store)
        assertEquals(1, c2.loadStoredSamples())
        assertEquals(1000, c2Bridge!!.samples[0])
        c.deleteSample(0)
        assertEquals(-1, b.sounds[0])
        assertEquals("Sample removido", c.displayName(c.pads[0]))
        for (i in 0 until cat.limits.sampleSlots) assertEquals(i, c.importSample("s$i", audio))
        assertEquals(-1, c.importSample("full", audio))
    }
    private var c2Bridge: FakeDrumBridge? = null

    @Test fun fileSampleStoreRoundTrip() {
        val dir = Files.createTempDirectory("smp").toFile()
        val st = FileSampleStore(dir)
        val a = DecodedAudio(FloatArray(10) { it / 10f - 0.5f }, 5, 2, 48000f)
        val name = st.write(3, a)
        val back = st.read(UserSample(3, "x", name, 5, 2, 48000f))!!
        assertEquals(a.data.toList(), back.data.toList())
        st.delete(UserSample(3, "x", name, 5, 2, 48000f))
        assertNull(st.read(UserSample(3, "x", name, 5, 2, 48000f)))
        dir.deleteRecursively()
    }

    private fun wav(channels: Int, rate: Int, bits: Int, format: Int, frames: Int, sample: (Int, Int) -> Double): ByteArray {
        val bps = bits / 8
        val data = ByteBuffer.allocate(frames * channels * bps).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) for (c in 0 until channels) {
            val v = sample(f, c)
            when {
                format == 3 -> data.putFloat(v.toFloat())
                bps == 2 -> data.putShort((v * 32767).toInt().toShort())
                bps == 3 -> { val x = (v * 8388607).toInt(); data.put((x and 0xFF).toByte()); data.put((x shr 8 and 0xFF).toByte()); data.put((x shr 16).toByte()) }
                else -> data.put(((v * 127) + 128).toInt().toByte())
            }
        }
        val body = data.array()
        val bb = ByteBuffer.allocate(44 + 12 + body.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + 12 + body.size); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(format.toShort()); bb.putShort(channels.toShort()); bb.putInt(rate)
        bb.putInt(rate * channels * bps); bb.putShort((channels * bps).toShort()); bb.putShort(bits.toShort())
        bb.put("LIST".toByteArray()); bb.putInt(4); bb.put("INFO".toByteArray())  // extra chunk must be skipped
        bb.put("data".toByteArray()); bb.putInt(body.size); bb.put(body)
        return bb.array()
    }

    @Test fun wavParserHandlesCommonFormats() {
        val s16 = SampleDecoder.parseWav(wav(2, 44100, 16, 1, 100) { f, c -> if (c == 0) 0.5 else -0.25 })
        assertEquals(2, s16.channels); assertEquals(100, s16.frames); assertEquals(44100f, s16.sampleRate)
        assertEquals(0.5f, s16.data[0], 1e-3f); assertEquals(-0.25f, s16.data[1], 1e-3f)
        val s24 = SampleDecoder.parseWav(wav(1, 48000, 24, 1, 64) { f, _ -> f / 64.0 - 0.5 })
        assertEquals(1, s24.channels); assertEquals(-0.5f, s24.data[0], 1e-4f)
        val f32 = SampleDecoder.parseWav(wav(1, 22050, 32, 3, 10) { _, _ -> 0.125 })
        assertEquals(0.125f, f32.data[5], 1e-6f)
        val u8 = SampleDecoder.parseWav(wav(1, 8000, 8, 1, 10) { _, _ -> 0.0 })
        assertEquals(0f, u8.data[3], 0.01f)
        val long = SampleDecoder.parseWav(wav(1, 8000, 16, 1, 8000 * 12) { _, _ -> 0.1 })
        assertEquals((SampleDecoder.MAX_SECONDS * 8000).toInt(), long.frames)
        assertTrue(runCatching { SampleDecoder.parseWav(ByteArray(10)) }.isFailure)
    }
}
