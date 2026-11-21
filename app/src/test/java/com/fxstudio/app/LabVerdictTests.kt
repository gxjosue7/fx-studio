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
}
