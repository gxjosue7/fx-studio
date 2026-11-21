#include "DrumEffects.h"

#include <cstring>

namespace fx {

namespace {
std::atomic<float> gTempo{120.0f};

float beatsToSamples(float beats, float sr) { return beats * 60.0f / clampf(drumTempo(), 20.0f, 400.0f) * sr; }

// ---------------------------------------------------------------------------------------------
// Punch Enhancer: transient boost driven by fast/slow envelopes + low-shelf weight.
class PunchEnhancer final : public Effect {
    enum { kAmount, kLow, kAttack, kMix };

public:
    void prepare(float s, int mb) override { Effect::prepare(s, mb); mix_.setup(sr, 20.0f); gain_.setup(sr, 0.5f); }
    void reset() override { fast_.reset(); slow_.reset(); for (auto& b : shelf_) b.reset(); }

protected:
    void update() override {
        fast_.setup(sr, 0.3f, std::max(1.0f, p[kAttack]));
        slow_.setup(sr, p[kAttack] * 3.0f, 80.0f);
        for (auto& b : shelf_) b.set(Biquad::LowShelf, sr, p[kLow], 0.8f, 6.0f * p[kAmount]);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float m = std::max(std::fabs(l[i]), std::fabs(r[i]));
            const float f = fast_.process(m), s = slow_.process(m);
            const float tr = clampf(f / (s + 1e-5f) - 1.0f, 0.0f, 2.0f);
            gain_.setTarget(1.0f + p[kAmount] * 1.8f * tr);
            const float g = gain_.next(), w = mix_.next();
            const float a = shelf_[0].process(l[i]) * g, b = shelf_[1].process(r[i]) * g;
            l[i] = lerpf(l[i], a, w);
            r[i] = lerpf(r[i], b, w);
        }
    }

private:
    EnvelopeFollower fast_, slow_;
    Biquad shelf_[2];
    Smoother mix_, gain_;
};

// Transient Shaper: independent attack and sustain gain (differential envelopes). The audio is
// delayed by a 1.5 ms look-ahead so the gain change lands on the transient itself.
class TransientShaper final : public Effect {
    enum { kAttackAmt, kSustainAmt, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        fast_.setup(sr, 0.3f, 30.0f);
        slow_.setup(sr, 20.0f, 30.0f);
        susFast_.setup(sr, 0.3f, 25.0f);
        susSlow_.setup(sr, 0.3f, 250.0f);
        gain_.setup(sr, 0.4f);
        mix_.setup(sr, 20.0f);
        la_ = std::max(4, (int)(0.0015f * sr));
        dl_.allocate(la_ + 4);
        dr_.allocate(la_ + 4);
    }
    void reset() override {
        fast_.reset(); slow_.reset(); susFast_.reset(); susSlow_.reset(); gain_.snap(1.0f);
        dl_.clear(); dr_.clear();
    }

protected:
    void update() override { target(mix_, p[kMix]); }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float m = std::max(std::fabs(l[i]), std::fabs(r[i]));
            const float f = fast_.process(m), sl = slow_.process(m), sf = susFast_.process(m), ss = susSlow_.process(m);
            if ((i & 3) == 0) {  // gain computer at 1/4 rate (the 0.4 ms smoother interpolates)
                const float att = clampf(f / (sl + 1e-5f) - 1.0f, 0.0f, 3.0f) / 3.0f;
                const float sus = clampf(ss / (sf + 1e-5f) - 1.0f, 0.0f, 3.0f) / 3.0f;
                gain_.setTarget(std::exp(0.115129255f * 15.0f * (p[kAttackAmt] * att + p[kSustainAmt] * sus)));
            }
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float a = dl_.tapInt(la_), b = dr_.tapInt(la_);
            const float g = gain_.next(), w = mix_.next();
            l[i] = lerpf(a, a * g, w);
            r[i] = lerpf(b, b * g, w);
        }
    }

private:
    EnvelopeFollower fast_, slow_, susFast_, susSlow_;
    Smoother gain_, mix_;
    DelayLine dl_, dr_;
    int la_ = 72;
};

// Feed-forward compressor with soft knee (dB domain, stereo linked).
struct CompCore {
    float thr = -18, ratio = 4, knee = 6, att = 0.9f, rel = 0.99f, gr = 0, kneeLin = 0.1f;
    void setup(float sr, float attackMs, float releaseMs) {
        kneeLin = dbToGain(thr - knee * 0.5f);
        att = std::exp(-1.0f / (0.001f * std::max(0.05f, attackMs) * sr));
        rel = std::exp(-1.0f / (0.001f * std::max(1.0f, releaseMs) * sr));
    }
    // returns gain reduction in dB (>= 0)
    float process(float peak) {
        float want = 0.0f;
        if (peak > kneeLin) {  // below the knee no log is needed
            const float over = gainToDb(peak) - thr;
            if (over >= knee * 0.5f) want = over * (1.0f - 1.0f / ratio);
            else if (over > -knee * 0.5f) { const float x = over + knee * 0.5f; want = (1.0f - 1.0f / ratio) * x * x / (2.0f * knee); }
        }
        const float c = want > gr ? att : rel;
        gr = flushDenorm(want + (gr - want) * c);
        return gr;
    }
    void reset() { gr = 0; }
};

class DrumCompressor final : public Effect {
    enum { kThr, kRatio, kAttack, kRelease, kMakeup, kMix };

public:
    void prepare(float s, int mb) override { Effect::prepare(s, mb); mix_.setup(sr, 20.0f); makeup_.setup(sr, 20.0f); }
    void reset() override { c_.reset(); }

protected:
    void update() override {
        c_.thr = p[kThr];
        c_.ratio = std::max(1.0f, p[kRatio]);
        c_.setup(sr, p[kAttack], p[kRelease]);
        target(makeup_, dbToGain(p[kMakeup]));
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float gr = c_.process(std::max(std::fabs(l[i]), std::fabs(r[i])));
            const float g = (gr > 1e-4f ? std::exp(-0.115129255f * gr) : 1.0f) * makeup_.next(), w = mix_.next();
            l[i] = lerpf(l[i], l[i] * g, w);
            r[i] = lerpf(r[i], r[i] * g, w);
        }
    }

private:
    CompCore c_;
    Smoother mix_, makeup_;
};

// Parallel ("New York") compression: heavily squashed copy blended under the dry signal.
class ParallelComp final : public Effect {
    enum { kBlend, kSquash, kRelease };

public:
    void prepare(float s, int mb) override { Effect::prepare(s, mb); blend_.setup(sr, 20.0f); }
    void reset() override { c_.reset(); }

protected:
    void update() override {
        c_.thr = p[kSquash];
        c_.ratio = 12.0f;
        c_.knee = 3.0f;
        c_.setup(sr, 1.0f, p[kRelease]);
        makeup_ = dbToGain(-p[kSquash] * (1.0f - 1.0f / 12.0f) * 0.5f);
        target(blend_, p[kBlend]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float gr = c_.process(std::max(std::fabs(l[i]), std::fabs(r[i])));
            const float g = (gr > 1e-4f ? std::exp(-0.115129255f * gr) : 1.0f) * makeup_ * blend_.next();
            l[i] += l[i] * g;
            r[i] += r[i] * g;
        }
    }

private:
    CompCore c_;
    Smoother blend_;
    float makeup_ = 1.0f;
};

// Look-ahead brickwall limiter (1.5 ms), sliding-window minimum of the required gain.
class DrumLimiter final : public Effect {
    enum { kInput, kCeiling, kRelease };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        la_ = std::max(8, (int)(0.0015f * sr));
        dl_.allocate(la_ + 4);
        dr_.allocate(la_ + 4);
        qv_.assign((size_t)la_ + 2, 1.0f);
        qi_.assign((size_t)la_ + 2, 0);
        att_ = std::exp(-1.0f / (0.35f * (float)la_));
        in_.setup(sr, 20.0f);
    }
    void reset() override {
        dl_.clear(); dr_.clear();
        head_ = tail_ = 0; t_ = 0; g_ = 1.0f;
    }

protected:
    void update() override {
        target(in_, dbToGain(p[kInput]));
        ceil_ = dbToGain(p[kCeiling]);
        rel_ = std::exp(-1.0f / (0.001f * std::max(5.0f, p[kRelease]) * sr));
    }
    void process(float* l, float* r, int n) override {
        const int cap = (int)qv_.size();
        for (int i = 0; i < n; ++i) {
            const float gi = in_.next();
            const float a = l[i] * gi, b = r[i] * gi;
            const float pk = std::max(std::fabs(a), std::fabs(b));
            const float need = pk > ceil_ ? ceil_ / pk : 1.0f;
            // push (t_, need) into monotonic deque (increasing values from head)
            while (head_ != tail_ && qv_[(size_t)((tail_ - 1 + cap) % cap)] >= need) tail_ = (tail_ - 1 + cap) % cap;
            qv_[(size_t)tail_] = need;
            qi_[(size_t)tail_] = t_;
            tail_ = (tail_ + 1) % cap;
            while (qi_[(size_t)head_] <= t_ - la_) head_ = (head_ + 1) % cap;
            const float want = qv_[(size_t)head_];
            g_ = want < g_ ? want + (g_ - want) * att_ : want + (g_ - want) * rel_;
            ++t_;
            dl_.push(a);
            dr_.push(b);
            const float g = std::min(g_, want);
            l[i] = clampf(dl_.tapInt(la_) * g, -ceil_, ceil_);
            r[i] = clampf(dr_.tapInt(la_) * g, -ceil_, ceil_);
        }
    }

private:
    int la_ = 72, head_ = 0, tail_ = 0, t_ = 0;
    DelayLine dl_, dr_;
    std::vector<float> qv_;
    std::vector<int> qi_;
    float g_ = 1.0f, att_ = 0.9f, rel_ = 0.999f, ceil_ = 0.97f;
    Smoother in_;
};

// Soft / hard clippers (anti-aliased).
template <class Shaper>
class Clipper final : public Effect {
    enum { kDrive, kCeiling, kMix };

public:
    void prepare(float s, int mb) override { Effect::prepare(s, mb); drive_.setup(sr, 20.0f); mix_.setup(sr, 20.0f); }
    void reset() override { sh_[0].reset(); sh_[1].reset(); }

protected:
    void update() override {
        target(drive_, dbToGain(p[kDrive]));
        ceil_ = dbToGain(p[kCeiling]);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float d = drive_.next() / ceil_, w = mix_.next();
            const float a = sh_[0].process(l[i] * d) * ceil_, b = sh_[1].process(r[i] * d) * ceil_;
            l[i] = lerpf(l[i], a, w);
            r[i] = lerpf(r[i], b, w);
        }
    }

private:
    Shaper sh_[2];
    Smoother drive_, mix_;
    float ceil_ = 0.9f;
};

// Noise gate with hold and range (classic gated drums).
class DrumGate final : public Effect {
    enum { kThr, kAttack, kHold, kRelease, kRange };

public:
    void prepare(float s, int mb) override { Effect::prepare(s, mb); det_.setup(sr, 0.1f, 5.0f); }
    void reset() override { det_.reset(); g_ = 0.0f; hold_ = 0; open_ = false; }

protected:
    void update() override {
        thr_ = dbToGain(p[kThr]);
        att_ = std::exp(-1.0f / (0.001f * std::max(0.05f, p[kAttack]) * sr));
        rel_ = std::exp(-1.0f / (0.001f * std::max(1.0f, p[kRelease]) * sr));
        holdN_ = (int)(p[kHold] * 0.001f * sr);
        floor_ = dbToGain(p[kRange]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float e = det_.process(std::max(std::fabs(l[i]), std::fabs(r[i])));
            if (e > thr_) { open_ = true; hold_ = holdN_; }
            else if (e < thr_ * 0.7f) { if (hold_ > 0) --hold_; else open_ = false; }
            const float want = open_ ? 1.0f : floor_;
            g_ = want + (g_ - want) * (want > g_ ? att_ : rel_);
            l[i] *= g_;
            r[i] *= g_;
        }
    }

private:
    EnvelopeFollower det_;
    float thr_ = 0.03f, att_ = 0.9f, rel_ = 0.99f, floor_ = 0.0f, g_ = 0.0f;
    int holdN_ = 0, hold_ = 0;
    bool open_ = false;
};

// Pitch Drop / Rise: pitch envelope that glides from the original pitch (restarts on each hit
// when used on a pad, or when switched on when used on a bus).
class PitchBend final : public Effect {
    enum { kDirection, kSemis, kTime, kCurve, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        for (auto& ps : ps_) { ps.prepare(sr, 80.0f); ps.setWindowMs(35.0f); }
        mix_.setup(sr, 15.0f);
        t_ = 1e9f;
    }
    void reset() override { for (auto& ps : ps_) ps.clear(); t_ = 1e9f; }
    void onActivate() override { t_ = 0.0f; }

protected:
    void update() override { target(mix_, p[kMix]); }
    void process(float* l, float* r, int n) override {
        const float len = std::max(0.02f, p[kTime] * 0.001f) * sr;
        const float sign = p[kDirection] > 0.5f ? 1.0f : -1.0f;
        for (int i = 0; i < n; ++i) {
            if ((i & 15) == 0) {
                const float u = clampf(t_ / len, 0.0f, 1.0f);
                const float c = p[kCurve];
                const float shaped = (1.0f - c) * u + c * (1.0f - (1.0f - u) * (1.0f - u));
                const float ratio = std::pow(2.0f, sign * p[kSemis] * shaped / 12.0f);
                ps_[0].setRatio(ratio);
                ps_[1].setRatio(ratio);
            }
            t_ += 1.0f;
            const float w = mix_.next();
            const float a = ps_[0].process(l[i]), b = ps_[1].process(r[i]);
            l[i] = lerpf(l[i], a, w);
            r[i] = lerpf(r[i], b, w);
        }
    }

private:
    PitchShifter ps_[2];
    Smoother mix_;
    float t_ = 1e9f;
};

// Stereo spread: mid/side width + Haas-style decorrelation, lows kept mono.
class StereoSpread final : public Effect {
    enum { kWidth, kHaas, kLowMono, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        d_.allocate((int)(0.035f * sr) + 8);
        width_.setup(sr, 30.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { d_.clear(); hpD_.reset(); hpS_.reset(); }

protected:
    void update() override {
        target(width_, p[kWidth]);
        target(mix_, p[kMix]);
        delay_ = std::max(1.0f, p[kHaas] * 0.001f * sr);
        hpD_.setCutoff(sr, p[kLowMono]);
        hpS_.setCutoff(sr, p[kLowMono]);
    }
    void process(float* l, float* r, int n) override {
        const bool haas = p[kHaas] > 0.5f;
        for (int i = 0; i < n; ++i) {
            const float m = 0.5f * (l[i] + r[i]);
            float s = 0.5f * (l[i] - r[i]);
            d_.push(m);
            if (haas) s += 0.5f * hpD_.highpass(d_.tapLinear(delay_));
            const float w = width_.next();
            const float sw = hpS_.highpass(s * w);  // side high-passed: lows stay mono
            const float a = m + sw, b = m - sw, x = mix_.next();
            l[i] = lerpf(l[i], a, x);
            r[i] = lerpf(r[i], b, x);
        }
    }

private:
    DelayLine d_;
    OnePole hpD_, hpS_;
    Smoother width_, mix_;
    float delay_ = 500.0f;
};

// Beat Repeat: from the moment it is switched on, records one tempo-synced division and repeats
// it (gate length and per-repeat decay), with short crossfades at the loop points.
class BeatRepeat final : public Effect {
    enum { kDivision, kGate, kDecay, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        max_ = (int)(2.0f * sr);
        bl_.assign((size_t)max_, 0.0f);
        br_.assign((size_t)max_, 0.0f);
        mix_.setup(sr, 10.0f);
        state_ = 0;
    }
    void reset() override { state_ = 0; pos_ = 0; }
    void onActivate() override {
        static const float beats[] = {1.0f, 0.5f, 0.25f, 0.125f};
        const int d = (int)(clampf(p[kDivision], 0.0f, 3.0f) + 0.5f);
        len_ = std::min(max_, std::max(64, (int)beatsToSamples(beats[d], sr)));
        state_ = 1;
        pos_ = 0;
        level_ = 1.0f;
    }
    void onRelease() override { state_ = 0; }

protected:
    void update() override { target(mix_, p[kMix]); }
    void process(float* l, float* r, int n) override {
        const int fade = std::max(8, (int)(0.002f * sr));
        for (int i = 0; i < n; ++i) {
            const float w = mix_.next();
            if (state_ == 1) {  // capturing: pass audio through while recording
                bl_[(size_t)pos_] = l[i];
                br_[(size_t)pos_] = r[i];
                if (++pos_ >= len_) { state_ = 2; pos_ = 0; }
            } else if (state_ == 2) {
                const int gateLen = std::max(fade * 2, (int)(p[kGate] * (float)len_));
                float env = 1.0f;
                if (pos_ < fade) env = (float)pos_ / (float)fade;
                if (pos_ > gateLen - fade) env = std::max(0.0f, (float)(gateLen - pos_) / (float)fade);
                if (pos_ >= gateLen) env = 0.0f;
                const float a = bl_[(size_t)pos_] * env * level_, b = br_[(size_t)pos_] * env * level_;
                l[i] = lerpf(l[i], a, w);
                r[i] = lerpf(r[i], b, w);
                if (++pos_ >= len_) { pos_ = 0; level_ *= 1.0f - p[kDecay]; }
            }
        }
    }

private:
    std::vector<float> bl_, br_;
    int max_ = 96000, len_ = 12000, pos_ = 0, state_ = 0;
    float level_ = 1.0f;
    Smoother mix_;
};

// Tempo-synced stereo delay with filtered feedback and optional ping-pong.
class DrumDelay final : public Effect {
    enum { kDivision, kFeedback, kTone, kLowCut, kPingPong, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)(2.1f * sr));
        dr_.allocate((int)(2.1f * sr));
        time_.setup(sr, 120.0f);
        mix_.setup(sr, 20.0f);
        fb_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); for (auto& f : lp_) f.reset(); for (auto& f : hp_) f.reset(); }

protected:
    void update() override {
        target(mix_, p[kMix]);
        target(fb_, p[kFeedback]);
        for (auto& f : lp_) f.setCutoff(sr, p[kTone]);
        for (auto& f : hp_) f.setCutoff(sr, p[kLowCut]);
    }
    void process(float* l, float* r, int n) override {
        static const float beats[] = {1.0f, 0.5f, 0.75f, 0.25f, 2.0f / 3.0f, 1.0f / 3.0f};
        const int d = (int)(clampf(p[kDivision], 0.0f, 5.0f) + 0.5f);
        const float want = clampf(beatsToSamples(beats[d], sr), 16.0f, dl_.maxDelay() - 4.0f);
        if (!primedTime_) { time_.snap(want); primedTime_ = true; }
        time_.setTarget(want);
        const bool pp = p[kPingPong] > 0.5f;
        for (int i = 0; i < n; ++i) {
            const float t = time_.next(), f = fb_.next(), w = mix_.next();
            const float yl = dl_.tapLinear(t), yr = dr_.tapLinear(t);
            const float fl = hp_[0].highpass(lp_[0].lowpass(yl)), fr = hp_[1].highpass(lp_[1].lowpass(yr));
            if (pp) {
                dl_.push(flushDenorm(0.5f * (l[i] + r[i]) + fr * f));
                dr_.push(flushDenorm(fl * f));
            } else {
                dl_.push(flushDenorm(l[i] + fl * f));
                dr_.push(flushDenorm(r[i] + fr * f));
            }
            float dry, wet;
            mixLaw(w, dry, wet);
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lp_[2], hp_[2];
    Smoother time_, mix_, fb_;
    bool primedTime_ = false;
};

// Drum reverb: room / plate / hall / gated voicings of the FDN, tuned for percussive material.
class DrumReverb final : public Effect {
    enum { kType, kSize, kDecay, kDamping, kPredelay, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        fdn_.prepare(sr, 2.0f, 100.0f);
        mix_.setup(sr, 20.0f);
        env_.setup(sr, 0.5f, 30.0f);
        gate_.setup(sr, 3.0f);
    }
    void reset() override { fdn_.clear(); env_.reset(); gate_.snap(0.0f); hold_ = 0; }

protected:
    void update() override {
        const int t = (int)(p[kType] + 0.5f);
        float size = p[kSize], diff = 0.7f, mod = 0.1f, damp = p[kDamping], decay = p[kDecay];
        if (t == 1) { size *= 0.6f; diff = 0.9f; mod = 0.2f; damp *= 0.5f; }
        else if (t == 2) { size = 0.4f + 0.6f * size; diff = 0.8f; mod = 0.3f; }
        else if (t == 3) { decay = 2.5f; diff = 0.85f; }
        gated_ = t == 3;
        holdN_ = (int)((0.08f + 0.3f * p[kSize]) * sr);
        fdn_.set(size, decay, damp, diff, mod, p[kPredelay]);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            float wl, wr;
            fdn_.tick(l[i], r[i], wl, wr);
            if (gated_) {
                const float e = env_.process(std::max(std::fabs(l[i]), std::fabs(r[i])));
                if (e > 0.02f) hold_ = holdN_;
                else if (hold_ > 0) --hold_;
                gate_.setTarget(hold_ > 0 ? 1.0f : 0.0f);
                const float g = gate_.next();
                wl *= g;
                wr *= g;
            }
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * wet * 1.4f;
            r[i] = r[i] * dry + wr * wet * 1.4f;
        }
    }

private:
    FdnReverb fdn_;
    Smoother mix_, gate_;
    EnvelopeFollower env_;
    bool gated_ = false;
    int holdN_ = 9600, hold_ = 0;
};

// Tempo-synced filter sweep (up, down or up-down) over 1/2 .. 4 bars.
class FilterSweep final : public Effect {
    enum { kType, kPeriod, kShape, kResonance, kMin, kMax, kMix };

public:
    void prepare(float s, int mb) override { Effect::prepare(s, mb); mix_.setup(sr, 20.0f); phase_ = 0.0; }
    void reset() override { f_[0].reset(); f_[1].reset(); phase_ = 0.0; }
    void onActivate() override { phase_ = 0.0; }

protected:
    void update() override { target(mix_, p[kMix]); }
    void process(float* l, float* r, int n) override {
        static const float bars[] = {0.5f, 1.0f, 2.0f, 4.0f};
        const int pi = (int)(clampf(p[kPeriod], 0.0f, 3.0f) + 0.5f);
        const double len = std::max(64.0f, beatsToSamples(bars[pi] * 4.0f, sr));
        const int type = (int)(p[kType] + 0.5f), shape = (int)(p[kShape] + 0.5f);
        const float lo = std::min(p[kMin], p[kMax]), hi = std::max(p[kMin], p[kMax]);
        for (int i = 0; i < n; ++i) {
            if ((i & 15) == 0) {
                const double ph = phase_ / len;
                float u;
                if (shape == 2) { const double fr = ph - std::floor(ph); u = (float)(fr < 0.5 ? fr * 2.0 : 2.0 - fr * 2.0); }
                else u = (float)std::min(1.0, ph);
                if (shape == 1) u = 1.0f - u;
                const float hz = lo * std::pow(hi / lo, u);
                f_[0].set(sr, hz, p[kResonance]);
                f_[1].set(sr, hz, p[kResonance]);
            }
            phase_ += 1.0;
            const float w = mix_.next();
            f_[0].process(l[i]);
            f_[1].process(r[i]);
            const float a = type == 0 ? f_[0].lp : type == 1 ? f_[0].hp : f_[0].bp * f_[0].k;
            const float b = type == 0 ? f_[1].lp : type == 1 ? f_[1].hp : f_[1].bp * f_[1].k;
            l[i] = lerpf(l[i], a, w);
            r[i] = lerpf(r[i], b, w);
        }
    }

private:
    Svf f_[2];
    Smoother mix_;
    double phase_ = 0.0;
};

template <class T>
std::unique_ptr<Effect> make() { return std::unique_ptr<Effect>(new T()); }

using S = Scale;
ParamSpec lin(const char* id, const char* name, float mn, float mx, float df, const char* unit = "") { return {id, name, mn, mx, df, unit, S::Linear, nullptr}; }
ParamSpec lg(const char* id, const char* name, float mn, float mx, float df, const char* unit) { return {id, name, mn, mx, df, unit, S::Log, nullptr}; }
ParamSpec ch(const char* id, const char* name, const char* choices, float df, int count) { return {id, name, 0.0f, (float)(count - 1), df, "", S::Choice, choices}; }
ParamSpec pct(const char* id, const char* name, float df, float mx = 1.0f) { return lin(id, name, 0.0f, mx, df, "%"); }
ParamSpec mix(float df) { return pct("mix", "Wet/Dry", df); }

std::vector<EffectInfo> buildDrumFx() {
    constexpr Category X = Category::Distortion, D = Category::Delay, R = Category::Reverb, F = Category::Filter,
                       P = Category::Pitch, M = Category::Modulation;
    std::vector<EffectInfo> v;
    v.push_back({"punch", "Punch Enhancer", X, "Realça o ataque e o peso grave de cada batida.",
                 {pct("amount", "Amount", 0.5f), lg("low", "Low Freq", 40, 200, 80, "Hz"), lg("attack", "Attack Window", 1, 30, 6, "ms"), mix(1.0f)},
                 false, false, make<PunchEnhancer>});
    v.push_back({"transient", "Transient Shaper", X, "Controla ataque e sustentação independentemente.",
                 {lin("attack", "Attack", -1, 1, 0.5f), lin("sustain", "Sustain", -1, 1, 0.0f), mix(1.0f)},
                 false, false, make<TransientShaper>});
    v.push_back({"drum_comp", "Drum Compressor", X, "Compressor rápido com joelho suave para bateria.",
                 {lin("threshold", "Threshold", -40, 0, -18, "dB"), lin("ratio", "Ratio", 1, 20, 4, ":1"), lg("attack", "Attack", 0.1f, 50, 5, "ms"),
                  lg("release", "Release", 20, 800, 120, "ms"), lin("makeup", "Makeup", 0, 24, 4, "dB"), mix(1.0f)},
                 false, false, make<DrumCompressor>});
    v.push_back({"drum_limiter", "Drum Limiter", X, "Limitador brickwall com look-ahead de 1,5 ms.",
                 {lin("input", "Input Gain", 0, 18, 3, "dB"), lin("ceiling", "Ceiling", -12, 0, -0.5f, "dB"), lg("release", "Release", 10, 500, 80, "ms")},
                 false, false, make<DrumLimiter>});
    v.push_back({"parallel_comp", "Parallel Compression", X, "Compressão pesada misturada por baixo do sinal original.",
                 {pct("blend", "Blend", 0.5f), lin("squash", "Squash", -50, -10, -30, "dB"), lg("release", "Release", 20, 400, 80, "ms")},
                 false, false, make<ParallelComp>});
    v.push_back({"soft_clip", "Soft Clipper", X, "Saturação suave que arredonda os picos.",
                 {lin("drive", "Drive", 0, 24, 6, "dB"), lin("ceiling", "Ceiling", -12, 0, -1, "dB"), mix(1.0f)},
                 false, false, make<Clipper<AdaaTanh>>});
    v.push_back({"hard_clip", "Hard Clipper", X, "Corte rígido (anti-aliasing) para bateria agressiva.",
                 {lin("drive", "Drive", 0, 24, 6, "dB"), lin("ceiling", "Ceiling", -12, 0, -1, "dB"), mix(1.0f)},
                 false, false, make<Clipper<AdaaHardClip>>});
    v.push_back({"drum_gate", "Gate", F, "Noise gate com hold e range (bateria 'gated').",
                 {lin("threshold", "Threshold", -60, 0, -30, "dB"), lg("attack", "Attack", 0.1f, 20, 0.5f, "ms"), lin("hold", "Hold", 0, 500, 40, "ms"),
                  lg("release", "Release", 5, 1000, 120, "ms"), lin("range", "Range", -80, 0, -80, "dB")},
                 false, false, make<DrumGate>});
    v.push_back({"pitch_bend", "Pitch Drop / Rise", P, "Envelope de altura que desce ou sobe a cada batida.",
                 {ch("direction", "Direction", "Drop|Rise", 0, 2), lin("semis", "Amount", 1, 24, 12, "st"), lg("time", "Time", 20, 2000, 300, "ms"),
                  pct("curve", "Curve", 0.5f), mix(1.0f)},
                 false, false, make<PitchBend>});
    v.push_back({"stereo_spread", "Stereo Spread", M, "Abre a imagem estéreo mantendo os graves no centro.",
                 {lin("width", "Width", 0, 2, 1.4f, "x"), lin("haas", "Haas", 0, 30, 12, "ms"), lg("low_mono", "Low Mono", 40, 400, 150, "Hz"), mix(1.0f)},
                 false, false, make<StereoSpread>});
    v.push_back({"beat_repeat", "Beat Repeat", P, "Grava uma divisão do compasso no BPM e a repete.",
                 {ch("division", "Division", "1/4|1/8|1/16|1/32", 2, 4), lin("gate", "Gate", 0.1f, 1.0f, 1.0f, "%"), pct("decay", "Decay", 0.1f), mix(1.0f)},
                 false, false, make<BeatRepeat>});
    v.push_back({"drum_delay", "Drum Delay", D, "Delay sincronizado ao BPM com filtro na realimentação.",
                 {ch("division", "Division", "1/4|1/8|1/8 pontuada|1/16|1/4 tercina|1/8 tercina", 1, 6), pct("feedback", "Feedback", 0.4f, 0.95f),
                  lg("tone", "Tone", 1000, 16000, 6000, "Hz"), lg("low_cut", "Low Cut", 20, 1000, 150, "Hz"), ch("ping_pong", "Ping-Pong", "Off|On", 1, 2), mix(0.35f)},
                 true, true, make<DrumDelay>});
    v.push_back({"drum_reverb", "Drum Reverb", R, "Reverb para bateria: sala, placa, hall ou gated.",
                 {ch("type", "Type", "Room|Plate|Hall|Gated", 0, 4), pct("size", "Size", 0.4f), lin("decay", "Decay", 0.1f, 6.0f, 1.0f, "s"),
                  pct("damping", "Damping", 0.5f), lin("predelay", "Pre-delay", 0, 80, 5, "ms"), mix(0.3f)},
                 true, true, make<DrumReverb>});
    v.push_back({"filter_sweep", "Filter Sweep", F, "Varredura de filtro sincronizada ao BPM (1/2 a 4 compassos).",
                 {ch("type", "Type", "Low-pass|High-pass|Band-pass", 0, 3), ch("period", "Period", "1/2 bar|1 bar|2 bars|4 bars", 1, 4),
                  ch("shape", "Shape", "Up|Down|Up-Down", 0, 3), lin("resonance", "Resonance", 0.5f, 8.0f, 2.0f), lg("min", "Min Freq", 20, 2000, 200, "Hz"),
                  lg("max", "Max Freq", 500, 20000, 12000, "Hz"), mix(1.0f)},
                 false, false, make<FilterSweep>});
    return v;
}
}  // namespace

void setDrumTempo(float bpm) { if (std::isfinite(bpm)) gTempo.store(clampf(bpm, 20.0f, 400.0f), std::memory_order_relaxed); }
float drumTempo() { return gTempo.load(std::memory_order_relaxed); }

const std::vector<EffectInfo>& drumOnlyEffects() {
    static const std::vector<EffectInfo> v = buildDrumFx();
    return v;
}

int chainEffectCount() { return (int)(effectRegistry().size() + drumOnlyEffects().size()); }

const EffectInfo* chainEffect(int index) {
    const auto& reg = effectRegistry();
    if (index < 0) return nullptr;
    if (index < (int)reg.size()) return &reg[(size_t)index];
    const auto& d = drumOnlyEffects();
    index -= (int)reg.size();
    return index < (int)d.size() ? &d[(size_t)index] : nullptr;
}

int findChainEffect(const char* id) {
    for (int i = 0; i < chainEffectCount(); ++i)
        if (std::strcmp(chainEffect(i)->id, id) == 0) return i;
    return -1;
}

bool chainEffectRetriggers(int index) {
    const EffectInfo* e = chainEffect(index);
    return e && std::strcmp(e->id, "pitch_bend") == 0;
}

const std::vector<DrumFxEntry>& drumFxLibrary() {
    static const std::vector<DrumFxEntry> lib = {
        {"punch", "impact"}, {"transient", "impact"}, {"drum_comp", "impact"}, {"drum_limiter", "impact"},
        {"parallel_comp", "impact"}, {"soft_clip", "impact"}, {"hard_clip", "impact"}, {"saturation", "impact"},
        {"distortion", "impact"},
        {"drum_reverb", "creative"}, {"drum_delay", "creative"}, {"reverse_delay", "creative"}, {"stutter", "creative"},
        {"beat_repeat", "creative"}, {"glitch", "creative"}, {"bitcrusher", "creative"}, {"lofi", "creative"},
        {"tape_stop", "creative"}, {"pitch_bend", "creative"}, {"drum_gate", "creative"}, {"filter_sweep", "creative"},
        {"stereo_spread", "creative"},
    };
    return lib;
}

}  // namespace fx
