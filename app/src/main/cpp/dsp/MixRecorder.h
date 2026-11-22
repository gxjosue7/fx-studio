// FX Studio — recorder of the final DJ output (WAV, 16-bit stereo).
//
// The audio thread only copies the finished output into a lock-free single-producer ring (no
// allocation, lock or syscall); a writer thread converts to 16-bit with TPDF dither and writes the
// file. The WAV header is refreshed about once a second, so a crash or a killed process still leaves
// a playable file up to the last second. If the writer falls behind (storage stall), frames are
// dropped and counted instead of blocking the audio. A failed write (storage full) stops the
// recording with an error code and the file keeps everything written before.
#pragma once

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <string>
#include <thread>
#include <vector>

namespace fx {

class MixRecorder {
public:
    enum State : int { kIdle = 0, kRecording = 1, kPaused = 2, kError = 3 };
    static constexpr int64_t kMaxDataBytes = 0xFFFFFFFFLL - 64;  // WAV 32-bit size limit (~6 h at 48 kHz)

    MixRecorder() = default;
    ~MixRecorder();
    MixRecorder(const MixRecorder&) = delete;
    MixRecorder& operator=(const MixRecorder&) = delete;

    // ---- control thread ----
    // 0 = recording; negative errno on failure (file cannot be created, already recording).
    int start(const char* path, int sampleRate, double ringSeconds = 4.0);
    void pause(bool on);
    // Finishes the file (drains the ring, final header). Returns the frames written.
    int64_t stop();
    // Stops and deletes the file.
    void cancel();

    // ---- audio thread ----
    void push(const float* l, const float* r, int n);

    // ---- status (any thread) ----
    int state() const { return state_.load(std::memory_order_acquire); }
    int64_t frames() const { return written_.load(std::memory_order_relaxed); }
    uint32_t dropped() const { return dropped_.load(std::memory_order_relaxed); }
    int error() const { return error_.load(std::memory_order_relaxed); }  // errno of the failure, 0 = none
    bool limitReached() const { return limit_.load(std::memory_order_relaxed); }
    int sampleRate() const { return sr_; }
    // Host tests: writes fail with ENOSPC once the data reaches this many bytes (-1 = never).
    void setFailAfterBytesForTest(int64_t bytes) { failAfter_ = bytes; }

private:
    void writerLoop();
    bool writeHeader(int64_t dataBytes);
    size_t drain(bool all);
    void finishFile();

    std::vector<float> ring_;  // interleaved stereo frames
    size_t cap_ = 0;           // frames
    std::atomic<uint64_t> w_{0}, r_{0};
    std::atomic<int> state_{kIdle};
    std::atomic<bool> armed_{false}, paused_{false}, run_{false};
    std::atomic<int64_t> written_{0};
    std::atomic<uint32_t> dropped_{0};
    std::atomic<int> error_{0};
    std::atomic<bool> limit_{false};
    std::thread writer_;
    FILE* f_ = nullptr;
    std::string path_;
    int sr_ = 48000;
    std::vector<int16_t> out_;
    uint32_t seed_ = 0x12345678u;
    int64_t failAfter_ = -1;
};

}  // namespace fx
