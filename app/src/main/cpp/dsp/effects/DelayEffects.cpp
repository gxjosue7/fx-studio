// A. ECHO & DELAY — 10 effects.
#include "../Effects.h"

namespace fx {
namespace {

inline int samplesFor(float ms, float sr) { return (int)msToSamples(ms, sr) + 64; }

// 1. Echo ---------------------------------------------------------------------------------------
class Echo final : public Effect {
    enum { kTime, kFeedback, kMix, kWidth, kTone };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(2200, sr));
        dr_.allocate(samplesFor(2200, sr));
        time_.setup(sr, 180.0f);
        fb_.setup(sr, 20.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lpL_.reset(); lpR_.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(fb_, p[kFeedback]);
        target(mix_, p[kMix]);
        lpL_.setCutoff(sr, p[kTone]);
        lpR_.setCutoff(sr, p[kTone]);
        width_ = p[kWidth];
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float t = time_.next(), fb = fb_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = dl_.tapLinear(t);
            const float yr = dr_.tapLinear(t * (1.0f + 0.07f * width_));
            dl_.push(l[i] + fb * lpL_.lowpass(yl));
            dr_.push(r[i] + fb * lpR_.lowpass(yr));
            const float mid = 0.5f * (yl + yr), side = 0.5f * (yl - yr) * (2.0f * width_);
            l[i] = l[i] * dry + (mid + side) * wet;
            r[i] = r[i] * dry + (mid - side) * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lpL_, lpR_;
    Smoother time_, fb_, mix_;
    float width_ = 0.5f;
};

// 2. Stereo Echo — independent L/R times with cross-feedback ----------------------------------
class StereoEcho final : public Effect {
    enum { kTimeL, kTimeR, kFeedback, kCross, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(2200, sr));
        dr_.allocate(samplesFor(2200, sr));
        tl_.setup(sr, 180.0f); tr_.setup(sr, 180.0f);
        mix_.setup(sr, 20.0f);
        lpL_.setCutoff(sr, 9000.0f); lpR_.setCutoff(sr, 9000.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lpL_.reset(); lpR_.reset(); }

protected:
    void update() override {
        target(tl_, msToSamples(p[kTimeL], sr));
        target(tr_, msToSamples(p[kTimeR], sr));
        target(mix_, p[kMix]);
        fb_ = p[kFeedback];
        cross_ = p[kCross];
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = dl_.tapLinear(tl_.next());
            const float yr = dr_.tapLinear(tr_.next());
            const float fl = lpL_.lowpass(yl), fr = lpR_.lowpass(yr);
            dl_.push(l[i] + fb_ * ((1.0f - cross_) * fl + cross_ * fr));
            dr_.push(r[i] + fb_ * ((1.0f - cross_) * fr + cross_ * fl));
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lpL_, lpR_;
    Smoother tl_, tr_, mix_;
    float fb_ = 0.4f, cross_ = 0.3f;
};

// 3. Ping Pong Delay ---------------------------------------------------------------------------
class PingPongDelay final : public Effect {
    enum { kTime, kFeedback, kMix, kWidth, kTone };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(2200, sr));
        dr_.allocate(samplesFor(2200, sr));
        time_.setup(sr, 180.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lpL_.reset(); lpR_.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        fb_ = p[kFeedback];
        width_ = p[kWidth];
        lpL_.setCutoff(sr, p[kTone]);
        lpR_.setCutoff(sr, p[kTone]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float t = time_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = dl_.tapLinear(t);
            const float yr = dr_.tapLinear(t);
            const float mono = 0.5f * (l[i] + r[i]);
            dl_.push(mono + fb_ * lpR_.lowpass(yr));  // input enters left, bounces to right
            dr_.push(fb_ * lpL_.lowpass(yl));
            const float a = 0.5f + 0.5f * width_, b = 1.0f - a;
            l[i] = l[i] * dry + (yl * a + yr * b) * wet;
            r[i] = r[i] * dry + (yr * a + yl * b) * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lpL_, lpR_;
    Smoother time_, mix_;
    float fb_ = 0.5f, width_ = 1.0f;
};

// 4. Tape Delay — wow & flutter modulation + saturating, darkening feedback --------------------
class TapeDelay final : public Effect {
    enum { kTime, kFeedback, kMix, kWow, kFlutter, kDrive, kAge };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(1700, sr));
        dr_.allocate(samplesFor(1700, sr));
        time_.setup(sr, 400.0f);
        mix_.setup(sr, 20.0f);
        wow_.setRate(sr, 0.55f);
        wowRnd_.setRate(sr, 1.3f);
        flutter_.setRate(sr, 6.3f);
        hpL_.setCutoff(sr, 90.0f); hpR_.setCutoff(sr, 90.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lpL_.reset(); lpR_.reset(); hpL_.reset(); hpR_.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        fb_ = p[kFeedback];
        wowDepth_ = msToSamples(3.5f, sr) * p[kWow];
        flutterDepth_ = msToSamples(0.25f, sr) * p[kFlutter];
        drive_ = 1.0f + 4.0f * p[kDrive];
        const float cutoff = expMap(1.0f - p[kAge], 2200.0f, 11000.0f);
        lpL_.setCutoff(sr, cutoff); lpR_.setCutoff(sr, cutoff);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float mod = wowDepth_ * (0.6f * wow_.next(Lfo::Sine) + 0.4f * wowRnd_.next(Lfo::RandomSmooth)) +
                              flutterDepth_ * flutter_.next(Lfo::Sine);
            const float t = time_.next() + mod;
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = dl_.tapHermite(t);
            const float yr = dr_.tapHermite(t + 0.3f * mod);
            const float fl = fastTanh(drive_ * hpL_.highpass(lpL_.lowpass(yl))) / drive_ * 1.2f;
            const float fr = fastTanh(drive_ * hpR_.highpass(lpR_.lowpass(yr))) / drive_ * 1.2f;
            dl_.push(l[i] + fb_ * fl);
            dr_.push(r[i] + fb_ * fr);
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lpL_, lpR_, hpL_, hpR_;
    Smoother time_, mix_;
    Lfo wow_, flutter_, wowRnd_;
    float fb_ = 0.5f, wowDepth_ = 0, flutterDepth_ = 0, drive_ = 2.0f;
};

// 5. Analog Delay — bucket-brigade style: dark, soft-clipped, gently modulated ----------------
class AnalogDelay final : public Effect {
    enum { kTime, kFeedback, kMix, kDarkness, kModulation };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(700, sr));
        dr_.allocate(samplesFor(700, sr));
        time_.setup(sr, 300.0f);
        mix_.setup(sr, 20.0f);
        lfo_.setRate(sr, 0.4f);
    }
    void reset() override { dl_.clear(); dr_.clear(); for (auto& b : lp_) b.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        fb_ = p[kFeedback];
        const float cutoff = expMap(1.0f - p[kDarkness], 1400.0f, 7000.0f);
        for (auto& b : lp_) b.set(Biquad::LowPass, sr, cutoff, 0.6f);
        modDepth_ = msToSamples(1.8f, sr) * p[kModulation];
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float m = lfo_.next(Lfo::Triangle) * modDepth_;
            const float t = time_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = lp_[0].process(dl_.tapHermite(t + m));
            const float yr = lp_[1].process(dr_.tapHermite(t - m));
            dl_.push(fastTanh(1.3f * (l[i] + fb_ * lp_[2].process(yl))) / 1.3f);
            dr_.push(fastTanh(1.3f * (r[i] + fb_ * lp_[3].process(yr))) / 1.3f);
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    Biquad lp_[4];
    Smoother time_, mix_;
    Lfo lfo_;
    float fb_ = 0.5f, modDepth_ = 0.0f;
};

// 6. Digital Delay — clean repeats with low/high cut in the feedback path ---------------------
class DigitalDelay final : public Effect {
    enum { kTime, kFeedback, kMix, kLowCut, kHighCut };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(2200, sr));
        dr_.allocate(samplesFor(2200, sr));
        time_.setup(sr, 120.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); for (auto& b : f_) b.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        fb_ = p[kFeedback];
        f_[0].set(Biquad::HighPass, sr, p[kLowCut], 0.707f);
        f_[1].set(Biquad::HighPass, sr, p[kLowCut], 0.707f);
        f_[2].set(Biquad::LowPass, sr, p[kHighCut], 0.707f);
        f_[3].set(Biquad::LowPass, sr, p[kHighCut], 0.707f);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float t = time_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = dl_.tapLinear(t), yr = dr_.tapLinear(t);
            dl_.push(l[i] + fb_ * f_[2].process(f_[0].process(yl)));
            dr_.push(r[i] + fb_ * f_[3].process(f_[1].process(yr)));
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    Biquad f_[4];
    Smoother time_, mix_;
    float fb_ = 0.4f;
};

// 7. Slapback — single short rockabilly echo -----------------------------------------------------
class Slapback final : public Effect {
    enum { kTime, kMix, kTone, kFeedback };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(260, sr));
        dr_.allocate(samplesFor(260, sr));
        time_.setup(sr, 80.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lpL_.reset(); lpR_.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        lpL_.setCutoff(sr, p[kTone]); lpR_.setCutoff(sr, p[kTone]);
        fb_ = p[kFeedback];
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float t = time_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = lpL_.lowpass(dl_.tapLinear(t)), yr = lpR_.lowpass(dr_.tapLinear(t));
            dl_.push(l[i] + fb_ * yl);
            dr_.push(r[i] + fb_ * yr);
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lpL_, lpR_;
    Smoother time_, mix_;
    float fb_ = 0.05f;
};

// 8. Multi-Tap Delay — up to 6 taps, even or accelerating spacing, alternating pan ------------
class MultiTapDelay final : public Effect {
    enum { kTime, kTaps, kSpread, kFeedback, kDecay, kMix };
    static constexpr int kMaxTaps = 6;

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(6200, sr));
        dr_.allocate(samplesFor(6200, sr));
        time_.setup(sr, 200.0f);
        mix_.setup(sr, 20.0f);
        lp_.setCutoff(sr, 8000.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lp_.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        taps_ = (int)clampf(std::round(p[kTaps]), 1.0f, (float)kMaxTaps);
        fb_ = p[kFeedback];
        float g = 1.0f;
        for (int k = 0; k < kMaxTaps; ++k) {
            const float frac = (float)(k + 1) / (float)taps_;
            pos_[k] = std::pow(frac, 1.0f + p[kSpread]);  // relative position inside the span
            gain_[k] = g;
            g *= (1.0f - 0.8f * p[kDecay]);
        }
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float span = time_.next() * (float)taps_;
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            float wl = 0, wr = 0, last = 0;
            for (int k = 0; k < taps_; ++k) {
                const float d = std::max(2.0f, pos_[k] * span);
                const float vl = dl_.tapLinear(d), vr = dr_.tapLinear(d);
                if (k & 1) { wl += 0.35f * gain_[k] * vl; wr += gain_[k] * vr; }
                else { wl += gain_[k] * vl; wr += 0.35f * gain_[k] * vr; }
                if (k == taps_ - 1) last = 0.5f * (vl + vr);
            }
            const float fbs = fb_ * lp_.lowpass(last);
            dl_.push(l[i] + fbs);
            dr_.push(r[i] + fbs);
            l[i] = l[i] * dry + wl * wet * 0.7f;
            r[i] = r[i] * dry + wr * wet * 0.7f;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lp_;
    Smoother time_, mix_;
    int taps_ = 4;
    float pos_[kMaxTaps] = {}, gain_[kMaxTaps] = {};
    float fb_ = 0.3f;
};

// Reverse playback core: two windowed readers moving backwards through a delay line.
struct ReverseReader {
    float phase = 0.0f;
    // Delay grows at 2 samples/sample → read head moves backwards at normal speed.
    float process(const DelayLine& d, float segment) {
        phase += 1.0f / segment;
        if (phase >= 1.0f) phase -= 1.0f;
        float p2 = phase + 0.5f;
        if (p2 >= 1.0f) p2 -= 1.0f;
        const float g1 = 0.5f - 0.5f * std::cos(kTwoPi * phase);
        const float g2 = 1.0f - g1;
        return d.tapLinear(2.0f + 2.0f * phase * segment) * g1 + d.tapLinear(2.0f + 2.0f * p2 * segment) * g2;
    }
};

// 9. Reverse Delay ----------------------------------------------------------------------------
class ReverseDelay final : public Effect {
    enum { kTime, kFeedback, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(3200, sr));
        dr_.allocate(samplesFor(3200, sr));
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); rl_.phase = 0; rr_.phase = 0.25f; fbl_ = fbr_ = 0; }

protected:
    void update() override {
        seg_ = msToSamples(p[kTime], sr);
        fb_ = p[kFeedback];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            dl_.push(l[i] + fb_ * fbl_);
            dr_.push(r[i] + fb_ * fbr_);
            const float yl = rl_.process(dl_, seg_), yr = rr_.process(dr_, seg_);
            fbl_ = yl; fbr_ = yr;
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    ReverseReader rl_, rr_;
    Smoother mix_;
    float seg_ = 24000.0f, fb_ = 0.3f, fbl_ = 0, fbr_ = 0;
};

// 10. Dub Delay — resonant band-pass + drive in the loop, feedback can exceed 100 % ----------
class DubDelay final : public Effect {
    enum { kTime, kFeedback, kMix, kFilter, kResonance, kDrive };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate(samplesFor(1700, sr));
        dr_.allocate(samplesFor(1700, sr));
        time_.setup(sr, 350.0f);
        mix_.setup(sr, 20.0f);
        freq_.setup(sr, 60.0f);
        hpL_.setCutoff(sr, 60.0f); hpR_.setCutoff(sr, 60.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); fl_.reset(); fr_.reset(); hpL_.reset(); hpR_.reset(); }

protected:
    void update() override {
        target(time_, msToSamples(p[kTime], sr));
        target(mix_, p[kMix]);
        target(freq_, p[kFilter]);
        fb_ = p[kFeedback];
        q_ = p[kResonance];
        drive_ = 1.0f + 5.0f * p[kDrive];
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            if ((i & 7) == 0) {
                const float f = freq_.next();
                fl_.set(sr, f, q_);
                fr_ = fl_.withState(fr_);
            } else {
                freq_.next();
            }
            const float t = time_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            const float yl = dl_.tapHermite(t), yr = dr_.tapHermite(t * 1.01f);
            fl_.process(yl);
            fr_.process(yr);
            // Band-limited loop with a little dry body, saturated so >100 % feedback stays bounded.
            const float ll = hpL_.highpass(fl_.bp * fl_.k);
            const float lr = hpR_.highpass(fr_.bp * fr_.k);
            dl_.push(l[i] + fastTanh(drive_ * fb_ * ll) / drive_);
            dr_.push(r[i] + fastTanh(drive_ * fb_ * lr) / drive_);
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    struct SvfS : Svf {
        SvfS withState(const SvfS& o) const {
            SvfS s = *this;
            s.ic1 = o.ic1; s.ic2 = o.ic2; s.lp = o.lp; s.bp = o.bp; s.hp = o.hp;
            return s;
        }
    };
    DelayLine dl_, dr_;
    SvfS fl_, fr_;
    OnePole hpL_, hpR_;
    Smoother time_, mix_, freq_;
    float fb_ = 0.75f, q_ = 1.2f, drive_ = 2.0f;
};

}  // namespace

std::unique_ptr<Effect> makeEcho() { return std::make_unique<Echo>(); }
std::unique_ptr<Effect> makeStereoEcho() { return std::make_unique<StereoEcho>(); }
std::unique_ptr<Effect> makePingPongDelay() { return std::make_unique<PingPongDelay>(); }
std::unique_ptr<Effect> makeTapeDelay() { return std::make_unique<TapeDelay>(); }
std::unique_ptr<Effect> makeAnalogDelay() { return std::make_unique<AnalogDelay>(); }
std::unique_ptr<Effect> makeDigitalDelay() { return std::make_unique<DigitalDelay>(); }
std::unique_ptr<Effect> makeSlapback() { return std::make_unique<Slapback>(); }
std::unique_ptr<Effect> makeMultiTapDelay() { return std::make_unique<MultiTapDelay>(); }
std::unique_ptr<Effect> makeReverseDelay() { return std::make_unique<ReverseDelay>(); }
std::unique_ptr<Effect> makeDubDelay() { return std::make_unique<DubDelay>(); }

}  // namespace fx
