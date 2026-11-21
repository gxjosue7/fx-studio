// FX Studio — drum effects library.
//
// "Chain effects" are every processor that can sit in a drum effect slot (per pad, per group bus,
// on the drum master): indices 0..59 are the existing 60 effects (same registry the rack uses),
// indices 60.. are the drum-specific processors declared here (compressor, limiter, transient
// shaper, clippers, gate, beat repeat, tempo-synced delay/filter sweep...). All of them are real
// DSP built on the same Effect interface, so the engine instantiates them the same way.
#pragma once

#include <atomic>
#include <string>
#include <vector>

#include "Effect.h"

namespace fx {

// Drum tempo shared by tempo-synced effects (written by DrumEngine, read on the audio thread).
void setDrumTempo(float bpm);
float drumTempo();

// Effects defined in DrumEffects.cpp (not part of the 60-effect rack).
const std::vector<EffectInfo>& drumOnlyEffects();

// Combined table: [0, effectRegistry().size()) = rack effects, then drumOnlyEffects().
int chainEffectCount();
const EffectInfo* chainEffect(int index);
int findChainEffect(const char* id);
// Effects whose envelope restarts on every hit when used on a pad (pitch drop/rise).
bool chainEffectRetriggers(int index);

struct DrumFxEntry {
    const char* id;
    const char* group;  // "impact" | "creative"
};
// Curated drum effect library shown in the Drums UI (mix of new and reused processors).
const std::vector<DrumFxEntry>& drumFxLibrary();

}  // namespace fx
