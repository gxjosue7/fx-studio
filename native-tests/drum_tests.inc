// FX Studio — host tests for the drum engine (included by dsp_tests.cpp).
#include "../app/src/main/cpp/dsp/DrumEffects.h"
#include "../app/src/main/cpp/dsp/DrumEngine.h"
#include "../app/src/main/cpp/dsp/DrumSynth.h"

namespace drumtest {

using E = DrumEngine;

static Stereo render(DrumEngine& e, int frames, int block = 192) {
    Stereo s((size_t)frames);
    for (int off = 0; off < frames; off += block) {
        const int n = std::min(block, frames - off);
        e.renderAdd(s.l.data() + off, s.r.data() + off, n);
    }
    return s;
}
static float peakOf(const Stereo& s, size_t a = 0, size_t b = (size_t)-1) {
    float p = 0;
    b = std::min(b, s.size());
    for (size_t i = a; i < b; ++i) p = std::max(p, std::max(std::fabs(s.l[i]), std::fabs(s.r[i])));
    return p;
}
static bool finite(const Stereo& s) {
    for (size_t i = 0; i < s.size(); ++i) if (!std::isfinite(s.l[i]) || !std::isfinite(s.r[i])) return false;
    return true;
}
static double energy(const std::vector<float>& x, size_t a, size_t b) {
    double e = 0;
    b = std::min(b, x.size());
    for (size_t i = a; i < b; ++i) e += (double)x[i] * x[i];
    return e;
}
// Onsets: first sample above thr after at least `gap` samples below thr*0.5.
static std::vector<int> onsets(const std::vector<float>& x, float thr, int gap) {
    std::vector<int> o;
    int quiet = gap;
    for (size_t i = 0; i < x.size(); ++i) {
        const float a = std::fabs(x[i]);
        if (a > thr) {
            if (quiet >= gap) o.push_back((int)i);
            quiet = 0;
        } else if (a < thr * 0.5f) {
            ++quiet;
        }
    }
    return o;
}
// Envelope-based onset detection for dense material (rolls): 1 ms RMS rises.
static std::vector<int> envOnsets(const std::vector<float>& x, float sr, float riseDb = 6.0f) {
    const int w = std::max(16, (int)(0.001f * sr));
    std::vector<float> env;
    for (size_t i = 0; i + (size_t)w <= x.size(); i += (size_t)w) env.push_back((float)rmsDb(x.data() + i, (size_t)w));
    std::vector<int> o;
    int hold = 0;
    for (size_t k = 0; k < env.size(); ++k) {
        if (hold > 0) { --hold; continue; }
        const float base = k >= 2 ? std::min(env[k - 2], env[k - 1]) : k == 1 ? env[0] : -300.0f;
        if (env[k] > -60.0f && env[k] - base > riseDb) { o.push_back((int)(k * (size_t)w)); hold = 8; }
    }
    return o;
}

static void freshEngine(DrumEngine& e, float sr) {
    for (int p = 0; p < E::kMaxPads; ++p) e.setPadSound(p, -1);
    e.prepare(sr);
    e.setGlobal(E::kReverbReturn, 0.0f);
}

// Spectral + temporal fingerprint for identity checks.
struct Print { std::vector<float> bands, env; };
static Print fingerprint(const Stereo& s, float sr) {
    Print p;
    Fft fft;
    const int N = 2048;
    fft.prepare(N);
    std::vector<float> acc(N / 2, 0.0f), re(N), im(N);
    const size_t span = std::min(s.size(), (size_t)(0.6f * sr));
    for (size_t off = 0; off + N <= span + N; off += N / 2) {
        for (int i = 0; i < N; ++i) {
            const size_t k = off + (size_t)i;
            const float w = 0.5f - 0.5f * std::cos(kTwoPi * (float)i / (float)(N - 1));
            re[(size_t)i] = k < s.size() ? s.l[k] * w : 0.0f;
            im[(size_t)i] = 0.0f;
        }
        fft.transform(re.data(), im.data(), false);
        for (int b = 0; b < N / 2; ++b) acc[(size_t)b] += re[(size_t)b] * re[(size_t)b] + im[(size_t)b] * im[(size_t)b];
        if (off > span) break;
    }
    const int nb = 24;
    float mx = -300.0f;
    for (int b = 0; b < nb; ++b) {
        const float f0 = 30.0f * std::pow(20000.0f / 30.0f, (float)b / nb), f1 = 30.0f * std::pow(20000.0f / 30.0f, (float)(b + 1) / nb);
        const int k0 = std::max(1, (int)(f0 / sr * N)), k1 = std::max(k0 + 1, (int)(f1 / sr * N));
        double e = 1e-20;
        for (int k = k0; k < k1 && k < N / 2; ++k) e += acc[(size_t)k];
        const float db = (float)(10.0 * std::log10(e / (k1 - k0)));
        p.bands.push_back(db);
        mx = std::max(mx, db);
    }
    for (auto& b : p.bands) b = std::max(-60.0f, b - mx);
    const int w = (int)(0.02f * sr);
    float emx = -300.0f;
    for (int k = 0; k < 100; ++k) {
        const size_t a = (size_t)k * (size_t)w;
        const float db = a + (size_t)w <= s.size() ? (float)rmsDb(s.l.data() + a, (size_t)w) : -120.0f;
        p.env.push_back(db);
        emx = std::max(emx, db);
    }
    for (auto& v : p.env) v = std::max(-60.0f, v - emx);
    return p;
}
static float distance(const Print& a, const Print& b) {
    double d1 = 0, d2 = 0;
    for (size_t i = 0; i < a.bands.size(); ++i) d1 += (a.bands[i] - b.bands[i]) * (a.bands[i] - b.bands[i]);
    for (size_t i = 0; i < a.env.size(); ++i) d2 += (a.env[i] - b.env[i]) * (a.env[i] - b.env[i]);
    return (float)(std::sqrt(d1 / a.bands.size()) + 0.5 * std::sqrt(d2 / a.env.size()));
}

static Stereo hitSound(DrumEngine& e, int sound, float seconds, float vel = 1.0f, int pad = 0) {
    e.stopAll();  // previous tails must not overlap the measured hit
    render(e, (int)(0.04f * e.sampleRate()));
    e.setPadSound(pad, sound);
    e.trigger(pad, vel);
    return render(e, (int)(seconds * e.sampleRate()));
}

// ---------------------------------------------------------------------------------------------
static void testInstruments() {
    const auto& reg = drumRegistry();
    CHECK(reg.size() == 45, "45 instruments, got %zu", reg.size());
    int perGroup[(int)DrumGroup::Count] = {};
    std::set<std::string> ids, names;
    for (const auto& r : reg) {
        ++perGroup[(int)r.group];
        ids.insert(r.id);
        names.insert(r.name);
    }
    CHECK(ids.size() == reg.size() && names.size() == reg.size(), "unique ids/names");
    const int want[] = {6, 6, 5, 5, 4, 10, 9};
    for (int g = 0; g < (int)DrumGroup::Count; ++g) CHECK(perGroup[g] == want[g], "group %s: %d instruments (want %d)", drumGroupId(g), perGroup[g], want[g]);
    const char* required[] = {"kick_deep", "kick_punch", "kick_hard", "kick_electronic", "kick_sub", "kick_acoustic",
                              "snare_acoustic", "snare_electronic", "snare_deep", "snare_clap", "snare_tight", "snare_distorted",
                              "hat_closed", "hat_open", "hat_pedal", "hat_tight", "hat_electronic",
                              "crash", "ride", "splash", "china", "reverse_cymbal",
                              "tom_low", "tom_mid", "tom_high", "tom_electronic",
                              "clap", "snap", "rimshot", "cowbell", "shaker", "tambourine", "conga", "bongo", "woodblock", "triangle",
                              "drum_fill", "snare_roll", "kick_roll", "tom_fill", "reverse_drum", "impact", "transition", "electronic_hit", "glitch_perc"};
    for (const char* id : required) CHECK(findDrum(id) >= 0, "instrument %s present", id);

    // Every instrument renders, is finite, audible, peaks at a sane level and (one-shots) ends.
    DrumEngine e;
    for (float sr : {44100.0f, 48000.0f, 96000.0f}) {
        freshEngine(e, sr);
        for (size_t i = 0; i < reg.size(); ++i) {
            const auto& r = reg[i];
            const float secs = r.phrase != DrumPhrase::None ? 3.5f : std::max(2.5f, r.length + 0.5f);
            Stereo s = hitSound(e, (int)i, secs);
            const float pk = peakOf(s);
            CHECK(finite(s), "%s @%g finite", r.id, sr);
            CHECK(pk > 0.15f && pk < 1.5f, "%s @%g peak %.3f", r.id, sr, pk);
            const std::string id = r.id;
            if (id == "kick_sub" || id == "impact" || id == "triangle" || r.group == DrumGroup::Cymbal || r.phrase != DrumPhrase::None) continue;
            // tail: last 0.3 s must be silent (one-shot ended)
            const size_t n = s.size();
            CHECK(peakOf(s, n - (size_t)(0.3f * sr), n) < 2e-3f, "%s @%g ends (tail %.4f)", r.id, sr, peakOf(s, n - (size_t)(0.3f * sr), n));
            e.stopAll();
            render(e, (int)(0.06f * sr));
        }
    }
    // Long sounds also end eventually
    freshEngine(e, 48000.0f);
    for (const char* id : {"kick_sub", "crash", "ride", "china", "triangle", "impact"}) {
        Stereo s = hitSound(e, findDrum(id), 9.0f);
        CHECK(peakOf(s, s.size() - 9600, s.size()) < 2e-3f, "%s decays within 9 s", id);
        CHECK(e.activeVoices() == 0, "%s voice released (%d active)", id, e.activeVoices());
    }
}

static void testDistinct() {
    const auto& reg = drumRegistry();
    DrumEngine e;
    freshEngine(e, 48000.0f);
    std::vector<Print> prints;
    for (size_t i = 0; i < reg.size(); ++i) {
        Stereo s = hitSound(e, (int)i, 2.5f);
        prints.push_back(fingerprint(s, 48000.0f));
        e.stopAll();
        render(e, 4800);
    }
    float minD = 1e9f;
    int ma = -1, mb = -1;
    int close = 0;
    for (size_t a = 0; a < prints.size(); ++a)
        for (size_t b = a + 1; b < prints.size(); ++b) {
            const float d = distance(prints[a], prints[b]);
            if (d < minD) { minD = d; ma = (int)a; mb = (int)b; }
            if (d < 3.0f) { ++close; std::printf("  close pair: %s / %s  d=%.2f\n", reg[a].id, reg[b].id, d); }
        }
    std::printf("  closest pair: %s / %s  distance %.2f dB\n", reg[(size_t)ma].id, reg[(size_t)mb].id, minD);
    CHECK(close == 0, "every pair of the 45 instruments differs by >= 3 dB (spectrum + envelope); %d close pairs", close);
}

static void testPadParams() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    const int tom = findDrum("tom_mid");
    auto zeroCross = [](const Stereo& s, size_t a, size_t b) {
        int z = 0;
        for (size_t i = a + 1; i < b; ++i) if ((s.l[i - 1] < 0) != (s.l[i] < 0)) ++z;
        return z;
    };
    Stereo base = hitSound(e, tom, 0.5f);
    e.setPadParam(0, E::kPitch, 12.0f);
    Stereo up = hitSound(e, tom, 0.5f);
    e.setPadParam(0, E::kPitch, 0.0f);
    const int z0 = zeroCross(base, 2400, 9600), z1 = zeroCross(up, 2400, 9600);
    CHECK(z1 > z0 * 1.7 && z1 < z0 * 2.4, "pitch +12 st doubles frequency (%d -> %d crossings)", z0, z1);

    e.setPadParam(0, E::kDecay, 0.3f);
    Stereo shortD = hitSound(e, tom, 0.5f);
    e.setPadParam(0, E::kDecay, 1.0f);
    CHECK(energy(shortD.l, 4800, 24000) < 0.3 * energy(base.l, 4800, 24000), "decay 0.3x shortens the sound");

    e.setPadParam(0, E::kVolume, -12.0f);
    Stereo quiet = hitSound(e, tom, 0.5f);
    e.setPadParam(0, E::kVolume, 0.0f);
    const float ratio = peakOf(quiet) / peakOf(base);
    CHECK(std::fabs(gainToDb(ratio) + 12.0f) < 0.6f, "volume -12 dB -> %.2f dB", gainToDb(ratio));

    e.setPadParam(0, E::kPan, -1.0f);
    Stereo left = hitSound(e, tom, 0.3f);
    e.setPadParam(0, E::kPan, 0.0f);
    CHECK(energy(left.r, 0, left.size()) < 1e-6 * energy(left.l, 0, left.size()) + 1e-12, "pan hard left");

    const int snare = findDrum("snare_acoustic");
    Stereo bright = hitSound(e, snare, 0.3f);
    e.setPadParam(0, E::kTone, -0.9f);
    Stereo dark = hitSound(e, snare, 0.3f);
    e.setPadParam(0, E::kTone, 0.0f);
    CHECK(zeroCross(dark, 0, 9600) < 0.6 * zeroCross(bright, 0, 9600), "tone -0.9 darkens (%d vs %d crossings)",
          zeroCross(dark, 0, 9600), zeroCross(bright, 0, 9600));

    e.setPadParam(0, E::kVelSens, 1.0f);
    Stereo soft = hitSound(e, snare, 0.3f, 0.3f);
    Stereo loud = hitSound(e, snare, 0.3f, 1.0f);
    e.setPadParam(0, E::kVelSens, 0.0f);
    Stereo flat = hitSound(e, snare, 0.3f, 0.3f);
    e.setPadParam(0, E::kVelSens, 0.7f);
    CHECK(peakOf(soft) < 0.4f * peakOf(loud), "velocity sensitivity: soft hit quieter (%.3f vs %.3f)", peakOf(soft), peakOf(loud));
    const double rf = rmsDb(flat.l.data(), 4800), rl = rmsDb(loud.l.data(), 4800);
    CHECK(std::fabs(rf - rl) < 1.0, "velocity sensitivity 0: level independent of velocity (%.2f vs %.2f dB)", rf, rl);

    e.setPadParam(0, E::kAttack, 50.0f);
    Stereo slow = hitSound(e, snare, 0.3f);
    e.setPadParam(0, E::kAttack, 0.0f);
    CHECK(peakOf(slow, 0, 240) < 0.2f * peakOf(bright, 0, 240), "attack 50 ms softens the first 5 ms");
}

static void testModesChoke() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    // choke: closed hat cuts the open hat
    const int open = findDrum("hat_open"), closed = findDrum("hat_closed");
    e.setPadSound(0, open);
    e.setPadSound(1, closed);
    e.setPadParam(0, E::kChoke, 1);
    e.setPadParam(1, E::kChoke, 1);
    e.trigger(0, 1.0f);
    Stereo a = render(e, 4800);
    e.trigger(1, 1.0f);
    Stereo b = render(e, 19200);
    // after 30 ms only the (short) closed hat may remain, and it decays fast
    CHECK(peakOf(b, 9600, 19200) < 0.005f, "open hat choked by closed hat (%.4f)", peakOf(b, 9600, 19200));
    e.setPadParam(0, E::kChoke, 0);
    e.setPadParam(1, E::kChoke, 0);
    e.trigger(0, 1.0f);
    render(e, 4800);
    e.trigger(1, 1.0f);
    Stereo c = render(e, 19200);
    CHECK(peakOf(c, 9600, 19200) > 0.02f, "without choke group the open hat keeps ringing (%.4f)", peakOf(c, 9600, 19200));
    e.stopAll();
    render(e, 4800);

    // gate mode: release cuts within 20 ms
    const int crash = findDrum("crash");
    e.setPadSound(2, crash);
    e.setPadParam(2, E::kMode, E::kGate);
    e.trigger(2, 1.0f);
    render(e, 9600);
    e.release(2);
    Stereo g = render(e, 4800);
    CHECK(peakOf(g, 1200, 4800) < 1e-4f, "gate release silences in 25 ms (%.5f)", peakOf(g, 1200, 4800));

    // repeat (toggle): first press starts a 1/16 repeat, second press stops it
    const int rim = findDrum("rimshot");
    e.setPadSound(3, rim);
    e.setPadParam(3, E::kMode, E::kRepeat);
    e.setPadParam(3, E::kRepeatDiv, 3);  // 1/16 at 120 = 6000 samples
    e.setGlobal(E::kBpm, 120);
    const uint32_t r0 = e.triggerCount(3);
    e.trigger(3, 1.0f);
    Stereo r = render(e, 48000);
    const uint32_t hitsRep = e.triggerCount(3) - r0;
    auto on = onsets(r.l, 0.02f, 1500);
    CHECK(hitsRep == 8, "repeat: %u hits in 1 s at 1/16 (expect 8)", hitsRep);
    if (on.size() >= 3) CHECK(std::abs((on[2] - on[1]) - 6000) <= 3, "repeat spacing 6000 samples (%d)", on[2] - on[1]);
    e.trigger(3, 1.0f);  // toggle off
    render(e, 9600);
    Stereo r2 = render(e, 24000);
    CHECK(peakOf(r2) < 1e-3f, "repeat toggled off");
    // retrigger: repeats while held
    e.setPadParam(3, E::kMode, E::kRetrigger);
    e.trigger(3, 1.0f);
    const uint32_t h0 = e.triggerCount(3);
    Stereo h = render(e, 24000);
    e.release(3);
    render(e, 9600);
    const uint32_t h1 = e.triggerCount(3);
    Stereo h2 = render(e, 24000);
    CHECK(h1 - h0 >= 4, "retrigger repeats while held (%u)", h1 - h0);
    CHECK(e.triggerCount(3) == h1, "no hits after release");
    CHECK(peakOf(h2) < 1e-3f, "retrigger stops on release");
    e.setPadParam(3, E::kMode, E::kOneShot);

    // polyphony: 40 simultaneous hits on 40 pads -> finite, bounded voices
    for (int p = 0; p < 40; ++p) { e.setPadSound(p, p % 36); e.setPadParam(p, E::kChoke, 0); e.setPadParam(p, E::kMode, 0); }
    for (int p = 0; p < 40; ++p) e.trigger(p, 1.0f);
    Stereo m = render(e, 4800);
    CHECK(finite(m), "40 simultaneous hits finite");
    CHECK(e.activeVoices() <= E::kVoices, "voice pool bounded (%d)", e.activeVoices());
    CHECK(peakOf(m) > 0.5f, "simultaneous hits audible");
    // fast roll on one pad: per-pad polyphony respected, no crash
    for (int k = 0; k < 200; ++k) { e.trigger(0, 1.0f); render(e, 64); }
    CHECK(e.activeVoices() <= E::kVoices, "rapid retrigger bounded");
}

static void testSequencer() {
    for (float sr : {44100.0f, 48000.0f, 96000.0f}) {
        DrumEngine e;
        freshEngine(e, sr);
        const int rim = findDrum("rimshot");
        e.setPadSound(0, rim);
        e.setPadParam(0, E::kVelSens, 0.0f);
        e.setGlobal(E::kBpm, 120);
        e.setGlobal(E::kSteps, 16);
        for (int s = 0; s < 16; s += 4) e.setStep(0, s, 127);
        render(e, 1000);  // engine running before play
        e.setGlobal(E::kPlaying, 1);
        Stereo s = render(e, (int)(4.2f * sr), 177);
        const double step = sr * 60.0 / 120.0 / 4.0;
        auto on = onsets(s.l, 0.02f, (int)(step * 2));
        CHECK(on.size() == 9, "sr %g: 9 quarter hits in 4.2 s (got %zu)", sr, on.size());
        double worst = 0;
        for (size_t k = 0; k < on.size(); ++k) worst = std::max(worst, std::fabs(on[k] - k * step * 4.0));
        CHECK(worst <= 3.0, "sr %g: sample-accurate steps (worst error %.1f samples)", sr, worst);
        int cur = e.currentStep();
        CHECK(cur >= 0 && cur < 16, "current step published (%d)", cur);
        e.setGlobal(E::kPlaying, 0);
        render(e, 2000);
        CHECK(e.currentStep() == -1, "stop resets current step");
    }
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    const int rim = findDrum("rimshot");
    e.setPadSound(0, rim);
    e.setPadParam(0, E::kVelSens, 0.0f);
    for (int s = 0; s < 16; ++s) e.setStep(0, s, 127);
    // BPM change while playing
    e.setGlobal(E::kBpm, 120);
    e.setGlobal(E::kPlaying, 1);
    Stereo a = render(e, 48000);
    e.setGlobal(E::kBpm, 150);
    Stereo b = render(e, 48000);
    auto ob = onsets(b.l, 0.02f, 1500);
    double mean = 0;
    for (size_t k = 2; k < ob.size(); ++k) mean += ob[k] - ob[k - 1];
    mean /= std::max<size_t>(1, ob.size() - 2);
    CHECK(std::fabs(mean - 4800.0) < 2.0, "BPM 150: 1/16 = %.1f samples (want 4800)", mean);
    e.setGlobal(E::kPlaying, 0);
    render(e, 1000);
    // swing: odd steps delayed by swing * 0.5 step
    e.setGlobal(E::kBpm, 120);
    e.setGlobal(E::kSwing, 0.5f);
    e.setGlobal(E::kPlaying, 1);
    Stereo sw = render(e, 48000);
    auto os = onsets(sw.l, 0.02f, 1500);
    CHECK(os.size() >= 6, "swing hits (%zu)", os.size());
    if (os.size() >= 3) {
        const int even = os[2] - os[1], odd = os[1] - os[0];
        CHECK(std::abs(odd - 7500) <= 3 && std::abs(even - 4500) <= 3, "swing 50%%: 7500/4500 split (got %d/%d)", odd, even);
    }
    e.setGlobal(E::kSwing, 0.0f);
    e.setGlobal(E::kPlaying, 0);
    render(e, 1000);
    // mute / solo
    e.setPadSound(1, findDrum("kick_punch"));
    for (int s = 0; s < 16; ++s) e.setStep(1, s, 127);
    e.setTrackMute(0, true);
    e.setTrackSolo(1, false);
    uint32_t a0 = e.triggerCount(0), b0 = e.triggerCount(1);
    e.setGlobal(E::kPlaying, 1);
    Stereo mu = render(e, 24000);
    CHECK(e.triggerCount(0) == a0 && e.triggerCount(1) - b0 == 4, "mute: muted track silent, other plays (%u, %u)", e.triggerCount(0) - a0, e.triggerCount(1) - b0);
    e.setGlobal(E::kPlaying, 0);
    render(e, 9600);
    e.setTrackMute(0, false);
    e.setTrackSolo(0, true);
    a0 = e.triggerCount(0); b0 = e.triggerCount(1);
    e.setGlobal(E::kPlaying, 1);
    Stereo so = render(e, 24000);
    CHECK(e.triggerCount(0) - a0 == 4 && e.triggerCount(1) == b0, "solo: only the solo track plays (%u, %u)", e.triggerCount(0) - a0, e.triggerCount(1) - b0);
    e.setGlobal(E::kPlaying, 0);
    render(e, 9600);
    e.setTrackSolo(0, false);
    (void)mu; (void)so;
    // loop off: plays 16 steps once then stops
    e.clearPattern();
    e.setStep(0, 0, 127);
    e.setGlobal(E::kLoop, 0);
    e.setGlobal(E::kPlaying, 1);
    a0 = e.triggerCount(0);
    Stereo lo = render(e, 48000 * 3);
    CHECK(e.triggerCount(0) - a0 == 1, "loop off: pattern played once (%u)", e.triggerCount(0) - a0);
    CHECK(e.global(E::kPlaying) < 0.5f && !e.playing(), "loop off: sequencer stops itself");
    e.setGlobal(E::kLoop, 1);
    // 32 steps: hit at step 16 lands at 2 s (120 BPM)
    e.clearPattern();
    e.setStep(0, 16, 127);
    e.setGlobal(E::kSteps, 32);
    e.setGlobal(E::kPlaying, 1);
    Stereo t32 = render(e, 48000 * 3);
    auto o32 = onsets(t32.l, 0.02f, 6000);
    CHECK(o32.size() == 1 && std::abs(o32[0] - 96000) <= 3, "32-step pattern: step 16 at 96000 (got %d)", o32.empty() ? -1 : o32[0]);
    e.setGlobal(E::kPlaying, 0);
    e.setGlobal(E::kSteps, 16);
    render(e, 2000);
    // recording with quantisation
    e.clearPattern();
    e.setGlobal(E::kRecord, 1);
    e.setGlobal(E::kQuantize, 0);
    e.setGlobal(E::kPlaying, 1);
    const uint32_t v0 = e.patternVersion();
    render(e, 6000 * 4 + 900);  // just after step 4 (+900 samples)
    e.trigger(0, 0.8f);
    render(e, 6000 * 2 + 4500);  // 4500 samples into step 6 -> nearest step 7 (early hit)
    e.trigger(0, 1.0f);
    render(e, 2000);
    e.setGlobal(E::kRecord, 0);
    e.setGlobal(E::kPlaying, 0);
    render(e, 1000);
    CHECK(e.stepValue(0, 4) > 0 && e.stepValue(0, 7) > 0, "recorded hits quantised to steps 4 and 7 (%d, %d)", e.stepValue(0, 4), e.stepValue(0, 7));
    int others = 0;
    for (int s = 0; s < 16; ++s) if (s != 4 && s != 7 && e.stepValue(0, s) > 0) ++others;
    CHECK(others == 0, "no stray recorded steps");
    CHECK(e.patternVersion() != v0, "pattern version bumped by recording");
}

static void testNoteFxAndPhrases() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    e.setGlobal(E::kBpm, 120);
    const int rim = findDrum("rimshot");
    e.setPadSound(0, rim);
    e.setPadParam(0, E::kVelSens, 0.0f);
    struct C { int fx; float amt; int rate; int want; const char* name; };
    const C cases[] = {{E::kFxDouble, 0.5f, 3, 2, "double"}, {E::kFxTriple, 0.5f, 3, 3, "triple"},
                       {E::kFxRoll, 0.0f, 3, 3, "roll(3)"}, {E::kFxRoll, 1.0f, 3, 16, "roll(16)"}, {E::kFxEcho, 0.3f, 1, 4, "echo(3)"}};
    for (const auto& c : cases) {
        e.setPadParam(0, E::kNoteFx, (float)c.fx);
        e.setPadParam(0, E::kNoteAmount, c.amt);
        e.setPadParam(0, E::kNoteRate, (float)c.rate);
        const uint32_t t0 = e.triggerCount(0);
        e.trigger(0, 1.0f);
        Stereo s = render(e, 48000 * 5);
        const uint32_t got = e.triggerCount(0) - t0;
        CHECK((int)got == c.want, "note fx %s: %u hits (want %d)", c.name, got, c.want);
        auto eo = envOnsets(s.l, 48000.0f, 4.0f);
        CHECK((int)eo.size() >= std::min(c.want, 3), "note fx %s audible as separate hits (%zu)", c.name, eo.size());
        e.stopAll();
        render(e, 4800);
    }
    e.setPadParam(0, E::kNoteFx, 0);
    // echo velocities decay
    e.setPadParam(0, E::kNoteFx, E::kFxEcho);
    e.setPadParam(0, E::kVelSens, 1.0f);
    e.setPadParam(0, E::kNoteAmount, 0.4f);
    e.setPadParam(0, E::kNoteRate, 1);
    e.trigger(0, 1.0f);
    Stereo ec = render(e, 48000 * 2);
    auto oe = onsets(ec.l, 0.01f, 1500);
    e.setPadParam(0, E::kVelSens, 0.0f);
    if (oe.size() >= 3) CHECK(peakOf(ec, (size_t)oe[2], (size_t)oe[2] + 2000) < peakOf(ec, (size_t)oe[0], (size_t)oe[0] + 2000) * 0.6f, "echo repeats decay");
    e.setPadParam(0, E::kNoteFx, 0);
    e.stopAll();
    render(e, 4800);
    // phrase instruments: several hits in time
    for (const char* id : {"snare_roll", "kick_roll", "tom_fill", "drum_fill"}) {
        e.setPadSound(1, findDrum(id));
        e.trigger(1, 1.0f);
        Stereo s = render(e, 48000 * 3);
        const size_t n = envOnsets(s.l, sr).size();
        CHECK(n >= 6, "%s plays a phrase (%zu onsets)", id, n);
        CHECK(finite(s), "%s finite", id);
        e.stopAll();
        render(e, 4800);
    }
    // performance FX use the kit's pads
    e.setPadSound(0, findDrum("kick_punch"));
    e.setPadSound(1, findDrum("snare_acoustic"));
    e.setPadSound(2, findDrum("hat_closed"));
    e.setPadSound(3, findDrum("tom_high"));
    e.setPadSound(4, findDrum("tom_mid"));
    e.setPadSound(5, findDrum("tom_low"));
    for (int a = 0; a < E::kPerfCount; ++a) {
        const int pad = a == 0 ? 1 : a == 1 ? 0 : a == 2 ? 2 : 1;
        const uint32_t before = e.triggerCount(pad);
        e.perform(a, 1.0f);
        Stereo s = render(e, 48000 * 3);
        const uint32_t after = e.triggerCount(pad);
        CHECK(after - before >= 4, "perform %d triggers the kit pad (%u hits)", a, after - before);
        CHECK(finite(s) && peakOf(s) > 0.1f, "perform %d audible", a);
        e.stopAll();
        render(e, 4800);
    }
    // perform aligned to the sequencer grid
    e.clearPattern();
    e.setGlobal(E::kPlaying, 1);
    render(e, 3000);  // half a step in
    e.perform(E::kPerfSnareRoll, 1.0f);
    Stereo g = render(e, 12000);
    auto og = onsets(g.l, 0.02f, 1000);
    CHECK(!og.empty() && std::abs(og[0] - 3000) <= 3, "performance roll starts on the next 1/16 (%d)", og.empty() ? -1 : og[0]);
    e.setGlobal(E::kPlaying, 0);
    e.stopAll();
    render(e, 4800);
    // random percussion (inside a playing sequence) generates hits on percussion pads only
    e.setPadSound(6, findDrum("conga"));
    e.setPadSound(7, findDrum("shaker"));
    e.clearPattern();
    e.setGlobal(E::kRandomPerc, 1.0f);
    const uint32_t p6 = e.triggerCount(6) + e.triggerCount(7), k0 = e.triggerCount(0);
    e.setGlobal(E::kPlaying, 1);
    render(e, 48000 * 4);
    e.setGlobal(E::kPlaying, 0);
    e.setGlobal(E::kRandomPerc, 0.0f);
    CHECK(e.triggerCount(6) + e.triggerCount(7) - p6 >= 5, "random percussion triggers percussion pads");
    CHECK(e.triggerCount(0) == k0, "random percussion leaves non-percussion pads alone");
}

// Drum loop used to exercise effects: kick/snare/hat at 120 BPM.
static Stereo drumLoop(float sr, float seconds) {
    DrumEngine e;
    freshEngine(e, sr);
    e.setPadSound(0, findDrum("kick_punch"));
    e.setPadSound(1, findDrum("snare_acoustic"));
    e.setPadSound(2, findDrum("hat_closed"));
    for (int s = 0; s < 16; ++s) {
        if (s % 4 == 0) e.setStep(0, s, 120);
        if (s % 8 == 4) e.setStep(1, s, 110);
        e.setStep(2, s, s % 2 ? 60 : 100);
    }
    e.setGlobal(E::kPlaying, 1);
    return render(e, (int)(seconds * sr));
}

static void testDrumEffects() {
    const auto& d = drumOnlyEffects();
    CHECK(d.size() == 14, "14 new drum effects (%zu)", d.size());
    CHECK(chainEffectCount() == 74, "74 chain effects (%d)", chainEffectCount());
    CHECK(drumFxLibrary().size() == 22, "22 effects in the drum library");
    for (const auto& l : drumFxLibrary()) CHECK(findChainEffect(l.id) >= 0, "library effect %s exists", l.id);
    const int base = (int)effectRegistry().size();
    for (float sr : {44100.0f, 48000.0f, 96000.0f}) {
        Stereo loop = drumLoop(sr, 3.0f);
        for (size_t i = 0; i < d.size(); ++i) {
            auto fx = d[i].create();
            fx->prepare(sr, 256);
            for (size_t k = 0; k < d[i].params.size(); ++k) fx->setParam((int)k, d[i].params[k].def);
            fx->resetAll();
            fx->onActivate();
            Stereo s = loop;
            runEffect(*fx, s);
            CHECK(finite(s), "%s @%g finite", d[i].id, sr);
            double diff = 0;
            for (size_t k = 0; k < s.size(); ++k) diff += std::fabs(s.l[k] - loop.l[k]) + std::fabs(s.r[k] - loop.r[k]);
            CHECK(diff / s.size() > 1e-4, "%s @%g changes the signal (%.2e)", d[i].id, sr, diff / s.size());
            CHECK(peakOf(s) < 8.0f, "%s @%g bounded (%.2f)", d[i].id, sr, peakOf(s));
            // extremes
            auto fx2 = d[i].create();
            fx2->prepare(sr, 256);
            for (size_t k = 0; k < d[i].params.size(); ++k) fx2->setParam((int)k, (k % 2) ? d[i].params[k].max : d[i].params[k].min);
            fx2->resetAll();
            fx2->onActivate();
            Stereo x = loop;
            runEffect(*fx2, x, 97);
            CHECK(finite(x), "%s @%g extreme params finite", d[i].id, sr);
        }
    }
    (void)base;
    const float sr = 48000.0f;
    Stereo loop = drumLoop(sr, 3.0f);
    auto run = [&](const char* id, std::initializer_list<std::pair<const char*, float>> ps, Stereo in) {
        const int ci = findChainEffect(id);
        const EffectInfo* info = chainEffect(ci);
        auto fx = info->create();
        fx->prepare(sr, 256);
        for (size_t k = 0; k < info->params.size(); ++k) fx->setParam((int)k, info->params[k].def);
        for (auto& p : ps) for (size_t k = 0; k < info->params.size(); ++k) if (std::strcmp(info->params[k].id, p.first) == 0) fx->setParam((int)k, p.second);
        fx->resetAll();
        fx->onActivate();
        runEffect(*fx, in);
        return in;
    };
    auto crest = [](const Stereo& s) {
        double e = 0; float p = 0;
        for (size_t i = 0; i < s.size(); ++i) { e += s.l[i] * s.l[i]; p = std::max(p, std::fabs(s.l[i])); }
        return 20.0 * std::log10(p / std::sqrt(e / s.size() + 1e-20));
    };
    const double c0 = crest(loop);
    (void)c0;
    {
        // loud (-6 dBFS) and soft (-26 dBFS) tone: compression shrinks the 20 dB level difference
        Stereo two(sr * 2);
        for (size_t i = 0; i < two.size(); ++i) two.l[i] = two.r[i] = (i < two.size() / 2 ? 0.5f : 0.05f) * std::sin(kTwoPi * 200.0f * (float)i / sr);
        Stereo c = run("drum_comp", {{"threshold", -30}, {"ratio", 8}, {"attack", 1}, {"release", 50}, {"makeup", 0}}, two);
        const double dLoud = rmsDb(c.l.data() + 24000, 24000), dSoft = rmsDb(c.l.data() + 72000, 24000);
        CHECK(dLoud - dSoft < 6.0 && dLoud - dSoft > 1.0, "compressor 8:1 reduces 20 dB to %.1f dB", dLoud - dSoft);
        CHECK(dLoud < rmsDb(two.l.data() + 24000, 24000) - 10.0, "compressor reduces the loud part");
    }
    Stereo lim = run("drum_limiter", {{"input", 12}, {"ceiling", -6}}, loop);
    CHECK(peakOf(lim) <= dbToGain(-6.0f) + 1e-4f, "limiter ceiling respected (%.4f)", peakOf(lim));
    {
        // one snare hit: attack-to-body ratio goes up with attack+, down with attack-/sustain+
        DrumEngine de;
        freshEngine(de, sr);
        Stereo sn = hitSound(de, findDrum("snare_acoustic"), 0.5f);
        auto ratio = [&](const Stereo& x) { return 20.0 * std::log10(peakOf(x, 0, 960) / (peakOf(x, 4800, 12000) + 1e-9)); };
        const double r0 = ratio(sn);
        const double rp = ratio(run("transient", {{"attack", 1.0f}, {"sustain", -1.0f}}, sn));
        const double rm = ratio(run("transient", {{"attack", -1.0f}, {"sustain", 1.0f}}, sn));
        std::printf("  transient: dry %.1f dB, sharpen %.1f dB, soften %.1f dB\n", r0, rp, rm);
        CHECK(rp > r0 + 4.0, "transient shaper sharpens the attack");
        CHECK(rm < r0 - 4.0, "transient shaper softens the attack");
    }
    CHECK(peakOf(run("soft_clip", {{"drive", 18}, {"ceiling", -6}}, loop)) <= dbToGain(-6.0f) * 1.01f, "soft clipper ceiling");
    CHECK(peakOf(run("hard_clip", {{"drive", 18}, {"ceiling", -6}}, loop)) <= dbToGain(-6.0f) * 1.01f, "hard clipper ceiling");
    {
        // 0.1 s bursts every 0.5 s over a -50 dB noise floor
        Stereo noisy(sr * 2);
        Random rr(5);
        for (size_t i = 0; i < noisy.size(); ++i) {
            const bool burst = (i % 24000) < 4800;
            const float v = (burst ? 0.5f * std::sin(0.07f * (float)i) : 0.0f) + 0.003f * rr.bipolar();
            noisy.l[i] = noisy.r[i] = v;
        }
        Stereo gated = run("drum_gate", {{"threshold", -30}, {"release", 20}, {"hold", 10}}, noisy);
        double before = 0, after = 0, bin = 0, bout = 0;
        for (size_t i = 0; i < noisy.size(); ++i) {
            const size_t ph = i % 24000;
            if (ph > 8000) { before += noisy.l[i] * noisy.l[i]; after += gated.l[i] * gated.l[i]; }
            if (ph > 500 && ph < 4300) { bin += noisy.l[i] * noisy.l[i]; bout += gated.l[i] * gated.l[i]; }
        }
        CHECK(after < before * 0.01, "gate removes the noise floor between hits (%.2e -> %.2e)", before, after);
        CHECK(bout > bin * 0.95, "gate keeps the hits");
    }
    Stereo par = run("parallel_comp", {{"blend", 1.0f}}, loop);
    CHECK(rmsDb(par.l.data(), par.size()) > rmsDb(loop.l.data(), loop.size()) + 1.0, "parallel compression adds body");
    Stereo spread = run("stereo_spread", {{"width", 2.0f}, {"haas", 15}}, loop);
    double side = 0;
    for (size_t i = 0; i < spread.size(); ++i) side += (spread.l[i] - spread.r[i]) * (spread.l[i] - spread.r[i]);
    CHECK(side > 1e-3, "stereo spread creates side signal from mono drums (%.3e)", side);
    // beat repeat: after the capture (1/16 = 6000 samples), output repeats with period 6000
    {
        Stereo br = run("beat_repeat", {{"division", 2}, {"gate", 1.0f}, {"decay", 0.0f}}, loop);
        double err = 0, ref = 0;
        for (size_t i = 12000; i < 36000; ++i) { err += std::fabs(br.l[i] - br.l[i - 6000]); ref += std::fabs(br.l[i]); }
        CHECK(err < ref * 0.05, "beat repeat loops one 1/16 at 120 BPM (err %.3f)", err / std::max(1e-9, ref));
    }
    // drum delay: echo exactly one 1/8 (12000 samples) after an impulse
    {
        Stereo imp(48000);
        imp.l[100] = imp.r[100] = 1.0f;
        Stereo dd = run("drum_delay", {{"division", 1}, {"feedback", 0.0f}, {"ping_pong", 0}, {"mix", 0.5f}, {"tone", 16000}, {"low_cut", 20}}, imp);
        int best = 0; float bv = 0;
        for (size_t i = 1000; i < dd.size(); ++i) if (std::fabs(dd.l[i]) > bv) { bv = std::fabs(dd.l[i]); best = (int)i; }
        CHECK(std::abs(best - 12100) <= 3, "drum delay 1/8 at 120 BPM (echo at %d)", best);
    }
    // pitch drop: zero crossings fall over time
    {
        Stereo sine = sineInput(sr, 1.0f, 440.0f);
        Stereo pd = run("pitch_bend", {{"direction", 0}, {"semis", 12}, {"time", 300}, {"curve", 0}}, sine);
        int z0 = 0, z1 = 0;
        for (size_t i = 4801; i < 9600; ++i) if ((pd.l[i - 1] < 0) != (pd.l[i] < 0)) ++z0;
        for (size_t i = 38401; i < 43200; ++i) if ((pd.l[i - 1] < 0) != (pd.l[i] < 0)) ++z1;
        CHECK(z1 < 88 * 0.6 && z1 > 88 * 0.4, "pitch drop -12 st halves the pitch (%d crossings, dry 88)", z1);
        (void)z0;
        Stereo pr = run("pitch_bend", {{"direction", 1}, {"semis", 12}, {"time", 300}}, sine);
        int r1 = 0;
        for (size_t i = 38401; i < 43200; ++i) if ((pr.l[i - 1] < 0) != (pr.l[i] < 0)) ++r1;
        CHECK(r1 > 88 * 1.7, "pitch rise +12 st doubles the pitch (%d)", r1);
    }
    // filter sweep (LP up over 1 bar): later part brighter than the start
    {
        Stereo noise(sr * 2);
        Random rr(9);
        for (size_t i = 0; i < noise.size(); ++i) noise.l[i] = noise.r[i] = 0.3f * rr.bipolar();
        Stereo fs = run("filter_sweep", {{"type", 0}, {"period", 1}, {"shape", 0}, {"min", 200}, {"max", 12000}}, noise);
        int za = 0, zb = 0;
        for (size_t i = 1; i < 9600; ++i) if ((fs.l[i - 1] < 0) != (fs.l[i] < 0)) ++za;
        for (size_t i = 86401; i < 96000; ++i) if ((fs.l[i - 1] < 0) != (fs.l[i] < 0)) ++zb;
        CHECK(zb > za * 3, "filter sweep opens over the bar (%d -> %d)", za, zb);
    }
    // drum reverb adds a tail; gated reverb tail is cut
    {
        Stereo imp(48000 * 2);
        for (int i = 0; i < 200; ++i) imp.l[(size_t)i] = imp.r[(size_t)i] = 0.8f * std::sin(0.3f * i);
        Stereo hall = run("drum_reverb", {{"type", 2}, {"decay", 3.0f}, {"mix", 0.5f}}, imp);
        Stereo gated = run("drum_reverb", {{"type", 3}, {"size", 0.2f}, {"mix", 0.5f}}, imp);
        CHECK(peakOf(hall, 24000, 48000) > 1e-3f, "drum reverb tail");
        CHECK(peakOf(gated, 24000, 48000) < peakOf(hall, 24000, 48000) * 0.05f, "gated reverb cuts the tail");
    }
}

static void testSlotsSendsStop() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    const int snare = findDrum("snare_acoustic");
    e.setPadSound(0, snare);
    e.setPadParam(0, E::kVelSens, 0.0f);
    Stereo dry = hitSound(e, snare, 0.5f);
    // a disabled effect is bit-transparent
    e.setSlotEffect(0, 0, findChainEffect("bitcrusher"));
    e.setSlotEffect(E::kTargetGroup + (int)DrumGroup::Snare, 0, findChainEffect("drum_comp"));
    e.setSlotEffect(E::kTargetMaster, 0, findChainEffect("drum_limiter"));
    const int cow = findDrum("cowbell");  // fully deterministic (no noise): bit-exact comparisons
    Stereo dryCow = hitSound(e, cow, 0.5f);
    Stereo off = hitSound(e, cow, 0.5f);
    double d0 = 0;
    for (size_t i = 0; i < dryCow.size(); ++i) d0 = std::max(d0, (double)std::fabs(dryCow.l[i] - off.l[i]));
    CHECK(d0 < 1e-6, "disabled slots leave the signal untouched (%.2e)", d0);
    // pad slot: bitcrusher with 3 bits
    e.setSlotParam(0, 0, 0, 3.0f);
    e.setSlotEnabled(0, 0, true);
    render(e, 4800);
    Stereo crushed = hitSound(e, snare, 0.5f);
    std::set<float> levels;
    for (size_t i = 0; i < 4800; ++i) levels.insert(std::round(crushed.l[i] * 1e4f));
    CHECK(levels.size() < 40, "pad chain bitcrusher active (%zu distinct levels)", levels.size());
    e.setSlotEnabled(0, 0, false);
    // group bus compressor
    e.setSlotParam(E::kTargetGroup + (int)DrumGroup::Snare, 0, 0, -35.0f);
    e.setSlotParam(E::kTargetGroup + (int)DrumGroup::Snare, 0, 1, 20.0f);
    e.setSlotParam(E::kTargetGroup + (int)DrumGroup::Snare, 0, 4, 0.0f);
    e.setSlotEnabled(E::kTargetGroup + (int)DrumGroup::Snare, 0, true);
    render(e, 4800);
    Stereo comp = hitSound(e, snare, 0.5f);
    CHECK(peakOf(comp, 2400, 24000) < peakOf(dry, 2400, 24000), "group compressor reduces level");
    e.setSlotEnabled(E::kTargetGroup + (int)DrumGroup::Snare, 0, false);
    // master limiter with high input gain
    e.setSlotParam(E::kTargetMaster, 0, 0, 18.0f);
    e.setSlotParam(E::kTargetMaster, 0, 1, -10.0f);
    e.setSlotEnabled(E::kTargetMaster, 0, true);
    render(e, 4800);
    Stereo lim = hitSound(e, snare, 0.5f);
    CHECK(peakOf(lim) <= dbToGain(-10.0f) + 1e-3f, "master limiter ceiling (%.4f)", peakOf(lim));
    e.setSlotEnabled(E::kTargetMaster, 0, false);
    // slot mix (intensity) 0 = dry, 0.5 = in between
    e.setSlotEnabled(0, 0, true);
    e.setSlotMix(0, 0, 0.0f);
    render(e, 4800);
    Stereo mix0 = hitSound(e, cow, 0.5f);
    double dm = 0;
    for (size_t i = 0; i < dryCow.size(); ++i) dm = std::max(dm, (double)std::fabs(dryCow.l[i] - mix0.l[i]));
    CHECK(dm < 1e-4, "slot intensity 0 = dry (%.2e)", dm);
    e.setSlotMix(0, 0, 1.0f);
    e.setSlotEnabled(0, 0, false);
    render(e, 4800);
    // swap effects while the pad is sounding (instances replaced, old ones retired and freed)
    e.setSlotEnabled(0, 1, true);
    for (int k = 0; k < chainEffectCount(); ++k) {
        e.trigger(0, 1.0f);
        e.setSlotEffect(0, 1, k);
        Stereo s = render(e, 1024);
        CHECK(finite(s), "swap to chain effect %d finite", k);
        e.collect();
    }
    e.setSlotEffect(0, 1, -1);
    CHECK(e.slotEffect(0, 1) == -1, "slot cleared");
    e.stopAll();
    render(e, 4800);
    // reverb send: tail after the hit
    e.setGlobal(E::kReverbReturn, 0.8f);
    e.setPadParam(0, E::kReverbSend, 0.0f);
    Stereo noRev = hitSound(e, snare, 1.5f);
    e.setPadParam(0, E::kReverbSend, 0.6f);
    Stereo rev = hitSound(e, snare, 1.5f);
    CHECK(energy(rev.l, 24000, 60000) > 20.0 * energy(noRev.l, 24000, 60000) + 1e-6, "reverb send creates a tail");
    e.setPadParam(0, E::kReverbSend, 0.0f);
    e.stopAll();
    render(e, 9600);
    // delay send: echo one dotted 1/8 later (18000 samples at 120 BPM)
    e.setGlobal(E::kDelayDivision, 2);
    e.setGlobal(E::kDelayFeedback, 0.0f);
    e.setGlobal(E::kDelayReturn, 1.0f);
    e.setPadSound(1, findDrum("rimshot"));
    e.setPadParam(1, E::kDelaySend, 1.0f);
    e.trigger(1, 1.0f);
    Stereo dl = render(e, 36000);
    CHECK(peakOf(dl, 17900, 19000) > 0.1f * peakOf(dl, 0, 2000), "delay send echo at 1/8 dotted");
    e.setPadParam(1, E::kDelaySend, 0.0f);
    // stop all: silence quickly, tails cleared
    e.setPadSound(2, findDrum("crash"));
    e.setPadParam(2, E::kReverbSend, 1.0f);
    e.trigger(2, 1.0f);
    render(e, 9600);
    e.stopAll();
    Stereo st = render(e, 9600);
    CHECK(peakOf(st, 1800, 9600) < 1e-6f, "stop all silences within 40 ms (%.2e)", peakOf(st, 1800, 9600));
    e.trigger(0, 1.0f);
    Stereo after = render(e, 9600);
    CHECK(peakOf(after) > 0.3f, "pads play again after stop");
}

static void testSamples() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    // 0.25 s stereo sample: 1 kHz left, 2 kHz right with linear decay
    const int frames = 11025;
    std::vector<float> data((size_t)frames * 2);
    for (int i = 0; i < frames; ++i) {
        const float env = 1.0f - (float)i / frames;
        data[(size_t)i * 2] = 0.8f * env * std::sin(kTwoPi * 1000.0f * i / 44100.0f);
        data[(size_t)i * 2 + 1] = 0.8f * env * std::sin(kTwoPi * 2000.0f * i / 44100.0f);
    }
    CHECK(e.loadSample(0, data.data(), frames, 2, 44100.0f), "sample loaded");
    CHECK(!e.loadSample(1, data.data(), frames, 3, 44100.0f), "3-channel sample rejected");
    CHECK(!e.loadSample(E::kSampleSlots, data.data(), frames, 2, 44100.0f), "bad slot rejected");
    e.setPadSound(0, E::kSampleBase);
    e.setPadParam(0, E::kVelSens, 0.0f);
    e.trigger(0, 1.0f);
    Stereo s = render(e, 24000);
    auto zc = [](const std::vector<float>& x, size_t a, size_t b) { int z = 0; for (size_t i = a + 1; i < b; ++i) if ((x[i - 1] < 0) != (x[i] < 0)) ++z; return z; };
    const int zl = zc(s.l, 0, 4800), zr = zc(s.r, 0, 4800);
    CHECK(std::abs(zl - 200) <= 4 && std::abs(zr - 400) <= 6, "sample plays at the right speed after resampling (%d/%d crossings)", zl, zr);
    CHECK(peakOf(s, 12500, 24000) < 1e-3f, "sample ends after 0.25 s");
    e.setPadParam(0, E::kPitch, 12.0f);
    e.trigger(0, 1.0f);
    Stereo up = render(e, 24000);
    CHECK(std::abs(zc(up.l, 0, 4800) - 400) <= 6, "sample pitch +12 doubles speed");
    CHECK(peakOf(up, 6400, 24000) < 1e-3f, "pitched-up sample is shorter");
    e.setPadParam(0, E::kPitch, 0.0f);
    // replace / clear while playing
    e.trigger(0, 1.0f);
    render(e, 1000);
    CHECK(e.loadSample(0, data.data(), frames / 2, 2, 44100.0f), "sample replaced while playing");
    Stereo r = render(e, 4800);
    CHECK(finite(r), "replacement while playing is safe");
    e.trigger(0, 1.0f);
    render(e, 500);
    e.clearSample(0);
    Stereo c = render(e, 4800);
    CHECK(finite(c) && peakOf(c, 400, 4800) < 1e-6f, "cleared sample stops");
    e.trigger(0, 1.0f);
    CHECK(peakOf(render(e, 4800)) == 0.0f, "empty sample slot is silent");
    CHECK(!e.sampleLoaded(0), "slot reported empty");
    e.collect();
}

static void testConcurrency() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    for (int p = 0; p < 16; ++p) e.setPadSound(p, p * 2 % 45);
    for (int s = 0; s < 16; ++s) for (int p = 0; p < 8; ++p) if ((s + p) % 3 == 0) e.setStep(p, s, 100);
    e.setGlobal(E::kPlaying, 1);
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
    std::vector<float> smp(4410 * 2);
    for (size_t i = 0; i < smp.size(); ++i) smp[i] = 0.5f * std::sin(0.05f * (float)i);
    Random rr(77);
    const auto t0 = std::chrono::steady_clock::now();
    int ops = 0;
    while (std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count() < 3.0) {
        const int pad = (int)(rr.unipolar() * 16) % 16;
        switch (ops % 9) {
            case 0: e.trigger(pad, rr.unipolar()); break;
            case 1: e.setSlotEffect(pad, ops % 3, (int)(rr.unipolar() * 74) % 74); break;
            case 2: e.setSlotEnabled(pad, ops % 3, rr.unipolar() > 0.3f); break;
            case 3: e.setSlotParam(pad, ops % 3, ops % 5, rr.bipolar() * 1000.0f); break;
            case 4: e.setPadParam(pad, ops % E::kPadParamCount, rr.bipolar() * 30.0f); break;
            case 5: e.setGlobal(E::kBpm, 60 + rr.unipolar() * 200); break;
            case 6: if (ops % 40 == 6) e.loadSample(ops % 4, smp.data(), 4410, 2, 44100.0f); else e.setPadSound(pad, ops % 2 ? E::kSampleBase + ops % 4 : ops % 45); break;
            case 7: if (ops % 50 == 7) e.stopAll(); else e.perform(ops % 4, 1.0f); break;
            case 8: e.setStep(pad, ops % 32, ops % 128); e.collect(); break;
        }
        ++ops;
        if (ops % 64 == 0) std::this_thread::sleep_for(std::chrono::microseconds(200));
    }
    stop.store(true);
    audio.join();
    e.collect();
    CHECK(!bad, "no NaN/Inf under concurrent control");
    CHECK(blocks.load() > 1000, "audio kept running (%d blocks, %d ops)", blocks.load(), ops);
    // event ring overflow is reported, not fatal
    for (int k = 0; k < 2000; ++k) e.trigger(0, 1.0f);
    CHECK(e.droppedEvents() > 0, "event overflow counted (%u)", e.droppedEvents());
    Stereo s = render(e, 9600);
    CHECK(finite(s), "engine fine after overflow");
}

static void testCpu() {
    DrumEngine e;
    const float sr = 48000.0f;
    freshEngine(e, sr);
    const char* kit[] = {"kick_punch", "snare_acoustic", "hat_closed", "hat_open", "clap", "tom_high", "tom_mid", "tom_low",
                         "crash", "ride", "shaker", "conga", "cowbell", "rimshot", "tambourine", "impact"};
    for (int p = 0; p < 16; ++p) {
        e.setPadSound(p, findDrum(kit[p]));
        e.setPadParam(p, E::kReverbSend, 0.2f);
        e.setPadParam(p, E::kDelaySend, 0.1f);
        e.setSlotEffect(p, 0, findChainEffect(p % 2 ? "transient" : "saturation"));
        e.setSlotEnabled(p, 0, true);
        for (int s = 0; s < 16; ++s) if ((s * 7 + p * 3) % 5 < 2) e.setStep(p, s, 100);
    }
    for (int g = 0; g < E::kGroups; ++g) { e.setSlotEffect(E::kTargetGroup + g, 0, findChainEffect("drum_comp")); e.setSlotEnabled(E::kTargetGroup + g, 0, true); }
    e.setSlotEffect(E::kTargetMaster, 0, findChainEffect("drum_reverb"));
    e.setSlotEnabled(E::kTargetMaster, 0, true);
    e.setSlotEffect(E::kTargetMaster, 1, findChainEffect("drum_limiter"));
    e.setSlotEnabled(E::kTargetMaster, 1, true);
    e.setGlobal(E::kBpm, 170);
    e.setGlobal(E::kPlaying, 1);
    const int frames = (int)(20.0f * sr);
    const auto t0 = std::chrono::steady_clock::now();
    Stereo s = render(e, frames, 192);
    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    std::printf("  busy kit (16 pads, 16 chains, 7 bus comps, reverb+limiter, sends): %.1fx real time, peak voices %d\n",
                20.0 / secs, e.activeVoices());
    CHECK(finite(s), "busy kit finite");
    // Smoke test only: host timing varies ~20% between runs; the real budget is measured on the phone.
    CHECK(20.0 / secs > 8.0, "busy kit faster than 8x real time on host (%.1fx)", 20.0 / secs);
    // worst case: all 32 voices sounding (cymbals) with per-pad chains
    for (int p = 0; p < 32; ++p) { e.setPadSound(p, findDrum(p % 2 ? "crash" : "ride")); e.trigger(p, 1.0f); }
    const auto t1 = std::chrono::steady_clock::now();
    Stereo w = render(e, (int)(5.0f * sr), 192);
    const double s2 = std::chrono::duration<double>(std::chrono::steady_clock::now() - t1).count();
    std::printf("  32 simultaneous cymbal voices: %.1fx real time\n", 5.0 / s2);
    CHECK(5.0 / s2 > 5.0, "32 voices faster than 5x real time on host");
}

static void testCatalogJson(const char* path) {
    const std::string j = drumCatalogJson();
    CHECK(j.find("\"sounds\":[") != std::string::npos && j.find("\"library\":[") != std::string::npos, "drum catalog json");
    int sounds = 0;
    for (size_t p = j.find("\"phrase\":"); p != std::string::npos; p = j.find("\"phrase\":", p + 1)) ++sounds;
    CHECK(sounds == 45, "45 sounds in json (%d)", sounds);
    CHECK(j.find("null") == std::string::npos, "every library entry resolved");
    if (path) {
        std::ofstream f(path, std::ios::binary);
        f << j;
        std::printf("  drum catalog written to %s\n", path);
    }
}

}  // namespace drumtest

// ---------------------------------------------------------------------------------------------
// Involuntary triggers: a pad may only sound after a user hit, an explicitly started sequence or
// another intentional command. Each block below targets one mechanism that could fire pads.
namespace drumtest {
static uint32_t totalTriggers(DrumEngine& e) {
    uint32_t t = 0;
    for (int p = 0; p < E::kMaxPads; ++p) t += e.triggerCount(p);
    return t;
}
static int64_t gFakeNow = 0;
static int64_t fakeClock() { return gFakeNow; }

static void testNoInvoluntaryTriggers() {
    const float sr = 48000.0f;
    // 1. idle engine with all 45 instruments loaded: one minute without commands = silence
    {
        DrumEngine e;
        freshEngine(e, sr);
        for (int i = 0; i < 45; ++i) e.setPadSound(i, i);
        Stereo s = render(e, (int)(60.0f * sr));
        CHECK(totalTriggers(e) == 0 && peakOf(s) == 0.0f, "idle: no trigger in 60 s (%u hits, peak %.3f)", totalTriggers(e), peakOf(s));
        // parameter edits, effect slots, globals and pattern edits never fire a pad
        for (int i = 0; i < 45; ++i) {
            for (int k = 0; k < E::kPadParamCount; ++k) e.setPadParam(i, k, (float)((i + k) % 3));
            e.setSlotEffect(i, 0, i % chainEffectCount());
            e.setSlotEnabled(i, 0, true);
        }
        for (int t = 0; t < 45; ++t) for (int st = 0; st < 32; ++st) e.setStep(t, st, (t + st) % 2 ? 100 : 0);
        e.setGlobal(E::kBpm, 133);
        e.setGlobal(E::kRandomPerc, 0.0f);
        Stereo s2 = render(e, (int)(10.0f * sr));
        CHECK(totalTriggers(e) == 0 && peakOf(s2) < 1e-6f, "edits without play: no trigger (%u hits, peak %.4f)", totalTriggers(e), peakOf(s2));
    }
    // 2. Random Percussion is a sequencer feature: with the sequencer stopped it must not fire
    {
        DrumEngine e;
        freshEngine(e, sr);
        for (int i = 0; i < 45; ++i) e.setPadSound(i, i);
        e.setGlobal(E::kRandomPerc, 1.0f);
        render(e, (int)(8.0f * sr));
        CHECK(totalTriggers(e) == 0, "random percussion with the sequencer stopped: %u hits (want 0)", totalTriggers(e));
        e.setGlobal(E::kPlaying, 1);
        render(e, (int)(4.0f * sr));
        CHECK(totalTriggers(e) > 0, "random percussion plays while the sequencer runs");
        e.setGlobal(E::kPlaying, 0);
        render(e, 4800);
        const uint32_t t0 = totalTriggers(e);
        render(e, (int)(4.0f * sr));
        CHECK(totalTriggers(e) == t0, "random percussion stops with the sequencer (%u extra hits)", totalTriggers(e) - t0);
    }
    // 3. a Repeat pad must not keep firing after its sound changes (kit switch / reorder)
    {
        DrumEngine e;
        freshEngine(e, sr);
        e.setPadSound(5, findDrum("hat_closed"));
        e.setPadParam(5, E::kMode, E::kRepeat);
        e.trigger(5, 1.0f);
        render(e, 24000);
        e.setPadSound(5, findDrum("kick_deep"));  // kit switched: pad 5 is now another instrument
        e.setPadParam(5, E::kMode, E::kOneShot);
        render(e, 4800);
        const uint32_t t0 = e.triggerCount(5);
        render(e, (int)(3.0f * sr));
        CHECK(e.triggerCount(5) == t0, "repeat cleared on sound change: %u extra hits (want 0)", e.triggerCount(5) - t0);
    }
    // 4. leaving Repeat/Retrigger mode stops the repetition
    {
        DrumEngine e;
        freshEngine(e, sr);
        e.setPadSound(2, findDrum("rimshot"));
        e.setPadParam(2, E::kMode, E::kRepeat);
        e.trigger(2, 1.0f);
        render(e, 24000);
        e.setPadParam(2, E::kMode, E::kOneShot);
        render(e, 4800);
        const uint32_t t0 = e.triggerCount(2);
        render(e, (int)(3.0f * sr));
        CHECK(e.triggerCount(2) == t0, "repeat cleared on mode change: %u extra hits (want 0)", e.triggerCount(2) - t0);
        e.setPadParam(2, E::kMode, E::kRetrigger);
        e.trigger(2, 1.0f);
        render(e, 24000);
        e.resetPadStates();  // what Kotlin sends on kit load / pad reorder / lost finger release
        render(e, 4800);
        const uint32_t t1 = e.triggerCount(2);
        render(e, (int)(2.0f * sr));
        CHECK(e.triggerCount(2) == t1, "resetPadStates stops a held retrigger (%u extra hits)", e.triggerCount(2) - t1);
    }
    // 5. taps queued while the stream is stopped or reconnecting must not fire later in a burst
    {
        DrumEngine e;
        freshEngine(e, sr);
        e.setClockForTest(&fakeClock);
        gFakeNow = 1'000'000'000;
        e.setPadSound(0, findDrum("snare_acoustic"));
        for (int k = 0; k < 20; ++k) e.trigger(0, 1.0f);   // engine not rendering (stopped / BT reconnect)
        gFakeNow += 3'000'000'000LL;                       // the stream comes back 3 s later
        render(e, 9600);
        CHECK(e.triggerCount(0) == 0, "stale taps discarded: %u hits fired after 3 s (want 0)", e.triggerCount(0));
        CHECK(e.staleEvents() >= 20, "stale taps counted (%u)", e.staleEvents());
        e.trigger(0, 1.0f);                                 // a fresh tap still plays
        gFakeNow += 5'000'000;
        render(e, 4800);
        CHECK(e.triggerCount(0) == 1, "fresh tap plays (%u)", e.triggerCount(0));
        // events left in the queue across a stream re-prepare are dropped too
        e.trigger(0, 1.0f);
        e.prepare(sr);
        render(e, 4800);
        CHECK(e.triggerCount(0) == 1, "queue flushed on prepare (%u)", e.triggerCount(0));
        e.setClockForTest(nullptr);
    }
    // 6. stopping the sequencer also cancels the hits it had scheduled (note FX / humanize)
    {
        DrumEngine e;
        freshEngine(e, sr);
        e.setPadSound(0, findDrum("rimshot"));
        e.setPadParam(0, E::kNoteFx, E::kFxEcho);
        e.setPadParam(0, E::kNoteAmount, 1.0f);
        e.setPadParam(0, E::kNoteRate, 1);  // 1/8 echoes, 8 repeats ~ 2 s
        e.setStep(0, 0, 127);
        e.setGlobal(E::kPlaying, 1);
        render(e, 2400);
        e.setGlobal(E::kPlaying, 0);
        render(e, 480);
        const uint32_t t0 = e.triggerCount(0);
        render(e, (int)(3.0f * sr));
        CHECK(e.triggerCount(0) == t0, "sequencer stop cancels its scheduled echoes (%u extra hits)", e.triggerCount(0) - t0);
    }
    // 7. a live roll on a pad is cancelled when that pad gets another sound
    {
        DrumEngine e;
        freshEngine(e, sr);
        e.setPadSound(1, findDrum("snare_acoustic"));
        e.setPadParam(1, E::kNoteFx, E::kFxRoll);
        e.setPadParam(1, E::kNoteAmount, 1.0f);
        e.setPadParam(1, E::kNoteRate, 3);
        e.trigger(1, 1.0f);
        render(e, 2400);
        e.setPadSound(1, findDrum("crash"));
        render(e, 480);
        const uint32_t t0 = e.triggerCount(1);
        render(e, (int)(3.0f * sr));
        CHECK(e.triggerCount(1) == t0, "pending roll cancelled on sound change (%u extra hits)", e.triggerCount(1) - t0);
    }
    // 8. every instrument, every mode: exactly one hit per tap, nothing afterwards
    {
        DrumEngine e;
        freshEngine(e, sr);
        int bad = 0;
        for (int i = 0; i < 45; ++i) {
            for (int mode : {E::kOneShot, E::kGate}) {
                e.setPadSound(0, i);
                e.setPadParam(0, E::kMode, (float)mode);
                const uint32_t t0 = e.triggerCount(0);
                e.trigger(0, 1.0f);
                render(e, 2400);
                e.release(0);
                render(e, (int)(3.5f * sr));
                const uint32_t n = e.triggerCount(0) - t0;
                const uint32_t t1 = e.triggerCount(0);
                render(e, (int)(2.0f * sr));
                const bool phrase = drumRegistry()[(size_t)i].phrase != DrumPhrase::None;  // fills/rolls: several hits by design
                if ((phrase ? n < 2 : n != 1) || e.triggerCount(0) != t1) { ++bad; std::printf("    %s mode %d: %u hits, %u later\n", drumRegistry()[(size_t)i].id, mode, n, e.triggerCount(0) - t1); }
                e.stopAll();
                render(e, 4800);
            }
        }
        CHECK(bad == 0, "45 instruments x 2 modes: one hit per tap (one phrase for fills/rolls), nothing later (%d bad)", bad);
    }
}
}  // namespace drumtest
