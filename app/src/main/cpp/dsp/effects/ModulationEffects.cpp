// C. MODULATION — 10 effects.
#include "../Effects.h"

namespace fx {
namespace {

// 21. Flanger — short swept delay with feedback ----------------------------------------------
class Flanger final : public Effect {
    enum { kRate, kDepth, kFeedback, kDelay, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(25.0f, sr));
        dr_.allocate((int)msToSamples(25.0f, sr));
        mix_.setup(sr, 20.0f);
        center_.setup(sr, 60.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); fbl_ = fbr_ = 0.0f; }

protected:
    void update() override {
        lfoL_.setRate(sr, p[kRate]);
        lfoR_.setRate(sr, p[kRate]);
        if (!primed) lfoR_.setPhase(lfoL_.phase() + 0.25f);
        depth_ = p[kDepth];
        fb_ = p[kFeedback];
        target(center_, msToSamples(p[kDelay], sr));
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float minD = msToSamples(0.08f, sr) + 2.0f;
        for (int i = 0; i < n; ++i) {
            const float c = center_.next();
            const float dL = std::max(minD, c * (1.0f + 0.95f * depth_ * lfoL_.next(Lfo::Triangle)));
            const float dR = std::max(minD, c * (1.0f + 0.95f * depth_ * lfoR_.next(Lfo::Triangle)));
            dl_.push(l[i] + fastTanh(fb_ * fbl_));
            dr_.push(r[i] + fastTanh(fb_ * fbr_));
            const float yl = dl_.tapHermite(dL), yr = dr_.tapHermite(dR);
            fbl_ = yl; fbr_ = yr;
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = (l[i] * dry + yl * wet) * 0.8f;
            r[i] = (r[i] * dry + yr * wet) * 0.8f;
        }
    }

private:
    DelayLine dl_, dr_;
    Lfo lfoL_, lfoR_;
    Smoother mix_, center_;
    float depth_ = 0.7f, fb_ = 0.6f, fbl_ = 0, fbr_ = 0;
};

// 22. Phaser — cascade of swept first-order all-passes ------------------------------------------
class Phaser final : public Effect {
    enum { kRate, kStages, kDepth, kFeedback, kCenter, kMix };
    static constexpr int kMax = 12;
    struct Ap1 {
        float z = 0;
        float process(float x, float a) {
            const float y = a * x + z;
            z = flushDenorm(x - a * y);
            return y;
        }
    };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        mix_.setup(sr, 20.0f);
    }
    void reset() override {
        for (auto& c : ap_) for (auto& a : c) a.z = 0;
        fb_[0] = fb_[1] = 0;
    }

protected:
    void update() override {
        lfo_[0].setRate(sr, p[kRate]);
        lfo_[1].setRate(sr, p[kRate]);
        if (!primed) lfo_[1].setPhase(lfo_[0].phase() + 0.25f);
        int st = (int)std::round(p[kStages]);
        st = std::max(2, std::min(kMax, st - (st & 1)));
        stages_ = st;
        depth_ = p[kDepth];
        feedback_ = p[kFeedback];
        center_ = p[kCenter];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                const float f = clampf(center_ * std::pow(2.0f, 2.5f * depth_ * lfo_[c].next(Lfo::Sine)), 40.0f, 0.42f * sr);
                const float t = std::tan(kPi * f / sr);
                const float a = (t - 1.0f) / (t + 1.0f);
                float v = ch[c][i] + feedback_ * fb_[c];
                for (int k = 0; k < stages_; ++k) v = ap_[c][k].process(v, a);
                fb_[c] = fastTanh(v);
                ch[c][i] = ch[c][i] * dry * 0.8f + v * wet * 0.8f;
            }
        }
    }

private:
    Ap1 ap_[2][kMax];
    Lfo lfo_[2];
    Smoother mix_;
    int stages_ = 6;
    float depth_ = 0.8f, feedback_ = 0.5f, center_ = 900.0f, fb_[2] = {0, 0};
};

// 23. Chorus — 1–3 modulated voices -----------------------------------------------------------
class Chorus final : public Effect {
    enum { kRate, kDepth, kDelay, kVoices, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(60.0f, sr));
        dr_.allocate((int)msToSamples(60.0f, sr));
        mix_.setup(sr, 20.0f);
        base_.setup(sr, 80.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); }

protected:
    void update() override {
        voices_ = (int)clampf(std::round(p[kVoices]), 1.0f, 3.0f);
        for (int v = 0; v < 3; ++v) {
            lfo_[v].setRate(sr, p[kRate] * (1.0f + 0.13f * (float)v));
            if (!primed) lfo_[v].setPhase((float)v / 3.0f);
        }
        depth_ = msToSamples(4.0f, sr) * p[kDepth];
        target(base_, msToSamples(p[kDelay], sr));
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float b = base_.next();
            float wl = 0, wr = 0;
            for (int v = 0; v < voices_; ++v) {
                const float m = lfo_[v].next(Lfo::Sine) * depth_;
                wl += dl_.tapHermite(b + m);
                wr += dr_.tapHermite(b - m);
            }
            const float norm = 1.0f / std::sqrt((float)voices_);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * norm * wet;
            r[i] = r[i] * dry + wr * norm * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    Lfo lfo_[3];
    Smoother mix_, base_;
    int voices_ = 2;
    float depth_ = 100.0f;
};

// 24. Stereo Chorus — quadrature LFOs and adjustable stereo spread ------------------------------
class StereoChorus final : public Effect {
    enum { kRate, kDepth, kDelay, kWidth, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(60.0f, sr));
        dr_.allocate((int)msToSamples(60.0f, sr));
        mix_.setup(sr, 20.0f);
        base_.setup(sr, 80.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); }

protected:
    void update() override {
        lfoL_.setRate(sr, p[kRate]);
        lfoR_.setRate(sr, p[kRate]);
        if (!primed) lfoR_.setPhase(lfoL_.phase() + 0.25f);
        depth_ = msToSamples(5.0f, sr) * p[kDepth];
        target(base_, msToSamples(p[kDelay], sr));
        width_ = p[kWidth];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float b = base_.next();
            const float yl = dl_.tapHermite(b + depth_ * lfoL_.next(Lfo::Sine));
            const float yr = dr_.tapHermite(b + depth_ * lfoR_.next(Lfo::Sine));
            const float mid = 0.5f * (yl + yr), side = 0.5f * (yl - yr) * (2.0f * width_);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + (mid + side) * wet;
            r[i] = r[i] * dry + (mid - side) * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    Lfo lfoL_, lfoR_;
    Smoother mix_, base_;
    float depth_ = 100.0f, width_ = 1.0f;
};

// 25. Tremolo -------------------------------------------------------------------------------------
class Tremolo final : public Effect {
    enum { kRate, kDepth, kShape, kStereo };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        depth_.setup(sr, 20.0f);
    }

protected:
    void update() override {
        lfoL_.setRate(sr, p[kRate]);
        lfoR_.setRate(sr, p[kRate]);
        if (!primed || p[kStereo] != stereo_) {
            stereo_ = p[kStereo];
            lfoR_.setPhase(lfoL_.phase() + 0.5f * stereo_);
        }
        shape_ = (int)clampf(std::round(p[kShape]), 0.0f, 2.0f);
        target(depth_, p[kDepth]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float d = depth_.next();
            l[i] *= 1.0f - d * (0.5f + 0.5f * lfoL_.next(shape_));
            r[i] *= 1.0f - d * (0.5f + 0.5f * lfoR_.next(shape_));
        }
    }

private:
    Lfo lfoL_, lfoR_;
    Smoother depth_;
    int shape_ = 0;
    float stereo_ = -1.0f;
};

// 26. Vibrato — pure pitch modulation (100 % wet modulated delay) ------------------------------
class Vibrato final : public Effect {
    enum { kRate, kDepth, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(30.0f, sr));
        dr_.allocate((int)msToSamples(30.0f, sr));
        depth_.setup(sr, 40.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); }

protected:
    void update() override {
        lfo_.setRate(sr, p[kRate]);
        target(depth_, msToSamples(4.0f, sr) * p[kDepth]);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float base = msToSamples(5.0f, sr);
        for (int i = 0; i < n; ++i) {
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float d = base + depth_.next() * lfo_.next(Lfo::Sine);
            const float m = mix_.next();
            l[i] = lerpf(dl_.tapInt((int)base), dl_.tapHermite(d), m);
            r[i] = lerpf(dr_.tapInt((int)base), dr_.tapHermite(d), m);
        }
    }

private:
    DelayLine dl_, dr_;
    Lfo lfo_;
    Smoother depth_, mix_;
};

// 27. Rotary Speaker — horn (Doppler + AM + pan) and drum (AM + pan) with inertia --------------
class RotarySpeaker final : public Effect {
    enum { kSpeed, kBalance, kDrive, kWidth, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        horn_.allocate((int)msToSamples(10.0f, sr));
        hornSpeed_.setup(sr, 900.0f);
        drumSpeed_.setup(sr, 2800.0f);
        mix_.setup(sr, 20.0f);
        for (int i = 0; i < 2; ++i) {
            lp_[i].set(Biquad::LowPass, sr, 800.0f, 0.707f);
            hp_[i].set(Biquad::HighPass, sr, 800.0f, 0.707f);
        }
    }
    void reset() override {
        horn_.clear();
        for (int i = 0; i < 2; ++i) { lp_[i].reset(); hp_[i].reset(); }
    }

protected:
    void update() override {
        target(hornSpeed_, lerpf(0.8f, 6.8f, p[kSpeed]));
        target(drumSpeed_, lerpf(0.67f, 5.9f, p[kSpeed]));
        balance_ = p[kBalance];
        drive_ = 1.0f + 3.0f * p[kDrive];
        width_ = p[kWidth];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float dop = msToSamples(0.35f, sr);
        const float base = msToSamples(2.0f, sr);
        for (int i = 0; i < n; ++i) {
            hPhase_ += hornSpeed_.next() / sr;
            dPhase_ += drumSpeed_.next() / sr;
            hPhase_ -= std::floor(hPhase_);
            dPhase_ -= std::floor(dPhase_);
            const float hs = std::sin(kTwoPi * hPhase_), hc = std::cos(kTwoPi * hPhase_);
            const float ds = std::sin(kTwoPi * dPhase_);
            const float mono = fastTanh(drive_ * 0.5f * (l[i] + r[i])) / drive_ * 1.3f;
            const float lo = lp_[1].process(lp_[0].process(mono));
            const float hi = hp_[1].process(hp_[0].process(mono));
            horn_.push(hi);
            const float h = horn_.tapHermite(base + dop * hs) * (1.0f - 0.35f * (0.5f + 0.5f * hc));
            const float d = lo * (1.0f - 0.25f * (0.5f + 0.5f * ds));
            const float hg = 0.4f + 0.6f * balance_, dg = 1.0f - 0.6f * balance_;
            const float panH = 0.5f + 0.5f * width_ * hc, panD = 0.5f + 0.5f * width_ * ds;
            const float wl = h * hg * std::sqrt(1.0f - panH) + d * dg * std::sqrt(1.0f - panD);
            const float wr = h * hg * std::sqrt(panH) + d * dg * std::sqrt(panD);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * wet * 1.2f;
            r[i] = r[i] * dry + wr * wet * 1.2f;
        }
    }

private:
    DelayLine horn_;
    Biquad lp_[2], hp_[2];
    Smoother hornSpeed_, drumSpeed_, mix_;
    float hPhase_ = 0, dPhase_ = 0.3f, balance_ = 0.5f, drive_ = 1.0f, width_ = 0.8f;
};

// 28. Auto Pan — equal-power panning modulated by an LFO -------------------------------------
class AutoPan final : public Effect {
    enum { kRate, kDepth, kShape };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        depth_.setup(sr, 20.0f);
    }

protected:
    void update() override {
        lfo_.setRate(sr, p[kRate]);
        shape_ = (int)clampf(std::round(p[kShape]), 0.0f, 2.0f);
        target(depth_, p[kDepth]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float pos = 0.5f + 0.5f * depth_.next() * lfo_.next(shape_);  // 0 = left, 1 = right
            const float gl = std::cos(0.5f * kPi * pos) * 1.41421356f;
            const float gr = std::sin(0.5f * kPi * pos) * 1.41421356f;
            const float m = 0.5f * (l[i] + r[i]), s = 0.5f * (l[i] - r[i]);
            l[i] = (m + s) * gl;
            r[i] = (m - s) * gr;
        }
    }

private:
    Lfo lfo_;
    Smoother depth_;
    int shape_ = 0;
};

// 29. Ring Modulator ---------------------------------------------------------------------------
class RingModulator final : public Effect {
    enum { kFreq, kLfoRate, kLfoDepth, kShape, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        mix_.setup(sr, 20.0f);
        freq_.setup(sr, 30.0f);
    }
    void reset() override { phase_ = 0.0f; }

protected:
    void update() override {
        target(freq_, p[kFreq]);
        lfo_.setRate(sr, p[kLfoRate]);
        lfoDepth_ = p[kLfoDepth];
        square_ = p[kShape] > 0.5f;
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float f = freq_.next() * std::pow(2.0f, 2.0f * lfoDepth_ * lfo_.next(Lfo::Sine));
            phase_ += f / sr;
            phase_ -= std::floor(phase_);
            float c = std::sin(kTwoPi * phase_);
            if (square_) c = clampf(c * 8.0f, -1.0f, 1.0f);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + l[i] * c * wet;
            r[i] = r[i] * dry + r[i] * c * wet;
        }
    }

private:
    Lfo lfo_;
    Smoother mix_, freq_;
    float phase_ = 0.0f, lfoDepth_ = 0.0f;
    bool square_ = false;
};

// 30. Frequency Modulation — audio-rate delay modulation (phase/frequency modulation of audio) -
class FrequencyModulation final : public Effect {
    enum { kModFreq, kDepth, kSpread, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(20.0f, sr));
        dr_.allocate((int)msToSamples(20.0f, sr));
        depth_.setup(sr, 30.0f);
        freq_.setup(sr, 30.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); phase_ = 0.0f; }

protected:
    void update() override {
        target(freq_, p[kModFreq]);
        target(depth_, msToSamples(2.5f, sr) * p[kDepth]);
        spread_ = p[kSpread] * 0.5f;
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float base = msToSamples(3.0f, sr);
        for (int i = 0; i < n; ++i) {
            phase_ += freq_.next() / sr;
            phase_ -= std::floor(phase_);
            const float d = depth_.next();
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float yl = dl_.tapHermite(base + d * std::sin(kTwoPi * phase_));
            const float yr = dr_.tapHermite(base + d * std::sin(kTwoPi * (phase_ + spread_)));
            const float m = mix_.next();
            l[i] = lerpf(dl_.tapInt((int)base), yl, m);
            r[i] = lerpf(dr_.tapInt((int)base), yr, m);
        }
    }

private:
    DelayLine dl_, dr_;
    Smoother depth_, freq_, mix_;
    float phase_ = 0.0f, spread_ = 0.0f;
};

}  // namespace

std::unique_ptr<Effect> makeFlanger() { return std::make_unique<Flanger>(); }
std::unique_ptr<Effect> makePhaser() { return std::make_unique<Phaser>(); }
std::unique_ptr<Effect> makeChorus() { return std::make_unique<Chorus>(); }
std::unique_ptr<Effect> makeStereoChorus() { return std::make_unique<StereoChorus>(); }
std::unique_ptr<Effect> makeTremolo() { return std::make_unique<Tremolo>(); }
std::unique_ptr<Effect> makeVibrato() { return std::make_unique<Vibrato>(); }
std::unique_ptr<Effect> makeRotarySpeaker() { return std::make_unique<RotarySpeaker>(); }
std::unique_ptr<Effect> makeAutoPan() { return std::make_unique<AutoPan>(); }
std::unique_ptr<Effect> makeRingModulator() { return std::make_unique<RingModulator>(); }
std::unique_ptr<Effect> makeFrequencyModulation() { return std::make_unique<FrequencyModulation>(); }

}  // namespace fx
