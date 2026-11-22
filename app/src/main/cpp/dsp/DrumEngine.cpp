#include "DrumEngine.h"

#include <chrono>
#include <cstdio>
#include <cstring>

namespace fx {

namespace {
struct Range { float mn, mx, def; const char* id; const char* name; const char* unit; };
const Range kPadRanges[DrumEngine::kPadParamCount] = {
    {-40, 6, 0, "volume", "Volume", "dB"},
    {-1, 1, 0, "pan", "Pan", ""},
    {-24, 24, 0, "pitch", "Pitch", "st"},
    {0.1f, 4, 1, "decay", "Decay", "x"},
    {-1, 1, 0, "tone", "Tone", ""},
    {0, 200, 0, "attack", "Attack", "ms"},
    {0, 1, 0.7f, "vel_sens", "Velocity Sens.", "%"},
    {0, 8, 0, "choke", "Choke Group", ""},
    {0, 3, 0, "mode", "Mode", ""},
    {0, 7, 3, "repeat_div", "Repeat Rate", ""},
    {0, 1, 0, "reverb_send", "Reverb Send", "%"},
    {0, 1, 0, "delay_send", "Delay Send", "%"},
    {-1, 6, -1, "group", "Group", ""},
    {0, 4, 0, "note_fx", "Note FX", ""},
    {0, 7, 5, "note_rate", "Note FX Rate", ""},
    {0, 1, 0.5f, "note_amount", "Note FX Amount", "%"},
};
const float kRateBeats[8] = {1.0f, 0.5f, 0.75f, 0.25f, 1.0f / 6.0f, 0.125f, 1.0f / 12.0f, 0.0625f};
const char* kRateNames[8] = {"1/4", "1/8", "1/8 pontuada", "1/16", "1/16 tercina", "1/32", "1/32 tercina", "1/64"};
const float kDelayBeats[6] = {1.0f, 0.5f, 0.75f, 0.25f, 2.0f / 3.0f, 1.0f / 3.0f};

struct GlobalSpec { const char* id; float mn, mx, def; };
const GlobalSpec kGlobalSpecs[] = {
    {"bpm", 40, 300, 120}, {"swing", 0, 1, 0}, {"steps", 1, 32, 16}, {"loop", 0, 1, 1}, {"playing", 0, 1, 0},
    {"record", 0, 1, 0}, {"quantize", 0, 2, 0}, {"master_volume", -40, 6, 0}, {"reverb_return", 0, 1, 0.7f},
    {"reverb_size", 0, 1, 0.45f}, {"reverb_decay", 0.2f, 8, 1.4f}, {"reverb_damping", 0, 1, 0.5f},
    {"delay_return", 0, 1, 0.6f}, {"delay_division", 0, 5, 2}, {"delay_feedback", 0, 0.9f, 0.35f},
    {"delay_tone", 800, 16000, 5000}, {"random_perc", 0, 1, 0}, {"humanize", 0, 1, 0},
};
constexpr int kNamedGlobals = (int)(sizeof(kGlobalSpecs) / sizeof(kGlobalSpecs[0]));
static_assert(kNamedGlobals == DrumEngine::kGroupVolume0, "global table out of sync");

float globalMin(int id) { return id < kNamedGlobals ? kGlobalSpecs[id].mn : id < DrumEngine::kGroupMute0 ? -40.0f : 0.0f; }
float globalMax(int id) { return id < kNamedGlobals ? kGlobalSpecs[id].mx : id < DrumEngine::kGroupMute0 ? 6.0f : 1.0f; }
float globalDef(int id) { return id < kNamedGlobals ? kGlobalSpecs[id].def : 0.0f; }

constexpr int kRetInstance = 0, kRetSample = 1;
}  // namespace

struct DrumEngine::Slot {
    std::atomic<Instance*> pending{nullptr};
    Instance* cur = nullptr;
    std::atomic<int> ctlType{-1};
    std::atomic<int> paramType{-1};
    std::atomic<bool> enabled{false};
    std::atomic<float> mix{1.0f};
    std::atomic<float> params[Effect::kMaxParams];
    std::atomic<uint32_t> version{1};
    uint32_t applied = 0;
    bool wasOn = false;
    bool tailFx = false;
    Smoother wet;
    float instSr = 0.0f;
    Slot() { for (auto& p : params) p.store(0.0f); }
};

struct DrumEngine::Pad {
    std::atomic<int> sound{-1};
    std::atomic<float> p[kPadParamCount];
    std::atomic<uint32_t> triggers{0};
    std::atomic<float> level{0.0f};
    std::unique_ptr<Slot> slots[kPadSlots];
    // audio thread
    Smoother vol;
    float panL = 1.0f, panR = 1.0f;
    bool panInit = false;
    bool snapGain = false;
    int voices = 0;
    bool active = false;
    float quiet = 0.0f, tailTime = 0.0f, meter = 0.0f;
    bool repeatOn = false;
    double repeatNext = 0.0;
    float repeatVel = 1.0f;
    int lastSound = -1;                 // audio-side copy: a change cancels the pad's repeat/scheduled hits
    std::atomic<bool> repeatPub{false};  // published for the UI (pad visibly repeating)
    Pad() {
        for (int k = 0; k < kPadParamCount; ++k) p[k].store(kPadRanges[k].def);
        for (auto& s : slots) s = std::make_unique<Slot>();
    }
    float get(int k) const { return p[k].load(std::memory_order_relaxed); }
};

DrumEngine::DrumEngine() {
    (void)drumRegistry();  // builds/normalises the instrument table off the audio thread
    (void)drumOnlyEffects();
    for (int i = 0; i < kMaxPads; ++i) pads_.push_back(std::make_unique<Pad>());
    for (int i = 0; i < kGroups * kGroupSlots; ++i) groupSlots_.push_back(std::make_unique<Slot>());
    for (int i = 0; i < kMasterSlots; ++i) masterSlots_.push_back(std::make_unique<Slot>());
    for (int i = 0; i < kGlobalCount; ++i) globals_[i].store(globalDef(i));
    for (int t = 0; t < kMaxPads; ++t) {
        for (int s = 0; s < kMaxSteps; ++s) pattern_[t][s].store(0);
        trackMute_[t].store(false);
        trackSolo_[t].store(false);
        skipStep_[t] = -1;
    }
    for (int k = 0; k < kSampleSlots; ++k) { samplePending_[k].store(nullptr); sampleLoaded_[k].store(false); }
}

DrumEngine::~DrumEngine() {
    collect();
    auto freeSlot = [](Slot& s) {
        delete s.pending.exchange(nullptr);
        delete s.cur;
        s.cur = nullptr;
    };
    for (auto& p : pads_) for (auto& s : p->slots) freeSlot(*s);
    for (auto& s : groupSlots_) freeSlot(*s);
    for (auto& s : masterSlots_) freeSlot(*s);
    for (int k = 0; k < kSampleSlots; ++k) {
        delete samplePending_[k].exchange(nullptr);
        delete sampleCur_[k];
        sampleCur_[k] = nullptr;
    }
}

void DrumEngine::prepare(float sampleRate) {
    std::lock_guard<std::mutex> lock(control_);
    sr_ = sampleRate;
    for (auto* v : {&padL_, &padR_, &dryL_, &dryR_, &mstL_, &mstR_, &revInL_, &revInR_, &dlyInL_, &dlyInR_}) v->assign(kMaxBlock, 0.0f);
    for (int g = 0; g < kGroups; ++g) {
        grpL_[g].assign(kMaxBlock, 0.0f);
        grpR_[g].assign(kMaxBlock, 0.0f);
        grpVol_[g].setup(sr_, 20.0f);
        grpVol_[g].snap(1.0f);
        grpQuiet_[g] = 10.0f;
    }
    for (auto& v : voices_) { v.prepare(sr_); v.kill(); v.owner = -1; }
    auto prep = [this](Slot& s) {
        if (Instance* p = s.pending.exchange(nullptr)) { delete s.cur; s.cur = p; s.instSr = sr_; s.applied = 0; }
        s.wet.setup(sr_, 12.0f);
        s.wet.snap(0.0f);
        s.wasOn = false;
        if (s.cur && s.cur->fx) {
            const EffectInfo* info = chainEffect(s.cur->type);
            s.cur->fx->prepare(sr_, kMaxBlock);
            for (size_t k = 0; info && k < info->params.size(); ++k) s.cur->fx->setParam((int)k, s.params[k].load());
            s.cur->fx->resetAll();
            s.tailFx = info && info->hasTail;
        }
        s.applied = 0;
    };
    for (auto& p : pads_) {
        for (auto& s : p->slots) prep(*s);
        p->vol.setup(sr_, 15.0f);
        p->vol.snap(dbToGain(p->get(kVolume)));
        p->panInit = false;
        p->active = false;
        p->repeatOn = false;
        p->voices = 0;
    }
    for (auto& s : groupSlots_) prep(*s);
    for (auto& s : masterSlots_) prep(*s);
    for (int k = 0; k < kSampleSlots; ++k)
        if (SampleData* d = samplePending_[k].exchange(nullptr)) { delete sampleCur_[k]; sampleCur_[k] = d; }
    // retired objects can be freed directly: no audio callback is running
    while (retHead_.load() != retTail_.load()) {
        const Retired& r = retired_[retHead_.load()];
        if (r.kind == kRetInstance) delete static_cast<Instance*>(r.p);
        else delete static_cast<SampleData*>(r.p);
        retHead_.store((retHead_.load() + 1) % kRetireCap);
    }
    masterVol_.setup(sr_, 20.0f);
    masterVol_.snap(dbToGain(globals_[kMasterVolume].load()));
    revRet_.setup(sr_, 20.0f);
    dlyRet_.setup(sr_, 20.0f);
    revRet_.snap(globals_[kReverbReturn].load());
    dlyRet_.snap(globals_[kDelayReturn].load());
    sendRev_.prepare(sr_, 2.0f, 40.0f);
    sendRev_.set(globals_[kReverbSize].load(), globals_[kReverbDecay].load(), globals_[kReverbDamping].load(), 0.75f, 0.15f, 8.0f);
    sendDlyL_.allocate((int)(2.1f * sr_));
    sendDlyR_.allocate((int)(2.1f * sr_));
    sendDlyTime_.setup(sr_, 120.0f);
    sendDlyTime_.snap(beatsToSamples(kDelayBeats[2]));
    for (int c = 0; c < 2; ++c) { sendDlyLp_[c].reset(); sendDlyHp_[c].reset(); sendDlyHp_[c].setCutoff(sr_, 180.0f); }
    sendQuiet_ = 10.0f;
    for (int i = 0; i < kSched; ++i) schedUsed_[i] = false;
    schedCount_ = 0;
    seqPlaying_ = false;
    seqStep_ = -1;
    stepLen_ = sr_ * 60.0 / std::max(1.0f, globals_[kBpm].load()) / 4.0;
    seqPhase_ = 0.0;
    freePhase_ = 0.0;
    stopFade_ = -1.0f;
    curStepPub_.store(-1);
    seenConfig_ = 0;
    seenReset_ = resetEpoch_.load();
    {
        // Taps queued while no stream was running must not fire when it (re)starts.
        std::lock_guard<std::mutex> ev(events_);
        ringHead_.store(ringTail_.load());
    }
    for (auto& p : pads_) { p->lastSound = p->sound.load(); p->repeatPub.store(false); }
    prepared_ = true;
}

double DrumEngine::beatsToSamples(double beats) const {
    return beats * 60.0 / clampf(globals_[kBpm].load(std::memory_order_relaxed), 20.0f, 400.0f) * sr_;
}

// ------------------------------------------------------------------------------------------------
// control API

void DrumEngine::setPadSound(int pad, int sound) {
    if (pad < 0 || pad >= kMaxPads) return;
    const int nSynth = (int)drumRegistry().size();
    const bool ok = sound == -1 || (sound >= 0 && sound < nSynth) || (sound >= kSampleBase && sound < kSampleBase + kSampleSlots);
    if (ok) pads_[(size_t)pad]->sound.store(sound, std::memory_order_release);
}

void DrumEngine::setPadParam(int pad, int param, float value) {
    if (pad < 0 || pad >= kMaxPads || param < 0 || param >= kPadParamCount || !std::isfinite(value)) return;
    const Range& r = kPadRanges[param];
    pads_[(size_t)pad]->p[param].store(clampf(value, r.mn, r.mx), std::memory_order_relaxed);
}

float DrumEngine::padParam(int pad, int param) const {
    if (pad < 0 || pad >= kMaxPads || param < 0 || param >= kPadParamCount) return 0.0f;
    return pads_[(size_t)pad]->get(param);
}

int DrumEngine::padSound(int pad) const {
    return pad >= 0 && pad < kMaxPads ? pads_[(size_t)pad]->sound.load() : -1;
}

void DrumEngine::pushEvent(const Event& e) {
    std::lock_guard<std::mutex> lock(events_);
    const int t = ringTail_.load(std::memory_order_relaxed);
    const int next = (t + 1) % kEventCap;
    if (next == ringHead_.load(std::memory_order_acquire)) { dropped_.fetch_add(1); return; }
    ring_[t] = e;
    ringTail_.store(next, std::memory_order_release);
}

int64_t DrumEngine::steadyNowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

void DrumEngine::trigger(int pad, float velocity) {
    if (pad < 0 || pad >= kMaxPads || !std::isfinite(velocity)) return;
    Event e;
    e.kind = 0;
    e.pad = pad;
    e.vel = clampf(velocity, 0.0f, 1.0f);
    e.ns = clock_();
    pushEvent(e);
}

void DrumEngine::release(int pad) {
    if (pad < 0 || pad >= kMaxPads) return;
    Event e;
    e.kind = 1;
    e.pad = pad;
    e.ns = clock_();
    pushEvent(e);
}

void DrumEngine::stopAll() {
    Event e;
    e.kind = 2;
    e.ns = clock_();
    pushEvent(e);
}

void DrumEngine::perform(int action, float velocity) {
    if (action < 0 || action >= kPerfCount) return;
    Event e;
    e.kind = 3;
    e.pad = action;
    e.vel = clampf(std::isfinite(velocity) ? velocity : 1.0f, 0.0f, 1.0f);
    e.origin = kPerform;
    e.ns = clock_();
    pushEvent(e);
}

bool DrumEngine::repeatActive(int pad) const {
    return pad >= 0 && pad < kMaxPads && pads_[(size_t)pad]->repeatPub.load(std::memory_order_relaxed);
}

DrumEngine::Slot* DrumEngine::slotFor(int target, int slot) {
    if (target >= 0 && target < kMaxPads) return slot >= 0 && slot < kPadSlots ? pads_[(size_t)target]->slots[slot].get() : nullptr;
    if (target >= kTargetGroup && target < kTargetGroup + kGroups)
        return slot >= 0 && slot < kGroupSlots ? groupSlots_[(size_t)((target - kTargetGroup) * kGroupSlots + slot)].get() : nullptr;
    if (target == kTargetMaster) return slot >= 0 && slot < kMasterSlots ? masterSlots_[(size_t)slot].get() : nullptr;
    return nullptr;
}

const DrumEngine::Slot* DrumEngine::slotFor(int target, int slot) const {
    return const_cast<DrumEngine*>(this)->slotFor(target, slot);
}

bool DrumEngine::setSlotEffect(int target, int slot, int chainIndex) {
    std::unique_lock<std::mutex> lock(control_);
    Slot* s = slotFor(target, slot);
    if (!s) return false;
    if (chainIndex >= chainEffectCount()) return false;
    if (chainIndex < -1) chainIndex = -1;
    if (s->ctlType.load() == chainIndex) return true;
    auto* inst = new Instance();
    inst->type = chainIndex;
    const EffectInfo* info = chainEffect(chainIndex);
    if (info) {
        inst->fx = info->create();
        inst->fx->prepare(sr_, kMaxBlock);
    }
    s->paramType.store(-2, std::memory_order_release);  // params in flux
    for (int k = 0; k < Effect::kMaxParams; ++k) {
        const float d = info && k < (int)info->params.size() ? info->params[(size_t)k].def : 0.0f;
        s->params[k].store(d, std::memory_order_relaxed);
        if (inst->fx) inst->fx->setParam(k, d);
    }
    if (inst->fx) inst->fx->resetAll();
    s->ctlType.store(chainIndex);
    s->paramType.store(chainIndex, std::memory_order_release);
    s->version.fetch_add(1, std::memory_order_release);
    delete s->pending.exchange(inst, std::memory_order_acq_rel);  // a previous request never installed
    configEpoch_.fetch_add(1, std::memory_order_release);
    lock.unlock();
    collect();
    return true;
}

void DrumEngine::setSlotEnabled(int target, int slot, bool on) {
    if (Slot* s = slotFor(target, slot)) s->enabled.store(on, std::memory_order_relaxed);
}

void DrumEngine::setSlotMix(int target, int slot, float mix) {
    if (Slot* s = slotFor(target, slot)) if (std::isfinite(mix)) s->mix.store(clampf(mix, 0.0f, 1.0f), std::memory_order_relaxed);
}

void DrumEngine::setSlotParam(int target, int slot, int param, float value) {
    std::lock_guard<std::mutex> lock(control_);
    Slot* s = slotFor(target, slot);
    if (!s || !std::isfinite(value)) return;
    const EffectInfo* info = chainEffect(s->ctlType.load());
    if (!info || param < 0 || param >= (int)info->params.size()) return;
    const auto& ps = info->params[(size_t)param];
    s->params[param].store(clampf(value, ps.min, ps.max), std::memory_order_relaxed);
    s->version.fetch_add(1, std::memory_order_release);
}

int DrumEngine::slotEffect(int target, int slot) const {
    const Slot* s = slotFor(target, slot);
    return s ? s->ctlType.load() : -1;
}

void DrumEngine::setGlobal(int id, float value) {
    if (id < 0 || id >= kGlobalCount || !std::isfinite(value)) return;
    globals_[id].store(clampf(value, globalMin(id), globalMax(id)), std::memory_order_relaxed);
    if (id == kBpm) setDrumTempo(globals_[id].load());
}

float DrumEngine::global(int id) const {
    return id >= 0 && id < kGlobalCount ? globals_[id].load(std::memory_order_relaxed) : 0.0f;
}

void DrumEngine::setStep(int track, int step, int velocity) {
    if (track < 0 || track >= kMaxPads || step < 0 || step >= kMaxSteps) return;
    pattern_[track][step].store((uint8_t)std::max(0, std::min(127, velocity)), std::memory_order_relaxed);
}

int DrumEngine::stepValue(int track, int step) const {
    if (track < 0 || track >= kMaxPads || step < 0 || step >= kMaxSteps) return 0;
    return pattern_[track][step].load(std::memory_order_relaxed);
}

void DrumEngine::clearPattern() {
    for (int t = 0; t < kMaxPads; ++t)
        for (int s = 0; s < kMaxSteps; ++s) pattern_[t][s].store(0, std::memory_order_relaxed);
}

void DrumEngine::setTrackMute(int track, bool mute) { if (track >= 0 && track < kMaxPads) trackMute_[track].store(mute); }
void DrumEngine::setTrackSolo(int track, bool solo) { if (track >= 0 && track < kMaxPads) trackSolo_[track].store(solo); }

bool DrumEngine::loadSample(int slot, const float* interleaved, int frames, int channels, float sampleRate) {
    if (slot < 0 || slot >= kSampleSlots || !interleaved || frames < 2 || channels < 1 || channels > 2) return false;
    if (!(sampleRate >= 8000.0f && sampleRate <= 192000.0f)) return false;
    const int maxFrames = (int)(10.0f * sampleRate);
    frames = std::min(frames, maxFrames);
    auto* d = new SampleData();
    d->frames = frames;
    d->sampleRate = sampleRate;
    d->l.resize((size_t)frames + 1, 0.0f);
    if (channels == 2) d->r.resize((size_t)frames + 1, 0.0f);
    for (int i = 0; i < frames; ++i) {
        const float a = interleaved[(size_t)i * (size_t)channels];
        d->l[(size_t)i] = std::isfinite(a) ? clampf(a, -1.0f, 1.0f) : 0.0f;
        if (channels == 2) {
            const float b = interleaved[(size_t)i * 2 + 1];
            d->r[(size_t)i] = std::isfinite(b) ? clampf(b, -1.0f, 1.0f) : 0.0f;
        }
    }
    delete samplePending_[slot].exchange(d, std::memory_order_acq_rel);
    sampleLoaded_[slot].store(true);
    configEpoch_.fetch_add(1, std::memory_order_release);
    collect();
    return true;
}

void DrumEngine::clearSample(int slot) {
    if (slot < 0 || slot >= kSampleSlots) return;
    delete samplePending_[slot].exchange(new SampleData(), std::memory_order_acq_rel);
    sampleLoaded_[slot].store(false);
    configEpoch_.fetch_add(1, std::memory_order_release);
    collect();
}

bool DrumEngine::sampleLoaded(int slot) const { return slot >= 0 && slot < kSampleSlots && sampleLoaded_[slot].load(); }

uint32_t DrumEngine::triggerCount(int pad) const {
    return pad >= 0 && pad < kMaxPads ? pads_[(size_t)pad]->triggers.load(std::memory_order_relaxed) : 0u;
}

float DrumEngine::padLevel(int pad) const {
    return pad >= 0 && pad < kMaxPads ? pads_[(size_t)pad]->level.load(std::memory_order_relaxed) : 0.0f;
}

void DrumEngine::collect() {
    std::lock_guard<std::mutex> lock(control_);
    int h = retHead_.load(std::memory_order_relaxed);
    while (h != retTail_.load(std::memory_order_acquire)) {
        const Retired r = retired_[h];
        if (r.kind == kRetInstance) delete static_cast<Instance*>(r.p);
        else delete static_cast<SampleData*>(r.p);
        h = (h + 1) % kRetireCap;
        retHead_.store(h, std::memory_order_release);
    }
}

// ------------------------------------------------------------------------------------------------
// audio thread

void DrumEngine::retire(int kind, void* p) {
    const int t = retTail_.load(std::memory_order_relaxed);
    retired_[t] = {kind, p};
    retTail_.store((t + 1) % kRetireCap, std::memory_order_release);
}

void DrumEngine::installPending() {
    // Retire ring space is checked per object; anything that does not fit stays pending and is
    // picked up on a later block (configEpoch is then re-checked because seenConfig_ stays old).
    bool all = true;
    auto freeSpace = [this] {
        const int used = (retTail_.load(std::memory_order_relaxed) - retHead_.load(std::memory_order_acquire) + kRetireCap) % kRetireCap;
        return kRetireCap - 1 - used;
    };
    auto inst = [&](Slot& s) {
        if (!s.pending.load(std::memory_order_acquire)) return;
        if (freeSpace() < 1) { all = false; return; }
        Instance* p = s.pending.exchange(nullptr, std::memory_order_acq_rel);
        if (!p) return;
        if (s.cur) retire(kRetInstance, s.cur);
        s.cur = p;
        s.applied = 0;
        s.wasOn = false;
        s.wet.snap(0.0f);
        const EffectInfo* info = chainEffect(p->type);
        s.tailFx = info && info->hasTail;
    };
    for (auto& pd : pads_) for (auto& s : pd->slots) inst(*s);
    for (auto& s : groupSlots_) inst(*s);
    for (auto& s : masterSlots_) inst(*s);
    for (int k = 0; k < kSampleSlots; ++k) {
        if (!samplePending_[k].load(std::memory_order_acquire)) continue;
        if (freeSpace() < 1) { all = false; continue; }
        SampleData* d = samplePending_[k].exchange(nullptr, std::memory_order_acq_rel);
        if (!d) continue;
        if (sampleCur_[k]) {
            for (auto& v : voices_) if (v.active() && v.sample() == sampleCur_[k]) v.kill();
            retire(kRetSample, sampleCur_[k]);
        }
        sampleCur_[k] = d;
    }
    if (all) seenConfig_ = configEpoch_.load(std::memory_order_acquire);
}

void DrumEngine::schedule(const Event& e) {
    if (schedCount_ >= kSched) { dropped_.fetch_add(1, std::memory_order_relaxed); return; }
    for (int i = 0; i < kSched; ++i) {
        if (!schedUsed_[i]) {
            sched_[i] = e;
            schedUsed_[i] = true;
            ++schedCount_;
            return;
        }
    }
}

void DrumEngine::cancelPad(int pad) {
    for (int i = 0; i < kSched; ++i)
        if (schedUsed_[i] && sched_[i].kind == 0 && sched_[i].pad == pad) { schedUsed_[i] = false; --schedCount_; }
}

void DrumEngine::cancelOrigin(int origin) {
    for (int i = 0; i < kSched; ++i)
        if (schedUsed_[i] && sched_[i].kind == 0 && sched_[i].origin == origin) { schedUsed_[i] = false; --schedCount_; }
}

void DrumEngine::cancelAllHits() {
    for (int i = 0; i < kSched; ++i)
        if (schedUsed_[i] && sched_[i].kind == 0) { schedUsed_[i] = false; --schedCount_; }
}

int DrumEngine::findPadInGroup(int group, int nth) const {
    const auto& reg = drumRegistry();
    int found = 0;
    for (int i = 0; i < kMaxPads; ++i) {
        const Pad& p = *pads_[(size_t)i];
        const int s = p.sound.load(std::memory_order_relaxed);
        if (s < 0) continue;
        int g = (int)p.get(kGroup);
        const bool phrase = s < (int)reg.size() && reg[(size_t)s].phrase != DrumPhrase::None;
        if (g < 0) g = s < (int)reg.size() ? (int)reg[(size_t)s].group : (int)DrumGroup::Perc;
        if (g == group && !phrase) {
            if (found == nth) return i;
            ++found;
        }
    }
    return -1;
}

void DrumEngine::scheduleRoll(int pad, float vel, double at, float stepBeats, int hits, float v0, float v1, int origin) {
    const double len = beatsToSamples(stepBeats);
    for (int k = 0; k < hits; ++k) {
        Event e;
        e.kind = 0;
        e.pad = pad;
        e.fromFx = true;
        e.origin = origin;
        e.at = at + len * k;
        e.vel = vel * lerpf(v0, v1, hits > 1 ? (float)k / (float)(hits - 1) : 1.0f);
        schedule(e);
    }
}

void DrumEngine::schedulePhrase(int pad, int phrase, float vel, double at, int origin) {
    auto rec = [](const char* id) { return std::max(0, findDrum(id)); };
    auto hit = [&](double stepPos, int recipe, float v) {
        Event e;
        e.kind = 0;
        e.pad = pad;
        e.fromFx = true;
        e.origin = origin;
        e.recipe = recipe;
        e.vel = vel * v;
        e.at = at + beatsToSamples(stepPos * 0.25);  // stepPos in 1/16 notes
        schedule(e);
    };
    switch ((DrumPhrase)phrase) {
        case DrumPhrase::SnareRoll: {
            vel *= 0.75f;
            const int s = rec("snare_acoustic");
            for (int k = 0; k < 4; ++k) hit(k, s, 0.35f + 0.07f * (float)k);
            for (int k = 0; k < 8; ++k) hit(4.0 + 0.5 * k, s, 0.62f + 0.38f * (float)k / 7.0f);
            break;
        }
        case DrumPhrase::KickRoll: {
            vel *= 0.5f;  // overlapping kick bodies add up
            const int s = rec("kick_punch");
            for (int k = 0; k < 4; ++k) hit(k, s, 0.5f + 0.06f * (float)k);
            for (int k = 0; k < 8; ++k) hit(4.0 + 0.5 * k, s, 0.7f + 0.3f * (float)k / 7.0f);
            break;
        }
        case DrumPhrase::TomFill: {
            vel *= 0.75f;
            const int h = rec("tom_high"), m = rec("tom_mid"), l = rec("tom_low");
            const int seq[8] = {h, h, m, m, l, l, l, l};
            for (int k = 0; k < 8; ++k) hit(k, seq[k], 0.8f + 0.2f * (float)k / 7.0f);
            break;
        }
        case DrumPhrase::Fill: {
            vel *= 0.75f;
            const int S = rec("snare_acoustic"), H = rec("tom_high"), M = rec("tom_mid"), L = rec("tom_low"),
                      K = rec("kick_punch"), C = rec("crash");
            const int seq[16] = {S, S, S, S, H, H, M, M, L, L, S, H, S, M, L, L};
            const float vv[16] = {0.6f, 0.65f, 0.7f, 0.75f, 0.85f, 0.8f, 0.85f, 0.8f, 0.9f, 0.85f, 0.8f, 0.85f, 0.9f, 0.9f, 0.95f, 1.0f};
            for (int k = 0; k < 16; ++k) hit(k, seq[k], vv[k]);
            hit(16, K, 1.0f);
            hit(16, C, 0.9f);
            break;
        }
        default: break;
    }
}

void DrumEngine::scheduleNoteFx(int pad, float vel, double at, int origin) {
    const Pad& p = *pads_[(size_t)pad];
    const int fx = (int)(p.get(kNoteFx) + 0.5f);
    if (fx == kFxNone) return;
    const float rate = kRateBeats[(int)(p.get(kNoteRate) + 0.5f) & 7];
    const float amt = p.get(kNoteAmount);
    const double len = beatsToSamples(rate);
    auto hit = [&](double t, float v) {
        Event e;
        e.kind = 0;
        e.pad = pad;
        e.fromFx = true;
        e.origin = origin;
        e.at = at + t;
        e.vel = clampf(v, 0.0f, 1.0f);
        schedule(e);
    };
    switch (fx) {
        case kFxDouble: hit(len, vel * (0.55f + 0.35f * amt)); break;
        case kFxTriple: hit(len * 2.0 / 3.0, vel * 0.8f); hit(len * 4.0 / 3.0, vel * (0.5f + 0.4f * amt)); break;
        case kFxRoll: {
            const int hits = 3 + (int)(amt * 13.0f + 0.5f);
            for (int k = 1; k < hits; ++k) hit(len * k, vel * lerpf(0.5f, 1.0f, (float)k / (float)(hits - 1)));
            break;
        }
        case kFxEcho: {
            const int reps = 1 + (int)(amt * 7.0f + 0.5f);
            float v = vel;
            for (int k = 1; k <= reps; ++k) { v *= 0.62f; hit(len * k, v); }
            break;
        }
        default: break;
    }
}

void DrumEngine::startHit(int pad, float vel, int offset, int recipe, bool fromFx, int origin) {
    if (pad < 0 || pad >= kMaxPads) return;
    Pad& p = *pads_[(size_t)pad];
    const auto& reg = drumRegistry();
    const int sound = p.sound.load(std::memory_order_acquire);
    int rec = recipe;
    const SampleData* smp = nullptr;
    if (rec < 0) {
        if (sound < 0) return;
        if (sound >= kSampleBase) {
            smp = sampleCur_[sound - kSampleBase];
            if (!smp || smp->frames < 2) return;
        } else {
            rec = sound;
        }
    }
    if (rec >= (int)reg.size()) return;
    if (!smp && recipe < 0 && reg[(size_t)rec].phrase != DrumPhrase::None) {
        schedulePhrase(pad, (int)reg[(size_t)rec].phrase, vel, (double)offset, origin);
        p.triggers.fetch_add(1, std::memory_order_relaxed);
        return;
    }
    // choke: hits in the same choke group cut each other (open / closed hi-hat)
    const int choke = (int)(p.get(kChoke) + 0.5f);
    if (choke > 0) {
        for (auto& v : voices_) {
            if (!v.active() || v.owner < 0) continue;
            if ((int)(pads_[(size_t)v.owner]->get(kChoke) + 0.5f) == choke) v.fadeOut(6.0f, offset);
        }
    }
    // per-pad polyphony limit
    int count = 0;
    DrumVoice* oldestOwn = nullptr;
    for (auto& v : voices_) {
        if (v.active() && v.owner == pad && !v.fading()) {
            ++count;
            if (!oldestOwn || v.age < oldestOwn->age) oldestOwn = &v;
        }
    }
    if (count >= kPadPoly && oldestOwn) oldestOwn->fadeOut(3.0f, offset);
    // allocate (free voice, else a fading one, else the oldest)
    DrumVoice* slot = nullptr;
    for (auto& v : voices_) if (!v.active()) { slot = &v; break; }
    if (!slot) for (auto& v : voices_) if (v.fading() && (!slot || v.age < slot->age)) slot = &v;
    if (!slot) for (auto& v : voices_) if (!slot || v.age < slot->age) slot = &v;
    slot->kill();

    const float sens = p.get(kVelSens);
    vel = clampf(vel, 0.0f, 1.0f);
    DrumHit h;
    h.recipe = rec < 0 ? 0 : rec;
    h.sample = smp;
    h.velocity = 1.0f - sens * (1.0f - std::pow(vel, 1.5f));
    h.brightness = 1.0f - sens * 0.6f * (1.0f - vel);
    h.pitch = std::pow(2.0f, p.get(kPitch) / 12.0f);
    h.decay = p.get(kDecay);
    h.tone = p.get(kTone);
    h.attackMs = p.get(kAttack);
    h.offset = offset;
    h.seed = ++hitSeed_;
    slot->start(h);
    p.snapGain = true;
    slot->owner = pad;
    slot->age = ++voiceAge_;
    p.triggers.fetch_add(1, std::memory_order_relaxed);
    for (auto& s : p.slots)
        if (s->cur && s->cur->fx && s->enabled.load(std::memory_order_relaxed) && chainEffectRetriggers(s->cur->type)) s->cur->fx->onActivate();
    if (!fromFx) scheduleNoteFx(pad, vel, (double)offset, origin);
}

void DrumEngine::stopNow() {
    for (auto& v : voices_) v.fadeOut(8.0f);
    for (int i = 0; i < kSched; ++i) {
        // keep swung sequencer steps; drop every scheduled hit
        if (schedUsed_[i] && sched_[i].kind == 0) { schedUsed_[i] = false; --schedCount_; }
    }
    for (auto& p : pads_) p->repeatOn = false;
    stopFade_ = 1.0f;
}

void DrumEngine::handleEvent(const Event& e, int offset) {
    switch (e.kind) {
        case 0: {
            if (stopFade_ >= 0.0f) return;
            if (e.fromFx) { startHit(e.pad, e.vel, offset, e.recipe, true, e.origin); return; }
            if (e.recipe == kSeqHit) { startHit(e.pad, e.vel, offset, -1, false, kSequencer); return; }  // sequencer step
            Pad& p = *pads_[(size_t)e.pad];
            const int mode = (int)(p.get(kMode) + 0.5f);
            // live hit while recording: written into the pattern at the quantised step
            if (seqPlaying_ && globals_[kRecord].load(std::memory_order_relaxed) > 0.5f) {
                static const int grid[3] = {1, 2, 4};
                const int q = grid[(int)clampf(globals_[kQuantize].load(), 0.0f, 2.0f)];
                const int steps = std::max(1, (int)globals_[kSteps].load());
                const double pos = (double)std::max(0, seqStep_) + (seqPhase_ + offset) / stepLen_;
                const long tu = (long)std::llround(pos / q) * q;
                const int target = (int)(tu % steps);
                pattern_[e.pad][target].store((uint8_t)std::max(1, (int)(e.vel * 127.0f + 0.5f)), std::memory_order_relaxed);
                if (tu > seqStep_) skipStep_[e.pad] = target;  // already heard live: do not double it
                patternVersion_.fetch_add(1, std::memory_order_relaxed);
            }
            const double div = beatsToSamples(kRateBeats[(int)(p.get(kRepeatDiv) + 0.5f) & 7]);
            if (mode == kRepeat) {
                if (p.repeatOn) { p.repeatOn = false; return; }
                p.repeatOn = true;
                p.repeatVel = e.vel;
                p.repeatNext = offset + div;
            } else if (mode == kRetrigger) {
                p.repeatOn = true;
                p.repeatVel = e.vel;
                p.repeatNext = offset + div;
            }
            startHit(e.pad, e.vel, offset, -1, false, kLive);
            break;
        }
        case 1: {
            Pad& p = *pads_[(size_t)e.pad];
            const int mode = (int)(p.get(kMode) + 0.5f);
            if (mode == kGate) {
                for (auto& v : voices_) if (v.active() && v.owner == e.pad) v.fadeOut(15.0f, offset);
                cancelPad(e.pad);
            } else if (mode == kRetrigger) {
                p.repeatOn = false;
            }
            break;
        }
        case 2: stopNow(); break;
        case 3: {
            if (stopFade_ >= 0.0f) return;
            const double at = seqPlaying_ ? std::max(0.0, stepLen_ - seqPhase_) : (double)offset;
            const int action = e.pad;
            auto fallback = [this](int group) {
                const int p = findPadInGroup(group, 0);
                if (p >= 0) return p;
                for (int i = 0; i < kMaxPads; ++i) if (pads_[(size_t)i]->sound.load() >= 0) return i;
                return -1;
            };
            if (action == kPerfSnareRoll) {
                const int p = findPadInGroup((int)DrumGroup::Snare, 0);
                if (p >= 0) {
                    scheduleRoll(p, e.vel, at, 0.25f, 4, 0.35f, 0.55f, kPerform);
                    scheduleRoll(p, e.vel, at + beatsToSamples(1.0), 0.125f, 8, 0.6f, 1.0f, kPerform);
                } else if ((fallback((int)DrumGroup::Snare)) >= 0) {
                    schedulePhrase(fallback((int)DrumGroup::Snare), (int)DrumPhrase::SnareRoll, e.vel, at, kPerform);
                }
            } else if (action == kPerfKickRoll) {
                const int p = findPadInGroup((int)DrumGroup::Kick, 0);
                if (p >= 0) {
                    scheduleRoll(p, e.vel, at, 0.25f, 4, 0.5f, 0.7f, kPerform);
                    scheduleRoll(p, e.vel, at + beatsToSamples(1.0), 0.125f, 8, 0.7f, 1.0f, kPerform);
                } else if (fallback((int)DrumGroup::Kick) >= 0) {
                    schedulePhrase(fallback((int)DrumGroup::Kick), (int)DrumPhrase::KickRoll, e.vel, at, kPerform);
                }
            } else if (action == kPerfHatRoll) {
                const int p = findPadInGroup((int)DrumGroup::HiHat, 0);
                if (p >= 0) {
                    scheduleRoll(p, e.vel, at, 1.0f / 12.0f, 12, 0.55f, 0.95f, kPerform);
                } else if (fallback((int)DrumGroup::HiHat) >= 0) {
                    const int fp = fallback((int)DrumGroup::HiHat);
                    const int r = std::max(0, findDrum("hat_closed"));
                    const double len = beatsToSamples(1.0 / 12.0);
                    for (int k = 0; k < 12; ++k) {
                        Event x; x.kind = 0; x.pad = fp; x.fromFx = true; x.origin = kPerform; x.recipe = r; x.at = at + len * k;
                        x.vel = e.vel * lerpf(0.55f, 0.95f, (float)k / 11.0f);
                        schedule(x);
                    }
                }
            } else if (action == kPerfFill) {
                const int sn = findPadInGroup((int)DrumGroup::Snare, 0);
                const int t0 = findPadInGroup((int)DrumGroup::Tom, 0), t1 = findPadInGroup((int)DrumGroup::Tom, 1),
                          t2 = findPadInGroup((int)DrumGroup::Tom, 2);
                if (sn >= 0 && t0 >= 0) {
                    const int hi = t0, mid = t1 >= 0 ? t1 : t0, lo = t2 >= 0 ? t2 : mid;
                    const int seq[16] = {sn, sn, sn, sn, hi, hi, mid, mid, lo, lo, sn, hi, sn, mid, lo, lo};
                    const double len = beatsToSamples(0.25);
                    for (int k = 0; k < 16; ++k) {
                        Event x; x.kind = 0; x.pad = seq[k]; x.fromFx = true; x.origin = kPerform; x.at = at + len * k;
                        x.vel = e.vel * (0.65f + 0.35f * (float)k / 15.0f);
                        schedule(x);
                    }
                } else {
                    const int fp = fallback((int)DrumGroup::Snare);
                    if (fp >= 0) schedulePhrase(fp, (int)DrumPhrase::Fill, e.vel, at, kPerform);
                }
            }
            break;
        }
        case 4: fireStep(e.pad, offset); break;
        default: break;
    }
}

float DrumEngine::rand01() {
    rngState_ ^= rngState_ << 13;
    rngState_ ^= rngState_ >> 17;
    rngState_ ^= rngState_ << 5;
    return (float)(rngState_ >> 8) * (1.0f / 16777216.0f);
}

void DrumEngine::randomPerc(int offset, float vel) {
    int list[kMaxPads];
    int cnt = 0;
    // collect every percussion pad in one pass
    const auto& reg = drumRegistry();
    for (int i = 0; i < kMaxPads; ++i) {
        const Pad& p = *pads_[(size_t)i];
        const int s = p.sound.load(std::memory_order_relaxed);
        if (s < 0) continue;
        int g = (int)p.get(kGroup);
        if (g < 0) g = s < (int)reg.size() ? (int)reg[(size_t)s].group : (int)DrumGroup::Perc;
        if (g == (int)DrumGroup::Perc) list[cnt++] = i;
    }
    if (cnt == 0) return;
    const int pick = list[(int)(rand01() * (float)cnt) % cnt];
    startHit(pick, vel, offset, -1, true, kSequencer);
}

void DrumEngine::fireStep(int step, int offset) {
    curStepPub_.store(step, std::memory_order_relaxed);
    bool anySolo = false;
    for (int t = 0; t < kMaxPads; ++t) if (trackSolo_[t].load(std::memory_order_relaxed)) { anySolo = true; break; }
    const float hum = globals_[kHumanize].load(std::memory_order_relaxed);
    auto rnd = [this] { return rand01(); };
    for (int t = 0; t < kMaxPads; ++t) {
        const int v = pattern_[t][step].load(std::memory_order_relaxed);
        if (v == 0) continue;
        if (skipStep_[t] == step) { skipStep_[t] = -1; continue; }
        if (trackMute_[t].load(std::memory_order_relaxed)) continue;
        if (anySolo && !trackSolo_[t].load(std::memory_order_relaxed)) continue;
        float vel = (float)v / 127.0f;
        if (hum > 0.0f) {
            vel *= 1.0f - hum * 0.3f * rnd();
            const double jitter = hum * rnd() * 0.012 * sr_;
            if (jitter >= 1.0) {
                Event e; e.kind = 0; e.pad = t; e.vel = vel; e.at = offset + jitter; e.recipe = kSeqHit; e.origin = kSequencer;
                schedule(e);
                continue;
            }
        }
        Event e;
        e.kind = 0;
        e.pad = t;
        e.vel = vel;
        e.recipe = kSeqHit;
        handleEvent(e, offset);
    }
    // Random Percussion: occasional hits on the kit's percussion pads
    const float dens = globals_[kRandomPerc].load(std::memory_order_relaxed);
    if (dens > 0.0f && rnd() < dens * 0.45f) randomPerc(offset, 0.35f + 0.5f * rnd());
}

void DrumEngine::runSlot(Slot& s, float* l, float* r, int n, bool& tail) {
    Instance* inst = s.cur;
    if (!inst || !inst->fx) return;
    Effect* fx = inst->fx.get();
    const bool on = s.enabled.load(std::memory_order_relaxed) && !bypass_.load(std::memory_order_relaxed);
    if (on != s.wasOn) {
        s.wasOn = on;
        if (on) {
            if (s.wet.value() <= 0.0f) fx->resetAll();
            fx->onActivate();
        } else {
            fx->onRelease();
        }
    }
    if (s.paramType.load(std::memory_order_acquire) == inst->type) {
        const uint32_t v = s.version.load(std::memory_order_acquire);
        if (v != s.applied) {
            s.applied = v;
            const EffectInfo* info = chainEffect(inst->type);
            const int np = info ? (int)info->params.size() : 0;
            for (int k = 0; k < np; ++k) fx->setParam(k, s.params[k].load(std::memory_order_relaxed));
        }
    }
    s.wet.setTarget(on ? s.mix.load(std::memory_order_relaxed) : 0.0f);
    if (!on && s.wet.settled() && s.wet.value() <= 0.0f) {
        if (fx->wantsIdleInput()) fx->idle(l, r, n);
        return;
    }
    float* dl = dryL_.data();
    float* dr = dryR_.data();
    std::copy(l, l + n, dl);
    std::copy(r, r + n, dr);
    fx->processBlock(l, r, n);
    for (int i = 0; i < n; ++i) {
        if (!std::isfinite(l[i]) || !std::isfinite(r[i])) {
            fx->resetAll();
            std::copy(dl, dl + n, l);
            std::copy(dr, dr + n, r);
            break;
        }
    }
    for (int i = 0; i < n; ++i) {
        const float w = s.wet.next();
        l[i] = dl[i] + w * (l[i] - dl[i]);
        r[i] = dr[i] + w * (r[i] - dr[i]);
    }
    if (on && s.tailFx) tail = true;
}

void DrumEngine::renderAdd(float* l, float* r, int n) {
    if (!prepared_) return;
    int off = 0;
    while (off < n) {
        const int c = std::min(kMaxBlock, n - off);
        processBlock(l + off, r + off, c);
        off += c;
    }
}

void DrumEngine::processBlock(float* outL, float* outR, int n) {
    const float bpm = clampf(globals_[kBpm].load(std::memory_order_relaxed), 20.0f, 400.0f);
    setDrumTempo(bpm);
    const double newLen = (double)sr_ * 60.0 / bpm / 4.0;
    if (newLen != stepLen_) {
        const double k = newLen / stepLen_;
        seqPhase_ *= k;
        freePhase_ *= k;
        stepLen_ = newLen;
    }
    if (configEpoch_.load(std::memory_order_acquire) != seenConfig_) installPending();

    // ---- pad state guards --------------------------------------------------------------------
    // A pad whose sound or mode changed (kit load, reorder, new sound, mode edit) loses its
    // repeat and its pending scheduled hits: they belonged to the previous configuration.
    const uint32_t re = resetEpoch_.load(std::memory_order_acquire);
    if (re != seenReset_) {
        seenReset_ = re;
        for (auto& p : pads_) p->repeatOn = false;
        cancelAllHits();
    }
    for (int i = 0; i < kMaxPads; ++i) {
        Pad& p = *pads_[(size_t)i];
        const int snd = p.sound.load(std::memory_order_relaxed);
        if (snd != p.lastSound) {
            p.lastSound = snd;
            p.repeatOn = false;
            cancelPad(i);
        }
        if (p.repeatOn) {
            const int mode = (int)(p.get(kMode) + 0.5f);
            if (mode != kRepeat && mode != kRetrigger) p.repeatOn = false;
        }
    }

    // ---- events --------------------------------------------------------------------------
    int h = ringHead_.load(std::memory_order_relaxed);
    const int t = ringTail_.load(std::memory_order_acquire);
    const int64_t nowNs = h != t ? clock_() : 0;
    while (h != t) {
        Event e = ring_[h];
        h = (h + 1) % kEventCap;
        ringHead_.store(h, std::memory_order_release);
        // Hits and performance commands that waited too long (no stream, reconnecting, other source)
        // are dropped. Releases and Stop always apply: they can only silence.
        if ((e.kind == 0 || e.kind == 3) && nowNs - e.ns > kMaxEventAgeNs) {
            stale_.fetch_add(1, std::memory_order_relaxed);
            continue;
        }
        e.at = -1.0;  // live event
        handleEvent(e, 0);
    }

    const bool wantPlay = globals_[kPlaying].load(std::memory_order_relaxed) > 0.5f;
    if (wantPlay && !seqPlaying_) {
        seqPlaying_ = true;
        seqStep_ = -1;
        seqPhase_ = stepLen_;  // first step fires at offset 0
        for (auto& s : skipStep_) s = -1;
    } else if (!wantPlay && seqPlaying_) {
        seqPlaying_ = false;
        seqStep_ = -1;
        curStepPub_.store(-1, std::memory_order_relaxed);
        for (int i = 0; i < kSched; ++i) if (schedUsed_[i] && sched_[i].kind == 4) { schedUsed_[i] = false; --schedCount_; }
        cancelOrigin(kSequencer);  // echoes / rolls / humanised hits spawned by the pattern
    }
    if (seqPlaying_) {
        const int steps = std::max(1, std::min(kMaxSteps, (int)globals_[kSteps].load(std::memory_order_relaxed)));
        const float swing = globals_[kSwing].load(std::memory_order_relaxed);
        double pos = stepLen_ - seqPhase_;
        while (pos < (double)n) {
            int next = seqStep_ + 1;
            if (next >= steps) {
                if (globals_[kLoop].load(std::memory_order_relaxed) > 0.5f) next = 0;
                else {
                    seqPlaying_ = false;
                    globals_[kPlaying].store(0.0f, std::memory_order_relaxed);
                    curStepPub_.store(-1, std::memory_order_relaxed);
                    cancelOrigin(kSequencer);
                    break;
                }
            }
            seqStep_ = next;
            const int off = std::max(0, (int)pos);
            if ((next & 1) && swing > 0.0f) {
                Event e;
                e.kind = 4;
                e.pad = next;
                e.at = pos + swing * 0.5 * stepLen_;
                schedule(e);
            } else {
                fireStep(next, off);
            }
            pos += stepLen_;
        }
        if (seqPlaying_) seqPhase_ = stepLen_ - (pos - (double)n);
    }
    // Random Percussion only runs inside a playing sequence (fireStep): never on its own clock.
    // scheduled events (rolls, fills, note FX, swung steps, humanised hits)
    for (int pass = 0; pass < 4 && schedCount_ > 0; ++pass) {
        bool any = false;
        for (int i = 0; i < kSched; ++i) {
            if (!schedUsed_[i] || sched_[i].at >= (double)n) continue;
            Event e = sched_[i];
            schedUsed_[i] = false;
            --schedCount_;
            any = true;
            const int off = std::max(0, std::min(n - 1, (int)e.at));
            e.at = 0.0;
            handleEvent(e, off);
        }
        if (!any) break;
    }
    // note repeat / retrigger
    for (int i = 0; i < kMaxPads; ++i) {
        Pad& p = *pads_[(size_t)i];
        if (!p.repeatOn) continue;
        const double div = std::max(32.0, beatsToSamples(kRateBeats[(int)(p.get(kRepeatDiv) + 0.5f) & 7]));
        while (p.repeatNext < (double)n) {
            startHit(i, p.repeatVel, std::max(0, (int)p.repeatNext), -1, true, kLive);
            p.repeatNext += div;
        }
        p.repeatNext -= (double)n;
    }
    for (auto& p : pads_) if (p->repeatPub.load(std::memory_order_relaxed) != p->repeatOn) p->repeatPub.store(p->repeatOn, std::memory_order_relaxed);
    for (int i = 0; i < kSched; ++i) if (schedUsed_[i]) sched_[i].at -= (double)n;

    // ---- render --------------------------------------------------------------------------
    for (int g = 0; g < kGroups; ++g) {
        std::fill(grpL_[g].begin(), grpL_[g].begin() + n, 0.0f);
        std::fill(grpR_[g].begin(), grpR_[g].begin() + n, 0.0f);
    }
    float* rl = revInL_.data(); float* rr = revInR_.data();
    float* yl = dlyInL_.data(); float* yr = dlyInR_.data();
    std::fill(rl, rl + n, 0.0f); std::fill(rr, rr + n, 0.0f);
    std::fill(yl, yl + n, 0.0f); std::fill(yr, yr + n, 0.0f);
    bool revIn = false, dlyIn = false;
    float* pl = padL_.data();
    float* pr = padR_.data();
    const auto& reg = drumRegistry();
    int voicesActive = 0;
    int perPad[kMaxPads] = {};
    for (auto& v : voices_) if (v.active() && v.owner >= 0) { ++voicesActive; ++perPad[v.owner]; }
    activeVoicesPub_.store(voicesActive, std::memory_order_relaxed);

    for (int i = 0; i < kMaxPads; ++i) {
        Pad& p = *pads_[(size_t)i];
        const int nv = perPad[i];
        if (nv == 0 && !p.active) { if (p.meter != 0.0f) { p.meter = 0.0f; p.level.store(0.0f, std::memory_order_relaxed); } continue; }
        std::fill(pl, pl + n, 0.0f);
        std::fill(pr, pr + n, 0.0f);
        int still = 0;
        for (auto& v : voices_) if (v.active() && v.owner == i) { if (v.render(pl, pr, n)) ++still; }
        bool tail = false;
        for (auto& s : p.slots) runSlot(*s, pl, pr, n, tail);
        p.vol.setTarget(dbToGain(p.get(kVolume)));
        if (!p.active || p.snapGain) { p.vol.snap(dbToGain(p.get(kVolume))); p.panInit = false; p.snapGain = false; }  // new hit: no glide from stale values
        // equal-power pan (unity at centre), ramped across the block
        const float th = (p.get(kPan) + 1.0f) * (kPi * 0.25f);
        const float wantL = std::cos(th) * 1.41421356f, wantR = std::sin(th) * 1.41421356f;
        if (!p.panInit) { p.panL = wantL; p.panR = wantR; p.panInit = true; }
        const float dL = (wantL - p.panL) / (float)n, dR = (wantR - p.panR) / (float)n;
        const float rs = p.get(kReverbSend), ds = p.get(kDelaySend);
        int g = (int)(p.get(kGroup) + (p.get(kGroup) >= 0.0f ? 0.5f : -0.5f));
        const int snd = p.sound.load(std::memory_order_relaxed);
        if (g < 0) g = snd >= 0 && snd < (int)reg.size() ? (int)reg[(size_t)snd].group : (int)DrumGroup::Perc;
        g = std::max(0, std::min(kGroups - 1, g));
        float* gl = grpL_[g].data();
        float* gr = grpR_[g].data();
        float peak = 0.0f;
        for (int k = 0; k < n; ++k) {
            const float v = p.vol.next();
            p.panL += dL;
            p.panR += dR;
            const float a = pl[k] * v * p.panL;
            const float b = pr[k] * v * p.panR;
            gl[k] += a;
            gr[k] += b;
            if (rs > 0.0f) { rl[k] += a * rs; rr[k] += b * rs; }
            if (ds > 0.0f) { yl[k] += a * ds; yr[k] += b * ds; }
            peak = std::max(peak, std::max(std::fabs(a), std::fabs(b)));
        }
        if (rs > 0.0f) revIn = true;
        if (ds > 0.0f) dlyIn = true;
        p.meter = std::max(std::min(1.0f, peak), p.meter * 0.82f);
        p.level.store(p.meter, std::memory_order_relaxed);
        if (still > 0) {
            p.active = true;
            p.quiet = 0.0f;
            p.tailTime = 0.0f;
        } else if (tail) {
            p.tailTime += (float)n / sr_;
            p.quiet = peak < 1e-5f ? p.quiet + (float)n / sr_ : 0.0f;
            p.active = !(p.quiet > 2.0f || p.tailTime > 30.0f);
        } else {
            p.active = false;
        }
    }

    // ---- group buses -> master -------------------------------------------------------------
    float* ml = mstL_.data();
    float* mr = mstR_.data();
    std::fill(ml, ml + n, 0.0f);
    std::fill(mr, mr + n, 0.0f);
    for (int g = 0; g < kGroups; ++g) {
        float* gl = grpL_[g].data();
        float* gr = grpR_[g].data();
        float inPk = 0.0f;
        for (int k = 0; k < n; ++k) inPk = std::max(inPk, std::max(std::fabs(gl[k]), std::fabs(gr[k])));
        if (inPk == 0.0f && grpQuiet_[g] > 3.0f) continue;
        bool tail = false;
        for (int s = 0; s < kGroupSlots; ++s) runSlot(*groupSlots_[(size_t)(g * kGroupSlots + s)], gl, gr, n, tail);
        const bool mute = globals_[kGroupMute0 + g].load(std::memory_order_relaxed) > 0.5f;
        grpVol_[g].setTarget(mute ? 0.0f : dbToGain(globals_[kGroupVolume0 + g].load(std::memory_order_relaxed)));
        float outPk = 0.0f;
        for (int k = 0; k < n; ++k) {
            const float v = grpVol_[g].next();
            ml[k] += gl[k] * v;
            mr[k] += gr[k] * v;
            outPk = std::max(outPk, std::fabs(gl[k]));
        }
        grpQuiet_[g] = (outPk < 1e-5f && inPk < 1e-6f) ? grpQuiet_[g] + (float)n / sr_ : 0.0f;
    }

    // ---- sends ----------------------------------------------------------------------------
    if (revIn || dlyIn) sendQuiet_ = 0.0f;
    else sendQuiet_ += (float)n / sr_;
    if (sendQuiet_ < 8.0f) {
        sendRev_.set(globals_[kReverbSize].load(std::memory_order_relaxed), globals_[kReverbDecay].load(std::memory_order_relaxed),
                     globals_[kReverbDamping].load(std::memory_order_relaxed), 0.75f, 0.15f, 8.0f);
        revRet_.setTarget(globals_[kReverbReturn].load(std::memory_order_relaxed));
        dlyRet_.setTarget(globals_[kDelayReturn].load(std::memory_order_relaxed));
        const int div = (int)(clampf(globals_[kDelayDivision].load(std::memory_order_relaxed), 0.0f, 5.0f) + 0.5f);
        sendDlyTime_.setTarget(clampf((float)beatsToSamples(kDelayBeats[div]), 16.0f, sendDlyL_.maxDelay() - 4.0f));
        const float fb = globals_[kDelayFeedback].load(std::memory_order_relaxed);
        const float toneHz = globals_[kDelayTone].load(std::memory_order_relaxed);
        sendDlyLp_[0].setCutoff(sr_, toneHz);
        sendDlyLp_[1].setCutoff(sr_, toneHz);
        for (int k = 0; k < n; ++k) {
            float wl, wr;
            sendRev_.tick(rl[k], rr[k], wl, wr);
            const float rv = revRet_.next();
            ml[k] += wl * rv * 1.4f;
            mr[k] += wr * rv * 1.4f;
            const float dt = sendDlyTime_.next();
            const float al = sendDlyL_.tapLinear(dt), ar = sendDlyR_.tapLinear(dt);
            const float fl = sendDlyHp_[0].highpass(sendDlyLp_[0].lowpass(al));
            const float fr = sendDlyHp_[1].highpass(sendDlyLp_[1].lowpass(ar));
            sendDlyL_.push(flushDenorm(0.5f * (yl[k] + yr[k]) + fr * fb));
            sendDlyR_.push(flushDenorm(fl * fb));
            const float dv = dlyRet_.next();
            ml[k] += al * dv;
            mr[k] += ar * dv;
        }
    }

    // ---- master ---------------------------------------------------------------------------
    bool tail = false;
    for (auto& s : masterSlots_) runSlot(*s, ml, mr, n, tail);
    masterVol_.setTarget(dbToGain(globals_[kMasterVolume].load(std::memory_order_relaxed)));
    const float fadeStep = 1.0f / (0.03f * sr_);
    for (int k = 0; k < n; ++k) {
        float g = masterVol_.next();
        if (stopFade_ >= 0.0f) {
            stopFade_ = std::max(0.0f, stopFade_ - fadeStep);
            g *= stopFade_;
        }
        float a = ml[k] * g, b = mr[k] * g;
        if (!std::isfinite(a)) a = 0.0f;
        if (!std::isfinite(b)) b = 0.0f;
        outL[k] += a;
        outR[k] += b;
    }
    if (stopFade_ == 0.0f) {
        // fully faded: clear every tail so the next hit starts clean
        for (auto& v : voices_) v.kill();
        auto resetSlot = [](Slot& s) { if (s.cur && s.cur->fx) s.cur->fx->resetAll(); };
        for (auto& p : pads_) { for (auto& s : p->slots) resetSlot(*s); p->active = false; p->meter = 0.0f; p->level.store(0.0f); }
        for (auto& s : groupSlots_) resetSlot(*s);
        for (auto& s : masterSlots_) resetSlot(*s);
        sendRev_.clear();
        sendDlyL_.clear();
        sendDlyR_.clear();
        stopFade_ = -1.0f;
    }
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
void num(std::string& o, double v) {
    char b[32];
    std::snprintf(b, sizeof(b), "%.6g", v);
    o += b;
}
void effectJson(std::string& o, int chainIndex, const EffectInfo& e) {
    o += "{\"slot\":"; num(o, chainIndex);
    o += ",\"id\":"; esc(o, e.id);
    o += ",\"name\":"; esc(o, e.name);
    o += ",\"category\":"; esc(o, categoryName(e.category));
    o += ",\"description\":"; esc(o, e.description);
    o += ",\"hasTail\":"; o += e.hasTail ? "true" : "false";
    o += ",\"parallelSafe\":"; o += e.parallelSafe ? "true" : "false";
    o += ",\"params\":[";
    for (size_t k = 0; k < e.params.size(); ++k) {
        const auto& p = e.params[k];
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
}  // namespace

std::string drumCatalogJson() {
    std::string o;
    o.reserve(32768);
    using E = DrumEngine;
    o += "{\"version\":1,\"limits\":{";
    o += "\"maxPads\":"; num(o, E::kMaxPads);
    o += ",\"maxSteps\":"; num(o, E::kMaxSteps);
    o += ",\"voices\":"; num(o, E::kVoices);
    o += ",\"padSlots\":"; num(o, E::kPadSlots);
    o += ",\"groupSlots\":"; num(o, E::kGroupSlots);
    o += ",\"masterSlots\":"; num(o, E::kMasterSlots);
    o += ",\"sampleSlots\":"; num(o, E::kSampleSlots);
    o += ",\"sampleBase\":"; num(o, E::kSampleBase);
    o += ",\"targetGroup\":"; num(o, E::kTargetGroup);
    o += ",\"targetMaster\":"; num(o, E::kTargetMaster);
    o += ",\"rackEffects\":"; num(o, (double)effectRegistry().size());
    o += "},\"groups\":[";
    for (int g = 0; g < E::kGroups; ++g) {
        if (g) o += ',';
        o += "{\"index\":"; num(o, g);
        o += ",\"id\":"; esc(o, drumGroupId(g));
        o += ",\"name\":"; esc(o, drumGroupName(g));
        o += "}";
    }
    o += "],\"sounds\":[";
    const auto& reg = drumRegistry();
    for (size_t i = 0; i < reg.size(); ++i) {
        const auto& r = reg[i];
        if (i) o += ',';
        o += "{\"index\":"; num(o, (double)i);
        o += ",\"id\":"; esc(o, r.id);
        o += ",\"name\":"; esc(o, r.name);
        o += ",\"group\":"; num(o, (int)r.group);
        o += ",\"description\":"; esc(o, r.description);
        o += ",\"choke\":"; num(o, r.choke);
        o += ",\"phrase\":"; o += r.phrase != DrumPhrase::None ? "true" : "false";
        o += "}";
    }
    o += "],\"padParams\":[";
    for (int k = 0; k < E::kPadParamCount; ++k) {
        const Range& r = kPadRanges[k];
        if (k) o += ',';
        o += "{\"index\":"; num(o, k);
        o += ",\"id\":"; esc(o, r.id);
        o += ",\"name\":"; esc(o, r.name);
        o += ",\"min\":"; num(o, r.mn);
        o += ",\"max\":"; num(o, r.mx);
        o += ",\"def\":"; num(o, r.def);
        o += ",\"unit\":"; esc(o, r.unit);
        o += "}";
    }
    o += "],\"rates\":[";
    for (int k = 0; k < 8; ++k) { if (k) o += ','; esc(o, kRateNames[k]); }
    o += "],\"globals\":[";
    for (int k = 0; k < E::kGlobalCount; ++k) {
        if (k) o += ',';
        o += "{\"index\":"; num(o, k);
        std::string id = k < kNamedGlobals ? kGlobalSpecs[k].id
                         : k < E::kGroupMute0 ? std::string("group_volume_") + drumGroupId(k - E::kGroupVolume0)
                                              : std::string("group_mute_") + drumGroupId(k - E::kGroupMute0);
        o += ",\"id\":"; esc(o, id.c_str());
        o += ",\"min\":"; num(o, globalMin(k));
        o += ",\"max\":"; num(o, globalMax(k));
        o += ",\"def\":"; num(o, globalDef(k));
        o += "}";
    }
    o += "],\"library\":[";
    const auto& lib = drumFxLibrary();
    for (size_t i = 0; i < lib.size(); ++i) {
        const int idx = findChainEffect(lib[i].id);
        if (i) o += ',';
        o += "{\"group\":"; esc(o, lib[i].group);
        o += ",\"effect\":";
        if (idx >= 0) effectJson(o, idx, *chainEffect(idx));
        else o += "null";
        o += "}";
    }
    o += "],\"drumEffects\":[";
    const int base = (int)effectRegistry().size();
    const auto& d = drumOnlyEffects();
    for (size_t i = 0; i < d.size(); ++i) {
        if (i) o += ',';
        effectJson(o, base + (int)i, d[i]);
    }
    o += "]}";
    return o;
}

}  // namespace fx
