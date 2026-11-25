package com.fxstudio.app

import com.fxstudio.app.validation.Answer
import com.fxstudio.app.validation.LabMode
import com.fxstudio.app.validation.LabProtocol
import com.fxstudio.app.validation.LabRun
import com.fxstudio.app.validation.StepResult
import com.fxstudio.app.validation.Verdict
import com.fxstudio.app.validation.VerdictRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The verdict rules encode the acceptance criteria of the specification: a mode is only
 * "functional" with measured evidence AND the listener's confirmation. These tests pin that logic.
 * (LabEngine.verdict is pure; we reproduce its inputs without Android.)
 */
class LabVerdictTests {
    private fun answers(dup: Answer = Answer.NO) = LabProtocol.questions.associate { q ->
        q.id to if (q.id == "q_duplication") dup else q.goodAnswer
    }

    private fun steps(vararg pairs: Pair<String, Verdict>) = pairs.associate { (id, v) -> id to StepResult(id, v, "") }

    private fun verdict(r: LabRun) = VerdictRules.evaluate(r)

    @Test fun modeBRequiresSilencedOriginal() {
        val ok = LabRun(LabMode.B_REPLACE, 0, steps = steps("capture_signal" to Verdict.PASS, "duplication" to Verdict.PASS,
            "effect_audible" to Verdict.PASS), answers = answers())
        assertEquals(Verdict.PASS, verdict(ok).first)
        val dup = ok.copy(steps = ok.steps + ("duplication" to StepResult("duplication", Verdict.FAIL, "")))
        assertEquals(Verdict.FAIL, verdict(dup).first)
        val heardDup = ok.copy(answers = answers(dup = Answer.YES))
        assertEquals(Verdict.FAIL, verdict(heardDup).first)
    }

    @Test fun captureSuccessAloneIsNotEnough() {
        // Capture opened and received audio, but nothing confirmed at the speaker: not functional.
        val r = LabRun(LabMode.B_REPLACE, 0, steps = steps("capture_signal" to Verdict.PASS), answers = answers())
        assertEquals(Verdict.FAIL, verdict(r).first)
    }

    @Test fun modeAIsAtBestPartial() {
        val r = LabRun(LabMode.A_PARALLEL, 0, steps = steps("capture_signal" to Verdict.PASS, "effect_audible" to Verdict.PASS),
            answers = answers(dup = Answer.YES))
        val (v, why) = verdict(r)
        assertEquals(Verdict.WARN, v)
        assertTrue(why.contains("aditivos"))
    }

    @Test fun modeCAcceptsSessionOrGlobal() {
        val viaSession = LabRun(LabMode.C_DIRECT, 0, steps = steps("session" to Verdict.PASS, "attach" to Verdict.PASS,
            "effect_audible" to Verdict.PASS), answers = answers())
        assertEquals(Verdict.PASS, verdict(viaSession).first)
        val viaGlobal = LabRun(LabMode.C_DIRECT, 0, steps = steps("session" to Verdict.FAIL, "global0" to Verdict.PASS), answers = answers())
        assertEquals(Verdict.PASS, verdict(viaGlobal).first)
        val none = LabRun(LabMode.C_DIRECT, 0, steps = steps("session" to Verdict.FAIL), answers = answers())
        assertEquals(Verdict.FAIL, verdict(none).first)
    }

    @Test fun incompleteQuestionnaireIsInconclusive() {
        val r = LabRun(LabMode.C_DIRECT, 0, steps = steps("session" to Verdict.PASS), answers = mapOf("q_continuous" to Answer.YES))
        assertEquals(Verdict.INFO, verdict(r).first)
    }

    // ---------------------------------------------------------------- mode D (Drums)
    private val drumSteps = listOf("latency", "drum_idle", "drum_stress", "drum_background", "route", "interruption", "persistence")

    private fun drumRun(answer: (String) -> Answer = { id -> LabProtocol.drumQuestions.first { it.id == id }.goodAnswer },
                        verdicts: Map<String, Verdict> = drumSteps.associateWith { if (it == "latency") Verdict.INFO else Verdict.PASS }) =
        LabRun(LabMode.D_DRUMS, 0, steps = verdicts.mapValues { (id, v) -> StepResult(id, v, "") },
            answers = LabProtocol.drumQuestions.associate { it.id to answer(it.id) })

    @Test fun modeDHasDeviceStepsForEveryPhysicalRequirement() {
        val ids = LabProtocol.steps(LabMode.D_DRUMS).map { it.id }
        assertTrue(ids.containsAll(listOf("prep", "latency", "drum_idle", "drum_stress", "drum_background", "route", "interruption", "persistence", "guided")))
        assertTrue(LabProtocol.questionsFor(LabMode.D_DRUMS).any { it.id == "q_ghost" && it.goodAnswer == Answer.NO })
        assertEquals(9, LabProtocol.drumQuestions.size)
    }

    @Test fun modeDPassesOnlyWithAllMeasurementsAndAnswers() {
        assertEquals(Verdict.PASS, verdict(drumRun()).first)
        // any pad firing by itself fails the mode, whatever the rest says
        assertEquals(Verdict.FAIL, verdict(drumRun(answer = { id -> if (id == "q_ghost") Answer.YES else LabProtocol.drumQuestions.first { it.id == id }.goodAnswer })).first)
        val idleFail = drumRun(verdicts = drumSteps.associateWith { if (it == "drum_idle") Verdict.FAIL else Verdict.PASS })
        assertEquals(Verdict.FAIL, verdict(idleFail).first)
        // persistence recorded but never compared after reopening the app is not enough
        val notReopened = drumRun(verdicts = drumSteps.associateWith { if (it == "persistence") Verdict.INFO else Verdict.PASS })
        assertEquals(Verdict.FAIL, verdict(notReopened).first)
        // unanswered questionnaire = incomplete
        val partial = drumRun().let { it.copy(answers = it.answers - "q_background") }
        assertEquals(Verdict.INFO, verdict(partial).first)
    }

    // ---- mode J (DJ Mode) ----
    private val djSteps = listOf("dj_selftest", "dj_live", "route", "dj_background", "dj_screen_off", "interruption", "dj_soak")
    private fun djAnswers() = LabProtocol.djQuestions.associate { it.id to it.goodAnswer }
    private fun djRun(vararg override: Pair<String, Verdict>): LabRun {
        val st = djSteps.associateWith { Verdict.PASS }.toMutableMap()
        st["latency"] = Verdict.INFO
        st["studio_selftest"] = Verdict.PASS
        override.forEach { (k, v) -> st[k] = v }
        return LabRun(LabMode.J_DJ, 0, steps = st.mapValues { (k, v) -> StepResult(k, v, "") }, answers = djAnswers())
    }

    @Test fun modeJNeedsEveryStepAndTheListener() {
        assertEquals(Verdict.PASS, verdict(djRun()).first)
        // incomplete questionnaire: never a verdict
        assertEquals(Verdict.INFO, verdict(djRun().copy(answers = djAnswers() - "q_rec")).first)
        // a step that was not executed is never approved
        for (id in djSteps) {
            val r = djRun().let { it.copy(steps = it.steps - id) }
            val (v, why) = verdict(r)
            assertEquals("$id missing", Verdict.FAIL, v)
            assertTrue(why.contains("não foi executado"))
            assertEquals(Verdict.FAIL, verdict(djRun(id to Verdict.SKIPPED)).first)
            assertEquals(Verdict.FAIL, verdict(djRun(id to Verdict.WARN)).first)
        }
        // 1.4 self-test: required; a WARN (slow separation, high remix callback) still approves, FAIL / missing does not
        assertEquals(Verdict.PASS, verdict(djRun("studio_selftest" to Verdict.WARN)).first)
        assertEquals(Verdict.FAIL, verdict(djRun("studio_selftest" to Verdict.FAIL)).first)
        assertEquals(Verdict.FAIL, verdict(djRun().let { it.copy(steps = it.steps - "studio_selftest") }).first)
        // latency must be measured
        assertEquals(Verdict.FAIL, verdict(djRun().let { it.copy(steps = it.steps - "latency") }).first)
        // the listener's bad answers fail it even with every measurement green
        assertEquals(Verdict.FAIL, verdict(djRun().copy(answers = djAnswers() + ("q_ghost" to Answer.YES))).first)
        assertEquals(Verdict.FAIL, verdict(djRun().copy(answers = djAnswers() + ("q_spotify" to Answer.NO))).first)
    }

    @Test fun modeJStepsAreSplitIntoAutomaticAndPhysical() {
        val steps = LabProtocol.steps(LabMode.J_DJ)
        val auto = steps.filter { !it.physical }.map { it.id }
        val phys = steps.filter { it.physical }.map { it.id }
        assertEquals(listOf("prep", "dj_selftest", "studio_selftest", "dj_live"), auto)
        assertTrue(phys.containsAll(listOf("latency", "route", "dj_background", "dj_screen_off", "interruption", "dj_soak", "guided")))
        assertEquals(10, LabProtocol.djQuestions.size)
    }
}
