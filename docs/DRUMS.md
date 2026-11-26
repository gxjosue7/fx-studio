# Drums: Drum Pads, Drum Machine, Kits e Drum FX

Seção do **Modo Independente** (aba Efeitos › Modo Independente › DRUM PADS / DRUM MACHINE / KITS). Todos os sons são **sintetizados em tempo real** pelo motor C++ (`DrumSynth.cpp`): nenhum sample de terceiros é distribuído (hoje). **Direção definida em 2026-11-26:** kits com **samples reais** licenciados para redistribuição (ver `docs/SONS.md`); os instrumentos sintetizados ficam como básicos/legado. A bateria toca pela mesma saída do Spotify (inclusive Bluetooth), sem capturar, reconhecer ou alterar o áudio de outro app.

## Os 45 instrumentos

Cada instrumento tem um modelo próprio: corpo afinado com envelope de altura (seno/triângulo/FM), modos de membrana, ruído filtrado, cluster metálico estilo 808, parciais modais, rajadas de palmas, envelopes invertidos/ascendentes ou fragmentos glitch. O teste automático `drums: distinct identities` compara espectro + envelope de todos os 990 pares: a menor diferença é ~6 dB (Hi-Hat Closed × Hi-Hat Tight).

| Grupo | Instrumento | Descrição |
|---|---|---|
| Bumbo | **Kick Deep** | Bumbo grave e longo, ataque suave |
| Bumbo | **Kick Punch** | Bumbo curto e seco com estalo médio |
| Bumbo | **Kick Hard** | Bumbo saturado e agressivo |
| Bumbo | **Kick Electronic** | Bumbo eletrônico de onda triangular |
| Bumbo | **Kick Sub Bass** | Sub grave longo estilo 808 |
| Bumbo | **Kick Acoustic** | Bumbo acústico com batedor e casco |
| Caixa | **Snare Acoustic** | Caixa acústica com esteira |
| Caixa | **Snare Electronic** | Caixa eletrônica brilhante |
| Caixa | **Snare Deep** | Caixa grave e encorpada |
| Caixa | **Clap Snare** | Caixa misturada com palmas |
| Caixa | **Snare Tight** | Caixa curta e afinada alta |
| Caixa | **Snare Distorted** | Caixa distorcida e com bits reduzidos |
| Chimbal | **Hi-Hat Closed** | Chimbal fechado metálico |
| Chimbal | **Hi-Hat Open** | Chimbal aberto (cortado pelo fechado) |
| Chimbal | **Hi-Hat Pedal** | Chimbal de pedal, mais grave e abafado |
| Chimbal | **Hi-Hat Tight** | Chimbal muito curto e agudo |
| Chimbal | **Hi-Hat Electronic** | Chimbal digital de ruído |
| Pratos | **Crash** | Prato de ataque longo |
| Pratos | **Ride** | Prato de condução com cúpula (sino) |
| Pratos | **Splash** | Prato pequeno, curto e brilhante |
| Pratos | **China** | Prato china áspero e 'sujo' |
| Pratos | **Reverse Cymbal** | Prato invertido que cresce e corta |
| Tons | **Tom Low** | Surdo / tom grave |
| Tons | **Tom Mid** | Tom médio |
| Tons | **Tom High** | Tom agudo |
| Tons | **Tom Electronic** | Tom eletrônico com varredura de altura |
| Percussão | **Clap** | Palmas em camadas |
| Percussão | **Finger Snap** | Estalo de dedos |
| Percussão | **Rimshot** | Aro da caixa |
| Percussão | **Cowbell** | Agogô / sino de vaca |
| Percussão | **Shaker** | Chocalho com ataque suave |
| Percussão | **Tambourine** | Pandeiro com platinelas |
| Percussão | **Conga** | Conga com tapa |
| Percussão | **Bongo** | Bongô agudo e curto |
| Percussão | **Woodblock** | Bloco de madeira |
| Percussão | **Triangle** | Triângulo com sustentação longa |
| Especiais | **Drum Fill** | Virada de 1 compasso (caixa e tons) no BPM atual (frase sincronizada ao BPM) |
| Especiais | **Snare Roll** | Rufo de caixa acelerando com crescendo (frase sincronizada ao BPM) |
| Especiais | **Kick Roll** | Rufo de bumbo em semicolcheias e fusas (frase sincronizada ao BPM) |
| Especiais | **Tom Fill** | Virada descendente nos tons (frase sincronizada ao BPM) |
| Especiais | **Reverse Drum** | Bumbo + caixa invertidos (efeito sucção) |
| Especiais | **Impact** | Impacto cinematográfico: sub + ruído + metal |
| Especiais | **Transition** | Subida de ruído e tom para transições |
| Especiais | **Electronic Hit** | Golpe eletrônico FM com ruído |
| Especiais | **Glitch Percussion** | Fragmentos digitais aleatórios |

Choke padrão: os 5 chimbais compartilham o grupo 1 (o fechado corta o aberto). Qualquer pad pode usar os grupos 1–8.

## Pads

Cada pad tem: som (instrumento ou sample próprio), nome, volume, pan, pitch (±24 st), decay/envelope (0,1–4×), attack, tom (escuro ↔ brilhante), sensibilidade à intensidade, choke group, grupo do mixer, envios de reverb e delay, efeitos rítmicos e uma cadeia de até 3 efeitos. Pads podem ser adicionados, duplicados, movidos, restaurados e excluídos (até 64 por kit).

| Comportamento | Como reage |
|---|---|
| **One-shot** (padrão) | Cada toque dispara o som inteiro. |
| **Gate** | Soa enquanto o dedo está no pad; ao soltar, corta em 15 ms. |
| **Repeat** | Um toque liga a repetição no BPM; outro toque desliga. O pad fica com borda magenta e "REPEAT · toque p/ parar". |
| **Retrigger** | Repete no BPM enquanto o pad está pressionado. |

A intensidade vem da posição do toque (topo = mais forte), se ativada em Kits. A grade de pads é **fixa** (4 × 4 por página, sem rolagem): os pads disparam no toque para ter latência mínima, então nunca ficam dentro de uma área rolável.

## Kits

12 kits de gênero + "Todos os instrumentos (45)": Acoustic, Electronic, Hip-Hop, Trap, House, Techno, EDM, Rock, Lo-Fi, Industrial, Percussion e Experimental. Cada um tem sua própria combinação de sons, afinações, envelopes, envios e efeitos (por pad, por grupo e no master). Os kits usam ids padrão de pad (kick, snare, hh, oh, crash…), então um padrão continua tocando o instrumento equivalente ao trocar de kit.

Ações: selecionar, salvar (inclusive kits de fábrica), salvar como, renomear, duplicar, excluir (só kits próprios), descartar alterações, restaurar o original e restaurar todos os kits de fábrica. Mixer do kit: volume e mute por grupo (Bumbo, Caixa, Chimbal, Pratos, Tons, Percussão, Especiais), 2 efeitos por grupo, 4 no master, reverb e delay de envio (delay sincronizado ao BPM).

## Drum Machine

- 16 ou 32 passos (páginas de 8), padrões independentes por instrumento, velocidade por passo (tocar: liga 100 → acento 127 → fantasma 60 → desliga).
- BPM 40–300, swing (50–75%), loop, mute/solo por instrumento, volume por instrumento (vista VOLUMES), indicador do passo atual.
- REC com quantização (1/16, 1/8, 1/4): toques nos Drum Pads entram no passo mais próximo. Humanizar (tempo e velocidade). Random Percussion (só com PLAY).
- 13 ritmos prontos (Rock básico, Four on the floor, Boom Bap, Trap, Techno, Breakbeat, Funk, Dembow, Drum & Bass, Lo-Fi Chill, Percussão latina, Rock com virada em 32 passos, Vazio). Padrões próprios: salvar, salvar como, renomear, duplicar, excluir.
- O sequenciador roda **na thread de áudio** com precisão de amostra (teste: erro ≤ 3 amostras a 44,1/48/96 kHz). O ritmo não depende da tela, de animações nem do Spotify. Enquanto toca, a tela Drum Pads mostra a faixa "DRUM MACHINE TOCANDO · BPM" com STOP.

## Drum FX

Biblioteca de bateria (22). Qualquer um dos 60 efeitos do rack também pode entrar numa cadeia de pad, grupo ou master.

| Grupo | Efeito | Descrição | Parâmetros | Origem |
|---|---|---|---|---|
| Impacto | **Punch Enhancer** | Realça o ataque e o peso grave de cada batida. | Amount (0–1); Low Freq (40–200 Hz); Attack Window (1–30 ms); Wet/Dry (0–1) | novo |
| Impacto | **Transient Shaper** | Controla ataque e sustentação independentemente. | Attack (-1–1); Sustain (-1–1); Wet/Dry (0–1) | novo |
| Impacto | **Drum Compressor** | Compressor rápido com joelho suave para bateria. | Threshold (-40–0 dB); Ratio (1–20 :1); Attack (0.1–50 ms); Release (20–800 ms); Makeup (0–24 dB); Wet/Dry (0–1) | novo |
| Impacto | **Drum Limiter** | Limitador brickwall com look-ahead de 1,5 ms. | Input Gain (0–18 dB); Ceiling (-12–0 dB); Release (10–500 ms) | novo |
| Impacto | **Parallel Compression** | Compressão pesada misturada por baixo do sinal original. | Blend (0–1); Squash (-50–-10 dB); Release (20–400 ms) | novo |
| Impacto | **Soft Clipper** | Saturação suave que arredonda os picos. | Drive (0–24 dB); Ceiling (-12–0 dB); Wet/Dry (0–1) | novo |
| Impacto | **Hard Clipper** | Corte rígido (anti-aliasing) para bateria agressiva. | Drive (0–24 dB); Ceiling (-12–0 dB); Wet/Dry (0–1) | novo |
| Impacto | **Saturation** | Saturação quente, estilo válvula. | Drive (0–24 dB); Character (0–1); Output (-18–6 dB); Wet/Dry (0–1) | reaproveitado do rack |
| Impacto | **Distortion** | Clipping duro (anti-aliasing) com controle de tom. | Drive (0–40 dB); Tone (500–12000 Hz); Level (-30–6 dB); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Drum Reverb** | Reverb para bateria: sala, placa, hall ou gated. | Type (Room/Plate/Hall/Gated); Size (0–1); Decay (0.1–6 s); Damping (0–1); Pre-delay (0–80 ms); Wet/Dry (0–1) | novo |
| Criativo | **Drum Delay** | Delay sincronizado ao BPM com filtro na realimentação. | Division (1/4/1/8/1/8 pontuada/1/16/1/4 tercina/1/8 tercina); Feedback (0–0.95); Tone (1000–16000 Hz); Low Cut (20–1000 Hz); Ping-Pong (Off/On); Wet/Dry (0–1) | novo |
| Criativo | **Reverse Delay** | Ecos tocados ao contrário em segmentos janelados. | Segment (100–1500 ms); Feedback (0–0.8); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Stutter** | Captura o último trecho e o repete (beat repeat). | Slice (30–500 ms); Gate (0.1–1); Decay (0–1); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Beat Repeat** | Grava uma divisão do compasso no BPM e a repete. | Division (1/4/1/8/1/16/1/32); Gate (0.1–1); Decay (0–1); Wet/Dry (0–1) | novo |
| Criativo | **Glitch** | Repetições, reversões, meia velocidade e cortes aleatórios. | Density (0–1); Slice (20–500 ms); Chaos (0–1); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Bitcrusher** | Quantização de amplitude. | Bits (1–16); Drive (0–24 dB); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Lo-Fi** | Banda estreita, baixa taxa, poucos bits, chiado e oscilação. | Bandwidth (1000–12000 Hz); Bits (4–16); Sample Rate (2000–48000 Hz); Noise (0–1); Wobble (0–1); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Tape Stop** | Freia a música até parar; acelera de volta ao soltar. | Stop Time (0.1–4 s); Curve (0–1); Spin-up (0.05–2 s); Wet/Dry (0–1) | reaproveitado do rack |
| Criativo | **Pitch Drop / Rise** | Envelope de altura que desce ou sobe a cada batida. | Direction (Drop/Rise); Amount (1–24 st); Time (20–2000 ms); Curve (0–1); Wet/Dry (0–1) | novo |
| Criativo | **Gate** | Noise gate com hold e range (bateria 'gated'). | Threshold (-60–0 dB); Attack (0.1–20 ms); Hold (0–500 ms); Release (5–1000 ms); Range (-80–0 dB) | novo |
| Criativo | **Filter Sweep** | Varredura de filtro sincronizada ao BPM (1/2 a 4 compassos). | Type (Low-pass/High-pass/Band-pass); Period (1/2 bar/1 bar/2 bars/4 bars); Shape (Up/Down/Up-Down); Resonance (0.5–8); Min Freq (20–2000 Hz); Max Freq (500–20000 Hz); Wet/Dry (0–1) | novo |
| Criativo | **Stereo Spread** | Abre a imagem estéreo mantendo os graves no centro. | Width (0–2 x); Haas (0–30 ms); Low Mono (40–400 Hz); Wet/Dry (0–1) | novo |

Efeitos rítmicos (por evento, não por áudio): **Double Hit**, **Triple Hit**, **Roll Generator**, **Rhythmic Delay** (por pad, com divisão e intensidade); **Snare Roll**, **Kick Roll**, **Hi-Hat Roll** e **Drum Fill Generator** (botões de performance, alinhados à próxima semicolcheia quando a Drum Machine toca); **Retrigger** e **Repeat** (comportamentos do pad); **Beat Repeat** (efeito de áudio sincronizado); **Random Percussion** (Drum Machine). "Pitch Drop" e "Pitch Rise" são o mesmo processador com direção pré-definida.

FX OFF desliga todos os efeitos de bateria (mantendo os ajustes); BYPASS ouve tudo seco; PARAR interrompe vozes, repetições, rolos e caudas.

## Persistência

Tudo fica em `drums.json` (arquivo próprio; `state.json` e `presets.json` não são tocados): kits (inclusive os de fábrica alterados), kit em edição, pads, cadeias, mixer, envios, padrões, BPM, swing, passos, quantização, mute/solo e a lista de samples. Samples importados são decodificados (WAV direto; MP3/OGG/M4A/FLAC via MediaCodec, até 10 s) e copiados para o armazenamento privado do app.

## Proteção contra disparos involuntários

Um pad só soa por toque do usuário, por uma sequência iniciada explicitamente (PLAY) ou por um comando de performance. Causas encontradas e corrigidas na versão 1.0 (reproduzidas por testes antes da correção):

| Causa | Efeito observado | Correção |
|---|---|---|
| Random Percussion tinha relógio próprio e tocava com a Drum Machine parada | 35 batidas em 8 s sem nenhum comando | só roda dentro de uma sequência em PLAY |
| Sliders reagiam a arraste vertical | rolar a tela da Drum Machine sobre o slider ligou o Random Percussion (51%), valor salvo | sliders só respondem a arraste horizontal; valores de Random Percussion/Humanize zerados uma vez na migração |
| Grade de pads rolável com disparo no toque | rolar para alcançar outros pads tocava cada pad tocado | grade fixa 4 × 4 por página |
| Repeat/Retrigger sobrevivia à troca de som, de kit, de modo e à perda do dedo | pad continuava repetindo (24 batidas em 3 s após trocar de kit) | motor limpa ao mudar som/modo; `resetPadStates` ao mudar o layout; release no `finally` do gesto |
| Toques enfileirados com o fluxo parado/reconectando nunca expiravam | rajada de 20 batidas 3 s depois | eventos com carimbo de tempo, descartados após 250 ms; fila esvaziada ao reabrir o fluxo |
| STOP da Drum Machine não cancelava ecos/rolos agendados por ela | 8 batidas depois do STOP | eventos marcados por origem; STOP cancela os da sequência |
| Rolo pendente seguia num pad que recebeu outro som | 15 batidas no instrumento novo | troca de som cancela os eventos do pad |

Verificado também: entrar nas telas, trocar de seção, carregar os 13 kits e os 13 padrões e as atualizações de estado (recomposições) não disparam nada. O app não usa MIDI.
