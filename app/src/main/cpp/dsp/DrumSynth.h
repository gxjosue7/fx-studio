// FX Studio — synthesised drum instruments (Drum Pads / Drum Machine).
//
// Every instrument is generated in real time from a "recipe": a combination of a pitched body
// (sine/triangle/FM with pitch envelope), a second membrane mode, filtered noise, an 808-style
// metallic cluster, modal partials, a transient click and clap bursts, followed by drive and
// bit reduction. The recipes give each of the 45 instruments its own model and parameters; no
// recorded samples are bundled. User-imported samples are played by the same voice (SampleData).
#pragma once

#include <vector>

#include "DspCore.h"

namespace fx {

enum class DrumGroup : int { Kick = 0, Snare, HiHat, Cymbal, Tom, Perc, Special, Count };
const char* drumGroupId(int g);
const char* drumGroupName(int g);

// Composite instruments: the engine schedules a short tempo-synced sequence of other recipes.
enum class DrumPhrase : int { None = 0, Fill, SnareRoll, KickRoll, TomFill };

struct DrumRecipe {
    const char* id = "";
    const char* name = "";
    const char* description = "";
    DrumGroup group = DrumGroup::Perc;
    int choke = 0;  // default choke group (hi-hats share group 1)
    // pitched body
    float bodyHz = 0, bodyEndHz = 0, pitchDecay = 0.05f, bodyDecay = 0.3f, bodyLevel = 0;
    int bodyWave = 0;  // 0 sine, 1 triangle
    float fmRatio = 0, fmIndex = 0, fmDecay = 0.05f;
    float body2Ratio = 0, body2Decay = 0.1f, body2Level = 0;
    // noise
    float noiseLevel = 0, noiseDecay = 0.1f, noiseAttack = 0;
    int noiseFilter = 1;  // 0 low-pass, 1 band-pass, 2 high-pass
    float noiseHz = 3000, noiseQ = 0.7f, noiseSweep = 0;  // sweep: extra cutoff multiplier at t = 0
    // metallic cluster (six detuned squares, TR-808 ratios)
    float metalLevel = 0, metalDecay = 0.1f, metalScale = 1, metalBpHz = 10000, metalHpHz = 7000;
    // modal partials
    float modalHz = 0, modalDecay = 0.1f, modalLevel = 0;
    float modalRatio[4] = {1, 0, 0, 0};
    float modalAmp[4] = {1, 0, 0, 0};
    int modalSquare = 0;
    // transient click
    float clickLevel = 0, clickMs = 2, clickHz = 4000;
    // clap bursts (applied to the noise envelope)
    int bursts = 0;
    float burstMs = 10;
    float drive = 0;   // 0..1
    float crush = 0;   // 0..1 sample-rate / bit reduction
    float length = 0;  // seconds, for reversed / rising / glitch sounds
    int special = 0;   // 0 normal, 1 reversed envelope, 2 rising transition, 3 glitch
    DrumPhrase phrase = DrumPhrase::None;
    float gain = 1;    // relative trim against the group's reference level
    float norm = 1;    // computed once: makes the instrument peak at its group's level
};

const std::vector<DrumRecipe>& drumRegistry();
int findDrum(const char* id);

// User sample (decoded off the audio thread, owned by DrumEngine).
struct SampleData {
    std::vector<float> l, r;  // r empty for mono
    int frames = 0;
    float sampleRate = 48000.0f;
};

// Parameters captured when a hit starts.
struct DrumHit {
    int recipe = 0;                       // index in drumRegistry(), ignored when sample != nullptr
    const SampleData* sample = nullptr;
    float velocity = 1.0f;                // 0..1, already shaped by velocity sensitivity
    float brightness = 1.0f;              // velocity-dependent brightness 0..1
    float pitch = 1.0f;                   // frequency ratio
    float decay = 1.0f;                   // decay scale
    float tone = 0.0f;                    // -1 dark .. +1 bright
    float attackMs = 0.0f;
    int offset = 0;                       // start offset inside the current block
    uint32_t seed = 1;
};

class DrumVoice {
public:
    void prepare(float sampleRate);
    void start(const DrumHit& h);
    void startWith(const DrumRecipe& recipe, const DrumHit& h);
    // Fades the voice out (choke, gate release, stop). offset = samples into the current block.
    void fadeOut(float ms, int offset = 0);
    void kill() { active_ = false; }
    bool active() const { return active_; }
    bool fading() const { return fadeLen_ > 0 || fadePending_ >= 0; }
    const SampleData* sample() const { return h_.sample; }
    float level() const { return envMax_; }
    // Adds n samples into l/r. Returns false once finished.
    bool render(float* l, float* r, int n);

    int owner = -1;
    uint32_t age = 0;

private:
    float synth();
    void finish();
    float sampleTick(float& right);

    float sr_ = 48000.0f;
    DrumHit h_;
    const DrumRecipe* rc_ = nullptr;
    bool active_ = false;
    int delay_ = 0;
    int t_ = 0;            // samples since start
    int lenSamples_ = 0;   // for reversed / rising sounds
    // envelopes (multiplicative per sample)
    float eBody_ = 0, kBody_ = 0, eBody2_ = 0, kBody2_ = 0, ePitch_ = 0, kPitch_ = 0, eFm_ = 0, kFm_ = 0;
    float eNoise_ = 0, kNoise_ = 0, eNoiseAtt_ = 0, kNoiseAtt_ = 0, eMetal_ = 0, kMetal_ = 0;
    float eModal_[4] = {}, kModal_[4] = {};
    float eClick_ = 0, kClick_ = 0, eBurst_ = 0, kBurst_ = 0;
    int burstLen_ = 0, burstsLeft_ = 0, burstPos_ = 0;
    float attackInc_ = 1.0f, attack_ = 1.0f;
    // oscillators
    float phBody_ = 0, phBody2_ = 0, phFm_ = 0;
    float phMetal_[6] = {};
    float phModal_[4] = {};
    Svf noiseF_;
    int noiseUpd_ = 0;
    Biquad metalBp_, metalHp_, clickHp_, modalBp_;
    OnePole toneLp_, toneHp_, toneLpR_, toneHpR_;
    Random rng_;
    float crushHold_ = 0;
    int crushCount_ = 0;
    // glitch state
    int glitchLeft_ = 0;
    float glitchHz_ = 200, glitchNoise_ = 0, glitchGate_ = 1, glitchCrush_ = 0, glitchEnv_ = 1, glitchK_ = 1;
    float riseHz_ = 0, riseK_ = 1;
    float incMetal_[6] = {}, incModal_[4] = {};
    float norm_ = 1;
    // sample playback
    double pos_ = 0, rate_ = 1;
    float sampEnv_ = 1, sampK_ = 1;
    // fade-out
    int fadePending_ = -1;
    float fadeLen_ = 0, fadeGain_ = 1, fadeStep_ = 0;
    float envMax_ = 0;
    int quietCheck_ = 0;
    float outGain_ = 1;
};

}  // namespace fx
