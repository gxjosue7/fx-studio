// FX Studio — host tests: headphone cue bus (PFL) and output layouts (included by dsp_tests.cpp).
#include "../app/src/main/cpp/dsp/OutputLayout.h"

namespace cuetest {
using D = DjEngine;
using djtest::fresh;
using djtest::loadAndCollect;
using djtest::sineTrack;
using djtest::tone;

struct Cue { Stereo m, c; };
static Cue renderCue(DjEngine& e, int frames, int block = 192) {
    Cue o{Stereo((size_t)frames), Stereo((size_t)frames)};
    for (int off = 0; off < frames; off += block) {
        const int n = std::min(block, frames - off);
        e.renderAdd(o.m.l.data() + off, o.m.r.data() + off, n, o.c.l.data() + off, o.c.r.data() + off);
    }
    return o;
}

static void testCueBus() {
    const float sr = 48000.0f;
    DjEngine e;
    fresh(e, sr);
    loadAndCollect(e, 0, sineTrack(sr, 20.0f, 440.0f));
    loadAndCollect(e, 1, sineTrack(sr, 20.0f, 660.0f));
    e.setGlobal(D::kCrossfader, -1.0f);  // master: only A
    e.command(0, D::kPlay);
    e.command(1, D::kPlay);
    e.setParam(1, D::kPfl, 1.0f);       // preview B in the headphones
    renderCue(e, 9600);
    Cue a = renderCue(e, 9600);
    const double mA = tone(a.m.l, 0, 9600, 440.0f, sr), mB = tone(a.m.l, 0, 9600, 660.0f, sr);
    const double cA = tone(a.c.l, 0, 9600, 440.0f, sr), cB = tone(a.c.l, 0, 9600, 660.0f, sr);
    CHECK(mA > 0.45 && mB < 0.002, "master unchanged by the cue (A %.3f, B %.4f)", mA, mB);
    CHECK(cB > 0.45 && cA < 0.002, "cue = deck B only (A %.4f, B %.3f)", cA, cB);
    // pre-fader: channel fader down, the cue still hears the deck
    e.setParam(1, D::kFader, 0.0f);
    renderCue(e, 4800);
    a = renderCue(e, 9600);
    CHECK(tone(a.c.l, 0, 9600, 660.0f, sr) > 0.45, "PFL is pre-fader");
    // post-EQ: low kill on B is heard in the cue (660 Hz sits in the mid band, the low band kill must not change it much)
    e.setParam(1, D::kEqMid, -1.0f);
    renderCue(e, 4800);
    a = renderCue(e, 9600);
    CHECK(tone(a.c.l, 0, 9600, 660.0f, sr) < 0.1, "PFL is post-EQ (mid kill heard in the cue: %.3f)", tone(a.c.l, 0, 9600, 660.0f, sr));
    e.setParam(1, D::kEqMid, 0.0f);
    e.setParam(1, D::kFader, 1.0f);
    // cue mix: 1 = master only
    e.setGlobal(D::kCueMix, 1.0f);
    renderCue(e, 4800);
    a = renderCue(e, 9600);
    CHECK(tone(a.c.l, 0, 9600, 440.0f, sr) > 0.45 && tone(a.c.l, 0, 9600, 660.0f, sr) < 0.002, "cue mix 1 = master");
    e.setGlobal(D::kCueMix, 0.5f);
    renderCue(e, 4800);
    a = renderCue(e, 9600);
    CHECK(std::fabs(tone(a.c.l, 0, 9600, 440.0f, sr) - 0.25) < 0.02 && std::fabs(tone(a.c.l, 0, 9600, 660.0f, sr) - 0.25) < 0.02,
          "cue mix 0.5 blends both halves");
    // level
    e.setGlobal(D::kCueMix, 0.0f);
    e.setGlobal(D::kCueLevel, -6.0f);
    renderCue(e, 4800);
    a = renderCue(e, 9600);
    CHECK(std::fabs(tone(a.c.l, 0, 9600, 660.0f, sr) / 0.5 - 0.501) < 0.02, "cue level -6 dB");
    e.setGlobal(D::kCueLevel, 0.0f);
    // nothing cued + mix 0 = silence in the phones
    e.setParam(1, D::kPfl, 0.0f);
    renderCue(e, 4800);
    a = renderCue(e, 9600);
    CHECK(drumtest::peakOf(a.c) < 1e-4f, "no PFL = silent cue (%.5f)", drumtest::peakOf(a.c));
    // click-free PFL switching: the cue's sample step never exceeds the sine's natural step by much
    e.setParam(0, D::kPfl, 1.0f);
    float worst = 0.0f;
    for (int k = 0; k < 12; ++k) {
        e.setParam(1, D::kPfl, (k & 1) ? 0.0f : 1.0f);
        Cue b = renderCue(e, 1200);
        worst = std::max(worst, djtest::maxStep(b.c.l, 0, b.c.l.size()));
    }
    const float natural = 0.5f * kTwoPi * 660.0f / sr + 0.5f * kTwoPi * 440.0f / sr;
    CHECK(worst < natural * 1.6f, "PFL switching is click-free (step %.4f vs %.4f)", worst, natural);
    // the cue path never changes the master: same master with and without the cue buffer
    DjEngine e2, e3;
    for (DjEngine* x : {&e2, &e3}) {
        fresh(*x, sr);
        loadAndCollect(*x, 0, sineTrack(sr, 5.0f, 300.0f));
        x->setGlobal(D::kCrossfader, -1.0f);
        x->setParam(0, D::kPfl, 1.0f);
        x->command(0, D::kPlay);
    }
    Cue w = renderCue(e2, 24000);
    Stereo wo = djtest::render(e3, 24000);
    float diff = 0.0f;
    for (size_t i = 0; i < wo.size(); ++i) diff = std::max(diff, std::fabs(w.m.l[i] - wo.l[i]));
    CHECK(diff < 1e-6f, "master is bit-identical with the cue bus on (%.2e)", diff);
}

static void testOutputLayouts() {
    const int n = 64;
    std::vector<float> l(n), r(n), cl(n), cr(n);
    for (int i = 0; i < n; ++i) { l[i] = 0.2f; r[i] = 0.4f; cl[i] = -0.1f; cr[i] = -0.3f; }
    std::vector<float> o2((size_t)n * 2), o4((size_t)n * 4), o1((size_t)n);
    CHECK(writeLayout(o2.data(), 2, n, l.data(), r.data(), cl.data(), cr.data(), kOutStereo) == kOutStereo &&
              o2[0] == 0.2f && o2[1] == 0.4f, "stereo: master on 1/2");
    CHECK(writeLayout(o2.data(), 2, n, l.data(), r.data(), cl.data(), cr.data(), kOutSplit) == kOutSplit &&
              std::fabs(o2[0] - 0.3f) < 1e-6f && std::fabs(o2[1] + 0.2f) < 1e-6f, "split: L master mono, R cue mono");
    CHECK(writeLayout(o2.data(), 2, n, l.data(), r.data(), cl.data(), cr.data(), kOutMulti) == kOutStereo && o2[1] == 0.4f,
          "multi on a stereo stream falls back to stereo master (reported)");
    CHECK(writeLayout(o4.data(), 4, n, l.data(), r.data(), cl.data(), cr.data(), kOutMulti) == kOutMulti &&
              o4[0] == 0.2f && o4[1] == 0.4f && std::fabs(o4[2] + 0.1f) < 1e-6f && std::fabs(o4[3] + 0.3f) < 1e-6f,
          "multi: 1/2 master, 3/4 cue");
    CHECK(writeLayout(o4.data(), 4, n, l.data(), r.data(), cl.data(), cr.data(), kOutStereo) == kOutStereo && o4[2] == 0.0f && o4[3] == 0.0f,
          "4 channels without cue: 3/4 silent");
    CHECK(writeLayout(o4.data(), 4, n, l.data(), r.data(), nullptr, nullptr, kOutMulti) == kOutStereo, "no cue rendered = stereo");
    CHECK(writeLayout(o1.data(), 1, n, l.data(), r.data(), cl.data(), cr.data(), kOutSplit) == kOutStereo && std::fabs(o1[0] - 0.3f) < 1e-6f,
          "mono stream: master downmix");
    CHECK(cueClip(0.5f) == 0.5f && cueClip(10.0f) <= 1.0f && cueClip(-10.0f) >= -1.0f && cueClip(NAN) == 0.0f, "cue safety clip");
}

}  // namespace cuetest
