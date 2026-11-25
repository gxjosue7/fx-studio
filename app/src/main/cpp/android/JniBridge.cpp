// JNI bridge: com.fxstudio.app.engine.NativeEngine
#include <jni.h>

#include <string>
#include <vector>

#include "../dsp/Analysis.h"
#include "../dsp/DjAnalysis.h"
#include "../dsp/DjKey.h"
#include "../dsp/DjSelfTest.h"
#include "FxEngine.h"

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
    double tmp[22];
    tmp[0] = st.position; tmp[1] = st.length;
    tmp[2] = (st.loaded ? 1 : 0) | (st.playing ? 2 : 0) | (st.complete ? 4 : 0) | (st.scratching ? 8 : 0) | (st.loopActive ? 16 : 0) |
             (st.buffering ? 32 : 0) | (st.synced ? 64 : 0) | (st.rolling ? 128 : 0) | (st.reverse ? 256 : 0);
    tmp[3] = st.cue; tmp[4] = st.loopIn; tmp[5] = st.loopOut; tmp[6] = st.rate; tmp[7] = st.peak; tmp[8] = (double)st.stampNs;
    tmp[9] = dj.masterPeak();
    for (int i = 0; i < 8; ++i) tmp[10 + i] = st.hotCues[i];
    tmp[18] = st.beat; tmp[19] = st.effPitch; tmp[20] = st.slip; tmp[21] = st.phaseError;
    const jsize n = std::min<jsize>(env->GetArrayLength(out), 22);
    env->SetDoubleArrayRegion(out, 0, n, tmp);
}
