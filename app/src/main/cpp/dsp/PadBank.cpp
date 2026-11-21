#include "PadBank.h"

#include <cstdio>
#include <cstring>

namespace fx {

struct PadBank::Pad {
    int effectSlot = -1;  // -1 = sound pad
    bool historyFx = false;
    bool tailFx = false;
    std::unique_ptr<Effect> fxOwner;
    std::atomic<Effect*> fx{nullptr};
    std::atomic<int> source{0};
    std::atomic<float> srcParams[SourceVoice::kMaxParams];
    std::atomic<uint32_t> srcVersion{1};
    std::atomic<float> fxParams[Effect::kMaxParams];
    std::atomic<uint32_t> fxVersion{1};
    std::atomic<float> intensity{1.0f};
    std::atomic<float> gain{1.0f};
    std::atomic<bool> hold{false};
    std::atomic<uint32_t> triggers{0};
    std::atomic<uint32_t> releases{0};
    std::atomic<int> published{0};

    // audio-thread state
    uint32_t seenTriggers = 0, seenReleases = 0, seenStop = 0;
    uint32_t appliedSrc = 0, appliedFx = 0;
    PadState st = PadState::Idle;
    SourceVoice voice;
    Smoother wet, gainSm;
    int preRoll = 0;
    bool fxEngaged = false;
    float quiet = 0.0f;
    float tailTime = 0.0f;
    float hardFade = -1.0f;
};

namespace {
struct DefaultSource { const char* effect; const char* source; };
// Default sound used when an effect pad is pressed in Independent Mode (user can change it).
const DefaultSource kDefaults[] = {
    {"echo", "vocal"}, {"stereo_echo", "vocal"}, {"ping_pong", "clap"}, {"tape_delay", "stab"}, {"analog_delay", "stab"},
    {"digital_delay", "laser"}, {"slapback", "snare"}, {"multi_tap", "clap"}, {"reverse_delay", "vocal"}, {"dub_delay", "siren"},
    {"room_reverb", "clap"}, {"hall_reverb", "vocal"}, {"cathedral_reverb", "vocal"}, {"plate_reverb", "snare"}, {"spring_reverb", "clap"},
    {"shimmer_reverb", "stab"}, {"gated_reverb", "snare"}, {"reverse_reverb", "vocal"}, {"ambient_reverb", "stab"}, {"large_space", "explosion"},
    {"flanger", "drone"}, {"phaser", "drone"}, {"chorus", "drone"}, {"stereo_chorus", "drone"}, {"tremolo", "drone"},
    {"vibrato", "drone"}, {"rotary", "drone"}, {"auto_pan", "drone"}, {"ring_mod", "vocal"}, {"freq_mod", "drone"},
    {"low_pass", "groove"}, {"high_pass", "groove"}, {"band_pass", "groove"}, {"notch", "groove"}, {"comb", "groove"},
    {"wah", "groove"}, {"auto_filter", "groove"}, {"resonant_filter", "groove"}, {"dj_filter", "groove"}, {"formant", "drone"},
    {"distortion", "stab"}, {"overdrive", "stab"}, {"fuzz", "stab"}, {"bitcrusher", "groove"}, {"lofi", "groove"},
    {"saturation", "groove"}, {"vinyl", "stab"}, {"tape_saturation", "groove"}, {"wave_shaper", "drone"}, {"downsampler", "groove"},
    {"pitch_shifter", "vocal"}, {"octaver", "stab"}, {"harmonizer", "vocal"}, {"freq_shifter", "drone"}, {"robot", "phrase"},
    {"glitch", "groove"}, {"stutter", "groove"}, {"freeze", "groove"}, {"tape_stop", "groove"}, {"scratch", "phrase"},
};
constexpr float kPreRollSeconds = 0.75f;
}  // namespace

int PadBank::defaultSourceForEffect(const char* effectId) {
    for (const auto& d : kDefaults)
        if (std::strcmp(d.effect, effectId) == 0) return std::max(0, findSource(d.source));
    return 0;
}

PadBank::PadBank() {
    const auto& reg = effectRegistry();
    const auto& src = sourceRegistry();
    effectPads_ = (int)reg.size();
    for (size_t i = 0; i < reg.size() + src.size(); ++i) {
        auto p = std::make_unique<Pad>();
        if (i < reg.size()) {
            p->effectSlot = (int)i;
            p->tailFx = reg[i].hasTail;
            p->source.store(defaultSourceForEffect(reg[i].id));
            for (int k = 0; k < Effect::kMaxParams; ++k)
                p->fxParams[k].store(k < (int)reg[i].params.size() ? reg[i].params[(size_t)k].def : 0.0f);
        } else {
            p->source.store((int)(i - reg.size()));
            for (int k = 0; k < Effect::kMaxParams; ++k) p->fxParams[k].store(0.0f);
        }
        const auto& si = src[(size_t)p->source.load()];
        for (int k = 0; k < SourceVoice::kMaxParams; ++k)
            p->srcParams[k].store(k < (int)si.params.size() ? si.params[(size_t)k].def : 0.0f);
        pads_.push_back(std::move(p));
    }
}

PadBank::~PadBank() = default;

void PadBank::prepare(float sampleRate) {
    std::lock_guard<std::mutex> lock(control_);
    sr_ = sampleRate;
    for (auto* v : {&srcL_, &srcR_, &dryL_, &dryR_}) v->assign(kMaxBlock, 0.0f);
    for (auto& p : pads_) {
        p->voice.prepare(sr_);
        p->wet.setup(sr_, 12.0f);
        p->gainSm.setup(sr_, 20.0f);
        p->gainSm.snap(p->gain.load());
        p->st = PadState::Idle;
        p->published.store(0);
        if (Effect* fx = p->fx.load(std::memory_order_acquire)) {
            fx->prepare(sr_, kMaxBlock);
            const auto& info = effectRegistry()[(size_t)p->effectSlot];
            for (size_t k = 0; k < info.params.size(); ++k) fx->setParam((int)k, p->fxParams[k].load());
            fx->resetAll();
        }
    }
    prepared_ = true;
}

bool PadBank::configure(int pad) {
    if (pad < 0 || pad >= padCount()) return false;
    Pad& p = *pads_[(size_t)pad];
    if (p.effectSlot < 0) return true;
    if (p.fx.load(std::memory_order_acquire)) return true;
    std::lock_guard<std::mutex> lock(control_);
    if (p.fx.load(std::memory_order_acquire)) return true;
    const auto& info = effectRegistry()[(size_t)p.effectSlot];
    auto fx = info.create();
    fx->prepare(sr_, kMaxBlock);
    for (size_t k = 0; k < info.params.size(); ++k) fx->setParam((int)k, p.fxParams[k].load());
    fx->resetAll();
    p.historyFx = fx->wantsIdleInput();
    p.fxOwner = std::move(fx);
    p.fx.store(p.fxOwner.get(), std::memory_order_release);
    return true;
}

void PadBank::setSource(int pad, int sourceIndex) {
    if (pad < 0 || pad >= padCount()) return;
    const auto& src = sourceRegistry();
    if (sourceIndex < 0 || sourceIndex >= (int)src.size()) return;
    Pad& p = *pads_[(size_t)pad];
    if (p.source.load() == sourceIndex) return;
    p.source.store(sourceIndex);
    const auto& si = src[(size_t)sourceIndex];
    for (int k = 0; k < SourceVoice::kMaxParams; ++k)
        p.srcParams[k].store(k < (int)si.params.size() ? si.params[(size_t)k].def : 0.0f, std::memory_order_relaxed);
    p.srcVersion.fetch_add(1, std::memory_order_release);
}

void PadBank::setSourceParam(int pad, int index, float value) {
    if (pad < 0 || pad >= padCount() || index < 0 || index >= SourceVoice::kMaxParams || !std::isfinite(value)) return;
    Pad& p = *pads_[(size_t)pad];
    const auto& si = sourceRegistry()[(size_t)p.source.load()];
    if (index >= (int)si.params.size()) return;
    const auto& ps = si.params[(size_t)index];
    p.srcParams[index].store(clampf(value, ps.min, ps.max), std::memory_order_relaxed);
    p.srcVersion.fetch_add(1, std::memory_order_release);
}

void PadBank::setEffectParam(int pad, int index, float value) {
    if (pad < 0 || pad >= padCount() || !std::isfinite(value)) return;
    Pad& p = *pads_[(size_t)pad];
    if (p.effectSlot < 0) return;
    const auto& info = effectRegistry()[(size_t)p.effectSlot];
    if (index < 0 || index >= (int)info.params.size()) return;
    const auto& ps = info.params[(size_t)index];
    p.fxParams[index].store(clampf(value, ps.min, ps.max), std::memory_order_relaxed);
    p.fxVersion.fetch_add(1, std::memory_order_release);
}

void PadBank::setIntensity(int pad, float value) {
    if (pad >= 0 && pad < padCount() && std::isfinite(value)) pads_[(size_t)pad]->intensity.store(clampf(value, 0.0f, 1.0f));
}

void PadBank::setGainDb(int pad, float db) {
    if (pad >= 0 && pad < padCount() && std::isfinite(db)) pads_[(size_t)pad]->gain.store(dbToGain(clampf(db, -40.0f, 12.0f)));
}

void PadBank::setHold(int pad, bool hold) {
    if (pad >= 0 && pad < padCount()) pads_[(size_t)pad]->hold.store(hold);
}

void PadBank::trigger(int pad) {
    if (pad >= 0 && pad < padCount()) pads_[(size_t)pad]->triggers.fetch_add(1, std::memory_order_acq_rel);
}

void PadBank::release(int pad) {
    if (pad >= 0 && pad < padCount()) pads_[(size_t)pad]->releases.fetch_add(1, std::memory_order_acq_rel);
}

void PadBank::stopAll(bool cutTails) {
    stopCut_.store(cutTails, std::memory_order_relaxed);
    stopEpoch_.fetch_add(1, std::memory_order_acq_rel);
}

PadState PadBank::state(int pad) const {
    if (pad < 0 || pad >= padCount()) return PadState::Idle;
    return (PadState)pads_[(size_t)pad]->published.load(std::memory_order_relaxed);
}

int PadBank::activeCount() const {
    int c = 0;
    for (auto& p : pads_) c += p->published.load(std::memory_order_relaxed) != 0 ? 1 : 0;
    return c;
}

int PadBank::sourceOf(int pad) const {
    if (pad < 0 || pad >= padCount()) return 0;
    return pads_[(size_t)pad]->source.load();
}

void PadBank::render(float* l, float* r, int n, bool bypassEffects, float globalIntensity) {
    std::fill(l, l + n, 0.0f);
    std::fill(r, r + n, 0.0f);
    if (!prepared_) return;
    int off = 0;
    while (off < n) {
        const int c = std::min(kMaxBlock, n - off);
        for (auto& p : pads_) renderPad(*p, l + off, r + off, c, bypassEffects, globalIntensity);
        off += c;
    }
}

void PadBank::renderPad(Pad& p, float* outL, float* outR, int n, bool bypass, float gInt) {
    // --- events -------------------------------------------------------------------------------
    const uint32_t stopE = stopEpoch_.load(std::memory_order_acquire);
    const uint32_t trig = p.triggers.load(std::memory_order_acquire);
    const uint32_t rel = p.releases.load(std::memory_order_acquire);
    Effect* fx = p.fx.load(std::memory_order_acquire);

    if (stopE != p.seenStop) {
        p.seenStop = stopE;
        // A trigger that arrived together with All Off is discarded.
        p.seenTriggers = trig;
        p.seenReleases = rel;
        if (p.st != PadState::Idle) {
            p.voice.kill();
            if (stopCut_.load(std::memory_order_relaxed)) p.hardFade = 1.0f;
        }
    }
    const uint32_t srcV = p.srcVersion.load(std::memory_order_acquire);
    if (srcV != p.appliedSrc) {
        p.appliedSrc = srcV;
        float sp[SourceVoice::kMaxParams];
        for (int k = 0; k < SourceVoice::kMaxParams; ++k) sp[k] = p.srcParams[k].load(std::memory_order_relaxed);
        p.voice.setParams(sp);
    }
    if (fx) {
        const uint32_t fv = p.fxVersion.load(std::memory_order_acquire);
        if (fv != p.appliedFx) {
            p.appliedFx = fv;
            const int np = (int)effectRegistry()[(size_t)p.effectSlot].params.size();
            for (int k = 0; k < np; ++k) fx->setParam(k, p.fxParams[k].load(std::memory_order_relaxed));
        }
    }
    if (trig != p.seenTriggers) {
        p.seenTriggers = trig;
        p.seenReleases = rel;  // a trigger supersedes older releases
        float sp[SourceVoice::kMaxParams];
        for (int k = 0; k < SourceVoice::kMaxParams; ++k) sp[k] = p.srcParams[k].load(std::memory_order_relaxed);
        p.voice.start(p.source.load(std::memory_order_relaxed), sp, p.hold.load(std::memory_order_relaxed));
        if (fx) {
            if (p.st == PadState::Idle && !p.historyFx) fx->resetAll();  // fresh start; a retrigger keeps ringing tails
            if (p.historyFx) { p.preRoll = (int)(kPreRollSeconds * sr_); p.fxEngaged = false; }
            else { p.preRoll = 0; p.fxEngaged = true; if (p.st == PadState::Idle) fx->onActivate(); }
        }
        if (p.st == PadState::Idle) p.wet.snap(bypass ? 0.0f : p.intensity.load() * gInt);
        p.st = PadState::Playing;
        p.hardFade = -1.0f;
        p.quiet = 0.0f;
        p.tailTime = 0.0f;
    } else if (rel != p.seenReleases) {
        p.seenReleases = rel;
        p.voice.release();
    }
    if (p.st == PadState::Idle) {
        p.published.store(0, std::memory_order_relaxed);
        return;
    }

    // --- render ------------------------------------------------------------------------------
    float* sl = srcL_.data();
    float* sr = srcR_.data();
    const bool sounding = p.voice.render(sl, sr, n);
    p.wet.setTarget(bypass ? 0.0f : p.intensity.load(std::memory_order_relaxed) * gInt);
    p.gainSm.setTarget(p.gain.load(std::memory_order_relaxed));

    float peak = 0.0f;
    if (fx) {
        float* dl = dryL_.data();
        float* dr = dryR_.data();
        std::copy(sl, sl + n, dl);
        std::copy(sr, sr + n, dr);
        if (p.historyFx && !p.fxEngaged) {
            fx->idle(sl, sr, n);  // builds the material the effect will freeze/stutter/brake
            p.preRoll -= n;
            if (p.preRoll <= 0) { p.fxEngaged = true; fx->onActivate(); }
        } else {
            fx->processBlock(sl, sr, n);
            bool bad = false;
            for (int i = 0; i < n; ++i) if (!std::isfinite(sl[i]) || !std::isfinite(sr[i])) { bad = true; break; }
            if (bad) { fx->resetAll(); std::copy(dl, dl + n, sl); std::copy(dr, dr + n, sr); }
        }
        for (int i = 0; i < n; ++i) {
            const float w = p.wet.next();
            sl[i] = dl[i] + w * (sl[i] - dl[i]);
            sr[i] = dr[i] + w * (sr[i] - dr[i]);
        }
    }
    for (int i = 0; i < n; ++i) {
        float g = p.gainSm.next();
        if (p.hardFade >= 0.0f) {
            p.hardFade = std::max(0.0f, p.hardFade - 1.0f / (0.03f * sr_));
            g *= p.hardFade;
        }
        const float a = sl[i] * g, b = sr[i] * g;
        outL[i] += a;
        outR[i] += b;
        peak = std::max(peak, std::max(std::fabs(a), std::fabs(b)));
    }

    // --- state machine -----------------------------------------------------------------------
    if (p.hardFade == 0.0f) {
        p.st = PadState::Idle;
        p.hardFade = -1.0f;
        if (fx) fx->resetAll();
    } else if (!sounding) {
        if (!fx || bypass) {
            p.st = PadState::Idle;
        } else if (!p.tailFx) {
            // Effects without a tail (filters, freeze, stutter, vinyl noise...) can keep producing
            // sound on their own; when the source stops, fade them out quickly.
            if (p.hardFade < 0.0f) p.hardFade = 1.0f;
            p.st = PadState::Tail;
        } else {
            // Source finished: let the effect tail ring until it is inaudible.
            p.st = PadState::Tail;
            p.tailTime += (float)n / sr_;
            p.quiet = peak < 1e-5f ? p.quiet + (float)n / sr_ : 0.0f;
            const float need = p.tailFx ? 3.0f : 0.15f;
            if (p.quiet > need || p.tailTime > 30.0f) {
                if (p.tailTime > 30.0f) p.hardFade = 1.0f;  // runaway feedback: fade out
                else { p.st = PadState::Idle; fx->resetAll(); }
            }
        }
    }
    p.published.store((int)p.st, std::memory_order_relaxed);
}

// ------------------------------------------------------------------------------------------------
namespace {
void esc(std::string& o, const char* s) {
    o += '"';
    for (const char* q = s; q && *q; ++q) {
        if (*q == '"' || *q == '\\') o += '\\';
        o += *q;
    }
    o += '"';
}
void num(std::string& o, float v) {
    char b[32];
    std::snprintf(b, sizeof(b), "%.6g", (double)v);
    o += b;
}
}  // namespace

std::string padCatalogJson() {
    std::string o = "{\"version\":1,\"firstSourcePad\":";
    num(o, (float)effectRegistry().size());
    o += ",\"sources\":[";
    const auto& src = sourceRegistry();
    for (size_t i = 0; i < src.size(); ++i) {
        const auto& s = src[i];
        if (i) o += ',';
        o += "{\"index\":"; num(o, (float)i);
        o += ",\"id\":"; esc(o, s.id);
        o += ",\"name\":"; esc(o, s.name);
        o += ",\"description\":"; esc(o, s.description);
        o += ",\"sustained\":"; o += s.sustained ? "true" : "false";
        o += ",\"holdSustains\":"; o += s.holdSustains ? "true" : "false";
        o += ",\"params\":[";
        for (size_t k = 0; k < s.params.size(); ++k) {
            const auto& p = s.params[k];
            if (k) o += ',';
            o += "{\"id\":"; esc(o, p.id);
            o += ",\"name\":"; esc(o, p.name);
            o += ",\"min\":"; num(o, p.min);
            o += ",\"max\":"; num(o, p.max);
            o += ",\"def\":"; num(o, p.def);
            o += ",\"unit\":"; esc(o, p.unit);
            o += ",\"scale\":";
            o += p.scale == Scale::Log ? "\"log\"" : p.scale == Scale::Integer ? "\"int\"" : p.scale == Scale::Choice ? "\"choice\"" : "\"linear\"";
            o += ",\"choices\":[";
            if (p.choices) {
                std::string c = p.choices;
                size_t st = 0;
                bool first = true;
                while (st <= c.size()) {
                    size_t bar = c.find('|', st);
                    if (bar == std::string::npos) bar = c.size();
                    if (!first) o += ',';
                    esc(o, c.substr(st, bar - st).c_str());
                    first = false;
                    st = bar + 1;
                }
            }
            o += "]}";
        }
        o += "]}";
    }
    o += "],\"effectPads\":[";
    const auto& reg = effectRegistry();
    for (size_t i = 0; i < reg.size(); ++i) {
        if (i) o += ',';
        o += "{\"slot\":"; num(o, (float)i);
        o += ",\"id\":"; esc(o, reg[i].id);
        o += ",\"defaultSource\":"; esc(o, src[(size_t)PadBank::defaultSourceForEffect(reg[i].id)].id);
        o += "}";
    }
    o += "]}";
    return o;
}

}  // namespace fx
