// FX Studio — DJ Sound FX sampler: 16 pads of preloaded sounds fired over the music.
//
// Each pad holds a decoded sound (built on a control thread, swapped in atomically, freed off the
// audio thread) and its settings: mode (ONE SHOT, HOLD, TOGGLE, LOOP), quantize (off, 1/16, beat,
// bar of the playing deck), level, pitch, max length, reverb / delay sends and a choke group.
// Beat-synced sounds (snare rolls, builds, risers with a length in beats) read their position from
// the beat clock, so they end exactly on the downbeat at any tempo. Voices: 16 audible + room for
// fading ones; a pad retriggers itself (no pile-up), choke groups cut each other, the oldest voice is
// stolen with a fade when all are busy. STOP ALL fades everything in ~10 ms. The sends feed one
// shared reverb and one tempo-synced echo (TailFx). The sampler never touches the decks: firing a
// sound cannot change a deck's tempo or position.
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

#include "DjPerformance.h"
#include "FxSlot.h"

namespace fx {

class SfxPlayer {
public:
    static constexpr int kPads = 16;
    static constexpr int kVoices = 24;    // 16 audible + fading ones
    static constexpr int kAudible = 16;
    enum Mode : int { kOneShot = 0, kHold, kToggle, kLoop };
    enum Quant : int { kQOff = 0, kQ16, kQBeat, kQBar };

    struct Sample {
        std::vector<float> st;  // interleaved stereo
        int frames = 0;
        float sampleRate = 48000.0f;
        float beats = 0.0f;     // > 0: length in beats (follows the clock)
    };
    static Sample* makeSample(const float* stereo, int frames, float sampleRate, float beats);

    // control thread
    void prepare(float sr);
    void setSample(int pad, Sample* s);  // takes ownership; nullptr clears the pad
    void setPad(int pad, int mode, int quant, float gainDb, float pitchSemis, float lengthSec, float reverb, float delay, int choke);
    void setMasterDb(float db) { if (db == db) masterDb_.store(db < -60 ? -60 : db > 6 ? 6 : db); }
    void trigger(int pad);
    void release(int pad);
    void stopAll();
    void collect();
    void setClockForTest(int64_t (*clock)());

    struct PadState { bool loaded = false, playing = false, waiting = false; float level = 0.0f; };
    PadState padState(int pad) const;
    int activeVoices() const { return activeVoices_.load(std::memory_order_relaxed); }

    // audio thread: ADDS into l/r. clock: beat at the first frame and beats per frame; beatSec for the echo.
    void render(float* l, float* r, int n, bool clockValid, double beat, double bpf, double beatSec);

    SfxPlayer();
    ~SfxPlayer();

private:
    struct Settings {
        std::atomic<int> mode{kOneShot}, quant{kQOff}, choke{0};
        std::atomic<float> gainDb{0.0f}, pitch{0.0f}, length{0.0f}, reverb{0.0f}, delay{0.0f};
    };
    struct Voice {
        bool on = false, waiting = false, held = false, looping = false, synced = false;
        int pad = -1;
        const Sample* s = nullptr;
        double pos = 0.0, startBeat = 0.0, rate = 1.0;
        float env = 0.0f, target = 1.0f, step = 0.0f, gain = 1.0f, rev = 0.0f, dly = 0.0f;
        int64_t played = 0, maxLen = 0;
        uint32_t age = 0;
    };
    struct Event { int pad = 0, cmd = 0; int64_t ns = 0; };
    static void deleteSample(void* p) { delete static_cast<Sample*>(p); }
    static Sample* noChange() { static Sample tag; return &tag; }
    static int64_t nowNs();
    void start(int pad, bool clockValid, double beat);
    void fade(Voice& v, float ms);
    Voice* freeVoice();

    float sr_ = 48000.0f;
    std::atomic<Sample*> pending_[kPads];
    Sample* cur_[kPads] = {};
    Settings set_[kPads];
    std::atomic<float> masterDb_{0.0f};
    float master_ = 1.0f;
    Voice v_[kVoices];
    bool toggled_[kPads] = {};
    uint32_t ageCounter_ = 0;
    EventRing<Event, 128> events_;
    RetireRing retire_;
    TailFx reverb_, echo_;
    std::vector<float> revL_, revR_, dlyL_, dlyR_;
    std::atomic<int> pubFlags_[kPads];
    std::atomic<float> pubLevel_[kPads];
    std::atomic<int> activeVoices_{0};
    int64_t (*clock_)() = &nowNs;
};

}  // namespace fx
