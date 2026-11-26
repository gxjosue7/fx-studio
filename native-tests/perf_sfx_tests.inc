// FX Studio — host tests: DJ performance effects and the Sound FX sampler (included by dsp_tests.cpp).
#include "../app/src/main/cpp/dsp/SfxFactory.h"
#include "../app/src/main/cpp/dsp/SfxPlayer.h"

namespace perftest {
using D = DjEngine;

static DjEngine* gridDeck(float sr = 48000.0f, float bpm = 120.0f) {
    auto* e = new DjEngine();
    djtest::fresh(*e, sr);
    e->setGlobal(D::kCrossfader, -1.0f);
    djtest::loadAndCollect(*e, 0, djtest::sineTrack(sr, 120.0f, 330.0f, 0.4f));
    e->setParam(0, D::kBpm, bpm);
    e->setParam(0, D::kFirstBeat, 0.0f);
    e->command(0, D::kPlay);
    djtest::render(*e, (int)(2.0f * sr));
    return e;
}

static void testBrakesAndSpins() {
    const float sr = 48000.0f;
    {   // vinyl brake: ~1 beat to stop, the track advances about half a beat meanwhile, then the deck is paused
        std::unique_ptr<DjEngine> e(gridDeck());
        const double p0 = e->deckState(0).position;
        e->command(0, D::kPerf, kPfVinylBrake, 1.0);
        djtest::render(*e, 96);
        CHECK(e->deckState(0).motion == kPfVinylBrake, "brake running");
        Stereo s = djtest::render(*e, (int)(0.6 * sr));
        const double adv = e->deckState(0).position - p0;
        CHECK(!e->deckState(0).playing && e->deckState(0).motion < 0, "deck stopped after the brake");
        CHECK(std::fabs(adv - 0.25) < 0.03, "brake covers ~1/2 beat of track (%.3f s)", adv);
        const double f1 = djtest::freqOf(s.l, 0, (size_t)(0.1 * sr), sr), f2 = djtest::freqOf(s.l, (size_t)(0.25 * sr), (size_t)(0.35 * sr), sr);
        CHECK(f1 > 250 && f2 < f1 * 0.75, "pitch falls as it slows (%.0f → %.0f Hz)", f1, f2);
        float tailPk = 0;
        for (size_t i = (size_t)(0.58 * sr); i < s.size(); ++i) tailPk = std::max(tailPk, std::fabs(s.l[i]));
        CHECK(tailPk < 1e-3f, "silent once stopped (%.5f)", tailPk);
    }
    {   // backspin: plays backwards fast, then lands where the track would have been (slip)
        std::unique_ptr<DjEngine> e(gridDeck());
        const double p0 = e->deckState(0).position;
        e->command(0, D::kPerf, kPfBackspin, 1.0);
        djtest::render(*e, 192);
        const double mid = e->deckState(0).position;
        djtest::render(*e, (int)(0.2 * sr));
        CHECK(e->deckState(0).position < mid, "moving backwards");
        djtest::render(*e, (int)(0.6 * sr));
        const double expect = p0 + (192 + 0.8 * sr) / sr;
        CHECK(e->deckState(0).playing && e->deckState(0).motion < 0, "playing again after the backspin");
        CHECK(std::fabs(e->deckState(0).position - expect) < 0.01, "back on time (slip): %.4f vs %.4f", e->deckState(0).position, expect);
    }
    {   // brake hold: stays stopped while held, back on time after release
        std::unique_ptr<DjEngine> e(gridDeck());
        const double p0 = e->deckState(0).position;
        e->command(0, D::kPerf, kPfBrakeHold, 1.0);
        djtest::render(*e, (int)(0.5 * sr));
        const double held = e->deckState(0).position;
        djtest::render(*e, (int)(0.5 * sr));
        CHECK(std::fabs(e->deckState(0).position - held) < 1e-4 && e->deckState(0).playing, "held at a standstill");
        e->command(0, D::kPerf, kPfBrakeHold, 0.0);
        djtest::render(*e, (int)(0.3 * sr));
        const double expect = p0 + 1.3;
        CHECK(std::fabs(e->deckState(0).position - expect) < 0.01, "released: lands where the track would be (%.4f vs %.4f)", e->deckState(0).position, expect);
    }
    {   // rewind lands on a bar line and keeps playing
        std::unique_ptr<DjEngine> e(gridDeck());
        djtest::render(*e, (int)(3.3 * sr));
        e->command(0, D::kPerf, kPfRewind, 1.0);
        djtest::render(*e, (int)(1.0 * sr));
        const double pos = e->deckState(0).position;
        const double beat = pos * 2.0;  // 120 BPM
        CHECK(e->deckState(0).playing && e->deckState(0).motion < 0, "rewind done, playing");
        CHECK(std::fmod(beat, 4.0) < 0.3, "landed on a bar (beat %.2f)", beat);
    }
    {   // pitch drop: slower while held, on time after release
        std::unique_ptr<DjEngine> e(gridDeck());
        const double p0 = e->deckState(0).position;
        e->command(0, D::kPerf, kPfPitchDrop, 1.0);
        djtest::render(*e, (int)(0.6 * sr));
        Stereo s = djtest::render(*e, (int)(0.4 * sr));
        CHECK(std::fabs(djtest::freqOf(s.l, 0, s.size(), sr) - 165.0) < 10.0, "half speed: an octave down");
        e->command(0, D::kPerf, kPfPitchDrop, 0.0);
        djtest::render(*e, 4800);
        CHECK(std::fabs(e->deckState(0).position - (p0 + 1.1)) < 0.01, "back on time after the release");
    }
    {   // start / stop from pause: motor start, then normal speed
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPause);
        djtest::render(*e, 4800);
        e->command(0, D::kPerf, kPfStartStop, 1.0);
        djtest::render(*e, (int)(0.6 * sr));
        CHECK(e->deckState(0).playing && e->deckState(0).motion < 0, "started");
        Stereo s = djtest::render(*e, 9600);
        CHECK(std::fabs(djtest::freqOf(s.l, 0, s.size(), sr) - 330.0) < 8.0, "full speed after the start");
    }
    {   // every motion effect: finite, bounded, ends (or holds) without NaN; release events are never dropped
        for (int id = kPfVinylBrake; id <= kPfScratch; ++id) {
            std::unique_ptr<DjEngine> e(gridDeck());
            e->command(0, D::kPerf, id, 1.0);
            Stereo s = djtest::render(*e, (int)(2.5 * sr));
            e->command(0, D::kPerf, id, 0.0);
            Stereo s2 = djtest::render(*e, (int)(2.5 * sr));
            CHECK(drumtest::finite(s) && drumtest::finite(s2) && drumtest::peakOf(s) < 4.0f && drumtest::peakOf(s2) < 4.0f, "motion %d finite", id);
            CHECK(e->deckState(0).motion < 0, "motion %d finished after release", id);
        }
    }
}

static void testCancelStoppingEffects() {
    const float sr = 48000.0f;
    // every effect that ends by stopping the deck: a second press while it runs brings the music back at full speed
    const int ids[] = {kPfVinylBrake, kPfSlowBrake, kPfTurntableStop, kPfBrakeEcho, kPfSpinback, kPfSpinbackEcho, kPfReverseSpin, kPfStartStop};
    for (int id : ids) {
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, id, 1.0);
        djtest::render(*e, (int)(0.25 * sr));
        CHECK(e->deckState(0).motion == id, "effect %d running before the cancel", id);
        e->command(0, D::kPerf, id, 1.0);  // second press
        djtest::render(*e, (int)(0.5 * sr));
        const double p1 = e->deckState(0).position;
        Stereo s = djtest::render(*e, (int)(2.0 * sr));
        CHECK(e->deckState(0).playing && e->deckState(0).motion < 0, "effect %d: still playing after the cancel", id);
        CHECK(std::fabs((e->deckState(0).position - p1) - 2.0) < 0.02, "effect %d: back at normal speed (%.3f s of track in 2 s)", id, e->deckState(0).position - p1);
        CHECK(djtest::tone(s.l, (size_t)(0.5 * sr), (size_t)(0.5 * sr) + 4800, 330.0f, sr) > 0.2, "effect %d: music audible again (%.3f)", id, djtest::tone(s.l, (size_t)(0.5 * sr), (size_t)(0.5 * sr) + 4800, 330.0f, sr));
        Stereo s2 = djtest::render(*e, (int)(3.0 * sr));
        CHECK(e->deckState(0).playing && drumtest::finite(s2), "effect %d: keeps playing (no late stop)", id);
    }
    {   // without the second press the same brake still ends stopped (the effect itself is unchanged)
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, kPfVinylBrake, 1.0);
        djtest::render(*e, (int)(2.0 * sr));
        CHECK(!e->deckState(0).playing, "brake without a second press still stops");
    }
    // after the deck has STOPPED, the same pad brings the music back (it used to do nothing)
    const int stoppers[] = {kPfVinylBrake, kPfQuickBrake, kPfSlowBrake, kPfBrakeEcho, kPfTurntableStop, kPfSpinback, kPfSpinbackEcho, kPfReverseSpin,
                            kPfEchoOut, kPfDelayOut, kPfSpiralEcho, kPfReverbOut};
    for (int id : stoppers) {
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, id, 1.0);
        djtest::render(*e, (int)(6.0 * sr));
        CHECK(!e->deckState(0).playing, "effect %d: deck stopped by itself", id);
        const double pStop = e->deckState(0).position;
        e->command(0, D::kPerf, id, 1.0);  // press the pad again
        Stereo s = djtest::render(*e, (int)(1.0 * sr));
        CHECK(e->deckState(0).playing, "effect %d: second press after the stop starts the deck again", id);
        CHECK(e->deckState(0).position > pStop + 0.5, "effect %d: the track advances again", id);
        Stereo s2 = djtest::render(*e, (int)(1.0 * sr));
        CHECK(djtest::tone(s2.l, 4800, 9600, 330.0f, sr) > 0.2, "effect %d: music audible at full level (%.3f)", id, djtest::tone(s2.l, 4800, 9600, 330.0f, sr));
        CHECK(e->deckState(0).playing && e->deckState(0).motion < 0, "effect %d: plays on normally", id);
    }
    {   // a manual PLAY clears the memory: a later press of the pad does not restart a deck the user paused
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, kPfVinylBrake, 1.0);
        djtest::render(*e, (int)(2.0 * sr));
        e->command(0, D::kPlay);
        djtest::render(*e, 4800);
        e->command(0, D::kPause);
        djtest::render(*e, 4800);
        e->command(0, D::kPerf, kPfVinylBrake, 1.0);
        djtest::render(*e, (int)(0.5 * sr));
        CHECK(!e->deckState(0).playing, "a deck paused by the user is not restarted by an old brake press");
    }
    // OUT effects: cancel inside the capture window = deck keeps playing
    const int outs[] = {kPfEchoOut, kPfDelayOut, kPfSpiralEcho, kPfReverbOut};
    for (int id : outs) {
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, id, 1.0);
        djtest::render(*e, 960);  // 20 ms into a ~125 ms window
        e->command(0, D::kPerf, id, 1.0);
        Stereo s = djtest::render(*e, (int)(3.0 * sr));
        CHECK(e->deckState(0).playing, "OUT %d cancelled: deck still playing", id);
        CHECK(djtest::tone(s.l, (size_t)(1.0 * sr), (size_t)(1.0 * sr) + 4800, 330.0f, sr) > 0.2, "OUT %d cancelled: music at full level (%.3f)", id, djtest::tone(s.l, (size_t)(1.0 * sr), (size_t)(1.0 * sr) + 4800, 330.0f, sr));
    }
}

static double rmsDbOf(const std::vector<float>& x, size_t a, size_t b) {
    double e = 0; for (size_t i = a; i < b && i < x.size(); ++i) e += (double)x[i] * x[i];
    return 10.0 * std::log10(e / std::max<size_t>(1, b - a) + 1e-12);
}
static void testPerfLevels() {
    // The generated PERF sounds must be audible next to a mastered track (the reference deck plays at about -11 dB RMS):
    // before, the noise riser added ~1 dB at its peak, the vinyl noise sat 37 dB under the music and the tails died under it.
    const float sr = 48000.0f;
    double dry = 0;
    {   std::unique_ptr<DjEngine> e(gridDeck()); Stereo s = djtest::render(*e, (int)(1.0 * sr)); dry = rmsDbOf(s.l, 0, s.l.size()); }
    for (int id : {kPfEchoOut, kPfDelayOut, kPfSpiralEcho, kPfReverbOut}) {
        std::unique_ptr<DjEngine> e(gridDeck()); e->command(0, D::kPerf, id, 1.0);
        Stereo s = djtest::render(*e, (int)(3.0 * sr));
        const double first = rmsDbOf(s.l, (size_t)(0.2 * sr), (size_t)(0.5 * sr));
        CHECK(first > dry - 4.0, "out %d: the first repeats / tail are near the dry level (%.1f dB vs %.1f dB)", id, first, dry);
        CHECK(first < dry + 3.0, "out %d: and do not overshoot it (%.1f dB)", id, first);
        CHECK(drumtest::finite(s) && drumtest::peakOf(s) < 4.0f, "out %d: finite and bounded", id);
    }
    {   std::unique_ptr<DjEngine> e(gridDeck()); e->command(0, D::kPerf, kPfNoiseSweep, 1.0);
        Stereo s = djtest::render(*e, (int)(2.5 * sr));
        const double end = rmsDbOf(s.l, (size_t)(1.5 * sr), (size_t)(2.0 * sr));
        CHECK(end > dry + 3.0, "noise sweep: the riser clearly adds to the music at its peak (%.1f dB vs %.1f dB)", end, dry);
        CHECK(drumtest::finite(s) && drumtest::peakOf(s) < 4.0f, "noise sweep: finite and bounded (peak %.2f)", drumtest::peakOf(s));
    }
    {   std::unique_ptr<DjEngine> e(gridDeck()); e->command(0, D::kPause); djtest::render(*e, 4800); e->command(0, D::kPerf, kPfVinylNoise, 1.0);
        Stereo s = djtest::render(*e, (int)(2.0 * sr));
        const double v = rmsDbOf(s.l, (size_t)(0.5 * sr), s.l.size());
        float pk = 0; for (float x : s.l) pk = std::max(pk, std::fabs(x));
        CHECK(v > -42.0 && v < -20.0, "vinyl noise: audible but a texture, not a wall (%.1f dB)", v);
        CHECK(pk < 0.9f, "vinyl noise: crackles stay under the ceiling (%.2f)", pk);
    }
}

static void testOutTailsAndPost() {
    const float sr = 48000.0f;
    {   // echo out: the deck stops after 1/4 beat, the echo keeps ringing, then dies away
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, kPfEchoOut, 1.0);
        Stereo s = djtest::render(*e, (int)(6.0 * sr));
        CHECK(!e->deckState(0).playing, "deck paused by ECHO OUT");
        const double early = rmsDb(s.l.data() + (size_t)(0.5 * sr), (size_t)(0.5 * sr));
        const double late = rmsDb(s.l.data() + (size_t)(5.0 * sr), (size_t)(0.5 * sr));
        CHECK(early > -40.0, "echoes audible after the stop (%.1f dB)", early);
        CHECK(late < early - 25.0, "and they fade away (%.1f dB)", late);
        djtest::render(*e, (int)(6.0 * sr));
        CHECK(!e->deckState(0).tail, "tail switches itself off");
        e->command(0, D::kPlay);
        djtest::render(*e, 4800);
        Stereo s3 = djtest::render(*e, 4800);
        CHECK(djtest::tone(s3.l, 0, 4800, 330.0f, sr) > 0.3, "next PLAY sounds normal");
    }
    {   // gate 1/16 locked to the grid: open on the first half of each 1/16 beat, closed on the second
        std::unique_ptr<DjEngine> e(gridDeck());
        e->command(0, D::kPerf, kPfGate16, 1.0);
        djtest::render(*e, 4800);
        const double pos0 = e->deckState(0).position;
        Stereo s = djtest::render(*e, 48000);
        double on = 0, off = 0;
        for (size_t i = 0; i < s.size(); ++i) {
            const double beat = (pos0 + (double)i / sr) * 2.0;
            const double ph = beat / 0.25 - std::floor(beat / 0.25);
            if (ph > 0.1 && ph < 0.4) on += s.l[i] * s.l[i]; else if (ph > 0.6 && ph < 0.9) off += s.l[i] * s.l[i];
        }
        CHECK(on > 100.0 * off, "gate follows the grid (on/off energy %.0f)", on / (off + 1e-12));
        e->command(0, D::kPerf, kPfGate16, 0.0);
        djtest::render(*e, 4800);
        CHECK(e->deckState(0).perfPost == 0, "gate off");
    }
    {   // sweep down: highs fall over 4 beats; noise sweep adds noise and ends by itself
        std::unique_ptr<DjEngine> e(gridDeck());
        djtest::loadAndCollect(*e, 0, djtest::sineTrack(sr, 60.0f, 5000.0f, 0.4f));
        e->setParam(0, D::kBpm, 120.0f);
        e->command(0, D::kPlay);
        djtest::render(*e, 9600);
        e->command(0, D::kPerf, kPfSweepDown, 1.0);
        djtest::render(*e, (int)(2.0 * sr));
        Stereo s = djtest::render(*e, 9600);
        CHECK(djtest::tone(s.l, 0, 9600, 5000.0f, sr) < 0.02, "5 kHz removed after the sweep down");
        e->command(0, D::kPerf, kPfSweepDown, 0.0);
        djtest::render(*e, 9600);
        Stereo s2 = djtest::render(*e, 9600);
        CHECK(djtest::tone(s2.l, 0, 9600, 5000.0f, sr) > 0.3, "back to full range after release");
        e->command(0, D::kPerf, kPfNoiseSweep, 1.0);
        djtest::render(*e, (int)(2.5 * sr));
        CHECK(e->deckState(0).perfPost == 0, "noise sweep ends after 4 beats");
    }
}

static void testSfxCatalog() {
    const auto& c = sfxCatalog();
    std::set<std::string> ids, cats;
    bool ok = true, levels = true, loud = true;
    double worstMs = 0, worstRms = 0;
    for (const auto& s : c) {
        ids.insert(s.id);
        cats.insert(s.category);
        std::vector<float> out;
        float beats = -1;
        const auto t0 = std::chrono::steady_clock::now();
        const int frames = renderSfx(s.id, 48000.0f, out, beats);
        worstMs = std::max(worstMs, std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count());
        if (frames <= 0) { ok = false; std::printf("  %s: no audio\n", s.id); continue; }
        float pk = 0;
        for (float x : out) { if (!std::isfinite(x)) ok = false; pk = std::max(pk, std::fabs(x)); }
        if (!(pk > 0.85f && pk < 0.9f)) { levels = false; std::printf("  %s: peak %.3f\n", s.id, pk); }
        {   // loudness (active RMS): the transient sounds used to sit 10-15 dB under the sirens; now none is under -17.5 dB
            const int w = 2400; double mx = 0; std::vector<double> e;
            for (size_t s0 = 0; s0 + w <= (size_t)frames; s0 += w) { double acc = 0; for (size_t k = s0; k < s0 + w; ++k) acc += 0.5 * ((double)out[k * 2] * out[k * 2] + (double)out[k * 2 + 1] * out[k * 2 + 1]); e.push_back(acc / w); mx = std::max(mx, e.back()); }
            double sum = 0; int cnt = 0; for (double x : e) if (x > mx * 1e-3) { sum += x; ++cnt; }
            const double db = cnt ? 10.0 * std::log10(sum / cnt + 1e-12) : -120.0;
            worstRms = std::min(worstRms, db);
            if (db < -17.5) { loud = false; std::printf("  %s: active rms %.1f dB\n", s.id, db); }
        }
        if (s.beats > 0 && std::abs(frames - (int)(s.beats * 60.0f / 128.0f * 48000.0f)) > 2) { ok = false; std::printf("  %s: %d frames\n", s.id, frames); }
        if (beats != s.beats) ok = false;
    }
    std::printf("  %zu sounds in %zu categories, slowest render %.0f ms\n", c.size(), cats.size(), worstMs);
    CHECK(c.size() >= 60 && ids.size() == c.size(), "60+ sounds with unique ids");
    CHECK(cats.size() == 7, "7 categories");
    CHECK(ok, "every sound renders finite audio of the declared length");
    CHECK(levels, "every sound at -1 dBFS");
    CHECK(loud, "every sound is loud enough next to a track (active RMS >= -17.5 dB, quietest %.1f dB)", worstRms);
    std::vector<float> a, b;
    float bt;
    renderSfx("whip_crack", 48000.0f, a, bt);
    renderSfx("whip_crack", 48000.0f, b, bt);
    CHECK(a == b, "deterministic");
    CHECK(renderSfx("nope", 48000.0f, a, bt) == 0, "unknown id = nothing");
}

static int64_t gT = 0;
static int64_t tclock() { return gT; }

static Stereo run(SfxPlayer& p, int frames, bool clock = false, double* beat = nullptr, double bpf = 0.0) {
    Stereo s((size_t)frames);
    for (int off = 0; off < frames; off += 192) {
        const int n = std::min(192, frames - off);
        p.render(s.l.data() + off, s.r.data() + off, n, clock, beat ? *beat : 0.0, bpf, 0.5);
        if (beat) *beat += n * bpf;
    }
    return s;
}

static void testSfxPlayer() {
    const float sr = 48000.0f;
    SfxPlayer p;
    p.prepare(sr);
    p.setClockForTest(&tclock);
    std::vector<float> tone((size_t)(0.5f * sr) * 2);
    for (size_t i = 0; i < tone.size() / 2; ++i) tone[i * 2] = tone[i * 2 + 1] = 0.5f * std::sin(kTwoPi * 440.0f * (float)i / sr);
    for (int k = 0; k < 16; ++k) p.setSample(k, SfxPlayer::makeSample(tone.data(), (int)tone.size() / 2, sr, 0.0f));
    run(p, 256);
    // one shot: plays once, ends
    p.trigger(0);
    Stereo a = run(p, (int)(0.7 * sr));
    CHECK(djtest::tone(a.l, 0, (size_t)(0.4 * sr), 440.0f, sr) > 0.4 && drumtest::peakOf(a, (size_t)(0.55 * sr)) < 1e-6f, "one shot plays then stops");
    // retrigger never piles up voices
    for (int k = 0; k < 20; ++k) { p.trigger(0); run(p, 480); }
    CHECK(p.activeVoices() <= 2, "a pad retriggers itself (%d voices)", p.activeVoices());
    run(p, (int)sr);
    // hold: stops on release
    p.setPad(1, SfxPlayer::kHold, 0, 0, 0, 0, 0, 0, 0);
    p.trigger(1);
    run(p, 4800);
    p.release(1);
    Stereo h = run(p, 4800);
    CHECK(drumtest::peakOf(h, 1500) < 1e-6f, "hold stops ~15 ms after release");
    // toggle: loops until pressed again
    p.setPad(2, SfxPlayer::kToggle, 0, 0, 0, 0, 0, 0, 0);
    p.trigger(2);
    Stereo t1 = run(p, (int)(1.2 * sr));
    CHECK(djtest::tone(t1.l, (size_t)(0.8 * sr), (size_t)(1.2 * sr), 440.0f, sr) > 0.3, "toggle keeps playing past the end (loops)");
    p.trigger(2);
    Stereo t2 = run(p, 4800);
    CHECK(drumtest::peakOf(t2, 960) < 1e-6f, "second press stops it");
    // quantize to the bar on the clock
    p.setPad(3, SfxPlayer::kOneShot, SfxPlayer::kQBar, 0, 0, 0, 0, 0, 0);
    double beat = 1.5, bpf = 2.0 / sr;
    p.trigger(3);
    Stereo q = run(p, (int)(2.0 * sr), true, &beat, bpf);
    int first = -1;
    for (size_t i = 0; i < q.size(); ++i) if (std::fabs(q.l[i]) > 1e-4f) { first = (int)i; break; }
    CHECK(std::abs(first - (int)(1.25 * sr)) < 4, "quantized to the next bar (beat 4): sample %d", first);
    // stale press dropped, release still processed
    gT = 10'000'000'000LL;
    p.trigger(4);
    gT += 400'000'000LL;
    Stereo st = run(p, 4800);
    CHECK(drumtest::peakOf(st) < 1e-6f, "a press older than 250 ms never fires");
    gT = 0;
    // voice limit: 16 pads × overlapping → at most 16 audible
    for (int k = 0; k < 16; ++k) p.setPad(k, SfxPlayer::kToggle, 0, 0, 0, 0, 0, 0, 0);
    for (int k = 0; k < 16; ++k) p.trigger(k);
    run(p, 4800);
    CHECK(p.activeVoices() <= 16, "≤ 16 voices (%d)", p.activeVoices());
    // stop all: silent within 15 ms
    p.stopAll();
    Stereo sa = run(p, 4800);
    CHECK(drumtest::peakOf(sa, 720) < 1e-6f, "STOP ALL silences within 15 ms");
    // choke group
    for (int k = 0; k < 2; ++k) p.setPad(k, SfxPlayer::kOneShot, 0, 0, 0, 0, 0, 0, 7);
    p.trigger(0); run(p, 2400); p.trigger(1); run(p, 2400);
    CHECK(p.activeVoices() == 1, "choke group: one voice (%d)", p.activeVoices());
    run(p, (int)sr);
    // beat-synced sound ends on the downbeat at any tempo
    std::vector<float> roll; float rb;
    const int rf = renderSfx("snare_roll_2", sr, roll, rb);
    p.setSample(5, SfxPlayer::makeSample(roll.data(), rf, sr, rb));
    p.setPad(5, SfxPlayer::kOneShot, SfxPlayer::kQBeat, 0, 0, 0, 0, 0, 0);
    run(p, 256);
    beat = 0.0; bpf = (150.0 / 60.0) / sr;  // 150 BPM
    p.trigger(5);
    Stereo sy = run(p, (int)(1.5 * sr), true, &beat, bpf);
    int last = -1;
    for (int i = (int)sy.size() - 1; i >= 0; --i) if (std::fabs(sy.l[(size_t)i]) > 1e-4f) { last = i; break; }
    const int expectEnd = (int)(2.0 / (150.0 / 60.0) * sr);
    CHECK(std::abs(last - expectEnd) < (int)(0.006 * sr), "2-beat roll at 150 BPM ends on beat 2 (%d vs %d)", last, expectEnd);
    // sends: reverb tail keeps ringing after the sound
    p.setPad(6, SfxPlayer::kOneShot, 0, 0, 0, 0.3f, 0.8f, 0, 0);
    p.trigger(6);
    Stereo rv = run(p, (int)(1.2 * sr));
    CHECK(rmsDb(rv.l.data() + (size_t)(0.7 * sr), (size_t)(0.3 * sr)) > -60.0, "reverb send rings after a 0.3 s sound");
    // CPU: 16 voices + sends
    for (int k = 0; k < 16; ++k) p.setPad(k, SfxPlayer::kToggle, 0, 0, 0, 0, 0.3f, 0.3f, 0);
    for (int k = 0; k < 16; ++k) p.trigger(k);
    const auto c0 = std::chrono::steady_clock::now();
    run(p, (int)(10 * sr));
    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - c0).count();
    std::printf("  16 voices + reverb + echo: %.1fx real time\n", 10.0 / secs);
    CHECK(10.0 / secs > 20.0, "sampler cheap enough");
}

static void testSfxNeverTouchesTheDecks() {
    const float sr = 48000.0f;
    std::unique_ptr<DjEngine> a(gridDeck()), b(gridDeck());
    std::vector<float> out; float bt;
    const int f = renderSfx("air_horn", sr, out, bt);
    a->sfx().setSample(0, SfxPlayer::makeSample(out.data(), f, sr, bt));
    for (int k = 0; k < 10; ++k) { a->sfx().trigger(0); djtest::render(*a, 9600); djtest::render(*b, 9600); }
    CHECK(std::fabs(a->deckState(0).position - b->deckState(0).position) < 1e-9 && a->deckState(0).rate == b->deckState(0).rate,
          "firing sounds never changes a deck's position or tempo");
    a->pauseAll();
    Stereo s = djtest::render(*a, 4800);
    CHECK(drumtest::peakOf(s, 2400) < 1e-4f, "pause all stops the sound FX too (%.5f at 50 ms)", drumtest::peakOf(s, 2400));
}

}  // namespace perftest
