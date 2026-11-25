// FX Studio — host tests: musical key detection (included by dsp_tests.cpp).
#include "../app/src/main/cpp/dsp/DjKey.h"

namespace keytest {

static const char* kNames[12] = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};

// Synthetic "song" in a key: chord progression (I–vi–IV–V for major, i–VI–iv–V for minor with
// the raised leading tone), harmonic-rich voices, a bass line, a scale melody, kick + hats + noise.
static std::vector<int16_t> songInKey(int key, float sr, float seconds, uint32_t seed) {
    const bool minor = key >= 12;
    const int tonic = key % 12;
    const int majScale[7] = {0, 2, 4, 5, 7, 9, 11}, minScale[7] = {0, 2, 3, 5, 7, 8, 11};
    const int* sc = minor ? minScale : majScale;
    // chords as scale degrees (triads)
    const int prog[4] = {0, minor ? 5 : 5, 3, 4};
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2);
    uint32_t rng = seed;
    auto noise = [&] { rng = rng * 1664525u + 1013904223u; return (float)(rng >> 8) / 8388608.0f - 1.0f; };
    const float bpm = 118.0f + (float)(seed % 20);
    const double beat = 60.0 / bpm;
    auto freq = [&](int semisFromC4) { return 261.6256 * std::pow(2.0, semisFromC4 / 12.0); };
    double ph[8] = {};
    for (int64_t i = 0; i < n; ++i) {
        const double t = (double)i / sr;
        const int bar = (int)(t / (4 * beat));
        const int deg = prog[bar % 4];
        const double inBeat = std::fmod(t, beat) / beat;
        float s = 0.0f;
        // triad (3 voices, 5 harmonics each)
        for (int vce = 0; vce < 3; ++vce) {
            const int d = deg + 2 * vce;
            const int semis = tonic + sc[d % 7] + 12 * (d / 7) - 12;  // around C3..C4
            const double f = freq(semis);
            ph[vce] += f / sr;
            for (int h = 1; h <= 5; ++h) s += 0.06f / (float)h * (float)std::sin(2 * M_PI * ph[vce] * h);
        }
        // bass: chord root, two octaves down
        {
            const int semis = tonic + sc[deg % 7] - 24;
            ph[3] += freq(semis) / sr;
            s += 0.18f * (float)std::sin(2 * M_PI * ph[3]) + 0.05f * (float)std::sin(4 * M_PI * ph[3]);
        }
        // melody: scale walk, eighth notes
        {
            const int step = (int)(t / (beat / 2));
            const int d = (step * 3 + step / 5) % 8;
            const int semis = tonic + sc[d % 7] + 12 * (d / 7) + 12;
            ph[4] += freq(semis) / sr;
            const float env = (float)std::exp(-std::fmod(t, beat / 2) * 6.0);
            s += 0.08f * env * ((float)std::sin(2 * M_PI * ph[4]) + 0.3f * (float)std::sin(4 * M_PI * ph[4]));
        }
        // drums: kick every beat (pitch sweep), hats on offbeats, plus a noise bed
        {
            const double kt = std::fmod(t, beat);
            s += 0.5f * (float)std::exp(-kt * 25) * (float)std::sin(2 * M_PI * (50 + 120 * std::exp(-kt * 40)) * kt);
            const double ht = std::fmod(t + beat / 2, beat);
            s += 0.12f * (float)std::exp(-ht * 60) * noise();
            s += 0.01f * noise();
            (void)inBeat;
        }
        const float c = std::max(-1.0f, std::min(1.0f, s * 0.8f));
        v[(size_t)i * 2] = v[(size_t)i * 2 + 1] = (int16_t)(c * 32000.0f);
    }
    return v;
}

static void testKnownKeys() {
    int exact = 0, close = 0;
    double worstMs = 0;
    for (int key = 0; key < 24; ++key) {
        const float sr = key % 3 == 0 ? 48000.0f : 44100.0f;
        auto pcm = songInKey(key, sr, 40.0f, 1000u + (uint32_t)key * 77u);
        DjKeyResult r;
        const auto t0 = std::chrono::steady_clock::now();
        const bool ok = analyzeKey(pcm.data(), (int64_t)pcm.size() / 2, sr, r);
        worstMs = std::max(worstMs, std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count());
        CHECK(ok, "analysis ran (%d)", key);
        const bool hit = r.key == key;
        // musically close: relative major/minor or a fifth away (the usual confusions)
        const int rel = key < 12 ? 12 + (key + 9) % 12 : (key % 12 + 3) % 12;
        const bool fifth = r.key >= 0 && (r.key < 12) == (key < 12) && ((r.key % 12 - key % 12 + 12) % 12 == 7 || (r.key % 12 - key % 12 + 12) % 12 == 5);
        if (hit) ++exact;
        else if (r.key == rel || fifth) ++close;
        if (!hit) std::printf("  key %s%s detected as %s%s (conf %.2f)\n", kNames[key % 12], key < 12 ? "" : "m",
                              r.key >= 0 ? kNames[r.key % 12] : "?", r.key >= 12 ? "m" : "", r.confidence);
    }
    std::printf("  24 keys: %d exact, %d relative/fifth; worst analysis of 40 s: %.0f ms\n", exact, close, worstMs);
    CHECK(exact >= 22, "at least 22/24 keys exact (%d)", exact);
    CHECK(exact + close == 24, "every miss is a musically close key");
}

static void testNoKeyAndCamelot() {
    const float sr = 44100.0f;
    // noise + drums only: no reliable key
    std::vector<int16_t> pcm((size_t)(sr * 30) * 2);
    uint32_t rng = 7;
    for (size_t i = 0; i < pcm.size() / 2; ++i) {
        rng = rng * 1664525u + 1013904223u;
        const float x = ((float)(rng >> 8) / 8388608.0f - 1.0f) * 0.3f;
        pcm[i * 2] = pcm[i * 2 + 1] = (int16_t)(x * 32000);
    }
    DjKeyResult r;
    analyzeKey(pcm.data(), (int64_t)pcm.size() / 2, sr, r);
    CHECK(r.key < 0 || r.confidence < 0.15f, "white noise: no confident key (key %d conf %.2f)", r.key, r.confidence);
    std::vector<int16_t> silent((size_t)(sr * 20) * 2, 0);
    CHECK(!analyzeKey(silent.data(), (int64_t)silent.size() / 2, sr, r) && r.key == -1, "silence: no key");
    CHECK(!analyzeKey(silent.data(), (int64_t)(sr * 3), sr, r), "too short: refused");
    // Camelot wheel
    CHECK(camelotNumber(0) == 8 && !camelotMinor(0), "C major = 8B");
    CHECK(camelotNumber(12 + 9) == 8 && camelotMinor(21), "A minor = 8A");
    CHECK(camelotNumber(7) == 9 && camelotNumber(5) == 7 && camelotNumber(2) == 10, "G = 9B, F = 7B, D = 10B");
    CHECK(camelotNumber(12 + 4) == 9 && camelotNumber(12 + 2) == 7, "E minor = 9A, D minor = 7A");
    CHECK(camelotNumber(11) == 1 && camelotNumber(6) == 2, "B = 1B, F# = 2B");
    bool all = true;
    for (int k = 0; k < 24; ++k) all = all && camelotNumber(k) >= 1 && camelotNumber(k) <= 12;
    CHECK(all, "every key has a Camelot number");
    // cancel + long track cost
    auto longPcm = songInKey(3, sr, 300.0f, 99);
    std::atomic<bool> cancel{true};
    CHECK(!analyzeKey(longPcm.data(), (int64_t)longPcm.size() / 2, sr, r, &cancel), "cancel stops the analysis");
    const auto t0 = std::chrono::steady_clock::now();
    analyzeKey(longPcm.data(), (int64_t)longPcm.size() / 2, sr, r);
    const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    std::printf("  5-min track: key %s%s in %.0f ms\n", kNames[r.key >= 0 ? r.key % 12 : 0], r.key >= 12 ? "m" : "", ms);
    CHECK(r.key == 3, "5-min track in D# major");
    CHECK(ms < 2500.0, "5-min track analysed in < 2.5 s on the host (%.0f ms)", ms);
}

}  // namespace keytest
