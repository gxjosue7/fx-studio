# Biblioteca de efeitos (60)

Os 60 efeitos abaixo também funcionam no **Modo Independente** (como FX Pads e nas cadeias dos Drum Pads). A biblioteca de **Drum FX** (14 efeitos novos + 8 reaproveitados) está em [`DRUMS.md`](DRUMS.md).

Gerado a partir do catálogo nativo (`EffectRegistry.cpp` → `catalog.json`). Colunas A/B/C = compatibilidade teórica com os modos de integração (ver `SPOTIFY_COMPATIBILITY.md`); ✅ compatível · ◐ parcial (equivalente da plataforma) · — incompatível.


## A. Echo & Delay

| # | Efeito | Descrição | Parâmetros | Cauda | A | B | C |
|---|---|---|---|---|---|---|---|
| 1 | **Echo** | Eco clássico com repetições amortecidas e largura estéreo. | Delay Time (20–2000 ms, padrão 375); Feedback (0–95%, padrão 45%); Wet/Dry (0–100%, padrão 40%); Stereo Width (0–100%, padrão 50%); Tone (800–18000 Hz, padrão 7000) | sim | ✅ | ✅ | — |
| 2 | **Stereo Echo** | Tempos independentes para esquerda/direita com realimentação cruzada. | Time L (20–2000 ms, padrão 300); Time R (20–2000 ms, padrão 450); Feedback (0–95%, padrão 40%); Cross Feed (0–100%, padrão 30%); Wet/Dry (0–100%, padrão 40%) | sim | ✅ | ✅ | — |
| 3 | **Ping Pong Delay** | As repetições alternam entre esquerda e direita. | Delay Time (20–2000 ms, padrão 330); Feedback (0–95%, padrão 50%); Wet/Dry (0–100%, padrão 40%); Width (0–100%, padrão 100%); Tone (800–18000 Hz, padrão 6000) | sim | ✅ | ✅ | — |
| 4 | **Tape Delay** | Wow, flutter e saturação de uma câmara de eco a fita. | Delay Time (50–1500 ms, padrão 420); Feedback (0–95%, padrão 50%); Wet/Dry (0–100%, padrão 40%); Wow (0–100%, padrão 35%); Flutter (0–100%, padrão 25%); Saturation (0–100%, padrão 40%); Tape Age (0–100%, padrão 40%) | sim | ✅ | ✅ | — |
| 5 | **Analog Delay** | Repetições escuras estilo BBD com modulação suave. | Delay Time (20–600 ms, padrão 280); Feedback (0–95%, padrão 55%); Wet/Dry (0–100%, padrão 40%); Darkness (0–100%, padrão 50%); Modulation (0–100%, padrão 20%) | sim | ✅ | ✅ | — |
| 6 | **Digital Delay** | Repetições limpas com corte de graves e agudos. | Delay Time (1–2000 ms, padrão 500); Feedback (0–95%, padrão 40%); Wet/Dry (0–100%, padrão 35%); Low Cut (20–2000 Hz, padrão 20); High Cut (1000–20000 Hz, padrão 20000) | sim | ✅ | ✅ | — |
| 7 | **Slapback** | Eco único e curto, estilo rockabilly. | Delay Time (40–200 ms, padrão 110); Wet/Dry (0–100%, padrão 50%); Tone (1000–12000 Hz, padrão 5000); Feedback (0–40%, padrão 5%) | sim | ✅ | ✅ | — |
| 8 | **Multi-Tap Delay** | Até seis taps, em ritmo regular ou acelerando. | Tap Time (50–1000 ms, padrão 250); Taps (1–6, padrão 4); Spread (0–100%, padrão 50%); Feedback (0–85%, padrão 30%); Tap Decay (0–100%, padrão 60%); Wet/Dry (0–100%, padrão 40%) | sim | ✅ | ✅ | — |
| 9 | **Reverse Delay** | Ecos tocados ao contrário em segmentos janelados. | Segment (100–1500 ms, padrão 500); Feedback (0–80%, padrão 30%); Wet/Dry (0–100%, padrão 50%) | sim | ✅ | ✅ | — |
| 10 | **Dub Delay** | Realimentação ressonante e saturada que pode auto-oscilar. | Delay Time (50–1500 ms, padrão 400); Feedback (0–114%, padrão 75%); Wet/Dry (0–100%, padrão 45%); Filter (200–5000 Hz, padrão 1200); Resonance (0.5–5, padrão 1.2); Drive (0–100%, padrão 40%) | sim | ✅ | ✅ | — |

## B. Reverb

| # | Efeito | Descrição | Parâmetros | Cauda | A | B | C |
|---|---|---|---|---|---|---|---|
| 11 | **Room Reverb** | Sala pequena e natural. | Room Size (0–100%, padrão 40%); Decay (0.1–3 s, padrão 0.8); Damping (0–100%, padrão 50%); Pre-delay (0–100 ms, padrão 8); Wet/Dry (0–100%, padrão 30%) | sim | ✅ | ✅ | ◐ |
| 12 | **Hall Reverb** | Sala de concerto com cauda suave e modulada. | Room Size (0–100%, padrão 60%); Decay (0.5–8 s, padrão 2.8); Damping (0–100%, padrão 40%); Pre-delay (0–150 ms, padrão 25); Wet/Dry (0–100%, padrão 30%) | sim | ✅ | ✅ | ◐ |
| 13 | **Cathedral Reverb** | Espaço de pedra enorme com decaimento muito longo. | Room Size (0–100%, padrão 80%); Decay (2–20 s, padrão 7); Damping (0–100%, padrão 35%); Pre-delay (0–200 ms, padrão 45); Wet/Dry (0–100%, padrão 35%) | sim | ✅ | ✅ | ◐ |
| 14 | **Plate Reverb** | Plate de estúdio, denso e brilhante. | Plate Size (0–100%, padrão 50%); Decay (0.3–8 s, padrão 2.2); Damping (0–100%, padrão 25%); Pre-delay (0–100 ms, padrão 5); Wet/Dry (0–100%, padrão 30%) | sim | ✅ | ✅ | ◐ |
| 15 | **Spring Reverb** | Tanque de molas dispersivo com o clássico 'boing'. | Decay (0.3–5 s, padrão 1.6); Tension (0–100%, padrão 50%); Drip (0–100%, padrão 50%); Tone (500–8000 Hz, padrão 3500); Wet/Dry (0–100%, padrão 35%) | sim | ✅ | ✅ | — |
| 16 | **Shimmer Reverb** | Realimentação com pitch shift cria um halo etéreo. | Decay (1–20 s, padrão 6); Shimmer (0–100%, padrão 50%); Interval (+12 / +7 / +19 / +24 / -12); Damping (0–100%, padrão 30%); Wet/Dry (0–100%, padrão 40%) | sim | ✅ | ✅ | — |
| 17 | **Gated Reverb** | Reverb grande cortado por gate (bateria anos 80). | Room Size (0–100%, padrão 60%); Decay (0.5–5 s, padrão 2.5); Gate Time (50–1000 ms, padrão 300); Threshold (-60–0 dB, padrão -30); Wet/Dry (0–100%, padrão 40%) | sim | ✅ | ✅ | — |
| 18 | **Reverse Reverb** | Cauda do reverb tocada ao contrário: crescendo invertido. | Length (200–2000 ms, padrão 800); Decay (0.5–6 s, padrão 2.5); Room Size (0–100%, padrão 60%); Wet/Dry (0–100%, padrão 50%) | sim | ✅ | ✅ | — |
| 19 | **Ambient Reverb** | Ambiência difusa e fortemente modulada. | Room Size (0–100%, padrão 80%); Decay (2–30 s, padrão 10); Damping (0–100%, padrão 55%); Modulation (0–100%, padrão 60%); Wet/Dry (0–100%, padrão 45%) | sim | ✅ | ✅ | — |
| 20 | **Large Space Reverb** | Espaço virtual gigante, até um minuto de decaimento. | Space Size (0–100%, padrão 100%); Decay (5–60 s, padrão 20); Damping (0–100%, padrão 40%); Pre-delay (0–300 ms, padrão 80); Wet/Dry (0–100%, padrão 40%) | sim | ✅ | ✅ | ◐ |

## C. Modulação

| # | Efeito | Descrição | Parâmetros | Cauda | A | B | C |
|---|---|---|---|---|---|---|---|
| 21 | **Flanger** | Delay curto varrido com realimentação: som de jato. | Rate (0.02–5 Hz, padrão 0.25); Depth (0–100%, padrão 70%); Feedback (-0.95–0.95, padrão 0.6); Manual (0.3–10 ms, padrão 2); Wet/Dry (0–100%, padrão 50%) | não | — | ✅ | — |
| 22 | **Phaser** | Notches de all-pass varridos. | Rate (0.02–8 Hz, padrão 0.4); Stages (2–12, padrão 6); Depth (0–100%, padrão 80%); Feedback (0–90%, padrão 50%); Center (200–4000 Hz, padrão 900); Wet/Dry (0–100%, padrão 50%) | não | — | ✅ | — |
| 23 | **Chorus** | Até três vozes levemente desafinadas. | Rate (0.05–5 Hz, padrão 0.8); Depth (0–100%, padrão 50%); Delay (5–30 ms, padrão 12); Voices (1–3, padrão 2); Wet/Dry (0–100%, padrão 50%) | não | — | ✅ | — |
| 24 | **Stereo Chorus** | Chorus em quadratura com imagem estéreo larga. | Rate (0.05–5 Hz, padrão 0.6); Depth (0–100%, padrão 60%); Delay (5–30 ms, padrão 15); Width (0–100%, padrão 100%); Wet/Dry (0–100%, padrão 50%) | não | — | ✅ | — |
| 25 | **Tremolo** | Modulação rítmica de volume. | Rate (0.1–20 Hz, padrão 5); Depth (0–100%, padrão 70%); Shape (Sine / Triangle / Square); Stereo Phase (0–100%, padrão 0%) | não | — | ✅ | ◐ |
| 26 | **Vibrato** | Modulação periódica de afinação. | Rate (0.1–14 Hz, padrão 5); Depth (0–100%, padrão 40%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 27 | **Rotary Speaker** | Corneta e tambor rotativos com Doppler e inércia. | Speed (0–100%, padrão 0%); Horn/Drum (0–100%, padrão 50%); Drive (0–100%, padrão 20%); Mic Width (0–100%, padrão 80%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 28 | **Auto Pan** | Move o som entre esquerda e direita. | Rate (0.05–10 Hz, padrão 0.5); Depth (0–100%, padrão 80%); Shape (Sine / Triangle / Square) | não | — | ✅ | ◐ |
| 29 | **Ring Modulator** | Multiplica o sinal por uma portadora: metálico, tipo sino. | Frequency (20–3000 Hz, padrão 440); LFO Rate (0.05–10 Hz, padrão 0.5); LFO Depth (0–100%, padrão 0%); Carrier (Sine / Square); Wet/Dry (0–100%, padrão 50%) | não | — | ✅ | — |
| 30 | **Frequency Modulation** | Modulação de afinação em taxa de áudio da própria música. | Mod Freq (0.5–1000 Hz, padrão 80); Depth (0–100%, padrão 30%); Stereo Spread (0–100%, padrão 30%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |

## D. Filtros

| # | Efeito | Descrição | Parâmetros | Cauda | A | B | C |
|---|---|---|---|---|---|---|---|
| 31 | **Low Pass** | Remove agudos acima do corte. | Cutoff (20–20000 Hz, padrão 1200); Resonance (0.5–12, padrão 0.9); Slope (12 dB / 24 dB) | não | — | ✅ | ◐ |
| 32 | **High Pass** | Remove graves abaixo do corte. | Cutoff (20–20000 Hz, padrão 400); Resonance (0.5–12, padrão 0.9); Slope (12 dB / 24 dB) | não | — | ✅ | ◐ |
| 33 | **Band Pass** | Mantém apenas uma faixa em torno da frequência central. | Frequency (40–16000 Hz, padrão 1000); Resonance (0.5–20, padrão 2); Makeup (0–18 dB, padrão 6) | não | — | ✅ | ◐ |
| 34 | **Notch Filter** | Corta uma faixa estreita. | Frequency (40–16000 Hz, padrão 1000); Resonance (0.3–20, padrão 1.5); Depth (0–100%, padrão 100%) | não | — | ✅ | ◐ |
| 35 | **Comb Filter** | Pente afinado com realimentação: ressonâncias metálicas. | Frequency (20–2000 Hz, padrão 220); Feedback (-0.98–0.98, padrão 0.7); Damping (0–100%, padrão 30%); Wet/Dry (0–100%, padrão 50%) | não | — | ✅ | — |
| 36 | **Wah-Wah** | Varredura ressonante: pedal manual, LFO ou envelope. | Mode (Pedal / LFO / Envelope); Pedal (0–100%, padrão 50%); Rate (0.1–8 Hz, padrão 1.5); Sensitivity (0–100%, padrão 60%); Resonance (1–12, padrão 5); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 37 | **Auto Filter** | Filtro varrido por LFO. | Rate (0.05–10 Hz, padrão 1); Depth (0–100%, padrão 70%); Cutoff (100–10000 Hz, padrão 800); Resonance (0.5–10, padrão 3); Type (LP / BP / HP); Shape (Sine / Triangle / Square / Random) | não | — | ✅ | ◐ |
| 38 | **Resonant Filter** | Passa-baixas ladder de 4 polos com ressonância saturada. | Cutoff (40–16000 Hz, padrão 1500); Resonance (0–100%, padrão 75%); Drive (0–100%, padrão 30%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 39 | **DJ Filter** | Um controle: esquerda passa-baixas, direita passa-altas. | Filter (-1–1, padrão -0.4); Resonance (0.5–8, padrão 1.2) | não | — | ✅ | ◐ |
| 40 | **Formant Filter** | Ressonâncias de vogais A-E-I-O-U (filtro 'falante'). | Vowel (0–4, padrão 0); Formant Shift (-12–12 st, padrão 0); Resonance (0.5–2, padrão 1); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |

## E. Distorção & Textura

| # | Efeito | Descrição | Parâmetros | Cauda | A | B | C |
|---|---|---|---|---|---|---|---|
| 41 | **Distortion** | Clipping duro (anti-aliasing) com controle de tom. | Drive (0–40 dB, padrão 20); Tone (500–12000 Hz, padrão 4000); Level (-30–6 dB, padrão -12); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 42 | **Overdrive** | Clipping suave assimétrico com reforço de médios. | Drive (0–30 dB, padrão 12); Tone (500–12000 Hz, padrão 3000); Level (-30–6 dB, padrão -8); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 43 | **Fuzz** | Fuzz extremo com gate e oitava opcional. | Fuzz (0–100%, padrão 70%); Tone (400–10000 Hz, padrão 2500); Level (-36–0 dB, padrão -16); Octave (0–100%, padrão 0%); Gate (0–100%, padrão 10%) | não | — | ✅ | — |
| 44 | **Bitcrusher** | Quantização de amplitude. | Bits (1–16, padrão 6); Drive (0–24 dB, padrão 0); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 45 | **Lo-Fi** | Banda estreita, baixa taxa, poucos bits, chiado e oscilação. | Bandwidth (1000–12000 Hz, padrão 4000); Bits (4–16, padrão 10); Sample Rate (2000–48000 Hz, padrão 12000); Noise (0–100%, padrão 15%); Wobble (0–100%, padrão 30%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 46 | **Saturation** | Saturação quente, estilo válvula. | Drive (0–24 dB, padrão 9); Character (0–100%, padrão 40%); Output (-18–6 dB, padrão 0); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 47 | **Vinyl Effect** | Estalos, ruído de superfície, wow e desgaste. | Crackle (0–100%, padrão 40%); Noise (0–100%, padrão 20%); Wow (0–100%, padrão 20%); Age (0–100%, padrão 50%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 48 | **Tape Saturation** | Head bump, compressão de fita, perda de agudos e chiado. | Drive (0–24 dB, padrão 8); Warmth (0–100%, padrão 50%); Wow/Flutter (0–100%, padrão 20%); Hiss (0–100%, padrão 5%); Tone (2000–20000 Hz, padrão 12000) | não | — | ✅ | — |
| 49 | **Wave Shaper** | Distorção por curva: fold, seno, cúbica, dura. | Drive (0–30 dB, padrão 10); Shape (Fold / Sine / Cubic / Hard); Symmetry (-1–1, padrão 0); Output (-24–0 dB, padrão -6); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 50 | **Downsampler** | Decimação sample-and-hold (aliasing como textura). | Target Rate (200–48000 Hz, padrão 6000); Smoothing (0–100%, padrão 0%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |

## F. Pitch & Especiais

| # | Efeito | Descrição | Parâmetros | Cauda | A | B | C |
|---|---|---|---|---|---|---|---|
| 51 | **Pitch Shifter** | Transpõe sem mudar o andamento (shifter por delay). | Semitones (-12–12 st, padrão 5); Fine (-100–100 ct, padrão 0); Window (20–120 ms, padrão 50); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 52 | **Octaver** | Adiciona uma/duas oitavas abaixo e uma acima. | -1 Octave (0–100%, padrão 70%); -2 Octaves (0–100%, padrão 0%); +1 Octave (0–100%, padrão 30%); Dry (0–100%, padrão 80%); Tone (500–12000 Hz, padrão 4000) | não | ✅ | ✅ | — |
| 53 | **Harmonizer** | Duas vozes de harmonia transpostas. | Voice 1 (-12–12 st, padrão 4); Voice 2 (-12–12 st, padrão 7); Level 1 (0–100%, padrão 60%); Level 2 (0–100%, padrão 50%); Spread (0–100%, padrão 60%); Wet/Dry (0–100%, padrão 60%) | não | ✅ | ✅ | — |
| 54 | **Frequency Shifter** | Desloca todas as frequências por um valor fixo (inarmônico). | Shift (-1000–1000 Hz, padrão 150); Feedback (0–90%, padrão 0%); Stereo (0–100%, padrão 0%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 55 | **Robot Voice** | Robotização por STFT: impõe uma afinação constante. | Robot Pitch (50–400 Hz, padrão 120); Tone (0–100%, padrão 50%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 56 | **Glitch** | Repetições, reversões, meia velocidade e cortes aleatórios. | Density (0–100%, padrão 50%); Slice (20–500 ms, padrão 120); Chaos (0–100%, padrão 50%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 57 | **Stutter** | Captura o último trecho e o repete (beat repeat). | Slice (30–500 ms, padrão 125); Gate (10–100%, padrão 80%); Decay (0–100%, padrão 0%); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 58 | **Freeze** | Sustenta granularmente o instante em que você aperta. | Grain (40–500 ms, padrão 180); Smear (0–100%, padrão 60%); Tone (500–16000 Hz, padrão 9000); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 59 | **Tape Stop** | Freia a música até parar; acelera de volta ao soltar. | Stop Time (0.1–4 s, padrão 1); Curve (0–100%, padrão 50%); Spin-up (0.05–2 s, padrão 0.3); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |
| 60 | **Scratch Simulation** | Scratch de vinil, vai-e-volta sobre a música. | Rate (0.5–8 Hz, padrão 2.5); Depth (20–400 ms, padrão 150); Pattern (Baby / Forward / Chirp / Transformer); Wet/Dry (0–100%, padrão 100%) | não | — | ✅ | — |

Todos os efeitos têm também: liga/desliga, **intensidade** (mistura entre entrada e saída do slot), modo **Toggle/Hold**, favorito e posição na cadeia.
