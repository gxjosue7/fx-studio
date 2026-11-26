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
    {0.0f, 1.0f, 0.0f},    // sync
    {0.0f, 1.0f, 0.0f},    // key lock
    {0.0f, 1.0f, 0.0f},    // pfl (headphone cue)
};
const Range kGlobalRanges[DjEngine::kGlobalCount] = {
    {-1.0f, 1.0f, 0.0f}, {0.0f, 2.0f, 0.0f}, {-40.0f, 6.0f, 0.0f}, {0.0f, 1.0f, 0.0f}, {0.0f, 1.0f, 0.0f},
    {0.0f, 1.0f, 0.0f},    // cue mix: cue only
    {-40.0f, 6.0f, 0.0f},  // cue level dB
    {0.0f, 2.0f, 0.0f}};   // cue mode

inline double fracPart(double x) { return x - std::floor(x); }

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
// Area-averaging read over [pos - width/2, pos + width/2] (width in source frames, > 1): a box
// pre-filter that cuts most of the aliasing of fast scratches (a 15 kHz tone at 3x is -23 dB),
// with no added latency (centred, computed per output sample).
inline void readBox(const int16_t* pcm, int64_t avail, double pos, double width, float& a, float& b) {
    const int n = std::min(16, (int)std::ceil(width * 2.0) + 1);  // points every <= 0.5 frame
    const double step = width / (double)(n - 1);
    double x = pos - width * 0.5;
    float sa = 0.0f, sb = 0.0f;
    for (int k = 0; k < n; ++k, x += step) {
        const int64_t i = (int64_t)std::floor(x);
        float l0 = 0.0f, r0 = 0.0f, l1 = 0.0f, r1 = 0.0f;
        if (i >= 0 && i < avail) { l0 = pcm[i * 2]; r0 = pcm[i * 2 + 1]; }
        if (i + 1 >= 0 && i + 1 < avail) { l1 = pcm[(i + 1) * 2]; r1 = pcm[(i + 1) * 2 + 1]; }
        const float f = (float)(x - (double)i);
        const float w = (k == 0 || k == n - 1) ? 0.5f : 1.0f;  // trapezoid
        sa += w * (l0 + (l1 - l0) * f);
        sb += w * (r0 + (r1 - r0) * f);
    }
    const float norm = 1.0f / ((float)(n - 1) * 32768.0f);
    a = sa * norm;
    b = sb * norm;
}
}  // namespace

void readFrameForTest(const int16_t* pcm, int64_t avail, double pos, float& a, float& b) { readFrame(pcm, avail, pos, a, b); }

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
    std::atomic<double> pubBeat{-1e9}, pubSlip{-1.0};
    std::atomic<float> pubEffPitch{0.0f}, pubPhaseErr{0.0f};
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
    // beat grid features
    bool slipActive = false, rolling = false, reverse = false, censor = false;
    double slipPos = 0.0, rollIn = 0.0, rollLen = 0.0;
    bool syncPrev = false, needSnap = false, synced = false, syncPlaying = false;
    double effPitch = 0.0, syncCorr = 0.0;
    float phaseErr = 0.0f;
    KeyLock keyLock;
    float klMix = 0.0f;  // 0 = direct read, 1 = key-locked read (cross-faded over 10 ms)
    // performance effects
    int motion = -1;                 // PerfFx id of the running motion effect
    double mT = 0.0, mDur = 1.0;     // elapsed / nominal duration (output samples)
    double mFrom = 1.0, mRate = 1.0; // speed when it started, current multiplier
    bool mHeld = false, mOwnsSlip = false;
    bool mResume = false;       // a second press cancelled a stopping effect: ramp back to full speed
    double mResumeFrom = 1.0;   // speed ratio at the moment of the cancel
    int lastStopId = -1;        // the stopping effect that left this deck paused (a second press of its pad restarts the music)
    double lastStopPos = 0.0;   // where it stopped (frames): the restart only counts while the deck has not moved since
    double mBeat = 0.5;              // seconds per beat when it started
    TailFx tailFx;
    PerfPost post;
    int outRemain = 0, outLen = 1;   // *_OUT: capture window (samples) before the deck stops
    int outId = -1;                  // which *_OUT effect is running
    float tailIn = 0.0f, dryGain = 1.0f;
    float pubDummy = 0.0f;
    std::atomic<int> pubMotion{-1}, pubPost{0}, pubTail{0};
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
        d.slipActive = d.rolling = d.reverse = d.censor = false;
        d.needSnap = true;
        d.syncCorr = 0.0;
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
        d.tailFx.prepare(sr_);
        d.post.prepare(sr_);
        d.motion = -1;
        d.mOwnsSlip = false;
        d.outRemain = 0;
        d.tailIn = 0.0f;
        d.dryGain = 1.0f;
        d.keyLock.prepare(sr_);
        d.klMix = 0.0f;
    }
    for (auto& f : masterFx_) f->prepare(sr_, kMaxBlock);
    retire_.drain();
    events_.flush();
    xfSm_.setup(sr_, 10.0f);
    xfSm_.snap(globals_[kCrossfader].load());
    masterSm_.setup(sr_, 20.0f);
    masterSm_.snap(dbToGain(globals_[kMasterVolume].load()));
    cueMixSm_.setup(sr_, 20.0f);
    cueMixSm_.snap(globals_[kCueMix].load());
    cueLevelSm_.setup(sr_, 20.0f);
    cueLevelSm_.snap(dbToGain(globals_[kCueLevel].load()));
    for (int k = 0; k < kDecks; ++k) {
        pflSm_[k].setup(sr_, 8.0f);
        pflSm_[k].snap(decks_[k]->get(kPfl) > 0.5f ? 1.0f : 0.0f);
    }
    loops_.prepare(sr_);
    sfx_.prepare(sr_);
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
    loops_.stopAll();
    sfx_.stopAll();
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
    loops_.collect();
    sfx_.collect();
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
    s.beat = d.pubBeat.load(std::memory_order_relaxed);
    s.effPitch = d.pubEffPitch.load(std::memory_order_relaxed);
    s.slip = d.pubSlip.load(std::memory_order_relaxed);
    s.phaseError = d.pubPhaseErr.load(std::memory_order_relaxed);
    s.synced = f & 64; s.rolling = f & 128; s.reverse = f & 256;
    s.motion = d.pubMotion.load(std::memory_order_relaxed);
    s.perfPost = (uint32_t)d.pubPost.load(std::memory_order_relaxed);
    s.tail = d.pubTail.load(std::memory_order_relaxed) != 0;
    return s;
}

// ------------------------------------------------------------------------------------------------
// audio thread

double DjEngine::beatFrames(const Deck& d, double beats) const {
    const float bpm = d.get(kBpm) > 1.0f ? d.get(kBpm) : 120.0f;
    return beats * 60.0 / bpm * (d.track ? d.track->sampleRate() : sr_);
}

bool DjEngine::hasGrid(const Deck& d) const { return d.track && d.get(kBpm) > 1.0f; }
double DjEngine::beatLen(const Deck& d) const { return 60.0 / std::max(1.0f, d.get(kBpm)) * (d.track ? d.track->sampleRate() : sr_); }
double DjEngine::beatAt(const Deck& d, double frame) const {
    const double tsr = d.track ? d.track->sampleRate() : sr_;
    return (frame - (double)d.get(kFirstBeat) * tsr) / beatLen(d);
}
double DjEngine::frameAt(const Deck& d, double beat) const {
    const double tsr = d.track ? d.track->sampleRate() : sr_;
    return (double)d.get(kFirstBeat) * tsr + beat * beatLen(d);
}
bool DjEngine::quantize() const { return globals_[kQuantize].load(std::memory_order_relaxed) > 0.5f; }
double DjEngine::snap(const Deck& d, double frame) const {
    if (!quantize() || !hasGrid(d)) return frame;
    return std::max(0.0, frameAt(d, std::round(beatAt(d, frame))));
}

// Follower decks take the master's tempo and keep their beat phase on it (called once per block).
void DjEngine::updateSync() {
    const int m = globals_[kSyncMaster].load(std::memory_order_relaxed) > 0.5f ? 1 : 0;
    for (auto& dp : decks_) {
        Deck& d = *dp;
        d.effPitch = d.get(kPitch);
        d.syncCorr = 0.0;
        d.synced = false;
        d.phaseErr = 0.0f;
    }
    Deck& M = *decks_[m];
    for (int k = 0; k < kDecks; ++k) {
        if (k == m) continue;
        Deck& F = *decks_[k];
        const bool on = F.get(kSync) > 0.5f;
        if (on && !F.syncPrev) F.needSnap = true;
        F.syncPrev = on;
        if (!on || !hasGrid(F) || !hasGrid(M)) { F.syncPlaying = false; continue; }
        const double tempoM = (double)M.get(kBpm) * (1.0 + M.effPitch);
        double mult = 1.0, bestErr = 1e9;
        for (double x : {0.5, 1.0, 2.0}) {
            const double e = std::fabs(std::log(tempoM * x / (double)F.get(kBpm)));
            if (e < bestErr) { bestErr = e; mult = x; }
        }
        const double speed = tempoM * mult / (double)F.get(kBpm);
        F.effPitch = std::max(-0.5, std::min(0.5, speed - 1.0));
        F.synced = true;
        const bool fPlay = F.playing && !F.cuePreview && !F.scratching && !F.reverse && F.motion < 0;
        if (fPlay && !F.syncPlaying) F.needSnap = true;  // (re)started: align the phase at once
        F.syncPlaying = fPlay;
        const bool mPlay = M.playing && !M.cuePreview && !M.scratching && !M.reverse && M.motion < 0;
        if (!fPlay || !mPlay) continue;
        const double posM = M.slipActive ? M.slipPos : M.pos;  // the "real" position under a roll
        const double posF = F.slipActive ? F.slipPos : F.pos;
        double e = fracPart(beatAt(F, posF)) - fracPart(beatAt(M, posM) * mult);
        e -= std::round(e);  // -0.5..0.5 beats (positive: follower ahead)
        F.phaseErr = (float)e;
        if (F.needSnap) {
            F.needSnap = false;
            if (std::fabs(e) > 0.02 && !F.slipActive) {
                jumpTo(F, F.pos - e * beatLen(F));
                F.phaseErr = 0.0f;
                continue;
            }
        }
        const double beatSec = 60.0 / ((double)F.get(kBpm) * (1.0 + F.effPitch));
        F.syncCorr = std::max(-0.04, std::min(0.04, -e * beatSec / 0.4));  // closes drift in ~0.4 s
    }
}

// Beat position of the master deck (or the other playing deck) at the start of this callback.
void DjEngine::updateClock() {
    clockValid_ = false;
    const int m = globals_[kSyncMaster].load(std::memory_order_relaxed) > 0.5f ? 1 : 0;
    const Deck* order[2] = {decks_[m].get(), decks_[1 - m].get()};
    for (const Deck* dp : order) {
        const Deck& d = *dp;
        if (!hasGrid(d) || !d.playing || d.cuePreview || d.scratching || (d.reverse && !d.slipActive) || (d.motion >= 0 && !d.slipActive)) continue;
        const double pos = d.slipActive ? d.slipPos : d.pos;
        clockBeat_ = beatAt(d, pos);
        clockBpf_ = (double)d.track->sampleRate() / sr_ * (1.0 + d.effPitch) * (1.0 + d.syncCorr) * (1.0 + d.nudge) / beatLen(d);
        clockValid_ = true;
        return;
    }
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
    d.keyLock.restart();  // the key-locked read follows the jump at once (5 ms cross-fade)
}

void DjEngine::handle(Deck& d, const Event& e) {
    const double tsr = d.track ? d.track->sampleRate() : sr_;
    switch (e.cmd) {
        case kPlay: if (d.track) { d.playing = true; d.cuePreview = false; d.lastStopId = -1; } break;
        case kRollStart: {
            if (!d.track) break;
            const double beats = e.value > 0.0 ? e.value : 1.0;
            const double len = beatFrames(d, beats);
            if (len <= 16.0) break;
            double start = d.pos;
            if (quantize() && hasGrid(d)) {
                const double unit = std::min(beats, 1.0);
                start = frameAt(d, std::floor(beatAt(d, d.slipActive ? d.slipPos : d.pos) / unit + 1e-6) * unit);
            }
            if (!d.slipActive) { d.slipActive = true; d.slipPos = d.pos; }
            d.rolling = true;
            d.rollIn = std::max(0.0, start);
            d.rollLen = len;
            if (d.pos < d.rollIn || d.pos >= d.rollIn + len) jumpTo(d, d.rollIn + fracPart((d.pos - d.rollIn) / len) * len);
            break;
        }
        case kRollEnd:
            if (d.rolling) {
                d.rolling = false;
                if (d.slipActive && !d.censor) { d.slipActive = false; jumpTo(d, d.slipPos); }
            }
            break;
        case kReverse: {
            const bool on = e.value > 0.5;
            if (on && !d.reverse) {
                d.reverse = true;
                if (e.index == 1 && !d.slipActive) { d.slipActive = true; d.slipPos = d.pos; d.censor = true; }
            } else if (!on && d.reverse) {
                d.reverse = false;
                if (d.censor) {
                    d.censor = false;
                    if (!d.rolling) { d.slipActive = false; jumpTo(d, d.slipPos); }
                }
            }
            break;
        }
        case kPerf: startPerf(d, e.index, e.value > 0.5); break;
        case kPause: d.playing = false; d.cuePreview = false; if (d.motion >= 0) endMotion(d); break;
        case kPlayPause:
            if (d.playing && !d.cuePreview) d.playing = false;
            else if (d.track) { d.playing = true; d.cuePreview = false; }
            break;
        case kCueDown:
            if (!d.track) break;
            if (d.playing && !d.cuePreview) { jumpTo(d, d.cue); d.playing = false; }
            else if (!d.playing) {  // CDJ: set cue here (on the grid with quantize), play while held
                d.cue = snap(d, d.pos);
                if (d.cue != d.pos) jumpTo(d, d.cue);
                d.cuePreview = true;
                d.playing = true;
            }
            break;
        case kCueUp:
            if (d.cuePreview) { d.cuePreview = false; d.playing = false; jumpTo(d, d.cue); }
            break;
        case kSeek: jumpTo(d, e.value * tsr); d.needSnap = true; break;
        case kSetCue: d.cue = snap(d, e.value >= 0.0 ? e.value * tsr : d.pos); break;
        case kHotCueSet:
            if (e.index >= 0 && e.index < kHotCues) d.hot[e.index] = snap(d, e.value >= 0.0 ? e.value * tsr : d.pos);
            break;
        case kHotCueJump:
            if (e.index >= 0 && e.index < kHotCues && d.hot[e.index] >= 0.0 && d.track) {
                double target = d.hot[e.index];
                if (quantize() && hasGrid(d) && d.playing && !d.cuePreview) {
                    // keep the beat phase: land on the same fraction of the beat as now
                    double df = fracPart(beatAt(d, d.pos)) - fracPart(beatAt(d, target));
                    df -= std::round(df);
                    target = std::max(0.0, target + df * beatLen(d));
                } else {
                    d.needSnap = true;
                }
                jumpTo(d, target);
                d.playing = true;
                d.cuePreview = false;
            }
            break;
        case kHotCueDelete: if (e.index >= 0 && e.index < kHotCues) d.hot[e.index] = -1.0; break;
        case kLoopIn:
            d.loopIn = snap(d, d.pos);
            if (d.loopOut <= d.loopIn) { d.loopOut = -1.0; d.loopActive = false; }
            break;
        case kLoopOut:
            if (d.loopIn >= 0.0 && d.pos > d.loopIn + 0.01 * tsr) {
                double out = d.pos;
                if (quantize() && hasGrid(d)) {  // whole beats (or 1/4, 1/2 below one beat)
                    const double b = (out - d.loopIn) / beatLen(d);
                    const double q = b >= 0.875 ? std::max(1.0, std::round(b)) : std::max(0.25, std::round(b * 4.0) / 4.0);
                    out = d.loopIn + q * beatLen(d);
                }
                d.loopOut = out;
                d.loopActive = true;
                if (d.pos >= out) jumpTo(d, d.loopIn + (d.pos - out));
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
            double start = d.pos;
            if (quantize() && hasGrid(d)) {  // starts on the current beat (or division below one beat)
                const double unit = std::min(e.value, 1.0);
                start = std::max(0.0, frameAt(d, std::floor(beatAt(d, d.pos) / unit + 1e-6) * unit));
            }
            d.loopIn = start;
            d.loopOut = start + len;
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
            else { d.scratching = false; d.autoScratch = false; d.vel = 0.0; d.needSnap = true; }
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


// ------------------------------------------------------------------------------------------------
// performance effects (audio thread)

double DjEngine::beatSeconds(const Deck& d) const {
    if (!hasGrid(d)) return 0.5;
    return 60.0 / ((double)d.get(kBpm) * (1.0 + d.effPitch));
}

void DjEngine::startPerf(Deck& d, int id, bool on) {
    if (id < 0 || id >= kPfCount) return;
    const double pos = d.slipActive ? d.slipPos : d.pos;
    // A stopping effect left the deck paused and the same pad is pressed again: the music comes back (motor-style ramp up).
    // It used to be ignored (the deck was not playing), so after a brake the pad could not bring the music back.
    if (on && d.track && !d.playing && d.lastStopId == id && id != kPfStartStop && !d.cuePreview &&
        std::fabs(d.pos - d.lastStopPos) < 0.05 * d.track->sampleRate()) {
        if (d.motion >= 0) endMotion(d);
        d.lastStopId = -1;
        d.outRemain = 0;
        d.tailIn = 0.0f;
        d.dryGain = 1.0f;
        d.playing = true;
        d.cuePreview = false;
        d.playGain = 1.0f;
        d.motion = id;
        d.mResume = true;
        d.mResumeFrom = 0.0;
        d.mT = 0.0;
        d.mDur = 0.35 * sr_;
        d.mHeld = false;
        d.mOwnsSlip = false;
        d.needSnap = true;
        return;
    }
    if (perfIsPost(id)) {
        d.post.set(id, on, hasGrid(d) ? beatAt(d, pos) : 0.0);
        return;
    }
    if (perfIsOut(id)) {
        if (on && d.outRemain > 0) {
            // second press during the capture window = cancel: the deck keeps playing, the echo / reverb already captured rings out
            d.outRemain = 0;
            d.tailIn = 0.0f;
            return;
        }
        if (!on || !d.track || !d.playing || d.cuePreview) return;
        const int mode = id == kPfEchoOut ? TailFx::kEcho : id == kPfDelayOut ? TailFx::kPingPong : id == kPfSpiralEcho ? TailFx::kSpiral : TailFx::kReverb;
        d.tailFx.start(mode, beatSeconds(d));
        d.outId = id;
        d.outLen = d.outRemain = std::max(64, (int)(beatSeconds(d) * (id == kPfReverbOut ? 0.5 : 0.25) * sr_));
        d.tailIn = 1.0f;
        return;
    }
    // ---- motion ----
    if (!on) {
        if (d.motion != id) return;
        d.mHeld = false;
        if (id == kPfBrakeHold) {  // spin back up quickly, then land where the track would be
            d.motion = kPfBrakeHold;
            d.mT = 0.0;
            d.mDur = 0.06 * sr_;
            d.mFrom = -1.0;  // marks the release ramp
        } else if (id == kPfPitchDrop || id == kPfPitchRise || id == kPfScratch) {
            endMotion(d);
            if (d.slipActive && !d.rolling && !d.censor) { d.slipActive = false; jumpTo(d, d.slipPos); }
        }
        return;
    }
    if (!d.track) return;
    // Effects that end by stopping the deck (brakes, turntable stop, power off, spinbacks, reverse spin): pressing the same
    // pad again while it runs CANCELS the stop and brings the record back to full speed (it used to restart the effect,
    // so the deck always ended up stopped).
    if (d.motion == id && !d.mResume && d.mFrom > 0.5 && d.playing &&
        (id == kPfVinylBrake || id == kPfQuickBrake || id == kPfSlowBrake || id == kPfBrakeEcho || id == kPfTurntableStop ||
         id == kPfStartStop || id == kPfSpinback || id == kPfSpinbackEcho || id == kPfReverseSpin)) {
        d.mResume = true;
        d.mResumeFrom = d.mRate;
        d.mT = 0.0;
        d.mDur = 0.22 * sr_;
        if (id == kPfBrakeEcho || id == kPfSpinback || id == kPfSpinbackEcho) d.tailIn = 0.0f;  // stop feeding the tail; it rings out
        return;
    }
    const bool startFromStop = id == kPfStartStop && (!d.playing || d.cuePreview);
    if (!startFromStop && (!d.playing || d.cuePreview || d.scratching)) return;
    if (d.motion >= 0) endMotion(d);
    d.motion = id;
    d.mT = 0.0;
    d.mHeld = true;
    d.mFrom = 1.0;
    d.mRate = 1.0;
    d.mBeat = beatSeconds(d);
    const double beat = std::max(0.25, d.mBeat) * sr_;  // samples per beat (never absurdly short)
    switch (id) {
        case kPfVinylBrake: d.mDur = 1.0 * beat; break;
        case kPfQuickBrake: d.mDur = 0.25 * beat; break;
        case kPfSlowBrake: d.mDur = 4.0 * beat; break;
        case kPfBrakeHold: d.mDur = 0.5 * beat; break;
        case kPfBrakeEcho: d.mDur = 2.0 * beat; break;
        case kPfTurntableStop: d.mDur = 1.4 * sr_; break;
        case kPfStartStop: d.mDur = startFromStop ? 0.45 * sr_ : 0.8 * sr_; d.mFrom = startFromStop ? 0.0 : 1.0; break;
        case kPfBackspin: d.mDur = std::max(0.35 * sr_, 1.0 * beat); break;
        case kPfSpinback: case kPfSpinbackEcho: d.mDur = std::max(0.6 * sr_, 2.0 * beat); break;
        case kPfReverseSpin: d.mDur = 2.0 * beat; break;
        case kPfRewind: d.mDur = 0.9 * sr_; break;
        case kPfTapeRewind: d.mDur = 1.1 * sr_; break;
        case kPfScratchRewind: d.mDur = 1.2 * sr_; break;
        case kPfPitchDrop: case kPfPitchRise: d.mDur = 1.0 * beat; break;
        case kPfScratch: d.mDur = 0.5 * beat; break;  // one scratch cycle
        default: d.mDur = beat; break;
    }
    if (startFromStop) { d.playing = true; d.cuePreview = false; d.playGain = 1.0f; d.mRate = 0.0; }
    // effects that come back to the music in time keep the track running underneath (slip)
    const bool slip = id == kPfBrakeHold || id == kPfBackspin || id == kPfPitchDrop || id == kPfPitchRise || id == kPfScratch;
    d.mOwnsSlip = false;
    d.mResume = false;
    if (slip && !d.slipActive) { d.slipActive = true; d.slipPos = d.pos; d.mOwnsSlip = true; }
    if (id == kPfBrakeEcho || id == kPfSpinbackEcho) { d.tailFx.start(TailFx::kEcho, d.mBeat); d.tailIn = 1.0f; }
    if (id == kPfSpinback) { d.tailFx.start(TailFx::kReverb, d.mBeat); d.tailIn = 1.0f; }
    d.needSnap = true;
}

void DjEngine::endMotion(Deck& d) {
    if (d.motion == kPfBrakeEcho || d.motion == kPfSpinback || d.motion == kPfSpinbackEcho) d.tailIn = 0.0f;
    if (d.mOwnsSlip && d.slipActive && !d.rolling && !d.censor) {
        // resolved by the caller (jump) or abandoned (pause): the track position stays where the motion left it
    }
    d.mOwnsSlip = false;
    d.mResume = false;
    d.motion = -1;
    d.mRate = 1.0;
    d.needSnap = true;
}

double DjEngine::motionStep(Deck& d) {
    if (d.mResume) {  // cancelled stop: smooth return from the current speed (it may be backwards) to normal
        const double uu = std::min(1.0, d.mT / std::max(1.0, d.mDur));
        const double sm = uu * uu * (3.0 - 2.0 * uu);
        const double rr = d.mResumeFrom + (1.0 - d.mResumeFrom) * sm;
        d.mRate = rr;
        d.mT += 1.0;
        if (uu >= 1.0) endMotion(d);
        return rr;
    }
    const double u = d.mT / std::max(1.0, d.mDur);
    const double uc = std::min(1.0, u);
    double r = 1.0;
    enum { kNone, kPause, kSlip, kContinue, kBar } end = kNone;
    switch (d.motion) {
        case kPfVinylBrake: case kPfBrakeEcho: r = 1.0 - uc; if (u >= 1.0) end = kPause; break;
        case kPfQuickBrake: r = std::pow(1.0 - uc, 0.7); if (u >= 1.0) end = kPause; break;
        case kPfSlowBrake: r = 0.5 * (1.0 + std::cos(kPi * uc)); if (u >= 1.0) end = kPause; break;
        case kPfBrakeHold:
            if (d.mFrom < 0.0) { r = uc; if (u >= 1.0) end = kSlip; }  // release ramp
            else r = 1.0 - uc;                                         // brake, then held at standstill
            break;
        case kPfTurntableStop: r = std::pow(1.0 - uc, 1.5) * (1.0 + 0.012 * std::sin(2.0 * kPi * 2.7 * d.mT / sr_)); if (u >= 1.0) end = kPause; break;
        case kPfStartStop:
            if (d.mFrom <= 0.0) { r = std::sqrt(uc); if (u >= 1.0) end = kContinue; }  // motor start
            else { r = std::pow(1.0 - uc, 1.5); if (u >= 1.0) end = kPause; }       // power off
            break;
        case kPfBackspin: case kPfSpinback: case kPfSpinbackEcho: {
            const double peak = d.motion == kPfBackspin ? -3.5 : -3.0;
            if (uc < 0.06) r = 1.0 + (peak - 1.0) * (uc / 0.06);  // the hand pulls the record back
            else r = peak * std::pow(1.0 - (uc - 0.06) / 0.94, 1.6);
            if (u >= 1.0) end = d.motion == kPfBackspin ? kSlip : kPause;
            break;
        }
        case kPfReverseSpin: r = -std::pow(1.0 - uc, 0.8); if (u >= 1.0) end = kPause; break;
        case kPfRewind: r = -(1.0 + 7.0 * uc * uc); if (u >= 1.0) end = kBar; break;
        case kPfTapeRewind:
            r = uc < 0.15 ? 1.0 - uc / 0.15 : -8.0 * std::pow((uc - 0.15) / 0.85, 1.5);
            if (u >= 1.0) end = kBar;
            break;
        case kPfScratchRewind:
            r = uc < 0.5 ? 3.0 * std::sin(2.0 * kPi * 4.0 * uc) : -(2.0 + 16.0 * (uc - 0.5));
            if (u >= 1.0) end = kBar;
            break;
        case kPfPitchDrop: { const double s = uc * uc * (3.0 - 2.0 * uc); r = 1.0 - 0.5 * s; break; }  // held until release
        case kPfPitchRise: r = 1.0 + uc * uc; break;
        case kPfScratch: { const double ph = u - std::floor(u); r = 3.2 * std::sin(2.0 * kPi * ph); break; }  // loops while held
        default: end = kContinue; break;
    }
    d.mRate = r;
    d.mT += 1.0;
    if (end != kNone) {
        const bool owned = d.mOwnsSlip;
        const int endedId = d.motion;
        endMotion(d);
        if (end == kPause) {
            d.playing = false;
            d.playGain = 0.0f;
            d.lastStopId = endedId;
            d.lastStopPos = d.pos;
            if (owned && d.slipActive && !d.rolling && !d.censor) d.slipActive = false;
        } else if (end == kSlip) {
            if (d.slipActive && !d.rolling && !d.censor) { d.slipActive = false; jumpTo(d, d.slipPos); }
        } else if (end == kBar && hasGrid(d)) {
            const double bt = std::floor(beatAt(d, d.pos) / 4.0 + 1e-6) * 4.0;  // land on the bar at or before the rewind's end
            jumpTo(d, std::max(0.0, frameAt(d, std::max(0.0, bt))));
        }
    }
    return r;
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
    const double base = (double)t.sampleRate() / sr_ * (1.0 + d.effPitch) * (1.0 + d.syncCorr);
    const float gStep = 1.0f / (0.004f * sr_);
    const int xfLen = std::max(16, (int)(0.003f * sr_));
    const double maxScratch = 4.0 * (double)t.sampleRate() / sr_;
    const double nativeStep = (double)t.sampleRate() / sr_;
    const bool klOn = d.get(kKeyLock) > 0.5f;
    const float klStep = 1.0f / (0.010f * sr_);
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
        } else if (d.motion >= 0) {
            step = base * motionStep(d);  // brake / spin / rewind / pitch curves (may end the motion)
        } else {
            step = base * (1.0 + d.nudge);
            if (d.reverse) step = -step;
        }
        if (!complete && d.pos + std::fabs(step) + 4.0 >= (double)avail) { d.buffering = true; continue; }  // decoder behind: wait
        float a, b;
        readFrame(pcm, avail, d.pos, a, b);
        if (d.scratching || d.motion >= 0) {  // fast scratch / spin: blend in the anti-aliased read (only above 1.25x of the track rate)
            const double rel = std::fabs(step) * sr_ / (double)t.sampleRate();
            if (rel > 1.25) {
                float ba, bb;
                readBox(pcm, avail, d.pos, std::fabs(step), ba, bb);
                const float w = (float)std::min(1.0, (rel - 1.25) / 0.25);
                a += (ba - a) * w;
                b += (bb - b) * w;
            }
        }
        if (d.motion >= 0) {  // near standstill a record is silent (and a fixed read position would be DC)
            const float mg = (float)std::min(1.0, std::fabs(d.mRate) / 0.12);
            a *= mg;
            b *= mg;
        }
        if (d.xfRemain > 0) {
            float oa, ob;
            readFrame(pcm, avail, d.oldPos, oa, ob);
            const float w = (float)d.xfRemain / (float)xfLen;
            a = a * (1.0f - w) + oa * w;
            b = b * (1.0f - w) + ob * w;
            d.oldPos += step;
            --d.xfRemain;
        }
        // key lock: normal forward playback only (scratch / reverse / cue preview stay direct, like a CDJ)
        const bool klWant = klOn && !d.scratching && !d.reverse && d.motion < 0 && step > 0.0;
        if (klWant && d.klMix <= 0.0f) d.keyLock.reset();
        d.klMix = klWant ? std::min(1.0f, d.klMix + klStep) : std::max(0.0f, d.klMix - klStep);
        if (d.klMix > 0.0f) {
            float ka, kb;
            d.keyLock.process(pcm, avail, d.pos, nativeStep, ka, kb);
            a += (ka - a) * d.klMix;
            b += (kb - b) * d.klMix;
        }
        l[i] = a * d.playGain;
        r[i] = b * d.playGain;
        d.pos += step;
        if (d.slipActive && d.playing && !d.cuePreview) d.slipPos += base * (1.0 + d.nudge);  // the track runs on underneath
        if (d.rolling && step > 0.0 && d.pos >= d.rollIn + d.rollLen) jumpTo(d, d.rollIn + (d.pos - d.rollIn - d.rollLen));
        else if (d.loopActive && step > 0.0 && d.pos >= d.loopOut && d.loopOut > d.loopIn) jumpTo(d, d.loopIn + (d.pos - d.loopOut));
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

void DjEngine::renderAdd(float* l, float* r, int n, float* cueL, float* cueR) {
    if (!prepared_) return;
    updateClock();
    int off = 0;
    while (off < n) {
        const int c = std::min(kMaxBlock, n - off);
        blockBeat_ = clockBeat_ + (double)off * clockBpf_;
        processBlock(l + off, r + off, c, cueL && cueR ? cueL + off : nullptr, cueL && cueR ? cueR + off : nullptr);
        off += c;
    }
}

void DjEngine::processBlock(float* outL, float* outR, int n, float* cueL, float* cueR) {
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
                d.slipActive = d.rolling = d.reverse = d.censor = false;
                d.needSnap = true;
                d.syncCorr = 0.0;
                d.keyLock.reset();
                d.motion = -1;
                d.mOwnsSlip = false;
                d.outRemain = 0;
                d.dryGain = 1.0f;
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
            // releases are never dropped (a lost "release" would leave a deck scratching / rolling / reversed)
            const bool silencing = e.cmd == kPause || e.cmd == kCueUp || (e.cmd == kJogTouch && e.value < 0.5) || e.cmd == kRollEnd ||
                                   (e.cmd == kReverse && e.value < 0.5) || (e.cmd == kPerf && e.value < 0.5);
            if (!silencing && now - e.ns > kMaxEventAgeNs) { stale_.fetch_add(1, std::memory_order_relaxed); continue; }
            handle(*decks_[e.deck], e);
        }
    }
    updateSync();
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
        const float tempo = (float)((d.get(kBpm) > 1.0f ? d.get(kBpm) : 120.0f) * (1.0 + d.effPitch) * (1.0 + d.syncCorr));
        for (auto& f : d.fx) f->process(l, r, n, false, tempo, dryL_, dryR_, tail);
        // ---- performance post effects and echo / reverb tails ----
        {
            const double tsr0 = d.track ? d.track->sampleRate() : sr_;
            const double bpf = hasGrid(d) ? tsr0 / sr_ * (1.0 + d.effPitch) * (1.0 + d.syncCorr) / beatLen(d) : 0.0;
            const double b0 = hasGrid(d) ? beatAt(d, d.slipActive ? d.slipPos : d.pos) - (double)n * bpf : 0.0;
            d.post.process(l, r, n, b0, bpf);
            if (d.outRemain > 0) {  // *_OUT: dry fades over the capture window, then the deck stops
                d.outRemain -= n;
                d.dryGain = std::max(0.0f, (float)d.outRemain / (float)d.outLen);
                if (d.outRemain <= 0) { d.tailIn = 0.0f; d.playing = false; d.cuePreview = false; d.outRemain = 0; d.lastStopId = d.outId; d.lastStopPos = d.pos; }
            } else if (d.dryGain < 1.0f && !d.playing && d.playGain <= 0.0f) {
                d.dryGain = 1.0f;  // the next PLAY sounds normal
            } else if (d.dryGain < 1.0f && d.playing) {
                d.dryGain = std::min(1.0f, d.dryGain + (float)n / (0.04f * (float)sr_));  // an OUT cancelled by a second press: dry comes back in 40 ms
            }
            if (d.tailFx.active() || d.tailIn > 0.0f) {
                float tl[kMaxBlock] = {}, tr[kMaxBlock] = {};
                d.tailFx.setTempo(beatSeconds(d));
                d.tailFx.process(l, r, d.tailIn, tl, tr, n);
                for (int i = 0; i < n; ++i) { l[i] = l[i] * d.dryGain + tl[i]; r[i] = r[i] * d.dryGain + tr[i]; }
            } else if (d.dryGain < 1.0f) {
                for (int i = 0; i < n; ++i) { l[i] *= d.dryGain; r[i] *= d.dryGain; }
            }
            d.pubMotion.store(d.motion, std::memory_order_relaxed);
            d.pubPost.store((int)d.post.mask(), std::memory_order_relaxed);
            d.pubTail.store(d.tailFx.active() ? 1 : 0, std::memory_order_relaxed);
        }
        if (cueL) {  // pre-fader listen: what the deck sounds like before its channel fader
            std::copy(l, l + n, preL_[k]);
            std::copy(r, r + n, preR_[k]);
        }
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
                         (d.loopActive || d.rolling ? 16 : 0) | (d.buffering ? 32 : 0) | (d.synced ? 64 : 0) | (d.rolling ? 128 : 0) |
                         (d.reverse ? 256 : 0), std::memory_order_relaxed);
        d.pubRate.store(d.scratching ? (float)(d.vel * sr_ / tsr)
                                     : (d.playing ? (float)((1.0 + d.effPitch) * (1.0 + d.syncCorr) * (1.0 + d.nudge) * (d.reverse ? -1.0 : 1.0)) : 0.0f),
                        std::memory_order_relaxed);
        d.pubBeat.store(hasGrid(d) ? beatAt(d, d.pos) : -1e9, std::memory_order_relaxed);
        d.pubEffPitch.store((float)d.effPitch, std::memory_order_relaxed);
        d.pubSlip.store(d.slipActive ? d.slipPos / tsr : -1.0, std::memory_order_relaxed);
        d.pubPhaseErr.store(d.phaseErr, std::memory_order_relaxed);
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
    loops_.render(sumL, sumR, n, clockValid_, blockBeat_, clockBpf_);
    {
        const Deck& cd = *decks_[globals_[kSyncMaster].load(std::memory_order_relaxed) > 0.5f ? 1 : 0];
        sfx_.render(sumL, sumR, n, clockValid_, blockBeat_, clockBpf_, beatSeconds(cd));
    }
    // master FX follow the sync master's current tempo
    const Deck& md = *decks_[globals_[kSyncMaster].load(std::memory_order_relaxed) > 0.5f ? 1 : 0];
    const float mtempo = (float)((md.get(kBpm) > 1.0f ? md.get(kBpm) : 120.0f) * (1.0 + md.effPitch) * (1.0 + md.syncCorr));
    for (auto& f : masterFx_) f->process(sumL, sumR, n, false, mtempo, dryL_, dryR_, tail);
    float mp = 0.0f;
    for (int i = 0; i < n; ++i) {
        const float g = masterSm_.next();
        float a = sumL[i] * g, b = sumR[i] * g;
        if (!std::isfinite(a)) a = 0.0f;
        if (!std::isfinite(b)) b = 0.0f;
        outL[i] += a;
        outR[i] += b;
        sumL[i] = a;  // master as it leaves the DJ mixer (the cue mix blends it in)
        sumR[i] = b;
        mp = std::max(mp, std::max(std::fabs(a), std::fabs(b)));
    }
    if (cueL) {
        // Headphone cue: smoothed per-deck PFL gates (no clicks when a CUE button flips), cue/master
        // blend and level. Finite and bounded; the output stage adds its own safety clip.
        for (int k = 0; k < kDecks; ++k) pflSm_[k].setTarget(decks_[k]->get(kPfl) > 0.5f ? 1.0f : 0.0f);
        cueMixSm_.setTarget(globals_[kCueMix].load(std::memory_order_relaxed));
        cueLevelSm_.setTarget(dbToGain(globals_[kCueLevel].load(std::memory_order_relaxed)));
        for (int i = 0; i < n; ++i) {
            float cl = 0.0f, cr = 0.0f;
            for (int k = 0; k < kDecks; ++k) {
                const float g = pflSm_[k].next();
                cl += preL_[k][i] * g;
                cr += preR_[k][i] * g;
            }
            const float mx = cueMixSm_.next(), lv = cueLevelSm_.next();
            float a = lv * ((1.0f - mx) * cl + mx * sumL[i]);
            float b = lv * ((1.0f - mx) * cr + mx * sumR[i]);
            if (!std::isfinite(a)) a = 0.0f;
            if (!std::isfinite(b)) b = 0.0f;
            cueL[i] += a;
            cueR[i] += b;
        }
    }
    masterPeak_.store(std::max(mp, masterPeak_.load(std::memory_order_relaxed) * 0.85f), std::memory_order_relaxed);
}

}  // namespace fx
