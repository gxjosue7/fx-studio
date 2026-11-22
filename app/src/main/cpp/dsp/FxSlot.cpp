#include "FxSlot.h"

namespace fx {

FxSlot::FxSlot() {
    for (auto& p : params_) p.store(0.0f);
    wet_.setup(48000.0f, 12.0f);
    wet_.snap(0.0f);
}

FxSlot::~FxSlot() {
    delete pending_.exchange(nullptr);
    delete cur_;
    cur_ = nullptr;
}

bool FxSlot::setEffect(int chainIndex, float sampleRate, int maxBlock) {
    if (chainIndex >= chainEffectCount()) return false;
    if (chainIndex < -1) chainIndex = -1;
    if (ctlType_.load() == chainIndex) return true;
    auto* inst = new Instance();
    inst->type = chainIndex;
    const EffectInfo* info = chainEffect(chainIndex);
    if (info) {
        inst->fx = info->create();
        inst->fx->prepare(sampleRate, maxBlock);
    }
    paramType_.store(-2, std::memory_order_release);  // params in flux
    for (int k = 0; k < Effect::kMaxParams; ++k) {
        const float d = info && k < (int)info->params.size() ? info->params[(size_t)k].def : 0.0f;
        params_[k].store(d, std::memory_order_relaxed);
        if (inst->fx) inst->fx->setParam(k, d);
    }
    if (inst->fx) inst->fx->resetAll();
    ctlType_.store(chainIndex);
    paramType_.store(chainIndex, std::memory_order_release);
    version_.fetch_add(1, std::memory_order_release);
    delete pending_.exchange(inst, std::memory_order_acq_rel);  // a previous request never installed
    return true;
}

void FxSlot::setMix(float m) {
    if (std::isfinite(m)) mix_.store(clampf(m, 0.0f, 1.0f), std::memory_order_relaxed);
}

bool FxSlot::setParam(int param, float value) {
    if (!std::isfinite(value)) return false;
    const EffectInfo* info = chainEffect(ctlType_.load());
    if (!info || param < 0 || param >= (int)info->params.size()) return false;
    const auto& ps = info->params[(size_t)param];
    params_[param].store(clampf(value, ps.min, ps.max), std::memory_order_relaxed);
    version_.fetch_add(1, std::memory_order_release);
    return true;
}

void FxSlot::prepare(float sampleRate, int maxBlock) {
    if (Instance* p = pending_.exchange(nullptr)) { delete cur_; cur_ = p; }
    wet_.setup(sampleRate, 12.0f);
    wet_.snap(0.0f);
    wasOn_ = false;
    tailFx_ = false;
    if (cur_ && cur_->fx) {
        const EffectInfo* info = chainEffect(cur_->type);
        cur_->fx->prepare(sampleRate, maxBlock);
        for (size_t k = 0; info && k < info->params.size(); ++k) cur_->fx->setParam((int)k, params_[k].load());
        cur_->fx->resetAll();
        tailFx_ = info && info->hasTail;
    }
    applied_ = 0;
}

bool FxSlot::install(RetireRing& ring) {
    if (!pending_.load(std::memory_order_acquire)) return true;
    if (cur_ && ring.freeSpace() < 1) return false;
    Instance* p = pending_.exchange(nullptr, std::memory_order_acq_rel);
    if (!p) return true;
    if (cur_ && !ring.push(cur_, &deleteInstance)) {  // cannot happen after the check, but never leak
        delete pending_.exchange(p);
        return false;
    }
    cur_ = p;
    applied_ = 0;
    wasOn_ = false;
    wet_.snap(0.0f);
    const EffectInfo* info = chainEffect(p->type);
    tailFx_ = info && info->hasTail;
    return true;
}

void FxSlot::process(float* l, float* r, int n, bool bypass, float tempo, float* dryL, float* dryR, bool& tail) {
    Instance* inst = cur_;
    if (!inst || !inst->fx) return;
    Effect* fx = inst->fx.get();
    fx->setTempo(tempo);
    const bool on = enabled_.load(std::memory_order_relaxed) && !bypass;
    if (on != wasOn_) {
        wasOn_ = on;
        if (on) {
            if (wet_.value() <= 0.0f) fx->resetAll();
            fx->onActivate();
        } else {
            fx->onRelease();
        }
    }
    if (paramType_.load(std::memory_order_acquire) == inst->type) {
        const uint32_t v = version_.load(std::memory_order_acquire);
        if (v != applied_) {
            applied_ = v;
            const EffectInfo* info = chainEffect(inst->type);
            const int np = info ? (int)info->params.size() : 0;
            for (int k = 0; k < np; ++k) fx->setParam(k, params_[k].load(std::memory_order_relaxed));
        }
    }
    wet_.setTarget(on ? mix_.load(std::memory_order_relaxed) : 0.0f);
    if (!on && wet_.settled() && wet_.value() <= 0.0f) {
        if (fx->wantsIdleInput()) fx->idle(l, r, n);
        return;
    }
    std::copy(l, l + n, dryL);
    std::copy(r, r + n, dryR);
    fx->processBlock(l, r, n);
    for (int i = 0; i < n; ++i) {
        if (!std::isfinite(l[i]) || !std::isfinite(r[i])) {
            fx->resetAll();
            std::copy(dryL, dryL + n, l);
            std::copy(dryR, dryR + n, r);
            break;
        }
    }
    for (int i = 0; i < n; ++i) {
        const float w = wet_.next();
        l[i] = dryL[i] + w * (l[i] - dryL[i]);
        r[i] = dryR[i] + w * (r[i] - dryR[i]);
    }
    if (on && tailFx_) tail = true;
}

void FxSlot::onHit() {
    if (cur_ && cur_->fx && enabled_.load(std::memory_order_relaxed) && chainEffectRetriggers(cur_->type)) cur_->fx->onActivate();
}

void FxSlot::resetFx() {
    if (cur_ && cur_->fx) cur_->fx->resetAll();
}

bool FxSlot::active() const {
    return cur_ && cur_->fx && (enabled_.load(std::memory_order_relaxed) || wet_.value() > 0.0f);
}

}  // namespace fx
