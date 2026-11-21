package com.fxstudio.app

import com.fxstudio.app.audio.EngineNotificationText
import com.fxstudio.app.audio.NotificationContent
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.PadCatalog
import com.fxstudio.app.state.ActivationMode
import com.fxstudio.app.state.AppMode
import com.fxstudio.app.state.EngineBridge
import com.fxstudio.app.state.FxController
import com.fxstudio.app.state.PersistedState
import com.fxstudio.app.validation.Answer
import com.fxstudio.app.validation.LabMode
import com.fxstudio.app.validation.LabProtocol
import com.fxstudio.app.validation.LabRun
import com.fxstudio.app.validation.StepResult
import com.fxstudio.app.validation.Verdict
import com.fxstudio.app.validation.VerdictRules
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Records pad calls that would reach the native PadBank. */
class PadBridge : EngineBridge {
    val events = mutableListOf<String>()
    val sources = mutableMapOf<Int, Int>()
    val gains = mutableMapOf<Int, Float>()
    val holds = mutableMapOf<Int, Boolean>()
    val effectParams = mutableMapOf<Pair<Int, Int>, Float>()
    override fun setEnabled(slot: Int, on: Boolean) {}
    override fun setIntensity(slot: Int, value: Float) {}
    override fun setParam(slot: Int, param: Int, value: Float) {}
    override fun setOrder(order: IntArray) {}
    override fun setGlobal(id: Int, value: Float) {}
    override fun allOff() {}
    override fun padConfigure(pad: Int) { events += "configure:$pad" }
    override fun padSetSource(pad: Int, source: Int) { sources[pad] = source }
    override fun padSetGain(pad: Int, db: Float) { gains[pad] = db }
    override fun padSetHold(pad: Int, hold: Boolean) { holds[pad] = hold }
    override fun padSetEffectParam(pad: Int, index: Int, value: Float) { effectParams[pad to index] = value }
    override fun padTrigger(pad: Int) { events += "trigger:$pad" }
    override fun padRelease(pad: Int) { events += "release:$pad" }
    override fun padStopAll(cutTails: Boolean) { events += "stopAll:$cutTails" }
}

class PadTests {
    private val catalog = loadCatalog()
    private val pads = loadPads()

    private fun controller(bridge: PadBridge = PadBridge(), initial: PersistedState = PersistedState()) =
        FxController(catalog, bridge, initial, {}, pads)

    @Test fun padCatalogMatchesNative() {
        assertEquals(16, pads.sources.size)
        assertEquals(60, pads.effectPads.size)
        assertEquals(60, pads.firstSourcePad)
        // Every effect has a valid default source; every source has <= 4 params with valid defaults.
        pads.effectPads.forEach { assertNotNull(it.id, pads.source(it.defaultSource)) }
        pads.sources.forEach { s -> assertTrue(s.params.size <= 4); s.params.forEach { p -> assertTrue(p.def in p.min..p.max) } }
        listOf("explosion", "airhorn", "siren", "riser", "vocal", "groove", "phrase").forEach { assertNotNull(it, pads.source(it)) }
    }

    @Test fun padIndicesFollowNativeLayout() {
        val c = controller()
        assertEquals(catalog.byId("echo")!!.slot, c.padIndex("echo"))
        assertEquals(60 + pads.source("explosion")!!.index, c.padIndex("src:explosion"))
        assertEquals(-1, c.padIndex("src:nope"))
        assertEquals(16, c.soundPadIds().size)
        assertEquals("Explosion", c.padDisplayName("src:explosion"))
        assertEquals("vocal", c.padSource("echo")!!.id)  // default source of the Echo pad
    }

    @Test fun toggleAndHoldSemanticsOnPress() {
        val b = PadBridge()
        val c = controller(b)
        val siren = c.padIndex("src:siren")
        // TOGGLE: press starts (configure + trigger); press while playing stops; release does nothing.
        c.padDown("src:siren", FxController.PAD_IDLE)
        c.padUp("src:siren")
        c.padDown("src:siren", FxController.PAD_PLAYING)
        assertEquals(listOf("configure:$siren", "trigger:$siren", "release:$siren"), b.events)
        // A pad whose sound already ended (tail) is re-triggered, not released.
        b.events.clear()
        c.padDown("src:siren", FxController.PAD_TAIL)
        assertEquals(listOf("configure:$siren", "trigger:$siren"), b.events)
        // HOLD: press triggers, lifting the finger releases.
        b.events.clear()
        c.setPadMode("src:siren", ActivationMode.HOLD)
        assertEquals(true, b.holds[siren])
        c.padDown("src:siren", FxController.PAD_IDLE)
        c.padUp("src:siren")
        assertEquals(listOf("configure:$siren", "trigger:$siren", "release:$siren"), b.events)
    }

    @Test fun effectPadsShareModeAndParamsWithProcessingMode() {
        val b = PadBridge()
        val c = controller(b)
        val echo = c.padIndex("echo")
        c.setPadMode("echo", ActivationMode.HOLD)
        assertEquals(ActivationMode.HOLD, c.effects.value["echo"]!!.mode)
        assertEquals(true, b.holds[echo])
        c.setParam("echo", "time", 500f)
        assertEquals(500f, b.effectParams[echo to catalog.byId("echo")!!.paramIndex("time")]!!, 1e-4f)
    }

    @Test fun sourceSelectionGainAndPersistence() {
        val b = PadBridge()
        var saved: PersistedState? = null
        val c = FxController(catalog, b, PersistedState(), { saved = it }, pads)
        c.setPadSource("echo", "explosion")
        assertEquals(pads.source("explosion")!!.index, b.sources[c.padIndex("echo")])
        c.setPadSourceParam("echo", "decay", 4f)
        c.setPadGain("src:kick", -6f)
        c.togglePadFavorite("src:kick")
        assertEquals(4f, c.padSourceParam("echo", "decay"), 1e-4f)
        // Switching sources keeps each source's own settings.
        c.setPadSource("echo", "vocal")
        c.setPadSource("echo", "explosion")
        assertEquals(4f, c.padSourceParam("echo", "decay"), 1e-4f)
        // Round trip through JSON and a fresh controller.
        val json = Json { encodeDefaults = true }
        val restored = json.decodeFromString(PersistedState.serializer(), json.encodeToString(PersistedState.serializer(), saved!!))
        val c2 = controller(PadBridge(), restored)
        assertEquals("explosion", c2.padSource("echo")!!.id)
        assertEquals(-6f, c2.padGainDb("src:kick"), 1e-4f)
        assertTrue(c2.padFavorite("src:kick"))
        assertEquals(AppMode.INDEPENDENT, restored.settings.appMode)
    }

    @Test fun allOffHonoursTailSetting() {
        val b = PadBridge()
        val c = controller(b)
        c.padsAllOff()
        c.updateSettings { it.copy(allOffCutsTails = false) }
        c.padsAllOff()
        assertEquals(listOf("stopAll:true", "stopAll:false"), b.events)
    }

    @Test fun pushAllConfiguresEveryPad() {
        val b = PadBridge()
        controller(b)  // init pushes the whole state
        assertEquals(60, b.sources.size)                    // effect pads get their source
        assertEquals(76, b.gains.size)                      // every pad gets its gain
        assertEquals(76, b.holds.size)
        assertFalse(b.holds.values.any { it })              // default TOGGLE
    }

    @Test fun notificationReflectsRealEngineState() {
        val running = EngineStatus(running = true, padsActive = 3)
        val a = EngineNotificationText.build(SourceKind.PADS, running, 0, "BT · JBL Flip", bypass = false)
        assertEquals(NotificationContent.State.ACTIVE, a.state)
        assertEquals("Modo Independente · 3 pads tocando · BT · JBL Flip", a.text)
        val one = EngineNotificationText.build(SourceKind.CAPTURE, running, 1, "Alto-falante", bypass = true)
        assertEquals("Captura · 1 efeito · Alto-falante · BYPASS", one.text)
        assertEquals(NotificationContent.State.RECONNECTING,
            EngineNotificationText.build(SourceKind.PADS, EngineStatus(running = false, restarting = true), 0, "BT", false).state)
        assertEquals(NotificationContent.State.FAILED,
            EngineNotificationText.build(SourceKind.PADS, EngineStatus(running = false, failed = true), 0, "BT", false).state)
        assertEquals(NotificationContent.State.STARTING,
            EngineNotificationText.build(SourceKind.PADS, EngineStatus(running = false), 0, "", false).state)
        val dm = EngineNotificationText.build(SourceKind.PADS, EngineStatus(running = true, padsActive = 1), 0, "BT", false, drumMachineBpm = 128)
        assertEquals("Modo Independente · Drum Machine 128 BPM + 1 pad · BT", dm.text)
        val dr = EngineNotificationText.build(SourceKind.PADS, EngineStatus(running = true), 0, "", false, drumVoices = 3)
        assertEquals("Modo Independente · Drums tocando", dr.text)
    }

    @Test fun microphoneOnlyForSourcesThatRecord() {
        assertTrue(SourceKind.CAPTURE.needsMicrophone)
        assertTrue(SourceKind.MIC.needsMicrophone)
        assertFalse(SourceKind.PADS.needsMicrophone)
        assertFalse(SourceKind.TEST.needsMicrophone)
    }

    @Test fun independentVerdictNeedsMeasurementsAndListening() {
        val answers = LabProtocol.independentQuestions.associate { it.id to it.goodAnswer }
        fun steps(vararg p: Pair<String, Verdict>) = p.associate { (id, v) -> id to StepResult(id, v, "") }
        val ok = LabRun(LabMode.I_INDEPENDENT, 0, steps = steps("latency" to Verdict.INFO, "multi_pads" to Verdict.PASS, "route" to Verdict.PASS),
            answers = answers)
        assertEquals(Verdict.PASS, VerdictRules.evaluate(ok).first)
        val paused = ok.copy(answers = answers + ("q_continuous" to Answer.NO))
        assertEquals(Verdict.FAIL, VerdictRules.evaluate(paused).first)
        val noRoute = ok.copy(steps = ok.steps + ("route" to StepResult("route", Verdict.WARN, "")))
        assertEquals(Verdict.FAIL, VerdictRules.evaluate(noRoute).first)
        assertEquals(Verdict.INFO, VerdictRules.evaluate(ok.copy(answers = emptyMap())).first)
    }

    @Test fun captureModesHaveAPositiveControlStep() {
        assertTrue(LabProtocol.steps(LabMode.A_PARALLEL).any { it.id == "control" })
        assertTrue(LabProtocol.steps(LabMode.B_REPLACE).any { it.id == "control" })
        LabProtocol.guidedEffects(LabMode.I_INDEPENDENT).forEach { id ->
            if (PadCatalog.isSoundPad(id)) assertNotNull(id, pads.source(id.removePrefix("src:"))) else assertNotNull(id, catalog.byId(id))
        }
    }
}
