// FX Studio — portable DSP primitives (no Android dependencies).
// Everything here is allocation-free after allocate()/prepare() and safe to use on the audio thread.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace fx {

constexpr float kPi = 3.14159265358979323846f;
constexpr float kTwoPi = 6.28318530717958647692f;

inline float clampf(float x, float lo, float hi) { return x < lo ? lo : (x > hi ? hi : x); }
inline float dbToGain(float db) { return std::pow(10.0f, db * 0.05f); }
inline float gainToDb(float g) { return 20.0f * std::log10(std::max(g, 1e-9f)); }
inline float lerpf(float a, float b, float t) { return a + (b - a) * t; }
inline float flushDenorm(float x) { return std::fabs(x) < 1e-15f ? 0.0f : x; }
inline float msToSamples(float ms, float sr) { return ms * 0.001f * sr; }

// Bounded Padé tanh approximation (monotonic, |y| <= 1).
inline float fastTanh(float x) {
    x = clampf(x, -4.97f, 4.97f);
    const float x2 = x * x;
    const float a = x * (135135.0f + x2 * (17325.0f + x2 * (378.0f + x2)));
    const float b = 135135.0f + x2 * (62370.0f + x2 * (3150.0f + x2 * 28.0f));
    return clampf(a / b, -1.0f, 1.0f);
}

// Exponential mapping used by "log" parameters (cutoffs, rates).
inline float expMap(float t, float lo, float hi) { return lo * std::pow(hi / lo, clampf(t, 0.0f, 1.0f)); }

// ---------------------------------------------------------------------------------------------
// Parameter smoothing (one-pole). Prevents zipper noise when the UI moves a control.
class Smoother {
public:
    void setup(float sampleRate, float timeMs) {
        coef_ = timeMs <= 0.0f ? 1.0f : 1.0f - std::exp(-1.0f / (0.001f * timeMs * sampleRate));
    }
    void setTarget(float t) { target_ = t; }
    void snap(float v) { cur_ = target_ = v; }
    float next() {
        const float d = target_ - cur_;
        if (std::fabs(d) < 1e-6f * (1.0f + std::fabs(target_))) {
            cur_ = target_;
        } else {
            // Float stagnation guard: with small coefficients cur += d*coef can stop changing
            // before reaching the target; in that case snap (the remaining step is inaudible).
            const float nc = cur_ + d * coef_;
            cur_ = (nc == cur_) ? target_ : nc;
        }
        return cur_;
    }
    float value() const { return cur_; }
    float target() const { return target_; }
    bool settled() const { return cur_ == target_; }

private:
    float cur_ = 0.0f, target_ = 0.0f, coef_ = 1.0f;
};

// ---------------------------------------------------------------------------------------------
// Deterministic RNG (xorshift32) — no allocation, no locks, reproducible in tests.
class Random {
public:
    explicit Random(uint32_t seed = 0x9E3779B9u) : s_(seed ? seed : 1u) {}
    uint32_t nextU32() {
        s_ ^= s_ << 13;
        s_ ^= s_ >> 17;
        s_ ^= s_ << 5;
        return s_;
    }
    float bipolar() { return (float)(nextU32() >> 8) * (2.0f / 16777216.0f) - 1.0f; }
    float unipolar() { return (float)(nextU32() >> 8) * (1.0f / 16777216.0f); }

private:
    uint32_t s_;
};

// ---------------------------------------------------------------------------------------------
// Circular delay line with fractional taps. tap(d) reads the sample written d samples ago
// (d = 1 is the most recent sample).
class DelayLine {
public:
    void allocate(int maxDelaySamples) {
        int n = 16;
        while (n < maxDelaySamples + 8) n <<= 1;
        buf_.assign((size_t)n, 0.0f);
        mask_ = n - 1;
        w_ = 0;
        maxDelay_ = (float)(n - 8);
    }
    void clear() { std::fill(buf_.begin(), buf_.end(), 0.0f); }
    float maxDelay() const { return maxDelay_; }

    void push(float x) {
        buf_[(size_t)w_] = x;
        w_ = (w_ + 1) & mask_;
    }
    float tapInt(int d) const { return buf_[(size_t)((w_ - d) & mask_)]; }
    float tapLinear(float d) const {
        d = clampf(d, 1.0f, maxDelay_);
        const int i = (int)d;
        const float f = d - (float)i;
        const float a = buf_[(size_t)((w_ - i) & mask_)];
        const float b = buf_[(size_t)((w_ - i - 1) & mask_)];
        return a + (b - a) * f;
    }
    // 4-point, 3rd-order Hermite interpolation (smoother for modulated delays / pitch).
    float tapHermite(float d) const {
        d = clampf(d, 2.0f, maxDelay_);
        const int i = (int)d;
        const float f = d - (float)i;
        const float xm1 = buf_[(size_t)((w_ - i + 1) & mask_)];
        const float x0 = buf_[(size_t)((w_ - i) & mask_)];
        const float x1 = buf_[(size_t)((w_ - i - 1) & mask_)];
        const float x2 = buf_[(size_t)((w_ - i - 2) & mask_)];
        const float c1 = 0.5f * (x1 - xm1);
        const float c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2;
        const float c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
        return ((c3 * f + c2) * f + c1) * f + x0;
    }

private:
    std::vector<float> buf_;
    int mask_ = 0;
    int w_ = 0;
    float maxDelay_ = 0.0f;
};

// ---------------------------------------------------------------------------------------------
// RBJ cookbook biquad, transposed direct form II.
struct Biquad {
    enum Type { LowPass, HighPass, BandPass, Notch, Peak, LowShelf, HighShelf, AllPass };
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
    float z1 = 0, z2 = 0;

    void set(Type t, float sr, float freq, float q, float gainDb = 0.0f) {
        freq = clampf(freq, 10.0f, 0.49f * sr);
        q = std::max(q, 0.05f);
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = kTwoPi * freq / sr;
        const float cw = std::cos(w0), sw = std::sin(w0);
        const float alpha = sw / (2.0f * q);
        float nb0, nb1, nb2, na0, na1, na2;
        switch (t) {
            case LowPass: nb0 = (1 - cw) / 2; nb1 = 1 - cw; nb2 = (1 - cw) / 2; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha; break;
            case HighPass: nb0 = (1 + cw) / 2; nb1 = -(1 + cw); nb2 = (1 + cw) / 2; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha; break;
            case BandPass: nb0 = alpha; nb1 = 0; nb2 = -alpha; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha; break;
            case Notch: nb0 = 1; nb1 = -2 * cw; nb2 = 1; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha; break;
            case Peak: nb0 = 1 + alpha * A; nb1 = -2 * cw; nb2 = 1 - alpha * A; na0 = 1 + alpha / A; na1 = -2 * cw; na2 = 1 - alpha / A; break;
            case LowShelf: {
                const float sq = 2 * std::sqrt(A) * alpha;
                nb0 = A * ((A + 1) - (A - 1) * cw + sq); nb1 = 2 * A * ((A - 1) - (A + 1) * cw); nb2 = A * ((A + 1) - (A - 1) * cw - sq);
                na0 = (A + 1) + (A - 1) * cw + sq; na1 = -2 * ((A - 1) + (A + 1) * cw); na2 = (A + 1) + (A - 1) * cw - sq;
                break;
            }
            case HighShelf: {
                const float sq = 2 * std::sqrt(A) * alpha;
                nb0 = A * ((A + 1) + (A - 1) * cw + sq); nb1 = -2 * A * ((A - 1) + (A + 1) * cw); nb2 = A * ((A + 1) + (A - 1) * cw - sq);
                na0 = (A + 1) - (A - 1) * cw + sq; na1 = 2 * ((A - 1) - (A + 1) * cw); na2 = (A + 1) - (A - 1) * cw - sq;
                break;
            }
            case AllPass:
            default: nb0 = 1 - alpha; nb1 = -2 * cw; nb2 = 1 + alpha; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha; break;
        }
        const float inv = 1.0f / na0;
        b0 = nb0 * inv; b1 = nb1 * inv; b2 = nb2 * inv; a1 = na1 * inv; a2 = na2 * inv;
    }
    float process(float x) {
        const float y = b0 * x + z1;
        z1 = flushDenorm(b1 * x - a1 * y + z2);
        z2 = flushDenorm(b2 * x - a2 * y);
        return y;
    }
    void reset() { z1 = z2 = 0.0f; }
};

// ---------------------------------------------------------------------------------------------
// Topology-preserving-transform state variable filter (Zavalishin / Simper).
// Stable under fast modulation, which makes it the core of wah, auto-filter, DJ filter, etc.
struct Svf {
    float g = 0, k = 1, a1 = 1, a2 = 0, a3 = 0;
    float ic1 = 0, ic2 = 0;
    float lp = 0, bp = 0, hp = 0;

    void set(float sr, float cutoff, float q) {
        cutoff = clampf(cutoff, 15.0f, 0.45f * sr);
        q = clampf(q, 0.3f, 40.0f);
        g = std::tan(kPi * cutoff / sr);
        k = 1.0f / q;
        a1 = 1.0f / (1.0f + g * (g + k));
        a2 = g * a1;
        a3 = g * a2;
    }
    void process(float v0) {
        const float v3 = v0 - ic2;
        const float v1 = a1 * ic1 + a2 * v3;
        const float v2 = ic2 + a2 * ic1 + a3 * v3;
        ic1 = flushDenorm(2.0f * v1 - ic1);
        ic2 = flushDenorm(2.0f * v2 - ic2);
        lp = v2;
        bp = v1;
        hp = v0 - k * v1 - v2;
    }
    float notch() const { return lp + hp; }
    void reset() { ic1 = ic2 = lp = bp = hp = 0.0f; }
};

// ---------------------------------------------------------------------------------------------
struct OnePole {
    float a = 0.0f, z = 0.0f;  // y = x*(1-a) + z*a
    void setCutoff(float sr, float hz) { a = std::exp(-kTwoPi * clampf(hz, 1.0f, 0.49f * sr) / sr); }
    float lowpass(float x) { z = flushDenorm(x * (1.0f - a) + z * a); return z; }
    float highpass(float x) { return x - lowpass(x); }
    void reset() { z = 0.0f; }
};

struct DcBlocker {
    float x1 = 0, y1 = 0, r = 0.995f;
    void setup(float sr) { r = 1.0f - (kTwoPi * 10.0f / sr); }
    float process(float x) {
        const float y = x - x1 + r * y1;
        x1 = x;
        y1 = flushDenorm(y);
        return y;
    }
    void reset() { x1 = y1 = 0.0f; }
};

// ---------------------------------------------------------------------------------------------
class Lfo {
public:
    enum Shape { Sine = 0, Triangle = 1, Square = 2, Saw = 3, RandomSmooth = 4 };
    void setRate(float sr, float hz) { inc_ = clampf(hz, 0.0f, 0.25f * sr) / sr; }
    void setPhase(float p) { phase_ = p - std::floor(p); }
    float phase() const { return phase_; }
    // Returns bipolar value in [-1, 1].
    float next(int shape) {
        float v;
        switch (shape) {
            case Triangle: v = 1.0f - 4.0f * std::fabs(phase_ - 0.5f); break;
            case Square: {
                // Slightly band-limited square to avoid clicks when used as a gain modulator.
                const float s = std::sin(kTwoPi * phase_);
                v = clampf(s * 6.0f, -1.0f, 1.0f);
                break;
            }
            case Saw: v = 2.0f * phase_ - 1.0f; break;
            case RandomSmooth: {
                const float t = phase_;
                const float sm = t * t * (3.0f - 2.0f * t);
                v = lerpf(rPrev_, rNext_, sm);
                break;
            }
            case Sine:
            default: v = std::sin(kTwoPi * phase_); break;
        }
        phase_ += inc_;
        if (phase_ >= 1.0f) {
            phase_ -= 1.0f;
            rPrev_ = rNext_;
            rNext_ = rng_.bipolar();
        }
        return v;
    }

private:
    float phase_ = 0.0f, inc_ = 0.0f;
    float rPrev_ = 0.0f, rNext_ = 0.0f;
    Random rng_{0x1234567u};
};

// ---------------------------------------------------------------------------------------------
class EnvelopeFollower {
public:
    void setup(float sr, float attackMs, float releaseMs) {
        att_ = std::exp(-1.0f / (0.001f * std::max(attackMs, 0.01f) * sr));
        rel_ = std::exp(-1.0f / (0.001f * std::max(releaseMs, 0.01f) * sr));
    }
    float process(float x) {
        const float a = std::fabs(x);
        const float c = a > env_ ? att_ : rel_;
        env_ = flushDenorm(a + (env_ - a) * c);
        return env_;
    }
    float value() const { return env_; }
    void reset() { env_ = 0.0f; }

private:
    float att_ = 0.0f, rel_ = 0.0f, env_ = 0.0f;
};

// Schroeder all-pass diffuser (used by reverbs and spring dispersion).
class AllpassDiffuser {
public:
    void allocate(int maxDelay) { d_.allocate(maxDelay); }
    void clear() { d_.clear(); }
    void setDelay(float samples) { delay_ = std::max(1.0f, samples); }
    float process(float x, float g) {
        const float v = d_.tapLinear(delay_);
        const float u = x + g * v;
        d_.push(flushDenorm(u));
        return v - g * u;
    }

private:
    DelayLine d_;
    float delay_ = 1.0f;
};

// ---------------------------------------------------------------------------------------------
// Delay-line pitch shifter: two crossfaded taps sweeping through a window (Hann crossfade).
// Real-time, low CPU, constant latency ~ window/2. Quality is typical of "harmonizer" pedals.
class PitchShifter {
public:
    void prepare(float sr, float maxWindowMs = 120.0f) {
        sr_ = sr;
        d_.allocate((int)msToSamples(maxWindowMs, sr) + 16);
        maxWindow_ = msToSamples(maxWindowMs, sr);
        setWindowMs(60.0f);
    }
    void clear() { d_.clear(); phase_ = 0.0f; }
    void setRatio(float r) { ratio_ = clampf(r, 0.25f, 4.0f); }
    void setWindowMs(float ms) { window_ = clampf(msToSamples(ms, sr_), 64.0f, maxWindow_); }
    float process(float x) {
        d_.push(x);
        phase_ += (1.0f - ratio_) / window_;
        phase_ -= std::floor(phase_);
        float p2 = phase_ + 0.5f;
        if (p2 >= 1.0f) p2 -= 1.0f;
        const float g1 = 0.5f - 0.5f * std::cos(kTwoPi * phase_);
        const float g2 = 1.0f - g1;
        return d_.tapHermite(2.0f + phase_ * window_) * g1 + d_.tapHermite(2.0f + p2 * window_) * g2;
    }

private:
    DelayLine d_;
    float sr_ = 48000.0f, window_ = 2048.0f, maxWindow_ = 4096.0f, ratio_ = 1.0f, phase_ = 0.0f;
};

// ---------------------------------------------------------------------------------------------
// IIR Hilbert transformer (two all-pass chains with ~90° phase difference, 20 Hz–20 kHz).
// Coefficients by Olli Niemitalo.
class Hilbert {
public:
    void reset() {
        for (auto& s : st_) s = Section{};
        delayed_ = 0.0f;
    }
    // Outputs analytic pair (re, im).
    void process(float x, float& re, float& im) {
        static const float ca[4] = {0.6923878f, 0.9360654322959f, 0.9882295226860f, 0.9987488452737f};
        static const float cb[4] = {0.4021921162426f, 0.8561710882420f, 0.9722909545651f, 0.9952884791278f};
        float a = x, b = x;
        for (int i = 0; i < 4; ++i) a = st_[i].process(a, ca[i] * ca[i]);
        for (int i = 0; i < 4; ++i) b = st_[4 + i].process(b, cb[i] * cb[i]);
        re = delayed_;
        delayed_ = a;
        im = b;
    }

private:
    struct Section {
        float x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        float process(float x, float a2) {
            const float y = a2 * (x + y2) - x2;
            x2 = x1; x1 = x;
            y2 = y1; y1 = flushDenorm(y);
            return y;
        }
    };
    Section st_[8];
    float delayed_ = 0.0f;
};

// ---------------------------------------------------------------------------------------------
// Minimal in-place radix-2 complex FFT (size fixed at prepare time, twiddles precomputed).
class Fft {
public:
    void prepare(int n) {
        n_ = n;
        cosT_.resize((size_t)n / 2);
        sinT_.resize((size_t)n / 2);
        for (int i = 0; i < n / 2; ++i) {
            cosT_[(size_t)i] = std::cos(kTwoPi * (float)i / (float)n);
            sinT_[(size_t)i] = -std::sin(kTwoPi * (float)i / (float)n);
        }
        rev_.resize((size_t)n);
        int bits = 0;
        while ((1 << bits) < n) ++bits;
        for (int i = 0; i < n; ++i) {
            int r = 0;
            for (int b = 0; b < bits; ++b) r |= ((i >> b) & 1) << (bits - 1 - b);
            rev_[(size_t)i] = r;
        }
    }
    int size() const { return n_; }
    void transform(float* re, float* im, bool inverse) const {
        for (int i = 0; i < n_; ++i) {
            const int j = rev_[(size_t)i];
            if (j > i) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); }
        }
        for (int len = 2; len <= n_; len <<= 1) {
            const int half = len >> 1;
            const int step = n_ / len;
            for (int i = 0; i < n_; i += len) {
                for (int k = 0; k < half; ++k) {
                    const float wr = cosT_[(size_t)(k * step)];
                    const float wi = inverse ? -sinT_[(size_t)(k * step)] : sinT_[(size_t)(k * step)];
                    const int a = i + k, b = a + half;
                    const float tr = re[b] * wr - im[b] * wi;
                    const float ti = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr; im[a] += ti;
                }
            }
        }
        if (inverse) {
            const float s = 1.0f / (float)n_;
            for (int i = 0; i < n_; ++i) { re[i] *= s; im[i] *= s; }
        }
    }

private:
    int n_ = 0;
    std::vector<float> cosT_, sinT_;
    std::vector<int> rev_;
};

// ---------------------------------------------------------------------------------------------
// 8-line feedback delay network reverb with input diffusion, per-line damping, modulation and
// pre-delay. Different "rooms" are built by changing size, decay, damping, diffusion, modulation.
class FdnReverb {
public:
    static constexpr int N = 8;

    void prepare(float sr, float maxScale, float maxPredelayMs) {
        sr_ = sr;
        maxScale_ = maxScale;
        for (int i = 0; i < N; ++i) lines_[i].allocate((int)(msToSamples(kBaseMs[i], sr) * maxScale) + 64);
        for (int i = 0; i < 4; ++i) {
            diffL_[i].allocate((int)msToSamples(kDiffMs[i] * 1.5f, sr) + 8);
            diffR_[i].allocate((int)msToSamples(kDiffMs[i] * 1.5f, sr) + 8);
        }
        preL_.allocate((int)msToSamples(maxPredelayMs, sr) + 8);
        preR_.allocate((int)msToSamples(maxPredelayMs, sr) + 8);
        sizeSm_.setup(sr, 120.0f);
        sizeSm_.snap(0.5f);
        for (int i = 0; i < N; ++i) lfo_[i].setPhase((float)i / (float)N);
        set(0.5f, 2.0f, 0.5f, 0.7f, 0.2f, 0.0f);
        clear();
    }
    void clear() {
        for (auto& l : lines_) l.clear();
        for (int i = 0; i < 4; ++i) { diffL_[i].clear(); diffR_[i].clear(); }
        preL_.clear(); preR_.clear();
        for (auto& d : damp_) d.reset();
        for (auto& f : fb_) f = 0.0f;
    }
    // size 0..1, rt60 seconds, damping 0..1, diffusion 0..1, modulation 0..1, predelay ms
    void set(float size, float rt60, float damping, float diffusion, float modulation, float predelayMs) {
        sizeSm_.setTarget(clampf(size, 0.0f, 1.0f));
        rt60_ = clampf(rt60, 0.05f, 60.0f);
        dampCoef_ = clampf(damping, 0.0f, 1.0f) * 0.9f;
        diffG_ = 0.45f + 0.3f * clampf(diffusion, 0.0f, 1.0f);
        modDepth_ = clampf(modulation, 0.0f, 1.0f) * msToSamples(1.2f, sr_);
        for (int i = 0; i < N; ++i) lfo_[i].setRate(sr_, 0.13f + 0.07f * (float)i);
        predelay_ = clampf(msToSamples(predelayMs, sr_), 1.0f, preL_.maxDelay());
        for (int i = 0; i < 4; ++i) {
            diffL_[i].setDelay(msToSamples(kDiffMs[i], sr_));
            diffR_[i].setDelay(msToSamples(kDiffMs[i] * 1.13f, sr_));
        }
        recomputeGains();
    }
    // Wet-only stereo output.
    void tick(float inL, float inR, float& outL, float& outR) {
        if (!sizeSm_.settled()) {
            sizeSm_.next();
            if ((++gainCounter_ & 63) == 0) recomputeGains();
        }
        preL_.push(inL);
        preR_.push(inR);
        float l = preL_.tapInt((int)predelay_);
        float r = preR_.tapInt((int)predelay_);
        for (int i = 0; i < 4; ++i) {
            l = diffL_[i].process(l, diffG_);
            r = diffR_[i].process(r, diffG_);
        }
        const float scale = currentScale();
        float sum = 0.0f;
        float o[N];
        for (int i = 0; i < N; ++i) {
            float d = msToSamples(kBaseMs[i], sr_) * scale;
            if (modDepth_ > 0.0f && i < 4) d += modDepth_ * (1.0f + lfo_[i].next(Lfo::Sine));
            o[i] = lines_[i].tapLinear(d);
            sum += o[i];
        }
        const float h = sum * (2.0f / (float)N);
        outL = 0.0f;
        outR = 0.0f;
        for (int i = 0; i < N; ++i) {
            outL += o[i] * kOutL[i];
            outR += o[i] * kOutR[i];
            float v = (o[i] - h) * gains_[i];
            v = damp_[i].z = flushDenorm(v * (1.0f - dampCoef_) + damp_[i].z * dampCoef_);
            const float in = (i & 1) ? r : l;
            lines_[i].push(v + in * 0.35f);
        }
        outL *= 0.35f;
        outR *= 0.35f;
    }

private:
    float currentScale() const { return 0.25f + sizeSm_.value() * (maxScale_ - 0.25f); }
    void recomputeGains() {
        const float scale = currentScale();
        for (int i = 0; i < N; ++i) {
            const float len = msToSamples(kBaseMs[i], sr_) * scale;
            gains_[i] = std::pow(10.0f, -3.0f * len / (rt60_ * sr_));
        }
    }
    static constexpr float kBaseMs[N] = {29.7f, 37.1f, 41.1f, 43.7f, 53.3f, 59.9f, 67.7f, 73.1f};
    static constexpr float kDiffMs[4] = {4.77f, 3.59f, 12.73f, 9.31f};
    static constexpr float kOutL[N] = {1, -1, 1, -1, 1, -1, 1, -1};
    static constexpr float kOutR[N] = {1, 1, -1, -1, 1, 1, -1, -1};

    float sr_ = 48000.0f, maxScale_ = 2.0f;
    DelayLine lines_[N];
    OnePole damp_[N];
    Lfo lfo_[N];
    AllpassDiffuser diffL_[4], diffR_[4];
    DelayLine preL_, preR_;
    Smoother sizeSm_;
    float gains_[N] = {};
    float fb_[N] = {};
    float rt60_ = 2.0f, dampCoef_ = 0.3f, diffG_ = 0.6f, modDepth_ = 0.0f, predelay_ = 1.0f;
    uint32_t gainCounter_ = 0;
};

// ---------------------------------------------------------------------------------------------
// First-order anti-derivative anti-aliasing (ADAA) waveshapers. They drastically reduce aliasing
// of hard non-linearities without oversampling, which keeps CPU low on mid-range phones.
class AdaaTanh {
public:
    float process(float x) {
        // F(x) = log(cosh(x)), computed in a numerically safe way.
        const float F = logCosh(x);
        float y;
        const float dx = x - x1_;
        if (std::fabs(dx) < 1e-4f) y = fastTanh(0.5f * (x + x1_));
        else y = (F - F1_) / dx;
        x1_ = x;
        F1_ = F;
        return clampf(y, -1.0f, 1.0f);
    }
    void reset() { x1_ = F1_ = 0.0f; }

private:
    static float logCosh(float x) {
        const float a = std::fabs(x);
        return a + std::log1p(std::exp(-2.0f * a)) - 0.69314718f;
    }
    float x1_ = 0.0f, F1_ = 0.0f;
};

class AdaaHardClip {
public:
    float process(float x) {
        const float F = antideriv(x);
        float y;
        const float dx = x - x1_;
        if (std::fabs(dx) < 1e-4f) y = clampf(0.5f * (x + x1_), -1.0f, 1.0f);
        else y = (F - F1_) / dx;
        x1_ = x;
        F1_ = F;
        return clampf(y, -1.0f, 1.0f);
    }
    void reset() { x1_ = F1_ = 0.0f; }

private:
    static float antideriv(float x) {
        const float a = std::fabs(x);
        return a <= 1.0f ? 0.5f * x * x : a - 0.5f;
    }
    float x1_ = 0.0f, F1_ = 0.0f;
};

}  // namespace fx
