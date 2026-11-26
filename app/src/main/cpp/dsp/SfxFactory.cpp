#include "SfxFactory.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <functional>

#include "DjPerformance.h"
#include "DrumSynth.h"
#include "DspCore.h"

namespace fx {

namespace {
constexpr double P2 = 6.283185307179586;

struct R {
    float sr;
    std::vector<float>& o;
    int n;
    uint32_t seed = 12345;
    R(float s, std::vector<float>& out, float seconds) : sr(s), o(out), n((int)(seconds * s)) { o.assign((size_t)n * 2, 0.0f); }
    float noise() { seed = seed * 1664525u + 1013904223u; return (float)(seed >> 8) / 8388608.0f - 1.0f; }
    void add(int i, float l, float r) { if (i >= 0 && i < n) { o[(size_t)i * 2] += l; o[(size_t)i * 2 + 1] += r; } }
    void addM(int i, float v, float pan = 0.0f) { add(i, v * (1.0f - std::max(0.0f, pan)), v * (1.0f + std::min(0.0f, pan))); }
    float t(int i) const { return (float)i / sr; }
};

inline float sawf(double ph) { return (float)(2.0 * (ph - std::floor(ph)) - 1.0); }
inline float sqrf(double ph) { return ph - std::floor(ph) < 0.5 ? 1.0f : -1.0f; }
inline float softclip(float x) { return std::tanh(x); }
inline float envAD(float t, float a, float d) { return t < a ? t / std::max(1e-5f, a) : std::exp(-(t - a) / std::max(1e-5f, d)); }

void normalize(std::vector<float>& v, float peak = 0.891f) {
    float m = 0.0f;
    for (float& x : v) { if (!std::isfinite(x)) x = 0.0f; m = std::max(m, std::fabs(x)); }
    if (m > 1e-6f) for (float& x : v) x *= peak / m;
}
// RMS (dBFS) of the part of a sound that is actually sounding: 50 ms windows within 30 dB of the loudest one. This is what the ear
// compares with a mastered track; every sound used to be peak-normalised to -1 dBFS, which left the transient ones (clicks, whips,
// mechanics, risers: crest factor of 20+ dB) 10-15 dB quieter than the sirens.
float activeRmsDb(const std::vector<float>& v, float sr) {
    const int n = (int)v.size() / 2;
    const int w = std::max(1, (int)(0.05f * sr));
    std::vector<double> e;
    double mx = 0.0;
    for (int s0 = 0; s0 + w <= n; s0 += w) {
        double acc = 0.0;
        for (int k = s0; k < s0 + w; ++k) { const double a = v[(size_t)k * 2], b = v[(size_t)k * 2 + 1]; acc += 0.5 * (a * a + b * b); }
        e.push_back(acc / w);
        mx = std::max(mx, e.back());
    }
    double sum = 0.0; int cnt = 0;
    for (double x : e) if (x > mx * 1e-3) { sum += x; ++cnt; }
    return cnt ? (float)(10.0 * std::log10(sum / cnt + 1e-12)) : -120.0f;
}

// Look-ahead peak limiter (offline, so no latency): the gain curve is the sliding minimum of the required gain over +-W samples,
// smoothed by a moving average of the same width. That keeps every peak at or under [ceiling] (the average of a minimum-filtered
// curve cannot be above the requirement at any sample inside the window) while the gain moves smoothly over ~4 ms: no clipping and
// no hard-clip distortion.
void limitLookahead(std::vector<float>& v, float sr, float ceiling) {
    const int n = (int)v.size() / 2;
    if (n < 4) return;
    const int W = std::max(1, (int)(0.004f * sr));
    std::vector<float> req((size_t)n), mn((size_t)n);
    for (int i = 0; i < n; ++i) {
        const float a = std::max(std::fabs(v[(size_t)i * 2]), std::fabs(v[(size_t)i * 2 + 1]));
        req[(size_t)i] = a > ceiling ? ceiling / a : 1.0f;
    }
    std::vector<int> dq((size_t)n);  // monotonic deque of indices (ascending req)
    int head = 0, tail = 0;
    int next = 0;
    for (int i = 0; i < n; ++i) {
        const int hi = std::min(n - 1, i + W);
        while (next <= hi) {
            while (tail > head && req[(size_t)dq[(size_t)tail - 1]] >= req[(size_t)next]) --tail;
            dq[(size_t)tail++] = next++;
        }
        while (dq[(size_t)head] < i - W) ++head;
        mn[(size_t)i] = req[(size_t)dq[(size_t)head]];
    }
    // moving average of width 2W+1 (edges: the window is clipped and renormalised)
    std::vector<double> pre((size_t)n + 1, 0.0);
    for (int i = 0; i < n; ++i) pre[(size_t)i + 1] = pre[(size_t)i] + mn[(size_t)i];
    for (int i = 0; i < n; ++i) {
        const int lo = std::max(0, i - W), hi = std::min(n - 1, i + W);
        const float g = (float)((pre[(size_t)hi + 1] - pre[(size_t)lo]) / (double)(hi - lo + 1));
        v[(size_t)i * 2] *= g;
        v[(size_t)i * 2 + 1] *= g;
    }
}

// Loudness match: raises quiet (transient) sounds towards [targetDb] active RMS with a peak ceiling at -1 dBFS (0.891), by at most
// [maxBoostDb]. Sounds that are already loud (sirens, alarm, whistles) are left as they were. Iterates because the limiter takes
// back part of the boost on sounds with big peaks.
void matchLoudness(std::vector<float>& v, float sr, float targetDb = -13.0f, float maxBoostDb = 18.0f, float ceiling = 0.891f) {
    const float base = activeRmsDb(v, sr);
    if (!(base < targetDb)) return;
    const std::vector<float> src = v;
    float boost = std::min(maxBoostDb, targetDb - base);
    for (int it = 0; it < 6; ++it) {
        v = src;
        const float g = std::pow(10.0f, boost / 20.0f);
        for (float& x : v) x *= g;
        limitLookahead(v, sr, ceiling);
        const float got = activeRmsDb(v, sr);
        if (got >= targetDb - 0.5f || boost >= maxBoostDb - 1e-3f) break;
        boost = std::min(maxBoostDb, boost + (targetDb - got));
    }
    normalize(v, ceiling);  // peak back exactly at the ceiling (the limiter leaves it a hair under)
}

void fades(std::vector<float>& v, float sr, float inMs, float outMs) {
    const int n = (int)v.size() / 2;
    const int a = std::min(n / 2, (int)(inMs * 0.001f * sr)), b = std::min(n / 2, (int)(outMs * 0.001f * sr));
    for (int i = 0; i < a; ++i) { const float g = (float)i / a; v[(size_t)i * 2] *= g; v[(size_t)i * 2 + 1] *= g; }
    for (int i = 0; i < b; ++i) { const float g = (float)i / b; const size_t k = (size_t)(n - 1 - i); v[k * 2] *= g; v[k * 2 + 1] *= g; }
}
void reverseBuf(std::vector<float>& v) {
    const int n = (int)v.size() / 2;
    for (int i = 0; i < n / 2; ++i) { std::swap(v[(size_t)i * 2], v[(size_t)(n - 1 - i) * 2]); std::swap(v[(size_t)i * 2 + 1], v[(size_t)(n - 1 - i) * 2 + 1]); }
}
// Adds a reverb (the DJ tail reverb, offline) with a wet amount; the buffer should have room for the tail.
void reverb(std::vector<float>& v, float sr, float wet) {
    TailFx t;
    t.prepare(sr);
    t.start(TailFx::kReverb, 0.5);
    const int n = (int)v.size() / 2;
    std::vector<float> l(256), r(256), ol(256), orr(256);
    for (int off = 0; off < n; off += 256) {
        const int c = std::min(256, n - off);
        for (int i = 0; i < c; ++i) { l[(size_t)i] = v[(size_t)(off + i) * 2]; r[(size_t)i] = v[(size_t)(off + i) * 2 + 1]; ol[(size_t)i] = orr[(size_t)i] = 0.0f; }
        t.process(l.data(), r.data(), 1.0f, ol.data(), orr.data(), c);
        for (int i = 0; i < c; ++i) { v[(size_t)(off + i) * 2] += ol[(size_t)i] * wet; v[(size_t)(off + i) * 2 + 1] += orr[(size_t)i] * wet; }
    }
}
void echo(std::vector<float>& v, float sr, float delaySec, float fb, float wet) {
    const int n = (int)v.size() / 2, d = std::max(1, (int)(delaySec * sr));
    std::vector<float> y(v);
    for (int i = d; i < n; ++i) for (int c = 0; c < 2; ++c) y[(size_t)i * 2 + c] += y[(size_t)(i - d) * 2 + (1 - c)] * fb;
    for (size_t i = 0; i < v.size(); ++i) v[i] = v[i] * (1.0f - wet) + y[i] * wet + v[i] * wet * 0.0f;
}
// Resamples (pitch × ratio, length / ratio) in place.
void repitch(std::vector<float>& v, double ratio) {
    const int n = (int)v.size() / 2;
    const int m = std::max(2, (int)(n / ratio));
    std::vector<float> o((size_t)m * 2);
    for (int i = 0; i < m; ++i) {
        const double p = i * ratio;
        const int k = std::min(n - 2, (int)p);
        const float f = (float)(p - k);
        for (int c = 0; c < 2; ++c) o[(size_t)i * 2 + c] = v[(size_t)k * 2 + c] * (1 - f) + v[(size_t)(k + 1) * 2 + c] * f;
    }
    v.swap(o);
}
void drumHit(R& r, const char* id, float at, float vel, float pitch = 1.0f, float pan = 0.0f) {
    const int idx = findDrum(id);
    if (idx < 0) return;
    DrumVoice dv;
    dv.prepare(r.sr);
    DrumHit h;
    h.recipe = idx; h.velocity = vel; h.brightness = 0.5f + 0.5f * vel; h.pitch = pitch; h.seed = r.seed++;
    dv.start(h);
    float l[256], rr[256];
    int pos = (int)(at * r.sr);
    for (int k = 0; k < 200; ++k) {
        std::fill(l, l + 256, 0.0f); std::fill(rr, rr + 256, 0.0f);
        const bool more = dv.render(l, rr, 256);
        for (int i = 0; i < 256; ++i) r.add(pos + i, l[i] * (1.0f - std::max(0.0f, pan)), rr[i] * (1.0f + std::min(0.0f, pan)));
        pos += 256;
        if (!more || pos >= r.n) break;
    }
}
// modal metal: inharmonic partials
void modal(R& r, float at, float f0, const float* ratios, int count, float decay, float amp, float pan = 0.0f) {
    const int s = (int)(at * r.sr);
    for (int i = 0; i < r.n - s; ++i) {
        const float t = r.t(i);
        float v = 0.0f;
        for (int k = 0; k < count; ++k) v += std::sin((float)P2 * f0 * ratios[k] * t) * std::exp(-t / (decay / (1.0f + 0.35f * k))) / (1.0f + k * 0.5f);
        if (t > decay * 6) break;
        r.addM(s + i, v * amp, pan);
    }
}
void click(R& r, float at, float amp, float hp, float ms) {
    Biquad b; b.set(Biquad::HighPass, r.sr, hp, 0.9f);
    const int s = (int)(at * r.sr), len = (int)(ms * 0.001f * r.sr) * 4;
    for (int i = 0; i < len; ++i) { const float e = std::exp(-(float)i / (ms * 0.001f * r.sr)); r.addM(s + i, b.process(r.noise()) * e * amp); }
}
// formant voice: vowel path (a e i o u) and pitch path over [0,1]
const float kF[5][3] = {{800, 1150, 2900}, {400, 1700, 2600}, {300, 2200, 3000}, {450, 800, 2830}, {325, 700, 2530}};
void voice(R& r, float at, float dur, const std::function<float(float)>& f0, int v0, int v1, float amp, float breath = 0.05f, float rasp = 0.0f) {
    Biquad bp[3];
    double ph = 0.0;
    const int s = (int)(at * r.sr), len = (int)(dur * r.sr);
    for (int i = 0; i < len; ++i) {
        const float u = (float)i / len;
        if ((i & 31) == 0) for (int k = 0; k < 3; ++k) bp[k].set(Biquad::BandPass, r.sr, kF[v0][k] + (kF[v1][k] - kF[v0][k]) * u, 5.0f + k * 2.0f);
        const float f = f0(u) * (1.0f + 0.012f * std::sin((float)P2 * 5.5f * r.t(i))) * (1.0f + rasp * 0.03f * r.noise());
        ph += f / r.sr;
        const float g = sawf(ph) + breath * r.noise();
        const float y = bp[0].process(g) + 0.7f * bp[1].process(g) + 0.3f * bp[2].process(g);
        const float e = std::min(1.0f, u / 0.04f) * std::min(1.0f, (1.0f - u) / 0.15f);
        r.addM(s + i, softclip(y * (1.0f + rasp)) * e * amp);
    }
}
// brass-like stab: saws + opening low-pass + formant
void brass(R& r, float at, float dur, float hz, float amp, float bright = 1.0f, float slide = 0.0f, float pan = 0.0f) {
    Svf lp;
    double p1 = 0, p2 = 0, p3 = 0;
    const int s = (int)(at * r.sr), len = (int)(dur * r.sr);
    Biquad fm; fm.set(Biquad::Peak, r.sr, 1200.0f, 1.2f, 6.0f);
    for (int i = 0; i < len; ++i) {
        const float t = r.t(i), u = (float)i / len;
        const float f = hz * (1.0f + slide * std::exp(-t * 18.0f)) * (1.0f + 0.006f * std::sin((float)P2 * 6.0f * t) * std::min(1.0f, t * 4));
        p1 += f / r.sr; p2 += f * 1.004 / r.sr; p3 += f * 0.996 / r.sr;
        const float x = (sawf(p1) + sawf(p2) + sawf(p3)) / 3.0f;
        if ((i & 15) == 0) lp.set(r.sr, std::min(12000.0f, 400.0f + 5000.0f * bright * std::min(1.0f, t / 0.05f) * (0.6f + 0.4f * (1 - u))), 0.9f);
        lp.process(x);
        const float e = std::min(1.0f, t / 0.015f) * std::min(1.0f, (1.0f - u) / 0.12f);
        r.addM(s + i, fm.process(lp.lp) * e * amp, pan);
    }
}
// engine: combustion pulses at rpm(u)
void engine(R& r, float at, float dur, const std::function<float(float)>& hz, float amp, float rasp, float pan0 = 0, float pan1 = 0,
            const std::function<float(float)>& gain = nullptr) {
    double ph = 0;
    Svf lp;
    const int s = (int)(at * r.sr), len = (int)(dur * r.sr);
    for (int i = 0; i < len; ++i) {
        const float u = (float)i / len;
        const float f = hz(u);
        ph += f / r.sr;
        const float frac = (float)(ph - std::floor(ph));
        const float pulse = std::exp(-frac * 9.0f) * (1.0f + rasp * 0.4f * r.noise()) - 0.25f;
        const float x = pulse + 0.4f * std::sin((float)P2 * (float)ph * 0.5f) + rasp * 0.15f * r.noise();
        if ((i & 31) == 0) lp.set(r.sr, 300.0f + f * 18.0f, 0.8f);
        lp.process(softclip(x * 1.6f));
        const float e = std::min(1.0f, u / 0.03f) * std::min(1.0f, (1.0f - u) / 0.08f) * (gain ? gain(u) : 1.0f);
        r.addM(s + i, lp.lp * e * amp, pan0 + (pan1 - pan0) * u);
    }
}

using Fn = std::function<void(R&)>;
struct Recipe { SfxInfo info; float seconds; Fn fn; float reverbWet; };

void whip(R& r, float at, float pitch, float amp) {
    // whoosh (the lash travelling) + crack (supersonic tip): broadband transient with a 3–4 kHz ring
    Svf w;
    const int s = (int)(at * r.sr), wl = (int)(0.12f * r.sr / pitch);
    for (int i = 0; i < wl; ++i) {
        const float u = (float)i / wl;
        if ((i & 15) == 0) w.set(r.sr, (500.0f + 3500.0f * u * u) * pitch, 1.5f);
        w.process(r.noise());
        r.addM(s + i, w.bp * u * u * 0.35f * amp, -0.3f + 0.6f * u);
    }
    const int c = s + wl;
    Biquad hp; hp.set(Biquad::HighPass, r.sr, 1500.0f * pitch, 0.7f);
    Biquad ring; ring.set(Biquad::BandPass, r.sr, 3600.0f * pitch, 6.0f);
    for (int i = 0; i < (int)(0.25f * r.sr); ++i) {
        const float t = r.t(i);
        const float x = r.noise() * (std::exp(-t / 0.004f) + 0.15f * std::exp(-t / 0.03f));
        const float y = hp.process(x) * 1.2f + ring.process(x) * 2.5f;
        r.addM(c + i, softclip(y * 2.0f) * amp);
    }
}
void impactLow(R& r, float at, float amp, float f0 = 110.0f) {
    double ph = 0;
    Svf lp;
    const int s = (int)(at * r.sr);
    for (int i = 0; i < r.n - s; ++i) {
        const float t = r.t(i);
        ph += (35.0f + f0 * std::exp(-t * 9.0f)) / r.sr;
        const float boom = std::sin((float)(P2 * ph)) * std::exp(-t / 0.7f);
        if ((i & 15) == 0) lp.set(r.sr, 200.0f + 4000.0f * std::exp(-t * 20.0f), 0.7f);
        lp.process(r.noise());
        r.addM(s + i, softclip((boom * 1.4f + lp.lp * std::exp(-t / 0.05f) * 0.8f) * 1.5f) * amp);
    }
}
void shot(R& r, float at, float amp, float pan = 0.0f) {
    // stylised "pow": sharp noise transient, low body thump, tiny metallic ring
    Svf b;
    const int s = (int)(at * r.sr);
    double ph = 0;
    for (int i = 0; i < (int)(0.5f * r.sr); ++i) {
        const float t = r.t(i);
        if ((i & 15) == 0) b.set(r.sr, 600.0f + 5000.0f * std::exp(-t * 40.0f), 0.8f);
        b.process(r.noise());
        ph += (60.0f + 140.0f * std::exp(-t * 60.0f)) / r.sr;
        const float x = b.lp * std::exp(-t / 0.03f) * 1.5f + std::sin((float)(P2 * ph)) * std::exp(-t / 0.08f);
        r.addM(s + i, softclip(x * 3.0f) * amp, pan);
    }
}
void siren(R& r, const std::function<float(float)>& hz, float amp, bool square = false) {
    double ph = 0;
    Svf lp;
    for (int i = 0; i < r.n; ++i) {
        const float u = (float)i / r.n, t = r.t(i);
        ph += hz(t) / r.sr;
        const float x = square ? sqrf(ph) * 0.6f : (sawf(ph) * 0.5f + std::sin((float)(P2 * ph)) * 0.5f);
        if ((i & 31) == 0) lp.set(r.sr, 3500.0f, 0.7f);
        lp.process(x);
        const float e = std::min(1.0f, u / 0.02f) * std::min(1.0f, (1.0f - u) / 0.05f);
        r.addM(i, lp.lp * e * amp);
    }
}
void airHorn(R& r, float at, float dur, float amp) {
    // the reggae / baile air horn: a detuned cluster around 400 Hz through a horn formant, with a pitch scoop
    const float hz[4] = {392.0f, 466.2f, 587.3f, 349.2f};
    for (int k = 0; k < 4; ++k) brass(r, at, dur, hz[k], amp * (k == 3 ? 0.5f : 0.8f), 1.3f, -0.06f, (k - 1.5f) * 0.25f);
}
void bubble(R& r, float at, float f0, float amp) {
    const int s = (int)(at * r.sr);
    double ph = 0;
    for (int i = 0; i < (int)(0.09f * r.sr); ++i) {
        const float t = r.t(i);
        ph += f0 * (1.0f + 3.0f * t / 0.09f) / r.sr;  // rising pitch: a bubble popping
        r.addM(s + i, std::sin((float)(P2 * ph)) * std::exp(-t / 0.03f) * amp);
    }
}
void blip(R& r, float at, float f0, float f1, float dur, float amp, float pan = 0.0f) {
    const int s = (int)(at * r.sr), len = (int)(dur * r.sr);
    double ph = 0;
    for (int i = 0; i < len; ++i) {
        const float u = (float)i / len;
        ph += (f0 * std::pow(f1 / f0, std::min(1.0f, u * 3.0f))) / r.sr;
        r.addM(s + i, (std::sin((float)(P2 * ph)) + 0.25f * sqrf(ph)) * std::min(1.0f, u / 0.02f) * std::exp(-u * 3.0f) * amp, pan);
    }
}
void sweep(R& r, float f0, float f1, float amp, bool noise, float q = 3.0f) {
    Svf f;
    double ph = 0, ph2 = 0;
    for (int i = 0; i < r.n; ++i) {
        const float u = (float)i / r.n;
        const float fc = f0 * std::pow(f1 / f0, u);
        if ((i & 15) == 0) f.set(r.sr, fc, q);
        ph += fc * 0.25f / r.sr; ph2 += fc * 0.2505f / r.sr;
        f.process(noise ? r.noise() : (sawf(ph) + sawf(ph2)) * 0.5f);
        const float e = f1 > f0 ? u * u : (1 - u) * (1 - u);
        r.addM(i, f.bp * e * amp, std::sin((float)P2 * u * 2.0f) * 0.4f);
    }
}

const std::vector<Recipe>& recipes() {
    static const std::vector<Recipe> v = [] {
        std::vector<Recipe> x;
        auto add = [&](const char* id, const char* name, const char* cat, float beats, float secs, Fn fn, float wet = 0.0f) {
            x.push_back({{id, name, cat, beats}, secs, std::move(fn), wet});
        };
        const float ratiosMetal[5] = {1.0f, 2.76f, 5.40f, 8.93f, 13.34f};
        const float ratiosBell[5] = {1.0f, 2.0f, 2.4f, 3.0f, 4.5f};
        // ---------------------------------------------------------------- whips & impacts
        add("whip_crack", "Chicote", "whips_impacts", 0, 0.6f, [](R& r) { whip(r, 0.0f, 1.0f, 1.0f); });
        add("whip_reverb", "Chicote + reverb", "whips_impacts", 0, 2.2f, [](R& r) { whip(r, 0.0f, 1.0f, 1.0f); }, 0.9f);
        add("whip_low", "Chicote grave", "whips_impacts", 0, 1.0f, [](R& r) { whip(r, 0.0f, 0.55f, 1.0f); impactLow(r, 0.2f, 0.5f, 60.0f); });
        add("whip_double", "Chicote duplo", "whips_impacts", 0, 0.9f, [](R& r) { whip(r, 0.0f, 1.0f, 0.9f); whip(r, 0.22f, 1.15f, 1.0f); });
        add("impact_low", "Impacto grave", "whips_impacts", 0, 2.5f, [](R& r) { impactLow(r, 0.0f, 1.0f); }, 0.35f);
        add("impact_metal", "Impacto metálico", "whips_impacts", 0, 2.0f, [ratiosMetal](R& r) { impactLow(r, 0, 0.6f, 90.0f); modal(r, 0, 180, ratiosMetal, 5, 0.35f, 0.5f); click(r, 0, 0.8f, 2000, 3); }, 0.3f);
        add("metal_hit", "Batida metálica", "whips_impacts", 0, 1.5f, [ratiosMetal](R& r) { modal(r, 0, 520, ratiosMetal, 5, 0.25f, 0.7f); click(r, 0, 0.9f, 3000, 2); });
        add("explosion", "Explosão cinematográfica", "whips_impacts", 0, 4.0f, [](R& r) {
            Svf lp;
            for (int i = 0; i < r.n; ++i) {
                const float t = r.t(i);
                if ((i & 15) == 0) lp.set(r.sr, 150.0f + 4500.0f * std::exp(-t * 2.5f), 0.7f);
                lp.process(r.noise() * (1.0f + (r.noise() > 0.97f ? 3.0f : 0.0f)));
                r.add(i, lp.lp * std::exp(-t / 0.9f) * 1.2f, lp.lp * std::exp(-t / 0.95f) * 1.2f);
            }
            impactLow(r, 0.0f, 0.9f, 80.0f);
        }, 0.5f);
        add("reverse_impact", "Impacto reverso", "whips_impacts", 0, 2.0f, [](R& r) { impactLow(r, 0.0f, 1.0f); reverb(r.o, r.sr, 0.8f); reverseBuf(r.o); });
        add("sub_drop", "Sub drop", "whips_impacts", 0, 2.2f, [](R& r) {
            double ph = 0;
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i); ph += (28.0f + 70.0f * std::exp(-t * 2.2f)) / r.sr; r.addM(i, softclip(std::sin((float)(P2 * ph)) * 1.8f) * std::exp(-t / 1.1f)); }
        });
        add("bass_drop", "Bass drop", "whips_impacts", 0, 2.5f, [](R& r) {
            double ph = 0;
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i); ph += (42.0f + 60.0f * std::exp(-t * 1.2f)) / r.sr;
                const float x = std::sin((float)(P2 * ph)) + 0.3f * sawf(ph); r.addM(i, softclip(x * 2.5f) * std::exp(-t / 1.4f)); }
        });
        add("cinematic_boom", "Boom cinematográfico", "whips_impacts", 0, 3.5f, [ratiosMetal](R& r) { impactLow(r, 0, 1.0f, 70.0f); modal(r, 0, 95, ratiosMetal, 5, 0.6f, 0.25f); }, 0.6f);
        // ---------------------------------------------------------------- mechanical / action (stylised sound design)
        add("gun_cock", "Engatilhando", "mechanical", 0, 0.7f, [ratiosMetal](R& r) {
            click(r, 0.0f, 0.7f, 2500, 4); modal(r, 0.0f, 1800, ratiosMetal, 3, 0.02f, 0.35f);       // slide back
            click(r, 0.16f, 1.0f, 1800, 6); modal(r, 0.16f, 1300, ratiosMetal, 4, 0.03f, 0.5f);      // slide forward (heavier)
        });
        add("trigger_click", "Clique de gatilho", "mechanical", 0, 0.25f, [ratiosMetal](R& r) { click(r, 0.0f, 1.0f, 3000, 2); modal(r, 0.0f, 3200, ratiosMetal, 3, 0.012f, 0.3f); });
        add("reload", "Recarga", "mechanical", 0, 1.2f, [ratiosMetal](R& r) {
            click(r, 0.0f, 0.6f, 1500, 5);
            for (int k = 0; k < 4; ++k) click(r, 0.12f + k * 0.035f, 0.25f, 4000, 2);
            click(r, 0.45f, 1.0f, 1200, 8); modal(r, 0.45f, 900, ratiosMetal, 4, 0.04f, 0.5f);
            click(r, 0.8f, 0.7f, 2500, 4); click(r, 0.93f, 0.9f, 1800, 6); modal(r, 0.93f, 1300, ratiosMetal, 3, 0.03f, 0.4f);
        });
        add("shot_short", "Disparo curto (estilizado)", "mechanical", 0, 1.0f, [](R& r) { shot(r, 0.0f, 1.0f); }, 0.4f);
        add("burst", "Rajada estilizada", "mechanical", 0, 1.3f, [](R& r) { for (int k = 0; k < 5; ++k) shot(r, k * 0.085f, 0.8f, (k % 2) ? 0.2f : -0.2f); }, 0.35f);
        add("metal_mechanism", "Mecanismo metálico", "mechanical", 0, 0.9f, [ratiosMetal](R& r) { for (int k = 0; k < 8; ++k) { click(r, k * 0.06f, 0.6f, 2500, 2); modal(r, k * 0.06f, 2200 + 80 * k, ratiosMetal, 2, 0.01f, 0.2f); } });
        add("cocking_fx", "Engatilhar + clique (FX)", "mechanical", 0, 1.6f, [ratiosMetal](R& r) {
            click(r, 0.0f, 0.7f, 2500, 4); modal(r, 0.0f, 1800, ratiosMetal, 3, 0.02f, 0.35f);
            click(r, 0.16f, 1.0f, 1800, 6); modal(r, 0.16f, 1300, ratiosMetal, 4, 0.03f, 0.5f);
            click(r, 0.7f, 1.0f, 3000, 2);
        }, 0.6f);
        // ---------------------------------------------------------------- sirens & calls
        add("siren_police", "Sirene policial", "sirens_calls", 0, 4.0f, [](R& r) { siren(r, [](float t) { return 950.0f + 350.0f * std::sin((float)P2 * t / 3.0f - 1.57f); }, 0.8f); });
        add("siren_yelp", "Sirene yelp", "sirens_calls", 0, 2.5f, [](R& r) { siren(r, [](float t) { const float p = t / 0.28f - std::floor(t / 0.28f); return 700.0f + 800.0f * p; }, 0.8f); });
        add("siren_electronic", "Sirene eletrônica", "sirens_calls", 0, 3.0f, [](R& r) { siren(r, [](float t) { return std::fmod(t, 1.0f) < 0.5f ? 440.0f : 587.3f; }, 0.8f, true); });
        add("alarm", "Alarme", "sirens_calls", 0, 2.0f, [](R& r) { siren(r, [](float t) { return std::fmod(t * 8.0f, 1.0f) < 0.5f ? 1000.0f : 1.0f; }, 0.7f, true); });
        add("buzzer", "Buzina elétrica", "sirens_calls", 0, 1.0f, [](R& r) { siren(r, [](float) { return 220.0f; }, 0.9f, true); });
        add("air_horn", "Air horn", "sirens_calls", 0, 1.4f, [](R& r) { airHorn(r, 0.0f, 1.2f, 0.6f); }, 0.25f);
        add("air_horn_triple", "Air horn triplo", "sirens_calls", 0, 2.0f, [](R& r) { airHorn(r, 0.0f, 0.22f, 0.6f); airHorn(r, 0.3f, 0.22f, 0.6f); airHorn(r, 0.6f, 0.9f, 0.6f); }, 0.25f);
        add("corneta_baile", "Corneta de baile", "sirens_calls", 0, 1.2f, [](R& r) { brass(r, 0.0f, 0.25f, 349.2f, 0.8f, 1.0f, -0.15f); brass(r, 0.3f, 0.6f, 466.2f, 0.9f, 1.2f, -0.15f); }, 0.3f);
        add("whistle", "Apito", "sirens_calls", 0, 1.2f, [](R& r) {
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i), u = (float)i / r.n;
                const float f = 2950.0f * (1.0f + 0.03f * std::sin((float)P2 * 32.0f * t));
                r.addM(i, (std::sin((float)P2 * f * t) * 0.8f + 0.1f * r.noise()) * std::min(1.0f, u / 0.03f) * std::min(1.0f, (1 - u) / 0.05f)); }
        });
        add("whistle_samba", "Apito de samba", "sirens_calls", 0, 1.4f, [](R& r) {
            const float on[3][2] = {{0.0f, 0.15f}, {0.25f, 0.4f}, {0.5f, 1.2f}};
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i); float g = 0;
                for (auto& o : on) if (t >= o[0] && t < o[1]) g = std::min(1.0f, std::min(t - o[0], o[1] - t) / 0.01f);
                const float f = 2700.0f * (1.0f + 0.05f * std::sin((float)P2 * 40.0f * t));
                r.addM(i, (std::sin((float)P2 * f * t) + 0.15f * r.noise()) * g * 0.8f); }
        });
        add("dj_call_hey", "Chamada \"Ei!\"", "sirens_calls", 0, 1.2f, [](R& r) { voice(r, 0.0f, 0.45f, [](float u) { return 190.0f + 90.0f * std::sin(u * 3.1f); }, 1, 2, 0.9f, 0.08f, 0.6f); }, 0.4f);
        add("shout_oh", "Grito \"Ô!\"", "sirens_calls", 0, 1.4f, [](R& r) { voice(r, 0.0f, 0.7f, [](float u) { return 240.0f - 50.0f * u; }, 3, 3, 0.9f, 0.08f, 0.7f); }, 0.35f);
        add("vocal_uh", "Vocal \"Uh!\"", "sirens_calls", 0, 0.8f, [](R& r) { voice(r, 0.0f, 0.25f, [](float u) { return 210.0f + 40.0f * u; }, 4, 4, 1.0f, 0.1f, 0.8f); }, 0.3f);
        add("vocal_ah_chop", "Vocal chop \"Ah\"", "sirens_calls", 1, 0.46875f, [](R& r) { for (int k = 0; k < 4; ++k) voice(r, k * 0.117f, 0.08f, [](float) { return 260.0f; }, 0, 0, 0.9f); });
        // ---------------------------------------------------------------- automotive
        add("engine_rev", "Motor acelerando", "automotive", 0, 3.0f, [](R& r) {
            engine(r, 0.0f, 3.0f, [](float u) { return 25.0f + 110.0f * std::sin(std::min(1.0f, u * 1.4f) * 1.57f) * (u < 0.75f ? 1.0f : 1.0f - (u - 0.75f) * 2.0f); }, 0.9f, 0.6f); });
        add("turbo", "Turbo + blow-off", "automotive", 0, 2.2f, [](R& r) {
            for (int i = 0; i < (int)(1.4f * r.sr); ++i) { const float t = r.t(i); const float f = 2000.0f + 5000.0f * (t / 1.4f);
                r.addM(i, std::sin((float)P2 * f * t) * 0.25f * (t / 1.4f) + r.noise() * 0.05f); }
            Svf hp; hp.set(r.sr, 2500.0f, 0.7f);
            for (int i = 0; i < (int)(0.7f * r.sr); ++i) { const float t = r.t(i); hp.process(r.noise()); r.addM((int)(1.4f * r.sr) + i, hp.hp * std::exp(-t / 0.2f) * 0.9f); }
        });
        add("skid", "Derrapagem", "automotive", 0, 1.8f, [](R& r) {
            double ph = 0;
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i), u = (float)i / r.n;
                ph += (880.0f + 120.0f * std::sin((float)P2 * 7.0f * t) + 60.0f * r.noise()) / r.sr;
                r.addM(i, (sawf(ph) * 0.4f + r.noise() * 0.25f) * std::min(1.0f, u / 0.05f) * std::min(1.0f, (1 - u) / 0.3f), 0.6f - 1.2f * u); }
        });
        add("brake_squeal", "Freada", "automotive", 0, 1.4f, [](R& r) {
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i), u = (float)i / r.n;
                const float f = 2600.0f - 400.0f * u;
                r.addM(i, std::sin((float)P2 * f * t) * (0.6f + 0.4f * std::sin((float)P2 * 11.0f * t)) * std::min(1.0f, u / 0.05f) * (1 - u) * 0.7f + r.noise() * 0.06f * (1 - u)); }
        });
        add("car_horn", "Buzina de carro", "automotive", 0, 0.9f, [](R& r) {
            Svf lp;
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i), u = (float)i / r.n;
                const float x = sqrf(400.0 * t) * 0.5f + sqrf(500.0 * t) * 0.5f;
                if ((i & 31) == 0) lp.set(r.sr, 2500.0f, 1.2f); lp.process(x);
                r.addM(i, lp.lp * std::min(1.0f, u / 0.02f) * std::min(1.0f, (1 - u) / 0.05f) * 0.8f); }
        });
        add("car_pass", "Carro passando", "automotive", 0, 3.5f, [](R& r) {
            engine(r, 0.0f, 3.5f, [](float u) { return 70.0f * (1.0f + 0.12f * std::tanh((0.5f - u) * 8.0f)); }, 0.9f, 0.5f, -0.9f, 0.9f,
                   [](float u) { return 0.15f + 0.85f * std::exp(-std::pow((u - 0.5f) * 4.0f, 2.0f)); }); });
        add("moto_rev", "Moto acelerando", "automotive", 0, 2.5f, [](R& r) {
            engine(r, 0.0f, 2.5f, [](float u) { return 60.0f + 190.0f * std::sin(std::min(1.0f, u * 1.6f) * 1.57f) * (u < 0.7f ? 1.0f : 1.0f - (u - 0.7f) * 2.0f); }, 0.8f, 1.0f); });
        add("engine_low", "Motor grave", "automotive", 0, 3.0f, [](R& r) { engine(r, 0.0f, 3.0f, [](float u) { return 28.0f + 6.0f * std::sin(u * 9.0f); }, 1.0f, 0.4f); });
        // ---------------------------------------------------------------- electronic
        add("laser", "Laser", "electronic", 0, 0.6f, [](R& r) { double ph = 0; for (int i = 0; i < r.n; ++i) { const float t = r.t(i);
            ph += (3500.0f * std::exp(-t * 9.0f) + 90.0f) / r.sr; r.addM(i, sqrf(ph) * 0.5f * std::exp(-t / 0.25f)); } }, 0.2f);
        add("zap", "Zap", "electronic", 0, 0.5f, [](R& r) { double ph = 0; for (int i = 0; i < r.n; ++i) { const float t = r.t(i);
            ph += (400.0f + 2000.0f * std::exp(-t * 30.0f)) / r.sr; r.addM(i, std::sin((float)(P2 * ph + 3.0 * std::sin(P2 * ph * 2.01))) * std::exp(-t / 0.12f)); } });
        add("glitch_fx", "Glitch", "electronic", 0, 0.8f, [](R& r) {
            for (int k = 0; k < 10; ++k) { const float at = k * 0.07f; const float f = 200.0f + 1800.0f * std::fabs(r.noise());
                for (int i = 0; i < (int)(0.035f * r.sr); ++i) r.addM((int)(at * r.sr) + i, sqrf(f * r.t(i)) * 0.5f * (k % 3 == 2 ? 0.0f : 1.0f), (k % 2) ? 0.5f : -0.5f); } });
        add("radio_static", "Estática de rádio", "electronic", 0, 2.0f, [](R& r) {
            Biquad bp; bp.set(Biquad::BandPass, r.sr, 1800.0f, 0.8f);
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i), u = (float)i / r.n;
                r.addM(i, (bp.process(r.noise()) * 0.8f + std::sin((float)P2 * (900.0f + 1600.0f * u) * t) * 0.15f + (r.noise() > 0.995f ? 0.8f : 0.0f)) * std::min(1.0f, (1 - u) / 0.1f)); } });
        add("digital_impact", "Impacto digital", "electronic", 0, 1.5f, [](R& r) {
            impactLow(r, 0.0f, 1.0f, 140.0f);
            for (size_t i = 0; i < r.o.size(); ++i) r.o[i] = std::round(r.o[i] * 10.0f) / 10.0f;  // bit reduction
        }, 0.3f);
        add("synth_hit", "Synth hit", "electronic", 0, 1.2f, [](R& r) { const float n[3] = {261.6f, 311.1f, 392.0f}; for (float f : n) brass(r, 0.0f, 0.5f, f, 0.5f, 2.0f, 0.0f); }, 0.4f);
        add("sub_hit", "Sub hit", "electronic", 0, 0.9f, [](R& r) { double ph = 0; for (int i = 0; i < r.n; ++i) { const float t = r.t(i);
            ph += (48.0f + 80.0f * std::exp(-t * 40.0f)) / r.sr; r.addM(i, softclip(std::sin((float)(P2 * ph)) * 2.0f) * std::exp(-t / 0.35f)); } });
        add("electro_sweep", "Electro sweep", "electronic", 0, 1.6f, [](R& r) { sweep(r, 200.0f, 8000.0f, 1.0f, false, 6.0f); });
        // ---------------------------------------------------------------- transitions (beat-synced: 128 BPM reference)
        add("riser_4", "Riser 4 tempos", "transitions", 4, 1.875f, [](R& r) { sweep(r, 300.0f, 12000.0f, 1.0f, true, 2.0f); sweep(r, 200.0f, 2000.0f, 0.4f, false); });
        add("downlifter_2", "Downlifter 2 tempos", "transitions", 2, 0.9375f, [](R& r) { sweep(r, 9000.0f, 200.0f, 1.0f, true, 2.0f); });
        add("snare_build_4", "Snare build 4 tempos", "transitions", 4, 1.875f, [](R& r) {
            // 1/4 → 1/8 → 1/16 → 1/32 over 4 beats, crescendo, the last hit just before the downbeat
            const float beat = 60.0f / 128.0f; float t = 0.0f; int k = 0;
            while (t < 4 * beat - 0.01f) { const float div = t < beat ? 1.0f : t < 2 * beat ? 0.5f : t < 3 * beat ? 0.25f : 0.125f;
                drumHit(r, "snare_acoustic", t, 0.35f + 0.6f * t / (4 * beat), 1.0f + 0.15f * t / (4 * beat), (k++ % 2) ? 0.15f : -0.15f); t += div * beat; } });
        add("snare_roll_2", "Snare roll 2 tempos", "transitions", 2, 0.9375f, [](R& r) {
            const float st = 60.0f / 128.0f / 4.0f; for (int k = 0; k < 8; ++k) drumHit(r, "snare_tight", k * st, 0.4f + 0.07f * k); });
        add("crash_reverse_1", "Crash reverso", "transitions", 1, 0.46875f, [](R& r) {
            std::vector<float> c; R rc(r.sr, c, 2.5f); drumHit(rc, "crash", 0.0f, 1.0f); reverseBuf(c);
            const int take = r.n; const int off = (int)(c.size() / 2) - take;
            for (int i = 0; i < take; ++i) r.add(i, c[(size_t)(off + i) * 2], c[(size_t)(off + i) * 2 + 1]); });
        add("sweep_up_noise_2", "Noise sweep 2 tempos", "transitions", 2, 0.9375f, [](R& r) { sweep(r, 500.0f, 14000.0f, 1.0f, true, 1.5f); });
        add("filter_drop_fx", "Filter drop (som)", "transitions", 0, 1.5f, [](R& r) { sweep(r, 6000.0f, 80.0f, 1.0f, false, 8.0f); impactLow(r, 1.0f, 0.6f, 60.0f); });
        // ---------------------------------------------------------------- Brazilian funk elements
        add("pontinho", "Pontinho", "funk", 0, 0.3f, [](R& r) { blip(r, 0.0f, 900.0f, 1500.0f, 0.12f, 0.9f); });
        add("pontinho_duplo", "Pontinho duplo", "funk", 0, 0.5f, [](R& r) { blip(r, 0.0f, 900.0f, 1500.0f, 0.1f, 0.9f, -0.2f); blip(r, 0.18f, 1100.0f, 1800.0f, 0.1f, 0.9f, 0.2f); });
        add("tuin", "Tuin", "funk", 0, 0.5f, [](R& r) { blip(r, 0.0f, 300.0f, 1600.0f, 0.35f, 1.0f); }, 0.2f);
        add("bolha", "Bolhas", "funk", 0, 0.8f, [](R& r) { const float f[5] = {500, 700, 620, 900, 760}; for (int k = 0; k < 5; ++k) bubble(r, k * 0.11f, f[k], 0.8f); });
        add("corneta_funk", "Corneta funk", "funk", 0, 1.0f, [](R& r) { brass(r, 0.0f, 0.18f, 523.3f, 0.8f, 1.2f, -0.1f); brass(r, 0.22f, 0.45f, 466.2f, 0.9f, 1.2f, -0.1f); }, 0.25f);
        add("trompete", "Trompete stab", "funk", 0, 0.8f, [](R& r) { brass(r, 0.0f, 0.45f, 587.3f, 1.0f, 1.6f, -0.2f); }, 0.3f);
        add("gaita", "Gaita", "funk", 0, 1.4f, [](R& r) {
            const float n[3] = {659.3f, 784.0f, 880.0f};
            for (int k = 0; k < 3; ++k) { Biquad bp; bp.set(Biquad::BandPass, r.sr, 1500.0f, 1.5f); double ph = 0; const int s = (int)(k * 0.3f * r.sr), len = (int)(0.32f * r.sr);
                for (int i = 0; i < len; ++i) { const float t = r.t(i), u = (float)i / len; ph += n[k] * (1.0f + 0.01f * std::sin((float)P2 * 6 * t)) / r.sr;
                    const float x = sqrf(ph) * 0.6f + sawf(ph * 2.0) * 0.2f + r.noise() * 0.05f;
                    r.addM(s + i, (bp.process(x) * 2.0f + x * 0.3f) * std::min(1.0f, u / 0.08f) * std::min(1.0f, (1 - u) / 0.1f) * 0.6f); } } }, 0.2f);
        add("sax_stab", "Sax stab", "funk", 0, 0.9f, [](R& r) {
            voice(r, 0.0f, 0.5f, [](float u) { return 233.1f * (1.0f + 0.03f * (1.0f - std::min(1.0f, u * 8.0f))); }, 0, 3, 1.0f, 0.15f, 0.9f); }, 0.3f);
        add("rave_stab", "Stab rave (hoover)", "funk", 0, 1.0f, [](R& r) {
            double ph[6] = {}; const float det[6] = {0.98f, 0.99f, 1.0f, 1.01f, 1.02f, 0.5f};
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i); const float f = 220.0f * (1.0f + 0.5f * std::exp(-t * 8.0f)); float x = 0;
                for (int k = 0; k < 6; ++k) { ph[k] += f * det[k] / r.sr; x += sawf(ph[k]) * (k == 5 ? 0.8f : 0.35f); }
                r.add(i, softclip(x * 0.8f) * std::exp(-t / 0.5f), softclip(x * 0.8f) * std::exp(-t / 0.5f) * (0.9f + 0.1f * std::sin(t * 30.0f))); } }, 0.3f);
        add("assobio", "Assobio \"fiu-fiu\"", "funk", 0, 1.0f, [](R& r) {
            for (int i = 0; i < r.n; ++i) { const float t = r.t(i); float f, g;
                if (t < 0.35f) { f = 1500.0f + 1300.0f * (t / 0.35f); g = std::sin(3.14f * t / 0.35f); }
                else if (t > 0.45f && t < 0.9f) { const float u = (t - 0.45f) / 0.45f; f = 1600.0f + 1200.0f * std::sin(u * 3.1f); g = std::sin(3.14f * u); } else { f = 1000; g = 0; }
                r.addM(i, (std::sin((float)P2 * f * t) + 0.08f * r.noise()) * g * 0.8f); } });
        add("grito_uu", "Grito \"Uuu!\"", "funk", 0, 1.2f, [](R& r) { voice(r, 0.0f, 0.8f, [](float u) { return 300.0f + 150.0f * std::sin(u * 1.6f); }, 4, 3, 0.9f, 0.1f, 0.5f); }, 0.4f);
        add("marcador_ta", "Marcador \"Tá!\"", "funk", 0, 0.5f, [](R& r) { click(r, 0.0f, 0.6f, 2000, 3); voice(r, 0.01f, 0.18f, [](float u) { return 220.0f - 40.0f * u; }, 0, 0, 1.0f, 0.1f, 0.8f); });
        add("virada_voz", "Virada com voz", "funk", 2, 0.9375f, [](R& r) {
            const int vw[8] = {0, 0, 1, 0, 3, 0, 1, 1}; const float st = 60.0f / 128.0f / 4.0f;
            for (int k = 0; k < 8; ++k) { const int v = vw[k]; voice(r, k * st, st * 0.8f, [k](float) { return 220.0f + 15.0f * k; }, v, v, 0.8f, 0.08f, 0.6f); } });
        add("montagem", "Montagem (MTG)", "funk", 0, 1.4f, [](R& r) {
            for (int k = 0; k < 4; ++k) voice(r, k * 0.09f, 0.07f, [k](float) { return 300.0f - 20.0f * k; }, 0, 1, 0.8f, 0.05f, 0.8f);
            double ph = 0; const int s = (int)(0.4f * r.sr);
            for (int i = 0; i < r.n - s; ++i) { const float t = r.t(i); ph += (45.0f + 30.0f * std::exp(-t * 6.0f)) / r.sr; r.addM(s + i, softclip(std::sin((float)(P2 * ph)) * 3.5f) * std::exp(-t / 0.6f) * 0.9f); } });
        add("tamborzao_hit", "Tamborzão (tambor)", "funk", 0, 0.8f, [](R& r) { drumHit(r, "conga", 0.0f, 1.0f, 0.7f); drumHit(r, "tom_low", 0.0f, 0.8f, 0.9f); drumHit(r, "kick_punch", 0.0f, 0.6f); });
        add("sino_submundo", "Sino submundo", "funk", 0, 3.0f, [ratiosBell](R& r) { modal(r, 0.0f, 110.0f, ratiosBell, 5, 0.9f, 0.6f, -0.1f); modal(r, 0.0f, 116.0f, ratiosBell, 5, 0.9f, 0.4f, 0.1f); }, 0.5f);
        add("grave_808_mtg", "Grave 808 (mandelão)", "funk", 0, 1.6f, [](R& r) {
            double ph = 0; for (int i = 0; i < r.n; ++i) { const float t = r.t(i); ph += (38.0f + 50.0f * std::exp(-t * 5.0f)) / r.sr;
                r.addM(i, softclip(std::sin((float)(P2 * ph)) * 4.0f) * std::exp(-t / 0.9f)); } });
        add("beat_vocal_hey_echo", "\"Ei!\" com eco", "funk", 0, 2.2f, [](R& r) { voice(r, 0.0f, 0.35f, [](float u) { return 200.0f + 80.0f * std::sin(u * 3.1f); }, 1, 2, 0.9f, 0.08f, 0.6f); echo(r.o, r.sr, 0.35f, 0.5f, 0.6f); });
        return x;
    }();
    return v;
}
}  // namespace

const std::vector<SfxInfo>& sfxCatalog() {
    static const std::vector<SfxInfo> c = [] { std::vector<SfxInfo> v; for (const auto& r : recipes()) v.push_back(r.info); return v; }();
    return c;
}

int findSfx(const char* id) {
    const auto& c = sfxCatalog();
    for (size_t i = 0; i < c.size(); ++i) if (std::strcmp(c[i].id, id) == 0) return (int)i;
    return -1;
}

int renderSfx(const char* id, float sr, std::vector<float>& out, float& beats) {
    const int k = findSfx(id);
    beats = 0.0f;
    out.clear();
    if (k < 0 || !(sr > 8000.0f)) return 0;
    const Recipe& rc = recipes()[(size_t)k];
    const float tail = rc.reverbWet > 0.0f ? 1.2f : 0.0f;
    R r(sr, out, rc.seconds + (rc.info.beats > 0 ? 0.0f : tail));
    r.seed = 4321u + (uint32_t)k * 7919u;
    rc.fn(r);
    if (rc.reverbWet > 0.0f) reverb(out, sr, rc.reverbWet);
    if (rc.info.beats <= 0) fades(out, sr, 0.3f, 25.0f);
    else fades(out, sr, 0.3f, 3.0f);
    normalize(out);
    matchLoudness(out, sr);
    beats = rc.info.beats;
    return (int)out.size() / 2;
}

}  // namespace fx
