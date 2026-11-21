// FX Studio — Independent Mode pad engine.
//
// A pad = a procedural sound source (Sources.h) + optionally ONE of the 60 effects (its own
// instance, created from the same registry the chain uses) + gain. Pads 0..59 are "effect pads"
// (pad index == effect slot, with a default source per effect); pads 60.. are "sound pads" (one per
// source, no effect). Pads render only while sounding; idle pads cost no CPU.
//
// Threading: control calls (any thread) write atomics; effect instances are created on the calling
// thread and published with release semantics, never replaced, so the audio thread never sees a
// half-built object. Rendering never locks or allocates.
#pragma once

#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "Effect.h"
#include "Sources.h"

namespace fx {

enum class PadState : int { Idle = 0, Playing = 1, Tail = 2 };

class PadBank {
public:
    static constexpr int kMaxBlock = 256;

    PadBank();
    ~PadBank();
    PadBank(const PadBank&) = delete;
    PadBank& operator=(const PadBank&) = delete;

    // Control thread, audio stream stopped (re-prepares effects already created).
    void prepare(float sampleRate);
    float sampleRate() const { return sr_; }

    int padCount() const { return (int)pads_.size(); }
    int effectPadCount() const { return effectPads_; }
    int firstSourcePad() const { return effectPads_; }

    // ---- control API (any thread) ----
    bool configure(int pad);  // creates/prepares the pad's effect instance if needed (may allocate)
    void setSource(int pad, int sourceIndex);
    void setSourceParam(int pad, int index, float value);
    void setEffectParam(int pad, int index, float value);
    void setIntensity(int pad, float value);
    void setGainDb(int pad, float db);
    void setHold(int pad, bool hold);
    void trigger(int pad);
    void release(int pad);
    void stopAll(bool cutTails);
    PadState state(int pad) const;
    int activeCount() const;
    int sourceOf(int pad) const;

    // ---- audio thread ----
    // Overwrites l/r with the mix of all sounding pads. bypassEffects plays sources dry.
    void render(float* l, float* r, int n, bool bypassEffects, float globalIntensity);

    static int defaultSourceForEffect(const char* effectId);

private:
    struct Pad;
    void renderPad(Pad& p, float* outL, float* outR, int n, bool bypass, float gInt);

    std::vector<std::unique_ptr<Pad>> pads_;
    int effectPads_ = 0;
    float sr_ = 48000.0f;
    bool prepared_ = false;
    std::mutex control_;
    std::atomic<uint32_t> stopEpoch_{0};
    std::atomic<bool> stopCut_{false};
    std::vector<float> srcL_, srcR_, dryL_, dryR_;
};

// JSON description of sources and effect pads (consumed by the Kotlin UI).
std::string padCatalogJson();

}  // namespace fx
