#include "Sources.h"

#include <cstring>

namespace fx {

namespace {
ParamSpec lin(const char* id, const char* name, float mn, float mx, float df, const char* unit = "") {
    return {id, name, mn, mx, df, unit, Scale::Linear, nullptr};
}
ParamSpec lg(const char* id, const char* name, float mn, float mx, float df, const char* unit) {
    return {id, name, mn, mx, df, unit, Scale::Log, nullptr};
}
ParamSpec in(const char* id, const char* name, float mn, float mx, float df, const char* unit = "") {
    return {id, name, mn, mx, df, unit, Scale::Integer, nullptr};
}
ParamSpec ch(const char* id, const char* name, const char* choices, float df, int count) {
    return {id, name, 0.0f, (float)(count - 1), df, "", Scale::Choice, choices};
}
ParamSpec pct(const char* id, const char* name, float df, float mx = 1.0f) { return lin(id, name, 0.0f, mx, df, "%"); }

enum Type {
    kExplosion = 0, kRiser, kDownlifter, kSiren, kAirHorn, kLaser, kSubDrop, kNoiseSweep,
    kVocal, kStab, kKick, kSnare, kClap, kDrone, kGroove, kPhrase, kTypeCount
};

std::vector<SourceInfo> build() {
    std::vector<SourceInfo> v;
    v.push_back({"explosion", "Explosion", "Explosão: grave descendente, ruído filtrado e estalos.", false, false,
                 {lg("pitch", "Pitch", 30, 120, 55, "Hz"), lin("decay", "Decay", 0.5f, 6.0f, 2.5f, "s"), lg("tone", "Tone", 400, 8000, 2500, "Hz"),
                  pct("drive", "Drive", 0.6f)}});
    v.push_back({"riser", "Riser", "Subida de tensão: oscilador e ruído varrendo para cima.", false, true,
                 {lin("length", "Length", 1.0f, 16.0f, 4.0f, "s"), lg("start", "Start", 80, 1000, 200, "Hz"), lin("range", "Range", 1.0f, 4.0f, 2.5f, "oct"),
                  pct("noise", "Noise", 0.5f)}});
    v.push_back({"downlifter", "Downlifter", "Descida: varredura para baixo com ruído.", false, false,
                 {lin("length", "Length", 0.5f, 8.0f, 2.5f, "s"), lg("start", "Start", 300, 4000, 2000, "Hz"), lin("range", "Range", 1.0f, 5.0f, 3.0f, "oct"),
                  pct("noise", "Noise", 0.6f)}});
    v.push_back({"siren", "Siren", "Sirene contínua com LFO de afinação (estilo dub).", true, false,
                 {lg("pitch", "Pitch", 300, 1500, 700, "Hz"), lg("rate", "Rate", 0.2f, 8.0f, 1.5f, "Hz"), lin("depth", "Depth", 0.1f, 1.5f, 0.6f, "oct"),
                  ch("wave", "Wave", "Sine|Square|Saw", 0, 3)}});
    v.push_back({"airhorn", "Air Horn", "Buzina de festa: osciladores desafinados com ataque curvado.", false, true,
                 {lg("pitch", "Pitch", 200, 800, 440, "Hz"), lin("length", "Length", 0.2f, 3.0f, 0.9f, "s"), pct("bend", "Bend", 0.5f),
                  lg("bright", "Brightness", 1000, 8000, 3500, "Hz")}});
    v.push_back({"laser", "Laser", "Zap: queda rápida de afinação com FM.", false, false,
                 {lg("start", "Start", 500, 6000, 2500, "Hz"), lg("end", "End", 40, 800, 160, "Hz"), lin("time", "Time", 0.05f, 1.0f, 0.25f, "s"),
                  pct("fm", "FM", 0.4f)}});
    v.push_back({"subdrop", "Sub Drop", "Queda de grave estilo 808.", false, false,
                 {lg("start", "Start", 60, 300, 150, "Hz"), lg("end", "End", 25, 80, 35, "Hz"), lin("length", "Length", 0.3f, 4.0f, 1.5f, "s"),
                  pct("drive", "Drive", 0.3f)}});
    v.push_back({"noise_sweep", "Noise Sweep", "Varredura de ruído ressonante (subida ou descida).", false, true,
                 {lin("length", "Length", 0.5f, 8.0f, 2.0f, "s"), ch("direction", "Direction", "Up|Down", 0, 2), lin("resonance", "Resonance", 0.5f, 8.0f, 2.0f),
                  pct("width", "Width", 0.7f)}});
    v.push_back({"vocal", "Vocal Hey", "Grito sintetizado (pulso glótico + formantes), sem gravação.", false, false,
                 {lg("pitch", "Pitch", 80, 400, 180, "Hz"), lin("vowel", "Vowel", 0, 4, 1), lin("length", "Length", 0.15f, 1.5f, 0.45f, "s"),
                  pct("breath", "Breath", 0.3f)}});
    v.push_back({"stab", "Chord Stab", "Acorde curto de serras desafinadas com envelope de filtro.", false, false,
                 {in("root", "Root", -12, 12, 0, "st"), ch("chord", "Chord", "Maior|Menor|Sétima|Sus4", 1, 4), lin("decay", "Decay", 0.1f, 2.0f, 0.6f, "s"),
                  lg("cutoff", "Cutoff", 400, 10000, 3000, "Hz")}});
    v.push_back({"kick", "Kick", "Bumbo sintetizado.", false, false,
                 {lin("pitch", "Pitch", 35, 90, 50, "Hz"), lin("decay", "Decay", 0.1f, 1.5f, 0.5f, "s"), pct("punch", "Punch", 0.6f), pct("click", "Click", 0.3f)}});
    v.push_back({"snare", "Snare", "Caixa sintetizada (corpo + esteira).", false, false,
                 {lin("tone", "Tone", 120, 300, 185, "Hz"), lin("decay", "Decay", 0.05f, 0.8f, 0.2f, "s"), pct("snappy", "Snappy", 0.7f),
                  lg("bright", "Brightness", 1000, 8000, 2500, "Hz")}});
    v.push_back({"clap", "Clap", "Palma sintetizada (rajadas de ruído).", false, false,
                 {lin("decay", "Decay", 0.05f, 1.0f, 0.3f, "s"), lg("tone", "Tone", 600, 4000, 1400, "Hz"), lin("spread", "Spread", 5, 30, 11, "ms"),
                  pct("width", "Width", 0.5f)}});
    v.push_back({"drone", "Drone Pad", "Acorde sustentado e evolutivo (base para modulação/filtros).", true, false,
                 {in("root", "Root", -12, 12, 0, "st"), lg("bright", "Brightness", 300, 6000, 1400, "Hz"), pct("detune", "Detune", 0.4f),
                  pct("motion", "Motion", 0.3f)}});
    v.push_back({"groove", "Groove Loop", "Loop rítmico sintetizado (base para glitch, stutter, tape stop, filtros).", true, false,
                 {in("tempo", "Tempo", 70, 160, 100, "BPM"), pct("density", "Density", 0.6f), lg("tone", "Tone", 1500, 12000, 7000, "Hz"),
                  pct("swing", "Swing", 0.1f, 0.5f)}});
    v.push_back({"phrase", "Vocal Phrase", "Frase vocal sintetizada em loop (base para scratch, robot, pitch).", true, false,
                 {lg("pitch", "Pitch", 90, 300, 150, "Hz"), lg("rate", "Rate", 1.0f, 8.0f, 3.0f, "Hz"), pct("variation", "Variation", 0.6f),
                  pct("breath", "Breath", 0.2f)}});
    return v;
}

const float kFormants[5][3] = {{800, 1150, 2900}, {400, 1700, 2600}, {280, 2250, 2950}, {450, 800, 2830}, {325, 700, 2530}};
const float kFormantBw[3] = {80.0f, 100.0f, 130.0f};
const float kFormantGain[3] = {1.0f, 0.55f, 0.3f};
}  // namespace

const std::vector<SourceInfo>& sourceRegistry() {
    static const std::vector<SourceInfo> reg = build();
    return reg;
}

int findSource(const char* id) {
    const auto& r = sourceRegistry();
    for (size_t i = 0; i < r.size(); ++i)
        if (std::strcmp(r[i].id, id) == 0) return (int)i;
    return -1;
}

// ------------------------------------------------------------------------------------------------
float SourceVoice::Saw::next(float hz, float sr) {
    const float dt = clampf(hz / sr, 0.0f, 0.45f);
    ph += dt;
    if (ph >= 1.0f) ph -= 1.0f;
    float y = 2.0f * ph - 1.0f;
    if (ph < dt) { const float t = ph / dt; y -= t + t - t * t - 1.0f; }
    else if (ph > 1.0f - dt) { const float t = (ph - 1.0f) / dt; y -= t * t + t + t + 1.0f; }
    return y;
}

float SourceVoice::Formants::process(float x, float vowel, float sr, int counter) {
    if ((counter & 15) == 0) {
        const float v = clampf(vowel, 0.0f, 4.0f);
        const int a = std::min(3, (int)v);
        const float t = v - (float)a;
        for (int k = 0; k < 3; ++k) {
            const float fr = lerpf(kFormants[a][k], kFormants[a + 1][k], t);
            f[k].set(sr, fr, clampf(fr / kFormantBw[k], 0.5f, 40.0f));
        }
    }
    float y = 0.0f;
    for (int k = 0; k < 3; ++k) {
        f[k].process(x);
        y += f[k].bp * f[k].k * kFormantGain[k];
    }
    return y;
}

void SourceVoice::prepare(float sampleRate) {
    sr_ = sampleRate;
    hatHp_.set(Biquad::HighPass, sr_, 7000.0f, 0.7f);
    snareBp_.set(Biquad::BandPass, sr_, 1800.0f, 0.8f);
    bassLp_.set(Biquad::LowPass, sr_, 700.0f, 0.9f);
    lp1_.setCutoff(sr_, 3000.0f);
    lp2_.setCutoff(sr_, 2500.0f);
}

void SourceVoice::start(int type, const float* params, bool holdMode) {
    type_ = (type >= 0 && type < kTypeCount) ? type : 0;
    setParams(params);
    hold_ = holdMode;
    gate_ = true;
    active_ = true;
    t_ = 0.0f;
    relT_ = -1.0f;
    killFade_ = -1.0f;
    counter_ = 0;
    for (int i = 0; i < 8; ++i) {
        ph_[i] = 0.0f;
        misc_[i] = 0.0f;
        saw_[i].ph = (float)i * 0.37f - std::floor((float)i * 0.37f);
    }
    if (type_ == kSiren) { saw_[0].ph = 0.0f; saw_[1].ph = 0.5f; }
    svfL_.reset(); svfR_.reset(); svf2L_.reset(); svf2R_.reset();
    formL_.reset(); formR_.reset();
    lp1_.reset(); lp2_.reset();
    hatHp_.reset(); snareBp_.reset(); bassLp_.reset();
    step_ = -1;
    stepT_ = 0.0f;
    kickT_ = snareT_ = hatT_ = bassT_ = 9.0f;
    sylVowel_ = sylTarget_ = 1.0f;
    sylPitch_ = 1.0f;
}

void SourceVoice::setParams(const float* params) {
    for (int i = 0; i < kMaxParams; ++i) p_[i] = params[i];
}

void SourceVoice::release() {
    if (!active_ || !gate_) return;
    gate_ = false;
    const auto& info = sourceRegistry()[(size_t)type_];
    float len;
    if (info.sustained) len = type_ == kDrone ? 0.4f : 0.12f;
    else if (hold_) len = info.holdSustains ? 0.08f : 0.03f;  // HOLD: lifting the finger chokes the sound
    else len = 0.05f;                                         // TOGGLE: second tap stops it
    if (relT_ < 0.0f || len < relLen_ - relT_) { relT_ = 0.0f; relLen_ = len; }
}

void SourceVoice::kill() {
    if (!active_) return;
    killFade_ = 1.0f;
    killStep_ = 1.0f / std::max(1.0f, 0.015f * sr_);
}

bool SourceVoice::render(float* l, float* r, int n) {
    if (!active_) {
        std::fill(l, l + n, 0.0f);
        std::fill(r, r + n, 0.0f);
        return false;
    }
    const float dt = 1.0f / sr_;
    for (int i = 0; i < n; ++i) {
        float a = 0.0f, b = 0.0f;
        sample(a, b);
        float g = 1.0f;
        if (relT_ >= 0.0f) {
            g = 1.0f - relT_ / std::max(relLen_, 1e-4f);
            relT_ += dt;
            if (g <= 0.0f) { g = 0.0f; active_ = false; }
        }
        if (killFade_ >= 0.0f) {
            killFade_ -= killStep_;
            if (killFade_ <= 0.0f) { killFade_ = 0.0f; active_ = false; }
            g *= killFade_;
        }
        a *= g;
        b *= g;
        l[i] = std::isfinite(a) ? clampf(a, -2.0f, 2.0f) : 0.0f;
        r[i] = std::isfinite(b) ? clampf(b, -2.0f, 2.0f) : 0.0f;
        t_ += dt;
        ++counter_;
        if (!active_) {
            std::fill(l + i + 1, l + n, 0.0f);
            std::fill(r + i + 1, r + n, 0.0f);
            return false;
        }
    }
    return true;
}

// One sample of the current generator. Natural ends call endSoon() (short fade, then inactive).
void SourceVoice::sample(float& a, float& b) {
    const float t = t_;
    const float sr = sr_;
    auto endSoon = [this](float fade) {
        if (relT_ < 0.0f) { relT_ = 0.0f; relLen_ = fade; }
    };
    auto advance = [sr](float& ph, float hz) {
        ph += hz / sr;
        ph -= std::floor(ph);
        return ph;
    };
    const bool sustaining = hold_ && gate_;
    switch (type_) {
        case kExplosion: {
            const float decay = std::max(0.2f, p_[1]);
            const float f = p_[0] * (1.0f + 3.0f * std::exp(-t / 0.06f));
            const float sub = std::sin(kTwoPi * advance(ph_[0], f)) * std::exp(-6.9f * t / (0.45f * decay));
            if ((counter_ & 31) == 0) {
                const float fc = p_[2] * (0.12f + 0.88f * std::exp(-t / (0.25f * decay)));
                svfL_.set(sr, fc, 0.8f);
                svfR_.set(sr, fc * 1.07f, 0.8f);
            }
            svfL_.process(rngL_.bipolar());
            svfR_.process(rngR_.bipolar());
            const float nenv = std::exp(-6.9f * t / decay) * std::min(1.0f, t / 0.003f);
            if (rngL_.unipolar() < 0.004f * std::exp(-3.0f * t / decay)) misc_[0] = rngL_.bipolar();
            misc_[0] *= 0.9f;
            const float drive = 1.0f + 6.0f * p_[3];
            const float norm = 0.9f / std::sqrt(drive);
            a = fastTanh((0.9f * sub + 1.6f * svfL_.lp * nenv + 0.5f * misc_[0] * nenv) * drive) * norm;
            b = fastTanh((0.9f * sub + 1.6f * svfR_.lp * nenv + 0.35f * misc_[0] * nenv) * drive) * norm;
            if (t > decay) endSoon(0.02f);
            break;
        }
        case kRiser:
        case kDownlifter: {
            const bool up = type_ == kRiser;
            const float len = std::max(0.2f, p_[0]);
            const float pr = std::min(1.0f, t / len);
            const float f = up ? p_[1] * std::pow(2.0f, p_[2] * std::pow(pr, 1.5f)) : p_[1] * std::pow(2.0f, -p_[2] * std::pow(pr, 0.7f));
            const float sa = saw_[0].next(f * 0.996f, sr), sb = saw_[1].next(f * 1.004f, sr);
            if ((counter_ & 31) == 0) {
                const float lpc = up ? 400.0f + 12000.0f * pr * pr : 300.0f + 12000.0f * (1.0f - pr) * (1.0f - pr);
                const float bpc = up ? std::min(9000.0f, 300.0f * std::pow(2.0f, 5.5f * pr)) : std::max(150.0f, 6000.0f * std::pow(2.0f, -5.0f * pr));
                svf2L_.set(sr, lpc, 0.9f); svf2R_.set(sr, lpc, 0.9f);
                svfL_.set(sr, bpc, 1.5f); svfR_.set(sr, bpc * 1.05f, 1.5f);
            }
            svf2L_.process(sa); svf2R_.process(sb);
            svfL_.process(rngL_.bipolar()); svfR_.process(rngR_.bipolar());
            const float amp = (up ? std::pow(pr, 1.3f) : std::pow(1.0f - pr, 1.5f)) * std::min(1.0f, t / 0.015f);
            const float nz = p_[3];
            a = amp * ((1.0f - nz) * svf2L_.lp * 0.45f + nz * svfL_.bp * svfL_.k * 1.8f);
            b = amp * ((1.0f - nz) * svf2R_.lp * 0.45f + nz * svfR_.bp * svfR_.k * 1.8f);
            if (pr >= 1.0f && !(up && sustaining)) endSoon(up ? 0.04f : 0.02f);
            break;
        }
        case kSiren: {
            const float lfo = std::sin(kTwoPi * advance(ph_[1], p_[1]));
            const float f = p_[0] * std::pow(2.0f, p_[2] * lfo);
            float y;
            const int wave = (int)std::lround(p_[3]);
            if (wave == 0) y = std::sin(kTwoPi * advance(ph_[0], f));
            else if (wave == 1) y = 0.5f * (saw_[0].next(f, sr) - saw_[1].next(f, sr));
            else y = saw_[0].next(f, sr);
            lp1_.setCutoff(sr, 5000.0f);
            const float v = lp1_.lowpass(y) * 0.35f * std::min(1.0f, t / 0.02f);
            a = b = v;
            break;
        }
        case kAirHorn: {
            const float f0 = p_[0] * (1.0f - 0.18f * p_[2] * std::exp(-t / 0.06f));
            const float s = saw_[0].next(f0, sr) + saw_[1].next(f0 * 1.006f, sr) + saw_[2].next(f0 * 0.994f, sr) +
                            0.7f * saw_[3].next(f0 * 1.498f, sr);
            if ((counter_ & 31) == 0) svfL_.set(sr, p_[3], 1.4f);
            svfL_.process(s * 0.22f);
            const float v = fastTanh(1.6f * svfL_.lp) * 0.55f * std::min(1.0f, t / 0.008f);
            a = v;
            b = v;
            if (!sustaining && t > p_[1]) endSoon(0.08f);
            break;
        }
        case kLaser: {
            const float T = std::max(0.02f, p_[2]);
            const float pr = std::min(1.0f, t / T);
            const float f = p_[0] * std::pow(p_[1] / p_[0], pr);
            const float idx = p_[3] * 5.0f * (1.0f - pr);
            advance(ph_[1], f * 2.01f);
            const float y = std::sin(kTwoPi * advance(ph_[0], f) + idx * std::sin(kTwoPi * ph_[1]));
            const float v = y * 0.5f * std::exp(-6.9f * t / (1.6f * T)) * std::min(1.0f, t / 0.002f);
            a = b = v;
            if (t > 1.6f * T) endSoon(0.01f);
            break;
        }
        case kSubDrop: {
            const float len = std::max(0.1f, p_[2]);
            const float pr = std::min(1.0f, t / len);
            const float f = p_[0] * std::pow(p_[1] / p_[0], std::pow(pr, 0.6f));
            const float ph = advance(ph_[0], f);
            const float s = std::sin(kTwoPi * ph) + 0.25f * std::sin(2.0f * kTwoPi * ph);
            const float amp = (pr < 0.7f ? 1.0f : std::exp(-6.9f * (pr - 0.7f) / 0.3f)) * std::min(1.0f, t / 0.005f);
            const float drive = 1.0f + 4.0f * p_[3];
            const float v = fastTanh(s * amp * drive) / std::sqrt(drive) * 0.75f;
            a = b = v;
            if (pr >= 1.0f) endSoon(0.01f);
            break;
        }
        case kNoiseSweep: {
            const float len = std::max(0.2f, p_[0]);
            const float pr = std::min(1.0f, t / len);
            const bool up = p_[1] < 0.5f;
            if ((counter_ & 31) == 0) {
                const float c = up ? 150.0f * std::pow(2.0f, 6.5f * pr) : 15000.0f * std::pow(2.0f, -6.5f * pr);
                svfL_.set(sr, c, p_[2]);
                svfR_.set(sr, c * 1.04f, p_[2]);
            }
            svfL_.process(rngL_.bipolar());
            svfR_.process(rngR_.bipolar());
            const bool holdEnd = sustaining && pr >= 1.0f;
            const float amp = std::min(1.0f, pr / 0.15f) * (holdEnd ? 1.0f : std::min(1.0f, (1.0f - pr) / 0.25f));
            const float nl = svfL_.bp * svfL_.k * 1.6f * amp, nr = svfR_.bp * svfR_.k * 1.6f * amp;
            const float mid = 0.5f * (nl + nr), side = 0.5f * (nl - nr) * p_[3];
            a = mid + side;
            b = mid - side;
            if (pr >= 1.0f && !sustaining) endSoon(0.02f);
            break;
        }
        case kVocal: {
            const float len = std::max(0.05f, p_[2]);
            float f = p_[0] * (1.0f + 0.07f * std::exp(-t / 0.05f)) * (1.0f - 0.06f * std::min(1.0f, t / len));
            f *= 1.0f + 0.004f * rngL_.bipolar();
            const float g = lp1_.lowpass(saw_[0].next(f, sr));
            const float x = g * 0.8f + p_[3] * 0.25f * rngR_.bipolar();
            const float vowel = p_[1] + 1.2f * std::min(1.0f, t / len);
            const float y = formL_.process(x, vowel, sr, counter_) * 2.6f;
            const float amp = std::min(1.0f, t / 0.015f) * (t < len ? 1.0f : std::max(0.0f, 1.0f - (t - len) / 0.08f));
            a = b = y * amp;
            if (t > len + 0.08f) endSoon(0.005f);
            break;
        }
        case kStab: {
            static const int iv[4][4] = {{0, 4, 7, 12}, {0, 3, 7, 12}, {0, 4, 7, 10}, {0, 5, 7, 12}};
            const int chord = (int)clampf(std::round(p_[1]), 0.0f, 3.0f);
            const float base = 220.0f * std::pow(2.0f, std::round(p_[0]) / 12.0f);
            float sl = 0.0f, sr2 = 0.0f;
            for (int k = 0; k < 4; ++k) {
                const float f = base * std::pow(2.0f, (float)iv[chord][k] / 12.0f);
                sl += saw_[2 * k].next(f * 0.996f, sr);
                sr2 += saw_[2 * k + 1].next(f * 1.004f, sr);
            }
            const float decay = std::max(0.05f, p_[2]);
            if ((counter_ & 31) == 0) {
                const float fc = 200.0f + (p_[3] - 200.0f) * std::exp(-6.9f * t / (0.7f * decay));
                svfL_.set(sr, fc, 1.2f);
                svfR_.set(sr, fc, 1.2f);
            }
            svfL_.process(sl);
            svfR_.process(sr2);
            const float amp = std::exp(-6.9f * t / decay) * std::min(1.0f, t / 0.002f) * 0.18f;
            a = svfL_.lp * amp;
            b = svfR_.lp * amp;
            if (t > decay) endSoon(0.01f);
            break;
        }
        case kKick: {
            const float decay = std::max(0.05f, p_[1]);
            const float f = p_[0] * (1.0f + p_[2] * 5.0f * std::exp(-t / 0.035f));
            const float s = std::sin(kTwoPi * advance(ph_[0], f)) * std::exp(-6.9f * t / decay);
            const float click = t < 0.003f ? rngL_.bipolar() * p_[3] * (1.0f - t / 0.003f) : 0.0f;
            a = b = fastTanh(1.2f * (s + click)) * 0.8f;
            if (t > decay) endSoon(0.005f);
            break;
        }
        case kSnare: {
            const float decay = std::max(0.03f, p_[1]);
            const float body = std::sin(kTwoPi * advance(ph_[0], p_[0])) + 0.5f * std::sin(kTwoPi * advance(ph_[1], p_[0] * 1.6f));
            if ((counter_ & 63) == 0) { svfL_.set(sr, p_[3], 0.8f); svfR_.set(sr, p_[3] * 1.06f, 0.8f); }
            svfL_.process(rngL_.bipolar());
            svfR_.process(rngR_.bipolar());
            const float benv = std::exp(-6.9f * t / (0.5f * decay)), nenv = std::exp(-6.9f * t / decay) * p_[2];
            a = 0.3f * body * benv + 1.3f * svfL_.bp * svfL_.k * nenv;
            b = 0.3f * body * benv + 1.3f * svfR_.bp * svfR_.k * nenv;
            if (t > decay) endSoon(0.005f);
            break;
        }
        case kClap: {
            const float sp = p_[2] * 0.001f;
            const float decay = std::max(0.03f, p_[0]);
            float e = 0.0f;
            for (int k = 0; k < 3; ++k) {
                const float tk = t - (float)k * sp;
                if (tk >= 0.0f) e += std::exp(-tk / 0.006f);
            }
            if (t >= 2.0f * sp) e += 0.6f * std::exp(-6.9f * (t - 2.0f * sp) / decay);
            if ((counter_ & 63) == 0) { svfL_.set(sr, p_[1], 1.2f); svfR_.set(sr, p_[1] * 1.05f, 1.2f); }
            const float nl = rngL_.bipolar();
            const float nr = lerpf(nl, rngR_.bipolar(), p_[3]);
            svfL_.process(nl);
            svfR_.process(nr);
            a = svfL_.bp * svfL_.k * e * 2.2f;
            b = svfR_.bp * svfR_.k * e * 2.2f;
            if (t > 2.0f * sp + decay) endSoon(0.005f);
            break;
        }
        case kDrone: {
            static const int iv[4] = {0, 7, 12, 16};
            const float base = 110.0f * std::pow(2.0f, std::round(p_[0]) / 12.0f);
            const float cents = 3.0f + 12.0f * p_[2];
            const float dl = std::pow(2.0f, -cents / 1200.0f), dr = std::pow(2.0f, cents / 1200.0f);
            float sl = 0.0f, sr2 = 0.0f;
            for (int k = 0; k < 4; ++k) {
                const float f = base * std::pow(2.0f, (float)iv[k] / 12.0f);
                sl += saw_[2 * k].next(f * dl, sr);
                sr2 += saw_[2 * k + 1].next(f * dr, sr);
            }
            if ((counter_ & 63) == 0) {
                const float fc = p_[1] * (1.0f + 0.5f * p_[3] * std::sin(kTwoPi * 0.15f * t));
                svfL_.set(sr, fc, 0.9f);
                svfR_.set(sr, fc * 1.03f, 0.9f);
            }
            svfL_.process(sl);
            svfR_.process(sr2);
            const float amp = std::min(1.0f, t / 0.3f) * 0.16f;
            a = svfL_.lp * amp;
            b = svfR_.lp * amp;
            break;
        }
        case kGroove: {
            static const float kRoots[4] = {55.0f, 43.65f, 65.41f, 49.0f};
            const float stepLen = 60.0f / std::max(40.0f, p_[0]) / 4.0f;
            const float swing = clampf(p_[3], 0.0f, 0.5f);
            const float curLen = stepLen * ((step_ & 1) ? (1.0f - swing) : (1.0f + swing));
            const float dt = 1.0f / sr;
            stepT_ += dt;
            if (step_ < 0 || stepT_ >= curLen) {
                if (step_ >= 0) stepT_ -= curLen; else stepT_ = 0.0f;
                step_ = (step_ + 1) & 15;
                if (step_ == 0) misc_[3] = (float)(((int)misc_[3] + 1) & 3);
                if (step_ % 4 == 0 || step_ == 10) { kickT_ = 0.0f; ph_[0] = 0.0f; }
                if (step_ == 4 || step_ == 12) { snareT_ = 0.0f; misc_[2] = 1.0f; }
                else if ((step_ == 7 || step_ == 15) && p_[1] > 0.75f) { snareT_ = 0.0f; misc_[2] = 0.3f; }
                if (p_[1] > 0.45f || (step_ % 2 == 0)) { hatT_ = 0.0f; misc_[1] = step_ == 14 ? 1.0f : 0.0f; }
                if (step_ % 2 == 0) bassT_ = 0.0f;
            }
            float kick = 0.0f, snare = 0.0f, hat = 0.0f, bass = 0.0f;
            if (kickT_ < 0.6f) {
                const float f = 48.0f + 110.0f * std::exp(-kickT_ / 0.03f);
                kick = std::sin(kTwoPi * advance(ph_[0], f)) * std::exp(-kickT_ / 0.22f) * 0.9f;
                kickT_ += dt;
            }
            if (snareT_ < 0.5f) {
                snare = (snareBp_.process(rngL_.bipolar()) * std::exp(-snareT_ / 0.12f) * 1.6f +
                         std::sin(kTwoPi * advance(ph_[1], 185.0f)) * std::exp(-snareT_ / 0.05f) * 0.35f) * misc_[2];
                snareT_ += dt;
            }
            if (hatT_ < 0.4f) {
                lp2_.setCutoff(sr, p_[2]);
                hat = lp2_.lowpass(hatHp_.process(rngR_.bipolar())) * std::exp(-hatT_ / (misc_[1] > 0.5f ? 0.12f : 0.025f)) * 0.5f;
                hatT_ += dt;
            }
            {
                const float env = std::exp(-bassT_ / 0.18f);
                bass = bassLp_.process(saw_[0].next(kRoots[(int)misc_[3]], sr)) * env * 0.45f;
                bassT_ += dt;
            }
            const float centre = (kick + snare + bass) * 0.4f;
            a = centre + hat * 0.32f;
            b = centre + hat * 0.48f;
            break;
        }
        case kPhrase: {
            const float rate = std::max(0.5f, p_[1]);
            const float syl = 1.0f / rate;
            const float dt = 1.0f / sr;
            stepT_ += dt;
            if (step_ < 0 || stepT_ >= syl) {
                stepT_ = step_ < 0 ? 0.0f : stepT_ - syl;
                step_ = (step_ + 1) & 255;
                static const float pattern[8] = {0.0f, 3.0f, 1.0f, 4.0f, 0.0f, 2.0f, 3.0f, 1.0f};
                const float var = p_[2];
                sylTarget_ = clampf(lerpf(pattern[step_ & 7], rngL_.unipolar() * 4.0f, var), 0.0f, 4.0f);
                sylPitch_ = std::pow(2.0f, var * 2.0f * rngL_.bipolar() / 12.0f);
            }
            sylVowel_ += (sylTarget_ - sylVowel_) * 0.003f;
            const float st = stepT_ / syl;
            const float env = std::min(1.0f, stepT_ / 0.012f) * (st < 0.75f ? 1.0f : std::max(0.0f, 1.0f - (st - 0.75f) / 0.2f));
            const float f = p_[0] * sylPitch_ * (1.0f + 0.01f * std::sin(kTwoPi * 5.5f * t));
            const float g = lp1_.lowpass(saw_[0].next(f, sr));
            const float x = g * 0.8f + p_[3] * 0.25f * rngR_.bipolar();
            const float y = formL_.process(x, sylVowel_, sr, counter_) * 2.4f * env;
            a = b = y;
            break;
        }
        default: a = b = 0.0f; break;
    }
}

float SourceVoice::env(float) { return 1.0f; }

}  // namespace fx
