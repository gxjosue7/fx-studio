// Built-in TEST signal generator. It exists only to exercise the engine without another app.
// The UI always labels it "Sinal de teste interno" — it is never presented as Spotify audio.
#pragma once

#include <atomic>

#include "DspCore.h"

namespace fx {

class TestSignal {
public:
    enum Mode { Groove = 0, PinkNoise = 1, ClickTrain = 2, Sine = 3 };

    void prepare(float sr) {
        sr_ = sr;
        step_ = (int)(sr * 60.0f / 100.0f / 4.0f);  // 16th notes at 100 BPM
        bassLp_.set(Biquad::LowPass, sr, 700.0f, 0.9f);
        padLp_[0].set(Biquad::LowPass, sr, 1800.0f, 0.7f);
        padLp_[1].set(Biquad::LowPass, sr, 1800.0f, 0.7f);
        snareBp_.set(Biquad::BandPass, sr, 1800.0f, 0.8f);
        hatHp_.set(Biquad::HighPass, sr, 7000.0f, 0.7f);
        reset();
    }
    void reset() {
        sample_ = 0;
        kickT_ = snareT_ = hatT_ = 1e9f;
        clickCounter_ = 0;
        for (auto& b : pink_) b = 0.0f;
    }
    void setMode(int m) { mode_.store(m); }
    int mode() const { return mode_.load(); }
    // Sample index (since reset) at which the most recent click started; -1 if none yet.
    int64_t lastClickSample() const { return lastClick_.load(); }

    void render(float* l, float* r, int n) {
        const int m = mode_.load(std::memory_order_relaxed);
        for (int i = 0; i < n; ++i) {
            float a = 0, b = 0;
            switch (m) {
                case PinkNoise: a = b = pink() * 0.25f; break;
                case ClickTrain: a = b = click(); break;
                case Sine: {
                    sinePh_ += 440.0f / sr_;
                    sinePh_ -= std::floor(sinePh_);
                    a = b = 0.25f * std::sin(kTwoPi * sinePh_);
                    break;
                }
                default: groove(a, b); break;
            }
            l[i] = a;
            r[i] = b;
            ++sample_;
        }
    }

private:
    float pink() {
        const float w = rng_.bipolar();
        pink_[0] = 0.99886f * pink_[0] + w * 0.0555179f;
        pink_[1] = 0.99332f * pink_[1] + w * 0.0750759f;
        pink_[2] = 0.96900f * pink_[2] + w * 0.1538520f;
        pink_[3] = 0.86650f * pink_[3] + w * 0.3104856f;
        pink_[4] = 0.55000f * pink_[4] + w * 0.5329522f;
        pink_[5] = -0.7616f * pink_[5] - w * 0.0168980f;
        const float y = pink_[0] + pink_[1] + pink_[2] + pink_[3] + pink_[4] + pink_[5] + pink_[6] + w * 0.5362f;
        pink_[6] = w * 0.115926f;
        return y * 0.11f;
    }
    float click() {
        const int period = (int)sr_;  // one click per second
        const int len = (int)(0.004f * sr_);
        const int pos = (int)(clickCounter_ % period);
        ++clickCounter_;
        if (pos == 0) lastClick_.store(sample_);
        if (pos >= len) return 0.0f;
        const float t = (float)pos / (float)len;
        const float env = 0.5f - 0.5f * std::cos(kTwoPi * t);
        return 0.6f * env * std::sin(kTwoPi * 2000.0f * (float)pos / sr_);
    }
    static float polyBlep(float t, float dt) {
        if (t < dt) { t /= dt; return t + t - t * t - 1.0f; }
        if (t > 1.0f - dt) { t = (t - 1.0f) / dt; return t * t + t + t + 1.0f; }
        return 0.0f;
    }
    float saw(float& ph, float hz) {
        const float dt = hz / sr_;
        ph += dt;
        if (ph >= 1.0f) ph -= 1.0f;
        return 2.0f * ph - 1.0f - polyBlep(ph, dt);
    }
    void groove(float& outL, float& outR) {
        static const float kRoots[4] = {110.0f, 87.31f, 130.81f, 98.0f};  // A2 F2 C3 G2
        static const float kChords[4][3] = {{220.0f, 261.63f, 329.63f}, {174.61f, 220.0f, 261.63f},
                                            {261.63f, 329.63f, 392.0f}, {196.0f, 246.94f, 293.66f}};
        const int64_t s = sample_;
        const int stepIdx = (int)((s / step_) % 16);
        const int bar = (int)((s / (step_ * 16)) % 4);
        if (s % step_ == 0) {
            if (stepIdx % 4 == 0 || stepIdx == 10) { kickT_ = 0.0f; kickPh_ = 0.0f; }
            if (stepIdx == 4 || stepIdx == 12) snareT_ = 0.0f;
            if (stepIdx % 2 == 0) { hatT_ = 0.0f; hatOpen_ = stepIdx == 14; }
            if (stepIdx % 2 == 0) bassT_ = 0.0f;
        }
        const float dt = 1.0f / sr_;
        float kick = 0.0f;
        if (kickT_ < 0.6f) {
            const float f = 48.0f + 110.0f * std::exp(-kickT_ / 0.03f);
            kickPh_ += f * dt;
            kick = std::sin(kTwoPi * kickPh_) * std::exp(-kickT_ / 0.22f) * 0.9f;
            kickT_ += dt;
        }
        float snare = 0.0f;
        if (snareT_ < 0.5f) {
            snarePh_ += 185.0f * dt;
            snare = snareBp_.process(rng_.bipolar()) * std::exp(-snareT_ / 0.12f) * 1.6f +
                    std::sin(kTwoPi * snarePh_) * std::exp(-snareT_ / 0.05f) * 0.35f;
            snareT_ += dt;
        }
        float hat = 0.0f;
        if (hatT_ < 0.4f) {
            hat = hatHp_.process(rng_.bipolar()) * std::exp(-hatT_ / (hatOpen_ ? 0.12f : 0.025f)) * 0.35f;
            hatT_ += dt;
        }
        float bass = 0.0f;
        {
            const float env = std::exp(-bassT_ / 0.18f);
            bass = bassLp_.process(saw(bassPh_, kRoots[bar] * 0.5f)) * env * 0.45f;
            bassT_ += dt;
        }
        float padL = 0.0f, padR = 0.0f;
        for (int k = 0; k < 3; ++k) {
            padL += saw(padPh_[k][0], kChords[bar][k] * 0.997f);
            padR += saw(padPh_[k][1], kChords[bar][k] * 1.003f);
        }
        padL = padLp_[0].process(padL) * 0.06f;
        padR = padLp_[1].process(padR) * 0.06f;
        const float centre = kick + snare + bass;
        outL = 0.35f * (centre + hat * 0.8f) + 0.7f * padL;
        outR = 0.35f * (centre + hat * 1.2f) + 0.7f * padR;
    }

    float sr_ = 48000.0f;
    int step_ = 7200;
    int64_t sample_ = 0;
    std::atomic<int> mode_{Groove};
    std::atomic<int64_t> lastClick_{-1};
    int64_t clickCounter_ = 0;
    Random rng_{0x51A71u};
    float pink_[7] = {};
    float sinePh_ = 0.0f;
    float kickT_ = 1e9f, kickPh_ = 0.0f, snareT_ = 1e9f, snarePh_ = 0.0f, hatT_ = 1e9f, bassT_ = 0.0f, bassPh_ = 0.0f;
    bool hatOpen_ = false;
    float padPh_[3][2] = {};
    Biquad bassLp_, padLp_[2], snareBp_, hatHp_;
};

}  // namespace fx
