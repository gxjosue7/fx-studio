// FX Studio — key lock (time stretch with the pitch preserved) for DJ decks, loops and stems.
//
// WSOLA (waveform-similarity overlap-add) reading straight from 16-bit stereo PCM by position:
//   - grains of 2·hop output frames are read at the source's native rate (pitch unchanged); a new
//     grain starts every hop at the PLAYHEAD (which moves at the deck speed) plus an offset δ chosen
//     so the new grain lines up with what the previous grain is still playing (normalised
//     correlation on a decimated mono read, then a full-resolution refinement), and the two are
//     cross-faded with complementary raised-cosine weights;
//   - because the source is random-access (mmap), there is no input buffering: zero added latency,
//     and a jump (cue, hot cue, loop) restarts the grain at the next frame;
//   - the cost is one bounded search per hop (~21 ms): no per-callback spikes (unlike STFT
//     stretchers, which process whole frames at once).
// Audio thread only after prepare(); no allocation, lock or syscall in process().
#pragma once

#include <cstdint>
#include <vector>

namespace fx {

class KeyLock {
public:
    // Control thread: sizes the grain/hop for the output rate (hop ≈ 21 ms, search ±10 ms).
    void prepare(float outRate);
    // Next process() starts a fresh grain at the playhead (no cross-fade from the past).
    void reset() { fresh_ = true; }
    // A jump happened: the next frame starts a new grain at the playhead, cross-faded from the old one.
    void restart() { restartPending_ = true; }

    // One output frame for a playhead at `pos` source frames; `nativeStep` = srcRate / outRate.
    void process(const int16_t* pcm, int64_t avail, double pos, double nativeStep, float& l, float& r);

    // Linked stems: the grain timing is searched ONCE on `guide` (e.g. the full mix) and the same
    // grains are read from each of the `count` sources (same length/rate as the guide), so stems that
    // sum to the mix stay sample-aligned and the cost is one search for all of them. out*: count values.
    void processLinked(const int16_t* guide, const int16_t* const* srcs, int count, int64_t avail, double pos, double nativeStep,
                       float* outL, float* outR);

    int hop() const { return hop_; }

private:
    void advance(const int16_t* guide, int64_t avail, double pos, double nativeStep);
    double bestStart(const int16_t* pcm, int64_t avail, double nominal, double continuation, double nativeStep);
    static constexpr int kMaxTarget = 512;
    std::vector<float> tgt_, grid_;  // search buffers (allocated in prepare)

    int hop_ = 1024, search_ = 480;
    std::vector<float> fade_;  // rising half of the cross-fade, length hop
    double cur_ = 0.0, prev_ = -1.0;
    int age_ = 0;
    int fadeLen_ = 1024;  // cross-fade length of the current grain (shorter after a jump)
    bool fresh_ = true, restartPending_ = false;
};

}  // namespace fx
