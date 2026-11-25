// FX Studio — device self-test of the features of 1.4 (offline, private engine instances).
//
// The Validation Lab (mode J, step "studio_selftest") runs it on the phone's CPU: headphone cue
// isolation, key detection, stem separation speed and exactness, Remix (4 stems + key lock + FX)
// worst callback, beat-synced loop phase and the factory sound renderer.
#pragma once

namespace fx {

struct StudioSelfTestResult {
    double cueIsolationDb = 0;       // master deck level inside the cue bus (dB below the cued deck)
    int keyFound = -1, keyExpected = 21;
    double keyMs = 0;
    double stemRealtime = 0;         // x real time of the separation (20 s of audio)
    int stemSumErrorLsb = 99;
    double remixRealtime = 0, remixWorstUs = 1e9;
    double loopPhaseErrorMs = 999;
    int soundsRendered = 0, soundsBad = 0;
    double soundsMs = 0;
    // 1.5: DJ Sound FX + performance effects
    int sfxRendered = 0, sfxBad = 0;
    double sfxRenderMs = 0, sfxWorstUs = 1e9;
    bool brakeOk = false, echoOutOk = false;
    double elapsedMs = 0;
};

void runStudioSelfTest(StudioSelfTestResult& out);

}  // namespace fx
