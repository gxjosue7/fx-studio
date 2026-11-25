// FX Studio — Android audio engine (Oboe output + input sources + effect chain).
#pragma once

#include <oboe/Oboe.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <vector>

#include "../dsp/DjEngine.h"
#include "../dsp/DrumEngine.h"
#include "../dsp/RemixEngine.h"
#include "../dsp/FxChain.h"
#include "../dsp/MixRecorder.h"
#include "../dsp/OutputLayout.h"
#include "../dsp/PadBank.h"
#include "../dsp/SpscRing.h"
#include "../dsp/TestSignal.h"

namespace fx {

enum class Source : int { Test = 0, External = 1, Mic = 2, Pads = 3, Dj = 4, Studio = 5 };

// Indices of the status array exposed through JNI (keep in sync with EngineStatus.kt).
enum StatusIndex : int {
    kStRunning = 0, kStSampleRate, kStFramesPerBurst, kStBufferFrames, kStOutputLatencyMs, kStCpuLoad,
    kStInPeak, kStOutPeak, kStLimiterGain, kStClipEvents, kStUnderruns, kStSkips, kStNanResets,
    kStActiveCount, kStRingFillMs, kStAudioApi, kStExclusive, kStRestarts, kStInternalDelayMs,
    kStFramesPushedK, kStXRuns, kStSource, kStMicRunning, kStDeviceId, kStRestarting, kStFailed, kStPadsActive,
    kStSharedMode, kStOutChannels, kStOutLayout, kStCueRequested, kStCount
};

class FxEngine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    static FxEngine& instance();

    FxChain& chain() { return chain_; }
    PadBank& pads() { return pads_; }
    DrumEngine& drums() { return drums_; }
    DjEngine& dj() { return dj_; }
    RemixEngine& remix() { return remix_; }
    // Remix Studio: the drum machine plays on the remix beat clock (drum replacement).
    void setStudioDrums(bool on) { studioDrums_.store(on); }
    MixRecorder& recorder() { return rec_; }
    int sampleRate() const { return (int)sr_; }
    // DJ Mode: level of the sampler (drum pads / drum machine) in the DJ mix, dB.
    void setSamplerGainDb(float db) { samplerGain_.store(std::pow(10.0f, std::max(-60.0f, std::min(6.0f, db)) / 20.0f)); }
    int start(Source source, int sampleRate);
    // Output device and channel count for the next stream (0 = default device; 2 or 4 channels).
    // A running stream is reopened on a background thread; if the device refuses the channel count
    // the engine falls back to the default stereo output (status kStOutChannels / kStOutLayout).
    void setOutputRoute(int deviceId, int channels);
    void stop();
    bool running() const { return running_.load(); }
    void setTestMode(int mode) { test_.setMode(mode); }

    // Called from the Kotlin capture thread (AudioPlaybackCapture). Thread-safe vs. the callback.
    void pushCapture(const int16_t* interleaved, int frames, int64_t capFramePos, int64_t capTimeNs);
    void resetCaptureClock();

    void status(float* out, int n);
    int64_t lastClickNs() const { return lastClickNs_.load(); }
    // Adds a short 2 kHz test click to the output (any source) and records when it was emitted.
    void injectClick() { injectClick_.store(true); }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* data, int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

private:
    FxEngine();
    class MicCallback;

    int openOutput(int sampleRate, bool shared);
    void prepareForRate(float sr);
    int openMic();
    void closeStreams();
    void restartAsync();

    FxChain chain_;
    PadBank pads_;
    DrumEngine drums_;
    DjEngine dj_;
    RemixEngine remix_;
    std::atomic<bool> studioDrums_{false};
    bool padsPrepared_ = false;
    TestSignal test_;
    SpscRing ring_;
    std::mutex lifecycle_;
    std::shared_ptr<oboe::AudioStream> out_, in_;
    std::shared_ptr<MicCallback> micCb_;

    std::atomic<bool> running_{false};
    std::atomic<int> source_{0};
    int requestedRate_ = 48000;
    float sr_ = 48000.0f;
    bool chainPrepared_ = false;

    std::vector<float> l_, r_, pushScratch_, smpL_, smpR_, cueL_, cueR_;
    std::atomic<int> routeDevice_{0}, routeChannels_{2}, outChannels_{2}, outLayout_{0};
    MixRecorder rec_;
    std::atomic<float> samplerGain_{1.0f};
    float samplerGainCur_ = 1.0f;

    // statistics
    std::atomic<uint32_t> underruns_{0}, skips_{0}, restarts_{0};
    std::atomic<float> cpuLoad_{0.0f};
    std::atomic<int64_t> lastCallbackNs_{0};
    std::atomic<int64_t> lastBlockFirstIndex_{-1};
    std::atomic<int64_t> lastClickNs_{-1};
    std::atomic<int64_t> capTsFrame_{-1}, capTsNs_{-1};
    std::atomic<int64_t> framesPushed_{0};
    std::atomic<bool> receiving_{false};
    std::atomic<bool> injectClick_{false};
    std::atomic<bool> restarting_{false}, failed_{false}, userStopped_{true};
    std::atomic<int> restartGeneration_{0};
    int clickPos_ = -1;
};

}  // namespace fx
