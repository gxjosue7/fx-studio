#define MINIAUDIO_IMPLEMENTATION
#define MA_NO_ENCODING
#define MA_NO_GENERATION
#include "../third_party/miniaudio.h"

#include "FxEngine.h"

#include <chrono>
#include <cstdlib>
#include <cstring>
#include <xmmintrin.h>

namespace fx {

namespace {
constexpr int kMaxChunk = 512;
class ScopedFlushDenormals {  // FTZ/DAZ during the callback (same as the Android engine)
public:
    ScopedFlushDenormals() : saved_(_mm_getcsr()) { _mm_setcsr(saved_ | 0x8040u); }
    ~ScopedFlushDenormals() { _mm_setcsr(saved_); }
private:
    unsigned saved_;
};
int64_t nowNs() { return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
}

struct FxEngine::Device {
    ma_context context;
    bool contextOk = false;
    ma_device device;
    bool deviceOk = false;
    ma_device_info* playback = nullptr;
    ma_uint32 playbackCount = 0;
};

// Called by miniaudio from its own threads: only sets a flag (the watchdog does the work, never from inside this callback).
static std::atomic<bool>* gDeviceEvent = nullptr;
static void notifyCallback(const ma_device_notification* n) {
    if (!gDeviceEvent) return;
    if (n->type == ma_device_notification_type_stopped || n->type == ma_device_notification_type_interruption_began)
        gDeviceEvent->store(true);
}

FxEngine& FxEngine::instance() {
    static FxEngine* e = new FxEngine();  // never destroyed: the watchdog thread lives as long as the process
    return *e;
}

FxEngine::FxEngine() : dev_(new Device()) {
    l_.assign(kMaxChunk, 0.0f); r_.assign(kMaxChunk, 0.0f);
    smpL_.assign(kMaxChunk, 0.0f); smpR_.assign(kMaxChunk, 0.0f);
    cueL_.assign(kMaxChunk, 0.0f); cueR_.assign(kMaxChunk, 0.0f);
    // FXSTUDIO_NULL_AUDIO=1: silent "null" device with a real-time clock (automated tests on machines
    // without a sound card); otherwise the platform backends (WASAPI first on Windows).
    const char* nullAudio = std::getenv("FXSTUDIO_NULL_AUDIO");
    ma_backend onlyNull[1] = {ma_backend_null};
    const bool useNull = nullAudio && nullAudio[0] == '1';
    if (ma_context_init(useNull ? onlyNull : nullptr, useNull ? 1 : 0, nullptr, &dev_->context) == MA_SUCCESS) dev_->contextOk = true;
    gDeviceEvent = &deviceEvent_;
    watchdog_ = std::thread([this] { watchdogLoop(); });
}

static void dataCallback(ma_device* d, void* out, const void*, ma_uint32 frames) {
    static_cast<FxEngine*>(d->pUserData)->render(static_cast<float*>(out), (int)frames, (int)d->playback.channels);
}

void FxEngine::prepareForRate(float sr) {
    if (prepared_ && sr == sr_) return;
    sr_ = sr;
    chain_.prepare(sr_);
    pads_.prepare(sr_);
    drums_.prepare(sr_);
    dj_.prepare(sr_);
    remix_.prepare(sr_);
    test_.prepare(sr_);
    prepared_ = true;
}

std::string FxEngine::outputDevices() {
    std::lock_guard<std::mutex> lock(lifecycle_);
    std::string s;
    if (!dev_->contextOk) return s;
    ma_device_info* pb = nullptr;
    ma_uint32 n = 0;
    if (ma_context_get_devices(&dev_->context, &pb, &n, nullptr, nullptr) != MA_SUCCESS) return s;
    for (ma_uint32 i = 0; i < n; ++i) {
        ma_device_info info;
        int ch = 2;
        if (ma_context_get_device_info(&dev_->context, ma_device_type_playback, &pb[i].id, &info) == MA_SUCCESS)
            for (ma_uint32 f = 0; f < info.nativeDataFormatCount; ++f) ch = std::max(ch, (int)info.nativeDataFormats[f].channels);
        s += std::to_string(i + 1) + "|" + pb[i].name + "|" + std::to_string(ch) + "\n";
    }
    return s;
}

int FxEngine::openDevice(bool keepRate) {
    if (!dev_->contextOk) return -1;
    ma_device_config cfg = ma_device_config_init(ma_device_type_playback);
    cfg.playback.format = ma_format_f32;
    cfg.playback.channels = routeChannels_.load() >= 4 ? 4 : 2;
    // After a device change keep the engine's own rate (miniaudio converts to the new device): decks and effects stay prepared.
    cfg.sampleRate = (keepRate && prepared_) ? (ma_uint32)sr_ : (ma_uint32)requestedRate_;
    cfg.notificationCallback = notifyCallback;
    cfg.periodSizeInFrames = 256;  // ~5 ms at 48 kHz
    cfg.performanceProfile = ma_performance_profile_low_latency;
    cfg.dataCallback = dataCallback;
    cfg.pUserData = this;
    ma_device_id id;
    const int want = routeDevice_.load();
    if (want > 0) {
        ma_device_info* pb = nullptr;
        ma_uint32 n = 0;
        if (ma_context_get_devices(&dev_->context, &pb, &n, nullptr, nullptr) == MA_SUCCESS && want <= (int)n) {
            id = pb[want - 1].id;
            cfg.playback.pDeviceID = &id;
        }
    }
    ma_result r = ma_device_init(&dev_->context, &cfg, &dev_->device);
    if (r != MA_SUCCESS && (want > 0 || cfg.playback.channels > 2)) {  // fall back to the default stereo output
        cfg.playback.pDeviceID = nullptr;
        cfg.playback.channels = 2;
        r = ma_device_init(&dev_->context, &cfg, &dev_->device);
    }
    if (r != MA_SUCCESS) return (int)r;
    dev_->deviceOk = true;
    outChannels_.store((int)dev_->device.playback.channels);
    periodFrames_ = (int)dev_->device.playback.internalPeriodSizeInFrames;
    prepareForRate((float)dev_->device.sampleRate);
    if (ma_device_start(&dev_->device) != MA_SUCCESS) { closeDevice(); return -2; }
    deviceEvent_.store(false);
    callbacks_.store(0);
    running_.store(true);
    return 0;
}

void FxEngine::closeDevice() {
    running_.store(false);
    if (dev_->deviceOk) { ma_device_uninit(&dev_->device); dev_->deviceOk = false; }
}

int FxEngine::start(Source source, int sampleRate) {
    std::lock_guard<std::mutex> lock(lifecycle_);
    closeDevice();
    wantRunning_.store(false);
    if (source == Source::Mic || source == Source::External) return -3;  // phone-only sources
    requestedRate_ = sampleRate > 0 ? sampleRate : 0;  // 0 = the device's own rate (no resampling by Windows)
    source_.store((int)source);
    if (!prepared_) prepareForRate(requestedRate_ > 0 ? (float)requestedRate_ : 48000.0f);
    wantRunning_.store(true);
    return openDevice();
}

void FxEngine::stop() {
    std::lock_guard<std::mutex> lock(lifecycle_);
    wantRunning_.store(false);
    closeDevice();
}

bool FxEngine::debugStopDevice() {
    std::lock_guard<std::mutex> lock(lifecycle_);
    if (!dev_->deviceOk) return false;
    return ma_device_stop(&dev_->device) == MA_SUCCESS;
}

// Keeps the output alive. Every 300 ms: if the engine should be running but the device is stopped, reported stopped, gone, or
// no audio callback came for ~1 s, the output is reopened on the current default device (retrying while no device exists).
void FxEngine::watchdogLoop() {
    uint64_t last = 0;
    int still = 0;
    while (!watchdogQuit_.load()) {
        std::this_thread::sleep_for(std::chrono::milliseconds(300));
        if (!wantRunning_.load()) { still = 0; continue; }
        std::unique_lock<std::mutex> lock(lifecycle_, std::try_to_lock);
        if (!lock.owns_lock() || !wantRunning_.load()) continue;  // start()/stop()/route change in progress
        bool bad = false;
        if (!dev_->deviceOk) bad = true;  // a reopen failed earlier (no device): keep trying
        else {
            const ma_device_state st = ma_device_get_state(&dev_->device);
            const uint64_t cb = callbacks_.load();
            still = (cb == last) ? still + 1 : 0;
            last = cb;
            if (st == ma_device_state_stopped || deviceEvent_.load() || still >= 4) bad = true;
        }
        if (!bad) continue;
        closeDevice();
        const int r = openDevice(true);
        if (r == 0) restarts_.fetch_add(1);
        still = 0; last = 0;
    }
}

void FxEngine::setOutputRoute(int deviceId, int channels) {
    const int ch = channels >= 4 ? 4 : 2, dev = deviceId > 0 ? deviceId : 0;
    if (routeDevice_.exchange(dev) == dev && routeChannels_.exchange(ch) == ch) return;
    routeChannels_.store(ch);
    std::lock_guard<std::mutex> lock(lifecycle_);
    if (dev_->deviceOk) { closeDevice(); openDevice(); }
}

void FxEngine::render(float* out, int numFrames, int ch) {
    ScopedFlushDenormals ftz;
    callbacks_.fetch_add(1, std::memory_order_relaxed);
    const int64_t t0 = nowNs();
    const Source src = (Source)source_.load(std::memory_order_relaxed);
    float peak = 0.0f;
    int off = 0;
    while (off < numFrames) {
        const int n = std::min(kMaxChunk, numFrames - off);
        float* l = l_.data();
        float* r = r_.data();
        std::fill(l, l + n, 0.0f);
        std::fill(r, r + n, 0.0f);
        bool cue = false;
        if (src == Source::Dj || src == Source::Studio) {
            double cb = 0.0, cbpf = 0.0;
            bool cv = false, withDrums = true;
            if (src == Source::Dj) {
                cue = dj_.global(DjEngine::kCueMode) > 0.5f;
                if (cue) { std::fill(cueL_.begin(), cueL_.begin() + n, 0.0f); std::fill(cueR_.begin(), cueR_.begin() + n, 0.0f); }
                dj_.renderAdd(l, r, n, cue ? cueL_.data() : nullptr, cue ? cueR_.data() : nullptr);
                cv = dj_.beatClock(cb, cbpf);
            } else {
                remix_.renderAdd(l, r, n);
                cv = remix_.beatClock(cb, cbpf);
                withDrums = studioDrums_.load(std::memory_order_relaxed);
            }
            if (withDrums) {  // sampler / drum machine on the beat clock (same DrumEngine as the phone)
                float* sl = smpL_.data();
                float* sr = smpR_.data();
                std::fill(sl, sl + n, 0.0f);
                std::fill(sr, sr + n, 0.0f);
                drums_.setBypass(false);
                drums_.setExternalClock(cv, cb, cbpf);
                drums_.renderAdd(sl, sr, n);
                const float g1 = samplerGain_.load(std::memory_order_relaxed), g0 = samplerGainCur_;
                for (int i = 0; i < n; ++i) { const float g = g0 + (g1 - g0) * (float)(i + 1) / (float)n; l[i] += sl[i] * g; r[i] += sr[i] * g; }
                samplerGainCur_ = g1;
            }
        } else if (src == Source::Pads) {
            const bool bypass = chain_.getGlobal(GlobalParam::Bypass) > 0.5f;
            pads_.render(l, r, n, bypass, chain_.getGlobal(GlobalParam::GlobalIntensity));
            drums_.setBypass(bypass);
            drums_.setExternalClock(false, 0.0, 0.0);
            drums_.renderAdd(l, r, n);
        } else if (src == Source::Test) {
            test_.render(l, r, n);
        }
        chain_.processMaster(l, r, n);
        if (src == Source::Dj || src == Source::Studio) rec_.push(l, r, n);
        for (int i = 0; i < n; ++i) peak = std::max(peak, std::max(std::fabs(l[i]), std::fabs(r[i])));
        const int cueMode = src == Source::Dj ? (int)(dj_.global(DjEngine::kCueMode) + 0.5f) : kOutStereo;
        outLayout_.store(writeLayout(out + (size_t)off * (size_t)ch, ch, n, l, r, cue ? cueL_.data() : nullptr, cue ? cueR_.data() : nullptr, cueMode),
                         std::memory_order_relaxed);
        off += n;
    }
    const float load = (float)((double)(nowNs() - t0) / ((double)numFrames / sr_ * 1e9));
    cpuLoad_.store(cpuLoad_.load(std::memory_order_relaxed) * 0.95f + load * 0.05f, std::memory_order_relaxed);
    outPeak_.store(std::max(peak, outPeak_.load(std::memory_order_relaxed) * 0.9f), std::memory_order_relaxed);
}

void FxEngine::status(float* s, int n) {
    float t[kStCount] = {};
    t[kStRunning] = running_.load() ? 1.0f : 0.0f;
    t[kStSampleRate] = sr_;
    t[kStFramesPerBurst] = (float)periodFrames_;
    t[kStBufferFrames] = (float)(periodFrames_ * 2);
    t[kStOutputLatencyMs] = running_.load() ? (float)(periodFrames_ * 2) * 1000.0f / sr_ : -1.0f;
    t[kStCpuLoad] = cpuLoad_.load() * 100.0f;
    t[kStOutPeak] = outPeak_.load();
    t[kStLimiterGain] = 1.0f;
    t[kStAudioApi] = 3.0f;  // 3 = WASAPI / desktop
    t[kStSource] = (float)source_.load();
    t[kStDeviceId] = (float)routeDevice_.load();
    t[kStSharedMode] = 1.0f;
    t[kStOutChannels] = (float)outChannels_.load();
    t[kStOutLayout] = (float)outLayout_.load();
    t[kStCueRequested] = dj_.global(DjEngine::kCueMode);
    for (int i = 0; i < n && i < kStCount; ++i) s[i] = t[i];
}

}  // namespace fx
