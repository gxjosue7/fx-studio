#include "DjPerformance.h"

#include <algorithm>
#include <cmath>

namespace fx {

// ------------------------------------------------------------------------------------- TailFx
// Levels of the generated PERF sounds, measured against a mastered track (-11 dBFS RMS) in the host test "perf: levels": the
// noise riser added only ~1 dB at its peak, the vinyl noise sat 37 dB under the music, and the echo / reverb tails started 4-5 dB
// under the dry sound and died quickly. They are now raised (the master limiter keeps the sum under the ceiling).
static constexpr float kEchoOut = 1.45f;        // +3.2 dB: echo / ping-pong / spiral repeats
static constexpr float kReverbOut = 0.85f;      // +4.6 dB (was 0.5): reverb tails
static constexpr float kNoiseSweepLevel = 0.8f;  // was 0.35 (+7.2 dB): the 4-beat noise riser
static constexpr float kVinylHiss = 0.12f;      // was 0.01 (+21.6 dB): vinyl hiss
static constexpr float kVinylCrackle = 0.55f;   // was 0.25 (+6.8 dB): vinyl crackles

void TailFx::prepare(float sr) {
    sr_ = sr;
    size_ = (int)(sr * 3.0f) + 8;
    dl_.assign((size_t)size_, 0.0f);
    dr_.assign((size_t)size_, 0.0f);
    static const int kComb[4] = {1116, 1188, 1277, 1356};
    static const int kAp[2] = {556, 441};
    const float k = sr / 44100.0f;
    for (int c = 0; c < 8; ++c) comb_[c].assign((size_t)std::max(8, (int)((kComb[c % 4] + (c >= 4 ? 23 : 0)) * k)), 0.0f);
    for (int a = 0; a < 4; ++a) ap_[a].assign((size_t)std::max(8, (int)((kAp[a % 2] + (a >= 2 ? 23 : 0)) * k)), 0.0f);
    reset();
}

void TailFx::reset() {
    std::fill(dl_.begin(), dl_.end(), 0.0f);
    std::fill(dr_.begin(), dr_.end(), 0.0f);
    for (auto& c : comb_) std::fill(c.begin(), c.end(), 0.0f);
    for (auto& a : ap_) std::fill(a.begin(), a.end(), 0.0f);
    for (float& v : combLp_) v = 0.0f;
    w_ = 0;
    lpL_ = lpR_ = energy_ = 0.0f;
    active_ = false;
    quiet_ = 0;
    t_ = 0.0;
}

void TailFx::start(int mode, double beatSec) {
    if (!active_) reset();
    mode_ = mode;
    setTempo(beatSec);
    fb_ = mode == kPingPong ? 0.72f : mode == kSpiral ? 0.74f : 0.62f;
    t_ = 0.0;
    active_ = true;
    quiet_ = 0;
}

float TailFx::readDelay(const std::vector<float>& buf, double d) const {
    d = std::max(1.0, std::min((double)size_ - 3.0, d));
    double rp = (double)w_ - d;
    while (rp < 0.0) rp += size_;
    const int i = (int)rp;
    const float f = (float)(rp - i);
    const float a = buf[(size_t)i], b = buf[(size_t)((i + 1) % size_)];
    return a + (b - a) * f;
}

void TailFx::process(const float* inL, const float* inR, float inGain, float* outL, float* outR, int n) {
    if (!active_ && inGain <= 0.0f) return;
    active_ = true;
    for (int i = 0; i < n; ++i) {
        const float xl = inL[i] * inGain, xr = inR[i] * inGain;
        float yl = 0.0f, yr = 0.0f;
        if (mode_ == kReverb || mode_ == kEchoReverb) {
            // reverb: mono-summed input into 4 damped combs per channel, then 2 all-passes
            const float in = (xl + xr) * 0.5f * 0.35f;
            float s[2] = {0.0f, 0.0f};
            for (int c = 0; c < 8; ++c) {
                auto& b = comb_[c];
                int& ix = combIdx_[c];
                const float o = b[(size_t)ix];
                combLp_[c] = o * 0.75f + combLp_[c] * 0.25f;
                b[(size_t)ix] = flushDenorm(in + combLp_[c] * 0.86f);
                ix = (ix + 1) % (int)b.size();
                s[c / 4] += o;
            }
            for (int a = 0; a < 4; ++a) {
                auto& b = ap_[a];
                int& ix = apIdx_[a];
                const float bo = b[(size_t)ix];
                float& v = s[a / 2];
                const float o = -v + bo;
                b[(size_t)ix] = flushDenorm(v + bo * 0.5f);
                ix = (ix + 1) % (int)b.size();
                v = o;
            }
            yl += s[0] * kReverbOut;
            yr += s[1] * kReverbOut;
        }
        if (mode_ != kReverb) {
            double d;
            if (mode_ == kPingPong) d = beatSec_ * 0.25 * sr_;
            else if (mode_ == kSpiral) {
                const double u = std::min(1.0, t_ / (2.0 * beatSec_ * sr_));
                d = beatSec_ * sr_ * 0.5 * std::pow(0.125, u);  // 1/2 beat → 1/16 beat: accelerating, rising repeats
            } else d = beatSec_ * 0.75 * sr_;
            const float el = readDelay(dl_, d), er = readDelay(dr_, d);
            lpL_ += 0.45f * (el - lpL_);
            lpR_ += 0.45f * (er - lpR_);
            if (mode_ == kPingPong) {
                dl_[(size_t)w_] = flushDenorm(xl * 0.7f + xr * 0.3f + lpR_ * fb_);
                dr_[(size_t)w_] = flushDenorm(lpL_ * fb_);
            } else {
                dl_[(size_t)w_] = flushDenorm(xl + lpL_ * fb_);
                dr_[(size_t)w_] = flushDenorm(xr + lpR_ * fb_);
            }
            yl += el * kEchoOut;
            yr += er * kEchoOut;
        } else {
            dl_[(size_t)w_] = dr_[(size_t)w_] = 0.0f;
        }
        w_ = (w_ + 1) % size_;
        t_ += 1.0;
        if (!std::isfinite(yl) || !std::isfinite(yr)) { reset(); return; }
        outL[i] += yl;
        outR[i] += yr;
        const float e = std::fabs(yl) + std::fabs(yr) + std::fabs(xl) + std::fabs(xr);
        energy_ = std::max(e, energy_ * 0.9995f);
    }
    if (energy_ < 3e-5f && inGain <= 0.0f) {
        if ((quiet_ += n) > (int)(0.3f * sr_)) reset();
    } else quiet_ = 0;
}

// ------------------------------------------------------------------------------------ PerfPost
void PerfPost::prepare(float sr) {
    sr_ = sr;
    reset();
}

void PerfPost::reset() {
    mask_ = 0;
    gateEnv_ = 1.0f;
    for (auto& s : svf_) s.reset();
    noiseF_.reset();
    sweepKind_ = 0;
    sweepMix_ = 0.0f;
    cutoff_ = 20000.0f;
    noiseStartBeat_ = -1.0;
    noiseLevel_ = 0.0f;
    hissLp_ = crackle_ = 0.0f;
}

bool PerfPost::on(int id) const { return perfIsPost(id) && (mask_ & (1u << (id - kPfGate8))) != 0; }

void PerfPost::set(int id, bool on, double beat) {
    if (!perfIsPost(id)) return;
    const uint32_t bit = 1u << (id - kPfGate8);
    if (on) mask_ |= bit; else mask_ &= ~bit;
    if (id == kPfSweepUp || id == kPfSweepDown || id == kPfFilterDrop) {
        if (on) {
            // one filter: the newest sweep wins
            for (int other : {kPfSweepUp, kPfSweepDown, kPfFilterDrop}) if (other != id) mask_ &= ~(1u << (other - kPfGate8));
            const int kind = id == kPfSweepUp ? 1 : id == kPfSweepDown ? 2 : 3;
            if (sweepKind_ != kind || sweepMix_ <= 0.0f) { for (auto& s : svf_) s.reset(); cutoff_ = kind == 1 ? 20.0f : 20000.0f; }
            sweepKind_ = kind;
            sweepStartBeat_ = beat;
        }
    }
    if (id == kPfNoiseSweep && on) { noiseStartBeat_ = beat; noiseF_.reset(); }
}

void PerfPost::process(float* l, float* r, int n, double beat, double bpf) {
    if (!anyOn()) return;
    const bool grid = bpf > 0.0;
    const double step = grid ? bpf : 2.0 / sr_;  // free clock: 120 BPM
    double b = grid ? beat : freeBeat_;
    const bool gate8 = on(kPfGate8), gate16 = on(kPfGate16);
    const bool sweepOn = on(kPfSweepUp) || on(kPfSweepDown) || on(kPfFilterDrop);
    const bool noiseOn = on(kPfNoiseSweep);
    const bool vinyl = on(kPfVinylNoise);
    const float ramp = 1.0f / (0.002f * sr_);
    const float mixStep = 1.0f / (0.015f * sr_);
    for (int i = 0; i < n; ++i, b += step) {
        float a = l[i], c = r[i];
        // ---- filter sweeps ----
        const float mt = sweepOn ? 1.0f : 0.0f;
        sweepMix_ = sweepMix_ < mt ? std::min(mt, sweepMix_ + mixStep) : std::max(mt, sweepMix_ - mixStep);
        if (sweepMix_ > 0.0f && sweepKind_ != 0) {
            if ((i & 15) == 0) {
                const double u = std::max(0.0, b - sweepStartBeat_);
                float target;
                if (sweepKind_ == 1) target = (float)(20.0 * std::pow(400.0, std::min(1.0, u / 4.0)));          // HP 20 Hz → 8 kHz in 4 beats
                else if (sweepKind_ == 2) target = (float)(20000.0 * std::pow(0.01, std::min(1.0, u / 4.0)));  // LP 20 kHz → 200 Hz in 4 beats
                else target = (float)(20000.0 * std::pow(0.006, std::min(1.0, u / 0.5)));                      // drop: 120 Hz in 1/2 beat
                cutoff_ = target;
                for (auto& s : svf_) s.set(sr_, cutoff_, 1.1f);
            }
            svf_[0].process(a);
            svf_[1].process(c);
            const float fa = sweepKind_ == 1 ? svf_[0].hp : svf_[0].lp, fc = sweepKind_ == 1 ? svf_[1].hp : svf_[1].lp;
            a += (fa - a) * sweepMix_;
            c += (fc - c) * sweepMix_;
        }
        // ---- beat-locked gate (transform) ----
        if (gate8 || gate16) {
            const double div = gate16 ? 0.25 : 0.5;
            const double ph = b / div - std::floor(b / div);
            const float target = ph < 0.5 ? 1.0f : 0.0f;
            gateEnv_ = gateEnv_ < target ? std::min(target, gateEnv_ + ramp) : std::max(target, gateEnv_ - ramp);
        } else gateEnv_ = std::min(1.0f, gateEnv_ + ramp);
        a *= gateEnv_;
        c *= gateEnv_;
        // ---- noise sweep: 4-beat white-noise riser, band-pass rising 300 Hz → 12 kHz ----
        if (noiseOn && noiseStartBeat_ >= 0.0) {
            const double u = (b - noiseStartBeat_) / 4.0;
            if (u >= 1.0) { mask_ &= ~(1u << (kPfNoiseSweep - kPfGate8)); }
            else {
                const float uu = (float)std::max(0.0, u);
                if ((i & 15) == 0) noiseF_.set(sr_, 300.0f * std::pow(40.0f, uu), 2.0f);
                noiseLevel_ = kNoiseSweepLevel * uu * uu;
            }
        } else noiseLevel_ = std::max(0.0f, noiseLevel_ - 1.0f / (0.01f * sr_));
        if (noiseLevel_ > 0.0f) {
            noiseF_.process(rnd());
            const float nz = noiseF_.bp * noiseLevel_;
            a += nz;
            c += nz;
        }
        // ---- vinyl noise: hiss + sparse crackles ----
        if (vinyl) {
            hissLp_ += 0.08f * (rnd() * kVinylHiss - hissLp_);
            if (rnd() > 0.9993f) crackle_ = kVinylCrackle * (0.4f + 0.6f * std::fabs(rnd()));
            const float cr = crackle_ * rnd();
            crackle_ *= 0.86f;
            a += hissLp_ + cr;
            c += hissLp_ * 0.9f + cr;
        }
        l[i] = a;
        r[i] = c;
    }
    freeBeat_ = grid ? freeBeat_ : b;
}

}  // namespace fx
