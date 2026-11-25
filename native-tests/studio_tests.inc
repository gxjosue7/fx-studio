// FX Studio — host tests: factory sound packs, beat-synced loops, stem separation, Remix Studio.
#include "../app/src/main/cpp/dsp/LoopPlayer.h"
#include "../app/src/main/cpp/dsp/RemixEngine.h"
#include "../app/src/main/cpp/dsp/SoundFactory.h"
#include "../app/src/main/cpp/dsp/StemSeparator.h"
#include "../app/src/main/cpp/dsp/StudioIo.h"
#include "../app/src/main/cpp/dsp/StudioSelfTest.h"

namespace studiotest {
using D = DjEngine;

static float peakAbs(const std::vector<float>& v) { float m = 0; for (float x : v) m = std::max(m, std::fabs(x)); return m; }

static void testSoundFactory() {
    const float sr = 48000.0f;
    int rendered = 0;
    bool finite = true, levels = true, lengths = true;
    for (int g = 0; g < (int)SoundGenre::Count; ++g)
        for (int t = 0; t < (int)SoundType::Count; ++t) {
            SoundRecipe r;
            r.genre = (SoundGenre)g;
            r.type = (SoundType)t;
            r.bpm = soundGenreBpm(r.genre);
            r.bars = 2;
            r.seed = 1234;
            std::vector<float> out;
            const int frames = renderSound(r, sr, out);
            ++rendered;
            for (float x : out) if (!std::isfinite(x)) finite = false;
            const float pk = peakAbs(out);
            if (!(pk > 0.85f && pk <= 0.8915f)) { levels = false; std::printf("  level %s/%s = %.3f\n", soundGenreId(r.genre), soundTypeId(r.type), pk); }
            const bool loop = r.type == SoundType::DrumLoop || r.type == SoundType::BassLoop || r.type == SoundType::VocalChop || r.type == SoundType::PercLoop;
            if (loop) {
                const int expect = (int)std::lround(2 * 4 * 60.0 / r.bpm * sr);
                if (frames != expect) { lengths = false; std::printf("  length %s/%s %d != %d\n", soundGenreId(r.genre), soundTypeId(r.type), frames, expect); }
            }
        }
    CHECK(rendered == (int)SoundGenre::Count * (int)SoundType::Count, "every genre x type rendered (%d)", rendered);
    CHECK(finite, "all sounds finite");
    CHECK(levels, "all sounds normalised to -1 dBFS and audible");
    CHECK(lengths, "loops exactly bars x 4 beats long");
    // deterministic, and different between genres / variants
    SoundRecipe a; a.genre = SoundGenre::FunkTamborzao; a.type = SoundType::DrumLoop; a.bpm = 130; a.bars = 1; a.seed = 7;
    std::vector<float> x1, x2, x3, x4;
    renderSound(a, sr, x1);
    renderSound(a, sr, x2);
    CHECK(x1 == x2, "same recipe = identical audio");
    SoundRecipe b = a; b.genre = SoundGenre::House; b.bpm = 130;
    renderSound(b, sr, x3);
    SoundRecipe c = a; c.variant = 1;
    renderSound(c, sr, x4);
    auto diff = [](const std::vector<float>& p, const std::vector<float>& q) {
        double d = 0, e = 0; const size_t n = std::min(p.size(), q.size());
        for (size_t i = 0; i < n; ++i) { d += (p[i] - q[i]) * (p[i] - q[i]); e += p[i] * p[i]; }
        return 10 * std::log10(d / (e + 1e-12) + 1e-12);
    };
    CHECK(diff(x1, x3) > -3.0, "genres sound different (%.1f dB)", diff(x1, x3));
    CHECK(diff(x1, x4) > -3.0, "variants sound different (%.1f dB)", diff(x1, x4));
    // drum loops carry their genre's tempo: the beat analysis of 24 s of the loop finds it
    int tempoOk = 0, tested = 0;
    for (int g = 0; g < (int)SoundGenre::Count; ++g) {
        SoundRecipe r; r.genre = (SoundGenre)g; r.type = SoundType::DrumLoop; r.bpm = soundGenreBpm(r.genre); r.bars = 2; r.seed = 5;
        std::vector<float> lp;
        const int frames = renderSound(r, 44100.0f, lp);
        const int reps = (int)std::ceil(24.0 * 44100.0 / frames);
        std::vector<int16_t> pcm((size_t)frames * reps * 2);
        for (int k = 0; k < reps; ++k) for (int i = 0; i < frames * 2; ++i) pcm[(size_t)k * frames * 2 + i] = (int16_t)(lp[(size_t)i] * 32000.0f);
        DjAnalysis an;
        analyzeBeats(pcm.data(), (int64_t)frames * reps, 44100.0f, an);
        ++tested;
        const float e = an.bpm > 0 ? std::min({std::fabs(an.bpm - r.bpm), std::fabs(an.bpm * 2 - r.bpm), std::fabs(an.bpm / 2 - r.bpm)}) : 99.0f;
        const bool syncopated = r.genre == SoundGenre::FunkTamborzao || r.genre == SoundGenre::Trap || r.genre == SoundGenre::Drill;
        if (syncopated) { --tested; std::printf("  %s (syncopated): analysed %.2f BPM, pack metadata %.0f\n", soundGenreId(r.genre), an.bpm, r.bpm); continue; }
        if (e < 0.6f) ++tempoOk;
        else std::printf("  %s: analysed %.2f BPM, rendered at %.0f\n", soundGenreId(r.genre), an.bpm, r.bpm);
    }
    CHECK(tempoOk == tested, "straight drum loops analyse at their tempo (%d/%d, x2/÷2 accepted)", tempoOk, tested);
}

// track of short clicks on every beat (bpm, first beat at 0.5 s)
static DjTrack* clickTrack(float sr, float seconds, float bpm) {
    const int64_t n = (int64_t)(sr * seconds);
    std::vector<int16_t> v((size_t)n * 2, 0);
    const double beat = 60.0 / bpm * sr;
    for (double t = 0.5 * sr; t < n; t += beat)
        for (int i = 0; i < 96 && (int64_t)t + i < n; ++i) {
            const int16_t s = (int16_t)(16000 * std::sin(2 * M_PI * 1000.0 * i / sr) * (1.0 - i / 96.0));
            v[(size_t)((int64_t)t + i) * 2] = v[(size_t)((int64_t)t + i) * 2 + 1] = s;
        }
    return DjTrack::fromPcm(v.data(), n, sr);
}
// loop of `beats` beats with a 3 kHz burst at every beat start, rendered at loopBpm
static LoopPlayer::Loop* burstLoop(float sr, float loopBpm, int beats, float toneHz = 3000.0f, bool burst = true) {
    const int frames = (int)std::lround(beats * 60.0 / loopBpm * sr);
    std::vector<float> st((size_t)frames * 2, 0.0f);
    const double beat = 60.0 / loopBpm * sr;
    for (int i = 0; i < frames; ++i) {
        const double inBeat = std::fmod((double)i, beat);
        const float env = burst ? (inBeat < 0.004 * sr ? 1.0f : 0.0f) : 0.5f;
        st[(size_t)i * 2] = st[(size_t)i * 2 + 1] = env * (float)std::sin(2 * M_PI * toneHz * i / sr);
    }
    return LoopPlayer::makeLoop(st.data(), frames, sr, (float)beats);
}
// onsets (first sample above thr after >= 20 ms of quiet) of a band-limited detector
static std::vector<int> onsets(const std::vector<float>& x, float thr) {
    std::vector<int> o;
    int quiet = 100000;
    for (size_t i = 0; i < x.size(); ++i) {
        if (std::fabs(x[i]) > thr) { if (quiet > 960) o.push_back((int)i); quiet = 0; }
        else ++quiet;
    }
    return o;
}
static std::vector<float> highBand(const std::vector<float>& x, float sr, float hz) {
    Biquad a, b;
    a.set(Biquad::HighPass, sr, hz, 0.7071f);
    b = a;
    std::vector<float> y(x.size());
    for (size_t i = 0; i < x.size(); ++i) y[i] = b.process(a.process(x[i]));
    return y;
}

static void testLoopsOnTheDeckClock() {
    const float sr = 48000.0f;
    DjEngine e;
    djtest::fresh(e, sr);
    e.setGlobal(D::kCrossfader, -1.0f);
    djtest::loadAndCollect(e, 0, clickTrack(sr, 80.0f, 124.0f));
    e.setParam(0, D::kBpm, 124.0f);
    e.setParam(0, D::kFirstBeat, 0.5f);
    e.loops().setLoop(0, burstLoop(sr, 130.0f, 4));  // rendered at 130, must follow the deck's 124
    e.command(0, D::kPlay);
    djtest::render(e, (int)(1.3 * sr));  // deck at ~1.3 s: beat ≈ 1.65
    e.loops().play(0, LoopPlayer::kBar);
    djtest::render(e, 256);
    CHECK(e.loops().state(0).waiting, "quantized start waits for the next bar");
    Stereo s = djtest::render(e, (int)(20 * sr));
    // the loop's 3 kHz bursts vs the deck's own 1 kHz clicks in the same output
    auto lowBand = [&](const std::vector<float>& x) {
        Biquad a, b;
        a.set(Biquad::LowPass, sr, 1400.0f, 0.7071f);
        b = a;
        std::vector<float> y(x.size());
        for (size_t i = 0; i < x.size(); ++i) y[i] = b.process(a.process(x[i]));
        return y;
    };
    auto align = [&](const Stereo& st, double& worstMs, size_t& count, double& firstGapBeats) {
        auto on = onsets(highBand(st.l, sr, 2200.0f), 0.2f);
        auto clicks = onsets(lowBand(st.l), 0.15f);
        worstMs = 0;
        count = on.size();
        firstGapBeats = -1;
        for (int o : on) {
            int best = 1 << 30;
            for (int c : clicks) if (std::abs(c - o) < std::abs(best)) best = c - o;
            worstMs = std::max(worstMs, std::fabs((double)best) / sr * 1000.0);
        }
        if (!on.empty() && !clicks.empty()) firstGapBeats = (double)(on[0] - clicks[0]) / (60.0 / 124.0 * sr);
    };
    double worst, gap;
    size_t count;
    align(s, worst, count, gap);
    CHECK(count >= 38 && worst < 1.0, "every loop beat on a deck beat for 20 s (%zu beats, worst %.3f ms)", count, worst);
    // quantized start: the loop began on a bar line (beat 4 of the grid), i.e. 2-3 deck beats after the request at beat ~1.65
    const double startBeat = 1.3 * sr / (60.0 / 124.0 * sr) - 0.5 * 124.0 / 60.0;
    CHECK(startBeat > 1.5 && startBeat < 1.8, "request at beat %.2f", startBeat);
    {
        DjEngine::DeckState ds = e.deckState(0);
        const double beatNow = (ds.position - 0.5) * 124.0 / 60.0;
        const double loopPhase = e.loops().state(0).phase * 4.0;  // beats into the loop
        double d = std::fmod(beatNow - loopPhase, 4.0);
        if (d < 0) d += 4.0;
        CHECK(std::fabs(d) < 0.01 || std::fabs(d - 4.0) < 0.01, "loop cycle aligned to the bars of the grid (offset %.3f beats)", d);
    }
    // pitch change on the deck: the loop follows (phase-locked)
    e.setParam(0, D::kPitch, 0.06f);
    djtest::render(e, (int)(0.5 * sr));
    Stereo s2 = djtest::render(e, (int)(8 * sr));
    double worst2;
    align(s2, worst2, count, gap);
    CHECK(count >= 15 && worst2 < 1.0, "after +6 %% pitch still on the beats (%zu beats, worst %.3f ms)", count, worst2);
    // stop at the end of the cycle: silence after (deck fader down so only the loop is heard)
    e.setParam(0, D::kFader, 0.0f);
    e.loops().stop(0, true);
    Stereo s3 = djtest::render(e, (int)(3 * sr));
    float late = 0;
    for (size_t i = (size_t)(2.2 * sr); i < s3.size(); ++i) late = std::max(late, std::fabs(s3.r[i]));
    CHECK(late < 1e-4f && !e.loops().state(0).playing, "stopped at the end of the loop (%.5f)", late);
    e.setParam(0, D::kFader, 1.0f);
    // free start without a clock: immediate
    e.command(0, D::kPause);
    djtest::render(e, 4800);
    e.loops().play(0, LoopPlayer::kBar);
    Stereo s4 = djtest::render(e, (int)(0.2 * sr));
    auto on4 = onsets(highBand(s4.l, sr, 2200.0f), 0.2f);
    CHECK(!on4.empty() && on4[0] < 0.02 * sr, "no clock: starts at once (%d)", on4.empty() ? -1 : on4[0]);
    e.loops().stop(0, false);
    djtest::render(e, 4800);
    CHECK(!e.loops().state(0).playing, "immediate stop");
    // pause-all stops loops too
    e.loops().play(0, LoopPlayer::kFree);
    djtest::render(e, 4800);
    e.pauseAll();
    djtest::render(e, 4800);
    CHECK(!e.loops().state(0).playing, "pause all stops the loops");
}

static void testLoopKeyLockAndClicks() {
    const float sr = 48000.0f;
    // a steady 440 Hz loop rendered at 120 BPM, deck at 140 BPM
    auto run = [&](bool keyLock) {
        DjEngine e;
        djtest::fresh(e, sr);
        e.setGlobal(D::kCrossfader, -1.0f);
        djtest::loadAndCollect(e, 0, djtest::sineTrack(sr, 30.0f, 50.0f, 0.001f));
        e.setParam(0, D::kBpm, 140.0f);
        e.setParam(0, D::kFirstBeat, 0.0f);
        e.setParam(0, D::kFader, 0.0f);
        e.loops().setLoop(1, burstLoop(sr, 120.0f, 4, 440.0f, false));
        e.loops().setKeyLock(1, keyLock);
        e.command(0, D::kPlay);
        djtest::render(e, 4800);
        e.loops().play(1, LoopPlayer::kFree);
        djtest::render(e, (int)(0.5 * sr));
        Stereo s = djtest::render(e, (int)(2 * sr));
        return djtest::freqOf(s.l, 0, s.size(), sr);
    };
    const double fNo = run(false), fKl = run(true);
    CHECK(std::fabs(fNo / 440.0 - 140.0 / 120.0) < 0.01, "without key lock the loop pitch follows the tempo (%.1f Hz)", fNo);
    CHECK(std::fabs(fKl / 440.0 - 1.0) < 0.01, "with key lock the loop keeps its pitch (%.1f Hz)", fKl);
    // start / stop fades: no step much larger than the sine's own
    LoopPlayer lp;
    lp.prepare(sr);
    lp.setLoop(0, burstLoop(sr, 120.0f, 4, 440.0f, false));
    std::vector<float> l(4800, 0.0f), r(4800, 0.0f);
    lp.render(l.data(), r.data(), 4800, false, 0, 0);
    lp.play(0, LoopPlayer::kFree);
    std::vector<float> l2(9600, 0.0f), r2(9600, 0.0f);
    lp.render(l2.data(), r2.data(), 4800, false, 0, 0);
    lp.stop(0, false);
    lp.render(l2.data() + 4800, r2.data() + 4800, 4800, false, 0, 0);
    const float natural = 0.5f * kTwoPi * 440.0f / sr;
    CHECK(djtest::maxStep(l2, 0, l2.size()) < natural * 1.3f, "loop start/stop fades are click-free");
    CHECK(std::fabs(l2[9599]) < 1e-6f, "silent after the stop");
}

// --------------------------------------------------------------------------- stems
struct Mix { std::vector<int16_t> mix; std::vector<float> src[4]; };  // src: interleaved float per stem
static Mix stemTestMix(float sr, float seconds) {
    const int64_t n = (int64_t)(sr * seconds);
    Mix m;
    m.mix.resize((size_t)n * 2);
    for (auto& s : m.src) s.assign((size_t)n * 2, 0.0f);
    uint32_t rng = 3;
    auto noise = [&] { rng = rng * 1664525u + 1013904223u; return (float)(rng >> 8) / 8388608.0f - 1.0f; };
    const double beat = 60.0 / 120.0;
    double phV = 0, phB = 0;
    for (int64_t i = 0; i < n; ++i) {
        const double t = (double)i / sr;
        // drums: kick + hats, centred, broadband transients
        const double kt = std::fmod(t, beat), ht = std::fmod(t + beat / 2, beat);
        const float drum = 0.45f * (float)(std::exp(-kt * 30) * std::sin(2 * M_PI * (55 + 90 * std::exp(-kt * 50)) * kt)) +
                           0.25f * (float)std::exp(-ht * 80) * noise();
        // bass: sustained 55 / 73 Hz sine, centred
        const double bf = (int)(t / (2 * beat)) % 2 ? 73.4 : 55.0;
        phB += bf / sr;
        const float bass = 0.3f * (float)std::sin(2 * M_PI * phB);
        // "vocal": harmonic tone 330 Hz with vibrato, centred
        phV += 330.0 * (1.0 + 0.01 * std::sin(2 * M_PI * 5 * t)) / sr;
        float voc = 0;
        for (int h = 1; h <= 6; ++h) voc += 0.12f / h * (float)std::sin(2 * M_PI * phV * h);
        // "other": chord pad, left and right in opposite phase (side), 520/660 Hz
        const float pad = 0.12f * (float)(std::sin(2 * M_PI * 523.25 * t) + std::sin(2 * M_PI * 659.26 * t));
        const float L[4] = {voc, drum, bass, pad}, R[4] = {voc, drum, bass, -pad};
        float ml = 0, mr = 0;
        for (int k = 0; k < 4; ++k) { m.src[k][(size_t)i * 2] = L[k]; m.src[k][(size_t)i * 2 + 1] = R[k]; ml += L[k]; mr += R[k]; }
        m.mix[(size_t)i * 2] = (int16_t)std::lround(std::max(-1.0f, std::min(1.0f, ml)) * 32767.0f);
        m.mix[(size_t)i * 2 + 1] = (int16_t)std::lround(std::max(-1.0f, std::min(1.0f, mr)) * 32767.0f);
    }
    return m;
}

static void testStemSeparation() {
    const float sr = 44100.0f;
    Mix m = stemTestMix(sr, 20.0f);
    const int64_t n = (int64_t)m.mix.size() / 2;
    std::vector<int16_t> out[4];
    std::atomic<float> prog{0};
    const auto t0 = std::chrono::steady_clock::now();
    const bool ok = separateStems(m.mix.data(), n, sr, [&](int st, const int16_t* p, int fr) {
        out[st].insert(out[st].end(), p, p + fr * 2);
        return true;
    }, &prog);
    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    CHECK(ok && prog.load() == 1.0f, "separation completed");
    bool sizes = true;
    for (auto& o : out) sizes = sizes && (int64_t)o.size() == n * 2;
    CHECK(sizes, "every stem has the length of the track");
    if (!sizes) return;
    // the four stems add back to the mix (int16 rounding of 4 stems: <= 2 LSB)
    int worst = 0;
    for (size_t i = 0; i < m.mix.size(); ++i) {
        const int sum = out[0][i] + out[1][i] + out[2][i] + out[3][i];
        worst = std::max(worst, std::abs(sum - m.mix[i]));
    }
    CHECK(worst <= 3, "stems sum back to the original (max error %d LSB)", worst);
    // separation quality: SDR of each stem against its true source (skip the first second)
    const char* names[4] = {"vocals", "drums", "bass", "other"};
    double sdr[4];
    for (int k = 0; k < 4; ++k) {
        double es = 0, ee = 0;
        for (size_t i = (size_t)sr * 2; i < m.mix.size(); ++i) {
            const double ref = m.src[k][i], est = out[k][i] / 32767.0;
            es += ref * ref;
            ee += (est - ref) * (est - ref);
        }
        sdr[k] = 10 * std::log10(es / (ee + 1e-12));
    }
    std::printf("  SDR vocals %.1f dB, drums %.1f dB, bass %.1f dB, other %.1f dB; 20 s separated in %.2f s (%.0fx real time)\n",
                sdr[0], sdr[1], sdr[2], sdr[3], secs, 20.0 / secs);
    for (int k = 0; k < 4; ++k) CHECK(sdr[k] > 2.5, "%s stem SDR > 2.5 dB (%.1f)", names[k], sdr[k]);
    std::atomic<bool> cancel{true};
    CHECK(!separateStems(m.mix.data(), n, sr, [](int, const int16_t*, int) { return true; }, nullptr, &cancel), "cancel stops the separation");
    CHECK(!separateStems(m.mix.data(), n, sr, [](int, const int16_t*, int) { return false; }), "a failing sink (disk full) stops it");
}

static void testRemixEngine() {
    const float sr = 48000.0f;
    Mix m = stemTestMix(sr, 12.0f);
    const int64_t n = (int64_t)m.mix.size() / 2;
    std::vector<int16_t> st[4];
    separateStems(m.mix.data(), n, sr, [&](int s, const int16_t* p, int fr) { st[s].insert(st[s].end(), p, p + fr * 2); return true; });
    DjTrack* mix = DjTrack::fromPcm(m.mix.data(), n, sr);
    DjTrack* stems[4];
    for (int k = 0; k < 4; ++k) stems[k] = DjTrack::fromPcm(st[k].data(), n, sr);
    RemixEngine e;
    e.prepare(sr);
    e.load(mix, stems);
    mix->release();
    for (auto* s : stems) s->release();
    e.setGrid(120.0f, 0.0);
    auto render = [&](int frames) {
        Stereo s((size_t)frames);
        for (int off = 0; off < frames; off += 192) e.renderAdd(s.l.data() + off, s.r.data() + off, std::min(192, frames - off));
        return s;
    };
    render(256);
    CHECK(e.state().loaded && e.state().stems && !e.state().playing, "loaded, paused");
    e.play(true);
    Stereo a = render((int)(2 * sr));
    // all stems on at the original tempo = the original mix (after the 5 ms start ramp)
    float err = 0;
    for (size_t i = (size_t)(0.2 * sr); i < a.size(); ++i) err = std::max(err, std::fabs(a.l[i] - m.mix[i * 2] / 32768.0f));
    CHECK(err < 4.0f / 32768.0f * 4.0f, "all stems = the original mix (%.6f)", err);
    double beat, bpf;
    CHECK(e.beatClock(beat, bpf) && std::fabs(beat - 2.0 * 120.0 / 60.0) < 0.02 && std::fabs(bpf - 2.0 / sr) < 1e-9, "beat clock from the grid");
    // solo bass: low band only
    e.setSolo(kStemBass, true);
    render(4800);
    Stereo b = render((int)sr);
    CHECK(djtest::tone(b.l, 0, b.size(), 330.0f, sr) < 0.01 && (djtest::tone(b.l, 0, b.size(), 55.0f, sr) + djtest::tone(b.l, 0, b.size(), 73.4f, sr)) > 0.1,
          "solo bass: the vocal tone is gone, the bass stays");
    e.setSolo(kStemBass, false);
    // mute drums (drum replacement): the hi-hats drop by more than 12 dB
    auto hiRms = [&](const Stereo& x) { auto h = highBand(x.l, sr, 6000.0f); return rmsDb(h.data(), h.size()); };
    Stereo full = render((int)sr);
    e.setMute(kStemDrums, true);
    render(4800);
    Stereo c = render((int)sr);
    CHECK(hiRms(full) - hiRms(c) > 12.0, "drums muted: hi-hat band down %.1f dB", hiRms(full) - hiRms(c));
    e.setMute(kStemDrums, false);
    // tempo: target 150 from 120 = 1.25x; key lock keeps the vocal pitch
    e.setTargetBpm(150.0f);
    e.setSolo(kStemVocals, true);
    const double p0 = e.state().position;
    render(4800);
    Stereo d = render((int)sr);
    const double adv = e.state().position - p0;
    CHECK(std::fabs(adv / (1.1) - 1.25) < 0.01, "1.25x speed (%.3f s per 1.1 s)", adv);
    CHECK(djtest::tone(d.l, 0, d.size(), 412.5f, sr) > djtest::tone(d.l, 0, d.size(), 330.0f, sr), "no key lock: pitch rises with the tempo");
    e.setKeyLock(true);
    render(9600);
    Stereo k = render((int)sr);
    CHECK(djtest::tone(k.l, 0, k.size(), 330.0f, sr) > 4 * djtest::tone(k.l, 0, k.size(), 412.5f, sr), "key lock: vocal stays at 330 Hz");
    CHECK(e.beatClock(beat, bpf) && std::fabs(bpf - 2.0 / sr * 1.25) < 1e-9, "beat clock follows the new tempo");
    e.setSolo(kStemVocals, false);
    // CPU: 4 stems + key lock + 4 FX slots
    for (int s2 = 0; s2 < 4; ++s2) {
        const int idx = findChainEffect(s2 == 0 ? "echo" : s2 == 1 ? "dj_filter" : s2 == 2 ? "reverb_hall" : "flanger");
        if (idx >= 0) { e.setFx(s2, idx); e.setFxEnabled(s2, true); }
    }
    e.seek(0.5);
    render(4800);
    const auto t0 = std::chrono::steady_clock::now();
    double worstUs = 0;
    const int block = 192, blocks = (int)(8 * sr / block);
    std::vector<float> l(block), r(block);
    for (int i = 0; i < blocks; ++i) {
        std::fill(l.begin(), l.end(), 0.0f); std::fill(r.begin(), r.end(), 0.0f);
        const auto b0 = std::chrono::steady_clock::now();
        e.renderAdd(l.data(), r.data(), block);
        worstUs = std::max(worstUs, std::chrono::duration<double, std::micro>(std::chrono::steady_clock::now() - b0).count());
        if (!e.state().playing) { e.seek(0.5); e.play(true); }
    }
    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    std::printf("  remix 4 stems + key lock + 4 FX: %.1fx real time, worst 192-frame block %.0f us\n", 8.0 / secs, worstUs);
    CHECK(8.0 / secs > 8.0, "remix with key lock and FX runs > 8x real time on the host");
    e.collect();
}

static void testStudioFiles() {
    const float sr = 44100.0f;
    Mix m = stemTestMix(sr, 6.0f);
    const int64_t n = (int64_t)m.mix.size() / 2;
    char dir[] = "/tmp/fxstudio_XXXXXX";
    CHECK(mkdtemp(dir) != nullptr, "temp dir");
    const std::string base = dir;
    // WAV writer: header + data size
    const std::string wav = base + "/a.wav";
    CHECK(writeWav16(wav.c_str(), m.mix.data(), n, 2, (int)sr), "wav written");
    {
        std::ifstream f(wav, std::ios::binary | std::ios::ate);
        CHECK((int64_t)f.tellg() == 44 + n * 4, "wav size = header + PCM");
        f.seekg(0);
        char h[12];
        f.read(h, 12);
        CHECK(std::memcmp(h, "RIFF", 4) == 0 && std::memcmp(h + 8, "WAVE", 4) == 0, "RIFF/WAVE header");
    }
    CHECK(!writeWav16("/nonexistent_dir/x.wav", m.mix.data(), n, 2, (int)sr), "unwritable path reported");
    // separation straight into 4 playable cache files
    DjTrack* mix = DjTrack::fromPcm(m.mix.data(), n, sr);
    std::string paths[4];
    const char* pp[4];
    for (int k = 0; k < 4; ++k) { paths[k] = base + "/s" + std::to_string(k) + ".pcm"; pp[k] = paths[k].c_str(); }
    std::atomic<float> prog{0};
    CHECK(separateToFiles(mix, pp, &prog, nullptr), "separated to files");
    DjTrack* st[4];
    bool opened = true;
    for (int k = 0; k < 4; ++k) { st[k] = DjTrack::open(pp[k]); opened = opened && st[k] && st[k]->complete() && st[k]->available() == n; }
    CHECK(opened, "4 complete stem caches re-open");
    if (opened) {
        int worst = 0;
        for (int64_t i = 0; i < n * 2; ++i) worst = std::max(worst, std::abs(st[0]->pcm()[i] + st[1]->pcm()[i] + st[2]->pcm()[i] + st[3]->pcm()[i] - m.mix[(size_t)i]));
        CHECK(worst <= 3, "stem files sum to the mix (%d LSB)", worst);
        const float gains[4] = {0.0f, 1.0f, 0.0f, 0.0f};
        const std::string mw = base + "/mix.wav";
        CHECK(mixStemsToWav(mw.c_str(), st, gains), "stem mix exported");
        std::ifstream f(mw, std::ios::binary);
        std::vector<char> b((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
        bool same = (int64_t)b.size() == 44 + n * 4;
        for (int64_t i = 0; same && i < n * 2; i += 997) { int16_t v; std::memcpy(&v, b.data() + 44 + i * 2, 2); same = v == st[1]->pcm()[i]; }
        CHECK(same, "drums-only export = the drum stem");
        for (auto* t : st) t->release();
    }
    std::atomic<bool> cancel{true};
    CHECK(!separateToFiles(mix, pp, nullptr, &cancel), "cancelled separation fails");
    std::ifstream gone(pp[0]);
    CHECK(!gone.good(), "cancelled separation removes the partial files");
    mix->release();
}

static void testStudioSelfTest() {
    StudioSelfTestResult r;
    runStudioSelfTest(r);
    std::printf("  self-test: cue isolation %.1f dB, key %d (expected %d) in %.0f ms, stems %.1fx real time (sum err %d LSB),\n"
                "             remix %.1fx real time worst %.0f us, loop phase %.2f ms, %d sounds (%d bad) in %.0f ms, total %.0f ms\n",
                r.cueIsolationDb, r.keyFound, r.keyExpected, r.keyMs, r.stemRealtime, r.stemSumErrorLsb, r.remixRealtime, r.remixWorstUs,
                r.loopPhaseErrorMs, r.soundsRendered, r.soundsBad, r.soundsMs, r.elapsedMs);
    CHECK(r.cueIsolationDb < -60.0, "cue bus isolated from the master deck");
    CHECK(r.keyFound == r.keyExpected, "self-test key found");
    CHECK(r.stemSumErrorLsb <= 3 && r.stemRealtime > 2.0, "self-test stems exact and fast enough");
    CHECK(r.remixRealtime > 4.0, "self-test remix real-time margin");
    CHECK(r.loopPhaseErrorMs < 1.0, "self-test loop phase (%.3f ms)", r.loopPhaseErrorMs);
    CHECK(r.soundsBad == 0 && r.soundsRendered == (int)SoundGenre::Count * (int)SoundType::Count, "self-test sounds");
    std::printf("  self-test 1.5: %d sound FX (%d bad) in %.0f ms, sampler 16 voices worst %.0f us, brake %d, echo out %d\n",
                r.sfxRendered, r.sfxBad, r.sfxRenderMs, r.sfxWorstUs, r.brakeOk, r.echoOutOk);
    CHECK(r.sfxBad == 0 && r.sfxRendered >= 60, "self-test sound FX");
    CHECK(r.brakeOk && r.echoOutOk, "self-test brake and echo out");
}

// Harder, more realistic mix: a sung melody (syllables, 5–6 % vibrato, note changes, breath noise),
// a CENTRED sustained keyboard (the case that defeats "centre = voice"), drums and bass.
static Mix realisticMix(float sr, float seconds) {
    const int64_t n = (int64_t)(sr * seconds);
    Mix m;
    m.mix.resize((size_t)n * 2);
    for (auto& s : m.src) s.assign((size_t)n * 2, 0.0f);
    uint32_t rng = 9;
    auto noise = [&] { rng = rng * 1664525u + 1013904223u; return (float)(rng >> 8) / 8388608.0f - 1.0f; };
    const double beat = 60.0 / 124.0;
    const double notes[8] = {220.0, 246.9, 261.6, 293.7, 261.6, 246.9, 220.0, 196.0};
    double phV = 0, phB = 0, phK[3] = {};
    Biquad vf[2];
    vf[0].set(Biquad::BandPass, sr, 700.0f, 2.0f);
    vf[1].set(Biquad::BandPass, sr, 1200.0f, 3.0f);
    for (int64_t i = 0; i < n; ++i) {
        const double t = (double)i / sr;
        const double kt = std::fmod(t, beat), st = std::fmod(t + beat / 2, beat), sn = std::fmod(t + beat, 2 * beat);
        const float drum = 0.5f * (float)(std::exp(-kt * 28) * std::sin(2 * M_PI * (50 + 100 * std::exp(-kt * 45)) * kt)) +
                           0.2f * (float)std::exp(-st * 70) * noise() + 0.3f * (float)std::exp(-sn * 25) * noise() * (sn < 0.2 ? 1.0f : 0.0f);
        phB += (t - std::floor(t / (4 * beat)) * 4 * beat < 2 * beat ? 55.0 : 65.4) / sr;
        const float bass = 0.32f * (float)std::sin(2 * M_PI * phB);
        // sung line: one syllable per beat (80 % on), vibrato 6 % at 5.5 Hz, glide between notes
        const int note = (int)(t / beat) % 8;
        const double syl = std::fmod(t, beat) / beat;
        const float env = syl < 0.8 ? (float)(std::min(1.0, syl / 0.05) * std::min(1.0, (0.8 - syl) / 0.1)) : 0.0f;
        phV += notes[note] * (1.0 + 0.06 * std::sin(2 * M_PI * 5.5 * t)) / sr;
        float g = (float)(2.0 * (phV - std::floor(phV)) - 1.0) + 0.1f * noise();
        float voc = (vf[0].process(g) * 0.9f + vf[1].process(g) * 0.5f) * env * 0.5f;
        // centred sustained keyboard chord (A minor) + a stereo pad
        float keys = 0;
        const double kf[3] = {220.0 * 2, 261.6 * 2, 329.6 * 2};
        for (int k = 0; k < 3; ++k) { phK[k] += kf[k] / sr; keys += 0.06f * (float)(std::sin(2 * M_PI * phK[k]) + 0.4 * std::sin(4 * M_PI * phK[k])); }
        const float pad = 0.05f * (float)std::sin(2 * M_PI * 392.0 * t);
        const float L[4] = {voc, drum, bass, keys + pad}, R[4] = {voc, drum, bass, keys - pad};
        float ml = 0, mr = 0;
        for (int k = 0; k < 4; ++k) { m.src[k][(size_t)i * 2] = L[k]; m.src[k][(size_t)i * 2 + 1] = R[k]; ml += L[k]; mr += R[k]; }
        m.mix[(size_t)i * 2] = (int16_t)std::lround(std::max(-1.0f, std::min(1.0f, ml)) * 32767.0f);
        m.mix[(size_t)i * 2 + 1] = (int16_t)std::lround(std::max(-1.0f, std::min(1.0f, mr)) * 32767.0f);
    }
    return m;
}

static void testStemSeparationRealistic() {
    const float sr = 44100.0f;
    Mix m = realisticMix(sr, 20.0f);
    const int64_t n = (int64_t)m.mix.size() / 2;
    std::vector<int16_t> out[4];
    separateStems(m.mix.data(), n, sr, [&](int st, const int16_t* p, int fr) { out[st].insert(out[st].end(), p, p + fr * 2); return true; });
    const char* names[4] = {"vocals", "drums", "bass", "other"};
    double sdr[4];
    for (int k = 0; k < 4; ++k) {
        double es = 0, ee = 0;
        for (size_t i = (size_t)sr * 2; i < m.mix.size(); ++i) { const double ref = m.src[k][i], est = out[k][i] / 32767.0; es += ref * ref; ee += (est - ref) * (est - ref); }
        sdr[k] = 10 * std::log10(es / (ee + 1e-12));
    }
    // what the user hears: muting a stem must remove most of that source from the mix
    auto removedDb = [&](int k) {
        double before = 0, after = 0;
        for (size_t i = (size_t)sr * 2; i < m.mix.size(); ++i) {
            const double res = m.src[k][i] - out[k][i] / 32767.0;  // what of source k is left after muting its stem
            before += (double)m.src[k][i] * m.src[k][i];
            after += res * res;
        }
        return 10 * std::log10(before / (after + 1e-12));
    };
    std::printf("  realistic: SDR vocals %.1f, drums %.1f, bass %.1f, other %.1f dB; muting removes vocals %.1f, drums %.1f, bass %.1f dB\n",
                sdr[0], sdr[1], sdr[2], sdr[3], removedDb(0), removedDb(1), removedDb(2));
    if (std::getenv("FX_DIAG")) for (int src = 0; src < 4; ++src) {
        double e = 0, p[4] = {};
        for (size_t i = (size_t)sr * 2; i < m.mix.size(); ++i) { e += (double)m.src[src][i] * m.src[src][i]; for (int k = 0; k < 4; ++k) p[k] += m.src[src][i] * (out[k][i] / 32767.0); }
        std::printf("  %s goes to: vocals %.2f drums %.2f bass %.2f other %.2f\n", names[src], p[0] / e, p[1] / e, p[2] / e, p[3] / e);
    }
    // 1.5.0 (one-stage HPSS) measured here: vocals 0.6 dB, drums -1.0 dB — muting a stem barely changed anything
    for (int k = 0; k < 4; ++k) CHECK(sdr[k] > 2.5, "realistic %s SDR > 2.5 dB (%.1f)", names[k], sdr[k]);
    CHECK(removedDb(0) > 4.5, "muting VOCAL removes the sung line by > 4.5 dB (%.1f)", removedDb(0));
    CHECK(removedDb(1) > 2.5, "muting DRUMS removes the drums by > 2.5 dB (%.1f)", removedDb(1));
    CHECK(removedDb(2) > 10.0, "muting BASS removes the bass by > 10 dB (%.1f)", removedDb(2));
}

}  // namespace studiotest
