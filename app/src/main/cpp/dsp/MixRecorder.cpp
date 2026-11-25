#include "MixRecorder.h"
#include "FileUtf8.h"

#ifdef _WIN32
#include <io.h>
#else
#include <unistd.h>
#endif

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstring>

namespace fx {

namespace {
void le16(uint8_t* p, uint32_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); }
void le32(uint8_t* p, uint32_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); p[2] = (uint8_t)(v >> 16); p[3] = (uint8_t)(v >> 24); }
}  // namespace

MixRecorder::~MixRecorder() {
    if (run_.load()) stop();
}

int MixRecorder::start(const char* path, int sampleRate, double ringSeconds) {
    if (run_.load()) return -EBUSY;
    if (!path || !*path || sampleRate < 8000 || sampleRate > 192000) return -EINVAL;
    errno = 0;
    FILE* f = fileOpen(path, "wb");
    if (!f) return -(errno ? errno : EIO);
    std::setvbuf(f, nullptr, _IOFBF, 1 << 16);
    f_ = f;
    path_ = path;
    sr_ = sampleRate;
    cap_ = std::max<size_t>(4096, (size_t)(sampleRate * std::max(0.1, ringSeconds)));
    ring_.assign(cap_ * 2, 0.0f);
    out_.assign(8192 * 2, 0);
    w_.store(0);
    r_.store(0);
    written_.store(0);
    dropped_.store(0);
    error_.store(0);
    limit_.store(false);
    paused_.store(false);
    if (!writeHeader(0)) {
        const int e = errno ? errno : EIO;
        std::fclose(f_);
        f_ = nullptr;
        fileRemove(path_.c_str());
        return -e;
    }
    run_.store(true, std::memory_order_release);
    state_.store(kRecording, std::memory_order_release);
    writer_ = std::thread([this] { writerLoop(); });
    armed_.store(true, std::memory_order_release);
    return 0;
}

void MixRecorder::pause(bool on) {
    if (!run_.load()) return;
    paused_.store(on, std::memory_order_relaxed);
    const int s = state();
    if (s == kRecording || s == kPaused) state_.store(on ? kPaused : kRecording, std::memory_order_release);
}

void MixRecorder::push(const float* l, const float* r, int n) {
    if (n <= 0 || !armed_.load(std::memory_order_acquire) || paused_.load(std::memory_order_relaxed)) return;
    const uint64_t w = w_.load(std::memory_order_relaxed);
    const uint64_t rd = r_.load(std::memory_order_acquire);
    if (cap_ - (size_t)(w - rd) < (size_t)n) {  // writer behind: drop, never block the audio
        dropped_.fetch_add((uint32_t)n, std::memory_order_relaxed);
        return;
    }
    size_t k = (size_t)(w % cap_);
    for (int i = 0; i < n; ++i) {
        ring_[k * 2] = l[i];
        ring_[k * 2 + 1] = r[i];
        if (++k == cap_) k = 0;
    }
    w_.store(w + (uint64_t)n, std::memory_order_release);
}

size_t MixRecorder::drain(bool all) {
    size_t total = 0;
    for (;;) {
        const uint64_t w = w_.load(std::memory_order_acquire);
        const uint64_t rd = r_.load(std::memory_order_relaxed);
        const size_t avail = (size_t)(w - rd);
        if (avail == 0) break;
        size_t n = std::min(avail, out_.size() / 2);
        const int64_t room = (kMaxDataBytes - written_.load() * 4) / 4;
        if (room <= 0) { limit_.store(true); armed_.store(false); break; }
        n = std::min<size_t>(n, (size_t)room);
        size_t k = (size_t)(rd % cap_);
        for (size_t i = 0; i < n; ++i) {
            for (int c = 0; c < 2; ++c) {
                // TPDF dither (±1 LSB triangular): no truncation distortion on quiet fades
                seed_ = seed_ * 1664525u + 1013904223u;
                const float a = (float)(seed_ >> 8) * (1.0f / 16777216.0f);
                seed_ = seed_ * 1664525u + 1013904223u;
                const float b = (float)(seed_ >> 8) * (1.0f / 16777216.0f);
                float v = ring_[k * 2 + c];
                v = std::isfinite(v) ? v * 32767.0f + (a - b) : 0.0f;
                out_[i * 2 + c] = (int16_t)std::lrint(std::max(-32768.0f, std::min(32767.0f, v)));
            }
            if (++k == cap_) k = 0;
        }
        errno = 0;
        size_t wr = std::fwrite(out_.data(), 4, n, f_);
        if (failAfter_ >= 0 && (written_.load() + (int64_t)wr) * 4 > failAfter_) {  // host tests: storage full
            wr = (size_t)std::max<int64_t>(0, failAfter_ / 4 - written_.load());
            errno = ENOSPC;
        }
        written_.fetch_add((int64_t)wr);
        r_.store(rd + (uint64_t)n, std::memory_order_release);
        total += wr;
        if (wr != n) {
            error_.store(errno ? errno : EIO);
            armed_.store(false);
            state_.store(kError, std::memory_order_release);
            break;
        }
        if (!all) break;
    }
    return total;
}

bool MixRecorder::writeHeader(int64_t dataBytes) {
    uint8_t h[44];
    const uint32_t data = (uint32_t)std::min<int64_t>(dataBytes, kMaxDataBytes);
    std::memcpy(h, "RIFF", 4);
    le32(h + 4, 36u + data);
    std::memcpy(h + 8, "WAVEfmt ", 8);
    le32(h + 16, 16);
    le16(h + 20, 1);      // PCM
    le16(h + 22, 2);      // stereo
    le32(h + 24, (uint32_t)sr_);
    le32(h + 28, (uint32_t)sr_ * 4u);
    le16(h + 32, 4);
    le16(h + 34, 16);
    std::memcpy(h + 36, "data", 4);
    le32(h + 40, data);
    const long end = std::ftell(f_);
    if (std::fseek(f_, 0, SEEK_SET) != 0) return false;
    const bool ok = std::fwrite(h, 1, 44, f_) == 44;
    std::fseek(f_, std::max(44L, end), SEEK_SET);
    return ok && std::fflush(f_) == 0;
}

void MixRecorder::writerLoop() {
    auto lastHeader = std::chrono::steady_clock::now();
    while (run_.load(std::memory_order_acquire)) {
        if (error_.load() == 0 && !limit_.load()) {
            for (int i = 0; i < 8 && drain(false) > 0; ++i) {}
            const auto now = std::chrono::steady_clock::now();
            if (now - lastHeader > std::chrono::seconds(1) && error_.load() == 0) {
                lastHeader = now;
                errno = 0;
                if (!writeHeader(written_.load() * 4)) {  // also flushes: storage errors surface here
                    error_.store(errno ? errno : EIO);
                    armed_.store(false);
                    state_.store(kError, std::memory_order_release);
                }
            }
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(15));
    }
    if (error_.load() == 0 && !limit_.load()) drain(true);
    finishFile();
}

void MixRecorder::finishFile() {
    if (!f_) return;
    writeHeader(written_.load() * 4);
    std::fflush(f_);
#ifdef _WIN32
    _commit(_fileno(f_));
#else
    ::fsync(fileno(f_));
#endif
    std::fclose(f_);
    f_ = nullptr;
}

int64_t MixRecorder::stop() {
    if (!run_.load()) return written_.load();
    armed_.store(false, std::memory_order_release);
    // a callback that saw armed=true may still be copying: give it one period before the final drain
    std::this_thread::sleep_for(std::chrono::milliseconds(25));
    run_.store(false, std::memory_order_release);
    if (writer_.joinable()) writer_.join();
    if (state() != kError) state_.store(kIdle, std::memory_order_release);
    paused_.store(false);
    return written_.load();
}

void MixRecorder::cancel() {
    const std::string p = path_;
    stop();
    if (!p.empty()) fileRemove(p.c_str());
    state_.store(kIdle, std::memory_order_release);
}

}  // namespace fx
