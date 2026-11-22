// FX Studio — host tests for the DJ engine (included by dsp_tests.cpp).
#include <unistd.h>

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
