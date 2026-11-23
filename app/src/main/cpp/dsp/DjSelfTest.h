// FX Studio — DJ engine self-test (offline, private engine instances: never touches the live stream).
//
// Runs the same measurements as the host test suite on the device's own CPU/ABI, so the Validation
// Lab (mode J) can show that the compiled engine on the phone behaves like the tested one:
// beat analysis, position accuracy, sync lock, EQ kill, crossfader, every DJ effect on a deck and on
// the master, sampler quantize, recorder round trip and the real-time CPU margin.
#pragma once

namespace fx {

struct DjSelfTestResult {
    // analysis of a synthetic 124 BPM track
    double bpmFound = 0, bpmError = 99, gridErrorMs = 999, confidence = 0;
    // playback at +3 % pitch for 10 s: position error
    double positionErrorMs = 999;
    // follower 120 BPM synced to a 128 BPM master for 20 s: worst beat phase error
    double syncErrorMs = 999;
    // low-band kill on a 60 Hz tone (dB, negative), smooth crossfader at centre (dB per deck)
    double eqKillDb = 0, xfCenterDb = 0;
    // effects: tested / failures (non-finite, silent or unstable) on deck slots and master slots
    int fxTested = 0, fxFailed = 0;
    char fxFailedIds[160] = {0};
    // sampler: pad hit with quantize 1/4 lands on the deck's beat (ms error)
    double samplerQuantizeErrorMs = 999;
    // recorder: frames written vs pushed, dropped frames, header valid
    double recFrames = 0, recExpected = 0, recDropped = 0;
    bool recHeaderOk = false;
    // 2 decks + EQ + filter + 2 deck FX each + 2 master FX + sampler: x real time on this CPU
    double cpuRealtime = 0;
    // key lock at +8 %: pitch error (% of 440 Hz) and worst 192-frame callback of 2 key-locked decks (us)
    double keyLockPitchErrorPct = 99, keyLockWorstUs = 1e9;
    double elapsedMs = 0;
};

// tmpDir: writable directory for the recorder round trip (the file is deleted afterwards).
void runDjSelfTest(const char* tmpDir, DjSelfTestResult& out);

}  // namespace fx
