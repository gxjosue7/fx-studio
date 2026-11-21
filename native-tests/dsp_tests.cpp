// FX Studio — host-side DSP test suite (runs on Linux/macOS without Android).
// Build: see native-tests/CMakeLists.txt or scripts in docs/TESTING.md.
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <set>
#include <string>
#include <thread>
#include <vector>

#include "../app/src/main/cpp/dsp/Analysis.h"
#include "../app/src/main/cpp/dsp/DspCore.h"
#include "../app/src/main/cpp/dsp/Effect.h"
#include "../app/src/main/cpp/dsp/FxChain.h"
#include "../app/src/main/cpp/dsp/SpscRing.h"
#include "../app/src/main/cpp/dsp/TestSignal.h"

using namespace fx;

static int gChecks = 0, gFails = 0;
#define CHECK(cond, ...)                                                          \
    do {                                                                          \
        ++gChecks;                                                                \
        if (!(cond)) {                                                            \
            ++gFails;                                                             \
            std::printf("  FAIL %s:%d: %s | ", __FILE__, __LINE__, #cond);        \
            std::printf(__VA_ARGS__);                                             \
            std::printf("\n");                                                    \
        }                                                                         \
    } while (0)

// ------------------------------------------------------------------------------- helpers
struct Stereo {
    std::vector<float> l, r;
    explicit Stereo(size_t n = 0) : l(n, 0.0f), r(n, 0.0f) {}
    size_t size() const { return l.size(); }
};

static Stereo grooveInput(float sr, float seconds) {
    TestSignal ts;
    ts.prepare(sr);
    Stereo s((size_t)(sr * seconds));
    ts.render(s.l.data(), s.r.data(), (int)s.size());
    return s;
}
static Stereo sineInput(float sr, float seconds, float hz, float amp = 0.5f) {
    Stereo s((size_t)(sr * seconds));
    for (size_t i = 0; i < s.size(); ++i) s.l[i] = s.r[i] = amp * std::sin(kTwoPi * hz * (float)i / sr);
    return s;
}
static void runEffect(Effect& fx, Stereo& s, int block = 256) {
    for (size_t off = 0; off < s.size(); off += (size_t)block) {
        const int n = (int)std::min((size_t)block, s.size() - off);
        fx.processBlock(s.l.data() + off, s.r.data() + off, n);
    }
}
static std::unique_ptr<Effect> makeFx(int idx, float sr) {
    const auto& info = effectRegistry()[(size_t)idx];
    auto fx = info.create();
    fx->prepare(sr, 256);
    for (size_t k = 0; k < info.params.size(); ++k) fx->setParam((int)k, info.params[k].def);
    fx->resetAll();
    fx->onActivate();
    return fx;
}
static int paramIndex(int fxIdx, const char* id) {
    const auto& ps = effectRegistry()[(size_t)fxIdx].params;
    for (size_t k = 0; k < ps.size(); ++k) if (std::strcmp(ps[k].id, id) == 0) return (int)k;
    std::printf("  missing param %s\n", id);
    std::abort();
}
static double rmsDb(const float* x, size_t n) {
    double a = 0;
    for (size_t i = 0; i < n; ++i) a += (double)x[i] * x[i];
    return 10.0 * std::log10(a / std::max<size_t>(1, n) + 1e-30);
}
static bool allFinite(const Stereo& s, float bound, float* peakOut = nullptr) {
    float pk = 0;
    for (size_t i = 0; i < s.size(); ++i) {
        if (!std::isfinite(s.l[i]) || !std::isfinite(s.r[i])) return false;
        pk = std::max(pk, std::max(std::fabs(s.l[i]), std::fabs(s.r[i])));
    }
    if (peakOut) *peakOut = pk;
    return pk <= bound;
}
// Dominant frequency via FFT (Hann window).
static float dominantHz(const float* x, size_t n, float sr, float minHz = 20.0f) {
    int N = 1;
    while ((size_t)N * 2 <= n && N < 65536) N <<= 1;
    std::vector<float> re((size_t)N), im((size_t)N, 0.0f);
    const size_t start = n - (size_t)N;
    for (int i = 0; i < N; ++i) re[(size_t)i] = x[start + (size_t)i] * (0.5f - 0.5f * std::cos(kTwoPi * (float)i / (float)N));
    Fft f;
    f.prepare(N);
    f.transform(re.data(), im.data(), false);
    int best = 1;
    float bv = 0;
    for (int k = std::max(1, (int)(minHz * N / sr)); k < N / 2; ++k) {
        const float m = re[(size_t)k] * re[(size_t)k] + im[(size_t)k] * im[(size_t)k];
        if (m > bv) { bv = m; best = k; }
    }
    return (float)best * sr / (float)N;
}
static float magnitudeDbAt(const float* x, size_t n, float sr, float hz) {
    int N = 1;
    while ((size_t)N * 2 <= n && N < 65536) N <<= 1;
    std::vector<float> re((size_t)N), im((size_t)N, 0.0f);
    const size_t start = n - (size_t)N;
    for (int i = 0; i < N; ++i) re[(size_t)i] = x[start + (size_t)i] * (0.5f - 0.5f * std::cos(kTwoPi * (float)i / (float)N));
    Fft f;
    f.prepare(N);
    f.transform(re.data(), im.data(), false);
    const int k0 = (int)std::lround(hz * N / sr);
    float m = 0;
    for (int k = std::max(1, k0 - 2); k <= std::min(N / 2 - 1, k0 + 2); ++k)
        m = std::max(m, re[(size_t)k] * re[(size_t)k] + im[(size_t)k] * im[(size_t)k]);
    return 10.0f * std::log10(m + 1e-30f);
}

static bool isGenerative(const char* id) {
    return !std::strcmp(id, "vinyl") || !std::strcmp(id, "lofi") || !std::strcmp(id, "tape_saturation");
}

// ------------------------------------------------------------------------------- tests
static void testCatalog(const char* dumpPath) {
    const auto& reg = effectRegistry();
    CHECK(reg.size() == 60, "expected 60 effects, got %zu", reg.size());
    std::set<std::string> ids;
    int perCat[6] = {};
    for (const auto& e : reg) {
        CHECK(ids.insert(e.id).second, "duplicate id %s", e.id);
        CHECK(!e.params.empty() && (int)e.params.size() <= Effect::kMaxParams, "%s params=%zu", e.id, e.params.size());
        perCat[(int)e.category]++;
        std::set<std::string> pids;
        for (const auto& p : e.params) {
            CHECK(pids.insert(p.id).second, "%s duplicate param %s", e.id, p.id);
            CHECK(p.min < p.max, "%s.%s min>=max", e.id, p.id);
            CHECK(p.def >= p.min && p.def <= p.max, "%s.%s default out of range", e.id, p.id);
            if (p.scale == Scale::Log) CHECK(p.min > 0, "%s.%s log scale needs min>0", e.id, p.id);
        }
    }
    for (int c = 0; c < 6; ++c) CHECK(perCat[c] == 10, "category %d has %d effects", c, perCat[c]);
    const std::string json = catalogJson();
    CHECK(json.size() > 5000 && json.front() == '{' && json.back() == '}', "catalog json malformed");
    if (dumpPath) {
        std::ofstream f(dumpPath, std::ios::binary);
        f << json;
        std::printf("  catalog written to %s (%zu bytes)\n", dumpPath, json.size());
    }
}

static void testEveryEffectAllRates() {
    const float rates[] = {22050.0f, 44100.0f, 48000.0f, 96000.0f};
    const auto& reg = effectRegistry();
    for (float sr : rates) {
        const Stereo in = grooveInput(sr, 3.0f);
        for (size_t e = 0; e < reg.size(); ++e) {
            auto fx = makeFx((int)e, sr);
            Stereo s = in;
            runEffect(*fx, s);
            float pk = 0;
            CHECK(allFinite(s, 8.0f, &pk), "%s @%.0f: non-finite or peak %.2f", reg[e].id, sr, pk);
            // "Real processing": the output must differ measurably from the input.
            std::vector<float> d(s.size());
            for (size_t i = 0; i < s.size(); ++i) d[i] = s.l[i] - in.l[i] + s.r[i] - in.r[i];
            const double diff = rmsDb(d.data(), d.size()) - rmsDb(in.l.data(), in.size());
            CHECK(diff > -30.0, "%s @%.0f: output too similar to input (%.1f dB)", reg[e].id, sr, diff);
        }
    }
}

static void testExtremeAndAutomation() {
    const float sr = 48000.0f;
    const auto& reg = effectRegistry();
    const Stereo in = grooveInput(sr, 6.0f);
    for (size_t e = 0; e < reg.size(); ++e) {
        const auto& info = reg[e];
        for (int mode = 0; mode < 3; ++mode) {
            auto fx = makeFx((int)e, sr);
            for (size_t k = 0; k < info.params.size(); ++k)
                fx->setParam((int)k, mode == 0 ? info.params[k].min : info.params[k].max);
            Stereo s = in;
            Random rng(1234u + (uint32_t)e);
            for (size_t off = 0; off < s.size(); off += 256) {
                if (mode == 2 && (off / 256) % 4 == 0) {  // random automation every ~21 ms
                    for (size_t k = 0; k < info.params.size(); ++k) {
                        const auto& p = info.params[k];
                        fx->setParam((int)k, p.min + (p.max - p.min) * rng.unipolar());
                    }
                }
                const int n = (int)std::min<size_t>(256, s.size() - off);
                fx->processBlock(s.l.data() + off, s.r.data() + off, n);
            }
            float pk = 0;
            CHECK(allFinite(s, 64.0f, &pk), "%s mode %d: unstable (peak %.2f)", info.id, mode, pk);
        }
    }
}

static void testTailsDecay() {
    const float sr = 48000.0f;
    const auto& reg = effectRegistry();
    for (size_t e = 0; e < reg.size(); ++e) {
        if (isGenerative(reg[e].id)) continue;
        auto fx = makeFx((int)e, sr);
        Stereo s = grooveInput(sr, 1.0f);
        runEffect(*fx, s);
        // Then 25 s of silence: output must decay (never grow) and stay finite.
        double firstSec = 0, lastSec = 0;
        Stereo z((size_t)sr);
        for (int sec = 0; sec < 25; ++sec) {
            std::fill(z.l.begin(), z.l.end(), 0.0f);
            std::fill(z.r.begin(), z.r.end(), 0.0f);
            runEffect(*fx, z);
            const double db = rmsDb(z.l.data(), z.size());
            if (sec == 1) firstSec = db;
            if (sec == 24) lastSec = db;
            CHECK(allFinite(z, 8.0f), "%s silence sec %d non-finite", reg[e].id, sec);
        }
        CHECK(lastSec <= firstSec + 0.5 || lastSec < -100.0, "%s tail grows: %.1f -> %.1f dB", reg[e].id, firstSec, lastSec);
    }
}

static void testNanRecovery() {
    const float sr = 48000.0f;
    const auto& reg = effectRegistry();
    for (size_t e = 0; e < reg.size(); ++e) {
        auto fx = makeFx((int)e, sr);
        Stereo bad(512);
        for (size_t i = 0; i < bad.size(); ++i) { bad.l[i] = NAN; bad.r[i] = INFINITY; }
        runEffect(*fx, bad);
        fx->resetAll();
        Stereo s = grooveInput(sr, 1.0f);
        runEffect(*fx, s);
        CHECK(allFinite(s, 8.0f), "%s did not recover after reset", reg[e].id);
    }
    // Chain level: NaN/Inf input must never reach the output.
    FxChain chain;
    chain.prepare(sr);
    for (int sl = 0; sl < chain.slotCount(); sl += 7) chain.setEnabled(sl, true);
    Stereo s = grooveInput(sr, 2.0f);
    for (size_t i = 0; i < s.size(); i += 97) { s.l[i] = NAN; s.r[i] = -INFINITY; }
    chain.process(s.l.data(), s.r.data(), (int)s.size());
    CHECK(allFinite(s, 1.0f), "chain output not sanitised");
}

static void setP(Effect& fx, int idx, const char* id, float v) { fx.setParam(paramIndex(idx, id), v); }

static void testDspCorrectness() {
    const float sr = 48000.0f;
    // Echo: impulse response peak at the configured delay time.
    {
        const int idx = findEffect("echo");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "mix", 0.5f);
        setP(*fx, idx, "feedback", 0.0f);
        setP(*fx, idx, "width", 0.0f);
        setP(*fx, idx, "time", 375.0f);
        fx->resetAll();
        Stereo s((size_t)sr);
        s.l[0] = s.r[0] = 1.0f;
        runEffect(*fx, s);
        size_t best = 1;
        for (size_t i = 100; i < s.size(); ++i) if (std::fabs(s.l[i]) > std::fabs(s.l[best])) best = i;
        const float ms = (float)best / sr * 1000.0f;
        CHECK(std::fabs(ms - 375.0f) < 1.5f, "echo peak at %.2f ms (expected 375)", ms);
    }
    // Low pass 500 Hz (24 dB): 8 kHz strongly attenuated, 100 Hz preserved.
    {
        const int idx = findEffect("low_pass");
        for (float hz : {100.0f, 8000.0f}) {
            auto fx = makeFx(idx, sr);
            setP(*fx, idx, "cutoff", 500.0f);
            setP(*fx, idx, "resonance", 0.707f);
            fx->resetAll();
            Stereo s = sineInput(sr, 1.0f, hz);
            const double inDb = rmsDb(s.l.data(), s.size());
            runEffect(*fx, s);
            const double outDb = rmsDb(s.l.data() + 4800, s.size() - 4800);
            if (hz < 1000) CHECK(std::fabs(outDb - inDb) < 1.0, "LP passband changed %.2f dB", outDb - inDb);
            else CHECK(outDb - inDb < -60.0, "LP stopband only %.1f dB", outDb - inDb);
        }
    }
    // High pass 2 kHz: 100 Hz attenuated.
    {
        const int idx = findEffect("high_pass");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "cutoff", 2000.0f);
        setP(*fx, idx, "resonance", 0.707f);
        fx->resetAll();
        Stereo s = sineInput(sr, 1.0f, 100.0f);
        const double inDb = rmsDb(s.l.data(), s.size());
        runEffect(*fx, s);
        CHECK(rmsDb(s.l.data() + 4800, s.size() - 4800) - inDb < -60.0, "HP stopband weak");
    }
    // Pitch shifter +12 st: 440 Hz -> 880 Hz.
    {
        const int idx = findEffect("pitch_shifter");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "semitones", 12.0f);
        setP(*fx, idx, "mix", 1.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 2.0f, 440.0f);
        runEffect(*fx, s);
        const float f = dominantHz(s.l.data(), s.size(), sr);
        CHECK(std::fabs(f - 880.0f) < 12.0f, "pitch +12 gave %.1f Hz", f);
    }
    // Octaver: 440 Hz input produces strong 220 Hz.
    {
        const int idx = findEffect("octaver");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "dry", 0.0f);
        setP(*fx, idx, "up", 0.0f);
        setP(*fx, idx, "down1", 1.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 2.0f, 440.0f);
        runEffect(*fx, s);
        const float f = dominantHz(s.l.data(), s.size(), sr);
        CHECK(std::fabs(f - 220.0f) < 8.0f, "octave down gave %.1f Hz", f);
    }
    // Frequency shifter +200 Hz: 1000 -> 1200, image at 800 strongly suppressed.
    {
        const int idx = findEffect("freq_shifter");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "shift", 200.0f);
        setP(*fx, idx, "mix", 1.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 2.0f, 1000.0f);
        runEffect(*fx, s);
        const float up = magnitudeDbAt(s.l.data(), s.size(), sr, 1200.0f);
        const float img = magnitudeDbAt(s.l.data(), s.size(), sr, 800.0f);
        CHECK(up - img > 25.0f, "freq shifter sideband rejection %.1f dB (up %.1f img %.1f)", up - img, up, img);
        const float f = dominantHz(s.l.data(), s.size(), sr);
        CHECK(std::fabs(f - 1200.0f) < 6.0f, "freq shift gave %.1f Hz", f);
    }
    // Ring modulator 300 Hz on 1 kHz: sidebands at 700/1300, carrier-input removed.
    {
        const int idx = findEffect("ring_mod");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "freq", 300.0f);
        setP(*fx, idx, "mix", 1.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 2.0f, 1000.0f);
        runEffect(*fx, s);
        const float sb = magnitudeDbAt(s.l.data(), s.size(), sr, 1300.0f);
        const float orig = magnitudeDbAt(s.l.data(), s.size(), sr, 1000.0f);
        CHECK(sb - orig > 30.0f, "ring mod: sideband %.1f vs original %.1f", sb, orig);
    }
    // Tremolo depth 100 %: deep amplitude modulation.
    {
        const int idx = findEffect("tremolo");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "depth", 1.0f);
        setP(*fx, idx, "rate", 4.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 2.0f, 1000.0f);
        runEffect(*fx, s);
        double mx = -200, mn = 200;
        for (size_t w = 9600; w + 480 < s.size(); w += 480) {
            const double d = rmsDb(s.l.data() + w, 480);
            mx = std::max(mx, d);
            mn = std::min(mn, d);
        }
        CHECK(mx - mn > 20.0, "tremolo modulation only %.1f dB", mx - mn);
    }
    // Bitcrusher 3 bits: at most 2^3+1 distinct levels.
    {
        const int idx = findEffect("bitcrusher");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "bits", 3.0f);
        setP(*fx, idx, "mix", 1.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 0.5f, 220.0f, 0.9f);
        runEffect(*fx, s);
        std::set<int> levels;
        for (size_t i = 2400; i < s.size(); ++i) levels.insert((int)std::lround(s.l[i] * 1000.0f));
        CHECK(levels.size() <= 9, "bitcrusher produced %zu levels", levels.size());
    }
    // Hall reverb: longer decay keeps more energy 1.5 s after an impulse.
    {
        const int idx = findEffect("hall_reverb");
        double e[2];
        const float decays[2] = {1.0f, 6.0f};
        for (int k = 0; k < 2; ++k) {
            auto fx = makeFx(idx, sr);
            setP(*fx, idx, "decay", decays[k]);
            setP(*fx, idx, "mix", 0.5f);
            fx->resetAll();
            Stereo s((size_t)(sr * 2.0f));
            s.l[0] = s.r[0] = 1.0f;
            runEffect(*fx, s);
            e[k] = rmsDb(s.l.data() + (size_t)(1.5f * sr), (size_t)(0.2f * sr));
        }
        CHECK(e[1] - e[0] > 20.0, "reverb decay param ineffective: %.1f vs %.1f dB", e[0], e[1]);
    }
    // Robot voice: output periodicity equals the robot pitch (autocorrelation peak).
    {
        const int idx = findEffect("robot");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "pitch", 120.0f);
        setP(*fx, idx, "mix", 1.0f);
        fx->resetAll();
        Stereo s = grooveInput(sr, 3.0f);
        runEffect(*fx, s);
        const size_t start = (size_t)(1.5f * sr), len = 9600;
        int bestLag = 0;
        double bestV = -1e30;
        for (int lag = 150; lag < 800; ++lag) {
            double acc = 0;
            for (size_t i = 0; i < len; ++i) acc += (double)s.l[start + i] * s.l[start + i + (size_t)lag];
            if (acc > bestV) { bestV = acc; bestLag = lag; }
        }
        const float hz = sr / (float)bestLag;
        CHECK(std::fabs(hz - 120.0f) < 4.0f || std::fabs(hz - 60.0f) < 2.0f, "robot periodicity %.1f Hz", hz);
    }
    // DJ filter centred: transparent at 1 kHz.
    {
        const int idx = findEffect("dj_filter");
        auto fx = makeFx(idx, sr);
        setP(*fx, idx, "filter", 0.0f);
        fx->resetAll();
        Stereo s = sineInput(sr, 1.0f, 1000.0f);
        const double inDb = rmsDb(s.l.data(), s.size());
        runEffect(*fx, s);
        CHECK(std::fabs(rmsDb(s.l.data() + 4800, s.size() - 4800) - inDb) < 0.5, "DJ filter not transparent at centre");
    }
    // Freeze: after activation, output keeps sounding even when the input goes silent.
    {
        const int idx = findEffect("freeze");
        auto fx = makeFx(idx, sr);
        Stereo pre = grooveInput(sr, 1.5f);
        fx->idle(pre.l.data(), pre.r.data(), (int)pre.size());
        fx->onActivate();
        Stereo z((size_t)(sr * 2.0f));
        runEffect(*fx, z);
        CHECK(rmsDb(z.l.data() + (size_t)sr, (size_t)sr) > -40.0, "freeze not sustaining");
    }
}

static void testChain() {
    const float sr = 48000.0f;
    // 1) All 60 effects simultaneously: stable and limited.
    {
        FxChain c;
        c.prepare(sr);
        for (int s = 0; s < c.slotCount(); ++s) c.setEnabled(s, true);
        Stereo s = grooveInput(sr, 20.0f);
        c.process(s.l.data(), s.r.data(), (int)s.size());
        float pk = 0;
        CHECK(allFinite(s, 1.0f, &pk), "all-60 chain unstable");
        CHECK(c.nanResets() == 0, "all-60 chain needed %u NaN resets", c.nanResets());
        CHECK(c.activeCount() == 60, "active count %d", c.activeCount());
    }
    // 2) Master bypass: output equals input after the crossfade.
    {
        FxChain c;
        c.prepare(sr);
        for (const char* id : {"echo", "flanger", "distortion", "hall_reverb"}) c.setEnabled(findEffect(id), true);
        Stereo s = grooveInput(sr, 2.0f);
        c.process(s.l.data(), s.r.data(), 48000);
        c.setGlobal(GlobalParam::Bypass, 1.0f);
        Stereo in = grooveInput(sr, 3.0f);
        Stereo out = in;
        c.process(out.l.data(), out.r.data(), (int)out.size());
        float maxErr = 0;
        // Skip 1.5 s: bypass crossfade (25 ms) + limiter release from any earlier reduction.
        for (size_t i = 72000; i < out.size(); ++i) maxErr = std::max(maxErr, std::fabs(out.l[i] - std::clamp(in.l[i], -1.0f, 1.0f)));
        CHECK(maxErr < 1e-5f, "bypass not transparent: %g", maxErr);
    }
    // 3) All off: transparent again once releases finish (tails included).
    {
        FxChain c;
        c.prepare(sr);
        for (const char* id : {"echo", "low_pass", "chorus"}) c.setEnabled(findEffect(id), true);
        Stereo s = grooveInput(sr, 1.0f);
        c.process(s.l.data(), s.r.data(), (int)s.size());
        c.allOff();
        Stereo z((size_t)(sr * 16));
        c.process(z.l.data(), z.r.data(), (int)z.size());
        CHECK(c.activeCount() == 0, "effects still active after all-off: %d", c.activeCount());
        Stereo in = grooveInput(sr, 1.0f), out = in;
        c.process(out.l.data(), out.r.data(), (int)out.size());
        float maxErr = 0;
        for (size_t i = 0; i < out.size(); ++i) maxErr = std::max(maxErr, std::fabs(out.l[i] - in.l[i]));
        CHECK(maxErr < 1e-5f, "all-off not transparent: %g", maxErr);
    }
    // 4) Rapid toggling must not create clicks: output slope bounded relative to input slope.
    {
        FxChain c;
        c.prepare(sr);
        Stereo in = sineInput(sr, 10.0f, 220.0f, 0.4f), out = in;
        const int slots[] = {findEffect("tremolo"), findEffect("low_pass"), findEffect("distortion"), findEffect("pitch_shifter")};
        bool on = false;
        for (size_t off = 0; off < out.size(); off += 336) {  // toggles every 7 ms
            on = !on;
            for (int sl : slots) c.setEnabled(sl, on);
            const int n = (int)std::min<size_t>(336, out.size() - off);
            c.process(out.l.data() + off, out.r.data() + off, n);
        }
        float maxInSlope = 0, maxOutSlope = 0;
        for (size_t i = 1; i < out.size(); ++i) {
            maxInSlope = std::max(maxInSlope, std::fabs(in.l[i] - in.l[i - 1]));
            maxOutSlope = std::max(maxOutSlope, std::fabs(out.l[i] - out.l[i - 1]));
        }
        CHECK(allFinite(out, 1.0f), "toggle storm unstable");
        CHECK(maxOutSlope < 8.0f * maxInSlope, "click detected: slope %.4f vs input %.4f", maxOutSlope, maxInSlope);
    }
    // 5) Parameter automation while playing (all effects of one category each round).
    {
        FxChain c;
        c.prepare(sr);
        Random rng(77u);
        for (int s = 0; s < c.slotCount(); s += 6) c.setEnabled(s, true);
        Stereo s = grooveInput(sr, 30.0f);
        for (size_t off = 0; off < s.size(); off += 256) {
            const int sl = (int)(rng.nextU32() % (uint32_t)c.slotCount());
            const auto& ps = effectRegistry()[(size_t)sl].params;
            const int k = (int)(rng.nextU32() % (uint32_t)ps.size());
            c.setParam(sl, k, ps[(size_t)k].min + (ps[(size_t)k].max - ps[(size_t)k].min) * rng.unipolar());
            const int n = (int)std::min<size_t>(256, s.size() - off);
            c.process(s.l.data() + off, s.r.data() + off, n);
        }
        CHECK(allFinite(s, 1.0f), "automation run unstable");
    }
    // 6) Tail spill-over: echo keeps ringing after being switched off.
    {
        FxChain c;
        c.prepare(sr);
        const int echo = findEffect("echo");
        c.setParam(echo, paramIndex(echo, "mix"), 0.5f);
        c.setEnabled(echo, true);
        Stereo s((size_t)sr);
        for (size_t i = 0; i < 480; ++i) s.l[i] = s.r[i] = 0.5f * std::sin(kTwoPi * 1000.0f * (float)i / sr);
        c.process(s.l.data(), s.r.data(), 4800);  // 100 ms
        c.setEnabled(echo, false);
        c.process(s.l.data() + 4800, s.r.data() + 4800, (int)s.size() - 4800);
        const double echoDb = rmsDb(s.l.data() + (size_t)(0.375f * sr), 480);
        CHECK(echoDb > -20.0, "echo tail cut (%.1f dB)", echoDb);
    }
    // 7) Parallel mode: only the added signal is output (the original app plays the dry part).
    {
        FxChain c;
        c.prepare(sr);
        const int echo = findEffect("echo");
        c.setParam(echo, paramIndex(echo, "mix"), 0.5f);
        c.setEnabled(echo, true);
        c.setGlobal(GlobalParam::ParallelMode, 1.0f);
        Stereo warm((size_t)sr);
        c.process(warm.l.data(), warm.r.data(), (int)warm.size());
        Stereo s((size_t)sr);
        for (size_t i = 0; i < 480; ++i) s.l[i] = s.r[i] = 0.5f * std::sin(kTwoPi * 1000.0f * (float)i / sr);
        c.process(s.l.data(), s.r.data(), (int)s.size());
        const double direct = rmsDb(s.l.data(), 480);
        const double echoed = rmsDb(s.l.data() + (size_t)(0.375f * sr), 480);
        CHECK(direct < -80.0, "parallel mode leaks dry signal (%.1f dB)", direct);
        CHECK(echoed > -20.0, "parallel mode lost the echo (%.1f dB)", echoed);
    }
    // 8) Chain order is respected: distortion->lowpass differs from lowpass->distortion.
    {
        const int d = findEffect("distortion"), lp = findEffect("low_pass");
        Stereo a = sineInput(sr, 1.0f, 300.0f), b = a;
        FxChain c1, c2;
        c1.prepare(sr);
        c2.prepare(sr);
        for (FxChain* c : {&c1, &c2}) { c->setEnabled(d, true); c->setEnabled(lp, true); }
        int o1[] = {d, lp}, o2[] = {lp, d};
        c1.setOrder(o1, 2);
        c2.setOrder(o2, 2);
        c1.process(a.l.data(), a.r.data(), (int)a.size());
        c2.process(b.l.data(), b.r.data(), (int)b.size());
        const float h1 = magnitudeDbAt(a.l.data(), a.size(), sr, 3300.0f), h2 = magnitudeDbAt(b.l.data(), b.size(), sr, 3300.0f);
        CHECK(h2 - h1 > 20.0f, "order has no effect: %.1f vs %.1f dB", h1, h2);
    }
    // 9) Hold-style re-trigger during release does not reset or click.
    {
        FxChain c;
        c.prepare(sr);
        const int ps = findEffect("stutter");
        Stereo s = grooveInput(sr, 4.0f);
        for (size_t off = 0; off < s.size(); off += 2400) {
            c.setEnabled(ps, ((off / 2400) % 3) != 0);
            c.process(s.l.data() + off, s.r.data() + off, (int)std::min<size_t>(2400, s.size() - off));
        }
        CHECK(allFinite(s, 1.0f), "re-trigger unstable");
    }
}

static void testLongRun() {
    const float sr = 48000.0f;
    FxChain c;
    c.prepare(sr);
    for (const char* id : {"tape_delay", "hall_reverb", "phaser", "auto_filter", "saturation", "stereo_chorus", "shimmer_reverb", "glitch"})
        c.setEnabled(findEffect(id), true);
    TestSignal ts;
    ts.prepare(sr);
    std::vector<float> l(480), r(480);
    const int blocks = (int)(600.0f * sr / 480.0f);  // 10 minutes of audio
    const auto t0 = std::chrono::steady_clock::now();
    bool ok = true;
    for (int b = 0; b < blocks; ++b) {
        ts.render(l.data(), r.data(), 480);
        c.process(l.data(), r.data(), 480);
        if (!std::isfinite(l[0]) || std::fabs(l[0]) > 1.0f) ok = false;
    }
    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    CHECK(ok, "10-minute run produced invalid samples");
    CHECK(c.nanResets() == 0, "10-minute run: %u NaN resets", c.nanResets());
    std::printf("  10 min of audio through 8 effects processed in %.2f s (%.1fx real time on this host)\n", secs, 600.0 / secs);
}

static void testAnalysis() {
    const float sr = 48000.0f;
    Random rng(5u);
    const size_t n = (size_t)(4.0f * sr);
    std::vector<float> ref(n), mic(n, 0.0f);
    for (auto& v : ref) v = rng.bipolar() * 0.3f;
    const size_t d1 = (size_t)(0.120f * sr), d2 = (size_t)(0.230f * sr);
    for (size_t i = 0; i < n; ++i) {
        float v = 0.02f * rng.bipolar();
        if (i >= d1) v += 0.8f * ref[i - d1];
        if (i >= d2) v += 0.5f * ref[i - d2];
        mic[i] = v;
    }
    CorrPeak pk[3];
    const int found = gccPhat(ref.data(), (int)n, mic.data(), (int)n, sr, 600.0f, 15.0f, pk, 3);
    CHECK(found >= 2, "gcc found %d peaks", found);
    float a = std::min(pk[0].lagMs, pk[1].lagMs), b = std::max(pk[0].lagMs, pk[1].lagMs);
    CHECK(std::fabs(a - 120.0f) < 1.0f && std::fabs(b - 230.0f) < 1.0f, "gcc peaks at %.1f / %.1f ms", a, b);
    CHECK(pk[0].snr > 5.0f && pk[1].snr > 5.0f, "gcc snr %.1f %.1f", pk[0].snr, pk[1].snr);

    // Click detection on a synthetic recording (noise + clicks at known times).
    TestSignal ts;
    ts.prepare(sr);
    ts.setMode(TestSignal::ClickTrain);
    std::vector<float> l((size_t)(5 * sr)), r(l.size());
    ts.render(l.data(), r.data(), (int)l.size());
    std::vector<float> rec(l.size() + 7000, 0.0f);
    for (size_t i = 0; i < rec.size(); ++i) rec[i] = 0.003f * rng.bipolar();
    for (size_t i = 0; i < l.size(); ++i) rec[i + 7000] += 0.3f * l[i];  // 145.8 ms latency
    float onsets[16];
    const int c = detectClicks(rec.data(), (int)rec.size(), sr, onsets, 16);
    CHECK(c == 5, "detected %d clicks", c);
    if (c > 0) CHECK(std::fabs(onsets[0] - 7000.0f / sr) < 0.003f, "first onset %.4f s", onsets[0]);

    // Band energy.
    Stereo lo = sineInput(sr, 1.0f, 200.0f);
    CHECK(bandRmsDb(lo.l.data(), (int)lo.size(), sr, 2000.0f, 8000.0f) < bandRmsDb(lo.l.data(), (int)lo.size(), sr, 100.0f, 400.0f) - 40.0f,
          "band energy separation");
}

static void testRingBuffer() {
    SpscRing ring;
    ring.allocate(4096);
    const int total = 2000000;
    bool ok = true;
    std::thread prod([&] {
        float buf[2 * 128];
        int sent = 0;
        while (sent < total) {
            const int n = std::min(128, total - sent);
            for (int i = 0; i < n; ++i) { buf[2 * i] = (float)(sent + i); buf[2 * i + 1] = -(float)(sent + i); }
            int w = 0;
            while (w < n) w += ring.write(buf + 2 * w, n - w);
            sent += n;
        }
    });
    int got = 0;
    float l[97], r[97];
    while (got < total) {
        const int n = ring.read(l, r, 97);
        for (int i = 0; i < n; ++i)
            if (l[i] != (float)(got + i) || r[i] != -(float)(got + i)) ok = false;
        got += n;
    }
    prod.join();
    CHECK(ok, "ring buffer corrupted data");
}

static void testBenchmark() {
    const std::string j = benchmarkJson(48000.0f, 1.0f);
    CHECK(j.find("\"ok\":false") == std::string::npos, "benchmark found invalid output");
    const size_t p = j.find("allSixtyChainCpuPercent");
    std::printf("  host benchmark: %s\n", j.substr(p == std::string::npos ? 0 : p - 30).c_str());
}

int main(int argc, char** argv) {
    const char* dump = argc > 1 ? argv[1] : nullptr;
    struct T { const char* name; void (*fn)(); };
    std::printf("[catalog]\n");
    testCatalog(dump);
    const T tests[] = {{"every effect x 4 sample rates", testEveryEffectAllRates},
                       {"extreme params + automation", testExtremeAndAutomation},
                       {"tails decay in silence", testTailsDecay},
                       {"NaN/Inf recovery", testNanRecovery},
                       {"DSP correctness", testDspCorrectness},
                       {"chain behaviour", testChain},
                       {"long run (10 min audio)", testLongRun},
                       {"validation-lab analysis", testAnalysis},
                       {"SPSC ring buffer", testRingBuffer},
                       {"benchmark", testBenchmark}};
    for (const auto& t : tests) {
        const int before = gFails;
        const auto t0 = std::chrono::steady_clock::now();
        std::printf("[%s]\n", t.name);
        t.fn();
        const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
        std::printf("  -> %s (%.1f s)\n", gFails == before ? "ok" : "FAILED", s);
    }
    std::printf("\n%d checks, %d failures\n", gChecks, gFails);
    return gFails == 0 ? 0 : 1;
}
