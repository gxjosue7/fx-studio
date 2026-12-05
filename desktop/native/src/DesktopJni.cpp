// Desktop-only JNI: audio file decoding (WAV / MP3 / FLAC through miniaudio) and output devices.
// Kotlin side: com.fxstudio.app.desktop.DesktopNative.
#include <jni.h>

#include <string>
#include <vector>

#define MA_NO_DEVICE_IO
#include "../third_party/miniaudio.h"
#include "FxEngine.h"
#include "../../../app/src/main/cpp/dsp/FileUtf8.h"

#define DJ_JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_fxstudio_app_desktop_DesktopNative_##name

// Tests: stops the output device behind the engine's back (what a device change does); the watchdog must reopen it.
DJ_JNI(jboolean, nativeDebugStopDevice)(JNIEnv*, jclass) { return fx::FxEngine::instance().debugStopDevice() ? JNI_TRUE : JNI_FALSE; }
DJ_JNI(jint, nativeDeviceRestarts)(JNIEnv*, jclass) { return (jint)fx::FxEngine::instance().deviceRestarts(); }

DJ_JNI(jstring, nativeOutputDevices)(JNIEnv* env, jclass) {
    return env->NewStringUTF(fx::FxEngine::instance().outputDevices().c_str());
}

// Opens a decoder (stereo int16 at the file's own rate). info = [sampleRate, totalFrames (0 if unknown)].
DJ_JNI(jlong, nativeDecOpen)(JNIEnv* env, jclass, jstring path, jlongArray info) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    auto* d = new ma_decoder();
    ma_decoder_config cfg = ma_decoder_config_init(ma_format_s16, 2, 0);
#ifdef _WIN32
    // UTF-8 path → wide (non-ASCII file names on Windows)
    const ma_result r = ma_decoder_init_file_w(fx::utf8ToWide(p).c_str(), &cfg, d);
#else
    const ma_result r = ma_decoder_init_file(p, &cfg, d);
#endif
    env->ReleaseStringUTFChars(path, p);
    if (r != MA_SUCCESS) { delete d; return 0; }
    ma_uint64 frames = 0;
    ma_decoder_get_length_in_pcm_frames(d, &frames);
    jlong v[2] = {(jlong)d->outputSampleRate, (jlong)frames};
    env->SetLongArrayRegion(info, 0, 2, v);
    return (jlong)d;
}

// Reads up to buffer.length / 2 frames; returns frames read (0 = end).
DJ_JNI(jint, nativeDecRead)(JNIEnv* env, jclass, jlong h, jshortArray buf) {
    auto* d = reinterpret_cast<ma_decoder*>(h);
    if (!d) return 0;
    const jsize n = env->GetArrayLength(buf);
    std::vector<int16_t> tmp((size_t)n);
    ma_uint64 got = 0;
    ma_decoder_read_pcm_frames(d, tmp.data(), (ma_uint64)(n / 2), &got);
    if (got > 0) env->SetShortArrayRegion(buf, 0, (jsize)(got * 2), tmp.data());
    return (jint)got;
}

DJ_JNI(void, nativeDecClose)(JNIEnv*, jclass, jlong h) {
    auto* d = reinterpret_cast<ma_decoder*>(h);
    if (!d) return;
    ma_decoder_uninit(d);
    delete d;
}
