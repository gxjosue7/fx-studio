// FX Studio — shared real-time building blocks used by the drum engine and the DJ engine.
//
//  * RetireRing: objects replaced on the audio thread (effect instances, samples, tracks) are handed
//    back through this SPSC ring and destroyed later on a control thread (drain()).
//  * FxSlot: one effect slot whose effect can be swapped while audio runs. The new instance is
//    created and prepared off the audio thread, published through an atomic pointer, installed by
//    the audio thread and the old one retired. Parameters/enable/mix are atomics. The audio thread
//    never allocates, frees or locks.
//  * EventRing: bounded queue for control events (several producers serialised by a mutex the audio
//    thread never takes; single lock-free consumer: the audio thread).
#pragma once

#include <atomic>
#include <memory>
#include <mutex>

#include "DrumEffects.h"
#include "Effect.h"

namespace fx {

class RetireRing {
public:
    using Deleter = void (*)(void*);
    static constexpr int kCap = 512;
    // Audio thread. Returns false when full (caller retries on a later block).
    bool push(void* p, Deleter d) {
        const int t = tail_.load(std::memory_order_relaxed);
        const int next = (t + 1) % kCap;
        if (next == head_.load(std::memory_order_acquire)) return false;
        items_[t] = {p, d};
        tail_.store(next, std::memory_order_release);
        return true;
    }
    int freeSpace() const {
        const int used = (tail_.load(std::memory_order_relaxed) - head_.load(std::memory_order_acquire) + kCap) % kCap;
        return kCap - 1 - used;
    }
    // Control thread (single consumer: callers serialise).
    void drain() {
        int h = head_.load(std::memory_order_relaxed);
        while (h != tail_.load(std::memory_order_acquire)) {
            const Item it = items_[h];
            if (it.p && it.d) it.d(it.p);
            h = (h + 1) % kCap;
            head_.store(h, std::memory_order_release);
        }
    }

private:
    struct Item { void* p; Deleter d; };
    Item items_[kCap] = {};
    std::atomic<int> head_{0}, tail_{0};
};

template <class T, int Cap>
class EventRing {
public:
    // Any thread (producers serialised by a mutex the consumer never takes). False when full.
    bool push(const T& e) {
        std::lock_guard<std::mutex> lock(mutex_);
        const int t = tail_.load(std::memory_order_relaxed);
        const int next = (t + 1) % Cap;
        if (next == head_.load(std::memory_order_acquire)) return false;
        ring_[t] = e;
        tail_.store(next, std::memory_order_release);
        return true;
    }
    // Consumer (audio thread).
    bool pop(T& out) {
        const int h = head_.load(std::memory_order_relaxed);
        if (h == tail_.load(std::memory_order_acquire)) return false;
        out = ring_[h];
        head_.store((h + 1) % Cap, std::memory_order_release);
        return true;
    }
    // Drops everything queued (stream stopped: called while no consumer runs).
    void flush() {
        std::lock_guard<std::mutex> lock(mutex_);
        head_.store(tail_.load());
    }

private:
    T ring_[Cap] = {};
    std::atomic<int> head_{0}, tail_{0};
    std::mutex mutex_;
};

class FxSlot {
public:
    FxSlot();
    ~FxSlot();
    FxSlot(const FxSlot&) = delete;
    FxSlot& operator=(const FxSlot&) = delete;

    // ---- control thread (callers serialise these with their own mutex) ----
    // chainIndex: 0..chainEffectCount()-1, or -1 to empty the slot. Allocates.
    bool setEffect(int chainIndex, float sampleRate, int maxBlock);
    void setEnabled(bool on) { enabled_.store(on, std::memory_order_relaxed); }
    void setMix(float m);
    bool setParam(int param, float value);
    int effect() const { return ctlType_.load(); }
    bool enabled() const { return enabled_.load(std::memory_order_relaxed); }

    // ---- stream stopped ----
    void prepare(float sampleRate, int maxBlock);

    // ---- audio thread ----
    bool hasPending() const { return pending_.load(std::memory_order_acquire) != nullptr; }
    // Installs a pending instance (old one goes to the retire ring). False if the ring is full.
    bool install(RetireRing& ring);
    // In-place processing with the slot's mix crossfade. dryL/dryR: scratch buffers of >= n.
    // tail is set when an enabled effect with a tail (delay/reverb) ran.
    void process(float* l, float* r, int n, bool bypass, float tempo, float* dryL, float* dryR, bool& tail);
    void onHit();       // restarts hit-retriggered envelopes (pitch drop/rise)
    void resetFx();     // clears the effect state (after a stop fade)
    bool active() const;  // has an effect that is on or still fading

private:
    struct Instance {
        std::unique_ptr<Effect> fx;
        int type = -1;
    };
    static void deleteInstance(void* p) { delete static_cast<Instance*>(p); }

    std::atomic<Instance*> pending_{nullptr};
    Instance* cur_ = nullptr;
    std::atomic<int> ctlType_{-1};
    std::atomic<int> paramType_{-1};
    std::atomic<bool> enabled_{false};
    std::atomic<float> mix_{1.0f};
    std::atomic<float> params_[Effect::kMaxParams];
    std::atomic<uint32_t> version_{1};
    uint32_t applied_ = 0;
    bool wasOn_ = false;
    bool tailFx_ = false;
    Smoother wet_;
};

}  // namespace fx
