// JNI bridge: com.fxstudio.app.engine.NativeEngine
#include <jni.h>

#include <string>
#include <vector>

#include "../dsp/Analysis.h"
#include "../dsp/DjAnalysis.h"
#include "../dsp/DjKey.h"
#include "../dsp/DjSelfTest.h"
#ifdef FX_DESKTOP
#include "../../../../../desktop/native/src/FxEngine.h"  // same interface, miniaudio instead of Oboe
#else
#include "FxEngine.h"
#endif

using fx::FxEngine;
using fx::GlobalParam;

#define FX_JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_fxstudio_app_engine_NativeEngine_##name

FX_JNI(jstring, nativeCatalog)(JNIEnv* env, jobject) {
    const std::string json = fx::catalogJson();
    return env->NewStringUTF(json.c_str());
}

FX_JNI(jint, nativeStart)(JNIEnv*, jobject, jint source, jint sampleRate) {
    return FxEngine::instance().start((fx::Source)source, sampleRate);
}

FX_JNI(void, nativeStop)(JNIEnv*, jobject) { FxEngine::instance().stop(); }

FX_JNI(void, nativeSetEnabled)(JNIEnv*, jobject, jint slot, jboolean on) {
    FxEngine::instance().chain().setEnabled(slot, on == JNI_TRUE);
}

FX_JNI(void, nativeSetIntensity)(JNIEnv*, jobject, jint slot, jfloat v) { FxEngine::instance().chain().setIntensity(slot, v); }

FX_JNI(void, nativeSetParam)(JNIEnv*, jobject, jint slot, jint param, jfloat v) {
    FxEngine::instance().chain().setParam(slot, param, v);
}

FX_JNI(void, nativeSetOrder)(JNIEnv* env, jobject, jintArray order) {
    const jsize n = env->GetArrayLength(order);
    std::vector<jint> tmp((size_t)n);
    env->GetIntArrayRegion(order, 0, n, tmp.data());
    std::vector<int> o(tmp.begin(), tmp.end());
    FxEngine::instance().chain().setOrder(o.data(), (int)o.size());
}

FX_JNI(void, nativeSetGlobal)(JNIEnv*, jobject, jint id, jfloat v) {
    if (id >= 0 && id < (int)GlobalParam::Count) FxEngine::instance().chain().setGlobal((GlobalParam)id, v);
}

FX_JNI(void, nativeAllOff)(JNIEnv*, jobject) { FxEngine::instance().chain().allOff(); }

FX_JNI(void, nativeSetTestMode)(JNIEnv*, jobject, jint mode) { FxEngine::instance().setTestMode(mode); }

FX_JNI(void, nativeResetCaptureClock)(JNIEnv*, jobject) { FxEngine::instance().resetCaptureClock(); }

FX_JNI(void, nativePushCapture)(JNIEnv* env, jobject, jshortArray data, jint frames, jlong framePos, jlong timeNs) {
    if (frames <= 0) return;
    jshort* p = static_cast<jshort*>(env->GetPrimitiveArrayCritical(data, nullptr));
    if (!p) return;
    FxEngine::instance().pushCapture(reinterpret_cast<const int16_t*>(p), frames, framePos, timeNs);
    env->ReleasePrimitiveArrayCritical(data, p, JNI_ABORT);
}

FX_JNI(void, nativeStatus)(JNIEnv* env, jobject, jfloatArray out) {
    const jsize n = env->GetArrayLength(out);
    std::vector<float> tmp((size_t)n, 0.0f);
    FxEngine::instance().status(tmp.data(), (int)n);
    env->SetFloatArrayRegion(out, 0, n, tmp.data());
}

FX_JNI(void, nativeSlotStates)(JNIEnv* env, jobject, jintArray out) {
    auto& c = FxEngine::instance().chain();
    const jsize n = std::min<jsize>(env->GetArrayLength(out), c.slotCount());
    std::vector<jint> tmp((size_t)n);
    for (jsize i = 0; i < n; ++i) tmp[(size_t)i] = (jint)c.slotState(i);
    env->SetIntArrayRegion(out, 0, n, tmp.data());
}

FX_JNI(jlong, nativeLastClickNs)(JNIEnv*, jobject) { return FxEngine::instance().lastClickNs(); }

FX_JNI(void, nativeInjectClick)(JNIEnv*, jobject) { FxEngine::instance().injectClick(); }

FX_JNI(jstring, nativeBenchmark)(JNIEnv* env, jobject, jint sampleRate, jfloat seconds) {
    const std::string json = fx::benchmarkJson((float)sampleRate, seconds);
    return env->NewStringUTF(json.c_str());
}

FX_JNI(jfloatArray, nativeGccPhat)(JNIEnv* env, jobject, jfloatArray ref, jfloatArray sig, jint sampleRate, jfloat maxLagMs,
                                   jfloat minSepMs, jint maxPeaks) {
    const jsize nr = env->GetArrayLength(ref), ns = env->GetArrayLength(sig);
    std::vector<float> a((size_t)nr), b((size_t)ns);
    env->GetFloatArrayRegion(ref, 0, nr, a.data());
    env->GetFloatArrayRegion(sig, 0, ns, b.data());
    std::vector<fx::CorrPeak> peaks((size_t)std::max(1, (int)maxPeaks));
    const int found = fx::gccPhat(a.data(), nr, b.data(), ns, (float)sampleRate, maxLagMs, minSepMs, peaks.data(), (int)peaks.size());
    jfloatArray out = env->NewFloatArray(found * 3);
    std::vector<float> flat((size_t)found * 3);
    for (int i = 0; i < found; ++i) {
        flat[(size_t)(3 * i)] = peaks[(size_t)i].lagMs;
        flat[(size_t)(3 * i + 1)] = peaks[(size_t)i].value;
        flat[(size_t)(3 * i + 2)] = peaks[(size_t)i].snr;
    }
    env->SetFloatArrayRegion(out, 0, found * 3, flat.data());
    return out;
}

FX_JNI(jfloatArray, nativeDetectClicks)(JNIEnv* env, jobject, jfloatArray rec, jint sampleRate) {
    const jsize n = env->GetArrayLength(rec);
    std::vector<float> a((size_t)n);
    env->GetFloatArrayRegion(rec, 0, n, a.data());
    float onsets[64];
    const int c = fx::detectClicks(a.data(), n, (float)sampleRate, onsets, 64);
    jfloatArray out = env->NewFloatArray(c);
    env->SetFloatArrayRegion(out, 0, c, onsets);
    return out;
}

FX_JNI(jfloat, nativeBandRmsDb)(JNIEnv* env, jobject, jfloatArray x, jint sampleRate, jfloat lo, jfloat hi) {
    const jsize n = env->GetArrayLength(x);
    std::vector<float> a((size_t)n);
    env->GetFloatArrayRegion(x, 0, n, a.data());
    return fx::bandRmsDb(a.data(), n, (float)sampleRate, lo, hi);
}

// ---------------------------------------------------------------- Independent Mode (pads)
FX_JNI(jstring, nativePadCatalog)(JNIEnv* env, jobject) {
    const std::string json = fx::padCatalogJson();
    return env->NewStringUTF(json.c_str());
}

FX_JNI(jboolean, nativePadConfigure)(JNIEnv*, jobject, jint pad) {
    return FxEngine::instance().pads().configure(pad) ? JNI_TRUE : JNI_FALSE;
}

FX_JNI(void, nativePadSetSource)(JNIEnv*, jobject, jint pad, jint source) { FxEngine::instance().pads().setSource(pad, source); }

FX_JNI(void, nativePadSetSourceParam)(JNIEnv*, jobject, jint pad, jint index, jfloat v) {
    FxEngine::instance().pads().setSourceParam(pad, index, v);
}

FX_JNI(void, nativePadSetEffectParam)(JNIEnv*, jobject, jint pad, jint index, jfloat v) {
    FxEngine::instance().pads().setEffectParam(pad, index, v);
}

FX_JNI(void, nativePadSetIntensity)(JNIEnv*, jobject, jint pad, jfloat v) { FxEngine::instance().pads().setIntensity(pad, v); }

FX_JNI(void, nativePadSetGain)(JNIEnv*, jobject, jint pad, jfloat db) { FxEngine::instance().pads().setGainDb(pad, db); }

FX_JNI(void, nativePadSetHold)(JNIEnv*, jobject, jint pad, jboolean hold) {
    FxEngine::instance().pads().setHold(pad, hold == JNI_TRUE);
}

FX_JNI(void, nativePadTrigger)(JNIEnv*, jobject, jint pad) { FxEngine::instance().pads().trigger(pad); }

FX_JNI(void, nativePadRelease)(JNIEnv*, jobject, jint pad) { FxEngine::instance().pads().release(pad); }

FX_JNI(void, nativePadStopAll)(JNIEnv*, jobject, jboolean cutTails) { FxEngine::instance().pads().stopAll(cutTails == JNI_TRUE); }

FX_JNI(void, nativePadStates)(JNIEnv* env, jobject, jintArray out) {
    auto& pads = FxEngine::instance().pads();
    const jsize n = std::min<jsize>(env->GetArrayLength(out), pads.padCount());
    std::vector<jint> tmp((size_t)n);
    for (jsize i = 0; i < n; ++i) tmp[(size_t)i] = (jint)pads.state(i);
    env->SetIntArrayRegion(out, 0, n, tmp.data());
}

// ---------------------------------------------------------------- Drums (drum pads, kits, drum machine)
FX_JNI(jstring, nativeDrumCatalog)(JNIEnv* env, jobject) {
    const std::string json = fx::drumCatalogJson();
    return env->NewStringUTF(json.c_str());
}

FX_JNI(void, nativeDrumSetSound)(JNIEnv*, jobject, jint pad, jint sound) { FxEngine::instance().drums().setPadSound(pad, sound); }

FX_JNI(void, nativeDrumSetParam)(JNIEnv*, jobject, jint pad, jint param, jfloat v) {
    FxEngine::instance().drums().setPadParam(pad, param, v);
}

FX_JNI(void, nativeDrumTrigger)(JNIEnv*, jobject, jint pad, jfloat velocity) { FxEngine::instance().drums().trigger(pad, velocity); }

FX_JNI(void, nativeDrumRelease)(JNIEnv*, jobject, jint pad) { FxEngine::instance().drums().release(pad); }

FX_JNI(void, nativeDrumStopAll)(JNIEnv*, jobject) { FxEngine::instance().drums().stopAll(); }

FX_JNI(void, nativeDrumResetPadStates)(JNIEnv*, jobject) { FxEngine::instance().drums().resetPadStates(); }

FX_JNI(void, nativeDrumPerform)(JNIEnv*, jobject, jint action, jfloat velocity) {
    FxEngine::instance().drums().perform(action, velocity);
}

FX_JNI(jboolean, nativeDrumSetSlot)(JNIEnv*, jobject, jint target, jint slot, jint effect) {
    return FxEngine::instance().drums().setSlotEffect(target, slot, effect) ? JNI_TRUE : JNI_FALSE;
}

FX_JNI(void, nativeDrumSetSlotEnabled)(JNIEnv*, jobject, jint target, jint slot, jboolean on) {
    FxEngine::instance().drums().setSlotEnabled(target, slot, on == JNI_TRUE);
}

FX_JNI(void, nativeDrumSetSlotMix)(JNIEnv*, jobject, jint target, jint slot, jfloat mix) {
    FxEngine::instance().drums().setSlotMix(target, slot, mix);
}

FX_JNI(void, nativeDrumSetSlotParam)(JNIEnv*, jobject, jint target, jint slot, jint param, jfloat v) {
    FxEngine::instance().drums().setSlotParam(target, slot, param, v);
}

FX_JNI(void, nativeDrumSetGlobal)(JNIEnv*, jobject, jint id, jfloat v) { FxEngine::instance().drums().setGlobal(id, v); }

FX_JNI(void, nativeDrumSetStep)(JNIEnv*, jobject, jint track, jint step, jint velocity) {
    FxEngine::instance().drums().setStep(track, step, velocity);
}

// Bulk pattern transfer: values[track * maxSteps + step], velocity 0..127.
FX_JNI(void, nativeDrumSetPattern)(JNIEnv* env, jobject, jintArray values) {
    auto& d = FxEngine::instance().drums();
    const jsize n = env->GetArrayLength(values);
    std::vector<jint> tmp((size_t)n);
    env->GetIntArrayRegion(values, 0, n, tmp.data());
    for (jsize i = 0; i < n && i < fx::DrumEngine::kMaxPads * fx::DrumEngine::kMaxSteps; ++i)
        d.setStep((int)i / fx::DrumEngine::kMaxSteps, (int)i % fx::DrumEngine::kMaxSteps, tmp[(size_t)i]);
}

FX_JNI(void, nativeDrumGetPattern)(JNIEnv* env, jobject, jintArray out) {
    auto& d = FxEngine::instance().drums();
    const jsize n = std::min<jsize>(env->GetArrayLength(out), fx::DrumEngine::kMaxPads * fx::DrumEngine::kMaxSteps);
    std::vector<jint> tmp((size_t)n);
    for (jsize i = 0; i < n; ++i) tmp[(size_t)i] = d.stepValue((int)i / fx::DrumEngine::kMaxSteps, (int)i % fx::DrumEngine::kMaxSteps);
    env->SetIntArrayRegion(out, 0, n, tmp.data());
}

FX_JNI(void, nativeDrumSetTrack)(JNIEnv*, jobject, jint track, jboolean mute, jboolean solo) {
    auto& d = FxEngine::instance().drums();
    d.setTrackMute(track, mute == JNI_TRUE);
    d.setTrackSolo(track, solo == JNI_TRUE);
}

FX_JNI(jboolean, nativeDrumLoadSample)(JNIEnv* env, jobject, jint slot, jfloatArray data, jint frames, jint channels, jfloat sampleRate) {
    const jsize n = env->GetArrayLength(data);
    if (frames <= 1 || channels < 1 || (jlong)frames * channels > n) return JNI_FALSE;
    std::vector<float> tmp((size_t)n);
    env->GetFloatArrayRegion(data, 0, n, tmp.data());
    return FxEngine::instance().drums().loadSample(slot, tmp.data(), frames, channels, sampleRate) ? JNI_TRUE : JNI_FALSE;
}

FX_JNI(void, nativeDrumClearSample)(JNIEnv*, jobject, jint slot) { FxEngine::instance().drums().clearSample(slot); }

// out[0] current step (-1 stopped), [1] playing, [2] pattern version, [3] active voices,
// [4] dropped events, [5 + pad] pad level (0..1), [5 + maxPads + pad] trigger count,
// [5 + 2 * maxPads + pad] repeat active (0/1), [5 + 3 * maxPads] stale (expired) live events.
// Also frees effect instances / samples retired by the audio thread.
FX_JNI(void, nativeDrumPoll)(JNIEnv* env, jobject, jfloatArray out) {
    auto& d = FxEngine::instance().drums();
    d.collect();
    constexpr int P = fx::DrumEngine::kMaxPads;
    float tmp[6 + 3 * P];
    tmp[0] = (float)d.currentStep();
    tmp[1] = d.playing() ? 1.0f : 0.0f;
    tmp[2] = (float)(d.patternVersion() & 0xFFFFFF);
    tmp[3] = (float)d.activeVoices();
    tmp[4] = (float)(d.droppedEvents() & 0xFFFFFF);
    for (int i = 0; i < P; ++i) {
        tmp[5 + i] = d.padLevel(i);
        tmp[5 + P + i] = (float)(d.triggerCount(i) & 0xFFFFFF);
        tmp[5 + 2 * P + i] = d.repeatActive(i) ? 1.0f : 0.0f;
    }
    tmp[5 + 3 * P] = (float)(d.staleEvents() & 0xFFFFFF);
    const jsize n = std::min<jsize>(env->GetArrayLength(out), 6 + 3 * P);
    env->SetFloatArrayRegion(out, 0, n, tmp);
}

// ---------------------------------------------------------------- DJ Mode (two decks + DJ mixer)
FX_JNI(jlong, nativeDjTrackCreate)(JNIEnv* env, jobject, jstring path, jfloat sampleRate, jlong capacityFrames) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    fx::DjTrack* t = fx::DjTrack::create(p, sampleRate, capacityFrames);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(t);
}

FX_JNI(jlong, nativeDjTrackOpen)(JNIEnv* env, jobject, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    fx::DjTrack* t = fx::DjTrack::open(p);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(t);
}

// Appends interleaved stereo int16 frames (decoder thread). Returns frames written.
FX_JNI(jint, nativeDjTrackAppend)(JNIEnv* env, jobject, jlong handle, jshortArray data, jint frames) {
    auto* t = reinterpret_cast<fx::DjTrack*>(handle);
    if (!t || frames <= 0 || env->GetArrayLength(data) < frames * 2) return 0;
    jshort* p = static_cast<jshort*>(env->GetPrimitiveArrayCritical(data, nullptr));
    if (!p) return 0;
    const int n = t->append(reinterpret_cast<const int16_t*>(p), frames);
    env->ReleasePrimitiveArrayCritical(data, p, JNI_ABORT);
    return n;
}

FX_JNI(void, nativeDjTrackFinish)(JNIEnv*, jobject, jlong handle) {
    if (auto* t = reinterpret_cast<fx::DjTrack*>(handle)) t->finish();
}

FX_JNI(jlong, nativeDjTrackFrames)(JNIEnv*, jobject, jlong handle) {
    auto* t = reinterpret_cast<fx::DjTrack*>(handle);
    return t ? (jlong)t->available() : 0;
}

// Drops the caller's reference (the deck keeps its own while the track is loaded).
FX_JNI(void, nativeDjTrackRelease)(JNIEnv*, jobject, jlong handle) {
    if (auto* t = reinterpret_cast<fx::DjTrack*>(handle)) t->release();
}

FX_JNI(void, nativeDjTrackSetMarks)(JNIEnv* env, jobject, jlong handle, jdouble cue, jdoubleArray hot) {
    auto* t = reinterpret_cast<fx::DjTrack*>(handle);
    if (!t) return;
    double h[fx::DjTrack::kMarks];
    const jsize n = std::min<jsize>(env->GetArrayLength(hot), fx::DjTrack::kMarks);
    env->GetDoubleArrayRegion(hot, 0, n, h);
    t->setMarks(cue, h, (int)n);
}

// Beat analysis of a (decoded) track on the calling thread: [bpm, firstBeat, confidence, variable,
// bpmMin, bpmMax, beatsPerBar, version]. False if the track is too short.
FX_JNI(jboolean, nativeDjAnalyze)(JNIEnv* env, jobject, jlong handle, jdoubleArray out) {
    auto* t = reinterpret_cast<fx::DjTrack*>(handle);
    if (!t) return JNI_FALSE;
    fx::DjAnalysis a;
    const bool ok = fx::analyzeBeats(t->pcm(), t->available(), t->sampleRate(), a);
    fx::DjKeyResult k;
    fx::analyzeKey(t->pcm(), t->available(), t->sampleRate(), k);
    double tmp[10] = {a.bpm, a.firstBeat, a.confidence, a.variable ? 1.0 : 0.0, a.bpmMin, a.bpmMax, (double)a.beatsPerBar,
                      (double)fx::kDjAnalysisVersion, (double)k.key, k.confidence};
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), 10), tmp);
    return ok ? JNI_TRUE : JNI_FALSE;
}

FX_JNI(void, nativeDjLoad)(JNIEnv*, jobject, jint deck, jlong handle) {
    FxEngine::instance().dj().load(deck, reinterpret_cast<fx::DjTrack*>(handle));
}

FX_JNI(void, nativeDjSetParam)(JNIEnv*, jobject, jint deck, jint param, jfloat v) { FxEngine::instance().dj().setParam(deck, param, v); }

FX_JNI(void, nativeDjSetGlobal)(JNIEnv*, jobject, jint id, jfloat v) { FxEngine::instance().dj().setGlobal(id, v); }

FX_JNI(void, nativeDjCommand)(JNIEnv*, jobject, jint deck, jint cmd, jint index, jdouble value) {
    FxEngine::instance().dj().command(deck, cmd, index, value);
}

FX_JNI(jboolean, nativeDjSetFx)(JNIEnv*, jobject, jint target, jint slot, jint effect) {
    return FxEngine::instance().dj().setFx(target, slot, effect) ? JNI_TRUE : JNI_FALSE;
}

FX_JNI(void, nativeDjSetFxEnabled)(JNIEnv*, jobject, jint target, jint slot, jboolean on) {
    FxEngine::instance().dj().setFxEnabled(target, slot, on == JNI_TRUE);
}

FX_JNI(void, nativeDjSetFxMix)(JNIEnv*, jobject, jint target, jint slot, jfloat mix) { FxEngine::instance().dj().setFxMix(target, slot, mix); }

FX_JNI(void, nativeDjSetFxParam)(JNIEnv*, jobject, jint target, jint slot, jint param, jfloat v) {
    FxEngine::instance().dj().setFxParam(target, slot, param, v);
}

FX_JNI(void, nativeDjPauseAll)(JNIEnv*, jobject) { FxEngine::instance().dj().pauseAll(); }

// Offline engine self-test on this device (Validation Lab, mode J). Returns the ids of failed effects.
FX_JNI(jstring, nativeDjSelfTest)(JNIEnv* env, jobject, jstring tmpDir, jdoubleArray out) {
    const char* dir = env->GetStringUTFChars(tmpDir, nullptr);
    fx::DjSelfTestResult r;
    fx::runDjSelfTest(dir, r);
    env->ReleaseStringUTFChars(tmpDir, dir);
    double tmp[19] = {r.bpmFound, r.bpmError, r.gridErrorMs, r.confidence, r.positionErrorMs, r.syncErrorMs, r.eqKillDb, r.xfCenterDb,
                      (double)r.fxTested, (double)r.fxFailed, r.samplerQuantizeErrorMs, r.recFrames, r.recExpected, r.recDropped,
                      r.recHeaderOk ? 1.0 : 0.0, r.cpuRealtime, r.elapsedMs, r.keyLockPitchErrorPct, r.keyLockWorstUs};
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), 19), tmp);
    return env->NewStringUTF(r.fxFailedIds);
}

FX_JNI(void, nativeDjSetSamplerGain)(JNIEnv*, jobject, jfloat db) { FxEngine::instance().setSamplerGainDb(db); }
FX_JNI(void, nativeSetOutputRoute)(JNIEnv*, jobject, jint deviceId, jint channels) { FxEngine::instance().setOutputRoute(deviceId, channels); }

// ---- mix recorder (final DJ output) ----
FX_JNI(jint, nativeRecStart)(JNIEnv* env, jobject, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    auto& e = FxEngine::instance();
    const int rc = e.recorder().start(p, e.sampleRate() > 0 ? e.sampleRate() : 48000);
    env->ReleaseStringUTFChars(path, p);
    return rc;
}
FX_JNI(void, nativeRecPause)(JNIEnv*, jobject, jboolean on) { FxEngine::instance().recorder().pause(on == JNI_TRUE); }
FX_JNI(jlong, nativeRecStop)(JNIEnv*, jobject) { return (jlong)FxEngine::instance().recorder().stop(); }
FX_JNI(void, nativeRecCancel)(JNIEnv*, jobject) { FxEngine::instance().recorder().cancel(); }
// [state, frames, dropped, errno, sampleRate, limitReached]
FX_JNI(void, nativeRecStatus)(JNIEnv* env, jobject, jlongArray out) {
    auto& r = FxEngine::instance().recorder();
    jlong tmp[6] = {r.state(), r.frames(), (jlong)r.dropped(), r.error(), r.sampleRate(), r.limitReached() ? 1 : 0};
    env->SetLongArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), 6), tmp);
}

FX_JNI(void, nativeDjCollect)(JNIEnv*, jobject) { FxEngine::instance().dj().collect(); }

// out: [0] position s, [1] length s, [2] flags (1 loaded, 2 playing, 4 complete, 8 scratching,
// 16 loop, 32 buffering), [3] cue s, [4] loop in, [5] loop out, [6] rate, [7] peak, [8] stamp ns,
// [9] master peak, [10..17] hot cues (s, -1 empty)
FX_JNI(void, nativeDjState)(JNIEnv* env, jobject, jint deck, jdoubleArray out) {
    auto& dj = FxEngine::instance().dj();
    const auto st = dj.deckState(deck);
    double tmp[25];
    tmp[0] = st.position; tmp[1] = st.length;
    tmp[2] = (st.loaded ? 1 : 0) | (st.playing ? 2 : 0) | (st.complete ? 4 : 0) | (st.scratching ? 8 : 0) | (st.loopActive ? 16 : 0) |
             (st.buffering ? 32 : 0) | (st.synced ? 64 : 0) | (st.rolling ? 128 : 0) | (st.reverse ? 256 : 0);
    tmp[3] = st.cue; tmp[4] = st.loopIn; tmp[5] = st.loopOut; tmp[6] = st.rate; tmp[7] = st.peak; tmp[8] = (double)st.stampNs;
    tmp[9] = dj.masterPeak();
    for (int i = 0; i < 8; ++i) tmp[10 + i] = st.hotCues[i];
    tmp[18] = st.beat; tmp[19] = st.effPitch; tmp[20] = st.slip; tmp[21] = st.phaseError;
    tmp[22] = st.motion + 1; tmp[23] = (double)st.perfPost; tmp[24] = st.tail ? 1.0 : 0.0;
    const jsize n = std::min<jsize>(env->GetArrayLength(out), 25);
    env->SetDoubleArrayRegion(out, 0, n, tmp);
}

// ================================================================ Studio: sound packs, loops, stems, remix
#include "../dsp/SoundFactory.h"
#include "../dsp/StudioIo.h"

namespace {
std::atomic<float> gStemProgress{0.0f};
std::atomic<bool> gStemCancel{false};
}

FX_JNI(jfloatArray, nativeSoundRender)(JNIEnv* env, jobject, jint genre, jint type, jfloat bpm, jint bars, jint root, jboolean minor,
                                        jint variant, jint seed, jfloat sampleRate) {
    fx::SoundRecipe r;
    r.genre = (fx::SoundGenre)std::max(0, std::min((int)fx::SoundGenre::Count - 1, (int)genre));
    r.type = (fx::SoundType)std::max(0, std::min((int)fx::SoundType::Count - 1, (int)type));
    r.bpm = bpm;
    r.bars = bars;
    r.root = ((root % 12) + 12) % 12;
    r.minor = minor;
    r.variant = variant;
    r.seed = (uint32_t)seed;
    std::vector<float> out;
    const int frames = fx::renderSound(r, sampleRate > 8000.0f ? sampleRate : 48000.0f, out);
    jfloatArray a = env->NewFloatArray((jsize)(frames * 2));
    if (a) env->SetFloatArrayRegion(a, 0, (jsize)(frames * 2), out.data());
    return a;
}

FX_JNI(jfloat, nativeSoundGenreBpm)(JNIEnv*, jobject, jint genre) { return fx::soundGenreBpm((fx::SoundGenre)genre); }

FX_JNI(jboolean, nativeWavWrite)(JNIEnv* env, jobject, jstring path, jfloatArray data, jint channels, jint sampleRate) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    const jsize n = env->GetArrayLength(data);
    std::vector<float> v((size_t)n);
    env->GetFloatArrayRegion(data, 0, n, v.data());
    const bool ok = fx::writeWavFloat(p, v.data(), n / std::max(1, (int)channels), channels, sampleRate);
    env->ReleaseStringUTFChars(path, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// loops of the DJ Mode (slot 0..3)
FX_JNI(void, nativeLoopSet)(JNIEnv* env, jobject, jint slot, jfloatArray data, jint frames, jfloat sampleRate, jfloat beats) {
    auto& lp = FxEngine::instance().dj().loops();
    if (!data) { lp.setLoop(slot, nullptr); return; }
    const jsize n = env->GetArrayLength(data);
    if (n < frames * 2) return;
    std::vector<float> v((size_t)n);
    env->GetFloatArrayRegion(data, 0, n, v.data());
    lp.setLoop(slot, fx::LoopPlayer::makeLoop(v.data(), frames, sampleRate, beats));
}
FX_JNI(void, nativeLoopPlay)(JNIEnv*, jobject, jint slot, jint quant) { FxEngine::instance().dj().loops().play(slot, quant); }
FX_JNI(void, nativeLoopStop)(JNIEnv*, jobject, jint slot, jboolean atEnd) { FxEngine::instance().dj().loops().stop(slot, atEnd); }
FX_JNI(void, nativeLoopGain)(JNIEnv*, jobject, jint slot, jfloat db) { FxEngine::instance().dj().loops().setGainDb(slot, db); }
FX_JNI(void, nativeLoopKeyLock)(JNIEnv*, jobject, jint slot, jboolean on) { FxEngine::instance().dj().loops().setKeyLock(slot, on); }
FX_JNI(void, nativeLoopState)(JNIEnv* env, jobject, jfloatArray out) {
    float tmp[fx::LoopPlayer::kSlots * 3];
    for (int s = 0; s < fx::LoopPlayer::kSlots; ++s) {
        const auto st = FxEngine::instance().dj().loops().state(s);
        tmp[s * 3] = (float)((st.loaded ? 1 : 0) | (st.playing ? 2 : 0) | (st.waiting ? 4 : 0));
        tmp[s * 3 + 1] = st.phase;
        tmp[s * 3 + 2] = st.beats;
    }
    env->SetFloatArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), fx::LoopPlayer::kSlots * 3), tmp);
}

// stems
FX_JNI(jboolean, nativeStemSeparate)(JNIEnv* env, jobject, jlong mix, jobjectArray paths) {
    if (env->GetArrayLength(paths) != 4) return JNI_FALSE;
    std::string ps[4];
    const char* pp[4];
    for (int k = 0; k < 4; ++k) {
        auto js = (jstring)env->GetObjectArrayElement(paths, k);
        const char* c = env->GetStringUTFChars(js, nullptr);
        ps[k] = c;
        env->ReleaseStringUTFChars(js, c);
        pp[k] = ps[k].c_str();
    }
    gStemCancel.store(false);
    gStemProgress.store(0.0f);
    return fx::separateToFiles(reinterpret_cast<fx::DjTrack*>(mix), pp, &gStemProgress, &gStemCancel) ? JNI_TRUE : JNI_FALSE;
}
FX_JNI(jfloat, nativeStemProgress)(JNIEnv*, jobject) { return gStemProgress.load(); }
FX_JNI(void, nativeStemCancel)(JNIEnv*, jobject) { gStemCancel.store(true); }
FX_JNI(jboolean, nativeTrackToWav)(JNIEnv* env, jobject, jlong handle, jstring path) {
    auto* t = reinterpret_cast<fx::DjTrack*>(handle);
    if (!t) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    const bool ok = fx::writeWav16(p, t->pcm(), t->available(), 2, (int)t->sampleRate());
    env->ReleaseStringUTFChars(path, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}
FX_JNI(jboolean, nativeStemMixToWav)(JNIEnv* env, jobject, jlongArray stems, jfloatArray gains, jstring path) {
    jlong h[4] = {};
    float g[4] = {};
    if (env->GetArrayLength(stems) != 4 || env->GetArrayLength(gains) != 4) return JNI_FALSE;
    env->GetLongArrayRegion(stems, 0, 4, h);
    env->GetFloatArrayRegion(gains, 0, 4, g);
    fx::DjTrack* t[4];
    for (int k = 0; k < 4; ++k) t[k] = reinterpret_cast<fx::DjTrack*>(h[k]);
    const char* p = env->GetStringUTFChars(path, nullptr);
    const bool ok = fx::mixStemsToWav(p, t, g);
    env->ReleaseStringUTFChars(path, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// remix player
FX_JNI(void, nativeRemixLoad)(JNIEnv* env, jobject, jlong mix, jlongArray stems) {
    fx::DjTrack* t[4] = {};
    if (stems && env->GetArrayLength(stems) == 4) {
        jlong h[4];
        env->GetLongArrayRegion(stems, 0, 4, h);
        for (int k = 0; k < 4; ++k) t[k] = reinterpret_cast<fx::DjTrack*>(h[k]);
    }
    FxEngine::instance().remix().load(reinterpret_cast<fx::DjTrack*>(mix), t);
}
// id: 0 gain dB, 1 mute, 2 solo, 3 fx enabled, 4 fx mix | global (stem ignored): 10 target BPM, 11 key lock, 12 volume dB,
// 13 grid BPM (value) + first beat (value2), 14 drum replacement
FX_JNI(void, nativeRemixSet)(JNIEnv*, jobject, jint id, jint stem, jfloat v, jdouble v2) {
    auto& r = FxEngine::instance().remix();
    switch (id) {
        case 0: r.setStemGain(stem, v); break;
        case 1: r.setMute(stem, v > 0.5f); break;
        case 2: r.setSolo(stem, v > 0.5f); break;
        case 3: r.setFxEnabled(stem, v > 0.5f); break;
        case 4: r.setFxMix(stem, v); break;
        case 10: r.setTargetBpm(v); break;
        case 11: r.setKeyLock(v > 0.5f); break;
        case 12: r.setVolumeDb(v); break;
        case 13: r.setGrid(v, v2); break;
        case 14: FxEngine::instance().setStudioDrums(v > 0.5f); break;
        default: break;
    }
}
FX_JNI(jboolean, nativeRemixSetFx)(JNIEnv*, jobject, jint stem, jint effect) { return FxEngine::instance().remix().setFx(stem, effect) ? JNI_TRUE : JNI_FALSE; }
FX_JNI(void, nativeRemixFxParam)(JNIEnv*, jobject, jint stem, jint p, jfloat v) { FxEngine::instance().remix().setFxParam(stem, p, v); }
FX_JNI(void, nativeRemixPlay)(JNIEnv*, jobject, jboolean on) { FxEngine::instance().remix().play(on); }
FX_JNI(void, nativeRemixSeek)(JNIEnv*, jobject, jdouble s) { FxEngine::instance().remix().seek(s); }
FX_JNI(void, nativeRemixCollect)(JNIEnv*, jobject) { FxEngine::instance().remix().collect(); }
FX_JNI(void, nativeRemixState)(JNIEnv* env, jobject, jdoubleArray out) {
    const auto s = FxEngine::instance().remix().state();
    double tmp[6] = {(double)((s.loaded ? 1 : 0) | (s.stems ? 2 : 0) | (s.playing ? 4 : 0)), s.position, s.length, s.rate, s.peak, 0.0};
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), 6), tmp);
}

#include "../dsp/StudioSelfTest.h"
// [cueIsolationDb, keyFound, keyExpected, keyMs, stemRealtime, stemSumErrorLsb, remixRealtime, remixWorstUs,
//  loopPhaseErrorMs, soundsRendered, soundsBad, soundsMs, elapsedMs]
FX_JNI(void, nativeStudioSelfTest)(JNIEnv* env, jobject, jdoubleArray out) {
    fx::StudioSelfTestResult r;
    fx::runStudioSelfTest(r);
    double t[19] = {r.cueIsolationDb, (double)r.keyFound, (double)r.keyExpected, r.keyMs, r.stemRealtime, (double)r.stemSumErrorLsb,
                    r.remixRealtime, r.remixWorstUs, r.loopPhaseErrorMs, (double)r.soundsRendered, (double)r.soundsBad, r.soundsMs, r.elapsedMs,
                    (double)r.sfxRendered, (double)r.sfxBad, r.sfxRenderMs, r.sfxWorstUs, r.brakeOk ? 1.0 : 0.0, r.echoOutOk ? 1.0 : 0.0};
    env->SetDoubleArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), 19), t);
}


// ================================================================ DJ Sound FX sampler
#include "../dsp/SfxFactory.h"
// "id|name|category|beats" per line
FX_JNI(jstring, nativeSfxCatalog)(JNIEnv* env, jobject) {
    std::string s;
    for (const auto& c : fx::sfxCatalog()) { s += c.id; s += '|'; s += c.name; s += '|'; s += c.category; s += '|'; s += std::to_string(c.beats); s += '\n'; }
    return env->NewStringUTF(s.c_str());
}
FX_JNI(jfloatArray, nativeSfxRender)(JNIEnv* env, jobject, jstring id, jfloat sampleRate) {
    const char* p = env->GetStringUTFChars(id, nullptr);
    std::vector<float> out;
    float beats = 0.0f;
    const int frames = fx::renderSfx(p, sampleRate > 8000.0f ? sampleRate : 48000.0f, out, beats);
    env->ReleaseStringUTFChars(id, p);
    jfloatArray a = env->NewFloatArray((jsize)(frames * 2));
    if (a && frames > 0) env->SetFloatArrayRegion(a, 0, (jsize)(frames * 2), out.data());
    return a;
}
FX_JNI(void, nativeSfxLoad)(JNIEnv* env, jobject, jint pad, jfloatArray data, jint frames, jfloat sampleRate, jfloat beats) {
    auto& sx = FxEngine::instance().dj().sfx();
    if (!data || frames <= 0) { sx.setSample(pad, nullptr); return; }
    const jsize n = env->GetArrayLength(data);
    if (n < frames * 2) return;
    std::vector<float> v((size_t)n);
    env->GetFloatArrayRegion(data, 0, n, v.data());
    sx.setSample(pad, fx::SfxPlayer::makeSample(v.data(), frames, sampleRate, beats));
}
FX_JNI(void, nativeSfxPad)(JNIEnv*, jobject, jint pad, jint mode, jint quant, jfloat gainDb, jfloat pitch, jfloat length, jfloat reverb, jfloat delay, jint choke) {
    FxEngine::instance().dj().sfx().setPad(pad, mode, quant, gainDb, pitch, length, reverb, delay, choke);
}
FX_JNI(void, nativeSfxTrigger)(JNIEnv*, jobject, jint pad) { FxEngine::instance().dj().sfx().trigger(pad); }
FX_JNI(void, nativeSfxRelease)(JNIEnv*, jobject, jint pad) { FxEngine::instance().dj().sfx().release(pad); }
FX_JNI(void, nativeSfxStopAll)(JNIEnv*, jobject) { FxEngine::instance().dj().sfx().stopAll(); }
FX_JNI(void, nativeSfxMaster)(JNIEnv*, jobject, jfloat db) { FxEngine::instance().dj().sfx().setMasterDb(db); }
// [flags (1 loaded, 2 playing, 4 waiting, 8 toggled), level] × 16, then active voices
FX_JNI(void, nativeSfxState)(JNIEnv* env, jobject, jfloatArray out) {
    float t[fx::SfxPlayer::kPads * 2 + 1];
    auto& sx = FxEngine::instance().dj().sfx();
    for (int p = 0; p < fx::SfxPlayer::kPads; ++p) {
        const auto st = sx.padState(p);
        t[p * 2] = (float)((st.loaded ? 1 : 0) | (st.playing ? 2 : 0) | (st.waiting ? 4 : 0));
        t[p * 2 + 1] = st.level;
    }
    t[fx::SfxPlayer::kPads * 2] = (float)sx.activeVoices();
    env->SetFloatArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), fx::SfxPlayer::kPads * 2 + 1), t);
}
