#include "DjKey.h"

#include <algorithm>
#include <cmath>
#include <vector>

#include "DspCore.h"

namespace fx {

namespace {
// Krumhansl–Kessler probe-tone profiles (C major / C minor).
const float kMajor[12] = {6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f};
const float kMinor[12] = {6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f};

float pearson(const float* a, const float* b) {
    float ma = 0, mb = 0;
    for (int i = 0; i < 12; ++i) { ma += a[i]; mb += b[i]; }
    ma /= 12.0f; mb /= 12.0f;
    float sab = 0, saa = 0, sbb = 0;
    for (int i = 0; i < 12; ++i) {
        const float x = a[i] - ma, y = b[i] - mb;
        sab += x * y; saa += x * x; sbb += y * y;
    }
    return saa > 0 && sbb > 0 ? sab / std::sqrt(saa * sbb) : 0.0f;
}
}  // namespace

bool analyzeKey(const int16_t* pcm, int64_t frames, float sr, DjKeyResult& out, const std::atomic<bool>* cancel) {
    out = DjKeyResult();
    if (!pcm || frames < (int64_t)(sr * 6.0f)) return false;
    const int dec = sr > 30000.0f ? 4 : 2;
    const float dsr = sr / (float)dec;
    constexpr int N = 8192;
    // decimated mono, streamed per analysis frame (no full-track copy)
    Fft fft;
    fft.prepare(N);
    std::vector<float> re(N), im(N), win(N), mag(N / 2), x((size_t)N * dec);
    for (int i = 0; i < N; ++i) win[(size_t)i] = 0.5f - 0.5f * std::cos(kTwoPi * (float)i / (float)(N - 1));
    const int64_t span = (int64_t)N * dec;
    const int64_t usable = frames - span;
    if (usable <= 0) return false;
    const int maxFrames = 360;
    const int64_t hop = std::max<int64_t>(span / 2, usable / maxFrames);
    double chroma[12] = {};
    const float fLo = 65.4f, fHi = 2093.0f;  // C2 .. C7
    const int bLo = std::max(2, (int)(fLo * N / dsr)), bHi = std::min(N / 2 - 2, (int)(fHi * N / dsr));
    int used = 0;
    for (int64_t start = 0; start <= usable; start += hop) {
        if (cancel && cancel->load(std::memory_order_relaxed)) return false;
        // low-pass (two one-pole + box average over `dec`) and decimate
        Biquad lp1, lp2;
        lp1.set(Biquad::LowPass, sr, dsr * 0.4f, 0.7071f);
        lp2 = lp1;
        double energy = 0;
        const int16_t* p = pcm + start * 2;
        int k = 0;
        for (int64_t i = 0; i < span; ++i) {
            const float m = ((float)p[i * 2] + (float)p[i * 2 + 1]) * (0.5f / 32768.0f);
            const float y = lp2.process(lp1.process(m));
            if (i % dec == 0) { re[(size_t)k] = y * win[(size_t)k]; im[(size_t)k] = 0.0f; energy += (double)y * y; ++k; }
        }
        if (energy / N < 1e-7) continue;  // silence
        fft.transform(re.data(), im.data(), false);
        float mx = 0.0f;
        for (int b = 0; b < N / 2; ++b) { mag[(size_t)b] = std::sqrt(re[(size_t)b] * re[(size_t)b] + im[(size_t)b] * im[(size_t)b]); }
        for (int b = bLo; b <= bHi; ++b) mx = std::max(mx, mag[(size_t)b]);
        if (mx <= 0.0f) continue;
        float fc[12] = {};
        for (int b = bLo; b <= bHi; ++b) {
            const float m0 = mag[(size_t)b];
            if (m0 < mx * 0.02f || m0 <= mag[(size_t)b - 1] || m0 < mag[(size_t)b + 1]) continue;
            // local noise floor: mean of a ±12-bin neighbourhood; a tonal peak stands well above it
            float floorSum = 0.0f;
            int fn = 0;
            for (int j = b - 12; j <= b + 12; ++j) if (j >= 1 && j < N / 2 && std::abs(j - b) > 2) { floorSum += mag[(size_t)j]; ++fn; }
            if (fn > 0 && m0 < 3.0f * floorSum / (float)fn) continue;
            const float a = mag[(size_t)b - 1], c = mag[(size_t)b + 1];
            const float den = a - 2.0f * m0 + c;
            const float d = den != 0.0f ? 0.5f * (a - c) / den : 0.0f;
            const float f = ((float)b + d) * dsr / (float)N;
            const float midi = 69.0f + 12.0f * std::log2(f / 440.0f);
            const float nearest = std::round(midi);
            const float dist = std::fabs(midi - nearest);
            if (dist > 0.5f) continue;
            const int pc = (((int)nearest % 12) + 12) % 12;
            fc[pc] += std::sqrt(m0 / mx) * (1.0f - 2.0f * dist);
        }
        float fmax = 0.0f;
        for (float v : fc) fmax = std::max(fmax, v);
        if (fmax <= 0.0f) continue;
        for (int i = 0; i < 12; ++i) chroma[i] += fc[i] / fmax;
        ++used;
    }
    if (used < 4) return false;
    float ch[12];
    double cmax = 0;
    for (double v : chroma) cmax = std::max(cmax, v);
    for (int i = 0; i < 12; ++i) { ch[i] = (float)(chroma[i] / cmax); out.chroma[i] = ch[i]; }
    float best = -2.0f, second = -2.0f;
    int bestKey = -1;
    for (int key = 0; key < 24; ++key) {
        const float* prof = key < 12 ? kMajor : kMinor;
        float rot[12];
        for (int i = 0; i < 12; ++i) rot[(i + key) % 12] = prof[i];
        const float r = pearson(ch, rot);
        if (r > best) { second = best; best = r; bestKey = key; }
        else if (r > second) second = r;
    }
    out.correlation = best;
    out.confidence = std::max(0.0f, std::min(1.0f, (best - second) * 5.0f)) * std::max(0.0f, best);
    out.key = out.confidence >= kDjKeyMinConfidence ? bestKey : -1;
    return true;
}

}  // namespace fx
