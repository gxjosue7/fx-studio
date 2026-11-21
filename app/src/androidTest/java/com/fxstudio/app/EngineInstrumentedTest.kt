package com.fxstudio.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.EngineStatus
import com.fxstudio.app.engine.NativeEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ON-DEVICE tests (run on the Redmi Note 13 with USB debugging):
 *   ./gradlew connectedDebugAndroidTest
 * They exercise the real Oboe stream, the JNI bridge and the DSP on the phone's CPU, using the
 * internal test signal (no Spotify involved — that is validated by the in-app Validation Lab).
 */
@RunWith(AndroidJUnit4::class)
class EngineInstrumentedTest {
    private lateinit var catalog: Catalog

    @Before fun setUp() {
        assertTrue("libfxstudio.so must load", NativeEngine.load())
        catalog = Catalog.parse(NativeEngine.nativeCatalog())
    }

    @After fun tearDown() {
        NativeEngine.nativeAllOff()
        NativeEngine.nativeSetGlobal(NativeEngine.G_BYPASS, 0f)
        NativeEngine.nativeStop()
    }

    private fun status(): EngineStatus = FloatArray(EngineStatus.SIZE).also { NativeEngine.nativeStatus(it) }.let { EngineStatus.from(it) }

    @Test fun catalogHasSixtyEffects() {
        assertEquals(60, catalog.effects.size)
    }

    @Test fun streamRunsAndProducesAudio() {
        NativeEngine.nativeSetTestMode(NativeEngine.TEST_GROOVE)
        assertEquals(0, NativeEngine.nativeStart(NativeEngine.SOURCE_TEST, 48000))
        Thread.sleep(1500)
        val s = status()
        Log.i("FxTest", "stream: $s")
        assertTrue(s.running)
        assertTrue("output must not be silent", s.outPeak > 0.01f)
        assertTrue(s.framesPerBurst > 0)
    }

    @Test fun allSixtyEffectsTogetherStayStable() {
        assertEquals(0, NativeEngine.nativeStart(NativeEngine.SOURCE_TEST, 48000))
        catalog.effects.forEach { NativeEngine.nativeSetEnabled(it.slot, true) }
        Thread.sleep(5000)
        val s = status()
        Log.i("FxTest", "all-60: cpu=${s.cpuLoadPercent}% underruns=${s.underruns} xruns=${s.xruns} nan=${s.nanResets}")
        assertTrue(s.running)
        assertEquals(0, s.nanResets)
        assertTrue("output limited", s.outPeak <= 1.0f)
    }

    @Test fun everyEffectTogglesWhilePlaying() {
        assertEquals(0, NativeEngine.nativeStart(NativeEngine.SOURCE_TEST, 48000))
        for (e in catalog.effects) {
            NativeEngine.nativeSetEnabled(e.slot, true)
            e.params.forEachIndexed { i, p -> NativeEngine.nativeSetParam(e.slot, i, p.max) }
            Thread.sleep(120)
            e.params.forEachIndexed { i, p -> NativeEngine.nativeSetParam(e.slot, i, p.def) }
            NativeEngine.nativeSetEnabled(e.slot, false)
        }
        val s = status()
        assertTrue(s.running)
        assertEquals(0, s.nanResets)
    }

    @Test fun masterBypassAndClickInjection() {
        assertEquals(0, NativeEngine.nativeStart(NativeEngine.SOURCE_TEST, 48000))
        NativeEngine.nativeSetGlobal(NativeEngine.G_BYPASS, 1f)
        val before = NativeEngine.nativeLastClickNs()
        NativeEngine.nativeInjectClick()
        Thread.sleep(300)
        assertTrue("click time recorded", NativeEngine.nativeLastClickNs() != before)
    }

    @Test fun cpuBenchmarkOnThisPhone() {
        val json = NativeEngine.nativeBenchmark(48000, 0.5f)
        Log.i("FxTest", "benchmark: $json")
        assertFalse(json.contains("\"ok\":false"))
    }
}
