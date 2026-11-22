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

`Source::Dj` (saída exclusiva quando disponível): `DjEngine::renderAdd` (2 decks + mixer) → `DrumEngine::renderAdd` num buffer próprio (sampler, no relógio de batidas do deck, com ganho em rampa) → `FxChain::processMaster` (limitador, medidores) → `MixRecorder::push` (gravação da saída final). O DJ Mode é exclusivo: pede `AUDIOFOCUS_GAIN` (o Spotify pausa).

- **Faixas** (`DjTrack`): decodificadas uma vez (`MediaCodecTrackDecoder`, IO) para PCM 16-bit estéreo mapeado com `mmap`; `available` publicado com release/acquire (o deck toca enquanto decodifica); contagem de referências (a thread de áudio nunca libera a última); `<chave>.<n>.part` renomeado ao terminar; cue/hot cues salvos viajam com a faixa (`setMarks`).
- **Análise** (`DjAnalysis`, IO, logo após decodificar): envelope de ataques em 3 bandas (~5,8 ms), candidatos por autocorrelação com prior, escolha pela coerência de fase na faixa inteira (precisão de 0,01 BPM), oitava pela paridade de bumbo/caixa, fase pelos picos de ataque, downbeat pelo bumbo/contratempo, BPM local a cada 20 s (andamento variável), confiança. Guardada por faixa (`analysisVersion`); manual/grade editada nunca é sobrescrita.
- **Deck**: interpolação cúbica a velocidade variável (no scratch acima de 1,25×, média em janela proporcional à velocidade contra aliasing); rampa de 4 ms no play/pausa; crossfade de 3 ms em saltos; jog (seguidor de alvo no prato, pitch bend na borda); strip trim → EQ isolador LR4 → DJ Filter → 2 slots de FX (tempo do deck) → fader quadrático → VU.
- **Grade, SYNC e QUANTIZE** (thread de áudio, por bloco): `kBpm`/`kFirstBeat` por deck; o seguidor usa o andamento do master (×½/×1/×2) e trava a fase — ajuste com crossfade quando liga/após PLAY/salto, depois correção de velocidade limitada a ±4 % (constante de ~0,4 s). Quantize: hot cue/cue/loop in no tempo mais próximo, loop out em tempos inteiros, auto loop/roll no tempo ou divisão, salto para hot cue preservando a fase. Roll e reverse com **slip** (posição fantasma que segue a música).
- **Relógio de batidas**: no início de cada callback o `DjEngine` publica a posição em tempos do master (ou do deck que toca) e tempos por quadro; o `DrumEngine` o usa para atrasar toques de pads até a próxima divisão (quantize, só pads one-shot) e para alinhar a Drum Machine (passo seguinte = próxima semicolcheia do deck; passo 0 no compasso).
- **Mixer**: crossfader suave/linear/corte com assign A/THRU/B → 2 slots de FX master (tempo do master do SYNC) → volume master.
- **Gravação** (`MixRecorder`): a thread de áudio copia a saída final para um anel SPSC (4 s); uma thread escritora converte para 16-bit com dither TPDF e grava WAV; cabeçalho atualizado a cada 1 s; anel cheio = amostras descartadas e contadas; erro de escrita (ENOSPC) encerra com o arquivo válido até ali.
- **Controle**: parâmetros atômicos; comandos com carimbo de tempo (descartados após 250 ms, exceto as solturas: pausa, CUE solto, jog solto, fim de roll, fim de reverse). `DjController`: biblioteca, carregamento (o mais recente vence), análise, grade, sync/master, quantize, efeitos (catálogo `DjFx`, BPM SYNC de parâmetros em ms/Hz), sampler, foco, histórico, marcas. `DjRecorder`: arquivos e erros. `DjStore`: JSON fora da thread de UI.
- **Autoteste** (`DjSelfTest`): motor privado offline — análise, posição, sync, EQ, crossfader, 22 efeitos em deck/master, sampler, gravação e CPU; o mesmo código roda na suíte do computador e no celular (modo J).
- **Android**: `DjAudioFocus` (temporária pausa e retoma, definitiva pausa, duck −12 dB, eventos registrados para o modo J), `ACTION_AUDIO_BECOMING_NOISY` pausa, serviço `mediaPlayback`; ao sair da fonte DJ a gravação é finalizada, os decks pausam e o foco é devolvido. `SENSOR_LANDSCAPE` + modo imersivo com a orientação anterior restaurada; `configChanges` evita recriar a Activity. Gravações compartilhadas por `FileProvider` e copiadas para Música pela `MediaStore`.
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
