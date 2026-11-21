#include "DrumSynth.h"

#include <cstring>

namespace fx {

namespace {

// sin(2*pi*ph) for ph in [0, 1): parabolic approximation with one refinement step (~0.1 %).
inline float sin2pi(float ph) {
    const float x = ph < 0.5f ? ph : ph - 1.0f;
    const float y = 8.0f * x - 16.0f * x * std::fabs(x);
    return 0.225f * (y * std::fabs(y) - y) + y;
}
inline float tri(float ph) { return 1.0f - 4.0f * std::fabs(ph - 0.5f); }
inline float wrap(float ph) { return ph - std::floor(ph); }
inline float decayCoef(float seconds, float sr) { return std::exp(-1.0f / (std::max(seconds, 1e-4f) * sr)); }

const float kGroupLevel[(int)DrumGroup::Count] = {0.9f, 0.8f, 0.55f, 0.5f, 0.8f, 0.65f, 0.8f};
const float kMetalRatios[6] = {205.3f, 304.4f, 369.6f, 522.7f, 540.0f, 800.0f};

std::vector<DrumRecipe> build() {
    std::vector<DrumRecipe> v;
    v.reserve(48);
    auto add = [&v](const char* id, const char* name, DrumGroup g, const char* desc) -> DrumRecipe& {
        v.emplace_back();
        DrumRecipe& r = v.back();
        r.id = id;
        r.name = name;
        r.group = g;
        r.description = desc;
        return r;
    };
    using G = DrumGroup;
    // ---- Kicks ------------------------------------------------------------------------------
    { auto& r = add("kick_deep", "Kick Deep", G::Kick, "Bumbo grave e longo, ataque suave");
      r.bodyHz = 160; r.bodyEndHz = 50; r.pitchDecay = 0.045f; r.bodyDecay = 0.55f; r.bodyLevel = 1;
      r.clickLevel = 0.25f; r.clickMs = 1.5f; r.clickHz = 3000;
      r.noiseLevel = 0.06f; r.noiseDecay = 0.03f; r.noiseFilter = 0; r.noiseHz = 900; }
    { auto& r = add("kick_punch", "Kick Punch", G::Kick, "Bumbo curto e seco com estalo médio");
      r.bodyHz = 240; r.bodyEndHz = 62; r.pitchDecay = 0.022f; r.bodyDecay = 0.26f; r.bodyLevel = 1;
      r.body2Ratio = 2.1f; r.body2Decay = 0.04f; r.body2Level = 0.25f;
      r.clickLevel = 0.5f; r.clickMs = 2; r.clickHz = 5000; r.drive = 0.25f; }
    { auto& r = add("kick_hard", "Kick Hard", G::Kick, "Bumbo saturado e agressivo");
      r.bodyHz = 320; r.bodyEndHz = 68; r.pitchDecay = 0.03f; r.bodyDecay = 0.32f; r.bodyLevel = 1;
      r.clickLevel = 0.6f; r.clickMs = 3; r.clickHz = 2500;
      r.noiseLevel = 0.25f; r.noiseDecay = 0.02f; r.noiseFilter = 1; r.noiseHz = 1800; r.noiseQ = 1;
      r.drive = 0.75f; }
    { auto& r = add("kick_electronic", "Kick Electronic", G::Kick, "Bumbo eletrônico de onda triangular");
      r.bodyWave = 1; r.bodyHz = 280; r.bodyEndHz = 52; r.pitchDecay = 0.035f; r.bodyDecay = 0.42f; r.bodyLevel = 1;
      r.noiseLevel = 0.18f; r.noiseDecay = 0.012f; r.noiseFilter = 2; r.noiseHz = 6000;
      r.clickLevel = 0.35f; r.clickMs = 1; r.clickHz = 7000; r.drive = 0.15f; }
    { auto& r = add("kick_sub", "Kick Sub Bass", G::Kick, "Sub grave longo estilo 808");
      r.bodyHz = 95; r.bodyEndHz = 42; r.pitchDecay = 0.12f; r.bodyDecay = 1.5f; r.bodyLevel = 1;
      r.clickLevel = 0.1f; r.clickMs = 1; r.clickHz = 2000; r.drive = 0.12f; }
    { auto& r = add("kick_acoustic", "Kick Acoustic", G::Kick, "Bumbo acústico com batedor e casco");
      r.bodyHz = 120; r.bodyEndHz = 58; r.pitchDecay = 0.018f; r.bodyDecay = 0.28f; r.bodyLevel = 1;
      r.body2Ratio = 1.58f; r.body2Decay = 0.12f; r.body2Level = 0.3f;
      r.clickLevel = 0.45f; r.clickMs = 2.5f; r.clickHz = 3500;
      r.noiseLevel = 0.15f; r.noiseDecay = 0.12f; r.noiseFilter = 0; r.noiseHz = 700; }
    // ---- Snares -----------------------------------------------------------------------------
    { auto& r = add("snare_acoustic", "Snare Acoustic", G::Snare, "Caixa acústica com esteira");
      r.bodyHz = 190; r.bodyEndHz = 175; r.pitchDecay = 0.02f; r.bodyDecay = 0.11f; r.bodyLevel = 0.55f;
      r.body2Ratio = 1.72f; r.body2Decay = 0.07f; r.body2Level = 0.3f;
      r.noiseLevel = 0.85f; r.noiseDecay = 0.2f; r.noiseFilter = 1; r.noiseHz = 4500; r.noiseQ = 0.6f;
      r.clickLevel = 0.3f; r.clickMs = 1.2f; r.clickHz = 5000; }
    { auto& r = add("snare_electronic", "Snare Electronic", G::Snare, "Caixa eletrônica brilhante");
      r.bodyWave = 1; r.bodyHz = 240; r.bodyEndHz = 180; r.pitchDecay = 0.012f; r.bodyDecay = 0.08f; r.bodyLevel = 0.5f;
      r.noiseLevel = 0.8f; r.noiseDecay = 0.16f; r.noiseFilter = 2; r.noiseHz = 2200; }
    { auto& r = add("snare_deep", "Snare Deep", G::Snare, "Caixa grave e encorpada");
      r.bodyHz = 150; r.bodyEndHz = 120; r.pitchDecay = 0.03f; r.bodyDecay = 0.2f; r.bodyLevel = 0.7f;
      r.body2Ratio = 1.5f; r.body2Decay = 0.12f; r.body2Level = 0.3f;
      r.noiseLevel = 0.7f; r.noiseDecay = 0.32f; r.noiseFilter = 0; r.noiseHz = 3500; }
    { auto& r = add("snare_clap", "Clap Snare", G::Snare, "Caixa misturada com palmas");
      r.bodyHz = 210; r.bodyEndHz = 190; r.pitchDecay = 0.02f; r.bodyDecay = 0.07f; r.bodyLevel = 0.35f;
      r.noiseLevel = 0.9f; r.noiseDecay = 0.18f; r.noiseFilter = 1; r.noiseHz = 1600; r.noiseQ = 1.2f;
      r.bursts = 3; r.burstMs = 9; }
    { auto& r = add("snare_tight", "Snare Tight", G::Snare, "Caixa curta e afinada alta");
      r.bodyHz = 320; r.bodyEndHz = 280; r.pitchDecay = 0.01f; r.bodyDecay = 0.05f; r.bodyLevel = 0.5f;
      r.noiseLevel = 0.7f; r.noiseDecay = 0.07f; r.noiseFilter = 2; r.noiseHz = 6000;
      r.clickLevel = 0.4f; r.clickMs = 0.8f; r.clickHz = 8000; }
    { auto& r = add("snare_distorted", "Snare Distorted", G::Snare, "Caixa distorcida e com bits reduzidos");
      r.bodyHz = 200; r.bodyEndHz = 170; r.pitchDecay = 0.02f; r.bodyDecay = 0.12f; r.bodyLevel = 0.6f;
      r.noiseLevel = 0.8f; r.noiseDecay = 0.2f; r.noiseFilter = 1; r.noiseHz = 3000; r.noiseQ = 0.5f;
      r.drive = 0.9f; r.crush = 0.35f; }
    // ---- Hi-hats (choke group 1) ------------------------------------------------------------
    { auto& r = add("hat_closed", "Hi-Hat Closed", G::HiHat, "Chimbal fechado metálico");
      r.choke = 1; r.metalLevel = 0.9f; r.metalDecay = 0.045f; r.metalBpHz = 10000; r.metalHpHz = 7000;
      r.noiseLevel = 0.25f; r.noiseDecay = 0.03f; r.noiseFilter = 2; r.noiseHz = 8000; }
    { auto& r = add("hat_open", "Hi-Hat Open", G::HiHat, "Chimbal aberto (cortado pelo fechado)");
      r.choke = 1; r.metalLevel = 0.9f; r.metalDecay = 0.42f; r.metalBpHz = 10000; r.metalHpHz = 6500;
      r.noiseLevel = 0.3f; r.noiseDecay = 0.35f; r.noiseFilter = 2; r.noiseHz = 7000; }
    { auto& r = add("hat_pedal", "Hi-Hat Pedal", G::HiHat, "Chimbal de pedal, mais grave e abafado");
      r.choke = 1; r.metalLevel = 0.7f; r.metalDecay = 0.03f; r.metalScale = 0.9f; r.metalBpHz = 7000; r.metalHpHz = 4500;
      r.noiseLevel = 0.3f; r.noiseDecay = 0.02f; r.noiseFilter = 1; r.noiseHz = 3000;
      r.clickLevel = 0.2f; r.clickMs = 1; r.clickHz = 2000; }
    { auto& r = add("hat_tight", "Hi-Hat Tight", G::HiHat, "Chimbal muito curto e agudo");
      r.choke = 1; r.metalLevel = 0.9f; r.metalDecay = 0.022f; r.metalScale = 1.25f; r.metalBpHz = 12000; r.metalHpHz = 9000;
      r.noiseLevel = 0.2f; r.noiseDecay = 0.015f; r.noiseFilter = 2; r.noiseHz = 10000; }
    { auto& r = add("hat_electronic", "Hi-Hat Electronic", G::HiHat, "Chimbal digital de ruído");
      r.choke = 1; r.noiseLevel = 0.8f; r.noiseDecay = 0.06f; r.noiseFilter = 2; r.noiseHz = 8000;
      r.metalLevel = 0.25f; r.metalDecay = 0.05f; r.metalScale = 1.4f; r.crush = 0.25f; }
    // ---- Cymbals ----------------------------------------------------------------------------
    { auto& r = add("crash", "Crash", G::Cymbal, "Prato de ataque longo");
      r.metalLevel = 0.6f; r.metalDecay = 1.4f; r.metalScale = 0.95f; r.metalBpHz = 8000; r.metalHpHz = 4000;
      r.noiseLevel = 0.6f; r.noiseDecay = 1.6f; r.noiseFilter = 1; r.noiseHz = 6500; r.noiseQ = 0.5f;
      r.clickLevel = 0.2f; r.clickMs = 2; r.clickHz = 3000; }
    { auto& r = add("ride", "Ride", G::Cymbal, "Prato de condução com cúpula (sino)");
      r.metalLevel = 0.35f; r.metalDecay = 2.0f; r.metalScale = 1.1f; r.metalBpHz = 9000; r.metalHpHz = 5000;
      r.modalHz = 620; r.modalDecay = 1.8f; r.modalLevel = 0.35f;
      r.modalRatio[1] = 2.35f; r.modalRatio[2] = 3.9f; r.modalRatio[3] = 5.6f;
      r.modalAmp[1] = 0.6f; r.modalAmp[2] = 0.4f; r.modalAmp[3] = 0.25f;
      r.noiseLevel = 0.12f; r.noiseDecay = 0.5f; r.noiseFilter = 2; r.noiseHz = 9000;
      r.clickLevel = 0.25f; r.clickMs = 1; r.clickHz = 6000; }
    { auto& r = add("splash", "Splash", G::Cymbal, "Prato pequeno, curto e brilhante");
      r.metalLevel = 0.6f; r.metalDecay = 0.55f; r.metalScale = 1.3f; r.metalBpHz = 11000; r.metalHpHz = 6500;
      r.noiseLevel = 0.55f; r.noiseDecay = 0.6f; r.noiseFilter = 2; r.noiseHz = 7000; }
    { auto& r = add("china", "China", G::Cymbal, "Prato china áspero e 'sujo'");
      r.metalLevel = 0.8f; r.metalDecay = 1.1f; r.metalScale = 0.68f; r.metalBpHz = 4500; r.metalHpHz = 2500;
      r.noiseLevel = 0.5f; r.noiseDecay = 1.0f; r.noiseFilter = 1; r.noiseHz = 3500; r.noiseQ = 0.9f;
      r.drive = 0.6f; }
    { auto& r = add("reverse_cymbal", "Reverse Cymbal", G::Cymbal, "Prato invertido que cresce e corta");
      r.special = 1; r.length = 1.4f;
      r.metalLevel = 0.5f; r.metalDecay = 0.55f; r.metalScale = 0.95f; r.metalBpHz = 8000; r.metalHpHz = 4000;
      r.noiseLevel = 0.6f; r.noiseDecay = 0.5f; r.noiseFilter = 1; r.noiseHz = 6500; r.noiseQ = 0.5f; }
    // ---- Toms -------------------------------------------------------------------------------
    { auto& r = add("tom_low", "Tom Low", G::Tom, "Surdo / tom grave");
      r.bodyHz = 105; r.bodyEndHz = 82; r.pitchDecay = 0.08f; r.bodyDecay = 0.5f; r.bodyLevel = 0.9f;
      r.body2Ratio = 1.5f; r.body2Decay = 0.2f; r.body2Level = 0.25f;
      r.noiseLevel = 0.12f; r.noiseDecay = 0.05f; r.noiseFilter = 0; r.noiseHz = 1500;
      r.clickLevel = 0.2f; r.clickMs = 1.5f; r.clickHz = 2500; }
    { auto& r = add("tom_mid", "Tom Mid", G::Tom, "Tom médio");
      r.bodyHz = 150; r.bodyEndHz = 120; r.pitchDecay = 0.07f; r.bodyDecay = 0.4f; r.bodyLevel = 0.9f;
      r.body2Ratio = 1.5f; r.body2Decay = 0.18f; r.body2Level = 0.25f;
      r.noiseLevel = 0.12f; r.noiseDecay = 0.045f; r.noiseFilter = 0; r.noiseHz = 2000;
      r.clickLevel = 0.2f; r.clickMs = 1.5f; r.clickHz = 3000; }
    { auto& r = add("tom_high", "Tom High", G::Tom, "Tom agudo");
      r.bodyHz = 215; r.bodyEndHz = 175; r.pitchDecay = 0.06f; r.bodyDecay = 0.32f; r.bodyLevel = 0.9f;
      r.body2Ratio = 1.5f; r.body2Decay = 0.15f; r.body2Level = 0.25f;
      r.noiseLevel = 0.12f; r.noiseDecay = 0.04f; r.noiseFilter = 0; r.noiseHz = 2500;
      r.clickLevel = 0.2f; r.clickMs = 1.2f; r.clickHz = 3500; }
    { auto& r = add("tom_electronic", "Tom Electronic", G::Tom, "Tom eletrônico com varredura de altura");
      r.bodyWave = 1; r.bodyHz = 300; r.bodyEndHz = 110; r.pitchDecay = 0.22f; r.bodyDecay = 0.45f; r.bodyLevel = 0.9f;
      r.noiseLevel = 0.08f; r.noiseDecay = 0.04f; r.noiseFilter = 0; r.noiseHz = 4000; r.drive = 0.15f; }
    // ---- Percussion -------------------------------------------------------------------------
    { auto& r = add("clap", "Clap", G::Perc, "Palmas em camadas");
      r.noiseLevel = 1; r.noiseDecay = 0.16f; r.noiseFilter = 1; r.noiseHz = 1200; r.noiseQ = 1.6f;
      r.bursts = 4; r.burstMs = 9; }
    { auto& r = add("snap", "Finger Snap", G::Perc, "Estalo de dedos");
      r.clickLevel = 0.7f; r.clickMs = 0.7f; r.clickHz = 3500;
      r.noiseLevel = 0.6f; r.noiseDecay = 0.035f; r.noiseFilter = 1; r.noiseHz = 2600; r.noiseQ = 2.5f;
      r.modalHz = 1900; r.modalDecay = 0.025f; r.modalLevel = 0.3f; r.modalRatio[1] = 1.6f; r.modalAmp[1] = 0.5f; }
    { auto& r = add("rimshot", "Rimshot", G::Perc, "Aro da caixa");
      r.modalHz = 1750; r.modalDecay = 0.045f; r.modalLevel = 0.8f;
      r.modalRatio[1] = 0.29f; r.modalRatio[2] = 2.7f; r.modalAmp[1] = 0.6f; r.modalAmp[2] = 0.3f;
      r.clickLevel = 0.5f; r.clickMs = 0.8f; r.clickHz = 5000;
      r.noiseLevel = 0.2f; r.noiseDecay = 0.02f; r.noiseFilter = 2; r.noiseHz = 3000; }
    { auto& r = add("cowbell", "Cowbell", G::Perc, "Agogô / sino de vaca");
      r.modalSquare = 1; r.modalHz = 587; r.modalDecay = 0.32f; r.modalLevel = 0.7f;
      r.modalRatio[1] = 1.44f; r.modalAmp[1] = 0.8f; }
    { auto& r = add("shaker", "Shaker", G::Perc, "Chocalho com ataque suave");
      r.noiseLevel = 0.8f; r.noiseDecay = 0.07f; r.noiseAttack = 0.018f; r.noiseFilter = 2; r.noiseHz = 5500; }
    { auto& r = add("tambourine", "Tambourine", G::Perc, "Pandeiro com platinelas");
      r.noiseLevel = 0.5f; r.noiseDecay = 0.2f; r.noiseFilter = 2; r.noiseHz = 7000; r.bursts = 2; r.burstMs = 14;
      r.metalLevel = 0.5f; r.metalDecay = 0.22f; r.metalScale = 2.1f; r.metalBpHz = 12000; r.metalHpHz = 8000; }
    { auto& r = add("conga", "Conga", G::Perc, "Conga com tapa");
      r.bodyHz = 330; r.bodyEndHz = 300; r.pitchDecay = 0.01f; r.bodyDecay = 0.24f; r.bodyLevel = 0.9f;
      r.body2Ratio = 1.62f; r.body2Decay = 0.06f; r.body2Level = 0.2f;
      r.clickLevel = 0.25f; r.clickMs = 1; r.clickHz = 2500; }
    { auto& r = add("bongo", "Bongo", G::Perc, "Bongô agudo e curto");
      r.bodyHz = 470; r.bodyEndHz = 440; r.pitchDecay = 0.008f; r.bodyDecay = 0.11f; r.bodyLevel = 0.9f;
      r.body2Ratio = 1.5f; r.body2Decay = 0.04f; r.body2Level = 0.25f;
      r.clickLevel = 0.3f; r.clickMs = 0.6f; r.clickHz = 4000; }
    { auto& r = add("woodblock", "Woodblock", G::Perc, "Bloco de madeira");
      r.modalHz = 1150; r.modalDecay = 0.055f; r.modalLevel = 0.9f;
      r.modalRatio[1] = 2.63f; r.modalRatio[2] = 4.1f; r.modalAmp[1] = 0.45f; r.modalAmp[2] = 0.2f;
      r.clickLevel = 0.3f; r.clickMs = 0.5f; r.clickHz = 6000; }
    { auto& r = add("triangle", "Triangle", G::Perc, "Triângulo com sustentação longa");
      r.modalHz = 4100; r.modalDecay = 1.6f; r.modalLevel = 0.45f;
      r.modalRatio[1] = 2.76f; r.modalRatio[2] = 5.4f; r.modalRatio[3] = 8.93f;
      r.modalAmp[1] = 0.5f; r.modalAmp[2] = 0.3f; r.modalAmp[3] = 0.15f;
      r.clickLevel = 0.1f; r.clickMs = 0.4f; r.clickHz = 8000; }
    // ---- Special ----------------------------------------------------------------------------
    auto tomBody = [](DrumRecipe& r) {  // fallback sound if a phrase is played as a single hit
        r.bodyHz = 150; r.bodyEndHz = 120; r.pitchDecay = 0.07f; r.bodyDecay = 0.35f; r.bodyLevel = 0.9f;
    };
    { auto& r = add("drum_fill", "Drum Fill", G::Special, "Virada de 1 compasso (caixa e tons) no BPM atual");
      r.phrase = DrumPhrase::Fill; tomBody(r); }
    { auto& r = add("snare_roll", "Snare Roll", G::Special, "Rufo de caixa acelerando com crescendo");
      r.phrase = DrumPhrase::SnareRoll; tomBody(r); }
    { auto& r = add("kick_roll", "Kick Roll", G::Special, "Rufo de bumbo em semicolcheias e fusas");
      r.phrase = DrumPhrase::KickRoll; tomBody(r); }
    { auto& r = add("tom_fill", "Tom Fill", G::Special, "Virada descendente nos tons");
      r.phrase = DrumPhrase::TomFill; tomBody(r); }
    { auto& r = add("reverse_drum", "Reverse Drum", G::Special, "Bumbo + caixa invertidos (efeito sucção)");
      r.special = 1; r.length = 0.9f;
      r.bodyHz = 180; r.bodyEndHz = 55; r.pitchDecay = 0.12f; r.bodyDecay = 0.35f; r.bodyLevel = 0.8f;
      r.noiseLevel = 0.6f; r.noiseDecay = 0.3f; r.noiseFilter = 1; r.noiseHz = 3500; r.noiseQ = 0.6f; }
    { auto& r = add("impact", "Impact", G::Special, "Impacto cinematográfico: sub + ruído + metal");
      r.bodyHz = 110; r.bodyEndHz = 38; r.pitchDecay = 0.15f; r.bodyDecay = 1.4f; r.bodyLevel = 1;
      r.noiseLevel = 0.7f; r.noiseDecay = 1.2f; r.noiseFilter = 0; r.noiseHz = 2500; r.noiseSweep = 3;
      r.metalLevel = 0.25f; r.metalDecay = 0.8f; r.metalScale = 0.7f; r.metalBpHz = 5000; r.metalHpHz = 3000;
      r.clickLevel = 0.5f; r.clickMs = 3; r.clickHz = 1500; r.drive = 0.55f; }
    { auto& r = add("transition", "Transition", G::Special, "Subida de ruído e tom para transições");
      r.special = 2; r.length = 2.0f;
      r.noiseLevel = 0.8f; r.noiseFilter = 1; r.noiseHz = 400; r.noiseQ = 2;
      r.bodyHz = 80; r.bodyEndHz = 640; r.bodyLevel = 0.25f; r.bodyDecay = 10; }
    { auto& r = add("electronic_hit", "Electronic Hit", G::Special, "Golpe eletrônico FM com ruído");
      r.bodyHz = 440; r.bodyEndHz = 330; r.pitchDecay = 0.05f; r.bodyDecay = 0.28f; r.bodyLevel = 0.6f;
      r.fmRatio = 1.41f; r.fmIndex = 4; r.fmDecay = 0.08f;
      r.noiseLevel = 0.3f; r.noiseDecay = 0.08f; r.noiseFilter = 2; r.noiseHz = 3000;
      r.drive = 0.35f; r.crush = 0.15f; }
    { auto& r = add("glitch_perc", "Glitch Percussion", G::Special, "Fragmentos digitais aleatórios");
      r.special = 3; r.length = 0.6f; r.bodyLevel = 0.8f; r.noiseLevel = 0.6f; r.bodyDecay = 10; r.noiseDecay = 10; }
    return v;
}

void normalize(std::vector<DrumRecipe>& v) {
    const float sr = 48000.0f;
    std::vector<float> l(256), r(256);
    DrumVoice voice;
    voice.prepare(sr);
    for (auto& rc : v) {
        if (rc.phrase != DrumPhrase::None) { rc.norm = 1.0f; continue; }
        rc.norm = 1.0f;
        DrumHit h;
        h.seed = 7;
        voice.startWith(rc, h);
        const int maxN = (int)((std::max(0.25f, rc.length + 0.05f)) * sr);
        float peak = 0.0f;
        for (int done = 0; done < maxN && voice.active(); done += 256) {
            std::fill(l.begin(), l.end(), 0.0f);
            std::fill(r.begin(), r.end(), 0.0f);
            voice.render(l.data(), r.data(), 256);
            for (int i = 0; i < 256; ++i) peak = std::max(peak, std::fabs(l[i]));
        }
        rc.norm = peak > 1e-6f ? kGroupLevel[(int)rc.group] * rc.gain / peak : 1.0f;
    }
}

}  // namespace

const char* drumGroupId(int g) {
    static const char* ids[] = {"kick", "snare", "hihat", "cymbal", "tom", "perc", "special"};
    return g >= 0 && g < (int)DrumGroup::Count ? ids[g] : "perc";
}

const char* drumGroupName(int g) {
    static const char* names[] = {"Bumbo", "Caixa", "Chimbal", "Pratos", "Tons", "Percussão", "Especiais"};
    return g >= 0 && g < (int)DrumGroup::Count ? names[g] : "Percussão";
}

const std::vector<DrumRecipe>& drumRegistry() {
    static const std::vector<DrumRecipe> reg = [] {
        auto v = build();
        normalize(v);
        return v;
    }();
    return reg;
}

int findDrum(const char* id) {
    const auto& reg = drumRegistry();
    for (size_t i = 0; i < reg.size(); ++i)
        if (std::strcmp(reg[i].id, id) == 0) return (int)i;
    return -1;
}

// ------------------------------------------------------------------------------------------------
void DrumVoice::prepare(float sampleRate) {
    sr_ = sampleRate;
    active_ = false;
}

void DrumVoice::start(const DrumHit& h) {
    if (h.sample) {
        h_ = h;
        rc_ = nullptr;
        active_ = h.sample->frames > 1;
        delay_ = std::max(0, h.offset);
        t_ = 0;
        fadePending_ = -1;
        fadeLen_ = 0;
        fadeGain_ = 1;
        pos_ = 0;
        rate_ = (double)h.sample->sampleRate / sr_ * h.pitch;
        sampEnv_ = 1;
        const float dur = (float)h.sample->frames / h.sample->sampleRate / std::max(0.01f, h.pitch);
        sampK_ = h.decay >= 0.999f ? 1.0f : decayCoef(std::max(0.01f, h.decay * dur * 0.4f), sr_);
        attack_ = 0;
        attackInc_ = h.attackMs > 0.0f ? 1.0f / (h.attackMs * 0.001f * sr_) : 1.0f / (0.0002f * sr_);
        outGain_ = h.velocity;
        norm_ = 1.0f;
        const float lpHz = (h.tone < 0.0f ? expMap(1.0f + h.tone, 600.0f, 20000.0f) : 20000.0f) * (0.35f + 0.65f * h.brightness);
        toneLp_.setCutoff(sr_, lpHz);
        toneHp_.setCutoff(sr_, 3000.0f);
        toneLpR_.setCutoff(sr_, lpHz);
        toneHpR_.setCutoff(sr_, 3000.0f);
        toneLp_.reset();
        toneHp_.reset();
        toneLpR_.reset();
        toneHpR_.reset();
        envMax_ = outGain_;
        return;
    }
    const auto& reg = drumRegistry();
    const int idx = h.recipe >= 0 && h.recipe < (int)reg.size() ? h.recipe : 0;
    startWith(reg[(size_t)idx], h);
}

void DrumVoice::startWith(const DrumRecipe& r, const DrumHit& h) {
    h_ = h;
    h_.sample = nullptr;
    rc_ = &r;
    active_ = true;
    delay_ = std::max(0, h.offset);
    t_ = 0;
    fadePending_ = -1;
    fadeLen_ = 0;
    fadeGain_ = 1;
    rng_ = Random(h.seed * 2654435761u + 12345u);
    norm_ = r.norm;
    outGain_ = h.velocity;
    const float d = std::max(0.05f, h.decay);
    const float p = h.pitch;
    const bool rev = r.special == 1;
    lenSamples_ = (int)(std::max(0.0f, r.length) * d * sr_);
    auto env = [&](float tau, float& e, float& k) {
        tau = std::max(tau, 1e-4f);
        if (rev) {
            e = std::exp(-r.length * d / tau);
            k = std::exp(1.0f / (tau * sr_));
        } else {
            e = 1.0f;
            k = decayCoef(tau, sr_);
        }
    };
    // Recipe decay values are the time to about -26 dB (3 time constants); reversed sounds use
    // them directly as the swell time constant.
    const float ts = rev ? 1.0f : (1.0f / 3.0f);
    env(r.bodyDecay * d * ts, eBody_, kBody_);
    env(r.body2Decay * d * ts, eBody2_, kBody2_);
    env(r.pitchDecay * (rev ? d : 1.0f), ePitch_, kPitch_);
    env(r.fmDecay * d, eFm_, kFm_);
    env(r.noiseDecay * d * ts, eNoise_, kNoise_);
    env(r.metalDecay * d * ts, eMetal_, kMetal_);
    for (int k = 0; k < 4; ++k) {
        env(r.modalDecay * d * ts / (1.0f + 0.6f * (float)k), eModal_[k], kModal_[k]);
        incModal_[k] = r.modalHz * r.modalRatio[k] * p / sr_;
        phModal_[k] = 0.0f;
    }
    eClick_ = 1.0f;
    kClick_ = decayCoef(r.clickMs * 0.001f, sr_);
    eNoiseAtt_ = 1.0f;
    kNoiseAtt_ = decayCoef(std::max(1e-4f, r.noiseAttack), sr_);
    burstsLeft_ = r.bursts;
    burstLen_ = std::max(1, (int)(r.burstMs * 0.001f * sr_));
    burstPos_ = 0;
    eBurst_ = 1.0f;
    kBurst_ = decayCoef(0.0035f, sr_);
    phBody_ = phBody2_ = phFm_ = 0.0f;
    for (int k = 0; k < 6; ++k) {
        incMetal_[k] = kMetalRatios[k] * r.metalScale * p / sr_;
        phMetal_[k] = rng_.unipolar();
    }
    noiseF_.reset();
    noiseF_.set(sr_, r.noiseHz * p * (1.0f + r.noiseSweep), r.noiseQ);
    noiseUpd_ = 0;
    metalBp_.reset();
    metalHp_.reset();
    clickHp_.reset();
    modalBp_.reset();
    metalBp_.set(Biquad::BandPass, sr_, r.metalBpHz * std::sqrt(p), 0.9f);
    metalHp_.set(Biquad::HighPass, sr_, r.metalHpHz * std::sqrt(p), 0.707f);
    clickHp_.set(Biquad::HighPass, sr_, r.clickHz * p, 0.707f);
    modalBp_.set(Biquad::BandPass, sr_, r.modalHz * 1.25f * p, 1.2f);
    const float lpHz = (h.tone < 0.0f ? expMap(1.0f + h.tone, 600.0f, 20000.0f) : 20000.0f) * (0.35f + 0.65f * h.brightness);
    toneLp_.setCutoff(sr_, lpHz);
    toneHp_.setCutoff(sr_, 3000.0f);
    toneLp_.reset();
    toneHp_.reset();
    crushHold_ = 0.0f;
    crushCount_ = 0;
    glitchLeft_ = 0;
    glitchEnv_ = 1.0f;
    glitchK_ = decayCoef(0.012f, sr_);
    riseHz_ = r.bodyHz * p;
    riseK_ = (r.special == 2 && lenSamples_ > 0 && r.bodyHz > 0) ? std::pow(r.bodyEndHz / r.bodyHz, 1.0f / (float)lenSamples_) : 1.0f;
    attack_ = 0.0f;
    attackInc_ = h.attackMs > 0.0f ? 1.0f / (h.attackMs * 0.001f * sr_) : 1.0f / (0.00015f * sr_);
    envMax_ = outGain_;
    quietCheck_ = 0;
}

void DrumVoice::fadeOut(float ms, int offset) {
    if (!active_) return;
    if (offset > 0) {
        fadePending_ = offset;
        fadeStep_ = 1.0f / std::max(1.0f, ms * 0.001f * sr_);
        return;
    }
    fadeStep_ = 1.0f / std::max(1.0f, ms * 0.001f * sr_);
    if (fadeLen_ <= 0) { fadeLen_ = 1; fadeGain_ = 1; }
}

void DrumVoice::finish() { if (fadeLen_ <= 0) { fadeLen_ = 1; fadeGain_ = 1; fadeStep_ = 1.0f / (0.006f * sr_); } }

float DrumVoice::synth() {
    const DrumRecipe& r = *rc_;
    const float p = h_.pitch;
    float x = 0.0f;

    if (r.special == 3) {
        // Glitch: random micro-segments (tone / noise / silence) with their own decay.
        if (glitchLeft_ <= 0) {
            glitchLeft_ = (int)((0.012f + 0.05f * rng_.unipolar()) * sr_);
            glitchHz_ = 80.0f * std::pow(2.0f, 5.0f * rng_.unipolar()) * p;
            glitchNoise_ = rng_.unipolar() > 0.5f ? 1.0f : 0.0f;
            glitchGate_ = rng_.unipolar() > 0.25f ? 1.0f : 0.0f;
            glitchCrush_ = rng_.unipolar();
            glitchEnv_ = 1.0f;
        }
        --glitchLeft_;
        float s;
        if (glitchNoise_ > 0.5f) s = rng_.bipolar() * r.noiseLevel;
        else {
            phBody_ = wrap(phBody_ + glitchHz_ / sr_);
            s = (phBody_ < 0.5f ? 1.0f : -1.0f) * r.bodyLevel * 0.7f;
        }
        s *= glitchEnv_ * glitchGate_;
        glitchEnv_ *= glitchK_;
        const int hold = 1 + (int)(glitchCrush_ * 10.0f);
        if (++crushCount_ >= hold) { crushCount_ = 0; crushHold_ = std::round(s * 24.0f) / 24.0f; }
        const float prog = lenSamples_ > 0 ? (float)t_ / (float)lenSamples_ : 1.0f;
        return crushHold_ * (1.0f - 0.6f * prog);
    }

    const bool rise = r.special == 2;
    const float u = rise && lenSamples_ > 0 ? std::min(1.0f, (float)t_ / (float)lenSamples_) : 1.0f;

    // pitched body
    if (r.bodyLevel > 0.0f) {
        float f;
        if (rise) { f = riseHz_; riseHz_ *= riseK_; }
        else f = (r.bodyEndHz + (r.bodyHz - r.bodyEndHz) * ePitch_) * p;
        ePitch_ = std::min(1.0f, ePitch_ * kPitch_);
        float ph = phBody_;
        if (r.fmIndex > 0.0f) {
            phFm_ = wrap(phFm_ + f * r.fmRatio / sr_);
            ph = wrap(ph + r.fmIndex * eFm_ * sin2pi(phFm_) * 0.159f);
            eFm_ = std::min(1.0f, eFm_ * kFm_);
        }
        const float s = r.bodyWave == 1 ? tri(ph) : sin2pi(ph);
        phBody_ = wrap(phBody_ + f / sr_);
        x += s * eBody_ * r.bodyLevel * (rise ? u : 1.0f);
        eBody_ = std::min(1.0f, eBody_ * kBody_);
        if (r.body2Level > 0.0f) {
            phBody2_ = wrap(phBody2_ + f * r.body2Ratio / sr_);
            x += sin2pi(phBody2_) * eBody2_ * r.body2Level;
            eBody2_ = std::min(1.0f, eBody2_ * kBody2_);
        }
    }
    // noise
    if (r.noiseLevel > 0.0f) {
        float e;
        if (burstsLeft_ > 0) {
            e = eBurst_;
            eBurst_ *= kBurst_;
            if (++burstPos_ >= burstLen_) { burstPos_ = 0; eBurst_ = 1.0f; --burstsLeft_; }
        } else if (rise) {
            e = u * u;
        } else {
            e = eNoise_;
            eNoise_ = std::min(1.0f, eNoise_ * kNoise_);
        }
        if (r.noiseAttack > 0.0f) { e *= 1.0f - eNoiseAtt_; eNoiseAtt_ *= kNoiseAtt_; }
        if ((r.noiseSweep > 0.0f || rise) && (noiseUpd_++ & 31) == 0) {
            const float hz = rise ? r.noiseHz * p * std::pow(16.0f, u) : r.noiseHz * p * (1.0f + r.noiseSweep * eNoise_);
            noiseF_.set(sr_, hz, r.noiseQ);
        }
        noiseF_.process(rng_.bipolar());
        const float y = r.noiseFilter == 0 ? noiseF_.lp : r.noiseFilter == 1 ? noiseF_.bp * noiseF_.k : noiseF_.hp;
        x += y * e * r.noiseLevel;
    }
    // metallic cluster
    if (r.metalLevel > 0.0f) {
        float s = 0.0f;
        for (int k = 0; k < 6; ++k) {
            phMetal_[k] += incMetal_[k];
            if (phMetal_[k] >= 1.0f) phMetal_[k] -= 1.0f;
            s += phMetal_[k] < 0.5f ? 1.0f : -1.0f;
        }
        const float y = metalHp_.process(metalBp_.process(s * 0.18f));
        x += y * eMetal_ * r.metalLevel;
        eMetal_ = std::min(1.0f, eMetal_ * kMetal_);
    }
    // modal partials
    if (r.modalLevel > 0.0f) {
        float s = 0.0f;
        for (int k = 0; k < 4; ++k) {
            if (r.modalAmp[k] <= 0.0f || r.modalRatio[k] <= 0.0f) continue;
            phModal_[k] += incModal_[k];
            if (phModal_[k] >= 1.0f) phModal_[k] -= std::floor(phModal_[k]);
            const float w = r.modalSquare ? (phModal_[k] < 0.5f ? 1.0f : -1.0f) : sin2pi(phModal_[k]);
            s += w * r.modalAmp[k] * eModal_[k];
            eModal_[k] = std::min(1.0f, eModal_[k] * kModal_[k]);
        }
        if (r.modalSquare) s = modalBp_.process(s);
        x += s * r.modalLevel;
    }
    // click
    if (r.clickLevel > 0.0f && eClick_ > 1e-5f) {
        x += clickHp_.process(rng_.bipolar()) * eClick_ * r.clickLevel;
        eClick_ *= kClick_;
    }
    if (r.drive > 0.0f) x = fastTanh(x * (1.0f + 7.0f * r.drive));
    if (r.crush > 0.0f) {
        const int hold = 1 + (int)(r.crush * 12.0f);
        if (++crushCount_ >= hold) {
            crushCount_ = 0;
            const float q = std::pow(2.0f, 15.0f - r.crush * 11.0f);
            crushHold_ = std::round(x * q) / q;
        }
        x = crushHold_;
    }
    return x;
}

float DrumVoice::sampleTick(float& right) {
    const SampleData& s = *h_.sample;
    const int i = (int)pos_;
    if (i >= s.frames - 1) { active_ = false; right = 0.0f; return 0.0f; }
    const float f = (float)(pos_ - (double)i);
    const float L = s.l[(size_t)i] + (s.l[(size_t)i + 1] - s.l[(size_t)i]) * f;
    const float R = s.r.empty() ? L : s.r[(size_t)i] + (s.r[(size_t)i + 1] - s.r[(size_t)i]) * f;
    pos_ += rate_;
    const float e = sampEnv_;
    sampEnv_ *= sampK_;
    right = R * e;
    return L * e;
}

bool DrumVoice::render(float* l, float* r, int n) {
    if (!active_) return false;
    const DrumRecipe* rc = rc_;
    const bool samplev = h_.sample != nullptr;
    const float tone = h_.tone;
    const bool useLp = tone < 0.0f || h_.brightness < 0.999f;
    const float hpAmt = tone > 0.0f ? tone * 1.5f : 0.0f;
    const float g0 = norm_ * outGain_;
    float peak = 0.0f;
    for (int i = 0; i < n; ++i) {
        if (fadePending_ == i) {
            fadePending_ = -1;
            if (fadeLen_ <= 0) { fadeLen_ = 1; fadeGain_ = 1; }
        }
        if (delay_ > 0) { --delay_; continue; }
        float a, b;
        if (samplev) {
            a = sampleTick(b);
            if (!active_) break;
        } else {
            a = b = synth();
        }
        if (useLp) { a = toneLp_.lowpass(a); b = samplev ? toneLpR_.lowpass(b) : a; }
        if (hpAmt > 0.0f) { a += hpAmt * toneHp_.highpass(a); b = samplev ? b + hpAmt * toneHpR_.highpass(b) : a; }
        if (attack_ < 1.0f) attack_ = std::min(1.0f, attack_ + attackInc_);
        float g = g0 * attack_;
        if (fadeLen_ > 0) {
            fadeGain_ -= fadeStep_;
            if (fadeGain_ <= 0.0f) { active_ = false; break; }
            g *= fadeGain_;
        }
        a *= g;
        b *= g;
        l[i] += a;
        r[i] += b;
        peak = std::max(peak, std::fabs(a));
        ++t_;
        if (rc && rc->special != 0 && lenSamples_ > 0 && t_ >= lenSamples_) finish();
    }
    if (fadePending_ >= n) fadePending_ -= n;
    if (!active_) return false;
    // Ends when every component has decayed below -80 dB (checked once per block).
    if (samplev) {
        envMax_ = sampEnv_ * outGain_;
        if (sampEnv_ < 1e-4f) active_ = false;
    } else if (rc->special == 0 && delay_ == 0) {
        float m = 0.0f;
        m = std::max(m, eBody_ * rc->bodyLevel);
        m = std::max(m, eBody2_ * rc->body2Level);
        m = std::max(m, (burstsLeft_ > 0 ? 1.0f : eNoise_) * rc->noiseLevel);
        m = std::max(m, eMetal_ * rc->metalLevel);
        for (int k = 0; k < 4; ++k) m = std::max(m, eModal_[k] * rc->modalLevel * rc->modalAmp[k]);
        m = std::max(m, eClick_ * rc->clickLevel);
        envMax_ = m * norm_ * outGain_;
        if (t_ > (int)(0.005f * sr_) && envMax_ < 1e-4f) active_ = false;
    } else {
        envMax_ = std::max(peak, 1e-3f);
    }
    if (t_ > (int)(12.0f * sr_)) finish();
    return active_;
}

}  // namespace fx
