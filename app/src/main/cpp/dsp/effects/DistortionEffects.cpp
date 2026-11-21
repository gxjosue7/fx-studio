// E. DISTORTION & TEXTURE — 10 effects. Hard non-linearities use ADAA to limit aliasing.
#include "../Effects.h"

namespace fx {
namespace {

// 41. Distortion — hard clipping with pre/post filtering ---------------------------------------
class Distortion final : public Effect {
    enum { kDrive, kTone, kLevel, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        drive_.setup(sr, 20.0f);
        level_.setup(sr, 20.0f);
        mix_.setup(sr, 20.0f);
        for (auto& h : hp_) h.setCutoff(sr, 70.0f);
    }
    void reset() override {
        for (auto& c : clip_) c.reset();
        for (auto& f : tone_) f.reset();
        for (auto& h : hp_) h.reset();
    }

protected:
    void update() override {
        target(drive_, dbToGain(p[kDrive]));
        target(level_, dbToGain(p[kLevel]));
        target(mix_, p[kMix]);
        for (auto& f : tone_) f.set(Biquad::LowPass, sr, p[kTone], 0.707f);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            const float g = drive_.next(), lv = level_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i];
                const float y = tone_[c].process(clip_[c].process(hp_[c].highpass(x) * g)) * lv;
                ch[c][i] = x * dry + y * wet;
            }
        }
    }

private:
    AdaaHardClip clip_[2];
    Biquad tone_[2];
    OnePole hp_[2];
    Smoother drive_, level_, mix_;
};

// 42. Overdrive — asymmetric soft clipping with a mid-hump pre-EQ -------------------------------
class Overdrive final : public Effect {
    enum { kDrive, kTone, kLevel, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        drive_.setup(sr, 20.0f);
        level_.setup(sr, 20.0f);
        mix_.setup(sr, 20.0f);
        for (auto& b : mid_) b.set(Biquad::Peak, sr, 720.0f, 0.8f, 6.0f);
        for (auto& h : hp_) h.setCutoff(sr, 110.0f);
    }
    void reset() override {
        for (auto& c : sh_) c.reset();
        for (auto& b : mid_) b.reset();
        for (auto& b : tone_) b.reset();
        for (auto& h : hp_) h.reset();
        for (auto& d : dc_) d.reset();
    }

protected:
    void update() override {
        target(drive_, dbToGain(p[kDrive]));
        target(level_, dbToGain(p[kLevel]));
        target(mix_, p[kMix]);
        for (auto& b : tone_) b.set(Biquad::LowPass, sr, p[kTone], 0.707f);
        for (auto& d : dc_) d.setup(sr);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        const float bias = 0.25f, biasOut = std::tanh(bias);
        for (int i = 0; i < n; ++i) {
            const float g = drive_.next(), lv = level_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i];
                const float v = mid_[c].process(hp_[c].highpass(x)) * g + bias;
                const float y = tone_[c].process(dc_[c].process(sh_[c].process(v) - biasOut)) * lv;
                ch[c][i] = x * dry + y * wet;
            }
        }
    }

private:
    AdaaTanh sh_[2];
    Biquad mid_[2], tone_[2];
    OnePole hp_[2];
    DcBlocker dc_[2];
    Smoother drive_, level_, mix_;
};

// 43. Fuzz — very high gain, gated, with optional rectifier "octave" fuzz ---------------------
class Fuzz final : public Effect {
    enum { kFuzz, kTone, kLevel, kOctave, kGate };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        gain_.setup(sr, 20.0f);
        level_.setup(sr, 20.0f);
        env_.setup(sr, 1.0f, 80.0f);
        gateSm_.setup(sr, 8.0f);
        for (auto& d : dc_) d.setup(sr);
    }
    void reset() override {
        for (auto& c : clip_) c.reset();
        for (auto& b : tone_) b.reset();
        for (auto& d : dc_) d.reset();
        env_.reset();
    }

protected:
    void update() override {
        target(gain_, dbToGain(10.0f + 50.0f * p[kFuzz]));
        target(level_, dbToGain(p[kLevel]));
        for (auto& b : tone_) b.set(Biquad::LowPass, sr, p[kTone], 0.707f);
        octave_ = p[kOctave];
        gateThr_ = dbToGain(-80.0f + 50.0f * p[kGate]);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            const float g = gain_.next(), lv = level_.next();
            const float e = env_.process(0.5f * (l[i] + r[i]));
            gateSm_.setTarget(e > gateThr_ ? 1.0f : 0.0f);
            const float gate = gateSm_.next();
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i];
                const float rect = lerpf(x, std::fabs(x) * 1.4f, octave_);
                const float y = tone_[c].process(dc_[c].process(clip_[c].process(rect * g))) * lv * gate;
                ch[c][i] = y;
            }
        }
    }

private:
    AdaaHardClip clip_[2];
    Biquad tone_[2];
    DcBlocker dc_[2];
    EnvelopeFollower env_;
    Smoother gain_, level_, gateSm_;
    float octave_ = 0.0f, gateThr_ = 1e-4f;
};

// 44. Bitcrusher — amplitude quantisation --------------------------------------------------------
class Bitcrusher final : public Effect {
    enum { kBits, kDrive, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        mix_.setup(sr, 20.0f);
    }

protected:
    void update() override {
        const float bits = clampf(std::round(p[kBits]), 1.0f, 16.0f);
        steps_ = std::pow(2.0f, bits - 1.0f);
        drive_ = dbToGain(p[kDrive]);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float inv = 1.0f / steps_;
        for (int i = 0; i < n; ++i) {
            const float m = mix_.next();
            const float ql = std::round(clampf(l[i] * drive_, -1.0f, 1.0f) * steps_) * inv;
            const float qr = std::round(clampf(r[i] * drive_, -1.0f, 1.0f) * steps_) * inv;
            l[i] = lerpf(l[i], ql, m);
            r[i] = lerpf(r[i], qr, m);
        }
    }

private:
    Smoother mix_;
    float steps_ = 32.0f, drive_ = 1.0f;
};

// 45. Lo-Fi — band-limit, sample-rate reduction, bit reduction, hiss and wobble ----------------
class LoFi final : public Effect {
    enum { kBandwidth, kBits, kRate, kNoise, kWobble, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(20.0f, sr));
        dr_.allocate((int)msToSamples(20.0f, sr));
        mix_.setup(sr, 20.0f);
        wob_.setRate(sr, 0.9f);
        for (auto& h : hp_) h.setCutoff(sr, 180.0f);
    }
    void reset() override {
        dl_.clear(); dr_.clear();
        for (auto& b : lp_) b.reset();
        for (auto& h : hp_) h.reset();
        holdL_ = holdR_ = 0.0f;
        phase_ = 1.0f;
    }

protected:
    void update() override {
        for (auto& b : lp_) b.set(Biquad::LowPass, sr, p[kBandwidth], 0.707f);
        steps_ = std::pow(2.0f, clampf(std::round(p[kBits]), 2.0f, 16.0f) - 1.0f);
        rateInc_ = clampf(p[kRate] / sr, 0.001f, 1.0f);
        noise_ = p[kNoise] * 0.02f;
        wobDepth_ = msToSamples(1.5f, sr) * p[kWobble];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float inv = 1.0f / steps_;
        const float base = msToSamples(3.0f, sr);
        for (int i = 0; i < n; ++i) {
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float d = base + wobDepth_ * wob_.next(Lfo::Sine);
            float xl = lp_[0].process(hp_[0].highpass(dl_.tapHermite(d)));
            float xr = lp_[1].process(hp_[1].highpass(dr_.tapHermite(d)));
            phase_ += rateInc_;
            if (phase_ >= 1.0f) {
                phase_ -= 1.0f;
                holdL_ = std::round(clampf(xl, -1.0f, 1.0f) * steps_) * inv;
                holdR_ = std::round(clampf(xr, -1.0f, 1.0f) * steps_) * inv;
            }
            const float hiss = rng_.bipolar() * noise_;
            const float yl = lp_[2].process(holdL_) + hiss;
            const float yr = lp_[3].process(holdR_) + hiss;
            const float m = mix_.next();
            l[i] = lerpf(dl_.tapInt((int)base), yl, m);
            r[i] = lerpf(dr_.tapInt((int)base), yr, m);
        }
    }

private:
    DelayLine dl_, dr_;
    Biquad lp_[4];
    OnePole hp_[2];
    Lfo wob_;
    Random rng_{0xC0FFEEu};
    Smoother mix_;
    float steps_ = 512.0f, rateInc_ = 0.25f, noise_ = 0.003f, wobDepth_ = 0.0f;
    float holdL_ = 0, holdR_ = 0, phase_ = 1.0f;
};

// 46. Saturation — warm tube-like soft saturation with adjustable even-harmonic character ----
class Saturation final : public Effect {
    enum { kDrive, kCharacter, kOutput, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        drive_.setup(sr, 20.0f);
        out_.setup(sr, 20.0f);
        mix_.setup(sr, 20.0f);
        for (auto& d : dc_) d.setup(sr);
    }
    void reset() override {
        for (auto& s : sh_) s.reset();
        for (auto& d : dc_) d.reset();
    }

protected:
    void update() override {
        target(drive_, dbToGain(p[kDrive]));
        target(out_, dbToGain(p[kOutput]));
        bias_ = 0.6f * p[kCharacter];
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        const float bo = std::tanh(bias_);
        for (int i = 0; i < n; ++i) {
            const float g = drive_.next(), o = out_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i];
                const float y = dc_[c].process(sh_[c].process(x * g + bias_) - bo) / std::sqrt(g) * o;
                ch[c][i] = x * dry + y * wet;
            }
        }
    }

private:
    AdaaTanh sh_[2];
    DcBlocker dc_[2];
    Smoother drive_, out_, mix_;
    float bias_ = 0.2f;
};

// 47. Vinyl — crackle, surface noise, wow and age band-limiting --------------------------------
class Vinyl final : public Effect {
    enum { kCrackle, kNoise, kWow, kAge, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(20.0f, sr));
        dr_.allocate((int)msToSamples(20.0f, sr));
        wow_.setRate(sr, 0.55f);
        mix_.setup(sr, 20.0f);
        clickLp_.setCutoff(sr, 6000.0f);
        noiseLp_.setCutoff(sr, 3500.0f);
    }
    void reset() override {
        dl_.clear(); dr_.clear();
        for (auto& b : bl_) b.reset();
        clickEnv_ = 0.0f;
    }

protected:
    void update() override {
        crackleRate_ = p[kCrackle] * 40.0f / sr;  // clicks per sample
        noise_ = p[kNoise] * 0.012f;
        wowDepth_ = msToSamples(1.2f, sr) * p[kWow];
        const float age = p[kAge];
        bl_[0].set(Biquad::HighPass, sr, 30.0f + 220.0f * age, 0.707f);
        bl_[1].set(Biquad::HighPass, sr, 30.0f + 220.0f * age, 0.707f);
        bl_[2].set(Biquad::LowPass, sr, expMap(1.0f - age, 3500.0f, 18000.0f), 0.707f);
        bl_[3].set(Biquad::LowPass, sr, expMap(1.0f - age, 3500.0f, 18000.0f), 0.707f);
        narrow_ = 0.6f * age;
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        const float base = msToSamples(3.0f, sr);
        for (int i = 0; i < n; ++i) {
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float d = base + wowDepth_ * wow_.next(Lfo::Sine);
            float xl = bl_[2].process(bl_[0].process(dl_.tapHermite(d)));
            float xr = bl_[3].process(bl_[1].process(dr_.tapHermite(d)));
            const float mid = 0.5f * (xl + xr), side = 0.5f * (xl - xr) * (1.0f - narrow_);
            xl = mid + side;
            xr = mid - side;
            if (rng_.unipolar() < crackleRate_) {
                clickEnv_ = 0.05f + 0.35f * rng_.unipolar() * rng_.unipolar();
                clickSign_ = rng_.bipolar() > 0.0f ? 1.0f : -1.0f;
            }
            const float click = clickLp_.lowpass(clickEnv_ * clickSign_ * (0.5f + 0.5f * rng_.bipolar()));
            clickEnv_ *= 0.55f;
            const float hiss = noiseLp_.lowpass(rng_.bipolar()) * noise_;
            const float m = mix_.next();
            l[i] = lerpf(dl_.tapInt((int)base), xl + click + hiss, m);
            r[i] = lerpf(dr_.tapInt((int)base), xr + click * 0.8f + hiss, m);
        }
    }

private:
    DelayLine dl_, dr_;
    Biquad bl_[4];
    Lfo wow_;
    OnePole clickLp_, noiseLp_;
    Random rng_{0xBADC0DEu};
    Smoother mix_;
    float crackleRate_ = 0.0f, noise_ = 0.0f, wowDepth_ = 0.0f, narrow_ = 0.0f;
    float clickEnv_ = 0.0f, clickSign_ = 1.0f;
};

// 48. Tape Saturation — head bump, soft hysteresis-like saturation, HF loss, wow/flutter, hiss
class TapeSaturation final : public Effect {
    enum { kDrive, kWarmth, kWowFlutter, kHiss, kTone };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        dl_.allocate((int)msToSamples(20.0f, sr));
        dr_.allocate((int)msToSamples(20.0f, sr));
        drive_.setup(sr, 20.0f);
        wow_.setRate(sr, 0.7f);
        flutter_.setRate(sr, 7.5f);
        for (auto& d : dc_) d.setup(sr);
    }
    void reset() override {
        dl_.clear(); dr_.clear();
        for (auto& b : bump_) b.reset();
        for (auto& b : tone_) b.reset();
        for (auto& d : dc_) d.reset();
        prev_[0] = prev_[1] = 0.0f;
    }

protected:
    void update() override {
        target(drive_, dbToGain(p[kDrive]));
        for (auto& b : bump_) b.set(Biquad::Peak, sr, 95.0f, 0.9f, 6.0f * p[kWarmth]);
        for (auto& b : tone_) b.set(Biquad::LowPass, sr, p[kTone], 0.6f);
        wf_ = p[kWowFlutter];
        hiss_ = p[kHiss] * 0.01f;
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        const float base = msToSamples(4.0f, sr);
        const float wowD = msToSamples(1.5f, sr), flD = msToSamples(0.12f, sr);
        for (int i = 0; i < n; ++i) {
            dl_.push(l[i]);
            dr_.push(r[i]);
            const float d = base + wf_ * (wowD * wow_.next(Lfo::Sine) + flD * flutter_.next(Lfo::Sine));
            const float g = drive_.next();
            const float in[2] = {dl_.tapHermite(d), dr_.tapHermite(d)};
            for (int c = 0; c < 2; ++c) {
                const float v = bump_[c].process(in[c]) * g;
                // Light "hysteresis": the saturator sees a blend of the current and previous output.
                float y = fastTanh(v + 0.15f * prev_[c]) ;
                prev_[c] = y;
                y = tone_[c].process(dc_[c].process(y)) / std::sqrt(g) + rng_.bipolar() * hiss_;
                ch[c][i] = y;
            }
        }
    }

private:
    DelayLine dl_, dr_;
    Biquad bump_[2], tone_[2];
    DcBlocker dc_[2];
    Lfo wow_, flutter_;
    Random rng_{0x7A9E5u};
    Smoother drive_;
    float wf_ = 0.2f, hiss_ = 0.0f, prev_[2] = {0, 0};
};

// 49. Wave Shaper — fold / sine / cubic / hard transfer curves with bias -------------------------
class WaveShaper final : public Effect {
    enum { kDrive, kShape, kBias, kOutput, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        drive_.setup(sr, 20.0f);
        out_.setup(sr, 20.0f);
        mix_.setup(sr, 20.0f);
        for (auto& d : dc_) d.setup(sr);
    }
    void reset() override { for (auto& d : dc_) d.reset(); }

protected:
    void update() override {
        target(drive_, dbToGain(p[kDrive]));
        target(out_, dbToGain(p[kOutput]));
        shape_ = (int)clampf(std::round(p[kShape]), 0.0f, 3.0f);
        bias_ = p[kBias] * 0.5f;
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        float* ch[2] = {l, r};
        for (int i = 0; i < n; ++i) {
            const float g = drive_.next(), o = out_.next();
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i];
                const float v = x * g + bias_;
                float y;
                switch (shape_) {
                    case 0: {  // triangle wavefolder
                        const float t = (v + 1.0f) * 0.25f;
                        y = 4.0f * std::fabs(t - std::floor(t + 0.5f)) - 1.0f;
                        y = -y;
                        break;
                    }
                    case 1: y = std::sin(0.5f * kPi * v); break;
                    case 2: { const float u = clampf(v, -1.5f, 1.5f); y = u - (u * u * u) / 6.75f; y *= 1.5f; break; }
                    default: y = clampf(v, -1.0f, 1.0f); break;
                }
                ch[c][i] = x * dry + dc_[c].process(y) * o * wet;
            }
        }
    }

private:
    DcBlocker dc_[2];
    Smoother drive_, out_, mix_;
    int shape_ = 0;
    float bias_ = 0.0f;
};

// 50. Downsampler — sample-and-hold decimation at an arbitrary (non-integer) rate -------------
class Downsampler final : public Effect {
    enum { kRate, kSmooth, kMix };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        mix_.setup(sr, 20.0f);
    }
    void reset() override { holdL_ = holdR_ = 0.0f; phase_ = 1.0f; for (auto& b : post_) b.reset(); }

protected:
    void update() override {
        inc_ = clampf(p[kRate] / sr, 0.0005f, 1.0f);
        smooth_ = p[kSmooth] > 0.01f;
        const float fc = expMap(1.0f - p[kSmooth], std::max(200.0f, 0.5f * p[kRate]), 0.45f * sr);
        for (auto& b : post_) b.set(Biquad::LowPass, sr, fc, 0.707f);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            phase_ += inc_;
            if (phase_ >= 1.0f) {
                phase_ -= 1.0f;
                holdL_ = l[i];
                holdR_ = r[i];
            }
            float yl = holdL_, yr = holdR_;
            if (smooth_) { yl = post_[0].process(yl); yr = post_[1].process(yr); }
            const float m = mix_.next();
            l[i] = lerpf(l[i], yl, m);
            r[i] = lerpf(r[i], yr, m);
        }
    }

private:
    Biquad post_[2];
    Smoother mix_;
    float inc_ = 0.125f, phase_ = 1.0f, holdL_ = 0.0f, holdR_ = 0.0f;
    bool smooth_ = false;
};

}  // namespace

std::unique_ptr<Effect> makeDistortion() { return std::make_unique<Distortion>(); }
std::unique_ptr<Effect> makeOverdrive() { return std::make_unique<Overdrive>(); }
std::unique_ptr<Effect> makeFuzz() { return std::make_unique<Fuzz>(); }
std::unique_ptr<Effect> makeBitcrusher() { return std::make_unique<Bitcrusher>(); }
std::unique_ptr<Effect> makeLoFi() { return std::make_unique<LoFi>(); }
std::unique_ptr<Effect> makeSaturation() { return std::make_unique<Saturation>(); }
std::unique_ptr<Effect> makeVinyl() { return std::make_unique<Vinyl>(); }
std::unique_ptr<Effect> makeTapeSaturation() { return std::make_unique<TapeSaturation>(); }
std::unique_ptr<Effect> makeWaveShaper() { return std::make_unique<WaveShaper>(); }
std::unique_ptr<Effect> makeDownsampler() { return std::make_unique<Downsampler>(); }

}  // namespace fx
