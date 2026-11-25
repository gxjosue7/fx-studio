#include "LoopPlayer.h"

#include <algorithm>
#include <chrono>
#include <cmath>

#include "DspCore.h"

namespace fx {

namespace {
constexpr int kPlay = 0, kStop = 1, kStopEnd = 2, kStopAll = 3;
constexpr int64_t kMaxAgeNs = 250'000'000;

inline void cubic(const int16_t* pcm, int64_t avail, double pos, float& a, float& b) {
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

int64_t LoopPlayer::nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

void LoopPlayer::setClockForTest(int64_t (*clock)()) { clock_ = clock ? clock : &nowNs; }

LoopPlayer::Loop* LoopPlayer::makeLoop(const float* st, int frames, float rate, float beats) {
    if (!st || frames < 64 || beats <= 0.0f) return nullptr;
    auto* l = new Loop();
    l->frames = frames;
    l->sampleRate = rate;
    l->beats = beats;
    const int64_t total = (int64_t)frames * 2 + 16;
    l->pcm.assign((size_t)total * 2, 0);
    for (int64_t i = 0; i < total; ++i) {
        const int64_t k = i % frames;
        for (int c = 0; c < 2; ++c) {
            const float x = std::max(-1.0f, std::min(1.0f, st[k * 2 + c]));
            l->pcm[(size_t)(i * 2 + c)] = (int16_t)std::lround(x * 32767.0f);
        }
    }
    return l;
}

LoopPlayer::~LoopPlayer() {
    collect();
    for (auto& s : slots_) {
        Loop* p = s.pending.exchange(noChange());
        if (p != noChange()) delete p;
        delete s.loop;
        s.loop = nullptr;
    }
}

void LoopPlayer::prepare(float outRate) {
    sr_ = outRate;
    for (auto& s : slots_) {
        s.kl.prepare(outRate);
        s.playing = s.waiting = s.stopAtEnd = false;
        s.env = s.envTarget = 0.0f;
    }
    events_.flush();
    retire_.drain();
}

void LoopPlayer::setLoop(int slot, Loop* loop) {
    if (slot < 0 || slot >= kSlots) { delete loop; return; }
    Loop* old = slots_[slot].pending.exchange(loop, std::memory_order_acq_rel);
    if (old != noChange()) delete old;  // a previous pending loop that the audio thread never took
}

void LoopPlayer::play(int slot, int quant) {
    if (slot < 0 || slot >= kSlots) return;
    events_.push(Event{slot, kPlay, quant, clock_()});
}
void LoopPlayer::stop(int slot, bool atCycleEnd) {
    if (slot < 0 || slot >= kSlots) return;
    events_.push(Event{slot, atCycleEnd ? kStopEnd : kStop, 0, clock_()});
}
void LoopPlayer::stopAll() { events_.push(Event{0, kStopAll, 0, clock_()}); }
void LoopPlayer::setGainDb(int slot, float db) { if (slot >= 0 && slot < kSlots && std::isfinite(db)) slots_[slot].gainDb.store(std::max(-60.0f, std::min(6.0f, db))); }
void LoopPlayer::setKeyLock(int slot, bool on) { if (slot >= 0 && slot < kSlots) slots_[slot].keyLock.store(on); }
void LoopPlayer::collect() { retire_.drain(); }

LoopPlayer::State LoopPlayer::state(int slot) const {
    State st;
    if (slot < 0 || slot >= kSlots) return st;
    const int f = slots_[slot].pubFlags.load(std::memory_order_relaxed);
    st.loaded = f & 1;
    st.playing = f & 2;
    st.waiting = f & 4;
    st.phase = slots_[slot].pubPhase.load(std::memory_order_relaxed);
    st.beats = slots_[slot].pubBeats.load(std::memory_order_relaxed);
    return st;
}

void LoopPlayer::render(float* l, float* r, int n, bool clockValid, double beat, double bpf) {
    // swaps
    for (auto& s : slots_) {
        if (s.pending.load(std::memory_order_acquire) == noChange() || retire_.freeSpace() < 1) continue;
        Loop* p = s.pending.exchange(noChange(), std::memory_order_acq_rel);
        if (p == noChange()) continue;
        if (s.loop) retire_.push(s.loop, &deleteLoop);
        s.loop = p;
        s.playing = s.waiting = s.stopAtEnd = false;
        s.env = s.envTarget = 0.0f;
        s.kl.reset();
    }
    // events
    Event e;
    int64_t now = 0;
    while (events_.pop(e)) {
        if (now == 0) now = clock_();
        const bool silencing = e.cmd != kPlay;
        if (!silencing && now - e.ns > kMaxAgeNs) continue;
        if (e.cmd == kStopAll) {
            for (auto& s : slots_) { s.waiting = false; s.envTarget = 0.0f; s.stopAtEnd = false; }
            continue;
        }
        Slot& s = slots_[e.slot];
        if (e.cmd == kPlay) {
            if (!s.loop) continue;
            s.quant = e.arg;
            s.stopAtEnd = false;
            if (s.playing && s.envTarget > 0.0f) continue;  // already running: keep the phase
            if (clockValid && e.arg != kFree) {
                const double step = e.arg == kBar ? 4.0 : 1.0;
                s.startBeat = std::ceil(beat / step - 1e-9) * step;
                s.waiting = true;
                s.synced = true;
            } else {
                s.waiting = false;
                s.playing = true;
                s.synced = clockValid;
                s.startBeat = clockValid ? beat : 0.0;
                s.ownBeat = 0.0;
                s.env = 0.0f;
                s.envTarget = 1.0f;
                s.kl.reset();
            }
        } else if (e.cmd == kStop) {
            s.waiting = false;
            s.envTarget = 0.0f;
        } else if (e.cmd == kStopEnd) {
            if (s.waiting) s.waiting = false;
            else if (s.playing) s.stopAtEnd = true;
        }
    }
    for (auto& s : slots_) renderSlot(s, l, r, n, clockValid, beat, bpf);
}

void LoopPlayer::renderSlot(Slot& s, float* l, float* r, int n, bool clockValid, double beat, double bpf) {
    const Loop* lp = s.loop;
    int flags = lp ? 1 : 0;
    if (!lp) { s.pubFlags.store(0, std::memory_order_relaxed); return; }
    const double frames = (double)lp->frames;
    const double beats = (double)lp->beats;
    const int64_t avail = (int64_t)lp->pcm.size() / 2;
    const double ns = (double)lp->sampleRate / (double)sr_;
    const float g1 = dbToGain(s.gainDb.load(std::memory_order_relaxed));
    const bool klWant = s.keyLock.load(std::memory_order_relaxed);
    if (klWant != s.klOn) { s.klOn = klWant; s.kl.reset(); }
    const float envStep = 1.0f / (0.004f * sr_);  // 4 ms fades
    const double ownBpf = 1.0 / (frames / beats / ns);  // beats per output frame at the loop's own tempo
    if (clockValid) s.lastBpf = bpf;
    for (int i = 0; i < n; ++i) {
        const double b = beat + (double)i * bpf;
        if (s.waiting) {
            if (!clockValid) { s.waiting = false; s.playing = true; s.synced = false; s.ownBeat = 0.0; s.env = 0.0f; s.envTarget = 1.0f; s.kl.reset(); }
            else if (b + 1e-9 >= s.startBeat) { s.waiting = false; s.playing = true; s.env = 0.0f; s.envTarget = 1.0f; s.kl.reset(); }
            else continue;
        }
        if (!s.playing) continue;
        // position in loop beats
        double lb;
        if (s.synced && clockValid) {
            lb = b - s.startBeat;
            s.ownBeat = lb;
        } else {
            const double step = s.lastBpf > 0.0 ? s.lastBpf : ownBpf;
            s.ownBeat += step;
            lb = s.ownBeat;
        }
        double cyc = std::fmod(lb, beats);
        if (cyc < 0.0) cyc += beats;
        if (s.stopAtEnd) {
            // stop when the cycle wraps (fade starts a few ms before the end)
            const double remainBeats = beats - cyc;
            const double stepB = (s.synced && clockValid) ? bpf : (s.lastBpf > 0 ? s.lastBpf : ownBpf);
            if (stepB > 0.0 && remainBeats / stepB <= 0.004 * sr_) s.envTarget = 0.0f;
        }
        const double pos = cyc / beats * frames;
        float a, c;
        if (s.klOn) {
            // key lock: playhead at pos, the grains read at the loop's native rate
            s.kl.process(lp->pcm.data(), avail, pos, ns, a, c);
        } else {
            cubic(lp->pcm.data(), avail, pos, a, c);
        }
        if (s.env < s.envTarget) s.env = std::min(s.envTarget, s.env + envStep);
        else if (s.env > s.envTarget) s.env = std::max(s.envTarget, s.env - envStep);
        s.gain += (g1 - s.gain) * 0.002f;
        const float g = s.env * s.gain;
        l[i] += a * g;
        r[i] += c * g;
        if (s.env <= 0.0f && s.envTarget <= 0.0f) { s.playing = false; s.stopAtEnd = false; }
    }
    if (s.playing) flags |= 2;
    if (s.waiting) flags |= 4;
    s.pubFlags.store(flags, std::memory_order_relaxed);
    double ph = std::fmod(s.ownBeat, beats);
    if (ph < 0) ph += beats;
    s.pubPhase.store((float)(ph / beats), std::memory_order_relaxed);
    s.pubBeats.store((float)beats, std::memory_order_relaxed);
}

}  // namespace fx
