// FX Studio — beat-synced loop slots (Sound Packs in the DJ Mode and the Remix Studio).
//
// Each slot holds a loop of `beats` beats. While a beat clock is running (a deck playing with a
// grid, or the remix), the loop's read position is DERIVED from the clock:
//      loopBeat = (clockBeat − startBeat) mod beats,   source frame = loopBeat / beats · frames
// so it stays phase-locked to the deck through pitch changes, sync corrections and nudges, with
// no drift. Starting is quantized (next beat or next bar of the grid) or free (immediately), and
// stopping is immediate or at the end of the current loop cycle; both with short fades (no clicks).
// Tempo follows by resampling (pitch moves with the tempo) or, with key lock, through the same
// WSOLA used by the decks (pitch kept). The loop is stored twice in a row so reads that cross the
// loop end (interpolation, WSOLA grains) never fall off the buffer. Without a clock a playing loop
// keeps the last tempo it had (or its own tempo).
//
// Threading: loops are built on a control thread and swapped in through an atomic pointer; the
// old one goes to a retire ring freed by collect(). Commands are time-stamped events (stale ones
// dropped, except stops). No allocation, lock or syscall in render().
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

#include "FxSlot.h"
#include "KeyLock.h"

namespace fx {

class LoopPlayer {
public:
    static constexpr int kSlots = 4;
    struct Loop {
        std::vector<int16_t> pcm;  // 2 cycles + pad, interleaved stereo
        int64_t frames = 0;        // one cycle
        float sampleRate = 48000.0f;
        float beats = 4.0f;
    };
    enum Quant : int { kFree = 0, kBeat = 1, kBar = 2 };

    // control thread
    static Loop* makeLoop(const float* stereo, int frames, float sampleRate, float beats);
    void prepare(float outRate);
    void setLoop(int slot, Loop* loop);   // takes ownership (nullptr clears)
    void play(int slot, int quant);
    void stop(int slot, bool atCycleEnd);
    void setGainDb(int slot, float db);
    void setKeyLock(int slot, bool on);
    void stopAll();
    void collect();
    void setClockForTest(int64_t (*clock)());

    struct State { bool loaded = false, playing = false, waiting = false; float phase = 0.0f; float beats = 0.0f; };
    State state(int slot) const;

    // audio thread: ADDS the loops into l/r. clock: beat at the first frame and beats per frame.
    void render(float* l, float* r, int n, bool clockValid, double beat, double beatsPerFrame);

    ~LoopPlayer();

private:
    struct Event { int slot = 0, cmd = 0, arg = 0; int64_t ns = 0; };
    struct Slot {
        std::atomic<Loop*> pending{noChange()};
        Loop* loop = nullptr;
        std::atomic<float> gainDb{0.0f};
        std::atomic<bool> keyLock{false};
        KeyLock kl;
        // audio thread
        bool playing = false, waiting = false, stopAtEnd = false, synced = false;
        int quant = 0;
        double startBeat = 0.0, ownBeat = 0.0, lastBpf = 0.0;
        float env = 0.0f, envTarget = 0.0f, gain = 1.0f;
        bool klOn = false;
        // published
        std::atomic<int> pubFlags{0};
        std::atomic<float> pubPhase{0.0f}, pubBeats{0.0f};
    };
    static void deleteLoop(void* p) { delete static_cast<Loop*>(p); }
    static Loop* noChange() { static Loop tag; return &tag; }  // "no pending swap" (never installed)
    static int64_t nowNs();
    void renderSlot(Slot& s, float* l, float* r, int n, bool clockValid, double beat, double bpf);

    float sr_ = 48000.0f;
    Slot slots_[kSlots];
    EventRing<Event, 64> events_;
    RetireRing retire_;
    int64_t (*clock_)() = &nowNs;
};

}  // namespace fx
