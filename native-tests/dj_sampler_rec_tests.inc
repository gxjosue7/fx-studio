// FX Studio — host tests: mix recorder, sampler on the DJ beat clock, DJ self-test. Included by dsp_tests.cpp.
#include <cerrno>
#include <cstdio>
#include <fstream>
#include <thread>

#include "../app/src/main/cpp/dsp/DjSelfTest.h"
#include "../app/src/main/cpp/dsp/MixRecorder.h"

namespace djrtest {
static float peakOf(const std::vector<float>& x) { float m = 0.0f; for (float v : x) m = std::max(m, std::fabs(v)); return m; }

struct Wav { bool ok = false; uint32_t rate = 0, data = 0, riff = 0; uint16_t ch = 0, bits = 0; std::vector<int16_t> pcm; };

static Wav readWav(const std::string& path) {
    Wav w;
    std::ifstream f(path, std::ios::binary);
    if (!f) return w;
    std::vector<unsigned char> b((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
    if (b.size() < 44) return w;
    auto u32 = [&](size_t o) { return (uint32_t)b[o] | ((uint32_t)b[o + 1] << 8) | ((uint32_t)b[o + 2] << 16) | ((uint32_t)b[o + 3] << 24); };
    auto u16 = [&](size_t o) { return (uint16_t)(b[o] | (b[o + 1] << 8)); };
    w.ok = std::memcmp(b.data(), "RIFF", 4) == 0 && std::memcmp(b.data() + 8, "WAVEfmt ", 8) == 0 && std::memcmp(b.data() + 36, "data", 4) == 0;
    w.riff = u32(4); w.ch = u16(22); w.rate = u32(24); w.bits = u16(34); w.data = u32(40);
    const size_t n = std::min<size_t>((b.size() - 44) / 2, w.data / 2);
    w.pcm.resize(n);
    std::memcpy(w.pcm.data(), b.data() + 44, n * 2);
    return w;
}

static void pushSine(MixRecorder& r, int frames, float sr, int64_t& phase, float amp = 0.5f) {
    std::vector<float> l(192), rr(192);
    for (int off = 0; off < frames; off += 192) {
        const int n = std::min(192, frames - off);
        for (int i = 0; i < n; ++i) l[(size_t)i] = rr[(size_t)i] = amp * (float)std::sin(2.0 * M_PI * 1000.0 * (double)(phase + i) / sr);
        r.push(l.data(), rr.data(), n);
        phase += n;
    }
}

static void testRecorder() {
    const float sr = 48000.0f;
    const std::string path = "/tmp/fx_rec_test.wav";
    {  // round trip, pause, sample accuracy
        MixRecorder r;
        CHECK(r.start(path.c_str(), (int)sr) == 0 && r.state() == MixRecorder::kRecording, "recorder started");
        CHECK(r.start(path.c_str(), (int)sr) == -EBUSY, "second start refused while recording");
        int64_t ph = 0;
        pushSine(r, 48000, sr, ph);
        std::this_thread::sleep_for(std::chrono::milliseconds(60));
        r.pause(true);
        CHECK(r.state() == MixRecorder::kPaused, "paused");
        int64_t ignored = 0;
        pushSine(r, 24000, sr, ignored);  // not recorded
        r.pause(false);
        pushSine(r, 48000, sr, ph);
        const int64_t frames = r.stop();
        CHECK(frames == 96000 && r.dropped() == 0 && r.state() == MixRecorder::kIdle, "frames %lld dropped %u", (long long)frames, r.dropped());
        const Wav w = readWav(path);
        CHECK(w.ok && w.ch == 2 && w.bits == 16 && w.rate == 48000 && w.data == 96000u * 4 && w.riff == 36u + w.data, "WAV header (data %u)", w.data);
        int worst = 0;
        for (size_t i = 0; i < w.pcm.size() / 2; ++i) {
            const int ref = (int)std::lrint(0.5 * std::sin(2.0 * M_PI * 1000.0 * (double)i / sr) * 32767.0);
            worst = std::max(worst, std::abs(w.pcm[i * 2] - ref));
        }
        CHECK(worst <= 2, "samples equal the mix (worst %d LSB, dither only)", worst);
    }
    {  // cancel deletes the file
        MixRecorder r;
        r.start(path.c_str(), (int)sr);
        int64_t ph = 0;
        pushSine(r, 9600, sr, ph);
        r.cancel();
        CHECK(std::fopen(path.c_str(), "rb") == nullptr && r.state() == MixRecorder::kIdle, "cancel removes the file");
    }
    {  // writer behind: frames are dropped and counted, push never blocks
        MixRecorder r;
        r.start(path.c_str(), (int)sr, 0.1);  // 4800-frame ring
        int64_t ph = 0;
        const auto t0 = std::chrono::steady_clock::now();
        pushSine(r, 480000, sr, ph);  // 10 s pushed in one go
        const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
        const int64_t frames = r.stop();
        CHECK(r.dropped() > 0 && frames + (int64_t)r.dropped() == 480000, "overflow counted (written %lld dropped %u)", (long long)frames, r.dropped());
        CHECK(ms < 200.0, "push never blocks (%.1f ms for 10 s of audio)", ms);
        CHECK(readWav(path).data == (uint32_t)frames * 4, "file consistent after drops");
    }
    {  // storage full: error reported, file valid up to the failure
        MixRecorder r;
        r.setFailAfterBytesForTest(100000);
        r.start(path.c_str(), (int)sr);
        int64_t ph = 0;
        pushSine(r, 96000, sr, ph);
        for (int i = 0; i < 100 && r.state() != MixRecorder::kError; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(10));
        CHECK(r.state() == MixRecorder::kError && r.error() == ENOSPC, "storage full reported (state %d errno %d)", r.state(), r.error());
        pushSine(r, 4800, sr, ph);  // ignored after the error
        const int64_t frames = r.stop();
        const Wav w = readWav(path);
        CHECK(frames == 25000 && w.ok && w.data == 100000u, "file kept up to the failure (%lld frames, data %u)", (long long)frames, w.data);
    }
    {  // header refreshed while recording (a killed app keeps a playable file)
        MixRecorder r;
        r.start(path.c_str(), (int)sr);
        int64_t ph = 0;
        pushSine(r, 48000, sr, ph);
        std::this_thread::sleep_for(std::chrono::milliseconds(1300));
        const Wav mid = readWav(path);
        CHECK(mid.ok && mid.data >= 48000u * 4 - 4096 * 4, "header updated during recording (data %u)", mid.data);
        r.stop();
    }
    {  // audio thread pushing while the control thread pauses/resumes
        MixRecorder r;
        r.start(path.c_str(), (int)sr);
        std::atomic<bool> go{true};
        std::thread audio([&] { int64_t ph = 0; while (go) { pushSine(r, 192, sr, ph); std::this_thread::sleep_for(std::chrono::microseconds(500)); } });
        for (int i = 0; i < 40; ++i) { r.pause(i & 1); std::this_thread::sleep_for(std::chrono::milliseconds(5)); }
        go = false;
        audio.join();
        const int64_t frames = r.stop();
        CHECK(frames > 0 && readWav(path).data == (uint32_t)frames * 4, "concurrent pause/resume consistent (%lld frames)", (long long)frames);
    }
    std::remove(path.c_str());
}

static void testSamplerOnDeckClock() {
    const float sr = 48000.0f;
    const double bpm = 126.0, bpf = bpm / 60.0 / sr;
    {  // drum machine follows the deck: steps on the deck's 16ths, step 0 on the bar line
        DrumEngine d;
        d.prepare(sr);
        d.setPadSound(0, 0);
        d.setStep(0, 0, 120);
        d.setStep(0, 8, 120);
        d.setGlobal(DrumEngine::kBpm, 90.0f);  // own tempo ignored while synced
        d.setGlobal(DrumEngine::kSyncDeck, 1.0f);
        d.setGlobal(DrumEngine::kPlaying, 1.0f);
        double beat = 6.9;
        std::vector<float> out;
        std::vector<float> l(192), r(192);
        for (int b = 0; b < (int)(3.2 * sr / 192); ++b) {
            std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
            d.setExternalClock(true, beat, bpf);
            d.renderAdd(l.data(), r.data(), 192);
            out.insert(out.end(), l.begin(), l.end());
            beat += bpf * 192;
        }
        const auto t = djtest::onsets(out, sr);
        const double want[3] = {(8.0 - 6.9) / bpf / sr, (10.0 - 6.9) / bpf / sr, (12.0 - 6.9) / bpf / sr};  // bar 2, beat 3, bar 3
        CHECK(t.size() >= 3, "deck-synced steps fired (%zu)", t.size());
        for (int i = 0; i < 3 && i < (int)t.size(); ++i)
            CHECK(std::fabs(t[(size_t)i] - want[i]) < 0.002, "step %d at %.4f s (deck grid %.4f s)", i, t[(size_t)i], want[i]);
    }
    {  // pad quantize: a hit 0.3 beat late on a 1/4 grid waits for the next beat; a slightly late hit plays at once
        for (int c = 0; c < 2; ++c) {
            DrumEngine d;
            d.prepare(sr);
            d.setPadSound(0, 0);
            d.setGlobal(DrumEngine::kPadQuantize, 3.0f);
            double beat = c == 0 ? 20.3 : 20.0 + 0.02 / 60.0 * bpm;  // 0.3 beat late / 20 ms late
            d.trigger(0, 1.0f);
            std::vector<float> out, l(192), r(192);
            for (int b = 0; b < 200; ++b) {
                std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
                d.setExternalClock(true, beat, bpf);
                d.renderAdd(l.data(), r.data(), 192);
                out.insert(out.end(), l.begin(), l.end());
                beat += bpf * 192;
            }
            std::vector<double> t;  // first sample over the threshold, then onsets after silence
            for (size_t i = 0; i < out.size(); ++i) if (std::fabs(out[i]) > 0.05f) { t.push_back((double)i / sr); break; }
            if (!t.empty()) for (double x : djtest::onsets(out, sr, (size_t)(t[0] * sr) + (size_t)(0.5 * sr))) t.push_back(x);
            const double want = c == 0 ? 0.7 / bpf / sr : 0.0;
            CHECK(!t.empty() && std::fabs(t[0] - want) < 0.002, "quantized pad %s: onset %.4f s (want %.4f)", c == 0 ? "waits" : "plays now",
                  t.empty() ? -1.0 : t[0], want);
            CHECK(t.size() == 1, "exactly one hit (%zu)", t.size());
        }
        // without a deck playing (no clock) the pad is immediate even with quantize on
        DrumEngine d;
        d.prepare(sr);
        d.setPadSound(0, 0);
        d.setGlobal(DrumEngine::kPadQuantize, 3.0f);
        d.trigger(0, 1.0f);
        std::vector<float> l(192, 0.0f), r(192, 0.0f);
        d.setExternalClock(false, 0.0, 0.0);
        d.renderAdd(l.data(), r.data(), 192);
        CHECK(peakOf(l) > 1e-3f, "no clock: immediate hit");
    }
    {  // no involuntary hits: the clock alone never triggers anything
        DrumEngine d;
        d.prepare(sr);
        for (int p = 0; p < 16; ++p) d.setPadSound(p, p);
        d.setGlobal(DrumEngine::kPadQuantize, 3.0f);
        d.setGlobal(DrumEngine::kSyncDeck, 1.0f);
        double beat = 0.0;
        float pk = 0.0f;
        std::vector<float> l(192), r(192);
        for (int b = 0; b < (int)(10 * sr / 192); ++b) {
            std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
            d.setExternalClock(true, beat, bpf);
            d.renderAdd(l.data(), r.data(), 192);
            pk = std::max(pk, peakOf(l));
            beat += bpf * 192;
        }
        CHECK(pk == 0.0f, "deck clock + quantize + sync, no input: silence (peak %.5f)", pk);
    }
}

static void testSelfTest() {
    DjSelfTestResult r;
    runDjSelfTest("/tmp", r);
    std::printf("    self-test: bpm %.3f (err %.3f, grid %.1f ms), pos %.2f ms, sync %.2f ms, EQ kill %.1f dB, xf %.2f dB, fx %d/%d failed [%s],\n"
                "               sampler %.2f ms, rec %.0f/%.0f dropped %.0f header %d, CPU %.1fx real time, %.0f ms\n",
                r.bpmFound, r.bpmError, r.gridErrorMs, r.positionErrorMs, r.syncErrorMs, r.eqKillDb, r.xfCenterDb, r.fxFailed, r.fxTested, r.fxFailedIds,
                r.samplerQuantizeErrorMs, r.recFrames, r.recExpected, r.recDropped, r.recHeaderOk, r.cpuRealtime, r.elapsedMs);
    CHECK(r.bpmError < 0.05 && r.gridErrorMs < 10.0, "self-test analysis");
    CHECK(r.positionErrorMs < 2.0, "self-test position %.2f ms", r.positionErrorMs);
    CHECK(r.syncErrorMs < 5.0, "self-test sync %.2f ms", r.syncErrorMs);
    CHECK(r.eqKillDb < -40.0 && std::fabs(r.xfCenterDb + 3.01) < 0.3, "self-test EQ %.1f dB / xfader %.2f dB", r.eqKillDb, r.xfCenterDb);
    CHECK(r.fxTested >= 40 && r.fxFailed == 0, "self-test effects %d/%d failed: %s", r.fxFailed, r.fxTested, r.fxFailedIds);
    CHECK(r.samplerQuantizeErrorMs < 2.0, "self-test sampler %.2f ms", r.samplerQuantizeErrorMs);
    CHECK(r.recFrames == r.recExpected && r.recDropped == 0 && r.recHeaderOk, "self-test recorder");
    CHECK(r.cpuRealtime > 5.0, "self-test CPU %.1fx", r.cpuRealtime);
    CHECK(r.keyLockPitchErrorPct < 0.5 && r.keyLockWorstUs < 600.0, "self-test key lock: pitch %.2f%%, worst callback %.0f us", r.keyLockPitchErrorPct, r.keyLockWorstUs);
    std::printf("    self-test key lock: pitch error %.2f%%, worst callback (2 decks) %.0f us\n", r.keyLockPitchErrorPct, r.keyLockWorstUs);
}

}  // namespace djrtest
