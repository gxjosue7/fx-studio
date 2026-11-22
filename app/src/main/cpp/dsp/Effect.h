// FX Studio — effect interface and descriptors.
//
// The descriptors declared here are the single source of truth for every effect: the Kotlin UI
// receives them as JSON through JNI, so adding a new effect only requires writing its DSP class
// and one registry entry (EffectRegistry.cpp). Nothing in the engine or the UI has to change.
#pragma once

#include <memory>
#include <vector>

#include "DspCore.h"

namespace fx {

enum class Category : int { Delay = 0, Reverb = 1, Modulation = 2, Filter = 3, Distortion = 4, Pitch = 5 };

enum class Scale : int { Linear = 0, Log = 1, Integer = 2, Choice = 3 };

struct ParamSpec {
    const char* id;
    const char* name;
    float min;
    float max;
    float def;
    const char* unit;
    Scale scale;
    const char* choices;  // "A|B|C" for Scale::Choice, nullptr otherwise
};

class Effect {
public:
    static constexpr int kMaxParams = 8;
    virtual ~Effect() = default;

    // Called off the audio thread (stream (re)start). All memory must be allocated here.
    virtual void prepare(float sampleRate, int maxBlock) {
        sr = sampleRate;
        maxBlockSize = maxBlock;
    }
    // Clears internal state (delay buffers, filter memories). Must not allocate.
    virtual void reset() {}

    // Audio thread. In-place stereo processing.
    void processBlock(float* l, float* r, int n) {
        if (dirty) {
            dirty = false;
            update();
            primed = true;
        }
        process(l, r, n);
    }
    // Clears state and makes the next update() snap smoothers to their targets (no glide).
    void resetAll() {
        reset();
        primed = false;
        dirty = true;
    }
    // Effects that need recent audio at the moment they are switched on (freeze, stutter,
    // scratch, tape stop, glitch) receive the dry signal while they are off. Cheap: buffer write.
    virtual bool wantsIdleInput() const { return false; }
    virtual void idle(const float* /*l*/, const float* /*r*/, int /*n*/) {}
    void setParam(int i, float v) {
        if (i >= 0 && i < kMaxParams && p[i] != v) {
            p[i] = v;
            dirty = true;
        }
    }
    float param(int i) const { return p[i]; }

    // Audio thread hooks for effects whose behaviour depends on the activation moment
    // (freeze, stutter, tape stop, scratch...).
    virtual void onActivate() {}
    virtual void onRelease() {}
    // Crossfade time used when the effect is switched off (non-tail effects).
    virtual float releaseMs() const { return 25.0f; }

    // Musical tempo for tempo-synced effects (beat repeat, drum delay, filter sweep...). Set by the
    // host (drum engine, DJ deck/master) before processing; each instance has its own tempo.
    void setTempo(float bpm) { if (std::isfinite(bpm) && bpm > 0.0f) tempo_ = clampf(bpm, 20.0f, 400.0f); }
    float tempo() const { return tempo_; }

protected:
    virtual void update() {}
    virtual void process(float* l, float* r, int n) = 0;

    // Sets a smoother target, or snaps it on the first update after prepare/reset.
    void target(Smoother& s, float v) const {
        if (primed) s.setTarget(v);
        else s.snap(v);
    }

    float beatsToSamples(float beats) const { return beats * 60.0f / tempo_ * sr; }

    float sr = 48000.0f;
    float tempo_ = 120.0f;
    int maxBlockSize = 1024;
    float p[kMaxParams] = {};
    bool dirty = true;
    bool primed = false;
};

// "Equal-ish loudness" dry/wet law: dry stays at unity until 50 %, wet reaches unity at 50 %.
inline void mixLaw(float mix, float& dry, float& wet) {
    dry = std::min(1.0f, 2.0f * (1.0f - mix));
    wet = std::min(1.0f, 2.0f * mix);
}

// Stereo history buffer used by effects that freeze/replay recent audio.
class StereoHistory {
public:
    void allocate(int samples) {
        l.allocate(samples);
        r.allocate(samples);
    }
    void clear() {
        l.clear();
        r.clear();
    }
    void push(float a, float b) {
        l.push(a);
        r.push(b);
    }
    DelayLine l, r;
};

struct EffectInfo {
    const char* id;
    const char* name;
    Category category;
    const char* description;
    std::vector<ParamSpec> params;
    // Tail effects (delays/reverbs) keep ringing after being switched off ("spill-over").
    bool hasTail;
    // True when the effect only ADDS signal to the dry path (echo/reverb style). Such effects are
    // meaningful in "parallel" capture mode, where the original app keeps playing the dry signal.
    bool parallelSafe;
    std::unique_ptr<Effect> (*create)();
};

// Registry (EffectRegistry.cpp)
const std::vector<EffectInfo>& effectRegistry();
int findEffect(const char* id);
const char* categoryName(Category c);

}  // namespace fx
