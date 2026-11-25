#include "SfxPlayer.h"

#include <algorithm>
#include <chrono>
#include <cmath>

namespace fx {

namespace {
constexpr int kTrig = 0, kRel = 1, kStopAll = 2;
constexpr int64_t kMaxAgeNs = 250'000'000;
}

int64_t SfxPlayer::nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}
void SfxPlayer::setClockForTest(int64_t (*clock)()) { clock_ = clock ? clock : &nowNs; }

SfxPlayer::Sample* SfxPlayer::makeSample(const float* st, int frames, float sr, float beats) {
    if (!st || frames < 16 || !(sr > 1000.0f)) return nullptr;
    auto* s = new Sample();
    s->st.assign(st, st + (size_t)frames * 2);
    for (float& x : s->st) if (!std::isfinite(x)) x = 0.0f;
    s->frames = frames;
    s->sampleRate = sr;
    s->beats = beats > 0.0f ? beats : 0.0f;
    return s;
}

SfxPlayer::SfxPlayer() {
    for (auto& p : pending_) p.store(noChange());
    for (auto& f : pubFlags_) f.store(0);
    for (auto& l : pubLevel_) l.store(0.0f);
}

SfxPlayer::~SfxPlayer() {
    collect();
    for (int p = 0; p < kPads; ++p) {
        Sample* q = pending_[p].exchange(noChange());
        if (q != noChange()) delete q;
        delete cur_[p];
        cur_[p] = nullptr;
    }
}

void SfxPlayer::prepare(float sr) {
    sr_ = sr;
    for (int p = 0; p < kPads; ++p) {
        pubFlags_[p].store(cur_[p] ? 1 : 0);
        pubLevel_[p].store(0.0f);
        toggled_[p] = false;
    }
    for (auto& v : v_) v = Voice();
    reverb_.prepare(sr);
    echo_.prepare(sr);
    revL_.assign(256, 0.0f); revR_.assign(256, 0.0f); dlyL_.assign(256, 0.0f); dlyR_.assign(256, 0.0f);
    events_.flush();
    retire_.drain();
}

void SfxPlayer::setSample(int pad, Sample* s) {
    if (pad < 0 || pad >= kPads) { delete s; return; }
    Sample* old = pending_[pad].exchange(s, std::memory_order_acq_rel);
    if (old != noChange()) delete old;
}

void SfxPlayer::setPad(int pad, int mode, int quant, float gainDb, float pitch, float length, float reverb, float delay, int choke) {
    if (pad < 0 || pad >= kPads) return;
    Settings& s = set_[pad];
    s.mode.store(std::max(0, std::min(3, mode)));
    s.quant.store(std::max(0, std::min(3, quant)));
    s.gainDb.store(std::isfinite(gainDb) ? std::max(-40.0f, std::min(6.0f, gainDb)) : 0.0f);
    s.pitch.store(std::isfinite(pitch) ? std::max(-12.0f, std::min(12.0f, pitch)) : 0.0f);
    s.length.store(std::isfinite(length) ? std::max(0.0f, std::min(60.0f, length)) : 0.0f);
    s.reverb.store(std::isfinite(reverb) ? std::max(0.0f, std::min(1.0f, reverb)) : 0.0f);
    s.delay.store(std::isfinite(delay) ? std::max(0.0f, std::min(1.0f, delay)) : 0.0f);
    s.choke.store(std::max(0, choke));
}

void SfxPlayer::trigger(int pad) { if (pad >= 0 && pad < kPads) events_.push(Event{pad, kTrig, clock_()}); }
void SfxPlayer::release(int pad) { if (pad >= 0 && pad < kPads) events_.push(Event{pad, kRel, clock_()}); }
void SfxPlayer::stopAll() { events_.push(Event{0, kStopAll, clock_()}); }
void SfxPlayer::collect() { retire_.drain(); }

SfxPlayer::PadState SfxPlayer::padState(int pad) const {
    PadState s;
    if (pad < 0 || pad >= kPads) return s;
    const int f = pubFlags_[pad].load(std::memory_order_relaxed);
    s.loaded = f & 1; s.playing = f & 2; s.waiting = f & 4;
    s.level = pubLevel_[pad].load(std::memory_order_relaxed);
    return s;
}

void SfxPlayer::fade(Voice& v, float ms) {
    v.target = 0.0f;
    v.step = 1.0f / std::max(1.0f, ms * 0.001f * sr_);
}

SfxPlayer::Voice* SfxPlayer::freeVoice() {
    int audible = 0;
    for (auto& v : v_) if (v.on && v.target > 0.0f) ++audible;
    if (audible >= kAudible) {  // steal the oldest audible voice (fade, never a click)
        Voice* old = nullptr;
        for (auto& v : v_) if (v.on && v.target > 0.0f && (!old || v.age < old->age)) old = &v;
        if (old) fade(*old, 4.0f);
    }
    for (auto& v : v_) if (!v.on) return &v;
    Voice* q = nullptr;  // every slot busy: reuse the quietest fading one
    for (auto& v : v_) if (v.target <= 0.0f && (!q || v.env < q->env)) q = &v;
    return q;
}

void SfxPlayer::start(int pad, bool clockValid, double beat) {
    const Sample* s = cur_[pad];
    if (!s) return;
    const Settings& st = set_[pad];
    const int mode = st.mode.load(std::memory_order_relaxed);
    const int choke = st.choke.load(std::memory_order_relaxed);
    // a pad retriggers itself; a choke group cuts its members
    for (auto& v : v_) {
        if (!v.on || v.target <= 0.0f) continue;
        if (v.pad == pad || (choke > 0 && set_[v.pad].choke.load(std::memory_order_relaxed) == choke)) fade(v, 6.0f);
    }
    Voice* v = freeVoice();
    if (!v) return;
    *v = Voice();
    v->on = true;
    v->pad = pad;
    v->s = s;
    v->age = ++ageCounter_;
    v->held = mode == kHold;
    v->looping = mode == kToggle || mode == kLoop;
    v->synced = s->beats > 0.0f && clockValid;
    v->rate = (double)s->sampleRate / sr_ * std::pow(2.0, st.pitch.load(std::memory_order_relaxed) / 12.0);
    v->gain = dbToGain(st.gainDb.load(std::memory_order_relaxed));
    v->rev = st.reverb.load(std::memory_order_relaxed);
    v->dly = st.delay.load(std::memory_order_relaxed);
    const float len = st.length.load(std::memory_order_relaxed);
    v->maxLen = len > 0.0f ? (int64_t)(len * sr_) : 0;
    v->env = 0.0f;
    v->target = 1.0f;
    v->step = 1.0f / (0.001f * sr_);  // 1 ms attack: no click even on a hard sample start
    const int q = st.quant.load(std::memory_order_relaxed);
    if (clockValid && q != kQOff) {
        const double unit = q == kQ16 ? 0.25 : q == kQBeat ? 1.0 : 4.0;
        // a press up to 1/32 note late still counts as "on the line" and plays at once
        const double near = std::floor(beat / unit + 1e-9) * unit;
        if (beat - near < std::min(0.125, unit * 0.5)) { v->startBeat = beat; v->waiting = false; }
        else { v->startBeat = near + unit; v->waiting = true; }
    } else {
        v->startBeat = clockValid ? beat : 0.0;
        v->waiting = false;
    }
}

void SfxPlayer::render(float* l, float* r, int n, bool clockValid, double beat, double bpf, double beatSec) {
    // swaps
    for (int p = 0; p < kPads; ++p) {
        if (pending_[p].load(std::memory_order_acquire) == noChange() || retire_.freeSpace() < 1) continue;
        Sample* s = pending_[p].exchange(noChange(), std::memory_order_acq_rel);
        if (s == noChange()) continue;
        for (auto& v : v_) if (v.on && v.pad == p) v.on = false;  // the old sound stops (its buffer is retired)
        if (cur_[p]) retire_.push(cur_[p], &deleteSample);
        cur_[p] = s;
        toggled_[p] = false;
    }
    // events
    Event e;
    int64_t now = 0;
    while (events_.pop(e)) {
        if (now == 0) now = clock_();
        if (e.cmd == kStopAll) {
            for (auto& v : v_) if (v.on) { v.waiting = false; fade(v, 10.0f); }
            for (bool& t : toggled_) t = false;
            continue;
        }
        const int mode = set_[e.pad].mode.load(std::memory_order_relaxed);
        if (e.cmd == kTrig) {
            if (now - e.ns > kMaxAgeNs) continue;  // a stale press never fires seconds later
            if (mode == kToggle || mode == kLoop) {
                if (toggled_[e.pad]) {
                    toggled_[e.pad] = false;
                    for (auto& v : v_) if (v.on && v.pad == e.pad) {
                        if (mode == kLoop && v.synced && !v.waiting) v.looping = false;  // finishes the current cycle
                        else { v.waiting = false; fade(v, 8.0f); }
                    }
                    continue;
                }
                toggled_[e.pad] = true;
            }
            start(e.pad, clockValid, beat);
        } else if (e.cmd == kRel && mode == kHold) {
            for (auto& v : v_) if (v.on && v.pad == e.pad && v.held) { v.waiting = false; fade(v, 15.0f); }
        }
    }
    // voices
    const int m = std::min(n, (int)revL_.size());
    std::fill(revL_.begin(), revL_.begin() + m, 0.0f);
    std::fill(revR_.begin(), revR_.begin() + m, 0.0f);
    std::fill(dlyL_.begin(), dlyL_.begin() + m, 0.0f);
    std::fill(dlyR_.begin(), dlyR_.begin() + m, 0.0f);
    float padPeak[kPads] = {};
    bool padOn[kPads] = {}, padWait[kPads] = {};
    bool anySend = false;
    const float g1 = dbToGain(masterDb_.load(std::memory_order_relaxed));
    int active = 0;
    for (auto& v : v_) {
        if (!v.on) continue;
        const Sample& s = *v.s;
        const double frames = (double)s.frames;
        for (int i = 0; i < m; ++i) {
            const double b = beat + (double)i * bpf;
            if (v.waiting) {
                if (!clockValid || b + 1e-9 >= v.startBeat) { v.waiting = false; v.startBeat = clockValid ? v.startBeat : b; }
                else continue;
            }
            double pos;
            if (v.synced && clockValid) pos = (b - v.startBeat) / (double)s.beats * frames;
            else pos = v.pos;
            const double span = frames - 1.0;  // last readable start (linear read uses k + 1)
            if (v.looping && pos >= span) {
                if (v.synced && clockValid) pos = std::fmod(pos, span);
                else { v.pos = std::fmod(v.pos, span); pos = v.pos; }
            }
            if (pos >= span) { v.on = false; break; }  // a one shot (or a loop that was asked to finish) ended
            if (v.maxLen > 0 && v.played >= v.maxLen && v.target > 0.0f) fade(v, 10.0f);
            const int64_t k = (int64_t)pos;
            const float f = (float)(pos - (double)k);
            const float* q = s.st.data() + k * 2;
            const float a = q[0] + (q[2] - q[0]) * f, c = q[1] + (q[3] - q[1]) * f;
            if (v.env < v.target) v.env = std::min(v.target, v.env + v.step);
            else if (v.env > v.target) v.env = std::max(v.target, v.env - v.step);
            const float g = v.env * v.gain;
            const float oa = a * g, oc = c * g;
            l[i] += oa * g1;
            r[i] += oc * g1;
            if (v.rev > 0.0f) { revL_[(size_t)i] += oa * v.rev; revR_[(size_t)i] += oc * v.rev; }
            if (v.dly > 0.0f) { dlyL_[(size_t)i] += oa * v.dly; dlyR_[(size_t)i] += oc * v.dly; }
            padPeak[v.pad] = std::max(padPeak[v.pad], std::fabs(oa) + std::fabs(oc));
            if (!(v.synced && clockValid)) v.pos += v.rate;
            ++v.played;
            if (v.env <= 0.0f && v.target <= 0.0f) { v.on = false; break; }
        }
        if (v.on) {
            if (v.rev > 0.0f || v.dly > 0.0f) anySend = true;
            ++active;
            if (v.waiting) padWait[v.pad] = true; else padOn[v.pad] = true;
        }
    }
    (void)master_;
    // shared sends (keep ringing after the voices end)
    if (anySend || reverb_.active() || echo_.active()) {
        float tl[256] = {}, tr[256] = {};
        if (anySend && !reverb_.active()) reverb_.start(TailFx::kReverb, beatSec);
        if (anySend && !echo_.active()) echo_.start(TailFx::kEcho, beatSec);
        echo_.setTempo(beatSec);
        reverb_.process(revL_.data(), revR_.data(), 1.0f, tl, tr, m);
        echo_.process(dlyL_.data(), dlyR_.data(), 1.0f, tl, tr, m);
        for (int i = 0; i < m; ++i) { l[i] += tl[i] * g1; r[i] += tr[i] * g1; }
    }
    for (int p = 0; p < kPads; ++p) {
        pubFlags_[p].store((cur_[p] ? 1 : 0) | (padOn[p] ? 2 : 0) | (padWait[p] ? 4 : 0) | (toggled_[p] ? 8 : 0), std::memory_order_relaxed);
        pubLevel_[p].store(std::max(padPeak[p], pubLevel_[p].load(std::memory_order_relaxed) * 0.8f), std::memory_order_relaxed);
    }
    activeVoices_.store(active, std::memory_order_relaxed);
}

}  // namespace fx
