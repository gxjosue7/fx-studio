#include "FxChain.h"

#include <cstdio>

namespace fx {

struct FxChain::Slot {
    const EffectInfo* info = nullptr;
    std::unique_ptr<Effect> fx;
    int numParams = 0;
    std::atomic<float> target[Effect::kMaxParams];
    std::atomic<uint32_t> version{1};
    std::atomic<bool> enabled{false};
    std::atomic<float> intensity{1.0f};
    std::atomic<int> published{0};

    // audio-thread state
    uint32_t applied = 0;
    SlotState st = SlotState::Off;
    Smoother wet, gate;
    float ramp = 0.0f, rampStep = 0.0f;
    int quietBlocks = 0;
    float tailSamples = 0.0f;
    bool forcedFade = false;
};

FxChain::FxChain() {
    const auto& reg = effectRegistry();
    slots_.reserve(reg.size());
    orderShared_ = std::vector<std::atomic<int>>(reg.size());
    for (size_t i = 0; i < reg.size(); ++i) {
        auto s = std::make_unique<Slot>();
        s->info = &reg[i];
        s->fx = reg[i].create();
        s->numParams = (int)reg[i].params.size();
        for (int k = 0; k < Effect::kMaxParams; ++k)
            s->target[k].store(k < s->numParams ? reg[i].params[(size_t)k].def : 0.0f);
        slots_.push_back(std::move(s));
        orderShared_[i].store((int)i);
        order_.push_back((int)i);
    }
    globals_[(int)GlobalParam::MasterVolumeDb].store(0.0f);
    globals_[(int)GlobalParam::GlobalMix].store(1.0f);
    globals_[(int)GlobalParam::GlobalIntensity].store(1.0f);
    globals_[(int)GlobalParam::Bypass].store(0.0f);
    globals_[(int)GlobalParam::ParallelMode].store(0.0f);
    globals_[(int)GlobalParam::InputGainDb].store(0.0f);
    globals_[(int)GlobalParam::LimiterEnabled].store(1.0f);
}

FxChain::~FxChain() = default;

void FxChain::prepare(float sampleRate) {
    sr_ = sampleRate;
    for (auto& s : slots_) {
        s->fx->prepare(sr_, kMaxBlock);
        for (int k = 0; k < s->numParams; ++k) s->fx->setParam(k, s->target[k].load());
        s->applied = s->version.load();
        s->fx->resetAll();
        s->wet.setup(sr_, 12.0f);
        s->gate.setup(sr_, 8.0f);
        s->wet.snap(0.0f);
        s->gate.snap(1.0f);
        s->st = SlotState::Off;
        s->published.store(0);
    }
    for (auto* v : {&dryL_, &dryR_, &fxL_, &fxR_, &inL_, &inR_}) v->assign(kMaxBlock, 0.0f);
    masterSm_.setup(sr_, 30.0f);
    mixSm_.setup(sr_, 30.0f);
    bypassSm_.setup(sr_, 25.0f);
    parallelSm_.setup(sr_, 40.0f);
    inGainSm_.setup(sr_, 30.0f);
    masterSm_.snap(dbToGain(globals_[(int)GlobalParam::MasterVolumeDb].load()));
    mixSm_.snap(globals_[(int)GlobalParam::GlobalMix].load());
    bypassSm_.snap(globals_[(int)GlobalParam::Bypass].load() > 0.5f ? 1.0f : 0.0f);
    parallelSm_.snap(globals_[(int)GlobalParam::ParallelMode].load() > 0.5f ? 1.0f : 0.0f);
    inGainSm_.snap(dbToGain(globals_[(int)GlobalParam::InputGainDb].load()));
    limGain_ = 1.0f;
    limRelease_ = 1.0f - std::exp(-1.0f / (0.15f * sr_));
    orderSeqLocal_ = 0xFFFFFFFFu;
    prepared_ = true;
}

// ------------------------------------------------------------------------------- control API
void FxChain::setEnabled(int slot, bool on) {
    if (slot >= 0 && slot < slotCount()) slots_[(size_t)slot]->enabled.store(on, std::memory_order_release);
}
bool FxChain::isEnabled(int slot) const {
    return slot >= 0 && slot < slotCount() && slots_[(size_t)slot]->enabled.load(std::memory_order_acquire);
}
void FxChain::setIntensity(int slot, float v) {
    if (slot >= 0 && slot < slotCount() && std::isfinite(v)) slots_[(size_t)slot]->intensity.store(clampf(v, 0.0f, 1.0f));
}
void FxChain::setParam(int slot, int param, float value) {
    if (slot < 0 || slot >= slotCount() || !std::isfinite(value)) return;
    Slot& s = *slots_[(size_t)slot];
    if (param < 0 || param >= s.numParams) return;
    const ParamSpec& ps = s.info->params[(size_t)param];
    s.target[param].store(clampf(value, ps.min, ps.max), std::memory_order_relaxed);
    s.version.fetch_add(1, std::memory_order_release);
}
float FxChain::getParam(int slot, int param) const {
    if (slot < 0 || slot >= slotCount() || param < 0 || param >= Effect::kMaxParams) return 0.0f;
    return slots_[(size_t)slot]->target[param].load();
}
void FxChain::setOrder(const int* order, int count) {
    // Build a full permutation: given slots first (in order), remaining slots after them.
    const int n = slotCount();
    std::vector<int> perm;
    std::vector<bool> used((size_t)n, false);
    for (int i = 0; i < count; ++i) {
        const int s = order[i];
        if (s >= 0 && s < n && !used[(size_t)s]) { perm.push_back(s); used[(size_t)s] = true; }
    }
    for (int s = 0; s < n; ++s) if (!used[(size_t)s]) perm.push_back(s);
    orderSeq_.fetch_add(1, std::memory_order_acq_rel);  // odd: writing
    for (int i = 0; i < n; ++i) orderShared_[(size_t)i].store(perm[(size_t)i], std::memory_order_relaxed);
    orderSeq_.fetch_add(1, std::memory_order_acq_rel);  // even: done
}
void FxChain::setGlobal(GlobalParam p, float v) {
    if (!std::isfinite(v)) return;
    switch (p) {
        case GlobalParam::MasterVolumeDb: v = clampf(v, -60.0f, 12.0f); break;
        case GlobalParam::InputGainDb: v = clampf(v, -24.0f, 24.0f); break;
        case GlobalParam::GlobalMix:
        case GlobalParam::GlobalIntensity: v = clampf(v, 0.0f, 1.0f); break;
        default: break;
    }
    globals_[(int)p].store(v, std::memory_order_relaxed);
}
float FxChain::getGlobal(GlobalParam p) const { return globals_[(int)p].load(std::memory_order_relaxed); }
void FxChain::allOff() {
    for (auto& s : slots_) s->enabled.store(false, std::memory_order_release);
}
SlotState FxChain::slotState(int slot) const {
    if (slot < 0 || slot >= slotCount()) return SlotState::Off;
    return (SlotState)slots_[(size_t)slot]->published.load(std::memory_order_relaxed);
}
int FxChain::activeCount() const {
    int c = 0;
    for (auto& s : slots_) c += s->published.load(std::memory_order_relaxed) != 0 ? 1 : 0;
    return c;
}
void FxChain::readMeters(float& inPeak, float& outPeak, float& minGain) {
    inPeak = inPeak_.exchange(0.0f);
    outPeak = outPeak_.exchange(0.0f);
    minGain = minGain_.exchange(1.0f);
}

// ------------------------------------------------------------------------------- audio thread
void FxChain::pullOrder() {
    const uint32_t s1 = orderSeq_.load(std::memory_order_acquire);
    if (s1 == orderSeqLocal_ || (s1 & 1u)) return;
    int tmp[128];
    const int n = std::min(slotCount(), 128);
    for (int i = 0; i < n; ++i) tmp[i] = orderShared_[(size_t)i].load(std::memory_order_relaxed);
    std::atomic_thread_fence(std::memory_order_acquire);
    if (orderSeq_.load(std::memory_order_relaxed) != s1) return;  // writer raced us; retry next block
    for (int i = 0; i < n; ++i) order_[(size_t)i] = tmp[i];
    orderSeqLocal_ = s1;
}

void FxChain::process(float* l, float* r, int n) {
    if (!prepared_) return;
    int off = 0;
    while (off < n) {
        const int c = std::min(kMaxBlock, n - off);
        processChunk(l + off, r + off, c);
        off += c;
    }
}

void FxChain::processMaster(float* l, float* r, int n) {
    if (!prepared_) return;
    masterSm_.setTarget(dbToGain(globals_[(int)GlobalParam::MasterVolumeDb].load(std::memory_order_relaxed)));
    const bool limiter = globals_[(int)GlobalParam::LimiterEnabled].load(std::memory_order_relaxed) > 0.5f;
    float inPk = 0.0f, outPk = 0.0f, minG = 1.0f;
    bool clipped = false;
    for (int i = 0; i < n; ++i) {
        const float m = masterSm_.next();
        float yl = std::isfinite(l[i]) ? l[i] : 0.0f;
        float yr = std::isfinite(r[i]) ? r[i] : 0.0f;
        inPk = std::max(inPk, std::max(std::fabs(yl), std::fabs(yr)));
        yl *= m;
        yr *= m;
        const float a = std::max(std::fabs(yl), std::fabs(yr));
        if (a > 1.0f) clipped = true;
        if (limiter) {
            const float ceiling = 0.97f;
            const float tgt = a > ceiling ? ceiling / a : 1.0f;
            if (tgt < limGain_) limGain_ = tgt;
            else limGain_ += (tgt - limGain_) * limRelease_;
            if (tgt - limGain_ < 2e-4f) limGain_ = tgt;
            yl *= limGain_;
            yr *= limGain_;
            minG = std::min(minG, limGain_);
        }
        l[i] = clampf(yl, -1.0f, 1.0f);
        r[i] = clampf(yr, -1.0f, 1.0f);
        outPk = std::max(outPk, std::max(std::fabs(l[i]), std::fabs(r[i])));
    }
    if (clipped) clipEvents_.fetch_add(1, std::memory_order_relaxed);
    if (inPk > inPeak_.load(std::memory_order_relaxed)) inPeak_.store(inPk, std::memory_order_relaxed);
    if (outPk > outPeak_.load(std::memory_order_relaxed)) outPeak_.store(outPk, std::memory_order_relaxed);
    if (minG < minGain_.load(std::memory_order_relaxed)) minGain_.store(minG, std::memory_order_relaxed);
}

void FxChain::processSlot(Slot& s, float* l, float* r, int n, bool runChain) {
    Effect& fx = *s.fx;
    // Apply parameter changes published by the UI.
    const uint32_t ver = s.version.load(std::memory_order_acquire);
    if (ver != s.applied) {
        for (int k = 0; k < s.numParams; ++k) fx.setParam(k, s.target[k].load(std::memory_order_relaxed));
        s.applied = ver;
    }
    const bool en = runChain && s.enabled.load(std::memory_order_acquire);
    const float inten = s.intensity.load(std::memory_order_relaxed) * globals_[(int)GlobalParam::GlobalIntensity].load(std::memory_order_relaxed);

    if (s.st == SlotState::Off) {
        if (!en) {
            if (fx.wantsIdleInput()) fx.idle(l, r, n);
            return;
        }
        if (!fx.wantsIdleInput()) fx.resetAll();
        fx.onActivate();
        s.wet.snap(0.0f);
        s.wet.setTarget(inten);
        s.gate.snap(1.0f);
        s.st = SlotState::Active;
        s.forcedFade = false;
    } else if (s.st == SlotState::Active && !en) {
        fx.onRelease();
        s.st = SlotState::Releasing;
        s.quietBlocks = 0;
        s.tailSamples = 0.0f;
        if (s.info->hasTail && runChain) {
            s.gate.setTarget(0.0f);
        } else {
            s.forcedFade = true;
            s.ramp = s.wet.value();
            s.rampStep = s.ramp / std::max(1.0f, msToSamples(fx.releaseMs(), sr_));
        }
    } else if (s.st == SlotState::Releasing && en) {
        // Re-triggered during its release (e.g. rapid HOLD taps): resume without a reset.
        const float current = s.forcedFade ? s.ramp : s.wet.value();
        s.st = SlotState::Active;
        s.forcedFade = false;
        s.gate.setTarget(1.0f);
        s.wet.snap(current);
        fx.onActivate();
    }
    if (s.st == SlotState::Active) s.wet.setTarget(inten);

    float* fl = fxL_.data();
    float* fr = fxR_.data();
    float* il = inL_.data();
    float* ir = inR_.data();
    for (int i = 0; i < n; ++i) {
        const float g = s.gate.next();
        il[i] = l[i] * g;
        ir[i] = r[i] * g;
        fl[i] = il[i];
        fr[i] = ir[i];
    }
    fx.processBlock(fl, fr, n);

    // Guard against NaN/Inf/explosions: drop the block and reset the effect.
    float peak = 0.0f, inPeak = 0.0f;
    bool bad = false;
    for (int i = 0; i < n; ++i) {
        if (!std::isfinite(fl[i]) || !std::isfinite(fr[i])) { bad = true; break; }
        peak = std::max(peak, std::max(std::fabs(fl[i]), std::fabs(fr[i])));
        inPeak = std::max(inPeak, std::max(std::fabs(il[i]), std::fabs(ir[i])));
    }
    // An "explosion" is output far above what the input can justify (or absurdly large).
    // Loud-but-legitimate levels (many effects in series) are left to the output limiter.
    if (bad || peak > 1.0e4f || (peak > 64.0f && peak > 16.0f * inPeak + 64.0f)) {
        fx.resetAll();
        nanResets_.fetch_add(1, std::memory_order_relaxed);
        for (int i = 0; i < n; ++i) { fl[i] = il[i]; fr[i] = ir[i]; }
        peak = 0.0f;
    }
    for (int i = 0; i < n; ++i) {
        float w;
        if (s.forcedFade) {
            s.ramp = std::max(0.0f, s.ramp - s.rampStep);
            w = s.ramp;
        } else {
            w = s.wet.next();
        }
        l[i] += w * (fl[i] - il[i]);
        r[i] += w * (fr[i] - ir[i]);
    }

    if (s.st == SlotState::Releasing) {
        s.tailSamples += (float)n;
        if (s.forcedFade) {
            if (s.ramp <= 0.0f) s.st = SlotState::Off;
        } else {
            // Tail effect: wait until the input gate is closed and the tail is inaudible.
            // Silence must last longer than the longest gap an effect can produce between
            // repeats (multi-tap span / 2 s delays), otherwise a pending echo would be lost.
            if (s.gate.value() < 1e-4f && peak < 1e-5f) s.quietBlocks += n;
            else s.quietBlocks = 0;
            if (s.quietBlocks > (int)(6.5f * sr_)) s.st = SlotState::Off;
            else if (s.tailSamples > 30.0f * sr_) {  // runaway feedback (e.g. dub at >100 %)
                s.forcedFade = true;
                s.ramp = s.wet.value();
                s.rampStep = s.ramp / msToSamples(300.0f, sr_);
            }
        }
    }
    s.published.store((int)s.st, std::memory_order_relaxed);
}

void FxChain::processChunk(float* l, float* r, int n) {
    pullOrder();
    masterSm_.setTarget(dbToGain(globals_[(int)GlobalParam::MasterVolumeDb].load(std::memory_order_relaxed)));
    mixSm_.setTarget(globals_[(int)GlobalParam::GlobalMix].load(std::memory_order_relaxed));
    const bool bypass = globals_[(int)GlobalParam::Bypass].load(std::memory_order_relaxed) > 0.5f;
    bypassSm_.setTarget(bypass ? 1.0f : 0.0f);
    parallelSm_.setTarget(globals_[(int)GlobalParam::ParallelMode].load(std::memory_order_relaxed) > 0.5f ? 1.0f : 0.0f);
    inGainSm_.setTarget(dbToGain(globals_[(int)GlobalParam::InputGainDb].load(std::memory_order_relaxed)));
    const bool limiter = globals_[(int)GlobalParam::LimiterEnabled].load(std::memory_order_relaxed) > 0.5f;

    float inPk = 0.0f;
    for (int i = 0; i < n; ++i) {
        const float g = inGainSm_.next();
        l[i] = std::isfinite(l[i]) ? l[i] * g : 0.0f;
        r[i] = std::isfinite(r[i]) ? r[i] * g : 0.0f;
        dryL_[(size_t)i] = l[i];
        dryR_[(size_t)i] = r[i];
        inPk = std::max(inPk, std::max(std::fabs(l[i]), std::fabs(r[i])));
    }

    // When fully bypassed the chain is idle (saves CPU/battery); history-based effects keep
    // listening so they are ready. On leaving bypass, stale buffers are cleared.
    const bool fullyBypassed = bypass && bypassSm_.settled() && bypassSm_.value() >= 1.0f;
    if (wasBypassed_ && !bypass) {
        for (auto& s : slots_) if (s->st != SlotState::Off && !s->fx->wantsIdleInput()) s->fx->resetAll();
    }
    wasBypassed_ = fullyBypassed;
    for (int idx : order_) processSlot(*slots_[(size_t)idx], l, r, n, !fullyBypassed);

    float outPk = 0.0f, minG = 1.0f;
    bool clipped = false;
    for (int i = 0; i < n; ++i) {
        const float byp = bypassSm_.next();
        const float k = mixSm_.next() * (1.0f - byp);
        const float par = parallelSm_.next() * (1.0f - byp);
        const float m = masterSm_.next();
        float yl = (dryL_[(size_t)i] + (l[i] - dryL_[(size_t)i]) * k - par * dryL_[(size_t)i]) * m;
        float yr = (dryR_[(size_t)i] + (r[i] - dryR_[(size_t)i]) * k - par * dryR_[(size_t)i]) * m;
        const float a = std::max(std::fabs(yl), std::fabs(yr));
        if (a > 1.0f) clipped = true;
        if (limiter) {
            const float ceiling = 0.97f;
            const float tgt = a > ceiling ? ceiling / a : 1.0f;
            if (tgt < limGain_) limGain_ = tgt;
            else limGain_ += (tgt - limGain_) * limRelease_;
            if (tgt - limGain_ < 2e-4f) limGain_ = tgt;  // avoid float stagnation just below unity
            yl *= limGain_;
            yr *= limGain_;
            minG = std::min(minG, limGain_);
        }
        l[i] = clampf(yl, -1.0f, 1.0f);
        r[i] = clampf(yr, -1.0f, 1.0f);
        outPk = std::max(outPk, std::max(std::fabs(l[i]), std::fabs(r[i])));
    }
    if (clipped) clipEvents_.fetch_add(1, std::memory_order_relaxed);
    if (inPk > inPeak_.load(std::memory_order_relaxed)) inPeak_.store(inPk, std::memory_order_relaxed);
    if (outPk > outPeak_.load(std::memory_order_relaxed)) outPeak_.store(outPk, std::memory_order_relaxed);
    if (minG < minGain_.load(std::memory_order_relaxed)) minGain_.store(minG, std::memory_order_relaxed);
}

// ------------------------------------------------------------------------------- catalog JSON
namespace {
void appendEscaped(std::string& out, const char* s) {
    out += '"';
    for (const char* p = s; p && *p; ++p) {
        const char c = *p;
        if (c == '"' || c == '\\') { out += '\\'; out += c; }
        else if (c == '\n') out += "\\n";
        else out += c;
    }
    out += '"';
}
void appendNum(std::string& out, float v) {
    char buf[32];
    std::snprintf(buf, sizeof(buf), "%.6g", (double)v);
    out += buf;
}
}  // namespace

std::string catalogJson() {
    std::string o;
    o.reserve(32768);
    o += "{\"version\":1,\"effects\":[";
    const auto& reg = effectRegistry();
    for (size_t i = 0; i < reg.size(); ++i) {
        const auto& e = reg[i];
        if (i) o += ',';
        o += "{\"slot\":";
        appendNum(o, (float)i);
        o += ",\"id\":"; appendEscaped(o, e.id);
        o += ",\"name\":"; appendEscaped(o, e.name);
        o += ",\"category\":"; appendEscaped(o, categoryName(e.category));
        o += ",\"description\":"; appendEscaped(o, e.description);
        o += ",\"hasTail\":"; o += e.hasTail ? "true" : "false";
        o += ",\"parallelSafe\":"; o += e.parallelSafe ? "true" : "false";
        o += ",\"params\":[";
        for (size_t k = 0; k < e.params.size(); ++k) {
            const auto& p = e.params[k];
            if (k) o += ',';
            o += "{\"id\":"; appendEscaped(o, p.id);
            o += ",\"name\":"; appendEscaped(o, p.name);
            o += ",\"min\":"; appendNum(o, p.min);
            o += ",\"max\":"; appendNum(o, p.max);
            o += ",\"def\":"; appendNum(o, p.def);
            o += ",\"unit\":"; appendEscaped(o, p.unit);
            o += ",\"scale\":";
            switch (p.scale) {
                case Scale::Log: o += "\"log\""; break;
                case Scale::Integer: o += "\"int\""; break;
                case Scale::Choice: o += "\"choice\""; break;
                default: o += "\"linear\""; break;
            }
            o += ",\"choices\":[";
            if (p.choices) {
                std::string c = p.choices;
                size_t start = 0;
                bool first = true;
                while (start <= c.size()) {
                    size_t bar = c.find('|', start);
                    if (bar == std::string::npos) bar = c.size();
                    if (!first) o += ',';
                    appendEscaped(o, c.substr(start, bar - start).c_str());
                    first = false;
                    start = bar + 1;
                }
            }
            o += "]}";
        }
        o += "]}";
    }
    o += "]}";
    return o;
}

}  // namespace fx
