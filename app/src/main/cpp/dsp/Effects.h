// Factory declarations for all built-in effects. Implementations live in effects/*.cpp.
#pragma once

#include <memory>

#include "Effect.h"

namespace fx {

#define FX_DECLARE(name) std::unique_ptr<Effect> make##name();

// A. Echo & Delay
FX_DECLARE(Echo) FX_DECLARE(StereoEcho) FX_DECLARE(PingPongDelay) FX_DECLARE(TapeDelay) FX_DECLARE(AnalogDelay)
FX_DECLARE(DigitalDelay) FX_DECLARE(Slapback) FX_DECLARE(MultiTapDelay) FX_DECLARE(ReverseDelay) FX_DECLARE(DubDelay)
// B. Reverb
FX_DECLARE(RoomReverb) FX_DECLARE(HallReverb) FX_DECLARE(CathedralReverb) FX_DECLARE(PlateReverb) FX_DECLARE(SpringReverb)
FX_DECLARE(ShimmerReverb) FX_DECLARE(GatedReverb) FX_DECLARE(ReverseReverb) FX_DECLARE(AmbientReverb) FX_DECLARE(LargeSpaceReverb)
// C. Modulation
FX_DECLARE(Flanger) FX_DECLARE(Phaser) FX_DECLARE(Chorus) FX_DECLARE(StereoChorus) FX_DECLARE(Tremolo)
FX_DECLARE(Vibrato) FX_DECLARE(RotarySpeaker) FX_DECLARE(AutoPan) FX_DECLARE(RingModulator) FX_DECLARE(FrequencyModulation)
// D. Filters
FX_DECLARE(LowPass) FX_DECLARE(HighPass) FX_DECLARE(BandPass) FX_DECLARE(NotchFilter) FX_DECLARE(CombFilter)
FX_DECLARE(WahWah) FX_DECLARE(AutoFilter) FX_DECLARE(ResonantFilter) FX_DECLARE(DjFilter) FX_DECLARE(FormantFilter)
// E. Distortion & texture
FX_DECLARE(Distortion) FX_DECLARE(Overdrive) FX_DECLARE(Fuzz) FX_DECLARE(Bitcrusher) FX_DECLARE(LoFi)
FX_DECLARE(Saturation) FX_DECLARE(Vinyl) FX_DECLARE(TapeSaturation) FX_DECLARE(WaveShaper) FX_DECLARE(Downsampler)
// F. Pitch & special
FX_DECLARE(PitchShifterFx) FX_DECLARE(Octaver) FX_DECLARE(Harmonizer) FX_DECLARE(FrequencyShifter) FX_DECLARE(RobotVoice)
FX_DECLARE(Glitch) FX_DECLARE(Stutter) FX_DECLARE(Freeze) FX_DECLARE(TapeStop) FX_DECLARE(Scratch)

#undef FX_DECLARE

}  // namespace fx
