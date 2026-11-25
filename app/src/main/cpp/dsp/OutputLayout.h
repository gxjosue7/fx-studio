// FX Studio — output channel layout (master + headphone cue) for the Oboe callback.
//
// Pure, allocation-free and host-tested. The DJ engine renders a stereo master and a stereo cue;
// this decides what each device channel receives:
//   kOutStereo : ch 1/2 = master (cue not heard; the default for phone speaker / Bluetooth)
//   kOutSplit  : ch 1 = master mono, ch 2 = cue mono — one stereo jack + a split (Y) cable, or
//                headphones on one side, so the DJ previews with any wired stereo output
//   kOutMulti  : ch 1/2 = master, ch 3/4 = cue — a USB audio interface with >= 4 output channels
// A request that the stream cannot honour (multi on a 2-channel stream) falls back to stereo and
// the returned layout says so (the UI reports the real routing, never the requested one).
#pragma once

#include <algorithm>
#include <cmath>

namespace fx {

enum OutLayout : int { kOutStereo = 0, kOutSplit = 1, kOutMulti = 2 };

inline int effectiveLayout(int requested, int channels) {
    if (requested == kOutMulti) return channels >= 4 ? kOutMulti : kOutStereo;
    if (requested == kOutSplit) return channels >= 2 ? kOutSplit : kOutStereo;
    return kOutStereo;
}

// Soft safety clip for the cue path (the master has the full limiter): transparent below 0.8.
inline float cueClip(float x) {
    if (!std::isfinite(x)) return 0.0f;
    const float a = std::fabs(x);
    if (a <= 0.8f) return x;
    const float y = 0.8f + 0.2f * std::tanh((a - 0.8f) / 0.2f);
    return x < 0.0f ? -y : y;
}

// Interleaved write of n frames. cl/cr may be null (no cue rendered) for kOutStereo.
inline int writeLayout(float* o, int ch, int n, const float* l, const float* r, const float* cl, const float* cr, int requested) {
    const int lay = (cl && cr) ? effectiveLayout(requested, ch) : kOutStereo;
    if (ch < 2) {
        for (int i = 0; i < n; ++i) o[i] = 0.5f * (l[i] + r[i]);
        return kOutStereo;
    }
    for (int i = 0; i < n; ++i) {
        float* f = o + (size_t)i * (size_t)ch;
        if (lay == kOutSplit) {
            f[0] = 0.5f * (l[i] + r[i]);
            f[1] = cueClip(0.5f * (cl[i] + cr[i]));
        } else {
            f[0] = l[i];
            f[1] = r[i];
        }
        int c = 2;
        if (lay == kOutMulti) {
            f[2] = cueClip(cl[i]);
            f[3] = cueClip(cr[i]);
            c = 4;
        }
        for (; c < ch; ++c) f[c] = 0.0f;
    }
    return lay;
}

}  // namespace fx
