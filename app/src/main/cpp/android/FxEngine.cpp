#include "FxEngine.h"

#include <android/log.h>
#include <time.h>

#include <chrono>
#include <thread>

#if defined(__x86_64__) || defined(__i386__)
#include <xmmintrin.h>
#endif

#define LOG_TAG "FxEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace fx {

namespace {
int64_t nowNs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

// Flush-to-zero for denormals during the callback (feedback paths decaying to silence would
// otherwise hit slow denormal arithmetic on some CPUs).
class ScopedFlushDenormals {
public:
    ScopedFlushDenormals() {
#if defined(__aarch64__)
        uint64_t fpcr;
        __asm__ __volatile__("mrs %0, fpcr" : "=r"(fpcr));
        saved_ = fpcr;
        fpcr |= (1ULL << 24);
        __asm__ __volatile__("msr fpcr, %0" : : "r"(fpcr));
#elif defined(__x86_64__) || defined(__i386__)
        saved_ = _mm_getcsr();
        _mm_setcsr((unsigned)saved_ | 0x8040u);
#endif
    }
    ~ScopedFlushDenormals() {
#if defined(__aarch64__)
        __asm__ __volatile__("msr fpcr, %0" : : "r"(saved_));
#elif defined(__x86_64__) || defined(__i386__)
        _mm_setcsr((unsigned)saved_);
#endif
    }

private:
    uint64_t saved_ = 0;
};

constexpr int kMaxChunk = 2048;
}  // namespace

// Microphone input: writes into the same ring buffer the output callback reads from.
class FxEngine::MicCallback : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    explicit MicCallback(FxEngine& e) : e_(e) { scratch_.assign(kMaxChunk * 2, 0.0f); }
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* s, void* data, int32_t n) override {
        const float* in = static_cast<const float*>(data);
        const int ch = s->getChannelCount();
        int off = 0;
        while (off < n) {
            const int c = std::min(kMaxChunk, n - off);
            for (int i = 0; i < c; ++i) {
                const float a = in[(off + i) * ch];
                const float b = ch > 1 ? in[(off + i) * ch + 1] : a;
                scratch_[(size_t)(2 * i)] = a;
                scratch_[(size_t)(2 * i + 1)] = b;
            }
            e_.ring_.write(scratch_.data(), c);
            off += c;
        }
        e_.framesPushed_.fetch_add(n);
        e_.receiving_.store(true);
        return oboe::DataCallbackResult::Continue;
    }
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result error) override {
        LOGW("mic stream closed: %s", oboe::convertToText(error));
        if (error == oboe::Result::ErrorDisconnected) e_.restartAsync();
    }

private:
    FxEngine& e_;
    std::vector<float> scratch_;
};

FxEngine& FxEngine::instance() {
    static FxEngine* engine = new FxEngine();  // intentionally leaked: lives for the process
    return *engine;
}

FxEngine::FxEngine() {
    l_.assign(kMaxChunk, 0.0f);
    r_.assign(kMaxChunk, 0.0f);
    pushScratch_.assign(kMaxChunk * 2, 0.0f);
    smpL_.assign(kMaxChunk, 0.0f);
    smpR_.assign(kMaxChunk, 0.0f);
    cueL_.assign(kMaxChunk, 0.0f);
    cueR_.assign(kMaxChunk, 0.0f);
}

int FxEngine::openOutput(int sampleRate, bool shared) {
    oboe::AudioStreamBuilder b;
    // Independent Mode uses Shared: it must coexist with other apps' playback (e.g. Spotify) on
    // the same output; Exclusive (MMAP) is only requested for the processing sources.
    b.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(shared ? oboe::SharingMode::Shared : oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(routeChannels_.load() >= 4 ? 4 : 2)
        ->setSampleRate(sampleRate)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)
        // Our own output must never be re-captured by our playback capture (feedback loop).
        ->setAllowedCapturePolicy(oboe::AllowedCapturePolicy::None)
        ->setDataCallback(this)
        ->setErrorCallback(this);
    if (routeDevice_.load() > 0) b.setDeviceId(routeDevice_.load());
    oboe::Result r = b.openStream(out_);
    if (r != oboe::Result::OK && (routeDevice_.load() > 0 || routeChannels_.load() > 2)) {
        // the chosen device / channel count is not available: fall back to the default stereo output
        LOGW("openStream(output, device %d, %d ch) failed: %s; using the default stereo output", routeDevice_.load(),
             routeChannels_.load(), oboe::convertToText(r));
        out_.reset();
        b.setDeviceId(oboe::kUnspecified);
        b.setChannelCount(2);
        r = b.openStream(out_);
    }
    if (r != oboe::Result::OK) {
        LOGW("openStream(output) failed: %s", oboe::convertToText(r));
        out_.reset();
        return (int)r;
    }
    outChannels_.store(out_->getChannelCount());
    const int burst = out_->getFramesPerBurst();
    if (burst > 0) out_->setBufferSizeInFrames(burst * 2);
    LOGI("output: %d Hz, burst %d, buffer %d, api %s, sharing %s", out_->getSampleRate(), burst,
         out_->getBufferSizeInFrames(), out_->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSLES",
         out_->getSharingMode() == oboe::SharingMode::Exclusive ? "exclusive" : "shared");
    return 0;
}

int FxEngine::openMic() {
    micCb_ = std::make_shared<MicCallback>(*this);
    oboe::AudioStreamBuilder b;
    b.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setSampleRate((int)sr_)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setInputPreset(oboe::InputPreset::VoicePerformance)
        ->setDataCallback(micCb_)
        ->setErrorCallback(micCb_);
    oboe::Result r = b.openStream(in_);
    if (r != oboe::Result::OK) {
        LOGW("openStream(mic) failed: %s", oboe::convertToText(r));
        in_.reset();
        return (int)r;
    }
    r = in_->requestStart();
    return r == oboe::Result::OK ? 0 : (int)r;
}

void FxEngine::closeStreams() {
    running_.store(false);
    if (in_) { in_->stop(); in_->close(); in_.reset(); }
    if (out_) { out_->stop(); out_->close(); out_.reset(); }
}

void FxEngine::prepareForRate(float sr) {
    // Called with every stream closed (no audio callback running).
    if (!chainPrepared_ || sr != sr_) {
        sr_ = sr;
        chain_.prepare(sr_);
        chainPrepared_ = true;
        pads_.prepare(sr_);
        drums_.prepare(sr_);
        dj_.prepare(sr_);
        remix_.prepare(sr_);
        padsPrepared_ = true;
    } else if (!padsPrepared_) {
        pads_.prepare(sr_);
        drums_.prepare(sr_);
        dj_.prepare(sr_);
        remix_.prepare(sr_);
        padsPrepared_ = true;
    }
}

int FxEngine::start(Source source, int sampleRate) {
    std::lock_guard<std::mutex> lock(lifecycle_);
    restartGeneration_.fetch_add(1);  // cancels any pending route-change reopen
    closeStreams();
    userStopped_.store(false);
    restarting_.store(false);
    failed_.store(false);
    requestedRate_ = sampleRate > 0 ? sampleRate : 48000;
    source_.store((int)source);
    int res = openOutput(requestedRate_, source == Source::Pads);
    if (res != 0) return res;
    prepareForRate((float)out_->getSampleRate());
    test_.prepare(sr_);
    ring_.allocate((int)sr_);  // up to 1 s of buffered input
    underruns_.store(0);
    skips_.store(0);
    framesPushed_.store(0);
    receiving_.store(false);
    capTsFrame_.store(-1);
    capTsNs_.store(-1);
    lastBlockFirstIndex_.store(-1);
    source_.store((int)source);
    if (source == Source::Mic) {
        res = openMic();
        if (res != 0) { closeStreams(); return res; }
    }
    const oboe::Result r = out_->requestStart();
    if (r != oboe::Result::OK) { closeStreams(); return (int)r; }
    running_.store(true);
    return 0;
}

void FxEngine::setOutputRoute(int deviceId, int channels) {
    const int ch = channels >= 4 ? 4 : 2;
    const int dev = deviceId > 0 ? deviceId : 0;
    if (routeDevice_.exchange(dev) == dev && routeChannels_.exchange(ch) == ch) return;
    routeChannels_.store(ch);
    if (running_.load()) {
        restartGeneration_.fetch_add(1);  // a newer route wins over a pending reopen
        restartAsync();
    }
}

void FxEngine::stop() {
    userStopped_.store(true);
    restartGeneration_.fetch_add(1);
    std::lock_guard<std::mutex> lock(lifecycle_);
    closeStreams();
    restarting_.store(false);
}

void FxEngine::restartAsync() {
    // Route changes (Bluetooth connect/disconnect) close the stream; reopen it on a fresh thread,
    // retrying with back-off (the new device may need a moment). After the last attempt the
    // engine reports failed_ so the service/UI can show the real state instead of "active".
    if (userStopped_.load()) return;
    restarting_.store(true);
    const int gen = restartGeneration_.load();
    std::thread([this, gen] {
        static const int kDelaysMs[] = {0, 250, 700, 1500, 3000};
        for (int attempt = 0; attempt < 5; ++attempt) {
            if (kDelaysMs[attempt] > 0) std::this_thread::sleep_for(std::chrono::milliseconds(kDelaysMs[attempt]));
            std::lock_guard<std::mutex> lock(lifecycle_);
            if (userStopped_.load() || gen != restartGeneration_.load()) return;  // stopped or restarted meanwhile
            const Source src = (Source)source_.load();
            closeStreams();
            if (openOutput(requestedRate_, src == Source::Pads) != 0) continue;
            const float sr = (float)out_->getSampleRate();
            if (sr != sr_) { prepareForRate(sr); test_.prepare(sr_); }
            if (src == Source::Mic && openMic() != 0) { closeStreams(); continue; }
            if (out_->requestStart() == oboe::Result::OK) {
                running_.store(true);
                restarts_.fetch_add(1);
                restarting_.store(false);
                failed_.store(false);
                LOGI("stream restarted after route change (attempt %d)", attempt + 1);
                return;
            }
            closeStreams();
        }
        LOGW("stream could not be reopened after route change");
        failed_.store(true);
        restarting_.store(false);
    }).detach();
}

void FxEngine::onErrorAfterClose(oboe::AudioStream*, oboe::Result error) {
    LOGW("output stream closed: %s", oboe::convertToText(error));
    running_.store(false);
    if (error == oboe::Result::ErrorDisconnected) restartAsync();
}

void FxEngine::resetCaptureClock() {
    framesPushed_.store(0);
    capTsFrame_.store(-1);
    capTsNs_.store(-1);
    receiving_.store(false);
}

void FxEngine::pushCapture(const int16_t* in, int frames, int64_t capFramePos, int64_t capTimeNs) {
    constexpr float k = 1.0f / 32768.0f;
    int off = 0;
    while (off < frames) {
        const int c = std::min(kMaxChunk, frames - off);
        for (int i = 0; i < 2 * c; ++i) pushScratch_[(size_t)i] = (float)in[2 * off + i] * k;
        ring_.write(pushScratch_.data(), c);
        off += c;
    }
    if (capFramePos >= 0 && capTimeNs > 0) {
        capTsFrame_.store(capFramePos);
        capTsNs_.store(capTimeNs);
    }
    framesPushed_.fetch_add(frames);
    receiving_.store(true);
}

oboe::DataCallbackResult FxEngine::onAudioReady(oboe::AudioStream* stream, void* data, int32_t numFrames) {
    ScopedFlushDenormals ftz;
    const int64_t t0 = nowNs();
    float* out = static_cast<float*>(data);
    const int ch = stream->getChannelCount();
    const Source src = (Source)source_.load(std::memory_order_relaxed);
    int off = 0;
    bool first = true;
    while (off < numFrames) {
        const int n = std::min(kMaxChunk, numFrames - off);
        float* l = l_.data();
        float* r = r_.data();
        if (src == Source::Pads) {
            const bool bypass = chain_.getGlobal(GlobalParam::Bypass) > 0.5f;
            pads_.render(l, r, n, bypass, chain_.getGlobal(GlobalParam::GlobalIntensity));
            drums_.setBypass(bypass);
            drums_.setExternalClock(false, 0.0, 0.0);
            drums_.renderAdd(l, r, n);  // drum pads + drum machine, mixed before the master stage
        } else if (src == Source::Dj) {
            std::fill(l, l + n, 0.0f);
            std::fill(r, r + n, 0.0f);
            const bool wantCue = dj_.global(DjEngine::kCueMode) > 0.5f;
            if (wantCue) {
                std::fill(cueL_.begin(), cueL_.begin() + n, 0.0f);
                std::fill(cueR_.begin(), cueR_.begin() + n, 0.0f);
            }
            // two decks + DJ mixer, then the shared master stage; the headphone cue bus when routed
            dj_.renderAdd(l, r, n, wantCue ? cueL_.data() : nullptr, wantCue ? cueR_.data() : nullptr);
            // Sampler: the same DrumEngine (kits, samples, drum machine) on the decks' beat clock.
            double cb = 0.0, cbpf = 0.0;
            const bool cv = dj_.beatClock(cb, cbpf);
            float* sl = smpL_.data();
            float* sr = smpR_.data();
            std::fill(sl, sl + n, 0.0f);
            std::fill(sr, sr + n, 0.0f);
            drums_.setBypass(false);
            drums_.setExternalClock(cv, cb, cbpf);
            drums_.renderAdd(sl, sr, n);
            const float g1 = samplerGain_.load(std::memory_order_relaxed), g0 = samplerGainCur_;
            for (int i = 0; i < n; ++i) {
                const float g = g0 + (g1 - g0) * (float)(i + 1) / (float)n;  // ramped: no zipper noise
                l[i] += sl[i] * g;
                r[i] += sr[i] * g;
            }
            samplerGainCur_ = g1;
        } else if (src == Source::Studio) {
            std::fill(l, l + n, 0.0f);
            std::fill(r, r + n, 0.0f);
            remix_.renderAdd(l, r, n);  // 4 stems in lockstep
            if (studioDrums_.load(std::memory_order_relaxed)) {
                // drum replacement: the same DrumEngine (kits, patterns) on the remix beat clock
                double cb = 0.0, cbpf = 0.0;
                const bool cv = remix_.beatClock(cb, cbpf);
                float* sl = smpL_.data();
                float* sr = smpR_.data();
                std::fill(sl, sl + n, 0.0f);
                std::fill(sr, sr + n, 0.0f);
                drums_.setBypass(false);
                drums_.setExternalClock(cv, cb, cbpf);
                drums_.renderAdd(sl, sr, n);
                const float g1 = samplerGain_.load(std::memory_order_relaxed), g0 = samplerGainCur_;
                for (int i = 0; i < n; ++i) {
                    const float g = g0 + (g1 - g0) * (float)(i + 1) / (float)n;
                    l[i] += sl[i] * g;
                    r[i] += sr[i] * g;
                }
                samplerGainCur_ = g1;
            }
        } else if (src == Source::Test) {
            const int64_t before = test_.lastClickSample();
            test_.render(l, r, n);
            const int64_t click = test_.lastClickSample();
            if (click != before && click >= 0) {
                // The click is the last one rendered in this chunk; estimate when it left the app.
                lastClickNs_.store(t0 + (int64_t)((double)off * 1e9 / sr_));
            }
        } else {
            if (first) lastBlockFirstIndex_.store((int64_t)ring_.framesRead());
            const int got = ring_.read(l, r, n);
            if (got < n) {
                for (int i = got; i < n; ++i) l[i] = r[i] = 0.0f;
                if (receiving_.load(std::memory_order_relaxed)) underruns_.fetch_add(1);
            }
            // Drift / latency control: never let more than ~3 callbacks (min 30 ms) accumulate.
            const int maxBuffered = std::max(3 * numFrames, (int)(0.030f * sr_));
            const int avail = ring_.available();
            if (avail > maxBuffered) {
                ring_.skip(avail - maxBuffered / 2);
                skips_.fetch_add(1);
            }
        }
        first = false;
        if (src == Source::Pads || src == Source::Dj || src == Source::Studio) chain_.processMaster(l, r, n);
        else chain_.process(l, r, n);
        if (src == Source::Dj || src == Source::Studio) rec_.push(l, r, n);  // final DJ / remix mix, never other apps
        // Measurement click (after the chain so effects never alter it).
        if (injectClick_.exchange(false, std::memory_order_acq_rel)) {
            clickPos_ = 0;
            lastClickNs_.store(t0 + (int64_t)((double)off * 1e9 / sr_));
        }
        if (clickPos_ >= 0) {
            const int len = (int)(0.004f * sr_);
            for (int i = 0; i < n && clickPos_ < len; ++i, ++clickPos_) {
                const float t = (float)clickPos_ / (float)len;
                const float v = 0.7f * (0.5f - 0.5f * std::cos(kTwoPi * t)) * std::sin(kTwoPi * 2000.0f * (float)clickPos_ / sr_);
                l[i] = clampf(l[i] + v, -1.0f, 1.0f);
                r[i] = clampf(r[i] + v, -1.0f, 1.0f);
            }
            if (clickPos_ >= len) clickPos_ = -1;
        }
        float* o = out + (size_t)off * (size_t)ch;
        const int cueMode = src == Source::Dj ? (int)(dj_.global(DjEngine::kCueMode) + 0.5f) : kOutStereo;
        const bool cue = cueMode != kOutStereo;
        outLayout_.store(writeLayout(o, ch, n, l, r, cue ? cueL_.data() : nullptr, cue ? cueR_.data() : nullptr, cueMode),
                         std::memory_order_relaxed);
        off += n;
    }
    const int64_t t1 = nowNs();
    const float load = (float)((double)(t1 - t0) / ((double)numFrames / sr_ * 1e9));
    cpuLoad_.store(cpuLoad_.load(std::memory_order_relaxed) * 0.95f + load * 0.05f, std::memory_order_relaxed);
    lastCallbackNs_.store(t0, std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

void FxEngine::status(float* s, int n) {
    float tmp[kStCount] = {};
    // Never block the UI thread behind a stream (re)open: if busy, report what is lock-free.
    std::unique_lock<std::mutex> lock(lifecycle_, std::try_to_lock);
    const bool locked = lock.owns_lock();
    tmp[kStRunning] = running_.load() ? 1.0f : 0.0f;
    tmp[kStSampleRate] = sr_;
    tmp[kStSource] = (float)source_.load();
    tmp[kStMicRunning] = (locked && in_) ? 1.0f : 0.0f;
    if (locked && out_) {
        tmp[kStFramesPerBurst] = (float)out_->getFramesPerBurst();
        tmp[kStBufferFrames] = (float)out_->getBufferSizeInFrames();
        auto lat = out_->calculateLatencyMillis();
        tmp[kStOutputLatencyMs] = lat ? (float)lat.value() : -1.0f;
        tmp[kStAudioApi] = out_->getAudioApi() == oboe::AudioApi::AAudio ? 2.0f : 1.0f;
        tmp[kStExclusive] = out_->getSharingMode() == oboe::SharingMode::Exclusive ? 1.0f : 0.0f;
        auto x = out_->getXRunCount();
        tmp[kStXRuns] = x ? (float)x.value() : -1.0f;
    } else {
        tmp[kStOutputLatencyMs] = -1.0f;
    }
    tmp[kStCpuLoad] = cpuLoad_.load() * 100.0f;
    float inPk, outPk, minG;
    chain_.readMeters(inPk, outPk, minG);
    tmp[kStInPeak] = inPk;
    tmp[kStOutPeak] = outPk;
    tmp[kStLimiterGain] = minG;
    tmp[kStClipEvents] = (float)chain_.clipEvents();
    tmp[kStUnderruns] = (float)underruns_.load();
    tmp[kStSkips] = (float)skips_.load();
    tmp[kStNanResets] = (float)chain_.nanResets();
    tmp[kStActiveCount] = (float)chain_.activeCount();
    tmp[kStRingFillMs] = (float)ring_.available() / sr_ * 1000.0f;
    tmp[kStRestarts] = (float)restarts_.load();
    tmp[kStFramesPushedK] = (float)framesPushed_.load() / 1000.0f;
    tmp[kStRestarting] = restarting_.load() ? 1.0f : 0.0f;
    tmp[kStFailed] = failed_.load() ? 1.0f : 0.0f;
    tmp[kStPadsActive] = (float)pads_.activeCount();
    tmp[kStDeviceId] = (locked && out_) ? (float)out_->getDeviceId() : -1.0f;
    tmp[kStSharedMode] = (locked && out_ && out_->getSharingMode() == oboe::SharingMode::Shared) ? 1.0f : 0.0f;
    tmp[kStOutChannels] = (float)outChannels_.load();
    tmp[kStOutLayout] = (float)outLayout_.load();
    tmp[kStCueRequested] = dj_.global(DjEngine::kCueMode);
    // Internal delay of the processed copy: time between capture of a frame and the moment it is
    // handed to the output stream, plus the output buffer. (Bluetooth adds the same latency to
    // the original and to the copy, so it does not change the offset between them.)
    tmp[kStInternalDelayMs] = -1.0f;
    const int64_t capF = capTsFrame_.load(), capT = capTsNs_.load();
    const int64_t idx = lastBlockFirstIndex_.load(), cb = lastCallbackNs_.load();
    if (locked && source_.load() == (int)Source::External && capF >= 0 && capT > 0 && idx >= 0 && cb > 0 && out_) {
        const double capOfIdx = (double)capT + (double)(idx - capF) * 1e9 / sr_;
        const double bufMs = (double)out_->getBufferSizeInFrames() / sr_ * 1000.0;
        tmp[kStInternalDelayMs] = (float)(((double)cb - capOfIdx) / 1e6 + bufMs);
    }
    for (int i = 0; i < n && i < kStCount; ++i) s[i] = tmp[i];
}

}  // namespace fx
