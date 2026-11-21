#include "Analysis.h"

#include <chrono>
#include <cstdio>
#include <vector>

#include "DspCore.h"
#include "Effect.h"
#include "FxChain.h"

namespace fx {

namespace {
std::vector<float> decimate(const float* x, int n, int factor, float sr) {
    Biquad a, b;
    const float fc = 0.42f * sr / (float)factor;
    a.set(Biquad::LowPass, sr, fc, 0.54f);
    b.set(Biquad::LowPass, sr, fc, 1.31f);
    std::vector<float> out;
    out.reserve((size_t)(n / factor + 1));
    for (int i = 0; i < n; ++i) {
        const float y = b.process(a.process(x[i]));
        if (i % factor == 0) out.push_back(y);
    }
    return out;
}
}  // namespace

int gccPhat(const float* ref, int nRef, const float* sig, int nSig, float sr, float maxLagMs, float minSepMs,
            CorrPeak* out, int maxPeaks) {
    if (nRef <= 0 || nSig <= 0 || maxPeaks <= 0) return 0;
    const int factor = std::max(1, (int)std::lround(sr / 8000.0f));
    const float srd = sr / (float)factor;
    std::vector<float> r = decimate(ref, nRef, factor, sr);
    std::vector<float> s = decimate(sig, nSig, factor, sr);
    int N = 1;
    while (N < (int)(r.size() + s.size())) N <<= 1;
    std::vector<float> ar((size_t)N, 0.0f), ai((size_t)N, 0.0f), br((size_t)N, 0.0f), bi((size_t)N, 0.0f);
    std::copy(r.begin(), r.end(), ar.begin());
    std::copy(s.begin(), s.end(), br.begin());
    Fft fft;
    fft.prepare(N);
    fft.transform(ar.data(), ai.data(), false);
    fft.transform(br.data(), bi.data(), false);
    for (int k = 0; k < N; ++k) {
        // C = B * conj(A)
        const float cr = br[(size_t)k] * ar[(size_t)k] + bi[(size_t)k] * ai[(size_t)k];
        const float ci = bi[(size_t)k] * ar[(size_t)k] - br[(size_t)k] * ai[(size_t)k];
        const float mag = std::sqrt(cr * cr + ci * ci) + 1e-12f;
        br[(size_t)k] = cr / mag;
        bi[(size_t)k] = ci / mag;
    }
    fft.transform(br.data(), bi.data(), true);
    const int maxLag = std::min(N - 1, (int)(maxLagMs * 0.001f * srd));
    double energy = 0.0;
    for (int k = 0; k <= maxLag; ++k) energy += (double)br[(size_t)k] * br[(size_t)k];
    const float rms = (float)std::sqrt(energy / (double)(maxLag + 1)) + 1e-12f;
    std::vector<bool> taken((size_t)maxLag + 1, false);
    const int sep = std::max(1, (int)(minSepMs * 0.001f * srd));
    int found = 0;
    for (int p = 0; p < maxPeaks; ++p) {
        int best = -1;
        float bestV = 0.0f;
        for (int k = 0; k <= maxLag; ++k) {
            if (taken[(size_t)k]) continue;
            if (br[(size_t)k] > bestV) { bestV = br[(size_t)k]; best = k; }
        }
        if (best < 0) break;
        for (int k = std::max(0, best - sep); k <= std::min(maxLag, best + sep); ++k) taken[(size_t)k] = true;
        out[found].lagMs = (float)best / srd * 1000.0f;
        out[found].value = bestV;
        out[found].snr = bestV / rms;
        ++found;
    }
    return found;
}

float bandRmsDb(const float* x, int n, float sr, float lo, float hi) {
    Biquad h1, h2, l1, l2;
    h1.set(Biquad::HighPass, sr, lo, 0.54f);
    h2.set(Biquad::HighPass, sr, lo, 1.31f);
    l1.set(Biquad::LowPass, sr, hi, 0.54f);
    l2.set(Biquad::LowPass, sr, hi, 1.31f);
    double acc = 0.0;
    const int skip = std::min(n / 4, (int)(0.05f * sr));
    for (int i = 0; i < n; ++i) {
        const float y = l2.process(l1.process(h2.process(h1.process(x[i]))));
        if (i >= skip) acc += (double)y * y;
    }
    const double ms = acc / std::max(1, n - skip);
    return 10.0f * (float)std::log10(ms + 1e-20);
}

int detectClicks(const float* x, int n, float sr, float* outSec, int maxOut) {
    Biquad bp;
    bp.set(Biquad::BandPass, sr, 2000.0f, 2.0f);
    OnePole lp;
    lp.setCutoff(sr, 400.0f);
    std::vector<float> env((size_t)n);
    for (int i = 0; i < n; ++i) env[(size_t)i] = lp.lowpass(std::fabs(bp.process(x[i])));
    std::vector<float> sorted;
    for (int i = 0; i < n; i += 16) sorted.push_back(env[(size_t)i]);
    if (sorted.empty()) return 0;
    std::nth_element(sorted.begin(), sorted.begin() + (long)sorted.size() / 2, sorted.end());
    const float floor = sorted[sorted.size() / 2];
    float peak = 0.0f;
    for (float v : env) peak = std::max(peak, v);
    const float thr = std::max({floor * 6.0f, peak * 0.25f, 1e-4f});
    const int refractory = (int)(0.5f * sr);
    int count = 0;
    for (int i = 1; i < n && count < maxOut; ++i) {
        if (env[(size_t)i] >= thr && env[(size_t)(i - 1)] < thr) {
            outSec[count++] = (float)i / sr;
            i += refractory;
        }
    }
    return count;
}

std::string benchmarkJson(float sr, float seconds) {
    using clock = std::chrono::steady_clock;
    const int block = 256;
    const int blocks = std::max(1, (int)(seconds * sr / (float)block));
    std::vector<float> l((size_t)block), r((size_t)block);
    Random rng(0xABCDEFu);
    std::string o = "{\"sampleRate\":";
    char buf[256];
    std::snprintf(buf, sizeof(buf), "%.0f,\"seconds\":%.2f,\"effects\":[", (double)sr, (double)seconds);
    o += buf;
    const auto& reg = effectRegistry();
    double totalPercent = 0.0;
    for (size_t e = 0; e < reg.size(); ++e) {
        auto fx = reg[e].create();
        fx->prepare(sr, block);
        for (size_t k = 0; k < reg[e].params.size(); ++k) fx->setParam((int)k, reg[e].params[k].def);
        fx->resetAll();
        fx->onActivate();
        bool ok = true;
        const auto t0 = clock::now();
        for (int b = 0; b < blocks; ++b) {
            for (int i = 0; i < block; ++i) { l[(size_t)i] = 0.3f * rng.bipolar(); r[(size_t)i] = 0.3f * rng.bipolar(); }
            fx->processBlock(l.data(), r.data(), block);
            if (!std::isfinite(l[0]) || !std::isfinite(r[(size_t)block - 1])) ok = false;
        }
        const double us = std::chrono::duration<double, std::micro>(clock::now() - t0).count();
        const double audioUs = (double)blocks * block / sr * 1e6;
        const double pct = 100.0 * us / audioUs;
        totalPercent += pct;
        std::snprintf(buf, sizeof(buf), "%s{\"id\":\"%s\",\"cpuPercent\":%.3f,\"ok\":%s}", e ? "," : "", reg[e].id, pct,
                      ok ? "true" : "false");
        o += buf;
    }
    // Full chain with every effect enabled simultaneously.
    FxChain chain;
    chain.prepare(sr);
    for (int s = 0; s < chain.slotCount(); ++s) chain.setEnabled(s, true);
    const auto t0 = clock::now();
    for (int b = 0; b < blocks; ++b) {
        for (int i = 0; i < block; ++i) { l[(size_t)i] = 0.3f * rng.bipolar(); r[(size_t)i] = 0.3f * rng.bipolar(); }
        chain.process(l.data(), r.data(), block);
    }
    const double us = std::chrono::duration<double, std::micro>(clock::now() - t0).count();
    const double chainPct = 100.0 * us / ((double)blocks * block / sr * 1e6);
    std::snprintf(buf, sizeof(buf), "],\"sumOfEffectsCpuPercent\":%.3f,\"allSixtyChainCpuPercent\":%.3f}", totalPercent, chainPct);
    o += buf;
    return o;
}

}  // namespace fx
