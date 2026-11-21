// B. REVERB — 10 effects built on an 8-line FDN plus effect-specific structures.
#include "../Effects.h"

namespace fx {
namespace {

// Shared FDN wrapper: maps user parameters to the core and runs dry/wet mixing.
class FdnEffect : public Effect {
public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        rev_.prepare(sr, maxScale(), maxPredelayMs());
        mix_.setup(sr, 20.0f);
        inHp_[0].setCutoff(sr, 90.0f);
        inHp_[1].setCutoff(sr, 90.0f);
    }
    void reset() override {
        rev_.clear();
        inHp_[0].reset();
        inHp_[1].reset();
    }

protected:
    virtual float maxScale() const { return 2.0f; }
    virtual float maxPredelayMs() const { return 210.0f; }
    void run(float* l, float* r, int n) {
        for (int i = 0; i < n; ++i) {
            float wl, wr;
            rev_.tick(inHp_[0].highpass(l[i]), inHp_[1].highpass(r[i]), wl, wr);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * wet;
            r[i] = r[i] * dry + wr * wet;
        }
    }
    void process(float* l, float* r, int n) override { run(l, r, n); }

    FdnReverb rev_;
    Smoother mix_;
    OnePole inHp_[2];
};

// 11. Room ------------------------------------------------------------------------------------
class RoomReverb final : public FdnEffect {
    enum { kSize, kDecay, kDamping, kPredelay, kMix };

protected:
    void update() override {
        rev_.set(0.03f + 0.25f * p[kSize], p[kDecay], p[kDamping], 0.65f, 0.1f, p[kPredelay]);
        target(mix_, p[kMix]);
    }
};

// 12. Hall ------------------------------------------------------------------------------------
class HallReverb final : public FdnEffect {
    enum { kSize, kDecay, kDamping, kPredelay, kMix };

protected:
    void update() override {
        rev_.set(0.3f + 0.4f * p[kSize], p[kDecay], p[kDamping], 0.85f, 0.3f, p[kPredelay]);
        target(mix_, p[kMix]);
    }
};

// 13. Cathedral -------------------------------------------------------------------------------
class CathedralReverb final : public FdnEffect {
    enum { kSize, kDecay, kDamping, kPredelay, kMix };

protected:
    float maxScale() const override { return 3.0f; }
    void update() override {
        rev_.set(0.6f + 0.4f * p[kSize], p[kDecay], p[kDamping], 0.9f, 0.4f, p[kPredelay]);
        target(mix_, p[kMix]);
    }
};

// 14. Plate — small, extremely diffuse and bright -----------------------------------------------
class PlateReverb final : public FdnEffect {
    enum { kSize, kDecay, kDamping, kPredelay, kMix };

protected:
    float maxScale() const override { return 1.2f; }
    void update() override {
        rev_.set(0.1f + 0.45f * p[kSize], p[kDecay], p[kDamping] * 0.6f, 1.0f, 0.15f, p[kPredelay]);
        target(mix_, p[kMix]);
    }
};

// 19. Ambient — very diffuse, heavily modulated wash -------------------------------------------
class AmbientReverb final : public FdnEffect {
    enum { kSize, kDecay, kDamping, kModulation, kMix };

protected:
    float maxScale() const override { return 2.5f; }
    void update() override {
        rev_.set(0.45f + 0.55f * p[kSize], p[kDecay], p[kDamping], 1.0f, p[kModulation], 30.0f);
        target(mix_, p[kMix]);
    }
};

// 20. Large Space — huge virtual volume, up to a minute of decay -------------------------------
class LargeSpaceReverb final : public FdnEffect {
    enum { kSize, kDecay, kDamping, kPredelay, kMix };

protected:
    float maxScale() const override { return 3.0f; }
    float maxPredelayMs() const override { return 320.0f; }
    void update() override {
        rev_.set(0.65f + 0.35f * p[kSize], p[kDecay], p[kDamping], 1.0f, 0.35f, p[kPredelay]);
        target(mix_, p[kMix]);
    }
};

// 15. Spring — dispersive all-pass chain inside a feedback loop (the characteristic "boing") ---
class SpringReverb final : public Effect {
    enum { kDecay, kTension, kDrip, kTone, kMix };
    static constexpr int kStages = 16;
    struct Ap1 {
        float x1 = 0, y1 = 0;
        float process(float x, float a) {
            const float y = a * x + x1 - a * y1;
            x1 = x;
            y1 = flushDenorm(y);
            return y;
        }
    };

public:
    void prepare(float s, int mb) override {
        Effect::prepare(s, mb);
        for (auto& d : loop_) d.allocate((int)msToSamples(90.0f, sr) + 16);
        rev_.prepare(sr, 0.8f, 10.0f);
        mix_.setup(sr, 20.0f);
        len_.setup(sr, 200.0f);
        hp_[0].setCutoff(sr, 180.0f);
        hp_[1].setCutoff(sr, 180.0f);
    }
    void reset() override {
        for (auto& d : loop_) d.clear();
        for (auto& c : ap_) for (auto& a : c) a = Ap1{};
        for (auto& f : lp_) f.reset();
        hp_[0].reset(); hp_[1].reset();
        rev_.clear();
        fb_[0] = fb_[1] = 0.0f;
    }

protected:
    void update() override {
        const float lenMs = 28.0f + 45.0f * p[kTension];
        target(len_, msToSamples(lenMs, sr));
        loopGain_ = std::pow(10.0f, -3.0f * (lenMs * 0.001f) / std::max(0.2f, p[kDecay]));
        apCoef_ = 0.35f + 0.5f * p[kDrip];
        for (auto& f : lp_) f.set(Biquad::LowPass, sr, p[kTone], 0.6f);
        rev_.set(0.08f, p[kDecay] * 0.6f, 0.4f, 0.7f, 0.1f, 0.0f);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float len = len_.next();
            float y[2];
            const float in[2] = {hp_[0].highpass(l[i]), hp_[1].highpass(r[i])};
            for (int c = 0; c < 2; ++c) {
                float v = in[c] + fb_[c];
                for (int k = 0; k < kStages; ++k) v = ap_[c][k].process(v, apCoef_);
                loop_[c].push(v);
                const float out = lp_[c].process(loop_[c].tapLinear(len * (c ? 1.07f : 1.0f)));
                fb_[c] = fastTanh(out * loopGain_ * 1.2f) / 1.2f;
                y[c] = out;
            }
            float dl, dr;
            rev_.tick(y[0] * 0.5f, y[1] * 0.5f, dl, dr);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + (y[0] * 0.8f + dl) * wet;
            r[i] = r[i] * dry + (y[1] * 0.8f + dr) * wet;
        }
    }

private:
    DelayLine loop_[2];
    Ap1 ap_[2][kStages];
    Biquad lp_[2];
    OnePole hp_[2];
    FdnReverb rev_;
    Smoother mix_, len_;
    float loopGain_ = 0.5f, apCoef_ = 0.6f, fb_[2] = {0, 0};
};

// 16. Shimmer — octave (or other interval) pitch shifter inside the reverb feedback ------------
class ShimmerReverb final : public FdnEffect {
    enum { kDecay, kShimmer, kInterval, kDamping, kMix };

public:
    void prepare(float s, int mb) override {
        FdnEffect::prepare(s, mb);
        ps_.prepare(sr, 120.0f);
        ps_.setWindowMs(90.0f);
        loopHp_.setCutoff(sr, 350.0f);
    }
    void reset() override {
        FdnEffect::reset();
        ps_.clear();
        loopHp_.reset();
        last_ = 0.0f;
    }

protected:
    float maxScale() const override { return 2.5f; }
    void update() override {
        static const float semis[] = {12.0f, 7.0f, 19.0f, 24.0f, -12.0f};
        const int idx = (int)clampf(std::round(p[kInterval]), 0.0f, 4.0f);
        ps_.setRatio(std::pow(2.0f, semis[idx] / 12.0f));
        rev_.set(0.75f, p[kDecay], p[kDamping], 1.0f, 0.4f, 20.0f);
        amount_ = p[kShimmer] * 1.6f;
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float sh = fastTanh(amount_ * ps_.process(loopHp_.highpass(last_)));
            float wl, wr;
            rev_.tick(inHp_[0].highpass(l[i]) + sh, inHp_[1].highpass(r[i]) + sh, wl, wr);
            last_ = 0.5f * (wl + wr);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * wet;
            r[i] = r[i] * dry + wr * wet;
        }
    }

private:
    PitchShifter ps_;
    OnePole loopHp_;
    float last_ = 0.0f, amount_ = 0.5f;
};

// 17. Gated — big reverb chopped by an input-triggered gate (80s drums) ------------------------
class GatedReverb final : public FdnEffect {
    enum { kSize, kDecay, kHold, kThreshold, kMix };

public:
    void prepare(float s, int mb) override {
        FdnEffect::prepare(s, mb);
        env_.setup(sr, 1.0f, 60.0f);
        gate_.setup(sr, 4.0f);
    }
    void reset() override {
        FdnEffect::reset();
        env_.reset();
        gate_.snap(0.0f);
        holdLeft_ = 0;
    }

protected:
    void update() override {
        rev_.set(0.3f + 0.6f * p[kSize], p[kDecay], 0.3f, 0.9f, 0.2f, 5.0f);
        hold_ = (int)msToSamples(p[kHold], sr);
        thr_ = dbToGain(p[kThreshold]);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            const float e = env_.process(0.5f * (l[i] + r[i]));
            if (e > thr_) holdLeft_ = hold_;
            gate_.setTarget(holdLeft_ > 0 ? 1.0f : 0.0f);
            if (holdLeft_ > 0) --holdLeft_;
            const float g = gate_.next();
            float wl, wr;
            rev_.tick(inHp_[0].highpass(l[i]), inHp_[1].highpass(r[i]), wl, wr);
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + wl * g * wet * 1.4f;
            r[i] = r[i] * dry + wr * g * wet * 1.4f;
        }
    }

private:
    EnvelopeFollower env_;
    Smoother gate_;
    int hold_ = 10000, holdLeft_ = 0;
    float thr_ = 0.03f;
};

// 18. Reverse Reverb — reverb tail played backwards in windowed segments (swells) --------------
class ReverseReverb final : public FdnEffect {
    enum { kLength, kDecay, kSize, kMix };
    struct Reader {
        float phase = 0.0f;
        float process(const DelayLine& d, float seg) {
            phase += 1.0f / seg;
            if (phase >= 1.0f) phase -= 1.0f;
            float p2 = phase + 0.5f;
            if (p2 >= 1.0f) p2 -= 1.0f;
            const float g1 = 0.5f - 0.5f * std::cos(kTwoPi * phase);
            return d.tapLinear(2.0f + 2.0f * phase * seg) * g1 + d.tapLinear(2.0f + 2.0f * p2 * seg) * (1.0f - g1);
        }
    };

public:
    void prepare(float s, int mb) override {
        FdnEffect::prepare(s, mb);
        bl_.allocate((int)msToSamples(4200.0f, sr));
        br_.allocate((int)msToSamples(4200.0f, sr));
    }
    void reset() override {
        FdnEffect::reset();
        bl_.clear(); br_.clear();
        rl_.phase = 0.0f; rr_.phase = 0.0f;
    }

protected:
    void update() override {
        seg_ = msToSamples(p[kLength], sr);
        rev_.set(0.3f + 0.6f * p[kSize], p[kDecay], 0.35f, 0.9f, 0.2f, 0.0f);
        target(mix_, p[kMix]);
    }
    void process(float* l, float* r, int n) override {
        for (int i = 0; i < n; ++i) {
            float wl, wr;
            rev_.tick(inHp_[0].highpass(l[i]), inHp_[1].highpass(r[i]), wl, wr);
            bl_.push(wl);
            br_.push(wr);
            const float yl = rl_.process(bl_, seg_) * 1.5f, yr = rr_.process(br_, seg_) * 1.5f;
            float dry, wet;
            mixLaw(mix_.next(), dry, wet);
            l[i] = l[i] * dry + yl * wet;
            r[i] = r[i] * dry + yr * wet;
        }
    }

private:
    DelayLine bl_, br_;
    Reader rl_, rr_;
    float seg_ = 38400.0f;
};

}  // namespace

std::unique_ptr<Effect> makeRoomReverb() { return std::make_unique<RoomReverb>(); }
std::unique_ptr<Effect> makeHallReverb() { return std::make_unique<HallReverb>(); }
std::unique_ptr<Effect> makeCathedralReverb() { return std::make_unique<CathedralReverb>(); }
std::unique_ptr<Effect> makePlateReverb() { return std::make_unique<PlateReverb>(); }
std::unique_ptr<Effect> makeSpringReverb() { return std::make_unique<SpringReverb>(); }
std::unique_ptr<Effect> makeShimmerReverb() { return std::make_unique<ShimmerReverb>(); }
std::unique_ptr<Effect> makeGatedReverb() { return std::make_unique<GatedReverb>(); }
std::unique_ptr<Effect> makeReverseReverb() { return std::make_unique<ReverseReverb>(); }
std::unique_ptr<Effect> makeAmbientReverb() { return std::make_unique<AmbientReverb>(); }
std::unique_ptr<Effect> makeLargeSpaceReverb() { return std::make_unique<LargeSpaceReverb>(); }

}  // namespace fx
