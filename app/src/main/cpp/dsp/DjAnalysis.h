// FX Studio — DJ track analysis: tempo (BPM), beat grid and downbeat.
//
// Runs on a control thread over the decoded PCM (never on the audio thread). Pipeline:
//   1. mono, decimated to ~11–12 kHz; 3 bands (low < 150 Hz, mid, high > 3 kHz)
//   2. onset strength per ~5.8 ms frame: positive change of log energy per band
//   3. coarse tempo: autocorrelation of the onset envelope with harmonic support and a
//      log-normal prior (beats between 70 and 180 BPM are preferred)
//   4. fine tempo and phase: coherence of the onset envelope with a beat-rate phasor over the WHOLE
//      track (a 0.01 BPM error is 23 ms after 5 minutes: the grid must not drift)
//   5. downbeat: which of the 4 beat phases carries the kick (and not the backbeat)
//   6. local tempo every ~20 s: a spread above 1.5 % marks the track as "variable tempo"
//   7. confidence 0..1 from the beat coherence; below kMinConfidence no tempo is reported
#pragma once

#include <atomic>
#include <cstdint>

namespace fx {

struct DjAnalysis {
    float bpm = 0.0f;          // 0 = no reliable beat found
    double firstBeat = 0.0;    // seconds of the first downbeat (bar start) at or after 0
    float confidence = 0.0f;   // 0..1
    bool variable = false;     // tempo changes along the track (grid is an average)
    float bpmMin = 0.0f, bpmMax = 0.0f;  // local tempo range (when measurable)
    int beatsPerBar = 4;
};

constexpr int kDjAnalysisVersion = 1;
constexpr float kDjMinConfidence = 0.12f;

// stereo: interleaved int16. Returns false if cancelled or the input is too short (< 8 s).
bool analyzeBeats(const int16_t* stereo, int64_t frames, float sampleRate, DjAnalysis& out,
                  const std::atomic<bool>* cancel = nullptr);

}  // namespace fx
