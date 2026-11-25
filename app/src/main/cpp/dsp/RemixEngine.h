// FX Studio — Remix Studio player: the original track + its 4 stems played in lockstep.
//
//   stems (vocals, drums, bass, other) → gain · mute/solo (smoothed) → 1 FX slot each → sum
//   → (FxEngine: drum machine on this beat clock when "replace drums" is on, then the master stage)
// Tempo: target BPM / track BPM. Without key lock it is a speed change (cubic reads, pitch moves);
// with key lock ONE WSOLA search per hop on the original mix drives the grains of all four stems
// (KeyLock::processLinked) — stems stay sample-aligned and the cost is about one deck's key lock.
// Beat clock: from the track's grid (BPM + first beat), published for the drum machine and loops.
// Threading: tracks are swapped as one set through an atomic pointer (retired off the audio
// thread); parameters are atomics; play/pause/seek are atomics with a sequence number.
#pragma once

#include <atomic>
#include <memory>
#include <mutex>

#include "DjTrack.h"
#include "FxSlot.h"
#include "KeyLock.h"
#include "StemSeparator.h"

namespace fx {

class RemixEngine {
public:
    static constexpr int kStems = kStemCount;
    static constexpr int kMaxBlock = 256;

    RemixEngine();
    ~RemixEngine();
    void prepare(float sampleRate);
    float sampleRate() const { return sr_; }

    // control thread. Takes one reference of each (nullptr mix = unload). Stems may be null (not separated yet:
    // the original mix plays instead).
    void load(DjTrack* mix, DjTrack* const stems[kStems]);
    void setStemGain(int stem, float db);
    void setMute(int stem, bool on);
    void setSolo(int stem, bool on);
    bool setFx(int stem, int chainIndex);
    void setFxEnabled(int stem, bool on);
    void setFxMix(int stem, float mix);
    void setFxParam(int stem, int param, float value);
    void setGrid(float bpm, double firstBeat);
    void setTargetBpm(float bpm);  // 0 = original tempo
    void setKeyLock(bool on);
    void setVolumeDb(float db);
    void play(bool on);
    void seek(double seconds);
    void collect();

    struct State { bool loaded = false, stems = false, playing = false; double position = 0, length = 0; float rate = 1, peak = 0; };
    State state() const;

    // audio thread
    void renderAdd(float* l, float* r, int n);
    bool beatClock(double& beat, double& beatsPerFrame) const { beat = clockBeat_; beatsPerFrame = clockBpf_; return clockValid_; }

private:
    struct Set {
        DjTrack* mix = nullptr;
        DjTrack* stems[kStems] = {};
        ~Set();
    };
    static void deleteSet(void* p) { delete static_cast<Set*>(p); }
    static Set* noChange() { static Set* tag = reinterpret_cast<Set*>(&tagByte_); return tag; }
    static char tagByte_;

    float sr_ = 48000.0f;
    std::mutex control_;
    std::atomic<Set*> pending_{noChange()};
    Set* cur_ = nullptr;
    RetireRing retire_;
    std::unique_ptr<FxSlot> fx_[kStems];
    std::atomic<uint32_t> fxEpoch_{1};
    uint32_t fxSeen_ = 0;
    std::atomic<float> gainDb_[kStems], volumeDb_{0.0f};
    std::atomic<bool> mute_[kStems], solo_[kStems];
    std::atomic<float> bpm_{0.0f}, target_{0.0f};
    std::atomic<double> firstBeat_{0.0};
    std::atomic<bool> keyLock_{false}, playing_{false};
    std::atomic<double> seekTo_{0.0};
    std::atomic<uint32_t> seekSeq_{0};
    uint32_t seekSeen_ = 0;
    // audio thread
    double pos_ = 0.0;   // source frames
    float run_ = 0.0f;   // play/pause ramp
    bool klOn_ = false;
    KeyLock kl_;
    Smoother stemSm_[kStems], volSm_;
    float bufL_[kStems][kMaxBlock] = {}, bufR_[kStems][kMaxBlock] = {}, dryL_[kMaxBlock] = {}, dryR_[kMaxBlock] = {};
    bool clockValid_ = false, firstBlock_ = true;
    double clockBeat_ = 0.0, clockBpf_ = 0.0;
    // published
    std::atomic<double> pubPos_{0.0}, pubLen_{0.0};
    std::atomic<int> pubFlags_{0};
    std::atomic<float> pubRate_{1.0f}, pubPeak_{0.0f};
    void processBlock(float* l, float* r, int n);
};

}  // namespace fx
