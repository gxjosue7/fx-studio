// FX Studio — drum engine: drum pads, kits, drum machine (step sequencer) and drum effects.
//
// Signal flow (audio thread, blocks of <= 256 frames):
//   voices (pool of 32) -> pad buffer -> pad effect chain (3 slots) -> volume/pan
//     -> group bus (kick/snare/hihat/cymbal/tom/perc/special, 2 slots each) -> drum master (4 slots)
//     -> reverb send + delay send (tempo synced) -> added to the Independent Mode output.
// Events (live pad hits, sequencer steps, rolls/fills, note repeats, rhythmic echoes) are scheduled
// with sample offsets inside the block, so timing does not depend on the UI thread.
//
// Threading: control methods may be called from any thread; they write atomics or push into a
// lock-free event ring (producers serialised by a small mutex that the audio thread never takes).
// Effect instances / samples are created off the audio thread and handed over through atomic
// pointers; the audio thread installs them and returns the replaced ones through a retire ring,
// freed later by collect() on a control thread. The audio thread never allocates, frees or locks.
#pragma once

#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "DrumEffects.h"
#include "DrumSynth.h"
#include "FxSlot.h"

namespace fx {

class DrumEngine {
public:
    static constexpr int kMaxPads = 64;
    static constexpr int kMaxSteps = 32;
    static constexpr int kVoices = 32;
    static constexpr int kPadPoly = 6;
    static constexpr int kPadSlots = 3;
    static constexpr int kGroupSlots = 2;
    static constexpr int kMasterSlots = 4;
    static constexpr int kGroups = (int)DrumGroup::Count;
    static constexpr int kSampleSlots = 16;
    static constexpr int kSampleBase = 1000;  // sound index of user sample 0
    static constexpr int kMaxBlock = 256;
    static constexpr int kTargetGroup = 100;  // slot target ids: pad index, 100 + group, 200 = master
    static constexpr int kTargetMaster = 200;

    enum PadParam : int {
        kVolume = 0, kPan, kPitch, kDecay, kTone, kAttack, kVelSens, kChoke, kMode, kRepeatDiv,
        kReverbSend, kDelaySend, kGroup, kNoteFx, kNoteRate, kNoteAmount, kPadParamCount
    };
    enum Mode : int { kOneShot = 0, kGate = 1, kRepeat = 2, kRetrigger = 3 };
    enum NoteFx : int { kFxNone = 0, kFxDouble, kFxTriple, kFxRoll, kFxEcho, kNoteFxCount };
    enum Global : int {
        kBpm = 0, kSwing, kSteps, kLoop, kPlaying, kRecord, kQuantize, kMasterVolume,
        kReverbReturn, kReverbSize, kReverbDecay, kReverbDamping, kDelayReturn, kDelayDivision, kDelayFeedback,
        kDelayTone, kRandomPerc, kHumanize,
        kSyncDeck,      // 1 = the drum machine follows the DJ beat clock (tempo + bar phase)
        kPadQuantize,   // live pad hits wait for the DJ grid: 0 off, 1 = 1/16, 2 = 1/8, 3 = 1/4, 4 = 1 bar
        kGroupVolume0, kGroupMute0 = kGroupVolume0 + kGroups, kGlobalCount = kGroupMute0 + kGroups
    };
    enum Perform : int { kPerfSnareRoll = 0, kPerfKickRoll, kPerfHatRoll, kPerfFill, kPerfCount };

    DrumEngine();
    ~DrumEngine();
    DrumEngine(const DrumEngine&) = delete;
    DrumEngine& operator=(const DrumEngine&) = delete;

    // Control thread, audio stream stopped.
    void prepare(float sampleRate);
    float sampleRate() const { return sr_; }

    // ---- pads ----
    void setPadSound(int pad, int sound);  // 0..44 synthesised, kSampleBase + k = user sample k, -1 = empty pad
    void setPadParam(int pad, int param, float value);
    float padParam(int pad, int param) const;
    int padSound(int pad) const;
    void trigger(int pad, float velocity);
    void release(int pad);
    void stopAll();  // stops every voice, repeat, scheduled hit and effect tail (sequencer keeps its state)
    void perform(int action, float velocity);

    // ---- effect slots ----
    bool setSlotEffect(int target, int slot, int chainIndex);  // -1 removes
    void setSlotEnabled(int target, int slot, bool on);
    void setSlotMix(int target, int slot, float mix);
    void setSlotParam(int target, int slot, int param, float value);
    int slotEffect(int target, int slot) const;

    // ---- globals / sequencer ----
    void setGlobal(int id, float value);
    float global(int id) const;
    void setStep(int track, int step, int velocity);  // velocity 0..127 (0 = off)
    int stepValue(int track, int step) const;
    void clearPattern();
    void setTrackMute(int track, bool mute);
    void setTrackSolo(int track, bool solo);

    // ---- samples ----
    bool loadSample(int slot, const float* interleaved, int frames, int channels, float sampleRate);
    void clearSample(int slot);
    bool sampleLoaded(int slot) const;

    // ---- monitoring (any thread) ----
    int currentStep() const { return curStepPub_.load(std::memory_order_relaxed); }
    bool playing() const { return playingPub_.load(std::memory_order_relaxed); }
    uint32_t patternVersion() const { return patternVersion_.load(std::memory_order_relaxed); }
    uint32_t triggerCount(int pad) const;
    float padLevel(int pad) const;
    int activeVoices() const { return activeVoicesPub_.load(std::memory_order_relaxed); }
    uint32_t droppedEvents() const { return dropped_.load(std::memory_order_relaxed); }
    // Live events older than this when the audio thread reads them (stream stopped, reconnecting,
    // engine in another source) are discarded: a tap must never sound seconds later.
    static constexpr int64_t kMaxEventAgeNs = 250'000'000;
    uint32_t staleEvents() const { return stale_.load(std::memory_order_relaxed); }
    bool repeatActive(int pad) const;
    // Stops every Repeat/Retrigger and cancels scheduled pad hits (rolls, fills, echoes). Sent by
    // Kotlin when the pad layout changes (kit load, reorder, delete) and when a finger is lost.
    void resetPadStates() { resetEpoch_.fetch_add(1, std::memory_order_acq_rel); }
    // Host tests only: replaces the steady clock used to time-stamp live events (nullptr = real clock).
    void setClockForTest(int64_t (*clock)()) { clock_ = clock ? clock : &steadyNowNs; }
    void collect();  // frees objects retired by the audio thread (control thread)

    // Global FX bypass (Independent Mode "BYPASS FX"): every drum effect slot plays dry.
    void setBypass(bool on) { bypass_.store(on, std::memory_order_relaxed); }

    // ---- audio thread ----
    void renderAdd(float* l, float* r, int n);
    // DJ Mode: beat position of the master deck at the start of the next renderAdd (valid = a deck
    // with a beat grid is playing). Pads/Independent Mode pass valid = false.
    void setExternalClock(bool valid, double beat, double beatsPerFrame) {
        extValid_ = valid && beatsPerFrame > 0.0;
        extBeat_ = beat;
        extBpf_ = beatsPerFrame;
    }

private:
    struct Pad;
    // Who caused an event: cancelling rules depend on it (sequencer stop, kit change).
    enum Origin : int { kLive = 0, kSequencer = 1, kPerform = 2 };
    struct Event {
        int kind = 0;  // 0 hit, 1 release, 2 stop, 3 perform, 4 step fire
        int pad = 0;
        float vel = 1.0f;
        int recipe = -1;  // sub-hit recipe override (phrases)
        bool fromFx = false;
        int origin = kLive;
        double at = 0.0;   // samples from block start (scheduler)
        int64_t ns = 0;    // live events: steady-clock time of the user action
    };

    FxSlot* slotFor(int target, int slot);
    const FxSlot* slotFor(int target, int slot) const;
    void pushEvent(const Event& e);
    static void deleteSample(void* p) { delete static_cast<SampleData*>(p); }
    void processBlock(float* l, float* r, int n);
    void installPending();
    void handleEvent(const Event& e, int offset);
    void startHit(int pad, float vel, int offset, int recipe, bool fromFx, int origin);
    void schedule(const Event& e);
    void schedulePhrase(int pad, int phrase, float vel, double at, int origin);
    void scheduleRoll(int pad, float vel, double at, float stepBeats, int hits, float v0, float v1, int origin);
    void scheduleNoteFx(int pad, float vel, double at, int origin);
    void cancelOrigin(int origin);
    void cancelAllHits();
    void cancelPad(int pad);
    void fireStep(int step, int offset);
    int findPadInGroup(int group, int nth) const;
    double beatsToSamples(double beats) const;
    void stopNow();
    bool deferToGrid(const Event& e);
    float rand01();
    void randomPerc(int offset, float vel);
    static constexpr int kSeqHit = -3;  // Event::recipe marker for sequencer steps
    bool extValid_ = false;
    double extBeat_ = 0.0, extBpf_ = 0.0, blockBeat_ = 0.0;

    float sr_ = 48000.0f;
    bool prepared_ = false;
    std::mutex control_;

    std::vector<std::unique_ptr<Pad>> pads_;
    std::vector<std::unique_ptr<FxSlot>> groupSlots_, masterSlots_;
    DrumVoice voices_[kVoices];
    uint32_t voiceAge_ = 0;

    // samples
    std::atomic<SampleData*> samplePending_[kSampleSlots];
    SampleData* sampleCur_[kSampleSlots] = {};
    std::atomic<bool> sampleLoaded_[kSampleSlots];

    // lock-free rings
    static constexpr int kEventCap = 512;
    EventRing<Event, kEventCap> events_;
    RetireRing retire_;
    std::atomic<uint32_t> dropped_{0};
    std::atomic<bool> bypass_{false};
    std::atomic<uint32_t> stale_{0};
    std::atomic<uint32_t> resetEpoch_{0};
    uint32_t seenReset_ = 0;
    static int64_t steadyNowNs();
    int64_t (*clock_)() = &steadyNowNs;

    // scheduler (audio thread only)
    static constexpr int kSched = 512;
    Event sched_[kSched];
    bool schedUsed_[kSched] = {};
    int schedCount_ = 0;

    // globals
    std::atomic<float> globals_[kGlobalCount];
    std::atomic<uint32_t> configEpoch_{1};
    uint32_t seenConfig_ = 0;

    // sequencer
    std::atomic<uint8_t> pattern_[kMaxPads][kMaxSteps];
    std::atomic<bool> trackMute_[kMaxPads], trackSolo_[kMaxPads];
    std::atomic<uint32_t> patternVersion_{1};
    std::atomic<int> curStepPub_{-1};
    std::atomic<bool> playingPub_{false};
    std::atomic<int> activeVoicesPub_{0};
    bool seqPlaying_ = false;
    int seqStep_ = -1;
    double seqPhase_ = 0.0, stepLen_ = 6000.0;
    int skipStep_[kMaxPads];
    double freePhase_ = 0.0;
    uint32_t rngState_ = 0x2545F491u;
    uint32_t hitSeed_ = 1;

    // stop handling
    float stopFade_ = -1.0f;

    // buses and sends
    std::vector<float> padL_, padR_, dryL_, dryR_, mstL_, mstR_, revInL_, revInR_, dlyInL_, dlyInR_;
    std::vector<float> grpL_[kGroups], grpR_[kGroups];
    float grpQuiet_[kGroups] = {};
    Smoother grpVol_[kGroups], masterVol_, revRet_, dlyRet_;
    FdnReverb sendRev_;
    DelayLine sendDlyL_, sendDlyR_;
    OnePole sendDlyLp_[2], sendDlyHp_[2];
    Smoother sendDlyTime_;
    float sendQuiet_ = 10.0f;
};

// JSON description of drum instruments, groups, effects and limits (consumed by Kotlin).
std::string drumCatalogJson();

}  // namespace fx
