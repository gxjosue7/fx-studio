#include "DjAnalysis.h"

#include <algorithm>
#include <cmath>
#include <vector>

#include "DspCore.h"

namespace fx {

namespace {

constexpr int kHop = 64;               // decimated samples per envelope frame (~5.8 ms)
constexpr double kMinBpm = 70.0, kMaxBpm = 200.0;   // autocorrelation search
constexpr double kRangeMin = 75.0, kRangeMax = 185.0;  // reported tempo range (octave choice)
// Onset centroid lags the attack by about half a frame (energy window of 2 frames, see below);
// calibrated on synthetic drum tracks with known beat times (dj analysis tests).
constexpr double kOnsetBiasFrames = 0.0;

bool cancelled(const std::atomic<bool>* c) { return c && c->load(std::memory_order_relaxed); }

struct Envelope {
    double rate = 0.0;                 // frames per second
    std::vector<float> on;             // combined onset strength (tempo), hats weighted down
    std::vector<float> beat;           // kick + snare onsets (phase, octave)
    std::vector<float> low;            // low-band onset (kick)
    std::vector<float> mid;            // mid-band onset (bass notes, chord changes, snare body)
    std::vector<float> high;           // high-band onset (snare / clap noise, hats)
};

// Positive change of compressed energy; energies are smoothed over 2 frames (11.6 ms window).
void onsetOf(const std::vector<float>& e, std::vector<float>& d) {
    const size_t n = e.size();
    double mean = 0.0;
    for (float v : e) mean += v;
    mean = std::max(mean / (double)std::max<size_t>(1, n), 1e-12);
    d.assign(n, 0.0f);
    float prev = 0.0f;
    for (size_t f = 0; f < n; ++f) {
        const double es = e[f] + (f > 0 ? e[f - 1] : 0.0f);
        const float c = (float)std::log1p(20.0 * es / (2.0 * mean));
        if (f > 0) d[f] = std::max(0.0f, c - prev);
        prev = c;
    }
}

// Subtracts a centred moving average (adaptive threshold) and keeps the positive part.
void localNormalise(std::vector<float>& x, int half) {
    const size_t n = x.size();
    std::vector<double> pre(n + 1, 0.0);
    for (size_t i = 0; i < n; ++i) pre[i + 1] = pre[i] + x[i];
    std::vector<float> y(n);
    for (size_t i = 0; i < n; ++i) {
        const size_t a = i > (size_t)half ? i - half : 0, b = std::min(n, i + half + 1);
        const double m = (pre[b] - pre[a]) / (double)(b - a);
        y[i] = std::max(0.0f, (float)(x[i] - m));
    }
    x.swap(y);
}

bool buildEnvelope(const int16_t* pcm, int64_t frames, float sr, Envelope& env, const std::atomic<bool>* cancel) {
    const int dec = std::max(1, (int)std::lround(sr / 11025.0f));
    const float fs = sr / (float)dec;
    env.rate = fs / kHop;
    const int64_t nf = frames / dec / kHop;
    if (nf < 64) return false;
    Biquad lp1, lp2, hp1, hp2;
    lp1.set(Biquad::LowPass, fs, 150.0f, 0.7071f);
    lp2 = lp1;
    hp1.set(Biquad::HighPass, fs, 3000.0f, 0.7071f);
    hp2 = hp1;
    std::vector<float> eL((size_t)nf), eM((size_t)nf), eH((size_t)nf);
    const float scale = 1.0f / (2.0f * 32768.0f * (float)dec);
    int64_t idx = 0;
    for (int64_t f = 0; f < nf; ++f) {
        if ((f & 2047) == 0 && cancelled(cancel)) return false;
        double sl = 0.0, sm = 0.0, sh = 0.0;
        for (int h = 0; h < kHop; ++h) {
            float acc = 0.0f;
            for (int k = 0; k < dec; ++k, ++idx) acc += (float)pcm[idx * 2] + (float)pcm[idx * 2 + 1];
            const float x = acc * scale;
            const float lo = lp2.process(lp1.process(x));
            const float hi = hp2.process(hp1.process(x));
            const float mi = x - lo - hi;
            sl += (double)lo * lo;
            sm += (double)mi * mi;
            sh += (double)hi * hi;
        }
        eL[(size_t)f] = (float)sl;
        eM[(size_t)f] = (float)sm;
        eH[(size_t)f] = (float)sh;
    }
    std::vector<float> dL, dM, dH;
    onsetOf(eL, dL);
    onsetOf(eM, dM);
    onsetOf(eH, dH);
    // After log compression every band weighs the same, so hi-hats (subdivisions) are weighted down:
    // otherwise an 8th-note hat pattern doubles the tempo of slow songs.
    env.on.resize((size_t)nf);
    env.beat.resize((size_t)nf);
    env.low = dL;
    env.mid = dM;
    env.high = dH;
    for (size_t f = 0; f < (size_t)nf; ++f) {
        env.on[f] = dL[f] + dM[f] + 0.35f * dH[f];
        env.beat[f] = dL[f] + dM[f];
    }
    const int half = (int)(0.2 * env.rate);
    localNormalise(env.on, half);
    localNormalise(env.beat, half);
    localNormalise(env.low, half);
    localNormalise(env.mid, half);
    localNormalise(env.high, half);
    return true;
}

// Normalised autocorrelation at an integer lag.
double autocorr(const std::vector<float>& x, int lag) {
    const size_t n = x.size();
    if ((size_t)lag >= n) return 0.0;
    double s = 0.0;
    for (size_t i = 0; i + lag < n; ++i) s += (double)x[i] * x[i + lag];
    return s / (double)(n - lag);
}

struct Coh { double mag = 0.0, re = 0.0, im = 0.0; };

// Sum of x[n]·e^{-i·2π·h·n/period} over [a, b) (h = harmonic), with a rotating phasor (no trig per sample).
Coh coherence(const std::vector<float>& x, size_t a, size_t b, double period, int h = 1) {
    const double w = -2.0 * M_PI * h / period;
    const double cr = std::cos(w), ci = std::sin(w);
    double zr = std::cos(w * (double)a), zi = std::sin(w * (double)a);
    double sr = 0.0, si = 0.0;
    for (size_t n = a; n < b; ++n) {
        const double v = x[n];
        sr += v * zr;
        si += v * zi;
        const double nr = zr * cr - zi * ci;
        zi = zr * ci + zi * cr;
        zr = nr;
        if (((n - a) & 1023) == 1023) {  // keep |z| = 1
            const double m = 1.0 / std::sqrt(zr * zr + zi * zi);
            zr *= m;
            zi *= m;
        }
    }
    return {std::sqrt(sr * sr + si * si), sr, si};
}

double beatScore(const std::vector<float>& x, size_t a, size_t b, double period) {
    return coherence(x, a, b, period, 1).mag + 0.5 * coherence(x, a, b, period, 2).mag;
}

// Best period in [p0·(1-span), p0·(1+span)]: grid search then local refinement.
double refinePeriod(const std::vector<float>& x, size_t a, size_t b, double p0, double span, double step) {
    double best = p0, bestS = -1.0;
    for (double d = -span; d <= span + 1e-12; d += step) {
        const double p = p0 * (1.0 + d);
        const double s = beatScore(x, a, b, p);
        if (s > bestS) { bestS = s; best = p; }
    }
    double lo = best * (1.0 - step), hi = best * (1.0 + step);
    for (int it = 0; it < 24; ++it) {  // golden-section on the (unimodal near the peak) score
        const double m1 = lo + (hi - lo) * 0.382, m2 = lo + (hi - lo) * 0.618;
        if (beatScore(x, a, b, m1) >= beatScore(x, a, b, m2)) hi = m2; else lo = m1;
    }
    return 0.5 * (lo + hi);
}

// Linear interpolation of x at a fractional frame.
double sampleAt(const std::vector<float>& x, double at) {
    if (at < 0.0) return 0.0;
    const size_t i = (size_t)at;
    if (i + 1 >= x.size()) return 0.0;
    const double f = at - (double)i;
    return x[i] * (1.0 - f) + x[i + 1] * f;
}

// Strongest onset within ±1.5 frames of a position (tolerates the grid's sub-frame error).
double sampleNear(const std::vector<float>& x, double at) {
    double m = 0.0;
    for (double d = -1.5; d <= 1.5; d += 0.5) m = std::max(m, sampleAt(x, at + d));
    return m;
}

// Grid offset (frames, 0..period) maximising the onsets that fall on the grid.
double beatPhase(const std::vector<float>& x, double period) {
    const double n = (double)x.size();
    auto score = [&](double ph) {
        double s = 0.0;
        for (double at = ph; at < n; at += period) s += sampleAt(x, at);
        return s;
    };
    double best = 0.0, bestS = -1.0;
    for (double ph = 0.0; ph < period; ph += 0.25) {
        const double s = score(ph);
        if (s > bestS) { bestS = s; best = ph; }
    }
    const double y0 = score(best - 0.25), y1 = bestS, y2 = score(best + 0.25);
    const double den = y0 - 2.0 * y1 + y2;
    if (std::fabs(den) > 1e-12) best += 0.25 * std::clamp(0.5 * (y0 - y2) / den, -0.5, 0.5);
    return best;
}

double prior(double bpm) {
    const double o = std::log2(bpm / 120.0) / 1.2;
    return std::exp(-0.5 * o * o);
}

}  // namespace

bool analyzeBeats(const int16_t* stereo, int64_t frames, float sampleRate, DjAnalysis& out, const std::atomic<bool>* cancel) {
    out = DjAnalysis();
    if (!stereo || frames < (int64_t)(8.0f * sampleRate) || !(sampleRate >= 8000.0f)) return false;
    Envelope env;
    if (!buildEnvelope(stereo, frames, sampleRate, env, cancel)) return false;
    const size_t n = env.on.size();
    const double rate = env.rate;
    double total = 0.0;
    for (float v : env.on) total += v;
    if (total < 1e-9) return true;  // silence / no transients: no tempo

    // ---- coarse tempo: prior-weighted autocorrelation, then octave check ----
    const int lagMin = (int)std::floor(60.0 * rate / kMaxBpm);
    const int lagMax = (int)std::ceil(60.0 * rate / kMinBpm);
    std::vector<double> ac((size_t)(2 * lagMax + 3), 0.0);
    for (int t = std::max(1, lagMin / 2); t <= 2 * lagMax + 2; ++t) {
        if ((t & 15) == 0 && cancelled(cancel)) return false;
        ac[(size_t)t] = autocorr(env.on, t);
    }
    auto bpmOf = [&](double lag) { return 60.0 * rate / lag; };
    // Candidates: the strongest autocorrelation peaks (prior-weighted). The winner is the one whose
    // period is most coherent over the whole track: a syncopated kick (drum & bass) makes a strong
    // 3:2 autocorrelation peak that has no coherent beat at all.
    double sumOn0 = 0.0;
    for (float v : env.on) sumOn0 += v;
    std::vector<std::pair<double, int>> peaks;
    for (int t = lagMin + 1; t < lagMax; ++t)
        if (ac[(size_t)t] >= ac[(size_t)t - 1] && ac[(size_t)t] > ac[(size_t)t + 1]) peaks.push_back({ac[(size_t)t] * prior(bpmOf(t)), t});
    if (peaks.empty()) peaks.push_back({0.0, (lagMin + lagMax) / 2});
    std::sort(peaks.begin(), peaks.end(), [](auto& a, auto& b) { return a.first > b.first; });
    if (peaks.size() > 6) peaks.resize(6);
    double lag = peaks[0].second, bestS = -1.0;
    for (auto& pk : peaks) {
        if (cancelled(cancel)) return false;
        const double p = refinePeriod(env.on, 0, n, pk.second, 0.015, std::max(0.0005, 0.5 * pk.second / (double)n));
        const double sc = coherence(env.on, 0, n, p).mag / std::max(sumOn0, 1e-9) * std::sqrt(prior(bpmOf(p)));
        if (sc > bestS) { bestS = sc; lag = p; }
    }

    // Octave: bring the tempo into the DJ range and, when both T and 2T fit, decide with the beat
    // pattern at 2T: kick/snare on BOTH parities (drum & bass with the snare on 2 and 4, funk 150)
    // means 2T; strong beats on one parity only (hip-hop 90, ballads with 8th hats) means T.
    while (bpmOf(lag) >= kRangeMax) lag *= 2.0;
    while (bpmOf(lag) < kRangeMin) lag *= 0.5;
    if (bpmOf(lag * 2.0) >= kRangeMin) lag *= 2.0;  // start from the slower of the pair
    if (bpmOf(lag * 0.5) < kRangeMax) {
        const double fast = refinePeriod(env.on, 0, n, lag * 0.5, 0.01, 0.0005);
        const double ph = beatPhase(env.beat, fast);
        double par[2] = {0.0, 0.0};
        long k = 0;
        for (double at = ph; at < (double)n; at += fast, ++k)
            par[k & 1] += sampleNear(env.low, at) + sampleNear(env.mid, at) + sampleNear(env.high, at);
        const double lo = std::min(par[0], par[1]), hi = std::max(par[0], par[1]);
        if (hi > 0.0 && lo / hi > 0.72) lag *= 0.5;
    }

    // ---- fine tempo + phase over the whole track ----
    if (cancelled(cancel)) return false;
    double period = refinePeriod(env.on, 0, n, lag, 0.02, std::max(0.0001, 0.25 * lag / (double)n));
    const Coh c = coherence(env.on, 0, n, period);
    double sumOn = 0.0;
    for (float v : env.on) sumOn += v;
    const double coh = sumOn > 0.0 ? c.mag / sumOn : 0.0;
    // Phase from the attack peaks (not the energy centroid, which slow kicks and swing pull late).
    double phase = beatPhase(env.beat, period) - kOnsetBiasFrames;
    phase = std::fmod(phase, period);
    if (phase < 0.0) phase += period;

    // ---- local tempo (variable tempo detection) ----
    std::vector<double> local;
    const size_t seg = (size_t)(20.0 * rate);
    if (n >= 2 * seg) {
        for (size_t a = 0; a + seg <= n; a += seg / 2) {
            if (cancelled(cancel)) return false;
            double segSum = 0.0;
            for (size_t i = a; i < a + seg; ++i) segSum += env.on[i];
            if (segSum < 0.25 * sumOn * (double)seg / (double)n) continue;  // quiet part (intro / break)
            const double p = refinePeriod(env.on, a, a + seg, period, 0.06, 0.002);
            const Coh lc = coherence(env.on, a, a + seg, p);
            if (lc.mag / segSum < 0.15) continue;  // no clear beat in this segment
            local.push_back(bpmOf(p));
        }
    }
    const double bpm = bpmOf(period);
    float conf = (float)std::clamp((coh - 0.04) / 0.30, 0.0, 1.0);
    if (local.size() >= 3) {
        std::vector<double> s = local;
        std::sort(s.begin(), s.end());
        const double lo = s[s.size() / 10], hi = s[s.size() - 1 - s.size() / 10];
        out.bpmMin = (float)s.front();
        out.bpmMax = (float)s.back();
        if ((hi - lo) / bpm > 0.015) { out.variable = true; conf *= 0.6f; }
    }
    if (conf < kDjMinConfidence) { out.confidence = conf; return true; }  // too uncertain: no tempo shown as fact

    // ---- downbeat: phase of the bar (4 beats) where the kick lands and the backbeat does not ----
    // Bar start: kick + bass note / chord change (low + mid). Backbeat: snare / clap noise (high) on
    // beats 2 and 4; hats on every beat cancel out in the difference.
    double score[4] = {0, 0, 0, 0}, lowS[4] = {0, 0, 0, 0}, midS[4] = {0, 0, 0, 0}, highS[4] = {0, 0, 0, 0};
    long beat = 0;
    for (double at = phase + kOnsetBiasFrames; at < (double)n; at += period, ++beat) {
        lowS[beat & 3] += sampleNear(env.low, at);
        midS[beat & 3] += sampleNear(env.mid, at);
        highS[beat & 3] += sampleNear(env.high, at);
    }
    for (int j = 0; j < 4; ++j) {
        const double down = lowS[j] + 0.6 * midS[j];
        const double back = highS[(j + 1) & 3] + highS[(j + 3) & 3] - highS[j] - highS[(j + 2) & 3];
        score[j] = down + 0.8 * back;
    }
    const int down = (int)(std::max_element(score, score + 4) - score);
    const double downFrame = phase + down * period;  // first downbeat (frames)
    const double framesToSec = 1.0 / rate;
    double first = downFrame * framesToSec;
    const double barSec = 4.0 * period * framesToSec;
    first = std::fmod(first, barSec);
    if (first < 0.0) first += barSec;
    out.bpm = (float)bpm;
    out.firstBeat = first;
    out.confidence = conf;
    out.beatsPerBar = 4;
    if (local.empty()) out.bpmMin = out.bpmMax = (float)bpm;
    return true;
}

}  // namespace fx
