# Arquitetura

```
┌──────────────────────────── Kotlin / Jetpack Compose ────────────────────────────┐
│ UI (ui/*)  Modo Independente (FX Pads · Drum Pads · Drum Machine · Kits) ·        │
│            Processar (Rack) · Presets · Direto · Validação (I, D, A, B, C)         │
│     │                                                                              │
│ FxController (state/) ── efeitos, ordem, globais, favoritos, Toggle/Hold, pads     │
│ DrumController (state/) ── kits, pads, cadeias, padrões, BPM; envia ao motor só o  │
│     │                      que mudou; persiste em drums.json (DrumStore)            │
│ DjController (state/) ── biblioteca (SAF), carregamento/decodificação, marcas,     │
│     │                    mixer, foco de áudio; dj.json (DjStore), cache PCM (DjCache)│
│     │ EngineBridge (interface; FakeBridge nos testes)                              │
│     ▼                                                                              │
│ NativeEngine (JNI) ───────────────────────────────────────────────┐               │
│ FxAudioService (foreground: mediaPlayback | mediaProjection | mic) │               │
│     └ PlaybackCapture (AudioPlaybackCapture → ShortArray → JNI) ───┤               │
│ DirectFxEngine (AudioEffect na sessão do player — Modo C)          │               │
│ LabEngine (Validação: microfone, GCC-PHAT, cliques, veredito)      │               │
└────────────────────────────────────────────────────────────────────┼──────────────┘
┌──────────────────────────────── C++ (NDK) ─────────────────────────▼──────────────┐
│ JniBridge.cpp → FxEngine (Oboe)                                                     │
│   saída: Oboe LowLatency, Exclusive se disponível, Float estéreo, 48 kHz,           │
│          AllowedCapturePolicy::None (a própria saída nunca é recapturada)            │
│   fontes: TestSignal | SpscRing ← captura (Kotlin) | SpscRing ← microfone (Oboe)    │
│   onAudioReady: fonte → FxChain.process → (clique de medição) → saída              │
│   onErrorAfterClose(Disconnected) → reabre o fluxo (troca de rota / BT)             │
│ FxChain: 60 slots pré-alocados, ordem configurável (seqlock), globais atômicos      │
│ dsp/: primitivas (DelayLine, Biquad, SVF TPT, FDN 8 linhas, PitchShifter,           │
│       Hilbert, FFT, ADAA) · effects/*.cpp (60 efeitos) · Analysis (lab)              │
└────────────────────────────────────────────────────────────────────────────────────┘
```

## Modo Independente e Drums

`Source::Pads`: no callback, `PadBank` (FX Pads: fontes procedurais + um efeito por pad) e `DrumEngine` somam na saída, que passa por `FxChain::processMaster` (volume, limitador, medidores). Não há captura, foco de áudio nem MediaSession: o Android mixa o FX Studio com o Spotify na mesma saída.

`DrumEngine` (blocos de até 256 amostras): vozes (pool de 32, polifonia por pad, choke) → buffer do pad → cadeia do pad (3 slots) → volume/pan → barramento do grupo (7, 2 slots) → master dos Drums (4 slots) + envios de reverb/delay (no BPM) → saída.
- **Eventos** (toque, release, stop, performance) entram por um anel lock-free (produtores serializados por um mutex que a thread de áudio nunca toma), com **carimbo de tempo**: toques com mais de 250 ms ao serem lidos são descartados, para nunca soarem atrasados. A fila é esvaziada a cada `prepare()`.
- **Agendador** na thread de áudio, com offset de amostra: passos do sequenciador, swing, humanização, rolos, fills, efeitos rítmicos e Repeat. Cada evento tem **origem** (toque, sequência, performance): o STOP da sequência cancela o que ela agendou. Trocar o som ou o modo de um pad cancela seu Repeat e seus eventos pendentes; `resetPadStates` faz isso para todos quando o layout do kit muda.
- **Instâncias de efeito e samples** são criadas fora da thread de áudio e entregues por ponteiros atômicos; as substituídas voltam por um anel de descarte e são liberadas por `collect()`. O callback não aloca, não libera e não trava.
- Detalhes funcionais em [`DRUMS.md`](DRUMS.md).

## DJ Mode

`Source::Dj` (saída exclusiva quando disponível): `DjEngine::renderAdd` → `FxChain::processMaster` (limitador, medidores). O DJ Mode é exclusivo: pede `AUDIOFOCUS_GAIN` (o Spotify pausa) e não renderiza Pads/Drums.

- **Faixas** (`DjTrack`): decodificadas uma vez (`MediaCodecTrackDecoder`, thread de IO) para um arquivo PCM 16-bit estéreo mapeado com `mmap`. O escritor publica `available` com release/acquire, então o deck toca enquanto a decodificação continua. Contagem de referências intrusiva: o decodificador e o deck têm uma referência cada; a thread de áudio nunca libera a última (vai para o anel de descarte, liberada em `collect()`). Decodificação em andamento grava `<chave>.<n>.part` e renomeia ao terminar, então dois decks nunca escrevem o mesmo arquivo. Cue/hot cues salvos viajam com a faixa (`setMarks`) e são aplicados quando o deck a instala.
- **Deck**: leitura com interpolação cúbica (Hermite) a velocidade variável; play/pausa com rampa de 4 ms; saltos (cue, hot cue, loop, beat jump, busca) com crossfade de 3 ms; jog: no prato um seguidor de alvo (scratch), na borda um pitch bend que decai; strip: trim → EQ isolador LR4 250 Hz/2,5 kHz (compensado por passa-tudo, corte < −0,99) → DJ Filter do rack → 2 slots de FX → fader quadrático → VU.
- **Mixer**: crossfader suave/linear/corte com assign A/THRU/B → 2 slots de FX master → volume master.
- **Controle**: parâmetros são atômicos; comandos de transporte entram em um anel com carimbo de tempo (descartados após 250 ms, exceto os que silenciam). `DjController` decide set/salto dos hot cues, copia as marcas do motor para a biblioteca só quando o instantâneo do motor é posterior à ação, e garante que o carregamento mais recente vence (geração por deck).
- **Android**: `DjAudioFocus` (perda temporária pausa e retoma, definitiva pausa, "duck" −12 dB), `ACTION_AUDIO_BECOMING_NOISY` pausa, serviço `mediaPlayback` mantém o som em segundo plano. `MainActivity` aplica `SENSOR_LANDSCAPE` + modo imersivo quando `djVisible` e restaura a orientação anterior; `configChanges` evita recriar a Activity na rotação.
- Detalhes funcionais em [`DJ.md`](DJ.md).

## Princípios do motor em tempo real

- **Sem alocação, sem locks e sem bloqueio na thread de áudio.** Toda a memória é alocada em `prepare()`, com o fluxo parado. A UI só escreve `std::atomic` (parâmetros com contador de versão, enable, intensidade, globais). A ordem da cadeia usa seqlock: o callback lê uma cópia consistente ou mantém a anterior.
- **Sem cliques nem zipper noise.** Todo parâmetro sensível passa por um `Smoother` (exponencial, com proteção contra estagnação de float). Liga/desliga é um crossfade por slot. Efeitos com cauda (delays/reverbs) fazem *spill-over*: ao desligar, a entrada é fechada e a cauda termina naturalmente. Ao religar durante a cauda, o slot é retomado sem reset.
- **Proteção.** A entrada é sanitizada (NaN/Inf → 0). Cada slot verifica a saída e, em caso de NaN ou explosão (saída ≫ entrada), descarta o bloco e reseta o efeito, contando o evento em `nanResets`. Há limitador de pico na saída (teto −0,26 dBFS, ataque instantâneo, release de 150 ms), clamp final, indicador de clipping e redução de ganho.
- **Denormais.** Flush-to-zero no callback (FPCR.FZ no ARM64, MXCSR no x86) e `flushDenorm` nos laços de realimentação.
- **Sem `-ffast-math`.** Ele permitiria ao compilador remover os testes de NaN.
- **Bateria.** Efeitos desligados não processam nada. Com bypass total, a cadeia fica ociosa. A UI só consulta o status a 14 Hz quando está visível (1,6 Hz em segundo plano). LEDs só animam quando estão pulsando.

## Slot (intensidade, cauda e paralelo)

Para cada slot ativo: `y = seco + w·(fx(seco·g) − seco·g)`, onde `w` é a intensidade suavizada e `g` é a porta de entrada, que fecha ao desligar efeitos com cauda.
Saída global: `out = (seco + (cadeia − seco)·mix·(1−bypass) − paralelo·seco)·master`. No **modo paralelo**, sai apenas o que a cadeia acrescenta. É o que permite echo/reverb por cima do original que continua tocando (Modo A).

## Extensibilidade: adicionar um efeito

1. Escreva a classe em `dsp/effects/*.cpp`, derivando de `fx::Effect`: `prepare`, `reset`, `update`, `process`.
2. Declare a fábrica em `Effects.h` e adicione **uma** entrada em `EffectRegistry.cpp` (id, nome, categoria, descrição, parâmetros).
3. Pronto: a UI é gerada a partir do catálogo JSON exposto por JNI, com knobs, busca, presets e matriz de compatibilidade. Rode `native-tests` para regenerar `catalog.json` e validar o novo efeito automaticamente (estabilidade, NaN, 4 taxas de amostragem, automação).

## Fluxo de captura (Modos A/B)

`MediaProjection` (consentimento; no Android 14+ é forçada a "tela inteira") → `AudioRecord` com `AudioPlaybackCaptureConfiguration` (MEDIA/GAME/UNKNOWN, `excludeUid(próprio app)`), 48 kHz, PCM16 estéreo, blocos de 10 ms → `nativePushCapture` com timestamp (`AudioTimestamp`, MONOTONIC) → `SpscRing` (1 s) → callback Oboe. O controle de deriva descarta excesso acima de max(3 callbacks, 30 ms). O atraso interno da cópia é estimado pelos timestamps de captura e de callback.

## Modo Direto (C)

`DirectFxEngine` cria, na sessão anunciada: `DynamicsProcessing` (pré-EQ de 24 bandas log 30 Hz–20 kHz, com o ganho de cada banda calculado pela resposta do filtro desejado; limitador; ganho de entrada por canal para tremolo/auto-pan), `EnvironmentalReverb` (fallback `PresetReverb`), `BassBoost`, `Virtualizer` e `LoudnessEnhancer`, com prioridade 100. A perda de controle para outro app é registrada. A modulação roda a ~30 Hz numa coroutine, enviando só as bandas que mudaram mais de 0,75 dB.

## Validação (LabEngine)

- `MicRecorder`: microfone (`UNPROCESSED` se suportado, para evitar AGC), com timestamp do primeiro frame.
- Duplicação: **GCC-PHAT** (nativo, FFT; decimação para 8 kHz) entre o *tap* da captura e o microfone. Cada pico significativo (SNR ≥ 6) é uma versão da música chegando à JBL. O atraso absoluto vem do alinhamento dos timestamps.
- Latência: cliques de 2 kHz injetados na saída pós-cadeia; onsets detectados no microfone.
- Efeito audível: razão de energia 2–8 kHz / 150–600 Hz com e sem Low Pass, robusta ao AGC.
- `VerdictRules`: aplica os 5 critérios da especificação (testado).

## Pastas

```
app/src/main/cpp/dsp/        motor DSP portátil (compila no host para testes)
app/src/main/cpp/android/    Oboe + JNI
app/src/main/java/.../       engine · audio · sessionfx · state · validation · ui
app/src/test/                testes JVM + renderização da UI (Robolectric)
app/src/androidTest/         testes no aparelho
native-tests/                suíte C++ do DSP (host)
docs/                        esta documentação
entregas/                    APKs
```
