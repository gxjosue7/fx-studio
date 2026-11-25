// FX Studio — file helpers of the Remix Studio and Sound Packs (control thread).
#pragma once

#include <atomic>
#include <cstdint>

#include "DjTrack.h"

namespace fx {

// 16-bit PCM WAV (stereo or mono) — streamed in chunks, false on any write error (disk full).
bool writeWav16(const char* path, const int16_t* interleaved, int64_t frames, int channels, int sampleRate);
bool writeWavFloat(const char* path, const float* interleaved, int64_t frames, int channels, int sampleRate);

// Separates a decoded track into 4 stem cache files (DjTrack format, playable / mmap'd).
// paths: vocals, drums, bass, other. Partial files are removed on failure / cancel.
bool separateToFiles(DjTrack* mix, const char* const paths[4], std::atomic<float>* progress, const std::atomic<bool>* cancel);

// Offline mix of the stems with linear gains (0 = muted) into a WAV.
bool mixStemsToWav(const char* path, DjTrack* const stems[4], const float gains[4]);

}  // namespace fx
