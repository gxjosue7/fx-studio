#include "StudioSelfTest.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <vector>

#include "DjEngine.h"
#include "DjKey.h"
#include "DspCore.h"
#include "RemixEngine.h"
#include "SoundFactory.h"
#include "StemSeparator.h"
#include "SfxFactory.h"
#include "SfxPlayer.h"

namespace fx {

namespace {
using Clock = std::chrono::steady_clock;
double msSince(Clock::time_point t) { return std::chrono::duration<double, std::milli>(Clock::now() - t).count(); }

// A minor progression with drums (i–VI–iv–V), stereo pad on the sides.
std::vector<int16_t> synthSong(float sr, float seconds) {
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2);
    const int scale[7] = {0, 2, 3, 5, 7, 8, 11};
    const int prog[4] = {0, 5, 3, 4};
    const double beat = 60.0 / 120.0;
    uint32_t rng = 11;
    double ph[4] = {};
    for (int64_t i = 0; i < n; ++i) {
        const double t = (double)i / sr;
        const int deg = prog[(int)(t / (4 * beat)) % 4];
        float s = 0.0f, side = 0.0f;
        for (int k = 0; k < 3; ++k) {
            const int d = deg + 2 * k;
            const int semis = 9 + scale[d % 7] + 12 * (d / 7) - 12;  // A
            ph[k] += 261.6256 * std::pow(2.0, semis / 12.0) / sr;
            for (int h = 1; h <= 4; ++h) s += 0.05f / (float)h * (float)std::sin(2 * kPi * ph[k] * h);
        }
        ph[3] += 55.0 * std::pow(2.0, scale[deg % 7] / 12.0) / sr;
        s += 0.2f * (float)std::sin(2 * kPi * ph[3]);
        side = 0.06f * (float)std::sin(2 * kPi * 880.0 * t);
        const double kt = std::fmod(t, beat);
        rng = rng * 1664525u + 1013904223u;
        const float noise = (float)(rng >> 8) / 8388608.0f - 1.0f;
        s += 0.4f * (float)(std::exp(-kt * 30) * std::sin(2 * kPi * (55 + 90 * std::exp(-kt * 50)) * kt)) + 0.15f * (float)std::exp(-std::fmod(t + beat / 2, beat) * 80) * noise;
        v[(size_t)i * 2] = (int16_t)std::lround(clampf(s + side, -1.0f, 1.0f) * 32000.0f);
        v[(size_t)i * 2 + 1] = (int16_t)std::lround(clampf(s - side, -1.0f, 1.0f) * 32000.0f);
    }
    return v;
}
double rms(const std::vector<float>& x) { double a = 0; for (float v : x) a += (double)v * v; return std::sqrt(a / std::max<size_t>(1, x.size())); }
}  // namespace

void runStudioSelfTest(StudioSelfTestResult& o) {
    const auto t0 = Clock::now();
    const float sr = 48000.0f;
    // ---- headphone cue isolation: master = deck A (300 Hz), cue = deck B (700 Hz) ----
    {
        DjEngine e;
        e.prepare(sr);
        auto tone = [&](float hz) {
            std::vector<int16_t> v((size_t)(sr * 4) * 2);
            for (size_t i = 0; i < v.size() / 2; ++i) v[i * 2] = v[i * 2 + 1] = (int16_t)(12000 * std::sin(2 * kPi * hz * (float)i / sr));
            return DjTrack::fromPcm(v.data(), (int64_t)v.size() / 2, sr);
        };
        DjTrack* a = tone(300.0f);
        DjTrack* b = tone(700.0f);
        e.load(0, a); a->release();
        e.load(1, b); b->release();
        e.setGlobal(DjEngine::kCrossfader, -1.0f);
        e.setParam(1, DjEngine::kPfl, 1.0f);
        e.command(0, DjEngine::kPlay);
        e.command(1, DjEngine::kPlay);
        std::vector<float> l(9600), r(9600), cl(9600), cr(9600);
        for (int pass = 0; pass < 2; ++pass) {
            std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
            std::fill(cl.begin(), cl.end(), 0.0f); std::fill(cr.begin(), cr.end(), 0.0f);
            for (int off = 0; off < 9600; off += 192) e.renderAdd(l.data() + off, r.data() + off, 192, cl.data() + off, cr.data() + off);
        }
        // Goertzel at 300 Hz in the cue
        auto g = [&](const std::vector<float>& x, float hz) {
            const double w = 2 * kPi * hz / sr, c = 2 * std::cos(w);
            double s1 = 0, s2 = 0;
            for (float v : x) { const double s0 = v + c * s1 - s2; s2 = s1; s1 = s0; }
            return std::sqrt(s1 * s1 + s2 * s2 - c * s1 * s2) * 2.0 / (double)x.size();
        };
        o.cueIsolationDb = 20.0 * std::log10((g(cl, 300.0f) + 1e-9) / (g(cl, 700.0f) + 1e-9));
    }
    // ---- key ----
    std::vector<int16_t> song = synthSong(44100.0f, 30.0f);
    {
        const auto k0 = Clock::now();
        DjKeyResult k;
        analyzeKey(song.data(), (int64_t)song.size() / 2, 44100.0f, k);
        o.keyMs = msSince(k0);
        o.keyFound = k.key;
    }
    // ---- stems (first 20 s) ----
    const int64_t sn = (int64_t)(44100 * 20);
    std::vector<int16_t> st[4];
    {
        const auto s0 = Clock::now();
        separateStems(song.data(), sn, 44100.0f, [&](int s, const int16_t* p, int n) { st[s].insert(st[s].end(), p, p + n * 2); return true; });
        const double ms = msSince(s0);
        o.stemRealtime = ms > 0 ? 20000.0 / ms : 0;
        int worst = 0;
        bool sized = true;
        for (auto& s : st) sized = sized && (int64_t)s.size() == sn * 2;
        if (sized) for (int64_t i = 0; i < sn * 2; ++i) worst = std::max(worst, std::abs(st[0][i] + st[1][i] + st[2][i] + st[3][i] - song[(size_t)i]));
        o.stemSumErrorLsb = sized ? worst : 99;
    }
    // ---- remix: 4 stems + key lock (x1.25) + 4 FX ----
    if (o.stemSumErrorLsb < 99) {
        RemixEngine re;
        re.prepare(sr);
        DjTrack* mix = DjTrack::fromPcm(song.data(), sn, 44100.0f);
        DjTrack* s[4];
        for (int k = 0; k < 4; ++k) s[k] = DjTrack::fromPcm(st[k].data(), sn, 44100.0f);
        re.load(mix, s);
        mix->release();
        for (auto* t : s) t->release();
        re.setGrid(120.0f, 0.0);
        re.setTargetBpm(150.0f);
        re.setKeyLock(true);
        const char* fx[4] = {"echo", "dj_filter", "hall_reverb", "flanger"};
        for (int k = 0; k < 4; ++k) { const int idx = findChainEffect(fx[k]); if (idx >= 0) { re.setFx(k, idx); re.setFxEnabled(k, true); } }
        re.play(true);
        std::vector<float> l(192), r(192);
        const int blocks = (int)(10.0f * sr / 192.0f);
        const auto r0 = Clock::now();
        double worst = 0;
        for (int i = 0; i < blocks; ++i) {
            std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
            const auto b0 = Clock::now();
            re.renderAdd(l.data(), r.data(), 192);
            if (i > 10) worst = std::max(worst, std::chrono::duration<double, std::micro>(Clock::now() - b0).count());
            if (!re.state().playing) { re.seek(0.0); re.play(true); }
        }
        const double ms = msSince(r0);
        o.remixRealtime = ms > 0 ? 10000.0 / ms : 0;
        o.remixWorstUs = worst;
        re.collect();
    }
    // ---- loop phase on the deck clock ----
    {
        DjEngine e;
        e.prepare(sr);
        std::vector<int16_t> v((size_t)(sr * 30) * 2, 0);
        DjTrack* t = DjTrack::fromPcm(v.data(), (int64_t)v.size() / 2, sr);
        e.load(0, t); t->release();
        e.setParam(0, DjEngine::kBpm, 124.0f);
        e.setParam(0, DjEngine::kFirstBeat, 0.25f);
        std::vector<float> lp((size_t)(4 * 60.0 / 130.0 * sr) * 2, 0.1f);
        e.loops().setLoop(0, LoopPlayer::makeLoop(lp.data(), (int)lp.size() / 2, sr, 4.0f));
        e.command(0, DjEngine::kPlay);
        std::vector<float> l(192), r(192);
        for (int i = 0; i < 300; ++i) { std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f); e.renderAdd(l.data(), r.data(), 192); }
        e.loops().play(0, LoopPlayer::kBar);
        double worst = 0;
        for (int i = 0; i < 2500; ++i) {
            std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
            e.renderAdd(l.data(), r.data(), 192);
            const auto ls = e.loops().state(0);
            if (!ls.playing || i % 50) continue;
            const double deckBeat = (e.deckState(0).position - 0.25) * 124.0 / 60.0;
            double d = std::fmod(deckBeat - ls.phase * 4.0, 4.0);
            if (d < 0) d += 4.0;
            d = std::min(d, 4.0 - d);
            worst = std::max(worst, d * 60.0 / 124.0 * 1000.0);
        }
        o.loopPhaseErrorMs = worst;
    }
    // ---- factory sounds: every genre x type renders finite and audible ----
    {
        const auto f0 = Clock::now();
        std::vector<float> out;
        for (int g = 0; g < (int)SoundGenre::Count; ++g)
            for (int ty = 0; ty < (int)SoundType::Count; ++ty) {
                SoundRecipe rr;
                rr.genre = (SoundGenre)g;
                rr.type = (SoundType)ty;
                rr.bpm = soundGenreBpm(rr.genre);
                rr.bars = 2;
                renderSound(rr, sr, out);
                ++o.soundsRendered;
                float pk = 0;
                bool fin = true;
                for (float x : out) { if (!std::isfinite(x)) fin = false; pk = std::max(pk, std::fabs(x)); }
                if (!fin || pk < 0.5f || pk > 0.9f) ++o.soundsBad;
            }
        o.soundsMs = msSince(f0);
    }
    // ---- DJ Sound FX: every sound renders; 16 voices with sends inside a callback budget ----
    {
        const auto f0 = Clock::now();
        std::vector<float> out;
        SfxPlayer sp;
        sp.prepare(sr);
        int pad = 0;
        for (const auto& c : sfxCatalog()) {
            float beats = 0;
            const int fr = renderSfx(c.id, sr, out, beats);
            ++o.sfxRendered;
            float pk = 0;
            bool fin = fr > 0;
            for (float x : out) { if (!std::isfinite(x)) fin = false; pk = std::max(pk, std::fabs(x)); }
            if (!fin || pk < 0.5f || pk > 0.9f) ++o.sfxBad;
            if (pad < SfxPlayer::kPads && fr > 0) { sp.setSample(pad, SfxPlayer::makeSample(out.data(), fr, sr, 0.0f)); sp.setPad(pad, SfxPlayer::kToggle, 0, -6, 0, 0, 0.3f, 0.3f, 0); ++pad; }
        }
        o.sfxRenderMs = msSince(f0);
        std::vector<float> l(192), r(192);
        sp.render(l.data(), r.data(), 192, false, 0, 0, 0.5);
        for (int k = 0; k < SfxPlayer::kPads; ++k) sp.trigger(k);
        double worst = 0;
        for (int i = 0; i < (int)(5.0f * sr / 192.0f); ++i) {
            std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
            const auto b0 = Clock::now();
            sp.render(l.data(), r.data(), 192, false, 0, 0, 0.5);
            if (i > 5) worst = std::max(worst, std::chrono::duration<double, std::micro>(Clock::now() - b0).count());
        }
        o.sfxWorstUs = worst;
    }
    // ---- performance effects on a deck: vinyl brake stops it, echo out leaves a tail ----
    {
        DjEngine e;
        e.prepare(sr);
        std::vector<int16_t> v((size_t)(sr * 20) * 2);
        for (size_t i = 0; i < v.size() / 2; ++i) v[i * 2] = v[i * 2 + 1] = (int16_t)(10000 * std::sin(2 * kPi * 220.0f * (float)i / sr));
        DjTrack* t = DjTrack::fromPcm(v.data(), (int64_t)v.size() / 2, sr);
        e.load(0, t); t->release();
        e.setParam(0, DjEngine::kBpm, 120.0f);
        e.setGlobal(DjEngine::kCrossfader, -1.0f);
        e.command(0, DjEngine::kPlay);
        std::vector<float> l(192), r(192);
        auto run = [&](float secs, float* peak) {
            for (int i = 0; i < (int)(secs * sr / 192.0f); ++i) {
                std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
                e.renderAdd(l.data(), r.data(), 192);
                if (peak) for (float x : l) *peak = std::max(*peak, std::fabs(x));
            }
        };
        run(1.0f, nullptr);
        e.command(0, DjEngine::kPerf, kPfVinylBrake, 1.0);
        run(1.0f, nullptr);
        o.brakeOk = !e.deckState(0).playing;
        e.command(0, DjEngine::kPlay);
        run(0.5f, nullptr);
        e.command(0, DjEngine::kPerf, kPfEchoOut, 1.0);
        run(0.5f, nullptr);
        float tail = 0.0f;
        run(0.5f, &tail);
        o.echoOutOk = !e.deckState(0).playing && tail > 0.01f;
    }
    (void)rms;
    o.elapsedMs = msSince(t0);
}

}  // namespace fx
