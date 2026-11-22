// FX Studio — host tests for the DJ track analysis (BPM, beat grid, downbeat). Included by dsp_tests.cpp.
#include <chrono>
#include <random>

#include "../app/src/main/cpp/dsp/DjAnalysis.h"

namespace djatest {

// ---- synthetic music with known beats ----------------------------------------------------------
struct Synth {
    float sr;
    std::vector<float> l, r;
    std::mt19937 rng{7};
    std::uniform_real_distribution<float> uni{-1.0f, 1.0f};
    Synth(float s, double seconds) : sr(s), l((size_t)(s * seconds), 0.0f), r((size_t)(s * seconds), 0.0f) {}
    void kick(double t, float a) {
        const size_t i0 = (size_t)(t * sr), len = (size_t)(0.18 * sr);
        double ph = 0.0;
        for (size_t i = 0; i < len && i0 + i < l.size(); ++i) {
            const double tt = (double)i / sr;
            ph += 2.0 * M_PI * (50.0 + 90.0 * std::exp(-tt * 30.0)) / sr;
            const float v = a * (float)(std::sin(ph) * std::exp(-tt * 18.0));
            l[i0 + i] += v; r[i0 + i] += v;
        }
    }
    void snare(double t, float a) {
        const size_t i0 = (size_t)(t * sr), len = (size_t)(0.14 * sr);
        float lp = 0.0f;
        for (size_t i = 0; i < len && i0 + i < l.size(); ++i) {
            const double tt = (double)i / sr;
            const float nz = uni(rng);
            lp += 0.5f * (nz - lp);
            // body (fundamental ~185 Hz + overtone) and wires (noise), like an acoustic snare
            const double body = 0.55 * std::sin(2.0 * M_PI * 185.0 * tt) + 0.25 * std::sin(2.0 * M_PI * 330.0 * tt);
            const float v = a * (float)((0.7 * (nz - lp) * std::exp(-tt * 22.0)) + body * std::exp(-tt * 35.0));
            l[i0 + i] += v; r[i0 + i] += v * 0.95f;
        }
    }
    void hat(double t, float a, double decay = 90.0) {
        const size_t i0 = (size_t)(t * sr), len = (size_t)(0.05 * sr);
        float prev = 0.0f;
        for (size_t i = 0; i < len && i0 + i < l.size(); ++i) {
            const float nz = uni(rng);
            const float v = a * (nz - prev) * (float)std::exp(-(double)i / sr * decay);
            prev = nz;
            l[i0 + i] += v * 0.9f; r[i0 + i] += v;
        }
    }
    void tone(double t0, double t1, double hz, float a) {  // sustained note with soft attack/release
        const size_t i0 = (size_t)(t0 * sr), i1 = std::min(l.size(), (size_t)(t1 * sr));
        for (size_t i = i0; i < i1; ++i) {
            const double tt = (double)(i - i0) / sr, rem = (double)(i1 - i) / sr;
            const double env = std::min(1.0, std::min(tt / 0.03, rem / 0.05));
            const float v = a * (float)(env * std::sin(2.0 * M_PI * hz * (double)i / sr));
            l[i] += v; r[i] += v;
        }
    }
    void noise(float a) { for (size_t i = 0; i < l.size(); ++i) { l[i] += a * uni(rng); r[i] += a * uni(rng); } }
    std::vector<int16_t> pcm() const {
        float pk = 1e-6f;
        for (size_t i = 0; i < l.size(); ++i) pk = std::max(pk, std::max(std::fabs(l[i]), std::fabs(r[i])));
        const float g = 0.8f / pk;
        std::vector<int16_t> v(l.size() * 2);
        for (size_t i = 0; i < l.size(); ++i) {
            v[i * 2] = (int16_t)std::lrint(l[i] * g * 32767.0f);
            v[i * 2 + 1] = (int16_t)std::lrint(r[i] * g * 32767.0f);
        }
        return v;
    }
};

enum Style { House, Rock, HipHop, DnB, Funk };

struct Made { std::vector<int16_t> pcm; std::vector<double> beats; double firstDown; };

// Beat k at time first + Σ 60/bpm(k); bpm moves linearly from bpm0 to bpm1 (bpm1 = bpm0: constant).
static Made makeTrack(Style st, double bpm0, double seconds, double firstDown, float sr, double bpm1 = 0.0, float noiseAmp = 0.01f,
                      bool music = true, unsigned seed = 3) {
    if (bpm1 <= 0.0) bpm1 = bpm0;
    Synth s(sr, seconds);
    s.rng.seed(seed);
    std::normal_distribution<double> jit(0.0, 0.0015);  // ±1.5 ms human timing
    Made m;
    m.firstDown = firstDown;
    const double estBeats = seconds * std::max(bpm0, bpm1) / 60.0 + 8;
    double t = firstDown;
    for (int k = 0; k < (int)estBeats && t < seconds - 0.2; ++k) {
        m.beats.push_back(t);
        const double bpm = bpm0 + (bpm1 - bpm0) * (t / seconds);
        const double beat = 60.0 / bpm;
        const int pos = k & 3;  // position in the bar (0 = downbeat)
        auto at = [&](double frac) { return t + frac * beat + jit(s.rng); };
        const float vel = 0.85f + 0.15f * (float)((k * 7919) % 13) / 13.0f;
        switch (st) {
            case House:
                s.kick(at(0.0), 1.0f * vel);
                if (pos == 1 || pos == 3) s.snare(at(0.0), 0.55f * vel);
                s.hat(at(0.5), 0.35f, 40.0);
                s.hat(at(0.25), 0.12f); s.hat(at(0.75), 0.12f);
                break;
            case Rock:
                if (pos == 0 || pos == 2) s.kick(at(0.0), (pos == 0 ? 1.0f : 0.85f) * vel);
                if (pos == 2 && (k / 4) % 2 == 1) s.kick(at(0.5), 0.6f);
                if (pos == 1 || pos == 3) s.snare(at(0.0), 0.9f * vel);
                s.hat(at(0.0), 0.25f); s.hat(at(0.5), 0.2f);
                break;
            case HipHop:  // swung 16ths, kick on 1 and "2-and", snare on 2 and 4
                if (pos == 0) s.kick(at(0.0), 1.0f * vel);
                if (pos == 1) s.kick(at(0.62), 0.75f * vel);
                if (pos == 2 && (k / 4) % 2 == 0) s.kick(at(0.5), 0.6f);
                if (pos == 1 || pos == 3) s.snare(at(0.0), 1.0f * vel);
                s.hat(at(0.0), 0.2f); s.hat(at(0.62), 0.15f);
                break;
            case DnB:  // kick on 1 and 3-and, snare on 2 and 4, 8th hats
                if (pos == 0) s.kick(at(0.0), 1.0f * vel);
                if (pos == 2) s.kick(at(0.5), 0.8f * vel);
                if (pos == 1 || pos == 3) s.snare(at(0.0), 1.0f * vel);
                s.hat(at(0.0), 0.18f); s.hat(at(0.5), 0.22f);
                break;
            case Funk:  // Brazilian funk: tresillo kick (3+3+2 sixteenths), clap on 2 and 4, 16th hats
                if (pos == 0 || pos == 2) { s.kick(at(0.0), 1.0f * vel); s.kick(at(0.75), 0.8f * vel); s.kick(at(1.5), 0.85f * vel); }
                if (pos == 1 || pos == 3) s.snare(at(0.0), 0.9f * vel);
                s.hat(at(0.0), 0.12f); s.hat(at(0.25), 0.08f); s.hat(at(0.5), 0.12f); s.hat(at(0.75), 0.08f);
                break;
        }
        if (music && pos == 0) {  // bass note per bar + a pad chord every 2 bars
            static const double roots[4] = {55.0, 65.4, 49.0, 73.4};
            const double bar = 4.0 * beat;
            s.tone(t, t + bar * 0.95, roots[(k / 4) % 4], 0.22f);
            if ((k / 4) % 2 == 0) { s.tone(t, t + 2 * bar, 220.0, 0.05f); s.tone(t, t + 2 * bar, 277.2, 0.04f); s.tone(t, t + 2 * bar, 329.6, 0.04f); }
        }
        t += beat;
    }
    s.noise(noiseAmp);
    m.pcm = s.pcm();
    return m;
}

static bool run(const Made& m, float sr, DjAnalysis& a) {
    return analyzeBeats(m.pcm.data(), (int64_t)m.pcm.size() / 2, sr, a);
}

// Largest distance between the analysed grid and the true beats (all beats of the track), seconds.
static double gridError(const Made& m, const DjAnalysis& a, double* atEnd = nullptr) {
    const double p = 60.0 / a.bpm;
    double worst = 0.0;
    for (size_t i = 0; i < m.beats.size(); ++i) {
        const double b = m.beats[i];
        const double k = std::round((b - a.firstBeat) / p);
        const double e = std::fabs(b - (a.firstBeat + k * p));
        worst = std::max(worst, e);
        if (atEnd && i + 1 == m.beats.size()) *atEnd = e;
    }
    return worst;
}

// Downbeat error modulo one bar (or half a bar when the style is symmetric).
static double downError(const Made& m, const DjAnalysis& a, int beatsMod) {
    const double p = 60.0 / a.bpm, mod = beatsMod * p;
    double d = std::fmod(a.firstBeat - m.firstDown, mod);
    if (d < 0) d += mod;
    return std::min(d, mod - d);
}

static void testKnownTempos() {
    struct Case { Style st; double bpm; float sr; double first; const char* name; int downMod; };
    const Case cases[] = {
        {House, 124.0, 44100.0f, 0.412, "house 124", 2},
        {House, 128.0, 48000.0f, 1.033, "house 128 @48k", 2},
        {Rock, 120.0, 44100.0f, 0.250, "rock 120", 4},
        {Rock, 100.0, 44100.0f, 2.110, "rock 100", 4},
        {HipHop, 90.0, 44100.0f, 0.733, "hip-hop 90 (swing)", 4},
        {House, 140.0, 44100.0f, 0.120, "techno 140", 2},
        {DnB, 174.0, 44100.0f, 0.600, "drum & bass 174", 4},
        {Rock, 76.0, 44100.0f, 1.500, "ballad 76", 4},
        {Funk, 130.0, 44100.0f, 0.910, "funk 130", 4},
        {Funk, 150.0, 48000.0f, 0.205, "funk 150", 4},
    };
    for (const Case& c : cases) {
        const Made m = makeTrack(c.st, c.bpm, 150.0, c.first, c.sr);
        DjAnalysis a;
        CHECK(run(m, c.sr, a), "%s: analysis ran", c.name);
        CHECK(std::fabs(a.bpm - c.bpm) < 0.03, "%s: bpm %.3f (expected %.1f)", c.name, a.bpm, c.bpm);
        if (std::fabs(a.bpm - c.bpm) >= 0.03) continue;
        double end = 0.0;
        const double worst = gridError(m, a, &end);
        CHECK(worst < 0.012, "%s: grid off by %.1f ms (end %.1f ms)", c.name, worst * 1000.0, end * 1000.0);
        CHECK(a.confidence > 0.5f && !a.variable, "%s: confidence %.2f variable %d", c.name, a.confidence, a.variable);
        const double de = downError(m, a, c.downMod);
        CHECK(de < 0.015, "%s: downbeat off by %.0f ms (first %.3f s)", c.name, de * 1000.0, a.firstBeat);
        double signedSum = 0.0;
        for (double bt : m.beats) { const double p = 60.0 / a.bpm; const double k = std::round((bt - a.firstBeat) / p); signedSum += (a.firstBeat + k * p) - bt; }
        std::printf("    %-20s bpm %.3f  grid max %.1f ms  mean %+.1f ms  conf %.2f  first %.3f s\n", c.name, a.bpm, worst * 1000.0,
                    signedSum / (double)m.beats.size() * 1000.0, a.confidence, a.firstBeat);
    }
}

static void testVariableTempoAndNoBeat() {
    {  // tempo drifting 118 -> 126 along the track (live drummer / old records)
        const Made m = makeTrack(Rock, 118.0, 150.0, 0.3, 44100.0f, 126.0);
        DjAnalysis a;
        run(m, 44100.0f, a);
        CHECK(a.variable, "tempo ramp flagged as variable (bpm %.2f range %.1f-%.1f)", a.bpm, a.bpmMin, a.bpmMax);
        CHECK(a.bpm == 0.0f || (a.bpm > 116.0f && a.bpm < 128.0f), "ramp average bpm %.2f", a.bpm);
        CHECK(a.confidence < 0.75f, "variable tempo never shown as precise (conf %.2f)", a.confidence);
    }
    {  // noise only: no tempo presented as fact
        Synth s(44100.0f, 40.0);
        s.noise(0.3f);
        const auto pcm = s.pcm();
        DjAnalysis a;
        CHECK(analyzeBeats(pcm.data(), (int64_t)pcm.size() / 2, 44100.0f, a), "noise analysed");
        CHECK(a.bpm == 0.0f || a.confidence < 0.25f, "noise: bpm %.1f conf %.2f", a.bpm, a.confidence);
    }
    {  // sustained pad without drums
        Synth s(44100.0f, 40.0);
        s.tone(0.0, 40.0, 220.0, 0.3f); s.tone(10.0, 30.0, 330.0, 0.2f);
        const auto pcm = s.pcm();
        DjAnalysis a;
        analyzeBeats(pcm.data(), (int64_t)pcm.size() / 2, 44100.0f, a);
        CHECK(a.bpm == 0.0f, "pad without beat: no bpm (got %.1f conf %.2f)", a.bpm, a.confidence);
    }
    {  // digital silence
        std::vector<int16_t> z((size_t)44100 * 30 * 2, 0);
        DjAnalysis a;
        CHECK(analyzeBeats(z.data(), (int64_t)z.size() / 2, 44100.0f, a), "silence analysed");
        CHECK(a.bpm == 0.0f && a.confidence == 0.0f, "silence: bpm %.1f conf %.2f", a.bpm, a.confidence);
    }
    {  // too short / cancelled
        std::vector<int16_t> s((size_t)44100 * 3 * 2, 100);
        DjAnalysis a;
        CHECK(!analyzeBeats(s.data(), (int64_t)s.size() / 2, 44100.0f, a), "3 s track refused");
        const Made m = makeTrack(House, 124.0, 60.0, 0.4, 44100.0f);
        std::atomic<bool> cancel{true};
        CHECK(!analyzeBeats(m.pcm.data(), (int64_t)m.pcm.size() / 2, 44100.0f, a, &cancel), "cancel honoured");
    }
}

static void testRobustness() {
    // loud noise bed (-20 dB under the drums) and an intro without drums
    Made m = makeTrack(House, 126.0, 150.0, 20.37, 44100.0f, 0.0, 0.08f);
    DjAnalysis a;
    run(m, 44100.0f, a);
    CHECK(std::fabs(a.bpm - 126.0f) < 0.05f, "noisy track with 20 s intro: bpm %.3f", a.bpm);
    if (std::fabs(a.bpm - 126.0f) < 0.05f) CHECK(gridError(m, a) < 0.015, "noisy track grid %.1f ms", gridError(m, a) * 1000.0);
    // speed: a 5 minute track
    const Made big = makeTrack(Rock, 122.0, 300.0, 0.5, 44100.0f);
    const auto t0 = std::chrono::steady_clock::now();
    DjAnalysis b;
    run(big, 44100.0f, b);
    const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    CHECK(std::fabs(b.bpm - 122.0f) < 0.02f, "5 min track bpm %.3f", b.bpm);
    CHECK(ms < 3000.0, "5 min analysis took %.0f ms", ms);
    std::printf("    5 min track analysed in %.0f ms on this host (bpm %.3f, grid %.1f ms)\n", ms, b.bpm, gridError(big, b) * 1000.0);
}

}  // namespace djatest
