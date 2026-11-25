#include "StudioIo.h"
#include "FileUtf8.h"

#include <unistd.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <vector>

#include "StemSeparator.h"

namespace fx {

namespace {
void put32(unsigned char* p, uint32_t v) { p[0] = v & 255; p[1] = (v >> 8) & 255; p[2] = (v >> 16) & 255; p[3] = (v >> 24) & 255; }
void put16(unsigned char* p, uint16_t v) { p[0] = v & 255; p[1] = (v >> 8) & 255; }
bool header(FILE* f, int64_t frames, int ch, int sr) {
    unsigned char h[44];
    const uint32_t data = (uint32_t)std::min<int64_t>(frames * ch * 2, 0xFFFFFFF0LL);
    std::memcpy(h, "RIFF", 4); put32(h + 4, 36 + data); std::memcpy(h + 8, "WAVEfmt ", 8);
    put32(h + 16, 16); put16(h + 20, 1); put16(h + 22, (uint16_t)ch); put32(h + 24, (uint32_t)sr);
    put32(h + 28, (uint32_t)(sr * ch * 2)); put16(h + 32, (uint16_t)(ch * 2)); put16(h + 34, 16);
    std::memcpy(h + 36, "data", 4); put32(h + 40, data);
    return std::fwrite(h, 1, 44, f) == 44;
}
}  // namespace

bool writeWav16(const char* path, const int16_t* x, int64_t frames, int ch, int sr) {
    FILE* f = fileOpen(path, "wb");
    if (!f) return false;
    bool ok = header(f, frames, ch, sr);
    const int64_t total = frames * ch;
    for (int64_t off = 0; ok && off < total; off += 65536) {
        const size_t n = (size_t)std::min<int64_t>(65536, total - off);
        ok = std::fwrite(x + off, sizeof(int16_t), n, f) == n;  // little-endian targets (ARM, x86)
    }
    ok = (std::fclose(f) == 0) && ok;
    if (!ok) fileRemove(path);
    return ok;
}

bool writeWavFloat(const char* path, const float* x, int64_t frames, int ch, int sr) {
    FILE* f = fileOpen(path, "wb");
    if (!f) return false;
    bool ok = header(f, frames, ch, sr);
    std::vector<int16_t> buf(65536);
    const int64_t total = frames * ch;
    for (int64_t off = 0; ok && off < total; off += 65536) {
        const size_t n = (size_t)std::min<int64_t>(65536, total - off);
        for (size_t i = 0; i < n; ++i) buf[i] = (int16_t)std::lround(std::max(-1.0f, std::min(1.0f, x[off + (int64_t)i])) * 32767.0f);
        ok = std::fwrite(buf.data(), sizeof(int16_t), n, f) == n;
    }
    ok = (std::fclose(f) == 0) && ok;
    if (!ok) fileRemove(path);
    return ok;
}

bool separateToFiles(DjTrack* mix, const char* const paths[4], std::atomic<float>* progress, const std::atomic<bool>* cancel) {
    if (!mix || !mix->complete()) return false;
    const int64_t frames = mix->available();
    DjTrack* out[4] = {};
    bool ok = true;
    for (int k = 0; k < 4 && ok; ++k) ok = (out[k] = DjTrack::create(paths[k], mix->sampleRate(), frames)) != nullptr;
    if (ok) {
        ok = separateStems(mix->pcm(), frames, mix->sampleRate(), [&](int st, const int16_t* p, int n) {
            return out[st]->append(p, n) == n;
        }, progress, cancel);
    }
    for (int k = 0; k < 4; ++k) {
        if (!out[k]) continue;
        if (ok) out[k]->finish();
        out[k]->release();
    }
    if (!ok) for (int k = 0; k < 4; ++k) fileRemove(paths[k]);
    return ok;
}

bool mixStemsToWav(const char* path, DjTrack* const stems[4], const float gains[4]) {
    int64_t frames = INT64_MAX;
    for (int k = 0; k < 4; ++k) { if (!stems[k]) return false; frames = std::min(frames, stems[k]->available()); }
    FILE* f = fileOpen(path, "wb");
    if (!f) return false;
    bool ok = header(f, frames, 2, (int)stems[0]->sampleRate());
    std::vector<int16_t> buf(65536);
    for (int64_t off = 0; ok && off < frames; off += 32768) {
        const int64_t n = std::min<int64_t>(32768, frames - off);
        for (int64_t i = 0; i < n * 2; ++i) {
            float v = 0.0f;
            for (int k = 0; k < 4; ++k) v += gains[k] * stems[k]->pcm()[off * 2 + i];
            buf[(size_t)i] = (int16_t)std::lround(std::max(-32768.0f, std::min(32767.0f, v)));
        }
        ok = std::fwrite(buf.data(), sizeof(int16_t), (size_t)(n * 2), f) == (size_t)(n * 2);
    }
    ok = (std::fclose(f) == 0) && ok;
    if (!ok) fileRemove(path);
    return ok;
}

}  // namespace fx
