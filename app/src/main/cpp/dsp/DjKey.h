// FX Studio — musical key detection for the DJ library (control thread, never the audio thread).
//
//   1. mono, low-passed and decimated by 4 (~11–12 kHz)
//   2. frames of 8192 samples (≈ 0.7 s, 1.4 Hz bins), Hann window, at most ~360 frames spread over
//      the track (cost bounded for long tracks)
//   3. spectral PEAKS only (local maxima above the frame's noise floor, parabolic frequency
//      refinement) between C2 and C7 are folded into a 12-bin pitch-class profile (chroma) with a
//      ±½-semitone triangular weight — broadband drums and noise add little, tonal partials a lot;
//      each frame is normalised so loud passages do not dominate
//   4. the chroma is correlated (Pearson) with the 24 rotated Krumhansl–Kessler major/minor
//      profiles; best = key, confidence from the margin over the runner-up
// Key index: 0..11 = C..B major, 12..23 = C..B minor. Camelot: see camelotOf().
#pragma once

#include <atomic>
#include <cstdint>

namespace fx {

struct DjKeyResult {
    int key = -1;             // -1 = no reliable key
    float confidence = 0.0f;  // 0..1
    float correlation = 0.0f; // best Pearson correlation
    float chroma[12] = {};    // normalised pitch-class profile (C..B)
};

constexpr int kDjKeyVersion = 1;
constexpr float kDjKeyMinConfidence = 0.05f;

bool analyzeKey(const int16_t* stereo, int64_t frames, float sampleRate, DjKeyResult& out, const std::atomic<bool>* cancel = nullptr);

// Camelot wheel: number 1..12, minor = 'A', major = 'B' (C major = 8B, A minor = 8A).
inline int camelotNumber(int key) {
    if (key < 0) return 0;
    const int pc = key % 12;
    const int major = key < 12 ? pc : (pc + 3) % 12;  // a minor key shares the number of its relative major
    return ((7 * major) % 12 + 7) % 12 + 1;
}
inline bool camelotMinor(int key) { return key >= 12; }

}  // namespace fx
