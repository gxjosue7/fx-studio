// Effect registry: descriptors (id, name, category, parameters) for all 60 effects.
// Order here defines the default chain order and the slot indices used through JNI.
#include <cstring>

#include "Effects.h"

namespace fx {

namespace {
using S = Scale;
constexpr Category D = Category::Delay, R = Category::Reverb, M = Category::Modulation, F = Category::Filter,
                   X = Category::Distortion, P = Category::Pitch;

ParamSpec lin(const char* id, const char* name, float mn, float mx, float df, const char* unit = "") {
    return {id, name, mn, mx, df, unit, S::Linear, nullptr};
}
ParamSpec lg(const char* id, const char* name, float mn, float mx, float df, const char* unit) {
    return {id, name, mn, mx, df, unit, S::Log, nullptr};
}
ParamSpec in(const char* id, const char* name, float mn, float mx, float df, const char* unit = "") {
    return {id, name, mn, mx, df, unit, S::Integer, nullptr};
}
ParamSpec ch(const char* id, const char* name, const char* choices, float df, int count) {
    return {id, name, 0.0f, (float)(count - 1), df, "", S::Choice, choices};
}
ParamSpec pct(const char* id, const char* name, float df, float mx = 1.0f) { return lin(id, name, 0.0f, mx, df, "%"); }
ParamSpec mix(float df) { return pct("mix", "Wet/Dry", df); }

std::vector<EffectInfo> build() {
    std::vector<EffectInfo> v;
    v.reserve(60);
    // ---------------------------------------------------------------- A. Echo & Delay
    v.push_back({"echo", "Echo", D, "Eco clássico com repetições amortecidas e largura estéreo.",
                 {lin("time", "Delay Time", 20, 2000, 375, "ms"), pct("feedback", "Feedback", 0.45f, 0.95f), mix(0.4f),
                  pct("width", "Stereo Width", 0.5f), lg("tone", "Tone", 800, 18000, 7000, "Hz")},
                 true, true, makeEcho});
    v.push_back({"stereo_echo", "Stereo Echo", D, "Tempos independentes para esquerda/direita com realimentação cruzada.",
                 {lin("time_l", "Time L", 20, 2000, 300, "ms"), lin("time_r", "Time R", 20, 2000, 450, "ms"),
                  pct("feedback", "Feedback", 0.4f, 0.95f), pct("cross", "Cross Feed", 0.3f), mix(0.4f)},
                 true, true, makeStereoEcho});
    v.push_back({"ping_pong", "Ping Pong Delay", D, "As repetições alternam entre esquerda e direita.",
                 {lin("time", "Delay Time", 20, 2000, 330, "ms"), pct("feedback", "Feedback", 0.5f, 0.95f), mix(0.4f),
                  pct("width", "Width", 1.0f), lg("tone", "Tone", 800, 18000, 6000, "Hz")},
                 true, true, makePingPongDelay});
    v.push_back({"tape_delay", "Tape Delay", D, "Wow, flutter e saturação de uma câmara de eco a fita.",
                 {lin("time", "Delay Time", 50, 1500, 420, "ms"), pct("feedback", "Feedback", 0.5f, 0.95f), mix(0.4f),
                  pct("wow", "Wow", 0.35f), pct("flutter", "Flutter", 0.25f), pct("drive", "Saturation", 0.4f),
                  pct("age", "Tape Age", 0.4f)},
                 true, true, makeTapeDelay});
    v.push_back({"analog_delay", "Analog Delay", D, "Repetições escuras estilo BBD com modulação suave.",
                 {lin("time", "Delay Time", 20, 600, 280, "ms"), pct("feedback", "Feedback", 0.55f, 0.95f), mix(0.4f),
                  pct("darkness", "Darkness", 0.5f), pct("modulation", "Modulation", 0.2f)},
                 true, true, makeAnalogDelay});
    v.push_back({"digital_delay", "Digital Delay", D, "Repetições limpas com corte de graves e agudos.",
                 {lin("time", "Delay Time", 1, 2000, 500, "ms"), pct("feedback", "Feedback", 0.4f, 0.95f), mix(0.35f),
                  lg("low_cut", "Low Cut", 20, 2000, 20, "Hz"), lg("high_cut", "High Cut", 1000, 20000, 20000, "Hz")},
                 true, true, makeDigitalDelay});
    v.push_back({"slapback", "Slapback", D, "Eco único e curto, estilo rockabilly.",
                 {lin("time", "Delay Time", 40, 200, 110, "ms"), mix(0.5f), lg("tone", "Tone", 1000, 12000, 5000, "Hz"),
                  pct("feedback", "Feedback", 0.05f, 0.4f)},
                 true, true, makeSlapback});
    v.push_back({"multi_tap", "Multi-Tap Delay", D, "Até seis taps, em ritmo regular ou acelerando.",
                 {lin("time", "Tap Time", 50, 1000, 250, "ms"), in("taps", "Taps", 1, 6, 4), pct("spread", "Spread", 0.5f),
                  pct("feedback", "Feedback", 0.3f, 0.85f), pct("decay", "Tap Decay", 0.6f), mix(0.4f)},
                 true, true, makeMultiTapDelay});
    v.push_back({"reverse_delay", "Reverse Delay", D, "Ecos tocados ao contrário em segmentos janelados.",
                 {lin("time", "Segment", 100, 1500, 500, "ms"), pct("feedback", "Feedback", 0.3f, 0.8f), mix(0.5f)},
                 true, true, makeReverseDelay});
    v.push_back({"dub_delay", "Dub Delay", D, "Realimentação ressonante e saturada que pode auto-oscilar.",
                 {lin("time", "Delay Time", 50, 1500, 400, "ms"), pct("feedback", "Feedback", 0.75f, 1.15f), mix(0.45f),
                  lg("filter", "Filter", 200, 5000, 1200, "Hz"), lin("resonance", "Resonance", 0.5f, 5.0f, 1.2f),
                  pct("drive", "Drive", 0.4f)},
                 true, true, makeDubDelay});
    // ---------------------------------------------------------------- B. Reverb
    v.push_back({"room_reverb", "Room Reverb", R, "Sala pequena e natural.",
                 {pct("size", "Room Size", 0.4f), lin("decay", "Decay", 0.1f, 3.0f, 0.8f, "s"), pct("damping", "Damping", 0.5f),
                  lin("predelay", "Pre-delay", 0, 100, 8, "ms"), mix(0.3f)},
                 true, true, makeRoomReverb});
    v.push_back({"hall_reverb", "Hall Reverb", R, "Sala de concerto com cauda suave e modulada.",
                 {pct("size", "Room Size", 0.6f), lin("decay", "Decay", 0.5f, 8.0f, 2.8f, "s"), pct("damping", "Damping", 0.4f),
                  lin("predelay", "Pre-delay", 0, 150, 25, "ms"), mix(0.3f)},
                 true, true, makeHallReverb});
    v.push_back({"cathedral_reverb", "Cathedral Reverb", R, "Espaço de pedra enorme com decaimento muito longo.",
                 {pct("size", "Room Size", 0.8f), lin("decay", "Decay", 2.0f, 20.0f, 7.0f, "s"), pct("damping", "Damping", 0.35f),
                  lin("predelay", "Pre-delay", 0, 200, 45, "ms"), mix(0.35f)},
                 true, true, makeCathedralReverb});
    v.push_back({"plate_reverb", "Plate Reverb", R, "Plate de estúdio, denso e brilhante.",
                 {pct("size", "Plate Size", 0.5f), lin("decay", "Decay", 0.3f, 8.0f, 2.2f, "s"), pct("damping", "Damping", 0.25f),
                  lin("predelay", "Pre-delay", 0, 100, 5, "ms"), mix(0.3f)},
                 true, true, makePlateReverb});
    v.push_back({"spring_reverb", "Spring Reverb", R, "Tanque de molas dispersivo com o clássico 'boing'.",
                 {lin("decay", "Decay", 0.3f, 5.0f, 1.6f, "s"), pct("tension", "Tension", 0.5f), pct("drip", "Drip", 0.5f),
                  lg("tone", "Tone", 500, 8000, 3500, "Hz"), mix(0.35f)},
                 true, true, makeSpringReverb});
    v.push_back({"shimmer_reverb", "Shimmer Reverb", R, "Realimentação com pitch shift cria um halo etéreo.",
                 {lin("decay", "Decay", 1.0f, 20.0f, 6.0f, "s"), pct("shimmer", "Shimmer", 0.5f),
                  ch("interval", "Interval", "+12|+7|+19|+24|-12", 0, 5), pct("damping", "Damping", 0.3f), mix(0.4f)},
                 true, true, makeShimmerReverb});
    v.push_back({"gated_reverb", "Gated Reverb", R, "Reverb grande cortado por gate (bateria anos 80).",
                 {pct("size", "Room Size", 0.6f), lin("decay", "Decay", 0.5f, 5.0f, 2.5f, "s"), lin("hold", "Gate Time", 50, 1000, 300, "ms"),
                  lin("threshold", "Threshold", -60, 0, -30, "dB"), mix(0.4f)},
                 true, true, makeGatedReverb});
    v.push_back({"reverse_reverb", "Reverse Reverb", R, "Cauda do reverb tocada ao contrário: crescendo invertido.",
                 {lin("length", "Length", 200, 2000, 800, "ms"), lin("decay", "Decay", 0.5f, 6.0f, 2.5f, "s"), pct("size", "Room Size", 0.6f),
                  mix(0.5f)},
                 true, true, makeReverseReverb});
    v.push_back({"ambient_reverb", "Ambient Reverb", R, "Ambiência difusa e fortemente modulada.",
                 {pct("size", "Room Size", 0.8f), lin("decay", "Decay", 2.0f, 30.0f, 10.0f, "s"), pct("damping", "Damping", 0.55f),
                  pct("modulation", "Modulation", 0.6f), mix(0.45f)},
                 true, true, makeAmbientReverb});
    v.push_back({"large_space", "Large Space Reverb", R, "Espaço virtual gigante, até um minuto de decaimento.",
                 {pct("size", "Space Size", 1.0f), lin("decay", "Decay", 5.0f, 60.0f, 20.0f, "s"), pct("damping", "Damping", 0.4f),
                  lin("predelay", "Pre-delay", 0, 300, 80, "ms"), mix(0.4f)},
                 true, true, makeLargeSpaceReverb});
    // ---------------------------------------------------------------- C. Modulation
    v.push_back({"flanger", "Flanger", M, "Delay curto varrido com realimentação: som de jato.",
                 {lg("rate", "Rate", 0.02f, 5.0f, 0.25f, "Hz"), pct("depth", "Depth", 0.7f), lin("feedback", "Feedback", -0.95f, 0.95f, 0.6f),
                  lin("delay", "Manual", 0.3f, 10.0f, 2.0f, "ms"), mix(0.5f)},
                 false, false, makeFlanger});
    v.push_back({"phaser", "Phaser", M, "Notches de all-pass varridos.",
                 {lg("rate", "Rate", 0.02f, 8.0f, 0.4f, "Hz"), in("stages", "Stages", 2, 12, 6), pct("depth", "Depth", 0.8f),
                  pct("feedback", "Feedback", 0.5f, 0.9f), lg("center", "Center", 200, 4000, 900, "Hz"), mix(0.5f)},
                 false, false, makePhaser});
    v.push_back({"chorus", "Chorus", M, "Até três vozes levemente desafinadas.",
                 {lg("rate", "Rate", 0.05f, 5.0f, 0.8f, "Hz"), pct("depth", "Depth", 0.5f), lin("delay", "Delay", 5, 30, 12, "ms"),
                  in("voices", "Voices", 1, 3, 2), mix(0.5f)},
                 false, false, makeChorus});
    v.push_back({"stereo_chorus", "Stereo Chorus", M, "Chorus em quadratura com imagem estéreo larga.",
                 {lg("rate", "Rate", 0.05f, 5.0f, 0.6f, "Hz"), pct("depth", "Depth", 0.6f), lin("delay", "Delay", 5, 30, 15, "ms"),
                  pct("width", "Width", 1.0f), mix(0.5f)},
                 false, false, makeStereoChorus});
    v.push_back({"tremolo", "Tremolo", M, "Modulação rítmica de volume.",
                 {lg("rate", "Rate", 0.1f, 20.0f, 5.0f, "Hz"), pct("depth", "Depth", 0.7f), ch("shape", "Shape", "Sine|Triangle|Square", 0, 3),
                  pct("stereo", "Stereo Phase", 0.0f)},
                 false, false, makeTremolo});
    v.push_back({"vibrato", "Vibrato", M, "Modulação periódica de afinação.",
                 {lg("rate", "Rate", 0.1f, 14.0f, 5.0f, "Hz"), pct("depth", "Depth", 0.4f), mix(1.0f)},
                 false, false, makeVibrato});
    v.push_back({"rotary", "Rotary Speaker", M, "Corneta e tambor rotativos com Doppler e inércia.",
                 {pct("speed", "Speed", 0.0f), pct("balance", "Horn/Drum", 0.5f), pct("drive", "Drive", 0.2f), pct("width", "Mic Width", 0.8f),
                  mix(1.0f)},
                 false, false, makeRotarySpeaker});
    v.push_back({"auto_pan", "Auto Pan", M, "Move o som entre esquerda e direita.",
                 {lg("rate", "Rate", 0.05f, 10.0f, 0.5f, "Hz"), pct("depth", "Depth", 0.8f), ch("shape", "Shape", "Sine|Triangle|Square", 0, 3)},
                 false, false, makeAutoPan});
    v.push_back({"ring_mod", "Ring Modulator", M, "Multiplica o sinal por uma portadora: metálico, tipo sino.",
                 {lg("freq", "Frequency", 20, 3000, 440, "Hz"), lg("lfo_rate", "LFO Rate", 0.05f, 10.0f, 0.5f, "Hz"), pct("lfo_depth", "LFO Depth", 0.0f),
                  ch("shape", "Carrier", "Sine|Square", 0, 2), mix(0.5f)},
                 false, false, makeRingModulator});
    v.push_back({"freq_mod", "Frequency Modulation", M, "Modulação de afinação em taxa de áudio da própria música.",
                 {lg("mod_freq", "Mod Freq", 0.5f, 1000.0f, 80.0f, "Hz"), pct("depth", "Depth", 0.3f), pct("spread", "Stereo Spread", 0.3f),
                  mix(1.0f)},
                 false, false, makeFrequencyModulation});
    // ---------------------------------------------------------------- D. Filters
    v.push_back({"low_pass", "Low Pass", F, "Remove agudos acima do corte.",
                 {lg("cutoff", "Cutoff", 20, 20000, 1200, "Hz"), lin("resonance", "Resonance", 0.5f, 12.0f, 0.9f),
                  ch("slope", "Slope", "12 dB|24 dB", 1, 2)},
                 false, false, makeLowPass});
    v.push_back({"high_pass", "High Pass", F, "Remove graves abaixo do corte.",
                 {lg("cutoff", "Cutoff", 20, 20000, 400, "Hz"), lin("resonance", "Resonance", 0.5f, 12.0f, 0.9f),
                  ch("slope", "Slope", "12 dB|24 dB", 1, 2)},
                 false, false, makeHighPass});
    v.push_back({"band_pass", "Band Pass", F, "Mantém apenas uma faixa em torno da frequência central.",
                 {lg("freq", "Frequency", 40, 16000, 1000, "Hz"), lin("q", "Resonance", 0.5f, 20.0f, 2.0f), lin("gain", "Makeup", 0, 18, 6, "dB")},
                 false, false, makeBandPass});
    v.push_back({"notch", "Notch Filter", F, "Corta uma faixa estreita.",
                 {lg("freq", "Frequency", 40, 16000, 1000, "Hz"), lin("q", "Resonance", 0.3f, 20.0f, 1.5f), pct("depth", "Depth", 1.0f)},
                 false, false, makeNotchFilter});
    v.push_back({"comb", "Comb Filter", F, "Pente afinado com realimentação: ressonâncias metálicas.",
                 {lg("freq", "Frequency", 20, 2000, 220, "Hz"), lin("feedback", "Feedback", -0.98f, 0.98f, 0.7f), pct("damping", "Damping", 0.3f),
                  mix(0.5f)},
                 false, false, makeCombFilter});
    v.push_back({"wah", "Wah-Wah", F, "Varredura ressonante: pedal manual, LFO ou envelope.",
                 {ch("mode", "Mode", "Pedal|LFO|Envelope", 1, 3), pct("pedal", "Pedal", 0.5f), lg("rate", "Rate", 0.1f, 8.0f, 1.5f, "Hz"),
                  pct("sensitivity", "Sensitivity", 0.6f), lin("resonance", "Resonance", 1.0f, 12.0f, 5.0f), mix(1.0f)},
                 false, false, makeWahWah});
    v.push_back({"auto_filter", "Auto Filter", F, "Filtro varrido por LFO.",
                 {lg("rate", "Rate", 0.05f, 10.0f, 1.0f, "Hz"), pct("depth", "Depth", 0.7f), lg("cutoff", "Cutoff", 100, 10000, 800, "Hz"),
                  lin("resonance", "Resonance", 0.5f, 10.0f, 3.0f), ch("type", "Type", "LP|BP|HP", 0, 3),
                  ch("shape", "Shape", "Sine|Triangle|Square|Random", 0, 4)},
                 false, false, makeAutoFilter});
    v.push_back({"resonant_filter", "Resonant Filter", F, "Passa-baixas ladder de 4 polos com ressonância saturada.",
                 {lg("cutoff", "Cutoff", 40, 16000, 1500, "Hz"), pct("resonance", "Resonance", 0.75f), pct("drive", "Drive", 0.3f), mix(1.0f)},
                 false, false, makeResonantFilter});
    v.push_back({"dj_filter", "DJ Filter", F, "Um controle: esquerda passa-baixas, direita passa-altas.",
                 {lin("filter", "Filter", -1.0f, 1.0f, -0.4f), lin("resonance", "Resonance", 0.5f, 8.0f, 1.2f)},
                 false, false, makeDjFilter});
    v.push_back({"formant", "Formant Filter", F, "Ressonâncias de vogais A-E-I-O-U (filtro 'falante').",
                 {lin("vowel", "Vowel", 0, 4, 0), lin("shift", "Formant Shift", -12, 12, 0, "st"), lin("resonance", "Resonance", 0.5f, 2.0f, 1.0f),
                  mix(1.0f)},
                 false, false, makeFormantFilter});
    // ---------------------------------------------------------------- E. Distortion & texture
    v.push_back({"distortion", "Distortion", X, "Clipping duro (anti-aliasing) com controle de tom.",
                 {lin("drive", "Drive", 0, 40, 20, "dB"), lg("tone", "Tone", 500, 12000, 4000, "Hz"), lin("level", "Level", -30, 6, -12, "dB"),
                  mix(1.0f)},
                 false, false, makeDistortion});
    v.push_back({"overdrive", "Overdrive", X, "Clipping suave assimétrico com reforço de médios.",
                 {lin("drive", "Drive", 0, 30, 12, "dB"), lg("tone", "Tone", 500, 12000, 3000, "Hz"), lin("level", "Level", -30, 6, -8, "dB"),
                  mix(1.0f)},
                 false, false, makeOverdrive});
    v.push_back({"fuzz", "Fuzz", X, "Fuzz extremo com gate e oitava opcional.",
                 {pct("fuzz", "Fuzz", 0.7f), lg("tone", "Tone", 400, 10000, 2500, "Hz"), lin("level", "Level", -36, 0, -16, "dB"),
                  pct("octave", "Octave", 0.0f), pct("gate", "Gate", 0.1f)},
                 false, false, makeFuzz});
    v.push_back({"bitcrusher", "Bitcrusher", X, "Quantização de amplitude.",
                 {in("bits", "Bits", 1, 16, 6), lin("drive", "Drive", 0, 24, 0, "dB"), mix(1.0f)},
                 false, false, makeBitcrusher});
    v.push_back({"lofi", "Lo-Fi", X, "Banda estreita, baixa taxa, poucos bits, chiado e oscilação.",
                 {lg("bandwidth", "Bandwidth", 1000, 12000, 4000, "Hz"), in("bits", "Bits", 4, 16, 10), lg("rate", "Sample Rate", 2000, 48000, 12000, "Hz"),
                  pct("noise", "Noise", 0.15f), pct("wobble", "Wobble", 0.3f), mix(1.0f)},
                 false, false, makeLoFi});
    v.push_back({"saturation", "Saturation", X, "Saturação quente, estilo válvula.",
                 {lin("drive", "Drive", 0, 24, 9, "dB"), pct("character", "Character", 0.4f), lin("output", "Output", -18, 6, 0, "dB"), mix(1.0f)},
                 false, false, makeSaturation});
    v.push_back({"vinyl", "Vinyl Effect", X, "Estalos, ruído de superfície, wow e desgaste.",
                 {pct("crackle", "Crackle", 0.4f), pct("noise", "Noise", 0.2f), pct("wow", "Wow", 0.2f), pct("age", "Age", 0.5f), mix(1.0f)},
                 false, false, makeVinyl});
    v.push_back({"tape_saturation", "Tape Saturation", X, "Head bump, compressão de fita, perda de agudos e chiado.",
                 {lin("drive", "Drive", 0, 24, 8, "dB"), pct("warmth", "Warmth", 0.5f), pct("wow_flutter", "Wow/Flutter", 0.2f),
                  pct("hiss", "Hiss", 0.05f), lg("tone", "Tone", 2000, 20000, 12000, "Hz")},
                 false, false, makeTapeSaturation});
    v.push_back({"wave_shaper", "Wave Shaper", X, "Distorção por curva: fold, seno, cúbica, dura.",
                 {lin("drive", "Drive", 0, 30, 10, "dB"), ch("shape", "Shape", "Fold|Sine|Cubic|Hard", 0, 4), lin("bias", "Symmetry", -1, 1, 0),
                  lin("output", "Output", -24, 0, -6, "dB"), mix(1.0f)},
                 false, false, makeWaveShaper});
    v.push_back({"downsampler", "Downsampler", X, "Decimação sample-and-hold (aliasing como textura).",
                 {lg("rate", "Target Rate", 200, 48000, 6000, "Hz"), pct("smooth", "Smoothing", 0.0f), mix(1.0f)},
                 false, false, makeDownsampler});
    // ---------------------------------------------------------------- F. Pitch & special
    v.push_back({"pitch_shifter", "Pitch Shifter", P, "Transpõe sem mudar o andamento (shifter por delay).",
                 {in("semitones", "Semitones", -12, 12, 5, "st"), lin("cents", "Fine", -100, 100, 0, "ct"), lin("window", "Window", 20, 120, 50, "ms"),
                  mix(1.0f)},
                 false, false, makePitchShifterFx});
    v.push_back({"octaver", "Octaver", P, "Adiciona uma/duas oitavas abaixo e uma acima.",
                 {pct("down1", "-1 Octave", 0.7f), pct("down2", "-2 Octaves", 0.0f), pct("up", "+1 Octave", 0.3f), pct("dry", "Dry", 0.8f),
                  lg("tone", "Tone", 500, 12000, 4000, "Hz")},
                 false, true, makeOctaver});
    v.push_back({"harmonizer", "Harmonizer", P, "Duas vozes de harmonia transpostas.",
                 {in("voice1", "Voice 1", -12, 12, 4, "st"), in("voice2", "Voice 2", -12, 12, 7, "st"), pct("level1", "Level 1", 0.6f),
                  pct("level2", "Level 2", 0.5f), pct("spread", "Spread", 0.6f), mix(0.6f)},
                 false, true, makeHarmonizer});
    v.push_back({"freq_shifter", "Frequency Shifter", P, "Desloca todas as frequências por um valor fixo (inarmônico).",
                 {lin("shift", "Shift", -1000, 1000, 150, "Hz"), pct("feedback", "Feedback", 0.0f, 0.9f), pct("stereo", "Stereo", 0.0f), mix(1.0f)},
                 false, false, makeFrequencyShifter});
    v.push_back({"robot", "Robot Voice", P, "Robotização por STFT: impõe uma afinação constante.",
                 {lg("pitch", "Robot Pitch", 50, 400, 120, "Hz"), pct("tone", "Tone", 0.5f), mix(1.0f)},
                 false, false, makeRobotVoice});
    v.push_back({"glitch", "Glitch", P, "Repetições, reversões, meia velocidade e cortes aleatórios.",
                 {pct("density", "Density", 0.5f), lg("slice", "Slice", 20, 500, 120, "ms"), pct("chaos", "Chaos", 0.5f), mix(1.0f)},
                 false, false, makeGlitch});
    v.push_back({"stutter", "Stutter", P, "Captura o último trecho e o repete (beat repeat).",
                 {lg("length", "Slice", 30, 500, 125, "ms"), lin("gate", "Gate", 0.1f, 1.0f, 0.8f, "%"), pct("decay", "Decay", 0.0f), mix(1.0f)},
                 false, false, makeStutter});
    v.push_back({"freeze", "Freeze", P, "Sustenta granularmente o instante em que você aperta.",
                 {lg("grain", "Grain", 40, 500, 180, "ms"), pct("smear", "Smear", 0.6f), lg("tone", "Tone", 500, 16000, 9000, "Hz"), mix(1.0f)},
                 false, false, makeFreeze});
    v.push_back({"tape_stop", "Tape Stop", P, "Freia a música até parar; acelera de volta ao soltar.",
                 {lin("stop", "Stop Time", 0.1f, 4.0f, 1.0f, "s"), pct("curve", "Curve", 0.5f), lin("start", "Spin-up", 0.05f, 2.0f, 0.3f, "s"),
                  mix(1.0f)},
                 false, false, makeTapeStop});
    v.push_back({"scratch", "Scratch Simulation", P, "Scratch de vinil, vai-e-volta sobre a música.",
                 {lg("rate", "Rate", 0.5f, 8.0f, 2.5f, "Hz"), lin("depth", "Depth", 20, 400, 150, "ms"),
                  ch("pattern", "Pattern", "Baby|Forward|Chirp|Transformer", 0, 4), mix(1.0f)},
                 false, false, makeScratch});
    return v;
}
}  // namespace

const std::vector<EffectInfo>& effectRegistry() {
    static const std::vector<EffectInfo> registry = build();
    return registry;
}

int findEffect(const char* id) {
    const auto& r = effectRegistry();
    for (size_t i = 0; i < r.size(); ++i)
        if (std::strcmp(r[i].id, id) == 0) return (int)i;
    return -1;
}

const char* categoryName(Category c) {
    switch (c) {
        case Category::Delay: return "delay";
        case Category::Reverb: return "reverb";
        case Category::Modulation: return "modulation";
        case Category::Filter: return "filter";
        case Category::Distortion: return "distortion";
        case Category::Pitch: return "pitch";
    }
    return "unknown";
}

}  // namespace fx
