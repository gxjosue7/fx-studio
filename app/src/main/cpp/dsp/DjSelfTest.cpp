#include "DjSelfTest.h"
#include "FileUtf8.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "DjAnalysis.h"
#include "DjEngine.h"
#include "DjTrack.h"
#include "DrumEffects.h"
#include "DrumEngine.h"
#include "MixRecorder.h"

namespace fx {

namespace {

using Clock = std::chrono::steady_clock;

// Effects offered in the DJ Mode FX section (must match DjFx.CURATED in Kotlin).
const char* const kDjFxIds[] = {"drum_delay", "echo", "ping_pong", "dub_delay", "hall_reverb", "plate_reverb", "flanger", "phaser",
                                "filter_sweep", "auto_filter", "beat_repeat", "stutter", "glitch", "bitcrusher", "distortion",
                                "lofi", "tape_stop", "reverse_delay", "reverse_reverb", "freeze", "tremolo", "vinyl"};

struct Lcg {
    uint32_t s = 1;
    float next() { s = s * 1664525u + 1013904223u; return (float)(s >> 8) * (2.0f / 16777216.0f) - 1.0f; }
};

// House-style loop (kick every beat, clap on 2 and 4, off-beat hats, bass note per bar).
std::vector<int16_t> houseTrack(float sr, double seconds, double bpm, double first, std::vector<double>* beats) {
    const size_t n = (size_t)(sr * seconds);
    std::vector<float> x(n, 0.0f);
    Lcg rng;
    const double beat = 60.0 / bpm;
    int k = 0;
    for (double t = first; t < seconds - 0.3; t += beat, ++k) {
        if (beats) beats->push_back(t);
        const size_t i0 = (size_t)(t * sr);
        double ph = 0.0;
        for (size_t i = 0; i < (size_t)(0.18 * sr) && i0 + i < n; ++i) {  // kick
            const double tt = (double)i / sr;
            ph += 2.0 * M_PI * (50.0 + 90.0 * std::exp(-tt * 30.0)) / sr;
            x[i0 + i] += (float)(std::sin(ph) * std::exp(-tt * 18.0));
        }
        if ((k & 3) == 1 || (k & 3) == 3) {
            for (size_t i = 0; i < (size_t)(0.12 * sr) && i0 + i < n; ++i) {  // clap/snare
                const double tt = (double)i / sr;
                x[i0 + i] += (float)((0.5 * rng.next() * std::exp(-tt * 25.0)) + 0.4 * std::sin(2.0 * M_PI * 185.0 * tt) * std::exp(-tt * 35.0));
            }
        }
        const size_t h0 = (size_t)((t + beat * 0.5) * sr);  // off-beat hat
        float prev = 0.0f;
        for (size_t i = 0; i < (size_t)(0.04 * sr) && h0 + i < n; ++i) {
            const float v = rng.next();
            x[h0 + i] += 0.25f * (v - prev) * (float)std::exp(-(double)i / sr * 60.0);
            prev = v;
        }
        if ((k & 3) == 0) {
            const size_t e = std::min(n, i0 + (size_t)(beat * 3.8 * sr));
            for (size_t i = i0; i < e; ++i) x[i] += 0.2f * (float)std::sin(2.0 * M_PI * 55.0 * (double)i / sr);
        }
    }
    float pk = 1e-6f;
    for (float v : x) pk = std::max(pk, std::fabs(v));
    std::vector<int16_t> pcm(n * 2);
    for (size_t i = 0; i < n; ++i) pcm[i * 2] = pcm[i * 2 + 1] = (int16_t)std::lrint(x[i] / pk * 0.8f * 32767.0f);
    return pcm;
}

DjTrack* clicks(float sr, double seconds, double bpm, double first, float hz) {
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2, 0);
    for (double t = first; t < seconds; t += 60.0 / bpm) {
        const int64_t i0 = (int64_t)std::llround(t * sr);
        for (int64_t i = 0; i < (int64_t)(0.005 * sr) && i0 + i < n; ++i)
            v[(size_t)(i0 + i) * 2] = v[(size_t)(i0 + i) * 2 + 1] = (int16_t)(20000.0 * std::sin(2.0 * M_PI * hz * (double)i / sr));
    }
    return DjTrack::fromPcm(v.data(), n, sr);
}

DjTrack* tone(float sr, double seconds, double hz, float amp, bool noise) {
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2);
    Lcg rng;
    for (int64_t i = 0; i < n; ++i) {
        float s = amp * (float)std::sin(2.0 * M_PI * hz * (double)i / sr);
        if (noise) s += 0.15f * rng.next();
        v[(size_t)i * 2] = v[(size_t)i * 2 + 1] = (int16_t)std::lrint(std::max(-1.0f, std::min(1.0f, s)) * 32767.0f);
    }
    return DjTrack::fromPcm(v.data(), n, sr);
}

void put(DjEngine& e, int deck, DjTrack* t) { e.load(deck, t); if (t) t->release(); }

double rms(const std::vector<float>& x, size_t a, size_t b) {
    double s = 0.0;
    for (size_t i = a; i < b && i < x.size(); ++i) s += (double)x[i] * x[i];
    return std::sqrt(s / (double)std::max<size_t>(1, b - a));
}

void renderInto(DjEngine& e, std::vector<float>& l, std::vector<float>& r, size_t frames) {
    l.assign(frames, 0.0f);
    r.assign(frames, 0.0f);
    for (size_t off = 0; off < frames; off += 192) {
        const int n = (int)std::min<size_t>(192, frames - off);
        e.renderAdd(l.data() + off, r.data() + off, n);
    }
}

void renderFor(DjEngine& e, double seconds, float sr) {
    std::vector<float> l(192), r(192);
    for (size_t off = 0; off < (size_t)(seconds * sr); off += 192) {
        std::fill(l.begin(), l.end(), 0.0f);
        std::fill(r.begin(), r.end(), 0.0f);
        e.renderAdd(l.data(), r.data(), 192);
    }
}

}  // namespace

void runDjSelfTest(const char* tmpDir, DjSelfTestResult& out) {
    out = DjSelfTestResult();
    const auto t0 = Clock::now();
    const float sr = 48000.0f;

    // ---- 1. beat analysis ----
    {
        std::vector<double> beats;
        const auto pcm = houseTrack(44100.0f, 40.0, 124.0, 0.5, &beats);
        DjAnalysis a;
        if (analyzeBeats(pcm.data(), (int64_t)pcm.size() / 2, 44100.0f, a) && a.bpm > 0.0f) {
            out.bpmFound = a.bpm;
            out.bpmError = std::fabs(a.bpm - 124.0);
            out.confidence = a.confidence;
            const double p = 60.0 / a.bpm;
            double worst = 0.0;
            for (double b : beats) worst = std::max(worst, std::fabs(b - (a.firstBeat + std::round((b - a.firstBeat) / p) * p)));
            out.gridErrorMs = worst * 1000.0;
        }
    }
    // ---- 2. position accuracy at +3 % ----
    {
        DjEngine e;
        e.prepare(sr);
        put(e, 0, tone(sr, 30.0, 440.0, 0.3f, false));
        e.setParam(0, DjEngine::kPitch, 0.03f);
        renderFor(e, 0.01, sr);
        e.command(0, DjEngine::kSeek, 0, 1.0);
        e.command(0, DjEngine::kPlay);
        renderFor(e, 0.004, sr);
        const double p0 = e.deckState(0).position;
        renderFor(e, 10.0, sr);
        const double p1 = e.deckState(0).position;
        const double frames = std::ceil(10.0 * sr / 192.0) * 192.0;  // renderFor rounds up to whole blocks
        out.positionErrorMs = std::fabs((p1 - p0) - frames / sr * 1.03) * 1000.0;
    }
    // ---- 3. sync lock ----
    {
        DjEngine e;
        e.prepare(sr);
        put(e, 0, clicks(sr, 60.0, 128.0, 0.10, 1000.0f));
        put(e, 1, clicks(sr, 60.0, 120.0, 0.37, 3000.0f));
        e.setParam(0, DjEngine::kBpm, 128.0f); e.setParam(0, DjEngine::kFirstBeat, 0.10f);
        e.setParam(1, DjEngine::kBpm, 120.0f); e.setParam(1, DjEngine::kFirstBeat, 0.37f);
        e.setGlobal(DjEngine::kSyncMaster, 0.0f);
        renderFor(e, 0.01, sr);
        e.command(0, DjEngine::kSeek, 0, 10.0); e.command(1, DjEngine::kSeek, 0, 17.7);
        e.command(0, DjEngine::kPlay); e.command(1, DjEngine::kPlay);
        renderFor(e, 0.2, sr);
        e.setParam(1, DjEngine::kSync, 1.0f);
        renderFor(e, 1.0, sr);
        double worst = 0.0;
        for (int i = 0; i < 100; ++i) {
            renderFor(e, 0.2, sr);
            const auto st = e.deckState(1);
            worst = std::max(worst, std::fabs((double)st.phaseError) * 60.0 / 128.0);
            if (!st.synced) worst = 1.0;
        }
        out.syncErrorMs = worst * 1000.0;
    }
    // ---- 4. EQ kill and crossfader ----
    {
        DjEngine e;
        e.prepare(sr);
        put(e, 0, tone(sr, 20.0, 60.0, 0.5f, false));
        e.setGlobal(DjEngine::kCrossfader, -1.0f);
        e.prepare(sr);
        renderFor(e, 0.01, sr);
        e.command(0, DjEngine::kPlay);
        std::vector<float> l, r;
        renderInto(e, l, r, (size_t)sr);
        const double flat = rms(l, (size_t)(0.5 * sr), (size_t)sr);
        e.setParam(0, DjEngine::kEqLow, -1.0f);
        renderInto(e, l, r, (size_t)sr);
        const double kill = rms(l, (size_t)(0.5 * sr), (size_t)sr);
        out.eqKillDb = 20.0 * std::log10(std::max(kill, 1e-9) / std::max(flat, 1e-9));
        e.setParam(0, DjEngine::kEqLow, 0.0f);
        e.setGlobal(DjEngine::kCrossfader, 0.0f);
        renderInto(e, l, r, (size_t)sr);
        const double centre = rms(l, (size_t)(0.5 * sr), (size_t)sr);
        out.xfCenterDb = 20.0 * std::log10(std::max(centre, 1e-9) / std::max(flat, 1e-9));
    }
    // ---- 5. every DJ effect on a deck and on the master ----
    {
        std::string failed;
        for (const char* id : kDjFxIds) {
            const int idx = findChainEffect(id);
            if (idx < 0) { ++out.fxTested; ++out.fxFailed; failed += std::string(id) + " "; continue; }
            for (int target : {0, DjEngine::kTargetMaster}) {
                DjEngine e;
                e.prepare(sr);
                put(e, 0, tone(sr, 6.0, 220.0, 0.4f, true));
                e.setParam(0, DjEngine::kBpm, 124.0f);
                e.setFx(target, 0, idx);
                e.setFxMix(target, 0, 1.0f);
                e.setFxEnabled(target, 0, true);
                renderFor(e, 0.01, sr);
                e.command(0, DjEngine::kPlay);
                std::vector<float> l, r;
                renderInto(e, l, r, (size_t)(1.5 * sr));
                bool ok = true;
                float pk = 0.0f;
                for (size_t i = 0; i < l.size(); ++i) {
                    if (!std::isfinite(l[i]) || !std::isfinite(r[i])) { ok = false; break; }
                    pk = std::max(pk, std::max(std::fabs(l[i]), std::fabs(r[i])));
                }
                if (pk > 8.0f || pk < 1e-4f) ok = false;  // unstable, or no sound at all
                ++out.fxTested;
                if (!ok) { ++out.fxFailed; failed += std::string(id) + (target == 0 ? "(A) " : "(M) "); }
            }
        }
        std::snprintf(out.fxFailedIds, sizeof(out.fxFailedIds), "%s", failed.c_str());
    }
    // ---- 6. sampler quantize ----
    {
        DrumEngine d;
        d.prepare(sr);
        d.setPadSound(0, 0);
        d.setPadParam(0, DrumEngine::kMode, (float)DrumEngine::kOneShot);
        d.setGlobal(DrumEngine::kPadQuantize, 3.0f);  // 1/4 = one beat
        const double bpf = 120.0 / 60.0 / sr;
        double beat = 10.3;  // 0.3 beat after a beat: the hit must wait 0.35 s for beat 11
        std::vector<float> l(192), r(192);
        d.trigger(0, 1.0f);
        double onset = -1.0;
        for (int b = 0; b < 400 && onset < 0.0; ++b) {
            std::fill(l.begin(), l.end(), 0.0f);
            std::fill(r.begin(), r.end(), 0.0f);
            d.setExternalClock(true, beat, bpf);
            d.renderAdd(l.data(), r.data(), 192);
            for (int i = 0; i < 192; ++i) if (std::fabs(l[i]) > 1e-3f) { onset = (double)(b * 192 + i) / sr; break; }
            beat += bpf * 192.0;
        }
        out.samplerQuantizeErrorMs = onset < 0.0 ? 999.0 : std::fabs(onset - 0.35) * 1000.0;
    }
    // ---- 7. recorder round trip ----
    {
        MixRecorder rec;
        const std::string path = std::string(tmpDir ? tmpDir : "/tmp") + "/fx_selftest.wav";
        if (rec.start(path.c_str(), (int)sr) == 0) {
            std::vector<float> l(192), r(192);
            const int blocks = (int)(3.0 * sr / 192.0);
            for (int b = 0; b < blocks; ++b) {
                for (int i = 0; i < 192; ++i) l[(size_t)i] = r[(size_t)i] = 0.3f * (float)std::sin(2.0 * M_PI * 440.0 * (double)(b * 192 + i) / sr);
                rec.push(l.data(), r.data(), 192);
            }
            out.recExpected = (double)blocks * 192.0;
            out.recFrames = (double)rec.stop();
            out.recDropped = rec.dropped();
            if (FILE* f = fileOpen(path.c_str(), "rb")) {
                unsigned char h[44] = {0};
                if (std::fread(h, 1, 44, f) == 44) {
                    const uint32_t data = (uint32_t)h[40] | ((uint32_t)h[41] << 8) | ((uint32_t)h[42] << 16) | ((uint32_t)h[43] << 24);
                    const uint32_t rate = (uint32_t)h[24] | ((uint32_t)h[25] << 8) | ((uint32_t)h[26] << 16) | ((uint32_t)h[27] << 24);
                    out.recHeaderOk = std::memcmp(h, "RIFF", 4) == 0 && std::memcmp(h + 8, "WAVE", 4) == 0 && rate == (uint32_t)sr &&
                                      data == (uint32_t)(out.recFrames * 4.0);
                }
                std::fclose(f);
            }
            fileRemove(path.c_str());
        }
    }
    // ---- 8. CPU margin: full DJ load ----
    {
        DjEngine e;
        e.prepare(sr);
        put(e, 0, tone(sr, 30.0, 220.0, 0.4f, true));
        put(e, 1, tone(sr, 30.0, 330.0, 0.4f, true));
        const char* deckFx[2][2] = {{"echo", "flanger"}, {"hall_reverb", "phaser"}};
        for (int d = 0; d < 2; ++d) {
            e.setParam(d, DjEngine::kBpm, 124.0f);
            e.setParam(d, DjEngine::kEqMid, 0.3f);
            e.setParam(d, DjEngine::kFilter, 0.3f);
            for (int s = 0; s < 2; ++s) {
                e.setFx(d, s, findChainEffect(deckFx[d][s]));
                e.setFxMix(d, s, 0.5f);
                e.setFxEnabled(d, s, true);
            }
        }
        e.setFx(DjEngine::kTargetMaster, 0, findChainEffect("drum_delay"));
        e.setFxEnabled(DjEngine::kTargetMaster, 0, true);
        e.setFx(DjEngine::kTargetMaster, 1, findChainEffect("bitcrusher"));
        e.setFxMix(DjEngine::kTargetMaster, 1, 0.3f);
        e.setFxEnabled(DjEngine::kTargetMaster, 1, true);
        DrumEngine drums;
        drums.prepare(sr);
        for (int p = 0; p < 4; ++p) drums.setPadSound(p, p * 3);
        for (int s = 0; s < 16; ++s) { drums.setStep(0, s, s % 4 == 0 ? 120 : 0); drums.setStep(2, s, 90); }
        drums.setGlobal(DrumEngine::kPlaying, 1.0f);
        drums.setGlobal(DrumEngine::kSyncDeck, 1.0f);
        renderFor(e, 0.01, sr);
        e.command(0, DjEngine::kPlay);
        e.command(1, DjEngine::kPlay);
        std::vector<float> l(192), r(192);
        const int blocks = (int)(10.0 * sr / 192.0);
        const auto c0 = Clock::now();
        for (int b = 0; b < blocks; ++b) {
            std::fill(l.begin(), l.end(), 0.0f);
            std::fill(r.begin(), r.end(), 0.0f);
            e.renderAdd(l.data(), r.data(), 192);
            double cb = 0.0, cbpf = 0.0;
            const bool cv = e.beatClock(cb, cbpf);
            drums.setExternalClock(cv, cb, cbpf);
            drums.renderAdd(l.data(), r.data(), 192);
        }
        const double secs = std::chrono::duration<double>(Clock::now() - c0).count();
        out.cpuRealtime = secs > 0.0 ? 10.0 / secs : 0.0;
    }
    // ---- 9. key lock: pitch kept at +8 %, worst callback with both decks key-locked ----
    {
        DjEngine e;
        e.prepare(sr);
        put(e, 0, tone(sr, 30.0, 440.0, 0.4f, false));
        put(e, 1, tone(44100.0f, 30.0, 440.0, 0.4f, false));
        for (int d = 0; d < 2; ++d) { e.setParam(d, DjEngine::kPitch, 0.08f); e.setParam(d, DjEngine::kKeyLock, 1.0f); }
        e.setGlobal(DjEngine::kCrossfader, -1.0f);
        e.setParam(1, DjEngine::kXfAssign, 2.0f);
        e.prepare(sr);
        renderFor(e, 0.01, sr);
        e.command(0, DjEngine::kPlay);
        e.command(1, DjEngine::kPlay);
        renderFor(e, 0.2, sr);
        std::vector<float> l(192), r(192), all;
        double worst = 0.0;
        for (int b = 0; b < (int)(4.0 * sr / 192.0); ++b) {
            std::fill(l.begin(), l.end(), 0.0f);
            std::fill(r.begin(), r.end(), 0.0f);
            const auto c0 = Clock::now();
            e.renderAdd(l.data(), r.data(), 192);
            worst = std::max(worst, std::chrono::duration<double, std::micro>(Clock::now() - c0).count());
            all.insert(all.end(), l.begin(), l.end());
        }
        int z = 0;
        for (size_t i = 1; i < all.size(); ++i) if ((all[i - 1] < 0) != (all[i] < 0)) ++z;
        const double hz = z * 0.5 * sr / (double)all.size();
        out.keyLockPitchErrorPct = std::fabs(hz - 440.0) / 440.0 * 100.0;
        out.keyLockWorstUs = worst;
    }
    out.elapsedMs = std::chrono::duration<double, std::milli>(Clock::now() - t0).count();
}

}  // namespace fx
