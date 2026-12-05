// FX Studio — desktop audio engine (Windows: WASAPI through miniaudio).
//
// Same public interface as the Android engine (app/src/main/cpp/android/FxEngine.h) so the shared
// JNI bridge and every DSP module (DJ, effects, drums, remix, sound FX) compile unchanged. Only the
// audio I/O differs: a miniaudio playback device replaces the Oboe stream. The phone-only sources
// (playback capture, microphone) are not part of the desktop app and answer with "unavailable".
#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <thread>
#include <string>
#include <vector>

#include "../../../app/src/main/cpp/dsp/DjEngine.h"
#include "../../../app/src/main/cpp/dsp/DrumEngine.h"
#include "../../../app/src/main/cpp/dsp/FxChain.h"
#include "../../../app/src/main/cpp/dsp/MixRecorder.h"
#include "../../../app/src/main/cpp/dsp/OutputLayout.h"
#include "../../../app/src/main/cpp/dsp/PadBank.h"
#include "../../../app/src/main/cpp/dsp/RemixEngine.h"
#include "../../../app/src/main/cpp/dsp/TestSignal.h"

namespace fx {

enum class Source : int { Test = 0, External = 1, Mic = 2, Pads = 3, Dj = 4, Studio = 5 };

// Same indices as the Android engine (EngineStatus.kt).
enum StatusIndex : int {
    kStRunning = 0, kStSampleRate, kStFramesPerBurst, kStBufferFrames, kStOutputLatencyMs, kStCpuLoad,
    kStInPeak, kStOutPeak, kStLimiterGain, kStClipEvents, kStUnderruns, kStSkips, kStNanResets,
    kStActiveCount, kStRingFillMs, kStAudioApi, kStExclusive, kStRestarts, kStInternalDelayMs,
    kStFramesPushedK, kStXRuns, kStSource, kStMicRunning, kStDeviceId, kStRestarting, kStFailed, kStPadsActive,
    kStSharedMode, kStOutChannels, kStOutLayout, kStCueRequested, kStCount
};

class FxEngine {
public:
    static FxEngine& instance();

    FxChain& chain() { return chain_; }
    PadBank& pads() { return pads_; }
    DrumEngine& drums() { return drums_; }
    DjEngine& dj() { return dj_; }
    RemixEngine& remix() { return remix_; }
    MixRecorder& recorder() { return rec_; }
    int sampleRate() const { return (int)sr_; }
    void setSamplerGainDb(float db) { samplerGain_.store(std::pow(10.0f, std::max(-60.0f, std::min(6.0f, db)) / 20.0f)); }
    void setStudioDrums(bool on) { studioDrums_.store(on); }
    int start(Source source, int sampleRate);
    void stop();
    bool running() const { return running_.load(); }
    void setTestMode(int mode) { test_.setMode(mode); }
    void setOutputRoute(int deviceId, int channels);
    // Device watchdog: Windows can stop or invalidate the output device when the default one changes (Bluetooth headphones off,
    // speakers, wired headphones...). The watchdog notices a stopped device or a callback that stopped coming and reopens the
    // output on the CURRENT default device, keeping the engine state (decks, tracks, effects) and its sample rate.
    int deviceRestarts() const { return restarts_.load(); }
    bool debugStopDevice();  // tests: stops the device behind the engine's back (as a device change does)
    // phone-only features
    void pushCapture(const int16_t*, int, int64_t, int64_t) {}
    void resetCaptureClock() {}
    int64_t lastClickNs() const { return -1; }
    void injectClick() {}
    void status(float* out, int n);

    // desktop: output devices "index|name|maxChannels" per line (index = id for setOutputRoute, 1-based)
    std::string outputDevices();
    // called by miniaudio
    void render(float* out, int frames, int channels);

private:
    FxEngine();
    void prepareForRate(float sr);
    int openDevice(bool keepRate = false);
    void closeDevice();
    void watchdogLoop();

    FxChain chain_;
    PadBank pads_;
    DrumEngine drums_;
    DjEngine dj_;
    RemixEngine remix_;
    MixRecorder rec_;
    TestSignal test_;
    std::mutex lifecycle_;
    struct Device;
    std::unique_ptr<Device> dev_;
    std::atomic<bool> running_{false}, studioDrums_{false};
    std::atomic<bool> wantRunning_{false};  // between start() and stop(): the watchdog keeps the output alive
    std::atomic<uint64_t> callbacks_{0};
    std::atomic<bool> deviceEvent_{false};  // miniaudio told us the device stopped / was interrupted
    std::atomic<int> restarts_{0};
    std::atomic<bool> watchdogQuit_{false};
    std::thread watchdog_;
    std::atomic<int> source_{0};
    std::atomic<int> routeDevice_{0}, routeChannels_{2}, outChannels_{2}, outLayout_{0};
    int requestedRate_ = 48000;
    float sr_ = 48000.0f;
    bool prepared_ = false;
    int periodFrames_ = 256;
    std::vector<float> l_, r_, smpL_, smpR_, cueL_, cueR_;
    std::atomic<float> samplerGain_{1.0f};
    float samplerGainCur_ = 1.0f;
    std::atomic<float> cpuLoad_{0.0f}, outPeak_{0.0f};
};

}  // namespace fx
