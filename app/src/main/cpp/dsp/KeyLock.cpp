#include "KeyLock.h"

#include <algorithm>
#include <cmath>

namespace fx {

namespace {
constexpr double kPi = 3.14159265358979323846;

// Cubic (Hermite) stereo read at a fractional source frame (0 outside the decoded range).
inline void read(const int16_t* pcm, int64_t avail, double pos, float& a, float& b) {
    const int64_t i = (int64_t)std::floor(pos);
    if (i < 1 || i + 2 >= avail) {
        if (i >= 0 && i < avail) { a = pcm[i * 2] * (1.0f / 32768.0f); b = pcm[i * 2 + 1] * (1.0f / 32768.0f); }
        else a = b = 0.0f;
        return;
    }
    const float f = (float)(pos - (double)i);
    const int16_t* q = pcm + (i - 1) * 2;
    float out[2];
    for (int c = 0; c < 2; ++c) {
        const float xm1 = q[c], x0 = q[2 + c], x1 = q[4 + c], x2 = q[6 + c];
        const float c1 = 0.5f * (x1 - xm1);
        const float c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2;
        const float c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
        out[c] = (((c3 * f + c2) * f + c1) * f + x0) * (1.0f / 32768.0f);
    }
    a = out[0];
    b = out[1];
}

// Mono, nearest frame (correlation only).
inline float mono(const int16_t* pcm, int64_t avail, double pos) {
    const int64_t i = (int64_t)pos;
    if (i < 0 || i >= avail) return 0.0f;
    return (float)pcm[i * 2] + (float)pcm[i * 2 + 1];
}
}  // namespace

void KeyLock::prepare(float outRate) {
    hop_ = std::max(256, (int)std::lround(outRate * 0.0213));   // ~21 ms: long enough for bass, short for transients
    search_ = std::max(64, (int)std::lround(outRate * 0.0100));  // ±10 ms
    fade_.resize((size_t)hop_);
    tgt_.assign((size_t)kMaxTarget, 0.0f);
    grid_.assign((size_t)((2 * search_) / 4 + 1 + kMaxTarget + 4), 0.0f);
    for (int k = 0; k < hop_; ++k) {
        const double s = std::sin(0.5 * kPi * (double)k / (double)hop_);
        fade_[(size_t)k] = (float)(s * s);  // w + (1 - w) = 1: constant gain for aligned grains
    }
    fresh_ = true;
    restartPending_ = false;
    prev_ = -1.0;
    age_ = 0;
    fadeLen_ = hop_;
}

double KeyLock::bestStart(const int16_t* pcm, int64_t avail, double nominal, double continuation, double ns) {
    // Target: what the old grain still plays during the cross-fade. Candidates: new grain starts
    // within ±search of the playhead. Everything is read ONCE per hop into contiguous float buffers
    // on a grid decimated by 4, so the search is plain dot products with a sliding energy window.
    constexpr int kDec = 4;
    const int m = std::min(hop_ / kDec, kMaxTarget);
    const int cands = (2 * search_) / kDec + 1;
    const int span = cands + m;  // grid points covering every candidate window
    for (int k = 0; k < m; ++k) tgt_[(size_t)k] = mono(pcm, avail, continuation + (double)(k * kDec) * ns);
    const double base = nominal - (double)search_ * ns;
    for (int j = 0; j < span; ++j) grid_[(size_t)j] = mono(pcm, avail, base + (double)(j * kDec) * ns);
    float en = 1e-3f;
    for (int k = 0; k < m; ++k) en += grid_[(size_t)k] * grid_[(size_t)k];
    int bestJ = cands / 2;
    float bestS = -1e30f;
    const float* t = tgt_.data();
    for (int j = 0; j < cands; ++j) {
        const float* g = grid_.data() + j;
        float dot = 0.0f;
        for (int k = 0; k < m; ++k) dot += g[k] * t[k];
        const float sc = dot / std::sqrt(en);
        if (sc > bestS) { bestS = sc; bestJ = j; }
        en += g[m] * g[m] - g[0] * g[0];  // slide the window by one grid point
        if (en < 1e-3f) en = 1e-3f;
    }
    double best = base + (double)(bestJ * kDec) * ns;
    // refine at full resolution around the coarse winner (±3 frames)
    const double coarse = best;
    double bestR = bestS;
    for (int dlt = -kDec + 1; dlt < kDec; ++dlt) {
        if (dlt == 0) continue;
        const double c = coarse + (double)dlt * ns;
        float dot = 0.0f, e2 = 1e-3f;
        for (int k = 0; k < m; ++k) {
            const float x = mono(pcm, avail, c + (double)(k * kDec) * ns);
            dot += x * t[k];
            e2 += x * x;
        }
        const double sc = dot / std::sqrt(e2);
        if (sc > bestR) { bestR = sc; best = c; }
    }
    return best;
}

void KeyLock::advance(const int16_t* pcm, int64_t avail, double pos, double ns) {
    if (fresh_) {
        cur_ = pos;
        prev_ = -1.0;
        age_ = 0;
        fadeLen_ = hop_;
        fresh_ = false;
        restartPending_ = false;
    } else if (restartPending_) {
        // jump: the new grain starts exactly at the playhead now, short (5 ms) cross-fade from the old one
        prev_ = cur_ + (double)age_ * ns;  // where the old grain is now
        cur_ = pos;
        age_ = 0;
        fadeLen_ = std::max(32, hop_ / 4);
        restartPending_ = false;
    } else if (age_ >= hop_) {
        const double continuation = cur_ + (double)hop_ * ns;  // the old grain carries on from here
        prev_ = continuation;
        cur_ = bestStart(pcm, avail, pos, continuation, ns);
        age_ = 0;
        fadeLen_ = hop_;
    }
}

void KeyLock::process(const int16_t* pcm, int64_t avail, double pos, double ns, float& l, float& r) {
    advance(pcm, avail, pos, ns);
    float a, b;
    read(pcm, avail, cur_ + (double)age_ * ns, a, b);
    if (prev_ >= 0.0 && age_ < fadeLen_) {
        float pa, pb;
        read(pcm, avail, prev_ + (double)age_ * ns, pa, pb);
        const float w = fadeLen_ == hop_ ? fade_[(size_t)age_] : fade_[(size_t)((int64_t)age_ * hop_ / fadeLen_)];
        a = a * w + pa * (1.0f - w);
        b = b * w + pb * (1.0f - w);
    }
    l = a;
    r = b;
    ++age_;
}

void KeyLock::processLinked(const int16_t* guide, const int16_t* const* srcs, int count, int64_t avail, double pos, double ns,
                            float* outL, float* outR) {
    advance(guide, avail, pos, ns);
    const bool xf = prev_ >= 0.0 && age_ < fadeLen_;
    const float w = !xf ? 1.0f : fadeLen_ == hop_ ? fade_[(size_t)age_] : fade_[(size_t)((int64_t)age_ * hop_ / fadeLen_)];
    const double pc = cur_ + (double)age_ * ns, pp = prev_ + (double)age_ * ns;
    for (int s = 0; s < count; ++s) {
        float a, b;
        read(srcs[s], avail, pc, a, b);
        if (xf) {
            float pa, pb;
            read(srcs[s], avail, pp, pa, pb);
            a = a * w + pa * (1.0f - w);
            b = b * w + pb * (1.0f - w);
        }
        outL[s] = a;
        outR[s] = b;
    }
    ++age_;
}

}  // namespace fx
