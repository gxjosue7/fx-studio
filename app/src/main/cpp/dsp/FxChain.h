// FX Studio — real-time effect chain.
//
// Threading model:
//   * Control threads (UI / JNI) only write std::atomic values: enabled flags, intensities,
//     parameter targets (+ a version counter) and the chain order (sequence-locked).
//   * The audio thread reads them once per block and applies them. It never locks, never
//     allocates and never blocks. All effect memory is allocated in prepare().
#pragma once

#include <atomic>
#include <memory>
#include <string>
#include <vector>

#include "Effect.h"

namespace fx {

enum class GlobalParam : int {
    MasterVolumeDb = 0,
    GlobalMix = 1,        // 0 = dry chain input, 1 = full chain output
    GlobalIntensity = 2,  // multiplies every slot's intensity
    Bypass = 3,           // 1 = master bypass
    ParallelMode = 4,     // 1 = output only what the chain ADDS (chain - dry), see docs
    InputGainDb = 5,
    LimiterEnabled = 6,
    Count = 7
};

enum class SlotState : int { Off = 0, Active = 1, Releasing = 2 };

class FxChain {
public:
    static constexpr int kMaxBlock = 256;

    FxChain();
    ~FxChain();
    FxChain(const FxChain&) = delete;
    FxChain& operator=(const FxChain&) = delete;

    // Not real-time safe: allocates. Call with the audio stream stopped.
    void prepare(float sampleRate);
    float sampleRate() const { return sr_; }
    int slotCount() const { return (int)slots_.size(); }

    // ---- control API (any thread, lock-free) ----
    void setEnabled(int slot, bool on);
    bool isEnabled(int slot) const;
    void setIntensity(int slot, float v);
    void setParam(int slot, int param, float value);
    float getParam(int slot, int param) const;
    void setOrder(const int* order, int count);
    void setGlobal(GlobalParam p, float v);
    float getGlobal(GlobalParam p) const;
    void allOff();

    // ---- audio thread ----
    void process(float* l, float* r, int n);
    // Independent Mode: master volume + limiter + meters only (the effect slots are not run; pads
    // carry their own effect instances). Does not touch the slots' state.
    void processMaster(float* l, float* r, int n);

    // ---- status (any thread) ----
    SlotState slotState(int slot) const;
    // Peak values since the previous call (reset on read).
    void readMeters(float& inPeak, float& outPeak, float& minGain);
    uint32_t clipEvents() const { return clipEvents_.load(std::memory_order_relaxed); }
    uint32_t nanResets() const { return nanResets_.load(std::memory_order_relaxed); }
    int activeCount() const;

private:
    struct Slot;
    void processChunk(float* l, float* r, int n);
    void processSlot(Slot& s, float* l, float* r, int n, bool runChain);
    void pullOrder();

    std::vector<std::unique_ptr<Slot>> slots_;
    float sr_ = 48000.0f;
    bool prepared_ = false;

    // globals
    std::atomic<float> globals_[(int)GlobalParam::Count];
    Smoother masterSm_, mixSm_, bypassSm_, parallelSm_, inGainSm_;
    float limGain_ = 1.0f, limRelease_ = 0.0f;
    bool wasBypassed_ = false;

    // order (sequence lock)
    std::vector<std::atomic<int>> orderShared_;
    std::atomic<uint32_t> orderSeq_{0};
    uint32_t orderSeqLocal_ = 0xFFFFFFFFu;
    std::vector<int> order_;

    // scratch (allocated in prepare)
    std::vector<float> dryL_, dryR_, fxL_, fxR_, inL_, inR_;

    // meters
    std::atomic<float> inPeak_{0.0f}, outPeak_{0.0f}, minGain_{1.0f};
    std::atomic<uint32_t> clipEvents_{0}, nanResets_{0};
};

// JSON description of every effect (consumed by the Kotlin UI).
std::string catalogJson();

}  // namespace fx
