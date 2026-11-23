// FX Studio — host tests for the DJ engine (included by dsp_tests.cpp).
#include <unistd.h>
#include <chrono>

#include "../app/src/main/cpp/dsp/DjEngine.h"
#include "../app/src/main/cpp/dsp/DjTrack.h"
#include "../app/src/main/cpp/dsp/FxSlot.h"

namespace djtest {
using D = DjEngine;
using drumtest::peakOf;
using drumtest::finite;

static std::vector<int16_t> sinePcm(float sr, float seconds, float hzL, float hzR, float amp = 0.5f) {
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2);
    for (int64_t i = 0; i < n; ++i) {
        v[(size_t)i * 2] = (int16_t)(amp * 32767.0f * std::sin(kTwoPi * hzL * (float)i / sr));
        v[(size_t)i * 2 + 1] = (int16_t)(amp * 32767.0f * std::sin(kTwoPi * hzR * (float)i / sr));
    }
    return v;
}
static DjTrack* sineTrack(float sr, float seconds, float hz, float amp = 0.5f) {
    auto v = sinePcm(sr, seconds, hz, hz, amp);
    return DjTrack::fromPcm(v.data(), (int64_t)v.size() / 2, sr);
}
static Stereo render(DjEngine& e, int frames, int block = 192) {
    Stereo s((size_t)frames);
    for (int off = 0; off < frames; off += block) {
        const int n = std::min(block, frames - off);
        e.renderAdd(s.l.data() + off, s.r.data() + off, n);
    }
    return s;
}
static double freqOf(const std::vector<float>& x, size_t a, size_t b, float sr) {
    int z = 0;
    for (size_t i = a + 1; i < b; ++i) if ((x[i - 1] < 0) != (x[i] < 0)) ++z;
    return z * 0.5 * sr / (double)(b - a);
}
// Goertzel magnitude (linear) of a frequency over a window.
static double tone(const std::vector<float>& x, size_t a, size_t b, float hz, float sr) {
    const double w = 2.0 * M_PI * hz / sr, c = 2.0 * std::cos(w);
    double s1 = 0, s2 = 0;
    for (size_t i = a; i < b; ++i) { const double s0 = x[i] + c * s1 - s2; s2 = s1; s1 = s0; }
    return std::sqrt(s1 * s1 + s2 * s2 - c * s1 * s2) * 2.0 / (double)(b - a);
}
static float maxStep(const std::vector<float>& x, size_t a, size_t b) {
    float m = 0;
    for (size_t i = a + 1; i < b; ++i) m = std::max(m, std::fabs(x[i] - x[i - 1]));
    return m;
}
static void fresh(DjEngine& e, float sr = 48000.0f) { e.prepare(sr); e.setGlobal(D::kCrossfader, 0.0f); }
static void loadAndCollect(DjEngine& e, int deck, DjTrack* t) { e.load(deck, t); if (t) t->release(); }

static int64_t gNow = 0;
static int64_t fakeClock() { return gNow; }

static void testTrackStorage() {
    char path[] = "/tmp/fxdj_track_XXXXXX";
    const int fd = mkstemp(path);
    CHECK(fd >= 0, "temp file");
    close(fd);
    auto pcm = sinePcm(44100.0f, 2.0f, 440.0f, 660.0f);
    DjTrack* w = DjTrack::create(path, 44100.0f, 44100 * 3);
    CHECK(w != nullptr, "cache file created");
    if (!w) return;
    CHECK(w->append(pcm.data(), 44100) == 44100 && w->available() == 44100, "append publishes frames");
    CHECK(w->append(pcm.data() + 44100 * 2, 44100) == 44100, "second chunk");
    CHECK(!w->complete() && DjTrack::open(path) == nullptr, "incomplete cache is not reusable");
    w->finish();
    CHECK(w->complete(), "finished");
    w->release();
    DjTrack* r = DjTrack::open(path);
    CHECK(r && r->complete() && r->available() == 88200 && r->sampleRate() == 44100.0f, "complete cache re-opened");
    if (r) {
        bool same = true;
        for (int i = 0; i < 88200 * 2; ++i) if (r->pcm()[i] != pcm[(size_t)i]) { same = false; break; }
        CHECK(same, "PCM identical after reopening");
        r->release();
    }
    // capacity bound
    DjTrack* small = DjTrack::create(path, 48000.0f, 100);
    CHECK(small && small->append(pcm.data(), 1000) == 100, "append stops at capacity");
    if (small) small->release();
    unlink(path);
    CHECK(DjTrack::open("/nonexistent/x.pcm") == nullptr, "missing file");
}

static void testPlaybackAccuracy() {
    for (float tsr : {44100.0f, 48000.0f, 96000.0f}) {
        DjEngine e;
        fresh(e, 48000.0f);
        loadAndCollect(e, 0, sineTrack(tsr, 5.0f, 1000.0f));
        e.setGlobal(D::kCrossfader, -1.0f);
        e.command(0, D::kPlay);
        Stereo s = render(e, 48000);
        const double f = freqOf(s.l, 4800, 48000, 48000.0f);
        CHECK(std::fabs(f - 1000.0) < 3.0, "track %g Hz in 48 kHz engine plays 1 kHz (%.1f)", tsr, f);
        const auto st = e.deckState(0);
        CHECK(std::fabs(st.position - 1.0) < 1.0 / 44100.0 * 2 && st.playing && st.loaded, "position after 1 s = %.6f s", st.position);
    }
    DjEngine e;
    fresh(e);
    loadAndCollect(e, 0, sineTrack(48000.0f, 10.0f, 1000.0f));
    e.setGlobal(D::kCrossfader, -1.0f);
    e.command(0, D::kPlay);
    for (float pitch : {0.08f, -0.08f, 0.5f, -0.5f}) {
        e.setParam(0, D::kPitch, pitch);
        render(e, 2400);
        Stereo s = render(e, 24000);
        const double f = freqOf(s.l, 0, 24000, 48000.0f);
        CHECK(std::fabs(f - 1000.0 * (1.0 + pitch)) < 4.0, "pitch %+.0f%% -> %.1f Hz (want %.0f)", pitch * 100, f, 1000.0 * (1 + pitch));
    }
}

static void testIndependentDecksAndCrossfader() {
    DjEngine e;
    fresh(e);
    loadAndCollect(e, 0, sineTrack(48000.0f, 10.0f, 440.0f));
    loadAndCollect(e, 1, sineTrack(48000.0f, 10.0f, 660.0f));
    e.command(0, D::kPlay);
    e.command(1, D::kPlay);
    render(e, 4800);
    auto measure = [&](float xf, int curve) {
        e.setGlobal(D::kCrossfader, xf);
        e.setGlobal(D::kXfCurve, (float)curve);
        render(e, 4800);
        Stereo s = render(e, 9600);
        return std::make_pair(tone(s.l, 0, 9600, 440.0f, 48000.0f), tone(s.l, 0, 9600, 660.0f, 48000.0f));
    };
    auto full = measure(-1.0f, 0);
    CHECK(full.first > 0.45 && full.second < 0.002, "crossfader left: only deck A (A %.3f, B %.4f)", full.first, full.second);
    auto right = measure(1.0f, 0);
    CHECK(right.second > 0.45 && right.first < 0.002, "crossfader right: only deck B");
    auto mid = measure(0.0f, 0);
    CHECK(std::fabs(mid.first / full.first - 0.7071) < 0.02 && std::fabs(mid.second / right.second - 0.7071) < 0.02,
          "smooth curve: both at -3 dB in the centre (%.3f / %.3f)", mid.first / full.first, mid.second / right.second);
    auto lin = measure(0.0f, 1);
    CHECK(std::fabs(lin.first / full.first - 0.5) < 0.02, "linear curve: -6 dB in the centre");
    auto sharp = measure(0.0f, 2);
    CHECK(std::fabs(sharp.first / full.first - 1.0) < 0.02 && std::fabs(sharp.second / right.second - 1.0) < 0.02, "sharp curve: both full in the centre");
    e.setParam(1, D::kXfAssign, 1.0f);  // THRU
    auto thru = measure(-1.0f, 0);
    CHECK(thru.second > 0.45, "THRU deck ignores the crossfader");
    e.setParam(1, D::kXfAssign, 2.0f);
    // independent transport: pausing A does not touch B
    e.setGlobal(D::kCrossfader, 0.0f);
    e.command(0, D::kPause);
    render(e, 4800);
    Stereo s = render(e, 9600);
    CHECK(tone(s.l, 0, 9600, 440.0f, 48000.0f) < 0.002 && tone(s.l, 0, 9600, 660.0f, 48000.0f) > 0.3, "pause A, B keeps playing");
    CHECK(!e.deckState(0).playing && e.deckState(1).playing, "independent state");
}

static void testClickFree() {
    DjEngine e;
    fresh(e);
    loadAndCollect(e, 0, sineTrack(48000.0f, 10.0f, 200.0f, 0.8f));
    e.setGlobal(D::kCrossfader, -1.0f);
    const float slope = 0.8f * kTwoPi * 200.0f / 48000.0f;  // max natural step of the sine
    e.command(0, D::kPlay);
    Stereo a = render(e, 9600);
    e.command(0, D::kPause);
    Stereo b = render(e, 9600);
    e.command(0, D::kPlay);
    Stereo c = render(e, 9600);
    e.command(0, D::kSeek, 0, 3.3333);
    Stereo d = render(e, 9600);
    e.command(0, D::kHotCueSet, 0, 1.2345);
    e.command(0, D::kHotCueJump, 0);
    Stereo h = render(e, 9600);
    CHECK(maxStep(a.l, 1, 9600) < slope * 1.6f, "play starts without a click (%.4f vs %.4f)", maxStep(a.l, 1, 9600), slope);
    CHECK(maxStep(b.l, 0, 9600) < slope * 1.6f, "pause without a click");
    CHECK(maxStep(c.l, 0, 9600) < slope * 1.6f, "resume without a click");
    CHECK(maxStep(d.l, 0, 9600) < slope * 2.5f, "seek while playing crossfades (%.4f)", maxStep(d.l, 0, 9600));
    CHECK(maxStep(h.l, 0, 9600) < slope * 2.5f, "hot cue jump crossfades");
}

static void testCueHotCuesLoops() {
    DjEngine e;
    fresh(e);
    loadAndCollect(e, 0, sineTrack(48000.0f, 20.0f, 500.0f));
    e.command(0, D::kSeek, 0, 2.0);
    render(e, 480);
    e.command(0, D::kCueDown);  // paused: cue set at 2.0 s and previewed while held
    render(e, 48000);
    CHECK(std::fabs(e.deckState(0).cue - 2.0) < 1e-3 && e.deckState(0).playing && e.deckState(0).position > 2.9, "cue set and previewed while held");
    e.command(0, D::kCueUp);
    render(e, 2400);
    CHECK(!e.deckState(0).playing && std::fabs(e.deckState(0).position - 2.0) < 0.005, "cue release returns to the cue point (%.4f)", e.deckState(0).position);
    e.command(0, D::kPlay);
    render(e, 48000 * 2);
    e.command(0, D::kCueDown);  // playing: back to cue and stop
    e.command(0, D::kCueUp);
    render(e, 2400);
    CHECK(!e.deckState(0).playing && std::fabs(e.deckState(0).position - 2.0) < 0.005, "CUE while playing returns to cue and pauses");
    // hot cues
    e.command(0, D::kSeek, 0, 7.5);
    render(e, 480);
    e.command(0, D::kHotCueSet, 3);  // at current position
    e.command(0, D::kHotCueSet, 1, 11.25);
    render(e, 480);
    CHECK(std::fabs(e.deckState(0).hotCues[3] - 7.5) < 1e-4 && std::fabs(e.deckState(0).hotCues[1] - 11.25) < 1e-4, "hot cues stored");
    e.command(0, D::kHotCueJump, 1);
    render(e, 480);
    CHECK(e.deckState(0).playing && std::fabs(e.deckState(0).position - (11.25 + 480 / 48000.0)) < 0.002, "hot cue jump plays from the point");
    e.command(0, D::kHotCueDelete, 1);
    render(e, 192);
    CHECK(e.deckState(0).hotCues[1] < 0, "hot cue deleted");
    // manual loop 1.0 .. 1.5 s
    e.command(0, D::kSeek, 0, 1.0);
    render(e, 480);
    e.command(0, D::kLoopIn);
    render(e, 24000 - 480);
    e.command(0, D::kLoopOut);
    double minP = 1e9, maxP = -1;
    for (int k = 0; k < 100; ++k) { render(e, 1440); const double p = e.deckState(0).position; minP = std::min(minP, p); maxP = std::max(maxP, p); }
    CHECK(minP >= 0.999 && maxP < 1.5 && e.deckState(0).loopActive, "manual loop holds the position in [1.0, 1.5) (%.3f..%.3f)", minP, maxP);
    Stereo seam = render(e, 48000);
    CHECK(maxStep(seam.l, 1, seam.size()) < 0.5f * kTwoPi * 500.0f / 48000.0f * 2.5f, "loop seam without clicks");
    e.command(0, D::kLoopExit);
    render(e, 48000);
    CHECK(e.deckState(0).position > 1.6, "loop exit continues the track");
    // auto loop & beat jump with BPM 120 (1 beat = 0.5 s)
    e.setParam(0, D::kBpm, 120.0f);
    e.command(0, D::kAutoLoop, 0, 1.0);
    render(e, 480);
    const auto st = e.deckState(0);
    CHECK(st.loopActive && std::fabs((st.loopOut - st.loopIn) - 0.5) < 1e-3, "auto loop 1 beat at 120 BPM = 0.5 s");
    e.command(0, D::kLoopExit);
    const double p0 = e.deckState(0).position;
    e.command(0, D::kBeatJump, 0, 4.0);
    render(e, 192);
    CHECK(std::fabs(e.deckState(0).position - (p0 + 2.0 + 192 / 48000.0)) < 0.01, "beat jump +4 beats = +2 s");
}

static void testEqTrimFilterFader() {
    auto level = [](float hz, float lo, float mid, float hi, float trim, float filt, float fader) {
        DjEngine e;
        fresh(e);
        loadAndCollect(e, 0, sineTrack(48000.0f, 3.0f, hz, 0.25f));
        e.setGlobal(D::kCrossfader, -1.0f);
        e.setParam(0, D::kEqLow, lo);
        e.setParam(0, D::kEqMid, mid);
        e.setParam(0, D::kEqHigh, hi);
        e.setParam(0, D::kTrim, trim);
        e.setParam(0, D::kFilter, filt);
        e.setParam(0, D::kFader, fader);
        e.prepare(48000.0f);
        e.command(0, D::kPlay);
        render(e, 24000);
        Stereo s = render(e, 24000);
        return 20.0 * std::log10(tone(s.l, 0, 24000, hz, 48000.0f) / 0.25 + 1e-12);
    };
    for (float hz : {60.0f, 1000.0f, 8000.0f}) {
        const double flat = level(hz, 0, 0, 0, 0, 0, 1);
        CHECK(std::fabs(flat) < 0.3, "EQ flat at %g Hz: %.2f dB", hz, flat);
    }
    CHECK(level(60.0f, -1, 0, 0, 0, 0, 1) < -40.0, "LOW kill removes 60 Hz (%.1f dB)", level(60.0f, -1, 0, 0, 0, 0, 1));
    CHECK(std::fabs(level(1000.0f, -1, 0, 0, 0, 0, 1)) < 1.0, "LOW kill keeps 1 kHz");
    CHECK(level(8000.0f, 0, 0, -1, 0, 0, 1) < -40.0, "HIGH kill removes 8 kHz (%.1f dB)", level(8000.0f, 0, 0, -1, 0, 0, 1));
    CHECK(level(1000.0f, 0, -1, 0, 0, 0, 1) < -30.0, "MID kill removes 1 kHz (%.1f dB)", level(1000.0f, 0, -1, 0, 0, 0, 1));
    CHECK(std::fabs(level(60.0f, 1, 0, 0, 0, 0, 1) - 6.0) < 0.6, "LOW +6 dB");
    CHECK(std::fabs(level(1000.0f, 0, 0, 0, 6, 0, 1) - 6.0) < 0.3, "trim +6 dB");
    CHECK(level(1000.0f, 0, 0, 0, 0, 0, 0) < -80.0, "fader down = silence");
    CHECK(std::fabs(level(1000.0f, 0, 0, 0, 0, 0, 0.7071f) + 6.0) < 0.3, "fader curve: 0.707 = -6 dB");
    CHECK(level(8000.0f, 0, 0, 0, 0, -0.8f, 1) < -20.0, "filter LP removes highs");
    CHECK(level(60.0f, 0, 0, 0, 0, 0.8f, 1) < -20.0, "filter HP removes lows");
}

static void testJog() {
    DjEngine e;
    fresh(e);
    loadAndCollect(e, 0, sineTrack(48000.0f, 20.0f, 400.0f));
    e.setGlobal(D::kCrossfader, -1.0f);
    e.command(0, D::kSeek, 0, 5.0);
    render(e, 480);
    // platter touched while paused: position follows the hand, audible, and stops when released
    e.command(0, D::kJogTouch, 0, 1.0);
    e.command(0, D::kJogMove, 0, 0.5);  // half a turn = 0.9 s
    Stereo s = render(e, 48000);
    CHECK(std::fabs(e.deckState(0).position - 5.9) < 0.02, "scratch forward follows the jog (%.3f s)", e.deckState(0).position);
    CHECK(peakOf(s, 0, 12000) > 0.1, "scratch is audible");
    e.command(0, D::kJogMove, 0, -0.25);
    render(e, 48000);
    CHECK(std::fabs(e.deckState(0).position - 5.45) < 0.02, "scratch backwards (%.3f s)", e.deckState(0).position);
    e.command(0, D::kJogTouch, 0, 0.0);
    render(e, 4800);
    CHECK(!e.deckState(0).playing && !e.deckState(0).scratching, "release: paused deck stays paused");
    // rim while playing: temporary speed bend (nudge), then back to normal
    e.command(0, D::kPlay);
    render(e, 4800);
    const double p0 = e.deckState(0).position;
    for (int k = 0; k < 10; ++k) { e.command(0, D::kJogMove, 0, 0.05); render(e, 480); }
    const double adv = e.deckState(0).position - p0;
    CHECK(adv > 4800.0 / 48000.0 * 1.05, "rim turn while playing speeds up temporarily (%.4f s in 0.1 s)", adv);
    render(e, 48000);
    CHECK(std::fabs(e.deckState(0).rate - 1.0f) < 0.01f, "nudge decays back to normal speed (%.3f)", e.deckState(0).rate);
    // paused rim turn = audible scrub that ends by itself
    e.command(0, D::kPause);
    render(e, 4800);
    e.command(0, D::kJogMove, 0, 0.1);
    render(e, 48000);
    CHECK(!e.deckState(0).scratching && !e.deckState(0).playing, "paused rim scrub ends by itself");
}

static void testProgressiveAndLoadWhilePlaying() {
    // decoder slower than playback: the deck waits (silence) instead of reading garbage
    char path[] = "/tmp/fxdj_prog_XXXXXX";
    const int fd = mkstemp(path);
    close(fd);
    auto pcm = sinePcm(48000.0f, 4.0f, 300.0f, 300.0f);
    DjTrack* t = DjTrack::create(path, 48000.0f, 48000 * 4);
    t->append(pcm.data(), 24000);  // 0.5 s ready
    DjEngine e;
    fresh(e);
    e.setGlobal(D::kCrossfader, -1.0f);
    e.load(0, t);
    e.command(0, D::kPlay);
    Stereo a = render(e, 48000);
    CHECK(e.deckState(0).buffering && e.deckState(0).position < 0.5, "deck waits at the decoded edge (%.3f s)", e.deckState(0).position);
    bool finite = true;
    for (size_t i = 0; i < a.size(); ++i) if (!std::isfinite(a.l[i]) || std::fabs(a.l[i]) > 0.6f) finite = false;
    CHECK(finite, "no garbage past the decoded edge");
    t->append(pcm.data() + 48000, 48000 * 4 - 24000);
    t->finish();
    render(e, 48000);
    CHECK(!e.deckState(0).buffering && e.deckState(0).position > 1.0, "playback continues as decoding progresses");
    t->release();  // the decoder's reference; the deck keeps its own
    render(e, 48000 * 3);
    CHECK(!e.deckState(0).playing && e.deckState(0).complete, "end of track stops the deck");
    unlink(path);
    // loading / ejecting deck A never disturbs deck B (bit-exact)
    DjEngine ref, mix;
    fresh(ref);
    fresh(mix);
    for (DjEngine* x : {&ref, &mix}) {
        x->setGlobal(D::kCrossfader, 1.0f);
        x->prepare(48000.0f);  // crossfader settled on the B side before the test starts
        loadAndCollect(*x, 1, sineTrack(48000.0f, 10.0f, 523.0f));
        x->command(1, D::kPlay);
    }
    Stereo r = render(ref, 48000);
    Stereo m((size_t)48000);
    for (int off = 0; off < 48000; off += 192) {
        if (off % 4800 == 0) { loadAndCollect(mix, 0, (off / 4800) % 2 ? nullptr : sineTrack(44100.0f, 3.0f, 200.0f)); mix.command(0, D::kPlay); }
        mix.renderAdd(m.l.data() + off, m.r.data() + off, 192);
        mix.collect();
    }
    double diff = 0;
    for (size_t i = 0; i < r.size(); ++i) diff = std::max(diff, (double)std::fabs(r.l[i] - m.l[i]));
    CHECK(diff < 1e-6, "deck B unaffected by loads on deck A (%.2e)", diff);
}

static void testMarksTravelWithTrack() {
    // saved cue / hot cues are applied when the deck installs the track, even before any stream runs
    DjEngine e;
    DjTrack* t = sineTrack(48000.0f, 30.0f, 440.0f);
    const double hot[8] = {1.5, -1, 12.25, -1, -1, -1, -1, 29.0};
    t->setMarks(4.0, hot, 8);
    e.load(0, t);  // loaded while the engine is not prepared (stream not started)
    t->release();
    fresh(e);
    render(e, 480);
    const auto st = e.deckState(0);
    CHECK(std::fabs(st.cue - 4.0) < 1e-6 && std::fabs(st.hotCues[0] - 1.5) < 1e-6 && st.hotCues[1] < 0 &&
          std::fabs(st.hotCues[2] - 12.25) < 1e-6 && std::fabs(st.hotCues[7] - 29.0) < 1e-6, "marks applied on load (cue %.2f)", st.cue);
    e.command(0, D::kHotCueJump, 2);
    render(e, 480);
    CHECK(std::fabs(st.hotCues[2] - 12.25) < 1e-6 && e.deckState(0).playing, "saved hot cue usable right away");
}

// ---- beat grid features ---------------------------------------------------------------------------
// Click (5 ms burst at hz) on every beat of a bpm grid starting at first (seconds).
static DjTrack* clickTrack(float sr, float seconds, double bpm, double first, float hz) {
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2, 0);
    const double beat = 60.0 / bpm;
    for (double t = first; t < seconds; t += beat) {
        const int64_t i0 = (int64_t)std::llround(t * sr);
        for (int64_t i = 0; i < (int64_t)(0.005 * sr) && i0 + i < n; ++i) {
            const int16_t x = (int16_t)(20000.0 * std::sin(2.0 * M_PI * hz * (double)i / sr));
            v[(size_t)(i0 + i) * 2] = x; v[(size_t)(i0 + i) * 2 + 1] = x;
        }
    }
    return DjTrack::fromPcm(v.data(), n, sr);
}
static void grid(DjEngine& e, int deck, double bpm, double first) { e.setParam(deck, D::kBpm, (float)bpm); e.setParam(deck, D::kFirstBeat, (float)first); }
// Onset times (s) of clicks in a mono-ish signal (threshold crossing after silence).
static std::vector<double> onsets(const std::vector<float>& x, float sr, size_t from = 0) {
    std::vector<double> t;
    size_t quiet = 0;
    for (size_t i = from; i < x.size(); ++i) {
        if (std::fabs(x[i]) > 0.05f) { if (quiet > (size_t)(0.02 * sr)) t.push_back((double)i / sr); quiet = 0; }
        else ++quiet;
    }
    return t;
}

static void testQuantize() {
    DjEngine e;
    fresh(e);
    loadAndCollect(e, 0, clickTrack(48000.0f, 60.0f, 120.0, 0.25, 1000.0f));
    grid(e, 0, 120.0, 0.25);  // beats at 0.25, 0.75, 1.25, ...
    e.setGlobal(D::kQuantize, 1.0f);
    render(e, 480);
    auto at = [&](double s) { e.command(0, D::kSeek, 0, s); render(e, 480); };
    at(1.37);
    e.command(0, D::kHotCueSet, 0); render(e, 192);
    CHECK(std::fabs(e.deckState(0).hotCues[0] - 1.25) < 1e-6, "hot cue snapped to the beat (%.4f)", e.deckState(0).hotCues[0]);
    at(2.1);
    e.command(0, D::kCueDown); render(e, 480); e.command(0, D::kCueUp); render(e, 480);
    CHECK(std::fabs(e.deckState(0).cue - 2.25) < 1e-6 && std::fabs(e.deckState(0).position - 2.25) < 0.006,  // + 4 ms release ramp
          "paused CUE on the grid (cue %.4f pos %.4f)", e.deckState(0).cue, e.deckState(0).position);
    // hot cue jump while playing keeps the beat phase
    at(10.0);
    e.command(0, D::kPlay); render(e, 4800);  // 0.1 s: phase = (10.1-0.25)/0.5 = 19.7 -> 0.7
    const double before = e.deckState(0).position;
    e.command(0, D::kHotCueJump, 0); render(e, 1);
    const double after = e.deckState(0).position;
    const double phB = std::fmod((before - 0.25) / 0.5, 1.0), phA = std::fmod((after - 0.25) / 0.5, 1.0);
    // nearest phase-preserving landing: 0.3 beat BEFORE the cue, so its downbeat falls on the next beat
    const double wrapped = phB - std::round(phB);
    CHECK(std::fabs(phA - phB) < 0.01 && std::fabs(after - (1.25 + wrapped * 0.5)) < 0.002, "quantized jump keeps phase (%.3f -> %.3f, at %.4f)", phB, phA, after);
    e.command(0, D::kPause); render(e, 480);
    // loop in/out rounded to whole beats; auto loops start on the beat / division
    at(3.1);
    e.command(0, D::kLoopIn); render(e, 192);
    at(4.6);
    e.command(0, D::kLoopOut); render(e, 192);
    auto st = e.deckState(0);
    CHECK(std::fabs(st.loopIn - 3.25) < 1e-6 && std::fabs(st.loopOut - 4.75) < 1e-6 && st.loopActive, "loop %.4f-%.4f (3 beats on the grid)", st.loopIn, st.loopOut);
    e.command(0, D::kLoopExit);
    at(5.4);
    e.command(0, D::kAutoLoop, 0, 4.0); render(e, 192);
    st = e.deckState(0);
    CHECK(std::fabs(st.loopIn - 5.25) < 1e-6 && std::fabs(st.loopOut - 7.25) < 1e-6, "auto loop 4 starts on the beat (%.4f-%.4f)", st.loopIn, st.loopOut);
    e.command(0, D::kLoopExit);
    at(5.4);
    e.command(0, D::kAutoLoop, 0, 0.25); render(e, 192);
    st = e.deckState(0);
    CHECK(std::fabs(st.loopIn - 5.375) < 1e-6 && std::fabs(st.loopOut - 5.5) < 1e-6, "auto loop 1/4 on its division (%.4f-%.4f)", st.loopIn, st.loopOut);
    e.command(0, D::kLoopExit);
    // quantize off / no grid: exact positions
    e.setGlobal(D::kQuantize, 0.0f);
    at(1.37);
    e.command(0, D::kHotCueSet, 1); render(e, 192);
    CHECK(std::fabs(e.deckState(0).hotCues[1] - 1.37) < 0.001, "quantize off: hot cue where pressed (%.4f)", e.deckState(0).hotCues[1]);
    e.setGlobal(D::kQuantize, 1.0f);
    grid(e, 0, 0.0, 0.0);
    at(1.37);
    e.command(0, D::kHotCueSet, 2); render(e, 192);
    CHECK(std::fabs(e.deckState(0).hotCues[2] - 1.37) < 0.001, "no grid: quantize has no effect (%.4f)", e.deckState(0).hotCues[2]);
    CHECK(e.deckState(0).beat < -1e8, "no grid: no beat position");
}

static void testRollAndReverse() {
    const float sr = 48000.0f;
    DjEngine e;
    fresh(e, sr);
    loadAndCollect(e, 0, clickTrack(sr, 60.0f, 120.0, 0.25, 1000.0f));
    grid(e, 0, 120.0, 0.25);
    e.setGlobal(D::kQuantize, 1.0f);
    render(e, 480);
    e.command(0, D::kSeek, 0, 10.1); render(e, 192);
    e.command(0, D::kPlay); render(e, 4800);
    const double start = e.deckState(0).position;  // ~10.2
    e.command(0, D::kRollStart, 0, 0.5);  // 1/2 beat = 0.25 s, from 10.25 - floor to the division: 10.0..10.25? (division grid)
    double lo = 1e9, hi = -1e9;
    for (int k = 0; k < 100; ++k) { render(e, 960); const double p = e.deckState(0).position; lo = std::min(lo, p); hi = std::max(hi, p); }
    auto st = e.deckState(0);
    CHECK(st.rolling && st.slip > 0.0, "rolling with slip (slip %.3f)", st.slip);
    CHECK(hi - lo <= 0.25 + 0.03, "roll stays inside 1/2 beat (%.3f..%.3f)", lo, hi);
    const double expected = start + 100 * 960 / sr + 4800 / sr * 0;  // the track ran on underneath
    CHECK(std::fabs(st.slip - (start + 100 * 960 / sr)) < 0.03, "slip advanced with the track (%.3f vs %.3f)", st.slip, expected);
    e.command(0, D::kRollEnd); render(e, 192);
    st = e.deckState(0);
    CHECK(!st.rolling && st.slip < 0.0 && std::fabs(st.position - (start + (100 * 960 + 192) / sr)) < 0.03,
          "roll release resumes where the track would be (%.3f)", st.position);
    // reverse with censor
    const double r0 = e.deckState(0).position;
    e.command(0, D::kReverse, 1, 1.0);
    render(e, 48000);
    st = e.deckState(0);
    CHECK(st.reverse && st.position < r0 - 0.9 && st.position > r0 - 1.1, "reverse plays backwards (%.3f -> %.3f)", r0, st.position);
    e.command(0, D::kReverse, 1, 0.0); render(e, 192);
    st = e.deckState(0);
    CHECK(!st.reverse && std::fabs(st.position - (r0 + (48000 + 192) / sr)) < 0.03, "censor release jumps to the slip position (%.3f)", st.position);
    // reverse without slip stays where it was reversed
    const double r1 = e.deckState(0).position;
    e.command(0, D::kReverse, 0, 1.0); render(e, 24000);
    e.command(0, D::kReverse, 0, 0.0); render(e, 192);
    CHECK(std::fabs(e.deckState(0).position - (r1 - 0.5 + 192 / sr)) < 0.03, "plain reverse continues from where it went (%.3f)", e.deckState(0).position);
    // transitions are crossfaded (no hard discontinuity at roll start/end)
    e.command(0, D::kRollStart, 0, 0.25);
    const Stereo a = render(e, 9600);
    e.command(0, D::kRollEnd);
    const Stereo b = render(e, 9600);
    CHECK(finite(a) && finite(b), "roll output finite");
}

static void testSync() {
    const float sr = 48000.0f;
    DjEngine e;
    fresh(e, sr);
    e.setGlobal(D::kCrossfader, 0.0f);
    e.setParam(0, D::kXfAssign, 1.0f);
    e.setParam(1, D::kXfAssign, 1.0f);
    loadAndCollect(e, 0, clickTrack(sr, 120.0f, 128.0, 0.10, 1000.0f));  // master
    loadAndCollect(e, 1, clickTrack(sr, 120.0f, 120.0, 0.37, 3000.0f));  // follower, other tempo and offset
    grid(e, 0, 128.0, 0.10);
    grid(e, 1, 120.0, 0.37);
    e.setGlobal(D::kSyncMaster, 0.0f);
    render(e, 480);
    e.command(0, D::kSeek, 0, 20.0);
    e.command(1, D::kSeek, 0, 33.3);
    render(e, 192);
    e.command(0, D::kPlay); e.command(1, D::kPlay);
    render(e, 9600);
    auto st = e.deckState(1);
    CHECK(!st.synced && std::fabs(st.effPitch) < 1e-6, "not synced before SYNC");
    e.setParam(1, D::kSync, 1.0f);
    render(e, 9600);
    st = e.deckState(1);
    const double want = 128.0 / 120.0 - 1.0;
    CHECK(st.synced && std::fabs(st.effPitch - want) < 1e-5, "follower tempo = master tempo (pitch %.4f, want %.4f)", st.effPitch, want);
    CHECK(std::fabs(st.phaseError) < 0.01, "phase locked right after SYNC (%.4f beats)", st.phaseError);
    // stays locked for 30 s (no drift), measured on the AUDIO: silence the master, find the follower's
    // clicks and compare with the master's beat times.
    e.setParam(0, D::kFader, 0.0f);
    render(e, 4800);
    const auto a0 = e.deckState(0);
    const Stereo out = render(e, (int)(sr * 30.0f));
    const auto t = onsets(out.l, sr);
    const double speedA = 1.0;  // master at its own pitch 0
    double worst = 0.0;
    for (double tb : t) {
        const double posA = a0.position + tb * speedA;
        const double beatA = (posA - 0.10) * 128.0 / 60.0;
        const double err = std::fabs(beatA - std::round(beatA)) * 60.0 / 128.0;
        worst = std::max(worst, err);
    }
    CHECK(t.size() > 60, "follower clicks found (%zu)", t.size());
    CHECK(worst < 0.004, "follower beats on the master's beats over 30 s (worst %.2f ms)", worst * 1000.0);
    // the follower's audio is click-free: no jumps after the initial snap
    CHECK(e.deckState(1).phaseError < 0.01, "still locked after 30 s (%.4f)", e.deckState(1).phaseError);
    // master tempo change: follower follows smoothly
    e.setParam(0, D::kPitch, 0.04f);
    render(e, 9600);
    st = e.deckState(1);
    CHECK(std::fabs(st.effPitch - (128.0 * 1.04 / 120.0 - 1.0)) < 1e-5, "follows the master's pitch (%.4f)", st.effPitch);
    // jump on the follower without quantize: phase re-locked at once
    e.command(1, D::kHotCueSet, 3, 40.0);
    e.command(1, D::kHotCueJump, 3);
    render(e, 9600);
    CHECK(std::fabs(e.deckState(1).phaseError) < 0.01, "phase re-locked after a jump (%.4f)", e.deckState(1).phaseError);
    // ×2 / ×½: a 70 BPM track follows a 140 BPM master at its own speed (beats 1:2)
    grid(e, 0, 140.0, 0.10);
    e.setParam(0, D::kPitch, 0.0f);
    grid(e, 1, 70.0, 0.37);
    render(e, 9600);
    CHECK(std::fabs(e.deckState(1).effPitch) < 1e-5, "half tempo matched without speed change (%.4f)", e.deckState(1).effPitch);
    // master paused: follower keeps the tempo, no phase correction
    e.command(0, D::kPause);
    render(e, 9600);
    CHECK(e.deckState(1).playing && e.deckState(1).synced, "follower keeps playing when the master stops");
    // sync off: own pitch again
    e.setParam(1, D::kSync, 0.0f);
    e.setParam(1, D::kPitch, 0.02f);
    render(e, 960);
    CHECK(!e.deckState(1).synced && std::fabs(e.deckState(1).effPitch - 0.02f) < 1e-6, "sync off: own pitch (%.4f)", e.deckState(1).effPitch);
    // follower without grid cannot sync
    grid(e, 1, 0.0, 0.0);
    e.setParam(1, D::kSync, 1.0f);
    render(e, 960);
    CHECK(!e.deckState(1).synced, "no grid: no sync");
}

static void testBeatClock() {
    const float sr = 48000.0f;
    DjEngine e;
    fresh(e, sr);
    loadAndCollect(e, 0, clickTrack(sr, 60.0f, 124.0, 0.2, 1000.0f));
    double b, bpf;
    render(e, 480);
    CHECK(!e.beatClock(b, bpf), "no clock while stopped / without grid");
    grid(e, 0, 124.0, 0.2);
    e.setParam(0, D::kPitch, 0.05f);
    e.command(0, D::kSeek, 0, 10.0);
    e.command(0, D::kPlay);
    render(e, 960);
    render(e, 960);
    CHECK(e.beatClock(b, bpf), "clock valid while the master plays");
    const double want = 124.0 * 1.05 / 60.0 / sr;
    CHECK(std::fabs(bpf - want) / want < 1e-6, "beats per frame %.3e (want %.3e)", bpf, want);
    const double pos = e.deckState(0).position;  // render() feeds 192-frame callbacks: clock = start of the last one
    const double beatNow = (pos - 0.2) * 124.0 / 60.0;
    CHECK(std::fabs((b + bpf * 192) - beatNow) < 1e-4, "clock beat %.4f matches the deck (%.4f)", b + bpf * 192, beatNow);
}

static void testScratchAntiAliasing() {
    // A 15 kHz tone played at ~3x lands entirely above Nyquist: EVERYTHING that comes out is alias.
    // The anti-aliased scratch read must cut that energy by >= 15 dB versus plain point/cubic reading
    // at the same speed, and normal playback below 1.25x is untouched (accuracy tests stay bit-exact).
    const float sr = 48000.0f;
    DjEngine e;
    fresh(e, sr);
    loadAndCollect(e, 0, sineTrack(sr, 30.0f, 15000.0f, 0.5f));
    e.setGlobal(D::kCrossfader, -1.0f);
    e.prepare(sr);
    render(e, 480);
    e.command(0, D::kSeek, 0, 2.0);
    render(e, 192);
    e.command(0, D::kJogTouch, 0, 1.0);
    std::vector<float> all;
    double p0 = 0.0;
    for (int k = 0; k < 80; ++k) {  // keep the platter target running ahead at 3x
        e.command(0, D::kJogMove, 0, 3.0 * 960.0 / sr / D::kFramesPerRevSeconds);
        const Stereo s = render(e, 960);
        if (k == 40) p0 = e.deckState(0).position;
        if (k > 40) all.insert(all.end(), s.l.begin(), s.l.end());
    }
    const double speed = (e.deckState(0).position - p0) / (39.0 * 960.0 / sr);
    CHECK(speed > 2.7 && speed < 3.3, "scratch speed %.2fx", speed);
    auto rmsOf = [](const std::vector<float>& x) { double q = 0; for (float v : x) q += (double)v * v; return std::sqrt(q / (double)std::max<size_t>(1, x.size())); };
    const double out = rmsOf(all);
    // plain reading of the same material at the same speed (cubic at integer steps = the samples themselves)
    const std::vector<int16_t> pcm = sinePcm(sr, 6.0f, 15000.0f, 15000.0f, 0.5f);
    std::vector<float> ref;
    for (double q = 100.0; q < (double)pcm.size() / 2 - 100; q += speed) {
        float a, b;
        readFrameForTest(pcm.data(), (int64_t)pcm.size() / 2, q, a, b);
        ref.push_back(a);
    }
    const double plain = rmsOf(ref);
    const double gain = 20.0 * std::log10(std::max(out, 1e-9) / std::max(plain, 1e-9));
    CHECK(gain < -15.0, "scratch alias energy reduced by %.1f dB (out %.4f, plain %.4f)", -gain, out, plain);
    std::printf("    scratch %.2fx on a 15 kHz tone: alias energy %.1f dB vs plain interpolation\n", speed, gain);
}

static void testKeyLock() {
    const float sr = 48000.0f;
    auto play = [&](float srcRate, float hz, double pitch, bool lock, double seconds, double* advanced = nullptr, int64_t* worstNs = nullptr) {
        DjEngine e;
        fresh(e, sr);
        loadAndCollect(e, 0, sineTrack(srcRate, 40.0f, hz, 0.5f));
        e.setGlobal(D::kCrossfader, -1.0f);
        e.setParam(0, D::kPitch, (float)pitch);
        e.setParam(0, D::kKeyLock, lock ? 1.0f : 0.0f);
        e.prepare(sr);
        render(e, 480);
        e.command(0, D::kSeek, 0, 5.0);
        e.command(0, D::kPlay);
        render(e, 4800);
        const double p0 = e.deckState(0).position;
        Stereo out((size_t)(seconds * sr));
        int64_t worst = 0;
        for (size_t off = 0; off < out.l.size(); off += 192) {
            const int n = (int)std::min<size_t>(192, out.l.size() - off);
            const auto t0 = std::chrono::steady_clock::now();
            e.renderAdd(out.l.data() + off, out.r.data() + off, n);
            worst = std::max<int64_t>(worst, std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - t0).count());
        }
        if (advanced) *advanced = e.deckState(0).position - p0;
        if (worstNs) *worstNs = worst;
        return out;
    };
    for (float srcRate : {48000.0f, 44100.0f}) {
        for (double pitch : {0.08, -0.08, 0.04}) {
            double adv = 0;
            const Stereo locked = play(srcRate, 440.0f, pitch, true, 2.0, &adv);
            const Stereo plain = play(srcRate, 440.0f, pitch, false, 2.0);
            const double fl = freqOf(locked.l, 4800, locked.l.size(), sr), fp = freqOf(plain.l, 4800, plain.l.size(), sr);
            CHECK(std::fabs(fl - 440.0) < 440.0 * 0.004, "key lock @%.0f %+.0f%%: pitch kept %.1f Hz (plain %.1f Hz)", srcRate, pitch * 100, fl, fp);
            CHECK(std::fabs(fp - 440.0 * (1 + pitch)) < 3.0, "without key lock the pitch follows the speed (%.1f Hz)", fp);
            CHECK(std::fabs(adv - 2.0 * (1 + pitch)) < 0.01, "key lock keeps the tempo (%.3f s in 2 s)", adv);
            // smoothness on a pure tone: no clicks, amplitude steady
            float env0 = 1e9f, env1 = 0.0f;
            for (size_t w = 4800; w + 480 <= locked.l.size(); w += 480) {
                float pk = 0.0f;
                for (size_t i = w; i < w + 480; ++i) pk = std::max(pk, std::fabs(locked.l[i]));
                env0 = std::min(env0, pk); env1 = std::max(env1, pk);
            }
            CHECK(env1 / env0 < 1.12f && maxStep(locked.l, 4800, locked.l.size()) < 0.06f,
                  "key-locked tone smooth (envelope %.2f..%.2f, max step %.3f)", env0, env1, maxStep(locked.l, 4800, locked.l.size()));
        }
    }
    // transparency at 1.0x: the key-locked read equals the direct read (grains align exactly)
    {
        const Stereo a = play(48000.0f, 440.0f, 0.0, true, 1.0), b = play(48000.0f, 440.0f, 0.0, false, 1.0);
        double err = 0, ref = 0;
        for (size_t i = 4800; i < a.l.size(); ++i) { err += (a.l[i] - b.l[i]) * (a.l[i] - b.l[i]); ref += b.l[i] * b.l[i]; }
        CHECK(10 * std::log10(ref / std::max(err, 1e-12)) > 60.0, "1.0x key lock is transparent (SNR %.1f dB)", 10 * std::log10(ref / std::max(err, 1e-12)));
    }
    // rhythm: a 120 BPM click track at +6 % with key lock: every click once, on time
    {
        DjEngine e;
        fresh(e, sr);
        loadAndCollect(e, 0, clickTrack(sr, 60.0f, 120.0, 0.25, 1000.0f));
        e.setGlobal(D::kCrossfader, -1.0f);
        e.setParam(0, D::kPitch, 0.06f);
        e.setParam(0, D::kKeyLock, 1.0f);
        e.prepare(sr);
        render(e, 480);
        e.command(0, D::kSeek, 0, 10.0);
        e.command(0, D::kPlay);
        render(e, 4800);
        const double p0 = e.deckState(0).position;
        const Stereo out = render(e, (int)(8.0 * sr));
        const auto t = onsets(out.l, sr);
        int expected = 0, worstMs = 0;
        for (double bt = 0.25; bt < 60.0; bt += 0.5) if (bt > p0 + 0.03 && bt < p0 + 8.0 * 1.06 - 0.03) ++expected;
        double worst = 0.0;
        for (double x : t) {
            const double trackT = p0 + x * 1.06;  // where the playhead was when this click came out
            const double k = std::round((trackT - 0.25) / 0.5);
            worst = std::max(worst, std::fabs(trackT - (0.25 + k * 0.5)) / 1.06);
        }
        (void)worstMs;
        CHECK(std::abs((int)t.size() - expected) <= 1, "clicks with key lock: %zu (expected %d, no doubling)", t.size(), expected);
        CHECK(worst < 0.025, "clicks on time with key lock (worst %.1f ms)", worst * 1000.0);
    }
    // jumps are immediate with key lock (hot cue): the new material comes out within 6 ms
    {
        DjEngine e;
        fresh(e, sr);
        std::vector<int16_t> v = sinePcm(sr, 30.0f, 300.0f, 300.0f, 0.5f);
        for (size_t i = (size_t)(20.0 * sr) * 2; i < v.size(); ++i) v[i] = (int16_t)(v[i] / 8);  // quiet after 20 s
        DjTrack* t = DjTrack::fromPcm(v.data(), (int64_t)v.size() / 2, sr);
        loadAndCollect(e, 0, t);
        e.setGlobal(D::kCrossfader, -1.0f);
        e.setParam(0, D::kPitch, 0.05f);
        e.setParam(0, D::kKeyLock, 1.0f);
        e.prepare(sr);
        render(e, 480);
        e.command(0, D::kSeek, 0, 5.0);
        e.command(0, D::kPlay);
        render(e, 9600);
        e.command(0, D::kHotCueSet, 0, 25.0);
        e.command(0, D::kHotCueJump, 0);
        const Stereo out = render(e, 9600);
        float after = 0.0f;
        for (size_t i = 288; i < 9600; ++i) after = std::max(after, std::fabs(out.l[i]));
        CHECK(after < 0.1f, "jump reflected within 6 ms with key lock (peak after %.3f, quiet part 0.0625)", after);
    }
    // scratch bypasses key lock (the platter is direct), and nothing is unstable
    {
        DjEngine e;
        fresh(e, sr);
        loadAndCollect(e, 0, sineTrack(sr, 30.0f, 440.0f));
        e.setParam(0, D::kKeyLock, 1.0f);
        e.setParam(0, D::kPitch, 0.08f);
        e.prepare(sr);
        render(e, 480);
        e.command(0, D::kPlay);
        render(e, 9600);
        e.command(0, D::kJogTouch, 0, 1.0);
        for (int k = 0; k < 20; ++k) { e.command(0, D::kJogMove, 0, (k % 2 ? -0.05 : 0.05)); CHECK(finite(render(e, 960)), "scratch with key lock finite"); }
        e.command(0, D::kJogTouch, 0, 0.0);
        CHECK(finite(render(e, 9600)), "after scratch finite");
    }
    // CPU: worst 192-frame callback with key lock on two decks (host)
    {
        int64_t worstA = 0, worstB = 0;
        play(44100.0f, 440.0f, 0.08, true, 10.0, nullptr, &worstA);
        play(44100.0f, 440.0f, 0.08, false, 10.0, nullptr, &worstB);
        const double budget = 192.0 / sr * 1e9;
        std::printf("    key lock: worst 192-frame callback %.0f us with, %.0f us without (budget %.0f us)\n", worstA / 1000.0, worstB / 1000.0, budget / 1000.0);
        CHECK(worstA < budget * 0.15, "key lock worst callback %.1f%% of the budget (1 deck)", worstA / budget * 100.0);
    }
}

static void testStaleAndPauseAll() {
    DjEngine e;
    fresh(e);
    e.setClockForTest(&fakeClock);
    gNow = 1'000'000'000;
    loadAndCollect(e, 0, sineTrack(48000.0f, 10.0f, 440.0f));
    e.command(0, D::kPlay);  // pressed while no stream renders
    gNow += 2'000'000'000;
    render(e, 4800);
    CHECK(!e.deckState(0).playing && e.staleEvents() >= 1, "a PLAY that waited 2 s is discarded");
    e.command(0, D::kPlay);
    gNow += 1'000'000;
    render(e, 4800);
    CHECK(e.deckState(0).playing, "a fresh PLAY works");
    e.pauseAll();
    gNow += 5'000'000'000;  // even if it is read late, PAUSE always applies
    render(e, 4800);
    CHECK(!e.deckState(0).playing, "pause applies even when late");
    e.setClockForTest(nullptr);
}

static void testFxSlotsAndTempo() {
    // a deck FX slot processes audio; tempo-synced effects follow each deck's own tempo
    auto echoAt = [](float bpm) {
        DjEngine e;
        fresh(e);
        std::vector<int16_t> imp(48000 * 2 * 2, 0);
        imp[2000 * 2] = imp[2000 * 2 + 1] = 30000;
        DjTrack* t = DjTrack::fromPcm(imp.data(), 48000 * 2, 48000.0f);
        e.load(0, t);
        t->release();
        e.setGlobal(D::kCrossfader, -1.0f);
        e.setParam(0, D::kBpm, bpm);
        e.setFx(0, 0, findChainEffect("drum_delay"));
        e.setFxParam(0, 0, 0, 1.0f);   // 1/8
        e.setFxParam(0, 0, 1, 0.0f);   // single echo
        e.setFxParam(0, 0, 3, 20.0f);  // low cut off
        e.setFxParam(0, 0, 4, 0.0f);   // no ping-pong
        e.setFxEnabled(0, 0, true);
        e.command(0, D::kPlay);
        Stereo s = render(e, 48000);
        int best = 0; float bv = 0;
        for (size_t i = 6000; i < s.size(); ++i) if (std::fabs(s.l[i]) > bv) { bv = std::fabs(s.l[i]); best = (int)i; }
        return best;
    };
    const int e100 = echoAt(100.0f), e150 = echoAt(150.0f);
    CHECK(std::abs(e100 - (2000 + 14400)) < 400 && std::abs(e150 - (2000 + 9600)) < 400,
          "deck tempo drives synced FX: 1/8 at 100 BPM -> %d, at 150 BPM -> %d", e100, e150);
}

static void testConcurrencyAndCpu() {
    DjEngine e;
    fresh(e);
    std::atomic<bool> stop{false};
    std::atomic<int> blocks{0};
    bool bad = false;
    std::thread audio([&] {
        std::vector<float> l(192), r(192);
        while (!stop.load()) {
            std::fill(l.begin(), l.end(), 0.0f);
            std::fill(r.begin(), r.end(), 0.0f);
            e.renderAdd(l.data(), r.data(), 192);
            for (int i = 0; i < 192; ++i) if (!std::isfinite(l[i]) || !std::isfinite(r[i])) bad = true;
            blocks.fetch_add(1);
        }
    });
    Random rr(3);
    const auto t0 = std::chrono::steady_clock::now();
    int ops = 0;
    while (std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count() < 3.0) {
        const int deck = ops % 2;
        switch (ops % 8) {
            case 0: if (ops % 32 == 0) loadAndCollect(e, deck, sineTrack(44100.0f, 2.0f, 200.0f + ops % 300)); break;
            case 1: e.command(deck, ops % 3 ? D::kPlay : D::kPause); break;
            case 2: e.setParam(deck, ops % D::kDeckParamCount, rr.bipolar() * 2.0f); break;
            case 3: e.command(deck, D::kSeek, 0, rr.unipolar() * 3.0); break;
            case 4: e.command(deck, D::kJogMove, 0, rr.bipolar() * 0.1); break;
            case 5: e.setFx(ops % 3 == 0 ? D::kTargetMaster : deck, ops % 2, (int)(rr.unipolar() * 74) % 74); break;
            case 6: e.setGlobal(D::kCrossfader, rr.bipolar()); e.command(deck, D::kAutoLoop, 0, 0.25 * (1 + ops % 8)); break;
            case 7: e.collect(); e.command(deck, D::kHotCueJump, ops % 8); break;
        }
        ++ops;
        if (ops % 64 == 0) std::this_thread::sleep_for(std::chrono::microseconds(200));
    }
    stop.store(true);
    audio.join();
    e.collect();
    CHECK(!bad && blocks.load() > 1000, "DJ engine under concurrent control: finite (%d blocks, %d ops)", blocks.load(), ops);
    // CPU: two decks playing with EQ, filter, 2 FX each and 2 master FX
    DjEngine c;
    fresh(c);
    loadAndCollect(c, 0, sineTrack(44100.0f, 30.0f, 330.0f));
    loadAndCollect(c, 1, sineTrack(48000.0f, 30.0f, 550.0f));
    for (int d = 0; d < 2; ++d) {
        c.setParam(d, D::kEqLow, -0.3f);
        c.setParam(d, D::kEqHigh, 0.4f);
        c.setParam(d, D::kFilter, d ? 0.3f : -0.3f);
        c.setParam(d, D::kPitch, 0.04f);
        c.setFx(d, 0, findChainEffect("echo"));
        c.setFx(d, 1, findChainEffect("flanger"));
        c.setFxEnabled(d, 0, true);
        c.setFxEnabled(d, 1, true);
        c.command(d, D::kPlay);
    }
    c.setFx(D::kTargetMaster, 0, findChainEffect("drum_reverb"));
    c.setFx(D::kTargetMaster, 1, findChainEffect("drum_limiter"));
    c.setFxEnabled(D::kTargetMaster, 0, true);
    c.setFxEnabled(D::kTargetMaster, 1, true);
    const auto t1 = std::chrono::steady_clock::now();
    Stereo s = render(c, 48000 * 20);
    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t1).count();
    std::printf("  2 decks + EQ + filter + 4 deck FX + 2 master FX: %.1fx real time\n", 20.0 / secs);
    CHECK(finite(s) && 20.0 / secs > 15.0, "DJ mix faster than 15x real time on host (%.1fx)", 20.0 / secs);
}

static void testSharedComponents() {
    RetireRing ring;
    static int deleted = 0;
    deleted = 0;
    for (int i = 0; i < 10; ++i) CHECK(ring.push(new int(i), [](void* p) { delete static_cast<int*>(p); ++deleted; }), "retire push");
    ring.drain();
    CHECK(deleted == 10 && ring.freeSpace() == RetireRing::kCap - 1, "retire ring drained");
    EventRing<int, 8> ev;
    int pushed = 0;
    while (ev.push(pushed)) ++pushed;
    CHECK(pushed == 7, "event ring capacity");
    int v = -1, got = 0;
    while (ev.pop(v)) CHECK(v == got++, "event order");
    ev.push(1);
    ev.flush();
    CHECK(!ev.pop(v), "flush drops queued events");
}
}  // namespace djtest
