// FX Studio — DJ track storage.
//
// A track is decoded ONCE (off the audio thread) into a cache file of 16-bit stereo PCM that is
// memory-mapped: the audio thread reads samples directly from the mapping, so seeking, hot cues and
// loops are sample-exact (compressed-stream seeking is not), and long tracks do not sit in the heap
// (10 min ≈ 106 MB on disk, only touched pages in RAM). Loading is progressive: the writer appends
// decoded PCM and publishes how many frames are ready; the deck can play while decoding continues.
//
// Lifetime: intrusive reference count. The decoder holds one reference while writing, a deck holds
// one while the track is loaded. The audio thread never drops the last reference: decks hand old
// tracks to the retire ring and the release happens on a control thread.
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

namespace fx {

class DjTrack {
public:
    static constexpr int kHeaderBytes = 64;

    // New cache file sized for capacityFrames (writable mapping). nullptr on failure.
    static DjTrack* create(const char* path, float sampleRate, int64_t capacityFrames);
    // Existing complete cache file (read-only mapping). nullptr if missing, invalid or incomplete.
    static DjTrack* open(const char* path);
    // In-memory track (tests, short material). frames of interleaved stereo int16.
    static DjTrack* fromPcm(const int16_t* stereo, int64_t frames, float sampleRate);

    void retain() { refs_.fetch_add(1, std::memory_order_relaxed); }
    // Control threads only. Deletes the object (and unmaps) when the last reference goes.
    void release();

    // ---- writer (one thread) ----
    // Appends interleaved stereo frames; returns frames actually written (capacity bound).
    int append(const int16_t* stereo, int frames);
    void finish();  // marks the track complete (header updated: the cache can be reused)

    // Saved cue / hot cues (seconds, -1 = empty), applied by the deck when it installs the track:
    // unlike commands they cannot be lost if the stream is not running yet.
    void setMarks(double cueSeconds, const double* hotSeconds, int count);
    double markCue() const { return markCue_.load(std::memory_order_relaxed); }
    double markHot(int i) const { return i >= 0 && i < kMarks ? markHot_[i].load(std::memory_order_relaxed) : -1.0; }
    static constexpr int kMarks = 8;

    // ---- readers (audio thread) ----
    int64_t available() const { return available_.load(std::memory_order_acquire); }
    bool complete() const { return complete_.load(std::memory_order_acquire); }
    int64_t capacity() const { return capacity_; }
    float sampleRate() const { return sampleRate_; }
    const int16_t* pcm() const { return pcm_; }

private:
    DjTrack() = default;
    ~DjTrack();
    void writeHeader();

    std::atomic<int> refs_{1};
    std::atomic<double> markCue_{0.0};
    std::atomic<double> markHot_[kMarks] = {{-1.0}, {-1.0}, {-1.0}, {-1.0}, {-1.0}, {-1.0}, {-1.0}, {-1.0}};
    std::atomic<int64_t> available_{0};
    std::atomic<bool> complete_{false};
    int64_t capacity_ = 0;
    float sampleRate_ = 44100.0f;
    int16_t* pcm_ = nullptr;
    // mapping
    void* map_ = nullptr;
    size_t mapBytes_ = 0;
    int fd_ = -1;
    void* winFile_ = nullptr;  // Windows (desktop build): file and mapping handles
    void* winMap_ = nullptr;
    bool writable_ = false;
    std::vector<int16_t> mem_;  // in-memory variant
};

}  // namespace fx
