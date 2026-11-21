package com.fxstudio.app

import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.sessionfx.DirectFilter
import com.fxstudio.app.sessionfx.DirectFxEngine
import com.fxstudio.app.sessionfx.DirectSettings
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.state.EngineBridge
import com.fxstudio.app.state.FactoryPresets
import com.fxstudio.app.state.FxController
import com.fxstudio.app.state.PersistedState
import com.fxstudio.app.state.PresetRepository
import com.fxstudio.app.validation.Answer
import com.fxstudio.app.validation.Compat
import com.fxstudio.app.validation.Compatibility
import com.fxstudio.app.validation.LabMode
import com.fxstudio.app.validation.LabProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Records every call that would reach the native engine. */
class FakeBridge : EngineBridge {
    val enabled = mutableMapOf<Int, Boolean>()
    val intensity = mutableMapOf<Int, Float>()
    val params = mutableMapOf<Pair<Int, Int>, Float>()
    val globals = mutableMapOf<Int, Float>()
    var lastOrder: IntArray = IntArray(0)
    var allOffCalls = 0
    override fun setEnabled(slot: Int, on: Boolean) { enabled[slot] = on }
    override fun setIntensity(slot: Int, value: Float) { intensity[slot] = value }
    override fun setParam(slot: Int, param: Int, value: Float) { params[slot to param] = value }
    override fun setOrder(order: IntArray) { lastOrder = order }
    override fun setGlobal(id: Int, value: Float) { globals[id] = value }
    override fun allOff() { allOffCalls++; enabled.keys.toList().forEach { enabled[it] = false } }
}

/** Catalog JSON produced by the native test binary (native-tests) — the real C++ descriptors. */
fun loadPads(): com.fxstudio.app.engine.PadCatalog {
    val text = FxStateTests::class.java.classLoader!!.getResource("pads.json")!!.readText()
    return com.fxstudio.app.engine.PadCatalog.parse(text)
}

fun loadCatalog(): Catalog {
    val text = FxStateTests::class.java.classLoader!!.getResource("catalog.json")!!.readText()
    return Catalog.parse(text)
}

class FxStateTests {
    private val catalog = loadCatalog()

    @Test fun catalogHasSixtyEffectsInSixCategories() {
        assertEquals(60, catalog.effects.size)
        FxCategory.entries.forEach { c -> assertEquals("category ${c.key}", 10, catalog.effects.count { FxCategory.of(it.category) == c }) }
        assertEquals(catalog.effects.size, catalog.effects.map { it.id }.toSet().size)
        catalog.effects.forEachIndexed { i, e -> assertEquals(i, e.slot) }
    }

    @Test fun requiredEffectsAndParamsExist() {
        // Examples explicitly required by the specification.
        val echo = catalog.byId("echo")!!
        listOf("feedback", "time", "mix", "width").forEach { assertTrue("echo.$it", echo.paramIndex(it) >= 0) }
        val reverb = catalog.byId("hall_reverb")!!
        listOf("size", "decay", "damping", "mix").forEach { assertTrue("hall.$it", reverb.paramIndex(it) >= 0) }
        val flanger = catalog.byId("flanger")!!
        listOf("rate", "depth", "feedback", "mix").forEach { assertTrue("flanger.$it", flanger.paramIndex(it) >= 0) }
        val phaser = catalog.byId("phaser")!!
        listOf("rate", "stages", "depth", "feedback").forEach { assertTrue("phaser.$it", phaser.paramIndex(it) >= 0) }
        val lp = catalog.byId("low_pass")!!
        listOf("cutoff", "resonance").forEach { assertTrue("lp.$it", lp.paramIndex(it) >= 0) }
    }

    @Test fun paramMappingRoundTripsAndRespectsScales() {
        for (e in catalog.effects) for (p in e.params) {
            for (t in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                val v = p.fromNormalized(t)
                assertTrue("${e.id}.${p.id} in range", v >= p.min - 1e-3f && v <= p.max + 1e-3f)
                if (!p.isInt && !p.isChoice) assertEquals("${e.id}.${p.id} round trip", t, p.toNormalized(v), 1e-3f)
            }
            if (p.isChoice) assertEquals("${e.id}.${p.id} choices", (p.max - p.min + 1).toInt(), p.choices.size)
            assertTrue(p.format(p.def).isNotBlank())
        }
    }

    @Test fun factoryPresetsReferenceRealEffectsAndParams() {
        assertEquals(10, FactoryPresets.all.size)
        val names = FactoryPresets.all.map { it.name }
        listOf("Ambient Space", "Deep Echo", "Psychedelic", "Retro Tape", "Dreamy", "Electronic", "Lo-Fi", "Massive Reverb",
            "Flanger Waves", "Glitch Mode").forEach { assertTrue(it, it in names) }
        for (p in FactoryPresets.all) for (fx in p.effects) {
            val d = catalog.byId(fx.id)
            assertNotNull("${p.name}: unknown effect ${fx.id}", d)
            for ((k, v) in fx.params) {
                val i = d!!.paramIndex(k)
                assertTrue("${p.name}: ${fx.id}.$k unknown", i >= 0)
                val spec = d.params[i]
                assertTrue("${p.name}: ${fx.id}.$k=$v out of range", v >= spec.min && v <= spec.max)
            }
        }
    }

    @Test fun toggleAndHoldDriveTheEngine() {
        val bridge = FakeBridge()
        val c = FxController(catalog, bridge)
        val slot = catalog.byId("echo")!!.slot
        c.toggle("echo")
        assertEquals(true, bridge.enabled[slot])
        c.toggle("echo")
        assertEquals(false, bridge.enabled[slot])
        c.setMode("flanger", ActivationMode.HOLD)
        val fs = catalog.byId("flanger")!!.slot
        c.press("flanger")
        assertEquals(true, bridge.enabled[fs])
        assertTrue(c.effects.value["flanger"]!!.enabled)
        c.release("flanger")
        assertEquals(false, bridge.enabled[fs])
        // Independent control: echo stays as it was while flanger is held.
        c.toggle("echo"); c.press("flanger"); c.release("flanger")
        assertEquals(true, bridge.enabled[slot])
    }

    @Test fun holdEffectsNeverRestoreAsPressed() {
        val c = FxController(catalog, FakeBridge(), PersistedState(effects = mapOf(
            "freeze" to com.fxstudio.app.state.EffectState(enabled = true, mode = ActivationMode.HOLD))))
        assertFalse(c.effects.value["freeze"]!!.enabled)
    }

    @Test fun parametersAreClampedAndSent() {
        val bridge = FakeBridge()
        val c = FxController(catalog, bridge)
        val d = catalog.byId("echo")!!
        c.setParam("echo", "feedback", 5f)
        val spec = d.params[d.paramIndex("feedback")]
        assertEquals(spec.max, bridge.params[d.slot to d.paramIndex("feedback")]!!, 1e-6f)
        c.setIntensity("echo", -1f)
        assertEquals(0f, bridge.intensity[d.slot]!!, 0f)
        c.resetParams("echo")
        assertEquals(spec.def, bridge.params[d.slot to d.paramIndex("feedback")]!!, 1e-6f)
    }

    @Test fun chainOrderMovesAmongActiveEffects() {
        val bridge = FakeBridge()
        val c = FxController(catalog, bridge)
        c.toggle("echo"); c.toggle("distortion"); c.toggle("hall_reverb")
        assertEquals(listOf("distortion", "echo", "hall_reverb"), c.activeChain())  // default pedalboard order
        c.moveInChain("hall_reverb", -1)
        assertEquals(listOf("distortion", "hall_reverb", "echo"), c.activeChain())
        c.moveInChain("distortion", -1)  // already first: no-op
        assertEquals(listOf("distortion", "hall_reverb", "echo"), c.activeChain())
        val slots = bridge.lastOrder.toList()
        assertTrue(slots.indexOf(catalog.byId("hall_reverb")!!.slot) < slots.indexOf(catalog.byId("echo")!!.slot))
        assertEquals(60, bridge.lastOrder.size)
    }

    @Test fun globalsBypassAndAllOff() {
        val bridge = FakeBridge()
        val c = FxController(catalog, bridge)
        c.updateGlobals { it.copy(bypass = true, masterDb = -6f, parallel = true) }
        assertEquals(1f, bridge.globals[NativeEngine.G_BYPASS])
        assertEquals(-6f, bridge.globals[NativeEngine.G_MASTER_DB])
        assertEquals(1f, bridge.globals[NativeEngine.G_PARALLEL])
        c.toggle("echo"); c.toggle("phaser")
        c.allOff()
        assertTrue(c.activeChain().isEmpty())
        assertEquals(1, bridge.allOffCalls)
    }

    @Test fun presetApplyAndSnapshot() {
        val bridge = FakeBridge()
        val c = FxController(catalog, bridge)
        c.toggle("vinyl")
        val p = FactoryPresets.all.first { it.name == "Deep Echo" }
        c.applyPreset(p)
        assertEquals(p.effects.map { it.id }, c.activeChain())
        assertEquals(false, bridge.enabled[catalog.byId("vinyl")!!.slot])
        assertEquals(520f, c.paramValue("tape_delay", "time"), 1e-3f)
        val snap = c.snapshot("Meu", "x1", 1L)
        assertEquals(p.effects.map { it.id }, snap.effects.map { it.id })
        assertEquals(0.65f, snap.effects.first { it.id == "tape_delay" }.params["feedback"]!!, 1e-6f)
    }

    @Test fun presetRepositoryCrud() {
        val dir = Files.createTempDirectory("fx").toFile()
        val repo = PresetRepository(File(dir, "p.json"))
        assertEquals(10, repo.list().size)
        val c = FxController(catalog, FakeBridge())
        c.toggle("echo")
        val mine = c.snapshot("Teste", repo.newId(), 1L)
        repo.save(mine)
        assertEquals(11, repo.list().size)
        repo.rename(mine.id, "Renomeado")
        assertEquals("Renomeado", repo.list().first { it.id == mine.id }.name)
        repo.duplicate(mine.id)
        assertEquals(12, repo.list().size)
        assertTrue(repo.list().any { it.name.startsWith("Renomeado (cópia)") })
        repo.delete(FactoryPresets.all.first().id)
        assertEquals(11, repo.list().size)
        repo.restoreDefaults()
        assertEquals(12, repo.list().size)
        // Persistence across instances.
        assertEquals(12, PresetRepository(File(dir, "p.json")).list().size)
        dir.deleteRecursively()
    }

    @Test fun directFilterCurvesAreSane() {
        val lp = DirectSettings(filter = DirectFilter.LOW_PASS, resonance = 0.707f)
        assertEquals(0f, DirectFxEngine.bandGain(lp, 1000f, 100f), 0.5f)
        assertTrue(DirectFxEngine.bandGain(lp, 1000f, 8000f) < -40f)
        val hp = DirectSettings(filter = DirectFilter.HIGH_PASS, resonance = 0.707f)
        assertTrue(DirectFxEngine.bandGain(hp, 1000f, 100f) < -40f)
        val off = DirectSettings(filter = DirectFilter.OFF)
        DirectFxEngine.CENTERS.forEach { assertEquals(0f, DirectFxEngine.bandGain(off, 1000f, it), 0f) }
        val notch = DirectSettings(filter = DirectFilter.NOTCH, resonance = 2f)
        assertTrue(DirectFxEngine.bandGain(notch, 1000f, 1000f) < -40f)
        // Band edges are strictly increasing and span the audio range.
        val e = DirectFxEngine.EDGES
        for (i in 1 until e.size) assertTrue(e[i] > e[i - 1])
        assertEquals(20000f, e.last(), 1f)
    }

    @Test fun compatibilityMatrixFollowsTechnicalRules() {
        for (d in catalog.effects) {
            assertEquals(if (d.parallelSafe) Compat.YES else Compat.NO, Compatibility.of(d, LabMode.A_PARALLEL).first)
            assertEquals(Compat.YES, Compatibility.of(d, LabMode.B_REPLACE).first)
        }
        assertEquals(Compat.NO, Compatibility.of(catalog.byId("flanger")!!, LabMode.C_DIRECT).first)
        assertNotEquals(Compat.NO, Compatibility.of(catalog.byId("low_pass")!!, LabMode.C_DIRECT).first)
        Compatibility.directEquivalents.keys.forEach { assertNotNull(it, catalog.byId(it)) }
        // Guided-listening effects exist (capture modes) and every mode has a guided step.
        LabMode.entries.forEach { m ->
            assertTrue(LabProtocol.steps(m).any { it.id == "guided" })
            if (m == LabMode.A_PARALLEL || m == LabMode.B_REPLACE) LabProtocol.guidedEffects(m).forEach { assertNotNull(it, catalog.byId(it)) }
        }
        assertTrue(LabProtocol.questions.any { it.goodAnswer == Answer.NO })
    }
}
