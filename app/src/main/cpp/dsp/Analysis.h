// Offline analysis used by the on-device Validation Lab. Never runs on the audio thread.
#pragma once

#include <string>

namespace fx {

struct CorrPeak {
    float lagMs = 0.0f;   // positive = 'sig' lags 'ref'
    float value = 0.0f;   // GCC-PHAT peak height
    float snr = 0.0f;     // peak height / RMS of the correlation over the search range
};

// Generalised cross-correlation with phase transform. Used to find every delayed copy of the
// captured reference inside the microphone recording (original playback vs FX Studio's copy).
int gccPhat(const float* ref, int nRef, const float* sig, int nSig, float sampleRate, float maxLagMs,
            float minSeparationMs, CorrPeak* out, int maxPeaks);

// RMS level (dBFS) of x inside [loHz, hiHz].
float bandRmsDb(const float* x, int n, float sampleRate, float loHz, float hiHz);

// Detects the onsets of the 2 kHz test clicks in a recording. Returns the number of onsets.
int detectClicks(const float* x, int n, float sampleRate, float* outSeconds, int maxOut);

// Measures CPU cost of every effect (and of the full chain) on the current device.
std::string benchmarkJson(float sampleRate, float seconds);

}  // namespace fx
