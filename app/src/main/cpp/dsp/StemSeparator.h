// FX Studio — 4-stem separation by DSP (vocals, drums, bass, other), offline on a control thread.
//
// What it is: a classic signal-processing separator, not a neural network (see docs/REMIX.md for
// the Demucs / Spleeter / Open-Unmix study and why none is bundled for the Redmi Note 13 4G):
//   STFT 2048 / hop 512 (Hann, 75 % overlap), one complex FFT per frame for both channels
//   (L + iR packing), then per bin:
//   - HPSS: harmonic = median over 17 frames in time, percussive = median over 17 bins in
//     frequency (Fitzgerald 2010); soft Wiener-style masks H²/(H² + P²)
//   - drums  = percussive part
//   - bass   = harmonic part below ~120 Hz (cosine crossover to 250 Hz)
//   - vocals = harmonic part in the voice band (150 Hz – 10 kHz) weighted by how CENTRED the bin
//              is in the stereo image (lead vocals are usually panned centre)
//   - other  = what remains: x − drums − bass − vocals, in the time domain
// The masks are real and equal for L and R, and "other" is the exact remainder, so the four stems
// always add back to the original mix (no information is lost or invented). Limitations: centred
// instruments leak into "vocals", sustained bass notes with attack into "drums", reverbs spread,
// and a mono track has no stereo cue (its whole mid band reads as "vocals").
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>

namespace fx {

enum StemId : int { kStemVocals = 0, kStemDrums, kStemBass, kStemOther, kStemCount };

// sink(stem, interleaved int16 stereo, frames): called in order, frames add up to the input length.
using StemSink = std::function<bool(int stem, const int16_t* stereo, int frames)>;

// Returns false if cancelled or a sink write failed. progress: 0..1.
bool separateStems(const int16_t* stereo, int64_t frames, float sampleRate, const StemSink& sink,
                   std::atomic<float>* progress = nullptr, const std::atomic<bool>* cancel = nullptr);

}  // namespace fx
