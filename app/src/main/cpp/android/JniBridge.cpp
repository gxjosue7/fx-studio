// JNI bridge: com.fxstudio.app.engine.NativeEngine
#include <jni.h>

#include <string>
#include <vector>

#include "../dsp/Analysis.h"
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
