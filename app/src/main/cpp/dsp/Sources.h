// FX Studio — procedural sound sources for the Independent Mode.
//
// Every source is synthesised in real time (oscillators, noise, filters, envelopes); nothing is a
// pre-recorded sample. Parameters are read continuously, so knobs act while the sound plays.
// Sources feed the existing effect processors (one effect instance per pad, see PadBank).
#pragma once

#include <vector>

#include "Effect.h"

namespace fx {

struct SourceInfo {
    const char* id;
    const char* name;
    const char* description;
    bool sustained;     // plays until released (siren, drone, loops) vs. natural end (one-shot)
    bool holdSustains;  // one-shot that sustains while HOLD is pressed (air horn, riser, sweep)
    std::vector<ParamSpec> params;  // up to SourceVoice::kMaxParams
};

const std::vector<SourceInfo>& sourceRegistry();
int findSource(const char* id);

class SourceVoice {
public:
    static constexpr int kMaxParams = 4;

    void prepare(float sampleRate);
    // Audio thread. holdMode = pad is in HOLD (gate) mode.
    void start(int type, const float* params, bool holdMode);
    void setParams(const float* params);  // live update
    void release();                       // gate off (finger lifted / toggled off)
    void kill();                          // fast fade to silence (All Off)
    bool active() const { return active_; }
    bool sourceDone() const { return !active_; }
    // Overwrites l/r with n samples. Returns false once the voice has fully finished.
    bool render(float* l, float* r, int n);

private:
    struct Saw {
        float ph = 0.0f;
        float next(float hz, float sr);
    };
    struct Formants {
        Svf f[3];
        void reset() { for (auto& x : f) x.reset(); }
        float process(float x, float vowel, float sr, int counter);
    };
    float env(float t);  // per-type amplitude envelope (seconds since start)
    void sample(float& a, float& b);

    float sr_ = 48000.0f;
    int type_ = 0;
    float p_[kMaxParams] = {};
    bool hold_ = false, gate_ = false, active_ = false;
    float t_ = 0.0f;           // seconds since start
    float relT_ = -1.0f;       // seconds since release (-1 = not releasing)
    float relLen_ = 0.05f;     // release fade length
    float killFade_ = -1.0f;   // remaining kill fade gain (-1 = not killing)
    float killStep_ = 0.0f;
    int counter_ = 0;
    Random rngL_{0x13579BDu}, rngR_{0x2468ACEu};
    // generator state (shared by the different source types)
    float ph_[8] = {};
    Saw saw_[8];
    Svf svfL_, svfR_, svf2L_, svf2R_;
    Formants formL_, formR_;
    OnePole lp1_, lp2_;
    float misc_[8] = {};
    // groove / phrase sequencer state
    int step_ = -1;
    float stepT_ = 0.0f;
    float kickT_ = 9.0f, snareT_ = 9.0f, hatT_ = 9.0f, bassT_ = 9.0f;
    float sylVowel_ = 0.0f, sylTarget_ = 0.0f, sylPitch_ = 1.0f;
    Biquad hatHp_, snareBp_, bassLp_;
};

}  // namespace fx
