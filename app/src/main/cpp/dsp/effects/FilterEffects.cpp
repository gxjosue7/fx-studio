// D. FILTERS — 10 effects. Most are built on the TPT state-variable filter so they stay stable
// and click-free while being swept.
#include "../Effects.h"

namespace fx {
namespace {

// Stereo SVF with a smoothed cutoff; coefficients are refreshed every 4 samples while gliding.
struct StereoSvf {
    Svf ch[2];
    Smoother cutoff;
    float q = 0.707f;
    int counter = 0;
    void setup(float sr) { cutoff.setup(sr, 25.0f); }
    void refresh(float sr, float fc) {
        ch[0].set(sr, fc, q);
        const float i1 = ch[1].ic1, i2 = ch[1].ic2;
        ch[1] = ch[0];
        ch[1].ic1 = i1;
        ch[1].ic2 = i2;
    }
    void step(float sr) {
        const bool moving = !cutoff.settled();
        const float fc = cutoff.next();
        if (moving && ((counter++ & 3) == 0)) refresh(sr, fc);
    }
    void reset() { ch[0].reset(); ch[1].reset(); }
};

// 31/32. Low Pass and High Pass (12 or 24 dB/oct) ------------------------------------------------
template <bool kHigh>
class PassFilter final : public Effect {
    enum { kCutoff, kResonance, kSlope };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        a_.setup(sr);
        b_.setup(sr);
    }
    void reset() override { a_.reset(); b_.reset(); }

protected:
    void update() override {
        steep_ = p[kSlope] > 0.5f;
        a_.q = steep_ ? 0.541f : p[kResonance];
        b_.q = std::max(0.5f, p[kResonance] * 1.848f);
        target(a_.cutoff, p[kCutoff]);
        target(b_.cutoff, p[kCutoff]);
        a_.refresh(sr, a_.cutoff.value());
        b_.refresh(sr, b_.cutoff.value());
    }
    void process(float* l, float* r, int n) override {
        float* c[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            a_.step(sr);
            b_.step(sr);
            for (int k = 0; k < 2; ++k) {
                a_.ch[k].process(c[k][i]);
                float v = kHigh ? a_.ch[k].hp : a_.ch[k].lp;
                if (steep_) {
                    b_.ch[k].process(v);
                    v = kHigh ? b_.ch[k].hp : b_.ch[k].lp;
                }
                c[k][i] = v;
            }
        }
    }

private:
    StereoSvf a_, b_;
    bool steep_ = true;
};

// 33. Band Pass --------------------------------------------------------------------------------
class BandPass final : public Effect {
    enum { kFreq, kQ, kGain };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        f_.setup(sr);
        gain_.setup(sr, 20.0f);
    }
    void reset() override { f_.reset(); }

protected:
    void update() override {
        f_.q = p[kQ];
        target(f_.cutoff, p[kFreq]);
        f_.refresh(sr, f_.cutoff.value());
        target(gain_, dbToGain(p[kGain]));
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            f_.step(sr);
            const float g = gain_.next();
            f_.ch[0].process(l[i]);
            f_.ch[1].process(r[i]);
            l[i] = f_.ch[0].bp * f_.ch[0].k * g;  // k*bp = unity-gain band-pass
            r[i] = f_.ch[1].bp * f_.ch[1].k * g;
        }
    }

private:
    StereoSvf f_;
    Smoother gain_;
};

// 34. Notch ------------------------------------------------------------------------------------
class NotchFilter final : public Effect {
    enum { kFreq, kQ, kDepth };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        f_.setup(sr);
        depth_.setup(sr, 20.0f);
    }
    void reset() override { f_.reset(); }

protected:
    void update() override {
        f_.q = p[kQ];
        target(f_.cutoff, p[kFreq]);
        f_.refresh(sr, f_.cutoff.value());
        target(depth_, p[kDepth]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            f_.step(sr);
            const float d = depth_.next();
            f_.ch[0].process(l[i]);
            f_.ch[1].process(r[i]);
            l[i] = lerpf(l[i], f_.ch[0].notch(), d);
            r[i] = lerpf(r[i], f_.ch[1].notch(), d);
        }
    }

private:
    StereoSvf f_;
    Smoother depth_;
};

// 35. Comb Filter — tuned feedback comb with damping ------------------------------------------
class CombFilter final : public Effect {
    enum { kFreq, kFeedback, kDamping, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)(sr / 15.0f) + 16);
        dr_.allocate((int)(sr / 15.0f) + 16);
        delay_.setup(sr, 40.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { dl_.clear(); dr_.clear(); lp_[0].reset(); lp_[1].reset(); }

protected:
    void update() override {
        target(delay_, sr / std::max(15.0f, p[kFreq]));
        fb_ = p[kFeedback];
        const float damp = expMap(1.0f - p[kDamping], 1500.0f, 20000.0f);
        lp_[0].setCutoff(sr, damp);
        lp_[1].setCutoff(sr, damp);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float d = delay_.next();
            const float yl = dl_.tapHermite(d), yr = dr_.tapHermite(d);
            dl_.push(l[i] + fb_ * lp_[0].lowpass(yl));
            dr_.push(r[i] + fb_ * lp_[1].lowpass(yr));
            const float norm = 1.0f - 0.5f * std::fabs(fb_);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + (l[i] + yl) * norm * wet;
            r[i] = r[i] * dry + (r[i] + yr) * norm * wet;
        }
    }

private:
    DelayLine dl_, dr_;
    OnePole lp_[2];
    Smoother delay_, mix_;
    float fb_ = 0.7f;
};

// 36. Wah-Wah — resonant band-pass driven manually, by LFO or by the input envelope ----------
class WahWah final : public Effect {
    enum { kMode, kPedal, kRate, kSensitivity, kResonance, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        env_.setup(sr, 4.0f, 120.0f);
        pos_.setup(sr, 15.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { f_[0].reset(); f_[1].reset(); env_.reset(); }

protected:
    void update() override {
        mode_ = (int)clampf(std::round(p[kMode]), 0.0f, 2.0f);
        lfo_.setRate(sr, p[kRate]);
        q_ = p[kResonance];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float e = env_.process(0.5f * (l[i] + r[i]));
            float pos;
            if (mode_ == 0) pos = p[kPedal];
            else if (mode_ == 1) pos = 0.5f + 0.5f * lfo_.next(Lfo::Sine);
            else pos = clampf(e * (2.0f + 18.0f * p[kSensitivity]), 0.0f, 1.0f);
            pos_.setTarget(pos);
            const float ps = pos_.next();
            if ((i & 3) == 0) {
                const float fc = expMap(ps, 350.0f, 2600.0f);
                f_[0].set(sr, fc, q_);
                const float a = f_[1].ic1, b = f_[1].ic2;
                f_[1] = f_[0];
                f_[1].ic1 = a; f_[1].ic2 = b;
            }
            f_[0].process(l[i]);
            f_[1].process(r[i]);
            const float wl = f_[0].bp * f_[0].k * 2.2f + 0.15f * f_[0].lp;
            const float wr = f_[1].bp * f_[1].k * 2.2f + 0.15f * f_[1].lp;
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * wet;
            r[i] = r[i] * dry + wr * wet;
        }
    }

private:
    Svf f_[2];
    EnvelopeFollower env_;
    Lfo lfo_;
    Smoother pos_, mix_;
    int mode_ = 1;
    float q_ = 5.0f;
};

// 37. Auto Filter — LFO-swept LP/BP/HP ------------------------------------------------------------
class AutoFilter final : public Effect {
    enum { kRate, kDepth, kCutoff, kResonance, kType, kShape };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        base_.setup(sr, 30.0f);
    }
    void reset() override { f_[0].reset(); f_[1].reset(); }

protected:
    void update() override {
        lfo_.setRate(sr, p[kRate]);
        depth_ = p[kDepth];
        target(base_, p[kCutoff]);
        q_ = p[kResonance];
        type_ = (int)clampf(std::round(p[kType]), 0.0f, 2.0f);
        shape_ = (int)clampf(std::round(p[kShape]), 0.0f, 3.0f);
        if (shape_ == 3) shape_ = Lfo::RandomSmooth;
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float m = lfo_.next(shape_);
            const float b = base_.next();
            if ((i & 3) == 0) {
                const float fc = b * std::pow(2.0f, 3.5f * depth_ * m);
                f_[0].set(sr, fc, q_);
                const float a1 = f_[1].ic1, a2 = f_[1].ic2;
                f_[1] = f_[0];
                f_[1].ic1 = a1; f_[1].ic2 = a2;
            }
            f_[0].process(l[i]);
            f_[1].process(r[i]);
            switch (type_) {
                case 1: l[i] = f_[0].bp * f_[0].k * 1.6f; r[i] = f_[1].bp * f_[1].k * 1.6f; break;
                case 2: l[i] = f_[0].hp; r[i] = f_[1].hp; break;
                default: l[i] = f_[0].lp; r[i] = f_[1].lp; break;
            }
        }
    }

private:
    Svf f_[2];
    Lfo lfo_;
    Smoother base_;
    int type_ = 0, shape_ = 0;
    float depth_ = 0.7f, q_ = 3.0f;
};

// 38. Resonant Filter — 4-pole transistor-ladder style low-pass with saturating feedback -------
class ResonantFilter final : public Effect {
    enum { kCutoff, kResonance, kDrive, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        cutoff_.setup(sr, 25.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { for (auto& c : s_) for (auto& v : c) v = 0.0f; }

protected:
    void update() override {
        target(cutoff_, p[kCutoff]);
        k_ = 3.9f * p[kResonance];
        drive_ = 1.0f + 4.0f * p[kDrive];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            const float fc = clampf(cutoff_.next(), 20.0f, 0.3f * sr);
            const float g = 1.0f - std::exp(-kTwoPi * fc / sr);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                float* s = s_[c];
                const float x = ch[c][i];
                const float u = fastTanh(drive_ * x - k_ * s[3]);
                s[0] = flushDenorm(s[0] + g * (u - s[0]));
                s[1] = flushDenorm(s[1] + g * (s[0] - s[1]));
                s[2] = flushDenorm(s[2] + g * (s[1] - s[2]));
                s[3] = flushDenorm(s[3] + g * (s[2] - s[3]));
                const float y = s[3] * (1.0f + 0.5f * k_) / std::sqrt(drive_);
                ch[c][i] = x * dry + y * wet;
            }
        }
    }

private:
    float s_[2][4] = {};
    Smoother cutoff_, mix_;
    float k_ = 2.9f, drive_ = 1.0f;
};

// 39. DJ Filter — one knob: left = low-pass, right = high-pass, centre = transparent ----------
class DjFilter final : public Effect {
    enum { kFilter, kResonance };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        pos_.setup(sr, 30.0f);
    }
    void reset() override { for (auto& f : lp_) f.reset(); for (auto& f : hp_) f.reset(); }

protected:
    void update() override {
        target(pos_, p[kFilter]);
        q_ = p[kResonance];
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const bool moving = !pos_.settled();
            const float x = pos_.next();
            if (moving || !coefsReady_) {
                if ((i & 3) == 0 || !coefsReady_) {
                    const float lpFc = x < 0.0f ? expMap(1.0f + x, 80.0f, 20000.0f) : 20000.0f;
                    const float hpFc = x > 0.0f ? expMap(x, 20.0f, 9000.0f) : 20.0f;
                    const float qlp = x < -0.02f ? q_ : 0.707f;
                    const float qhp = x > 0.02f ? q_ : 0.707f;
                    setPair(lp_, lpFc, qlp);
                    setPair(hp_, hpFc, qhp);
                    coefsReady_ = true;
                }
            }
            lp_[0].process(l[i]); lp_[1].process(r[i]);
            hp_[0].process(lp_[0].lp); hp_[1].process(lp_[1].lp);
            l[i] = hp_[0].hp;
            r[i] = hp_[1].hp;
        }
    }

private:
    void setPair(Svf* f, float fc, float q) {
        f[0].set(sr, fc, q);
        const float a = f[1].ic1, b = f[1].ic2;
        f[1] = f[0];
        f[1].ic1 = a; f[1].ic2 = b;
    }
    Svf lp_[2], hp_[2];
    Smoother pos_;
    float q_ = 1.2f;
    bool coefsReady_ = false;
};

// 40. Formant Filter — three parallel resonators morphing between vowels A-E-I-O-U ----------
class FormantFilter final : public Effect {
    enum { kVowel, kShift, kResonance, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        vowel_.setup(sr, 40.0f);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { for (auto& c : f_) for (auto& f : c) f.reset(); }

protected:
    void update() override {
        target(vowel_, p[kVowel]);
        shift_ = std::pow(2.0f, p[kShift] / 12.0f);
        qScale_ = p[kResonance];
        target(mix_, p[kMix]);
        refresh();
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            const bool moving = !vowel_.settled();
            vowel_.next();
            if (moving && (i & 7) == 0) refresh();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i];
                float y = 0.0f;
                for (int k = 0; k < 3; ++k) {
                    f_[c][k].process(x);
                    y += f_[c][k].bp * f_[c][k].k * kGain[k];
                }
                ch[c][i] = x * dry + y * 2.2f * wet;
            }
        }
    }

private:
    void refresh() {
        static const float F[5][3] = {{800, 1150, 2900}, {400, 1700, 2600}, {280, 2250, 2950}, {450, 800, 2830}, {325, 700, 2530}};
        static const float BW[3] = {80.0f, 100.0f, 130.0f};
        const float v = clampf(vowel_.value(), 0.0f, 4.0f);
        const int a = std::min(3, (int)v);
        const float t = v - (float)a;
        for (int k = 0; k < 3; ++k) {
            const float f = lerpf(F[a][k], F[a + 1][k], t) * shift_;
            const float q = clampf(f / BW[k] * qScale_, 0.5f, 40.0f);
            for (int c = 0; c < 2; ++c) {
                const float i1 = f_[c][k].ic1, i2 = f_[c][k].ic2;
                f_[c][k].set(sr, f, q);
                f_[c][k].ic1 = i1;
                f_[c][k].ic2 = i2;
            }
        }
    }
    static constexpr float kGain[3] = {1.0f, 0.6f, 0.35f};
    Svf f_[2][3];
    Smoother vowel_, mix_;
    float shift_ = 1.0f, qScale_ = 1.0f;
};

}  // namespace

std::unique_ptr<Effect> makeLowPass() { return std::make_unique<PassFilter<false>>(); }
std::unique_ptr<Effect> makeHighPass() { return std::make_unique<PassFilter<true>>(); }
std::unique_ptr<Effect> makeBandPass() { return std::make_unique<BandPass>(); }
std::unique_ptr<Effect> makeNotchFilter() { return std::make_unique<NotchFilter>(); }
std::unique_ptr<Effect> makeCombFilter() { return std::make_unique<CombFilter>(); }
std::unique_ptr<Effect> makeWahWah() { return std::make_unique<WahWah>(); }
std::unique_ptr<Effect> makeAutoFilter() { return std::make_unique<AutoFilter>(); }
std::unique_ptr<Effect> makeResonantFilter() { return std::make_unique<ResonantFilter>(); }
std::unique_ptr<Effect> makeDjFilter() { return std::make_unique<DjFilter>(); }
std::unique_ptr<Effect> makeFormantFilter() { return std::make_unique<FormantFilter>(); }

}  // namespace fx
