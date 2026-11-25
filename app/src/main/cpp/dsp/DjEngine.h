// FX Studio — DJ Mode engine: two independent decks and a two-channel DJ mixer.
//
//   Deck A/B: DjTrack (mmap'd PCM) → variable-speed playback (cubic interpolation; pitch = speed,
//             no key lock) with click-free play/pause, cue, seek, hot cues, loops, beat jump and
//             jog (scratch on the platter, nudge on the rim)
//          → channel strip: trim → 3-band isolator EQ (LR4 250 Hz / 2.5 kHz, full kill) → DJ Filter
//             (rack effect reused) → 2 FX slots → channel fader → meter
//   → crossfader (smooth / linear / sharp curves, per-deck assign) → 2 master FX slots
//   → master volume → (FxEngine::processMaster: limiter + meters) → output
//
// Beat grid (per deck: kBpm + kFirstBeat, from the analysis or the user) drives:
//   QUANTIZE (global): hot cues / cue / loop in-out / auto loops / rolls land on the grid; a hot
//            cue jump while playing keeps the current beat phase.
//   SYNC (per deck): a follower takes the master's tempo (×½/×1/×2, whichever is closest) and keeps
//            its beat phase locked: a crossfaded phase snap when sync engages or after a jump, then a
//            gentle speed correction (≤ ±4 %) for drift.
//   ROLL: momentary loop of a beat division with SLIP (the track keeps running underneath and
//         playback continues there on release). REVERSE: backwards playback, optionally with slip.
//   Beat clock: the master deck's beat position for the sampler (quantized pads, drum machine sync).
//
// Threading as in DrumEngine: control calls write atomics or push time-stamped events (stale
// transport events are dropped: a press never acts seconds later); tracks/effects are swapped through
// atomic pointers and retired to a control thread. No allocation, lock or syscall on the audio thread.
#pragma once

#include <atomic>
#include <memory>
#include <mutex>

#include "DjTrack.h"
#include "FxSlot.h"
#include "KeyLock.h"
#include "LoopPlayer.h"
#include "DjPerformance.h"
#include "SfxPlayer.h"

namespace fx {

// Cubic (Hermite) read used by the decks; exposed for host tests (reference measurements).
void readFrameForTest(const int16_t* pcm, int64_t avail, double pos, float& a, float& b);

class DjEngine {
public:
    static constexpr int kDecks = 2;
    static constexpr int kHotCues = 8;
    static constexpr int kDeckFx = 2;
    static constexpr int kMasterFx = 2;
    static constexpr int kMaxBlock = 256;
    static constexpr int kTargetMaster = 100;  // FX slot target id: deck index, or 100 = master
    static constexpr int64_t kMaxEventAgeNs = 250'000'000;
    static constexpr float kFramesPerRevSeconds = 1.8f;  // one jog turn = 1.8 s of audio (33 1/3 rpm)

    enum DeckParam : int {
        kPitch = 0,     // speed change, fraction (-0.5..0.5); pitch follows (no key lock)
        kTrim,          // dB (-24..12)
        kEqLow,         // -1 (kill) .. 0 (flat) .. +1 (+6 dB)
        kEqMid,
        kEqHigh,
        kFilter,        // -1 LP .. 0 off .. +1 HP
        kFader,         // 0..1
        kXfAssign,      // 0 = A side, 1 = THRU, 2 = B side
        kBpm,           // analysed / tapped BPM of the track (0 = unknown)
        kFirstBeat,     // seconds of the first beat (beat grid)
        kSync,          // 1 = follow the sync master (tempo + phase)
        kKeyLock,       // 1 = tempo changes keep the pitch (WSOLA); bypassed while scratching / reversing
        kPfl,           // 1 = deck sent to the headphone cue bus (pre-fader listen: post EQ/filter/FX, pre fader)
        kDeckParamCount
    };
    // xfader -1..1, curve 0 smooth/1 linear/2 sharp, master dB, quantize 0/1, sync master deck 0/1,
    // cue mix 0 (cue only) .. 1 (master only), cue level dB, cue routing (see CueMode; applied by the output stage)
    enum Global : int { kCrossfader = 0, kXfCurve, kMasterVolume, kQuantize, kSyncMaster, kCueMix, kCueLevel, kCueMode, kGlobalCount };
    // Where the headphone cue goes. The engine always renders the cue bus when asked; the output stage
    // (FxEngine) decides the channel layout: kCueOff = stereo master only, kCueSplit = L master mono /
    // R cue mono (one stereo output, e.g. a Y cable), kCueMulti = 4-channel device: 1/2 master, 3/4 cue.
    enum CueMode : int { kCueOff = 0, kCueSplit = 1, kCueMulti = 2 };
    enum Command : int {
        kPlay = 0, kPause, kPlayPause, kCueDown, kCueUp, kSeek, kHotCueSet, kHotCueJump, kHotCueDelete,
        kLoopIn, kLoopOut, kLoopExit, kReloop, kAutoLoop, kBeatJump, kJogTouch, kJogMove, kSetCue,
        kRollStart,     // value = beats (loop roll with slip while held)
        kRollEnd,
        kReverse,       // value 1/0; index 1 = slip ("censor": playback resumes where it would have been)
        kPerf           // index = PerfFx id, value 1 = press / on, 0 = release / off (see DjPerformance.h)
    };

    DjEngine();
    ~DjEngine();
    DjEngine(const DjEngine&) = delete;
    DjEngine& operator=(const DjEngine&) = delete;

    void prepare(float sampleRate);  // stream stopped
    float sampleRate() const { return sr_; }

    // ---- control API (any thread) ----
    // Loads a track (takes one reference; nullptr ejects). The deck stops, position 0.
    void load(int deck, DjTrack* track);
    void setParam(int deck, int param, float value);
    float param(int deck, int param) const;
    void setGlobal(int id, float value);
    float global(int id) const;
    // value: seconds for kSeek/kSetCue/kHotCueSet(>=0 explicit position, <0 current), beats for
    // kAutoLoop/kBeatJump, revolutions for kJogMove, 1/0 for kJogTouch.
    void command(int deck, int cmd, int index = 0, double value = -1.0);
    bool setFx(int target, int slot, int chainIndex);
    void setFxEnabled(int target, int slot, bool on);
    void setFxMix(int target, int slot, float mix);
    void setFxParam(int target, int slot, int param, float value);
    void pauseAll();
    void collect();  // frees retired tracks / effect instances (control thread)

    // ---- state (any thread) ----
    struct DeckState {
        double position = 0;    // seconds
        double length = 0;      // seconds of decoded audio (grows while loading)
        bool loaded = false, playing = false, complete = false, scratching = false, loopActive = false, buffering = false;
        double cue = 0, loopIn = -1, loopOut = -1;
        double hotCues[kHotCues] = {};  // -1 = empty
        float rate = 1.0f;      // effective speed
        float peak = 0.0f;      // channel meter (post fader)
        int64_t stampNs = 0;    // steady-clock time of this snapshot (for UI extrapolation)
        double beat = -1e9;     // beat position on the grid (beats from the first beat), -1e9 = no grid
        float effPitch = 0.0f;  // pitch actually applied (the sync master's tempo when following)
        double slip = -1.0;     // seconds where the track continues underneath (roll / censor), -1 = none
        bool synced = false, rolling = false, reverse = false;
        float phaseError = 0.0f;  // follower beat phase error vs master (beats, -0.5..0.5)
        int motion = -1;          // running motion performance effect (PerfFx id), -1 = none
        uint32_t perfPost = 0;    // bit k = post effect kPfGate8 + k is on
        bool tail = false;        // an echo / reverb tail is ringing
    };
    DeckState deckState(int deck) const;
    // Sound Pack loops locked to the beat clock (mixed after the crossfader, before the master FX).
    LoopPlayer& loops() { return loops_; }
    // Sound FX sampler (16 pads over the music, on the beat clock; mixed with the loops).
    SfxPlayer& sfx() { return sfx_; }
    float masterPeak() const { return masterPeak_.load(std::memory_order_relaxed); }
    uint32_t staleEvents() const { return stale_.load(std::memory_order_relaxed); }
    void setClockForTest(int64_t (*clock)()) { clock_ = clock ? clock : &steadyNowNs; }

    // ---- audio thread ----
    // cueL/cueR (optional): the headphone mix is ADDED there: level · ((1 − mix) · Σ PFL decks + mix · master).
    void renderAdd(float* l, float* r, int n, float* cueL = nullptr, float* cueR = nullptr);
    // Beat clock at the start of the last renderAdd call (master deck playing with a grid).
    bool beatClock(double& beat, double& beatsPerFrame) const {
        beat = clockBeat_;
        beatsPerFrame = clockBpf_;
        return clockValid_;
    }

private:
    struct Deck;
    struct Event {
        int deck = 0, cmd = 0, index = 0;
        double value = 0.0;
        int64_t ns = 0;
    };
    static int64_t steadyNowNs();
    static void releaseTrack(void* p) { static_cast<DjTrack*>(p)->release(); }
    FxSlot* fxSlot(int target, int slot);
    void processBlock(float* l, float* r, int n, float* cueL, float* cueR);
    void handle(Deck& d, const Event& e);
    void jumpTo(Deck& d, double frame);
    void renderDeck(Deck& d, float* l, float* r, int n);
    double beatFrames(const Deck& d, double beats) const;
    bool hasGrid(const Deck& d) const;
    double beatLen(const Deck& d) const;        // track frames per beat
    double beatAt(const Deck& d, double frame) const;
    double frameAt(const Deck& d, double beat) const;
    double snap(const Deck& d, double frame) const;  // nearest beat (when quantize is on)
    bool quantize() const;
    void updateSync();
    void updateClock();
    void startPerf(Deck& d, int id, bool on);
    double motionStep(Deck& d);   // speed multiplier of the running motion effect (advances it)
    void endMotion(Deck& d);
    double beatSeconds(const Deck& d) const;

    float sr_ = 48000.0f;
    bool prepared_ = false;
    std::mutex control_;
    std::unique_ptr<Deck> decks_[kDecks];
    std::unique_ptr<FxSlot> masterFx_[kMasterFx];
    std::atomic<float> globals_[kGlobalCount];
    EventRing<Event, 256> events_;
    RetireRing retire_;
    std::atomic<uint32_t> configEpoch_{1}, stale_{0};
    uint32_t seenConfig_ = 0;
    std::atomic<float> masterPeak_{0.0f};
    Smoother xfSm_, masterSm_, cueMixSm_, cueLevelSm_;
    Smoother pflSm_[kDecks];
    float preL_[kDecks][kMaxBlock] = {}, preR_[kDecks][kMaxBlock] = {};
    float bufL_[kDecks][kMaxBlock] = {}, bufR_[kDecks][kMaxBlock] = {};
    float dryL_[kMaxBlock] = {}, dryR_[kMaxBlock] = {};
    int64_t (*clock_)() = &steadyNowNs;
    bool clockValid_ = false;
    double clockBeat_ = 0.0, clockBpf_ = 0.0, blockBeat_ = 0.0;
    LoopPlayer loops_;
    SfxPlayer sfx_;
};

}  // namespace fx
