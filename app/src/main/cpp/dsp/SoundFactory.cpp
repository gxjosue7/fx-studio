#include "SoundFactory.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "DrumSynth.h"

namespace fx {

namespace {
constexpr double kPiD = 3.14159265358979323846;

struct Rng {
    uint32_t s;
    explicit Rng(uint32_t seed) : s(seed ? seed : 1u) {}
    float uni() { s = s * 1664525u + 1013904223u; return (float)(s >> 8) / 16777216.0f; }
    float bi() { return uni() * 2.0f - 1.0f; }
};

// Steps of a 16-step bar: 'x' accent, 'o' normal, '.' ghost (soft), ' ' or '-' rest.
struct Lane { const char* sound; const char* steps; float gain; };
struct Groove { float swing; Lane lanes[6]; };

const Groove& groove(SoundGenre g, int variant) {
    // patterns written for FX Studio (genre conventions, not copies of recordings)
    static const Groove kFunkT[2] = {
        {0.0f, {{"kick_punch", "x--o--x---o--x--", 1.0f}, {"snare_clap", "----x-------x---", 0.8f},
                {"conga", "--o----o--o---o-", 0.55f}, {"hat_closed", "o-.-o-.-o-.-o-.-", 0.35f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_hard", "x--o--x-o--o--x-", 1.0f}, {"clap", "----x-------x--o", 0.8f},
                {"tom_low", "-o-----o---o----", 0.5f}, {"shaker", "..o...o...o...o.", 0.35f}, {nullptr, nullptr, 0}}}};
    static const Groove kFunkM[2] = {
        {0.0f, {{"kick_sub", "x--x--x-x--x--x-", 1.0f}, {"clap", "----x-------x---", 0.75f},
                {"hat_tight", "o.o.o.o.o.o.o.o.", 0.3f}, {"electronic_hit", "--------------o-", 0.4f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_hard", "x--x--x---x--x--", 1.0f}, {"snare_clap", "----x--o----x---", 0.75f},
                {"hat_electronic", "o-o-o-o-o-o-o-oo", 0.3f}, {"cowbell", "------o-------o-", 0.35f}, {nullptr, nullptr, 0}}}};
    static const Groove kBoom[2] = {
        {0.58f, {{"kick_acoustic", "x-----o-x-o-----", 1.0f}, {"snare_acoustic", "----x-------x---", 0.85f},
                 {"hat_closed", "o-o-o-o-o-o-o-o-", 0.4f}, {"hat_open", "--------------o-", 0.3f}, {nullptr, nullptr, 0}}},
        {0.6f, {{"kick_deep", "x--o------x--o--", 1.0f}, {"snare_deep", "----x-------x--.", 0.85f},
                {"hat_pedal", "o-.-o-.-o-.-o-.o", 0.4f}, {"rimshot", "-------o--------", 0.3f}, {nullptr, nullptr, 0}}}};
    static const Groove kTrap[2] = {
        {0.0f, {{"kick_sub", "x------o--x-----", 1.0f}, {"snare_clap", "--------x-------", 0.85f},
                {"hat_tight", "o.o.o.oooo.o.o.o", 0.35f}, {"hat_open", "------o---------", 0.25f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_sub", "x--o------o--o--", 1.0f}, {"clap", "--------x-------", 0.85f},
                {"hat_electronic", "ooo.o.o.oooooo.o", 0.33f}, {"snap", "------------o---", 0.3f}, {nullptr, nullptr, 0}}}};
    static const Groove kDrill[2] = {
        {0.0f, {{"kick_sub", "x-----o---o-----", 1.0f}, {"snare_tight", "--------x-----o-", 0.85f},
                {"hat_tight", "o--o--o-o--o--o-", 0.35f}, {"rimshot", "---o-------o----", 0.3f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_sub", "x--o----o-o-----", 1.0f}, {"snare_electronic", "--------x--o----", 0.85f},
                {"hat_closed", "o-oo-o-oo-o-o-oo", 0.32f}, {"woodblock", "------o-------o-", 0.25f}, {nullptr, nullptr, 0}}}};
    static const Groove kHouse[2] = {
        {0.0f, {{"kick_electronic", "x---x---x---x---", 1.0f}, {"clap", "----x-------x---", 0.75f},
                {"hat_open", "--o---o---o---o-", 0.35f}, {"hat_closed", ".o.o.o.o.o.o.o.o", 0.25f}, {"shaker", "o.o.o.o.o.o.o.o.", 0.15f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_deep", "x---x---x---x---", 1.0f}, {"snare_clap", "----x-------x---", 0.7f},
                {"hat_open", "--o---o---o---oo", 0.35f}, {"conga", "---o-----o---o--", 0.3f}, {"tambourine", "....o.......o...", 0.2f}, {nullptr, nullptr, 0}}}};
    static const Groove kTechno[2] = {
        {0.0f, {{"kick_hard", "x---x---x---x---", 1.0f}, {"hat_electronic", "--o---o---o---o-", 0.4f},
                {"rimshot", "---o--o----o--o-", 0.3f}, {"hat_tight", "oooooooooooooooo", 0.15f}, {"clap", "----x-------x---", 0.4f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_punch", "x---x---x---x--o", 1.0f}, {"ride", "--o---o---o---o-", 0.3f},
                {"glitch_perc", "-------o-------o", 0.3f}, {"hat_closed", "o.o.o.o.o.o.o.o.", 0.2f}, {"snare_electronic", "----o-------o---", 0.35f}, {nullptr, nullptr, 0}}}};
    static const Groove kEdm[2] = {
        {0.0f, {{"kick_punch", "x---x---x---x---", 1.0f}, {"snare_clap", "----x-------x---", 0.85f},
                {"hat_open", "--o---o---o---o-", 0.35f}, {"hat_closed", "o-o-o-o-o-o-o-o-", 0.25f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_electronic", "x---x---x---x---", 1.0f}, {"clap", "----x-------x-o-", 0.85f},
                {"crash", "x---------------", 0.3f}, {"hat_electronic", "-ooo-ooo-ooo-ooo", 0.22f}, {nullptr, nullptr, 0}}}};
    static const Groove kReg[2] = {
        {0.0f, {{"kick_punch", "x---x---x---x---", 1.0f}, {"snare_tight", "---o--o----o--o-", 0.8f},
                {"hat_closed", "o-o-o-o-o-o-o-o-", 0.3f}, {"shaker", ".o.o.o.o.o.o.o.o", 0.2f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_deep", "x---x---x---x---", 1.0f}, {"rimshot", "---o--o----o--o-", 0.75f},
                {"tambourine", "o-o-o-o-o-o-o-o-", 0.25f}, {"bongo", "-o---o---o---o--", 0.3f}, {nullptr, nullptr, 0}}}};
    static const Groove kPop[2] = {
        {0.0f, {{"kick_acoustic", "x-------x-o-----", 1.0f}, {"snare_acoustic", "----x-------x---", 0.8f},
                {"hat_closed", "o-o-o-o-o-o-o-o-", 0.35f}, {"tambourine", "--o---o---o---o-", 0.22f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"kick_electronic", "x---x---x---x---", 1.0f}, {"clap", "----x-------x---", 0.8f},
                {"hat_open", "--o---o---o---o-", 0.3f}, {"shaker", "oooooooooooooooo", 0.15f}, {nullptr, nullptr, 0}}}};
    static const Groove kPerc[2] = {
        {0.0f, {{"conga", "x--o-o--x--o-o--", 0.8f}, {"bongo", "--o---o---o-o--o", 0.6f},
                {"shaker", "o.o.o.o.o.o.o.o.", 0.3f}, {"cowbell", "o-----o-----o---", 0.35f}, {"woodblock", "---o-------o----", 0.3f}, {nullptr, nullptr, 0}}},
        {0.0f, {{"tom_low", "x-----o---x-----", 0.7f}, {"conga", "--o-o---o-o-o---", 0.65f},
                {"tambourine", "-o-o-o-o-o-o-o-o", 0.25f}, {"triangle", "o-------o-------", 0.3f}, {"snap", "----o-------o---", 0.35f}, {nullptr, nullptr, 0}}}};
    const Groove* table = nullptr;
    switch (g) {
        case SoundGenre::FunkTamborzao: table = kFunkT; break;
        case SoundGenre::FunkMandelao: table = kFunkM; break;
        case SoundGenre::BoomBap: table = kBoom; break;
        case SoundGenre::Trap: table = kTrap; break;
        case SoundGenre::Drill: table = kDrill; break;
        case SoundGenre::House: table = kHouse; break;
        case SoundGenre::Techno: table = kTechno; break;
        case SoundGenre::Edm: table = kEdm; break;
        case SoundGenre::Reggaeton: table = kReg; break;
        case SoundGenre::Pop: table = kPop; break;
        default: table = kPerc; break;
    }
    return table[variant & 1];
}

// One drum hit added into out (stereo interleaved) at frame `at`, wrapped around `len` for loops.
void hit(std::vector<float>& out, int len, float sr, const char* id, int at, float vel, float pan, uint32_t seed, bool wrap, float pitch = 1.0f) {
    const int idx = findDrum(id);
    if (idx < 0) return;
    DrumVoice v;
    v.prepare(sr);
    DrumHit h;
    h.recipe = idx;
    h.velocity = vel;
    h.brightness = 0.6f + 0.4f * vel;
    h.pitch = pitch;
    h.seed = seed;
    v.start(h);
    constexpr int B = 256;
    float l[B], r[B];
    const float gl = std::cos((pan + 1.0f) * 0.25f * (float)kPiD) * 1.4142f, gr = std::sin((pan + 1.0f) * 0.25f * (float)kPiD) * 1.4142f;
    int pos = at, total = 0;
    const int maxLen = (int)(sr * 4.0f);
    while (total < maxLen) {
        std::fill(l, l + B, 0.0f);
        std::fill(r, r + B, 0.0f);
        const bool more = v.render(l, r, B);
        for (int i = 0; i < B; ++i) {
            int p = pos + i;
            if (p >= len) { if (!wrap) break; p %= len; }
            out[(size_t)p * 2] += l[i] * gl;
            out[(size_t)p * 2 + 1] += r[i] * gr;
        }
        pos += B;
        total += B;
        if (!more) break;
        if (!wrap && pos >= len) break;
    }
}

float noteHz(int midi) { return 440.0f * std::pow(2.0f, (float)(midi - 69) / 12.0f); }

void normalize(std::vector<float>& v, float peak = 0.891f) {
    float m = 0.0f;
    for (float x : v) m = std::max(m, std::fabs(x));
    if (m > 1e-6f) for (float& x : v) x *= peak / m;
}

// Gentle fades at both ends of one-shots (no clicks); loops are already wrap-continuous.
void edgeFade(std::vector<float>& v, float sr, float inMs, float outMs) {
    const int frames = (int)v.size() / 2;
    const int fi = std::min(frames / 2, (int)(sr * inMs * 0.001f)), fo = std::min(frames / 2, (int)(sr * outMs * 0.001f));
    for (int i = 0; i < fi; ++i) { const float g = (float)i / (float)fi; v[(size_t)i * 2] *= g; v[(size_t)i * 2 + 1] *= g; }
    for (int i = 0; i < fo; ++i) { const float g = (float)i / (float)fo; const size_t k = (size_t)(frames - 1 - i); v[k * 2] *= g; v[k * 2 + 1] *= g; }
}

const int kMinorScale[7] = {0, 2, 3, 5, 7, 8, 10}, kMajorScale[7] = {0, 2, 4, 5, 7, 9, 11};

void drumLoop(const SoundRecipe& r, float sr, std::vector<float>& out, int len) {
    const Groove& g = groove(r.genre, r.variant);
    const double stepFrames = 60.0 / r.bpm / 4.0 * sr;
    Rng rng(r.seed);
    for (int bar = 0; bar < r.bars; ++bar)
        for (const Lane& ln : g.lanes) {
            if (!ln.sound) break;
            for (int s = 0; s < 16; ++s) {
                const char c = ln.steps[s];
                if (c != 'x' && c != 'o' && c != '.') continue;
                const float vel = (c == 'x' ? 1.0f : c == 'o' ? 0.78f : 0.45f) * ln.gain * (0.92f + 0.08f * rng.uni());
                double at = ((double)(bar * 16 + s)) * stepFrames;
                if (s & 1) at += (g.swing > 0.5f ? (g.swing - 0.5f) * 2.0 : 0.0) * stepFrames;  // swing the off 16ths
                const float pan = std::strstr(ln.sound, "hat") || std::strstr(ln.sound, "shaker") ? 0.25f :
                                  std::strstr(ln.sound, "conga") || std::strstr(ln.sound, "bongo") ? -0.3f : 0.0f;
                hit(out, len, sr, ln.sound, (int)std::lround(at), vel, pan, r.seed + (uint32_t)(bar * 31 + s), true);
            }
        }
    // trap / drill hat rolls on the last beat of the last bar
    if (r.genre == SoundGenre::Trap || r.genre == SoundGenre::Drill) {
        const double base = ((double)(r.bars * 16 - 4)) * stepFrames;
        for (int k = 0; k < 6; ++k) hit(out, len, sr, "hat_tight", (int)(base + k * stepFrames * 4.0 / 6.0), 0.25f + 0.05f * k, 0.25f, r.seed + 900u + k, true);
    }
}

void bassLoop(const SoundRecipe& r, float sr, std::vector<float>& out, int len) {
    const int* sc = r.minor ? kMinorScale : kMajorScale;
    // degree per 8th note over one bar (repeated per bar, last bar moves to the 5th)
    static const int kPat[3][8] = {{0, -1, 0, 0, -1, 0, 4, -1}, {0, -1, -1, 0, 5, -1, 4, -1}, {0, 0, -1, 0, -1, 2, -1, 4}};
    const int* pat = kPat[(int)r.genre % 3];
    const double eighth = 60.0 / r.bpm / 2.0 * sr;
    const bool sub = r.genre == SoundGenre::FunkTamborzao || r.genre == SoundGenre::FunkMandelao || r.genre == SoundGenre::Trap ||
                     r.genre == SoundGenre::Drill || r.genre == SoundGenre::Reggaeton;
    const int baseMidi = 36 + r.root;  // C2
    for (int bar = 0; bar < r.bars; ++bar)
        for (int e = 0; e < 8; ++e) {
            int deg = pat[e];
            if (deg < 0) continue;
            if (bar == r.bars - 1 && r.bars > 1 && e >= 4) deg = 4;
            const int midi = baseMidi + sc[deg % 7] + 12 * (deg / 7);
            const float f = noteHz(midi);
            const int start = (int)std::lround(((double)(bar * 8 + e)) * eighth);
            const int dur = (int)(eighth * (sub ? 1.9 : 0.9));
            double ph = 0.0, ph2 = 0.0;
            float lp = 0.0f;
            for (int i = 0; i < dur; ++i) {
                const float t = (float)i / sr;
                const float env = std::min(1.0f, t / 0.004f) * std::exp(-t * (sub ? 2.2f : 6.0f)) * std::min(1.0f, (float)(dur - i) / (0.006f * sr));
                float s;
                if (sub) {
                    const float glide = 1.0f + 0.5f * std::exp(-t * 30.0f);  // 808-style pitch drop into the note
                    ph += f * glide / sr;
                    s = (float)std::sin(2 * kPiD * ph);
                    s = std::tanh(1.8f * s) * 0.8f;
                } else {
                    ph += f / sr;
                    ph2 += f * 1.005 / sr;
                    const float saw = (float)(2.0 * (ph - std::floor(ph)) - 1.0) + (float)(2.0 * (ph2 - std::floor(ph2)) - 1.0);
                    const float cut = 0.02f + 0.25f * std::exp(-t * 12.0f);
                    lp += cut * (0.5f * saw - lp);
                    s = lp * 1.6f + 0.4f * (float)std::sin(2 * kPiD * ph);
                }
                const int p = (start + i) % len;
                out[(size_t)p * 2] += s * env * 0.6f;
                out[(size_t)p * 2 + 1] += s * env * 0.6f;
            }
        }
}

// Vowel formants (F1, F2, F3 in Hz): a, e, i, o, u.
const float kFormants[5][3] = {{800, 1150, 2900}, {400, 1700, 2600}, {300, 2200, 3000}, {450, 800, 2830}, {325, 700, 2530}};

void vocalChops(const SoundRecipe& r, float sr, std::vector<float>& out, int len) {
    const int* sc = r.minor ? kMinorScale : kMajorScale;
    const double six = 60.0 / r.bpm / 4.0 * sr;
    static const char* kRhythm[2] = {"x--x--x---x-x---", "x-x---x--x--x-x-"};
    const char* rh = kRhythm[r.variant & 1];
    Rng rng(r.seed);
    for (int bar = 0; bar < r.bars; ++bar)
        for (int s = 0; s < 16; ++s) {
            if (rh[s] != 'x') continue;
            const int deg = (int)(rng.uni() * 5.0f);
            const int midi = 60 + r.root + sc[(deg * 2) % 7];
            const float f0 = noteHz(midi);
            const int vowel = (int)(rng.uni() * 5.0f) % 5;
            const int start = (int)std::lround(((double)(bar * 16 + s)) * six);
            const int dur = (int)(six * (1.6 + rng.uni()));
            Biquad bp[3];
            for (int k = 0; k < 3; ++k) bp[k].set(Biquad::BandPass, sr, kFormants[vowel][k], 6.0f + 2.0f * k);
            double ph = 0.0;
            for (int i = 0; i < dur; ++i) {
                const float t = (float)i / sr;
                const float vib = 1.0f + 0.006f * std::sin(2.0f * (float)kPiD * 5.5f * t);
                ph += f0 * vib / sr;
                const float glott = (float)(2.0 * (ph - std::floor(ph)) - 1.0) + 0.05f * rng.bi();
                const float y = bp[0].process(glott) + 0.6f * bp[1].process(glott) + 0.25f * bp[2].process(glott);
                const float env = std::min(1.0f, t / 0.008f) * std::min(1.0f, (float)(dur - i) / (0.02f * sr));
                const int p = (start + i) % len;
                out[(size_t)p * 2] += y * env * 0.5f;
                out[(size_t)p * 2 + 1] += y * env * 0.5f;
            }
        }
}

void riser(const SoundRecipe& r, float sr, std::vector<float>& out, int len, bool down) {
    Rng rng(r.seed);
    Svf f;
    double ph = 0.0;
    for (int i = 0; i < len; ++i) {
        const float x = (float)i / (float)len;
        const float k = down ? 1.0f - x : x;
        const float cutoff = 200.0f * std::pow(60.0f, k);
        f.set(sr, cutoff, 4.0f);
        f.process(rng.bi());
        const float n = f.bp;
        ph += (110.0 + 880.0 * k * k) / sr;
        const float saw = (float)(2.0 * (ph - std::floor(ph)) - 1.0) * 0.25f * k;
        const float env = down ? std::pow(1.0f - x, 1.5f) : x * x;
        const float s = (n * 0.9f + saw) * env;
        out[(size_t)i * 2] += s * (1.0f - 0.3f * std::sin(6.0f * x));
        out[(size_t)i * 2 + 1] += s * (1.0f + 0.3f * std::sin(6.0f * x));
    }
}

void impact(const SoundRecipe& r, float sr, std::vector<float>& out, int len) {
    Rng rng(r.seed);
    double ph = 0.0;
    // early reflections: a few feedback combs for a short room
    const int combLen[4] = {(int)(0.0297f * sr), (int)(0.0371f * sr), (int)(0.0411f * sr), (int)(0.0437f * sr)};
    std::vector<float> comb[4];
    for (int k = 0; k < 4; ++k) comb[k].assign((size_t)combLen[k], 0.0f);
    int ci[4] = {};
    for (int i = 0; i < len; ++i) {
        const float t = (float)i / sr;
        ph += (35.0 + 60.0 * std::exp(-t * 8.0)) / sr;
        const float boom = (float)std::sin(2 * kPiD * ph) * std::exp(-t * 2.2f);
        const float crack = rng.bi() * std::exp(-t * 18.0f) * 0.6f;
        const float dry = std::tanh(1.5f * (boom + crack));
        float wet = 0.0f;
        for (int k = 0; k < 4; ++k) {
            float& c = comb[k][(size_t)ci[k]];
            const float y = c;
            c = dry * 0.3f + y * 0.82f;
            ci[k] = (ci[k] + 1) % combLen[k];
            wet += y;
        }
        out[(size_t)i * 2] += dry + 0.25f * wet;
        out[(size_t)i * 2 + 1] += dry + 0.25f * (wet * 0.9f);
    }
}

void fxShot(const SoundRecipe& r, float sr, std::vector<float>& out, int len) {
    Rng rng(r.seed);
    double ph = 0.0;
    for (int i = 0; i < len; ++i) {
        const float t = (float)i / sr;
        float s;
        if (r.variant & 1) {  // laser: fast falling square
            ph += (3000.0 * std::exp(-t * 14.0) + 80.0) / sr;
            s = (ph - std::floor(ph) < 0.5 ? 0.5f : -0.5f) * std::exp(-t * 5.0f);
        } else {              // zap: FM chirp with noise
            ph += (400.0 + 1600.0 * std::exp(-t * 30.0)) / sr;
            s = (float)std::sin(2 * kPiD * ph + 3.0 * std::sin(2 * kPiD * ph * 2.01)) * std::exp(-t * 7.0f) + 0.1f * rng.bi() * std::exp(-t * 20.0f);
        }
        out[(size_t)i * 2] += s;
        out[(size_t)i * 2 + 1] += s;
    }
}

void fill(const SoundRecipe& r, float sr, std::vector<float>& out, int len) {
    const double six = 60.0 / r.bpm / 4.0 * sr;
    static const char* kSn = "--o-o-oooooooooo";
    static const char* kTom = "o-------o-o-o-oo";
    for (int s = 0; s < 16; ++s) {
        if (kSn[s] == 'o') hit(out, len, sr, "snare_acoustic", (int)(s * six), 0.35f + 0.04f * s, 0.0f, r.seed + s, false);
        if (kTom[s] == 'o') hit(out, len, sr, s < 10 ? "tom_high" : s < 13 ? "tom_mid" : "tom_low", (int)(s * six), 0.7f, s < 10 ? 0.3f : -0.3f, r.seed + 50 + s, false);
    }
    hit(out, len, sr, "kick_punch", 0, 0.9f, 0.0f, r.seed + 99, false);
    hit(out, len, sr, "crash", (int)(15.0 * six), 0.6f, 0.0f, r.seed + 98, false);
}
}  // namespace

float soundGenreBpm(SoundGenre g) {
    switch (g) {
        case SoundGenre::FunkTamborzao: return 130.0f;
        case SoundGenre::FunkMandelao: return 150.0f;
        case SoundGenre::BoomBap: return 90.0f;
        case SoundGenre::Trap: return 140.0f;
        case SoundGenre::Drill: return 142.0f;
        case SoundGenre::House: return 124.0f;
        case SoundGenre::Techno: return 132.0f;
        case SoundGenre::Edm: return 128.0f;
        case SoundGenre::Reggaeton: return 95.0f;
        case SoundGenre::Pop: return 118.0f;
        default: return 110.0f;
    }
}

const char* soundGenreId(SoundGenre g) {
    static const char* k[] = {"funk_tamborzao", "funk_mandelao", "boom_bap", "trap", "drill", "house", "techno", "edm", "reggaeton", "pop", "percussion"};
    const int i = (int)g;
    return i >= 0 && i < (int)SoundGenre::Count ? k[i] : "";
}

const char* soundTypeId(SoundType t) {
    static const char* k[] = {"drum_loop", "kick", "snare", "clap", "hat", "perc", "bass_loop", "vocal_chop", "fill", "riser", "impact", "transition", "fx", "perc_loop"};
    const int i = (int)t;
    return i >= 0 && i < (int)SoundType::Count ? k[i] : "";
}

int renderSound(const SoundRecipe& rIn, float sr, std::vector<float>& out) {
    SoundRecipe r = rIn;
    r.bpm = std::max(50.0f, std::min(200.0f, r.bpm > 0 ? r.bpm : soundGenreBpm(r.genre)));
    r.bars = std::max(1, std::min(8, r.bars));
    const double barFrames = 4.0 * 60.0 / r.bpm * sr;
    int len = 0;
    const bool loop = r.type == SoundType::DrumLoop || r.type == SoundType::BassLoop || r.type == SoundType::VocalChop || r.type == SoundType::PercLoop;
    if (loop) len = (int)std::lround(barFrames * r.bars);
    else if (r.type == SoundType::Riser || r.type == SoundType::Transition) len = (int)std::lround(barFrames * r.bars);
    else if (r.type == SoundType::Fill) len = (int)std::lround(barFrames * 1.6);
    else if (r.type == SoundType::Impact) len = (int)(sr * 3.0f);
    else if (r.type == SoundType::FxShot) len = (int)(sr * 1.2f);
    else len = (int)(sr * 1.5f);
    out.assign((size_t)len * 2, 0.0f);
    const Groove& g = groove(r.genre, r.variant);
    auto laneSound = [&](const char* fallback, const char* key) {
        for (const Lane& ln : g.lanes) { if (!ln.sound) break; if (std::strstr(ln.sound, key)) return ln.sound; }
        return fallback;
    };
    switch (r.type) {
        case SoundType::DrumLoop: drumLoop(r, sr, out, len); break;
        case SoundType::PercLoop: { SoundRecipe p = r; p.genre = SoundGenre::Percussion; drumLoop(p, sr, out, len); break; }
        case SoundType::BassLoop: bassLoop(r, sr, out, len); break;
        case SoundType::VocalChop: vocalChops(r, sr, out, len); break;
        case SoundType::Kick: hit(out, len, sr, laneSound("kick_punch", "kick"), 0, 1.0f, 0.0f, r.seed, false, 1.0f + 0.04f * (float)(r.variant % 3 - 1)); break;
        case SoundType::Snare: hit(out, len, sr, laneSound("snare_acoustic", "snare"), 0, 1.0f, 0.0f, r.seed, false); break;
        case SoundType::Clap: hit(out, len, sr, laneSound("clap", "clap"), 0, 1.0f, 0.0f, r.seed, false); break;
        case SoundType::Hat: hit(out, len, sr, laneSound("hat_closed", "hat"), 0, 1.0f, 0.0f, r.seed, false); break;
        case SoundType::Perc: {
            static const char* kP[] = {"conga", "cowbell", "woodblock", "bongo", "snap", "tambourine"};
            hit(out, len, sr, kP[(r.variant + (int)r.genre) % 6], 0, 1.0f, 0.0f, r.seed, false);
            break;
        }
        case SoundType::Fill: fill(r, sr, out, len); break;
        case SoundType::Riser: riser(r, sr, out, len, false); break;
        case SoundType::Transition: riser(r, sr, out, len, true); break;
        case SoundType::Impact: impact(r, sr, out, len); break;
        case SoundType::FxShot: fxShot(r, sr, out, len); break;
        default: break;
    }
    for (float& x : out) if (!std::isfinite(x)) x = 0.0f;
    normalize(out);
    if (!loop) edgeFade(out, sr, 0.5f, 30.0f);
    return len;
}

}  // namespace fx
