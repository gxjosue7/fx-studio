#include "DjEngine.h"

#include <chrono>

namespace fx {

namespace {
alignas(8) char gNoChangeTag;  // its address marks "no pending load" (never dereferenced)
DjTrack* const kNoChange = reinterpret_cast<DjTrack*>(&gNoChangeTag);

struct Range { float mn, mx, def; };
const Range kDeckRanges[DjEngine::kDeckParamCount] = {
    {-0.5f, 0.5f, 0.0f},   // pitch
    {-24.0f, 12.0f, 0.0f}, // trim dB
    {-1.0f, 1.0f, 0.0f},   // eq low
    {-1.0f, 1.0f, 0.0f},   // eq mid
    {-1.0f, 1.0f, 0.0f},   // eq high
    {-1.0f, 1.0f, 0.0f},   // filter
    {0.0f, 1.0f, 1.0f},    // fader
    {0.0f, 2.0f, 0.0f},    // xf assign (deck B default set in ctor)
    {0.0f, 300.0f, 0.0f},  // bpm
    {0.0f, 36000.0f, 0.0f},// first beat (s)
};
const Range kGlobalRanges[DjEngine::kGlobalCount] = {{-1.0f, 1.0f, 0.0f}, {0.0f, 2.0f, 0.0f}, {-40.0f, 6.0f, 0.0f}};

// Isolator EQ knob: 0 = flat, +1 = +6 dB, -1 = full kill (below -0.99), -40 dB just before.
inline float eqGain(float k) {
    if (k >= 0.0f) return dbToGain(6.0f * k);
    if (k <= -0.99f) return 0.0f;
    return dbToGain(40.0f * k);
}

// 4-point Hermite read of interleaved stereo int16 at a fractional frame.
inline void readFrame(const int16_t* pcm, int64_t avail, double pos, float& a, float& b) {
    const int64_t i = (int64_t)std::floor(pos);
    if (i < 1 || i + 2 >= avail) {
        if (i >= 0 && i < avail) { a = pcm[i * 2] * (1.0f / 32768.0f); b = pcm[i * 2 + 1] * (1.0f / 32768.0f); }
        else a = b = 0.0f;
        return;
    }
    const float f = (float)(pos - (double)i);
    const int16_t* q = pcm + (i - 1) * 2;
    float out[2];
    for (int c = 0; c < 2; ++c) {
        const float xm1 = q[c], x0 = q[2 + c], x1 = q[4 + c], x2 = q[6 + c];
        const float c1 = 0.5f * (x1 - xm1);
        const float c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2;
        const float c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
        out[c] = (((c3 * f + c2) * f + c1) * f + x0) * (1.0f / 32768.0f);
    }
    a = out[0];
    b = out[1];
}
}  // namespace

struct DjEngine::Deck {
    std::atomic<DjTrack*> pending{kNoChange};
    std::atomic<float> p[kDeckParamCount];
    std::unique_ptr<FxSlot> fx[kDeckFx];
    // published
    std::atomic<double> pubPos{0}, pubLen{0}, pubCue{0}, pubLoopIn{-1}, pubLoopOut{-1};
    std::atomic<double> pubHot[kHotCues];
    std::atomic<int> pubFlags{0};
    std::atomic<float> pubRate{1.0f}, pubPeak{0.0f};
    std::atomic<int64_t> pubStamp{0};
    // audio thread
    DjTrack* track = nullptr;
    double pos = 0.0, cue = 0.0, loopIn = -1.0, loopOut = -1.0;
    double hot[kHotCues];
    bool playing = false, cuePreview = false, loopActive = false, buffering = false;
    float playGain = 0.0f;
    double oldPos = 0.0;
    int xfRemain = 0;
    bool scratching = false, autoScratch = false;
    double target = 0.0, vel = 0.0, nudge = 0.0;
    int idle = 0;
    Smoother trim, eqL, eqM, eqH, fader;
    Biquad lp1a[2], lp1b[2], hp1a[2], hp1b[2], lp2a[2], lp2b[2], hp2a[2], hp2b[2], ap2[2];
    std::unique_ptr<Effect> filter;
    float filterSet = 999.0f;
    float meter = 0.0f;
    Deck() {
        for (int k = 0; k < kDeckParamCount; ++k) p[k].store(kDeckRanges[k].def);
        for (auto& h : pubHot) h.store(-1.0);
        for (auto& h : hot) h = -1.0;
        for (auto& f : fx) f = std::make_unique<FxSlot>();
        const int dj = findChainEffect("dj_filter");
        if (const EffectInfo* info = chainEffect(dj)) filter = info->create();
    }
    float get(int k) const { return p[k].load(std::memory_order_relaxed); }
};

int64_t DjEngine::steadyNowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

DjEngine::DjEngine() {
    (void)effectRegistry();
    (void)drumOnlyEffects();
    for (auto& d : decks_) d = std::make_unique<Deck>();
    decks_[1]->p[kXfAssign].store(2.0f);
    for (auto& f : masterFx_) f = std::make_unique<FxSlot>();
    for (int i = 0; i < kGlobalCount; ++i) globals_[i].store(kGlobalRanges[i].def);
}

DjEngine::~DjEngine() {
    collect();
    for (auto& d : decks_) {
        DjTrack* p = d->pending.exchange(kNoChange);
        if (p != kNoChange && p) p->release();
        if (d->track) d->track->release();
        d->track = nullptr;
    }
}

void DjEngine::prepare(float sampleRate) {
    std::lock_guard<std::mutex> lock(control_);
    sr_ = sampleRate;
    for (auto& dp : decks_) {
        Deck& d = *dp;
        DjTrack* p = d.pending.exchange(kNoChange);
        if (p != kNoChange) {
            if (d.track) d.track->release();
            d.track = p;
            d.pos = 0.0;
            const double tsr = p ? p->sampleRate() : sr_;
            d.cue = p ? p->markCue() * tsr : 0.0;
            for (int h = 0; h < kHotCues; ++h) d.hot[h] = p && p->markHot(h) >= 0.0 ? p->markHot(h) * tsr : -1.0;
        }
        d.playing = d.cuePreview = d.scratching = d.autoScratch = false;
        d.playGain = 0.0f;
        d.xfRemain = 0;
        d.trim.setup(sr_, 20.0f);
        d.eqL.setup(sr_, 20.0f);
        d.eqM.setup(sr_, 20.0f);
        d.eqH.setup(sr_, 20.0f);
        d.fader.setup(sr_, 15.0f);
        d.trim.snap(dbToGain(d.get(kTrim)));
        d.eqL.snap(eqGain(d.get(kEqLow)));
        d.eqM.snap(eqGain(d.get(kEqMid)));
        d.eqH.snap(eqGain(d.get(kEqHigh)));
        d.fader.snap(d.get(kFader) * d.get(kFader));
        for (int c = 0; c < 2; ++c) {
            d.lp1a[c].set(Biquad::LowPass, sr_, 250.0f, 0.7071f);
            d.lp1b[c] = d.lp1a[c];
            d.hp1a[c].set(Biquad::HighPass, sr_, 250.0f, 0.7071f);
            d.hp1b[c] = d.hp1a[c];
            d.lp2a[c].set(Biquad::LowPass, sr_, 2500.0f, 0.7071f);
            d.lp2b[c] = d.lp2a[c];
            d.hp2a[c].set(Biquad::HighPass, sr_, 2500.0f, 0.7071f);
            d.hp2b[c] = d.hp2a[c];
            d.ap2[c].set(Biquad::AllPass, sr_, 2500.0f, 0.7071f);
            for (Biquad* b : {&d.lp1a[c], &d.lp1b[c], &d.hp1a[c], &d.hp1b[c], &d.lp2a[c], &d.lp2b[c], &d.hp2a[c], &d.hp2b[c], &d.ap2[c]}) b->reset();
        }
        if (d.filter) {
            d.filter->prepare(sr_, kMaxBlock);
            d.filter->setParam(0, d.get(kFilter));
            d.filter->setParam(1, 1.2f);
            d.filter->resetAll();
            d.filterSet = d.get(kFilter);
        }
        for (auto& f : d.fx) f->prepare(sr_, kMaxBlock);
    }
    for (auto& f : masterFx_) f->prepare(sr_, kMaxBlock);
    retire_.drain();
    events_.flush();
    xfSm_.setup(sr_, 10.0f);
    xfSm_.snap(globals_[kCrossfader].load());
    masterSm_.setup(sr_, 20.0f);
    masterSm_.snap(dbToGain(globals_[kMasterVolume].load()));
    seenConfig_ = 0;
    prepared_ = true;
}

// ------------------------------------------------------------------------------------------------
// control

void DjEngine::load(int deck, DjTrack* track) {
    if (deck < 0 || deck >= kDecks) return;
    if (track) track->retain();
    DjTrack* old = decks_[deck]->pending.exchange(track, std::memory_order_acq_rel);
    if (old != kNoChange && old) old->release();  // a previous load that never reached the deck
}

void DjEngine::setParam(int deck, int param, float value) {
    if (deck < 0 || deck >= kDecks || param < 0 || param >= kDeckParamCount || !std::isfinite(value)) return;
    decks_[deck]->p[param].store(clampf(value, kDeckRanges[param].mn, kDeckRanges[param].mx), std::memory_order_relaxed);
}

float DjEngine::param(int deck, int param) const {
    if (deck < 0 || deck >= kDecks || param < 0 || param >= kDeckParamCount) return 0.0f;
    return decks_[deck]->get(param);
}

void DjEngine::setGlobal(int id, float value) {
    if (id < 0 || id >= kGlobalCount || !std::isfinite(value)) return;
    globals_[id].store(clampf(value, kGlobalRanges[id].mn, kGlobalRanges[id].mx), std::memory_order_relaxed);
}

float DjEngine::global(int id) const { return id >= 0 && id < kGlobalCount ? globals_[id].load(std::memory_order_relaxed) : 0.0f; }

void DjEngine::command(int deck, int cmd, int index, double value) {
    if (deck < 0 || deck >= kDecks || !std::isfinite(value)) return;
    Event e;
    e.deck = deck;
    e.cmd = cmd;
    e.index = index;
    e.value = value;
    e.ns = clock_();
    if (!events_.push(e)) stale_.fetch_add(1, std::memory_order_relaxed);
}

void DjEngine::pauseAll() {
    for (int d = 0; d < kDecks; ++d) command(d, kPause);
}

FxSlot* DjEngine::fxSlot(int target, int slot) {
    if (target >= 0 && target < kDecks) return slot >= 0 && slot < kDeckFx ? decks_[target]->fx[slot].get() : nullptr;
    if (target == kTargetMaster) return slot >= 0 && slot < kMasterFx ? masterFx_[slot].get() : nullptr;
    return nullptr;
}

bool DjEngine::setFx(int target, int slot, int chainIndex) {
    std::unique_lock<std::mutex> lock(control_);
    FxSlot* s = fxSlot(target, slot);
    if (!s) return false;
    const bool ok = s->setEffect(chainIndex, sr_, kMaxBlock);
    configEpoch_.fetch_add(1, std::memory_order_release);
    lock.unlock();
    collect();
    return ok;
}

void DjEngine::setFxEnabled(int target, int slot, bool on) { if (FxSlot* s = fxSlot(target, slot)) s->setEnabled(on); }
void DjEngine::setFxMix(int target, int slot, float mix) { if (FxSlot* s = fxSlot(target, slot)) s->setMix(mix); }
void DjEngine::setFxParam(int target, int slot, int param, float value) {
    std::lock_guard<std::mutex> lock(control_);
    if (FxSlot* s = fxSlot(target, slot)) s->setParam(param, value);
}

void DjEngine::collect() {
    std::lock_guard<std::mutex> lock(control_);
    retire_.drain();
}

DjEngine::DeckState DjEngine::deckState(int deck) const {
    DeckState s;
    if (deck < 0 || deck >= kDecks) return s;
    const Deck& d = *decks_[deck];
    s.position = d.pubPos.load(std::memory_order_relaxed);
    s.length = d.pubLen.load(std::memory_order_relaxed);
    const int f = d.pubFlags.load(std::memory_order_relaxed);
    s.loaded = f & 1; s.playing = f & 2; s.complete = f & 4; s.scratching = f & 8; s.loopActive = f & 16; s.buffering = f & 32;
    s.cue = d.pubCue.load(std::memory_order_relaxed);
    s.loopIn = d.pubLoopIn.load(std::memory_order_relaxed);
    s.loopOut = d.pubLoopOut.load(std::memory_order_relaxed);
    for (int i = 0; i < kHotCues; ++i) s.hotCues[i] = d.pubHot[i].load(std::memory_order_relaxed);
    s.rate = d.pubRate.load(std::memory_order_relaxed);
    s.peak = d.pubPeak.load(std::memory_order_relaxed);
    s.stampNs = d.pubStamp.load(std::memory_order_relaxed);
    return s;
}

// ------------------------------------------------------------------------------------------------
// audio thread

double DjEngine::beatFrames(const Deck& d, double beats) const {
    const float bpm = d.get(kBpm) > 1.0f ? d.get(kBpm) : 120.0f;
    return beats * 60.0 / bpm * (d.track ? d.track->sampleRate() : sr_);
}

void DjEngine::jumpTo(Deck& d, double frame) {
    if (!d.track) return;
    const double maxF = std::max(0.0, (double)d.track->available() - 1.0);
    frame = std::max(0.0, std::min(frame, maxF));
    if (d.playGain > 0.0f || d.scratching) {
        d.oldPos = d.pos;                       // crossfade old -> new position (no click)
        d.xfRemain = std::max(16, (int)(0.003f * sr_));
    }
    d.pos = frame;
    if (d.scratching) d.target = frame;
}

void DjEngine::handle(Deck& d, const Event& e) {
    const double tsr = d.track ? d.track->sampleRate() : sr_;
    switch (e.cmd) {
        case kPlay: if (d.track) { d.playing = true; d.cuePreview = false; } break;
        case kPause: d.playing = false; d.cuePreview = false; break;
        case kPlayPause:
            if (d.playing && !d.cuePreview) d.playing = false;
            else if (d.track) { d.playing = true; d.cuePreview = false; }
            break;
        case kCueDown:
            if (!d.track) break;
            if (d.playing && !d.cuePreview) { jumpTo(d, d.cue); d.playing = false; }
            else if (!d.playing) { d.cue = d.pos; d.cuePreview = true; d.playing = true; }  // CDJ: set cue here, play while held
            break;
        case kCueUp:
            if (d.cuePreview) { d.cuePreview = false; d.playing = false; jumpTo(d, d.cue); }
            break;
        case kSeek: jumpTo(d, e.value * tsr); break;
        case kSetCue: d.cue = e.value >= 0.0 ? e.value * tsr : d.pos; break;
        case kHotCueSet:
            if (e.index >= 0 && e.index < kHotCues) d.hot[e.index] = e.value >= 0.0 ? e.value * tsr : d.pos;
            break;
        case kHotCueJump:
            if (e.index >= 0 && e.index < kHotCues && d.hot[e.index] >= 0.0 && d.track) {
                jumpTo(d, d.hot[e.index]);
                d.playing = true;
                d.cuePreview = false;
            }
            break;
        case kHotCueDelete: if (e.index >= 0 && e.index < kHotCues) d.hot[e.index] = -1.0; break;
        case kLoopIn:
            d.loopIn = d.pos;
            if (d.loopOut <= d.loopIn) { d.loopOut = -1.0; d.loopActive = false; }
            break;
        case kLoopOut:
            if (d.loopIn >= 0.0 && d.pos > d.loopIn + 0.01 * tsr) {
                d.loopOut = d.pos;
                d.loopActive = true;
                jumpTo(d, d.loopIn);
            }
            break;
        case kLoopExit: d.loopActive = false; break;
        case kReloop:
            if (d.loopIn >= 0.0 && d.loopOut > d.loopIn) {
                d.loopActive = !d.loopActive;
                if (d.loopActive && (d.pos < d.loopIn || d.pos >= d.loopOut)) jumpTo(d, d.loopIn);
            }
            break;
        case kAutoLoop: {
            const double len = beatFrames(d, e.value);
            if (len <= 16.0) break;
            if (d.loopActive && std::fabs((d.loopOut - d.loopIn) - len) < 2.0) { d.loopActive = false; break; }  // same size: toggle off
            d.loopIn = d.pos;
            d.loopOut = d.pos + len;
            d.loopActive = true;
            break;
        }
        case kBeatJump: {
            const double j = beatFrames(d, e.value);
            if (d.loopActive) { d.loopIn += j; d.loopOut += j; }
            jumpTo(d, d.pos + j);
            break;
        }
        case kJogTouch:
            if (e.value > 0.5) { d.scratching = true; d.autoScratch = false; d.target = d.pos; d.vel = 0.0; }
            else { d.scratching = false; d.autoScratch = false; d.vel = 0.0; }
            break;
        case kJogMove: {
            const double frames = e.value * kFramesPerRevSeconds * tsr;
            if (d.scratching) {
                d.target += frames;
                d.idle = 0;
            } else if (d.playing) {
                d.nudge = clampf((float)(d.nudge + e.value * 1.5), -0.25f, 0.25f);  // rim: temporary speed bend
            } else if (d.track) {
                d.scratching = true;  // paused rim turn: audible scrub that ends by itself
                d.autoScratch = true;
                d.target = d.pos + frames;
                d.vel = 0.0;
                d.idle = 0;
            }
            break;
        }
        default: break;
    }
}

void DjEngine::renderDeck(Deck& d, float* l, float* r, int n) {
    std::fill(l, l + n, 0.0f);
    std::fill(r, r + n, 0.0f);
    d.buffering = false;
    if (!d.track) return;
    const DjTrack& t = *d.track;
    const int64_t avail = t.available();
    const bool complete = t.complete();
    const int16_t* pcm = t.pcm();
    const double base = (double)t.sampleRate() / sr_ * (1.0 + d.get(kPitch));
    const float gStep = 1.0f / (0.004f * sr_);
    const int xfLen = std::max(16, (int)(0.003f * sr_));
    const double maxScratch = 4.0 * (double)t.sampleRate() / sr_;
    for (int i = 0; i < n; ++i) {
        const bool audible = d.playing || d.scratching;
        if (d.scratching) d.playGain = 1.0f;
        else d.playGain = audible ? std::min(1.0f, d.playGain + gStep) : std::max(0.0f, d.playGain - gStep);
        if (!audible && d.playGain <= 0.0f) continue;
        double step;
        if (d.scratching) {
            const double err = d.target - d.pos;
            const double want = std::max(-maxScratch, std::min(maxScratch, err / (0.025 * sr_)));
            d.vel += (want - d.vel) * 0.02;
            step = d.vel;
            if (d.autoScratch && ++d.idle > (int)(0.15f * sr_) && std::fabs(err) < 1.0) { d.scratching = false; d.autoScratch = false; d.vel = 0.0; }
        } else {
            step = base * (1.0 + d.nudge);
        }
        if (!complete && d.pos + std::fabs(step) + 4.0 >= (double)avail) { d.buffering = true; continue; }  // decoder behind: wait
        float a, b;
        readFrame(pcm, avail, d.pos, a, b);
        if (d.xfRemain > 0) {
            float oa, ob;
            readFrame(pcm, avail, d.oldPos, oa, ob);
            const float w = (float)d.xfRemain / (float)xfLen;
            a = a * (1.0f - w) + oa * w;
            b = b * (1.0f - w) + ob * w;
            d.oldPos += step;
            --d.xfRemain;
        }
        l[i] = a * d.playGain;
        r[i] = b * d.playGain;
        d.pos += step;
        if (d.loopActive && step > 0.0 && d.pos >= d.loopOut && d.loopOut > d.loopIn) jumpTo(d, d.loopIn + (d.pos - d.loopOut));
        if (d.pos < 0.0) { d.pos = 0.0; d.vel = 0.0; }
        if (complete && d.pos >= (double)avail - 1.0) {  // end of track
            d.pos = (double)avail - 1.0;
            d.playing = false;
            d.cuePreview = false;
            d.playGain = 0.0f;
        }
    }
    d.nudge *= std::exp(-(double)n / (0.12 * sr_));
    if (std::fabs(d.nudge) < 1e-5) d.nudge = 0.0;
}

void DjEngine::renderAdd(float* l, float* r, int n) {
    if (!prepared_) return;
    int off = 0;
    while (off < n) {
        const int c = std::min(kMaxBlock, n - off);
        processBlock(l + off, r + off, c);
        off += c;
    }
}

void DjEngine::processBlock(float* outL, float* outR, int n) {
    // ---- install loads and effect swaps ----
    for (auto& dp : decks_) {
        Deck& d = *dp;
        if (d.pending.load(std::memory_order_acquire) != kNoChange && (!d.track || retire_.freeSpace() > 0)) {
            DjTrack* p = d.pending.exchange(kNoChange, std::memory_order_acq_rel);
            if (p != kNoChange) {
                if (d.track) retire_.push(d.track, &releaseTrack);
                d.track = p;
                d.pos = 0.0;
                d.loopIn = d.loopOut = -1.0;
                d.loopActive = d.playing = d.cuePreview = d.scratching = d.autoScratch = false;
                d.playGain = 0.0f;
                d.xfRemain = 0;
                d.nudge = d.vel = 0.0;
                const double tsr = p ? p->sampleRate() : sr_;
                d.cue = p ? p->markCue() * tsr : 0.0;  // saved marks travel with the track
                for (int h = 0; h < kHotCues; ++h) d.hot[h] = p && p->markHot(h) >= 0.0 ? p->markHot(h) * tsr : -1.0;
            }
        }
    }
    const uint32_t ce = configEpoch_.load(std::memory_order_acquire);
    if (ce != seenConfig_) {
        bool all = true;
        for (auto& dp : decks_) for (auto& f : dp->fx) if (f->hasPending() && !f->install(retire_)) all = false;
        for (auto& f : masterFx_) if (f->hasPending() && !f->install(retire_)) all = false;
        if (all) seenConfig_ = ce;
    }
    // ---- events ----
    {
        Event e;
        int64_t now = 0;
        while (events_.pop(e)) {
            if (now == 0) now = clock_();
            const bool silencing = e.cmd == kPause || e.cmd == kCueUp || (e.cmd == kJogTouch && e.value < 0.5);
            if (!silencing && now - e.ns > kMaxEventAgeNs) { stale_.fetch_add(1, std::memory_order_relaxed); continue; }
            handle(*decks_[e.deck], e);
        }
    }
    // ---- decks + channel strips ----
    bool tail = false;
    for (int k = 0; k < kDecks; ++k) {
        Deck& d = *decks_[k];
        float* l = bufL_[k];
        float* r = bufR_[k];
        renderDeck(d, l, r, n);
        d.trim.setTarget(dbToGain(d.get(kTrim)));
        d.eqL.setTarget(eqGain(d.get(kEqLow)));
        d.eqM.setTarget(eqGain(d.get(kEqMid)));
        d.eqH.setTarget(eqGain(d.get(kEqHigh)));
        const float fv = d.get(kFader);
        d.fader.setTarget(fv * fv);
        for (int i = 0; i < n; ++i) {
            const float tg = d.trim.next(), gl = d.eqL.next(), gm = d.eqM.next(), gh = d.eqH.next();
            float* ch[2] = {l, r};
            for (int c = 0; c < 2; ++c) {
                const float x = ch[c][i] * tg;
                const float low = d.lp1b[c].process(d.lp1a[c].process(x));
                const float rest = d.hp1b[c].process(d.hp1a[c].process(x));
                const float mid = d.lp2b[c].process(d.lp2a[c].process(rest));
                const float high = d.hp2b[c].process(d.hp2a[c].process(rest));
                ch[c][i] = gl * d.ap2[c].process(low) + gm * mid + gh * high;  // flat = all-pass
            }
        }
        if (d.filter) {
            const float fpos = d.get(kFilter);
            if (fpos != d.filterSet) { d.filter->setParam(0, fpos); d.filterSet = fpos; }
            d.filter->processBlock(l, r, n);
        }
        const float tempo = (d.get(kBpm) > 1.0f ? d.get(kBpm) : 120.0f) * (1.0f + d.get(kPitch));
        for (auto& f : d.fx) f->process(l, r, n, false, tempo, dryL_, dryR_, tail);
        float pk = 0.0f;
        for (int i = 0; i < n; ++i) {
            const float g = d.fader.next();
            l[i] *= g;
            r[i] *= g;
            if (!std::isfinite(l[i])) l[i] = 0.0f;
            if (!std::isfinite(r[i])) r[i] = 0.0f;
            pk = std::max(pk, std::max(std::fabs(l[i]), std::fabs(r[i])));
        }
        d.meter = std::max(pk, d.meter * 0.85f);
        // publish
        const double tsr = d.track ? d.track->sampleRate() : sr_;
        d.pubPos.store(d.pos / tsr, std::memory_order_relaxed);
        d.pubLen.store(d.track ? (double)d.track->available() / tsr : 0.0, std::memory_order_relaxed);
        d.pubCue.store(d.cue / tsr, std::memory_order_relaxed);
        d.pubLoopIn.store(d.loopIn >= 0.0 ? d.loopIn / tsr : -1.0, std::memory_order_relaxed);
        d.pubLoopOut.store(d.loopOut >= 0.0 ? d.loopOut / tsr : -1.0, std::memory_order_relaxed);
        for (int h = 0; h < kHotCues; ++h) d.pubHot[h].store(d.hot[h] >= 0.0 ? d.hot[h] / tsr : -1.0, std::memory_order_relaxed);
        d.pubFlags.store((d.track ? 1 : 0) | (d.playing ? 2 : 0) | (d.track && d.track->complete() ? 4 : 0) | (d.scratching ? 8 : 0) |
                         (d.loopActive ? 16 : 0) | (d.buffering ? 32 : 0), std::memory_order_relaxed);
        d.pubRate.store(d.scratching ? (float)(d.vel * sr_ / tsr) : (d.playing ? (float)((1.0 + d.get(kPitch)) * (1.0 + d.nudge)) : 0.0f),
                        std::memory_order_relaxed);
        d.pubPeak.store(d.meter, std::memory_order_relaxed);
    }
    const int64_t stamp = clock_();
    for (auto& dp : decks_) dp->pubStamp.store(stamp, std::memory_order_relaxed);

    // ---- crossfader + master ----
    xfSm_.setTarget(globals_[kCrossfader].load(std::memory_order_relaxed));
    masterSm_.setTarget(dbToGain(globals_[kMasterVolume].load(std::memory_order_relaxed)));
    const int curve = (int)(globals_[kXfCurve].load(std::memory_order_relaxed) + 0.5f);
    const int asg[kDecks] = {(int)(decks_[0]->get(kXfAssign) + 0.5f), (int)(decks_[1]->get(kXfAssign) + 0.5f)};
    float* ml = dryL_;  // reuse scratch: master sum (FX slots below use their own dry copies first)
    float* mr = dryR_;
    float sumL[kMaxBlock], sumR[kMaxBlock];
    for (int i = 0; i < n; ++i) {
        const float t = (xfSm_.next() + 1.0f) * 0.5f;  // 0 = full A side, 1 = full B side
        float gA, gB;
        if (curve == 1) { gA = 1.0f - t; gB = t; }
        else if (curve == 2) { gA = t < 0.95f ? 1.0f : (1.0f - t) / 0.05f; gB = t > 0.05f ? 1.0f : t / 0.05f; }
        else { gA = std::cos(t * kPi * 0.5f); gB = std::sin(t * kPi * 0.5f); }
        float sl = 0.0f, sr = 0.0f;
        for (int k = 0; k < kDecks; ++k) {
            const float g = asg[k] == 0 ? gA : asg[k] == 2 ? gB : 1.0f;
            sl += bufL_[k][i] * g;
            sr += bufR_[k][i] * g;
        }
        sumL[i] = sl;
        sumR[i] = sr;
    }
    (void)ml; (void)mr;
    const float mtempo = (decks_[0]->get(kBpm) > 1.0f ? decks_[0]->get(kBpm) : 120.0f);
    for (auto& f : masterFx_) f->process(sumL, sumR, n, false, mtempo, dryL_, dryR_, tail);
    float mp = 0.0f;
    for (int i = 0; i < n; ++i) {
        const float g = masterSm_.next();
        float a = sumL[i] * g, b = sumR[i] * g;
        if (!std::isfinite(a)) a = 0.0f;
        if (!std::isfinite(b)) b = 0.0f;
        outL[i] += a;
        outR[i] += b;
        mp = std::max(mp, std::max(std::fabs(a), std::fabs(b)));
    }
    masterPeak_.store(std::max(mp, masterPeak_.load(std::memory_order_relaxed) * 0.85f), std::memory_order_relaxed);
}

}  // namespace fx
