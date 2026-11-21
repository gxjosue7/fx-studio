// Lock-free single-producer / single-consumer ring buffer for interleaved stereo float frames.
// Producer: capture thread (AudioRecord via JNI) or Oboe input callback.
// Consumer: Oboe output callback.
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

namespace fx {

class SpscRing {
public:
    void allocate(int frames) {
        int n = 1;
        while (n < frames) n <<= 1;
        buf_.assign((size_t)n * 2, 0.0f);
        mask_ = (uint64_t)n - 1;
        cap_ = n;
        w_.store(0);
        r_.store(0);
    }
    int capacity() const { return cap_; }
    int available() const { return (int)(w_.load(std::memory_order_acquire) - r_.load(std::memory_order_acquire)); }
    uint64_t framesWritten() const { return w_.load(std::memory_order_acquire); }
    uint64_t framesRead() const { return r_.load(std::memory_order_acquire); }

    // Producer. Returns frames written (drops the excess when full).
    int write(const float* interleaved, int frames) {
        const uint64_t w = w_.load(std::memory_order_relaxed);
        const uint64_t r = r_.load(std::memory_order_acquire);
        const int space = cap_ - (int)(w - r);
        const int n = frames < space ? frames : space;
        for (int i = 0; i < n; ++i) {
            const uint64_t idx = ((w + (uint64_t)i) & mask_) * 2;
            buf_[idx] = interleaved[2 * i];
            buf_[idx + 1] = interleaved[2 * i + 1];
        }
        w_.store(w + (uint64_t)n, std::memory_order_release);
        return n;
    }
    // Consumer. Returns frames read.
    int read(float* l, float* r, int frames) {
        const uint64_t rd = r_.load(std::memory_order_relaxed);
        const uint64_t w = w_.load(std::memory_order_acquire);
        const int avail = (int)(w - rd);
        const int n = frames < avail ? frames : avail;
        for (int i = 0; i < n; ++i) {
            const uint64_t idx = ((rd + (uint64_t)i) & mask_) * 2;
            l[i] = buf_[idx];
            r[i] = buf_[idx + 1];
        }
        r_.store(rd + (uint64_t)n, std::memory_order_release);
        return n;
    }
    // Consumer: discard frames (latency/drift control).
    void skip(int frames) {
        const uint64_t rd = r_.load(std::memory_order_relaxed);
        const uint64_t w = w_.load(std::memory_order_acquire);
        const uint64_t n = (uint64_t)frames < (w - rd) ? (uint64_t)frames : (w - rd);
        r_.store(rd + n, std::memory_order_release);
    }

private:
    std::vector<float> buf_;
    uint64_t mask_ = 0;
    int cap_ = 0;
    std::atomic<uint64_t> w_{0}, r_{0};
};

}  // namespace fx
