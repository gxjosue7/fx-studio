#include "RemixEngine.h"

#include <algorithm>
#include <cmath>

#include "DspCore.h"

namespace fx {

char RemixEngine::tagByte_ = 0;

namespace {
inline void cubicRead(const int16_t* pcm, int64_t avail, double pos, float& a, float& b) {
    const int64_t i = (int64_t)std::floor(pos);
    if (i < 1 || i + 2 >= avail) {
        if (i >= 0 && i < avail) { a = pcm[i * 2] * (1.0f / 32768.0f); b = pcm[i * 2 + 1] * (1.0f / 32768.0f); }
        else a = b = 0.0f;
        return;
    }
    const float f = (float)(pos - (double)i);
    const int16_t* q = pcm + (i - 1) * 2;
    float o[2];
    for (int c = 0; c < 2; ++c) {
        const float xm1 = q[c], x0 = q[2 + c], x1 = q[4 + c], x2 = q[6 + c];
        const float c1 = 0.5f * (x1 - xm1), c2 = xm1 - 2.5f * x0 + 2.0f * x1 - 0.5f * x2, c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1);
        o[c] = (((c3 * f + c2) * f + c1) * f + x0) * (1.0f / 32768.0f);
    }
    a = o[0];
    b = o[1];
}
}  // namespace

RemixEngine::Set::~Set() {
    if (mix) mix->release();
    for (auto* s : stems) if (s) s->release();
}

RemixEngine::RemixEngine() {
    (void)effectRegistry();
    for (int s = 0; s < kStems; ++s) {
        fx_[s] = std::make_unique<FxSlot>();
        gainDb_[s].store(0.0f);
        mute_[s].store(false);
        solo_[s].store(false);
    }
}

RemixEngine::~RemixEngine() {
    collect();
    Set* p = pending_.exchange(noChange());
    if (p != noChange()) delete p;
    delete cur_;
}

void RemixEngine::prepare(float sr) {
    std::lock_guard<std::mutex> lock(control_);
    sr_ = sr;
    for (auto& f : fx_) f->prepare(sr_, kMaxBlock);
    for (auto& sm : stemSm_) { sm.setup(sr_, 12.0f); sm.snap(0.0f); }
    volSm_.setup(sr_, 20.0f);
    volSm_.snap(dbToGain(volumeDb_.load()));
    kl_.prepare(sr_);
    run_ = 0.0f;
    fxSeen_ = 0;
    retire_.drain();
}

void RemixEngine::load(DjTrack* mix, DjTrack* const stems[kStems]) {
    Set* s = nullptr;
    if (mix) {
        s = new Set();
        s->mix = mix;
        mix->retain();
        for (int i = 0; i < kStems; ++i) {
            s->stems[i] = stems ? stems[i] : nullptr;
            if (s->stems[i]) s->stems[i]->retain();
        }
    }
    Set* old = pending_.exchange(s, std::memory_order_acq_rel);
    if (old != noChange()) delete old;
}

void RemixEngine::setStemGain(int s, float db) { if (s >= 0 && s < kStems && std::isfinite(db)) gainDb_[s].store(clampf(db, -60.0f, 6.0f)); }
void RemixEngine::setMute(int s, bool on) { if (s >= 0 && s < kStems) mute_[s].store(on); }
void RemixEngine::setSolo(int s, bool on) { if (s >= 0 && s < kStems) solo_[s].store(on); }
bool RemixEngine::setFx(int s, int chainIndex) {
    if (s < 0 || s >= kStems) return false;
    std::unique_lock<std::mutex> lock(control_);
    const bool ok = fx_[s]->setEffect(chainIndex, sr_, kMaxBlock);
    fxEpoch_.fetch_add(1, std::memory_order_release);
    return ok;
}
void RemixEngine::setFxEnabled(int s, bool on) { if (s >= 0 && s < kStems) fx_[s]->setEnabled(on); }
void RemixEngine::setFxMix(int s, float m) { if (s >= 0 && s < kStems) fx_[s]->setMix(m); }
void RemixEngine::setFxParam(int s, int p, float v) { if (s >= 0 && s < kStems) fx_[s]->setParam(p, v); }
void RemixEngine::setGrid(float bpm, double firstBeat) { bpm_.store(bpm > 1.0f && bpm < 400.0f ? bpm : 0.0f); firstBeat_.store(firstBeat); }
void RemixEngine::setTargetBpm(float bpm) { target_.store(bpm > 1.0f && bpm < 400.0f ? bpm : 0.0f); }
void RemixEngine::setKeyLock(bool on) { keyLock_.store(on); }
void RemixEngine::setVolumeDb(float db) { if (std::isfinite(db)) volumeDb_.store(clampf(db, -60.0f, 6.0f)); }
void RemixEngine::play(bool on) { playing_.store(on); }
void RemixEngine::seek(double sec) {
    if (!std::isfinite(sec)) return;
    seekTo_.store(std::max(0.0, sec));
    seekSeq_.fetch_add(1, std::memory_order_release);
}
void RemixEngine::collect() {
    std::lock_guard<std::mutex> lock(control_);
    retire_.drain();
}

RemixEngine::State RemixEngine::state() const {
    State s;
    const int f = pubFlags_.load(std::memory_order_relaxed);
    s.loaded = f & 1;
    s.stems = f & 2;
    s.playing = f & 4;
    s.position = pubPos_.load(std::memory_order_relaxed);
    s.length = pubLen_.load(std::memory_order_relaxed);
    s.rate = pubRate_.load(std::memory_order_relaxed);
    s.peak = pubPeak_.load(std::memory_order_relaxed);
    return s;
}

void RemixEngine::renderAdd(float* l, float* r, int n) {
    // install
    if (pending_.load(std::memory_order_acquire) != noChange() && retire_.freeSpace() > 0) {
        Set* p = pending_.exchange(noChange(), std::memory_order_acq_rel);
        if (p != noChange()) {
            if (cur_) retire_.push(cur_, &deleteSet);
            cur_ = p;
            pos_ = 0.0;
            run_ = 0.0f;
            kl_.reset();
        }
    }
    const uint32_t ep = fxEpoch_.load(std::memory_order_acquire);
    if (ep != fxSeen_) {
        bool all = true;
        for (auto& f : fx_) if (f->hasPending() && !f->install(retire_)) all = false;
        if (all) fxSeen_ = ep;
    }
    int off = 0;
    clockValid_ = false;
    firstBlock_ = true;
    while (off < n) {
        const int c = std::min(kMaxBlock, n - off);
        processBlock(l + off, r + off, c);
        firstBlock_ = false;
        off += c;
    }
}

void RemixEngine::processBlock(float* outL, float* outR, int n) {
    Set* s = cur_;
    if (!s || !s->mix) {
        pubFlags_.store(0, std::memory_order_relaxed);
        return;
    }
    DjTrack* mix = s->mix;
    const bool haveStems = s->stems[0] && s->stems[1] && s->stems[2] && s->stems[3];
    const double tsr = mix->sampleRate();
    int64_t avail = mix->available();
    if (haveStems) for (auto* t : s->stems) avail = std::min(avail, t->available());
    const uint32_t sq = seekSeq_.load(std::memory_order_acquire);
    if (sq != seekSeen_) {
        seekSeen_ = sq;
        pos_ = std::min((double)avail, seekTo_.load() * tsr);
        kl_.restart();
    }
    const float bpm = bpm_.load(std::memory_order_relaxed), tgt = target_.load(std::memory_order_relaxed);
    const double rate = (bpm > 1.0f && tgt > 1.0f) ? (double)tgt / (double)bpm : 1.0;
    const double ns = tsr / (double)sr_;
    const bool klWant = keyLock_.load(std::memory_order_relaxed) && std::fabs(rate - 1.0) > 1e-4;
    if (klWant != klOn_) { klOn_ = klWant; kl_.reset(); }
    const bool want = playing_.load(std::memory_order_relaxed) && pos_ < (double)avail - 4;
    // beat clock at the start of renderAdd (valid while playing with a grid)
    if (bpm > 1.0f && want && firstBlock_) {
        const double beatLen = 60.0 / (double)bpm * tsr;
        clockBeat_ = (pos_ - firstBeat_.load(std::memory_order_relaxed) * tsr) / beatLen;
        clockBpf_ = ns * rate / beatLen;
        clockValid_ = true;
    }
    // stem gates
    bool anySolo = false;
    for (int k = 0; k < kStems; ++k) anySolo = anySolo || solo_[k].load(std::memory_order_relaxed);
    for (int k = 0; k < kStems; ++k) {
        const bool on = anySolo ? solo_[k].load(std::memory_order_relaxed) : !mute_[k].load(std::memory_order_relaxed);
        stemSm_[k].setTarget(on ? dbToGain(gainDb_[k].load(std::memory_order_relaxed)) : 0.0f);
    }
    volSm_.setTarget(dbToGain(volumeDb_.load(std::memory_order_relaxed)));
    const int16_t* srcs[kStems];
    if (haveStems) for (int k = 0; k < kStems; ++k) srcs[k] = s->stems[k]->pcm();
    const float runStep = 1.0f / (0.005f * sr_);
    float vl[kStems], vr[kStems];
    for (int i = 0; i < n; ++i) {
        if (want) run_ = std::min(1.0f, run_ + runStep);
        else run_ = std::max(0.0f, run_ - runStep);
        if (run_ <= 0.0f) {
            for (int k = 0; k < kStems; ++k) bufL_[k][i] = bufR_[k][i] = 0.0f;
            continue;
        }
        if (haveStems) {
            if (klOn_) kl_.processLinked(mix->pcm(), srcs, kStems, avail, pos_, ns, vl, vr);
            else for (int k = 0; k < kStems; ++k) cubicRead(srcs[k], avail, pos_, vl[k], vr[k]);
        } else {
            // not separated yet: the mix plays on the "other" channel strip
            float a, b;
            if (klOn_) kl_.process(mix->pcm(), avail, pos_, ns, a, b);
            else cubicRead(mix->pcm(), avail, pos_, a, b);
            for (int k = 0; k < kStems; ++k) vl[k] = vr[k] = 0.0f;
            vl[kStemOther] = a;
            vr[kStemOther] = b;
        }
        for (int k = 0; k < kStems; ++k) { bufL_[k][i] = vl[k] * run_; bufR_[k][i] = vr[k] * run_; }
        pos_ += ns * rate;
    }
    // per-stem gain + FX, sum
    bool tail = false;
    float pk = 0.0f;
    float sumL[kMaxBlock] = {}, sumR[kMaxBlock] = {};
    const float tempo = bpm > 1.0f ? (float)(bpm * rate) : 120.0f;
    for (int k = 0; k < kStems; ++k) {
        float* l = bufL_[k];
        float* r = bufR_[k];
        for (int i = 0; i < n; ++i) { const float g = stemSm_[k].next(); l[i] *= g; r[i] *= g; }
        fx_[k]->process(l, r, n, false, tempo, dryL_, dryR_, tail);
        for (int i = 0; i < n; ++i) { sumL[i] += l[i]; sumR[i] += r[i]; }
    }
    for (int i = 0; i < n; ++i) {
        const float g = volSm_.next();
        float a = sumL[i] * g, b = sumR[i] * g;
        if (!std::isfinite(a)) a = 0.0f;
        if (!std::isfinite(b)) b = 0.0f;
        outL[i] += a;
        outR[i] += b;
        pk = std::max(pk, std::max(std::fabs(a), std::fabs(b)));
    }
    pubPos_.store(pos_ / tsr, std::memory_order_relaxed);
    pubLen_.store((double)avail / tsr, std::memory_order_relaxed);
    pubRate_.store((float)rate, std::memory_order_relaxed);
    pubPeak_.store(std::max(pk, pubPeak_.load(std::memory_order_relaxed) * 0.85f), std::memory_order_relaxed);
    pubFlags_.store(1 | (haveStems ? 2 : 0) | (want ? 4 : 0), std::memory_order_relaxed);
    if (!want && playing_.load(std::memory_order_relaxed) && pos_ >= (double)avail - 4) playing_.store(false);  // end of track
}

}  // namespace fx
