// FX Studio — DJ performance effects (per deck), used by DjEngine.
//
// Two families:
//  - MOTION effects change how the deck reads the track (speed / direction curves): brakes,
//    turntable stop, start/stop, backspin, spinback, reverse spin, rewinds, pitch drop/rise,
//    scratch. They live in DjEngine::renderDeck (they need the deck's position, slip and grid).
//  - POST effects process the deck's signal after its FX slots, before the channel fader:
//    echo / delay / spiral / reverb OUT (a tail that keeps sounding after the deck stops),
//    beat-locked gate (transform), sweep up/down, filter drop, noise sweep, vinyl noise.
// Everything is allocated in prepare(); process() is allocation/lock/syscall free.
#pragma once

#include <cstdint>
#include <vector>

#include "DspCore.h"

namespace fx {

// Ids shared with Kotlin (DjPerf.kt). Keep the order.
enum PerfFx : int {
    kPfVinylBrake = 0, kPfQuickBrake, kPfSlowBrake, kPfBrakeHold, kPfBrakeEcho, kPfTurntableStop, kPfStartStop,
    kPfBackspin, kPfSpinback, kPfSpinbackEcho, kPfReverseSpin, kPfRewind, kPfTapeRewind, kPfScratchRewind,
    kPfPitchDrop, kPfPitchRise, kPfScratch,
    kPfEchoOut, kPfDelayOut, kPfSpiralEcho, kPfReverbOut,
    kPfGate8, kPfGate16, kPfSweepUp, kPfSweepDown, kPfFilterDrop, kPfNoiseSweep, kPfVinylNoise,
    kPfCount
};
inline bool perfIsMotion(int id) { return id >= kPfVinylBrake && id <= kPfScratch; }
inline bool perfIsOut(int id) { return id >= kPfEchoOut && id <= kPfReverbOut; }
inline bool perfIsPost(int id) { return id >= kPfGate8 && id < kPfCount; }

// Echo / ping-pong / spiral delay and a small reverb, fed by a gated input; keeps ringing after the
// input closes and switches itself off once silent.
class TailFx {
public:
    enum Mode : int { kEcho = 0, kPingPong, kSpiral, kReverb, kEchoReverb };
    void prepare(float sr);
    void reset();
    // Opens the tail. beatSec: delay times follow the tempo (3/4 beat echo, 1/4 beat ping-pong, spiral 1/2 → 1/16).
    void start(int mode, double beatSec);
    void setTempo(double beatSec) { beatSec_ = beatSec > 0.05 ? beatSec : 0.5; }
    // Adds the tail into out*. in*: the signal that may enter, scaled by inGain (0 = closed).
    void process(const float* inL, const float* inR, float inGain, float* outL, float* outR, int n);
    bool active() const { return active_; }

private:
    float readDelay(const std::vector<float>& buf, double delaySamples) const;
    float sr_ = 48000.0f;
    std::vector<float> dl_, dr_;
    int w_ = 0, size_ = 1;
    int mode_ = kEcho;
    double beatSec_ = 0.5, t_ = 0.0;
    float fb_ = 0.6f, lpL_ = 0.0f, lpR_ = 0.0f, energy_ = 0.0f;
    bool active_ = false;
    int quiet_ = 0;
    // reverb: 4 combs + 2 all-passes per channel (Schroeder/Freeverb style)
    std::vector<float> comb_[8], ap_[4];
    int combIdx_[8] = {}, apIdx_[4] = {};
    float combLp_[8] = {};
};

// Post effects of one deck. beat / bpf: the deck's beat position at the block start and beats per
// frame (bpf = 0 when the deck has no grid: a 120 BPM free clock is used for the gate).
class PerfPost {
public:
    void prepare(float sr);
    void reset();
    void set(int id, bool on, double beat);  // kPfGate8 … kPfVinylNoise
    bool on(int id) const;
    void process(float* l, float* r, int n, double beat, double bpf);
    bool anyOn() const { return mask_ != 0 || noiseLevel_ > 0.0f || sweepMix_ > 0.0f || gateEnv_ < 1.0f; }
    uint32_t mask() const { return mask_; }

private:
    float sr_ = 48000.0f;
    uint32_t mask_ = 0;
    // gate
    float gateEnv_ = 1.0f;
    double freeBeat_ = 0.0;
    // sweeps / filter drop: one SVF pair, exponential cutoff glides, crossfaded in and out
    Svf svf_[2];
    int sweepKind_ = 0;  // 1 up (HP), 2 down (LP), 3 drop (LP fast)
    double sweepStartBeat_ = 0.0;
    float sweepMix_ = 0.0f, cutoff_ = 20000.0f;
    // noise sweep (4-beat riser on top of the deck)
    Svf noiseF_;
    double noiseStartBeat_ = -1.0;
    float noiseLevel_ = 0.0f;
    uint32_t rng_ = 22222;
    // vinyl noise
    float hissLp_ = 0.0f, crackle_ = 0.0f;
    float rnd() { rng_ = rng_ * 1664525u + 1013904223u; return (float)(rng_ >> 8) / 8388608.0f - 1.0f; }
};

}  // namespace fx
