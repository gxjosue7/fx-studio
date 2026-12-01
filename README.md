# FX Studio

> ## ⚠️ Projeto 100% *vibecodado* / 100% vibe-coded
>
> **Todo o código deste repositório foi escrito por inteligência artificial (Claude Code, da Anthropic)** a partir de instruções do autor, que idealiza, pede os ajustes e testa no aparelho. **Não houve revisão linha a linha por um humano.** Pode haver bugs, e partes foram testadas só no computador (os relatórios dizem o que foi validado no celular e o que não foi). Use por sua conta e risco; leia o código antes de confiar nele.
>
> *All the code in this repository was written by AI (Claude Code by Anthropic) from the author's instructions; the author designs, requests changes and tests on a real device. It has not been reviewed line by line by a human. Use at your own risk.*
>
> Licença: [MIT](LICENSE) · Avisos de terceiros: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) · Downloads (APK e MSI): **página do projeto** (GitHub Pages, pasta `site/`) e página de **Releases**.

Processador de efeitos de áudio em tempo real para Android (Kotlin + Jetpack Compose + C++/Oboe), com **60 efeitos DSP reais**, controle individual, combinação simultânea em cadeia configurável, modos **Toggle/Hold**, presets e um **laboratório de validação** para medir no aparelho o que realmente chega à caixa Bluetooth.

O **Modo Independente** (padrão) toca os sons do próprio FX Studio por cima de qualquer música, pela mesma saída: **FX Pads** (fontes sintetizadas + efeitos), **Drum Pads** (45 instrumentos sintetizados), **Drum Machine** (sequenciador de 16/32 passos) e **Kits** (12 de gênero + todos os instrumentos), com **22 Drum FX** e efeitos rítmicos. Não captura nem altera o Spotify. Ver [`docs/DRUMS.md`](docs/DRUMS.md).

O **DJ Mode** (aba **DJ**, em paisagem) tem **duas decks independentes** com músicas do celular, **BPM automático com grade de batidas**, **SYNC de andamento e fase**, **QUANTIZE**, waveforms, jog wheels (scratch e pitch bend), CUE/hot cues/loops/roll/reverse/beat jump, mixer com TRIM, EQ de 3 bandas com corte total, filtro, faders, VU e crossfader, **efeitos por deck e no master**, **sampler** com os kits dos Drums e **gravação da mixagem em WAV**. Ao entrar, pausa o Spotify (foco de áudio) e continua tocando em segundo plano e com a tela apagada. Na 1.4: **pré-escuta** (🎧 por canal, saída SPLIT ou USB 4 canais), **controladores MIDI** (USB/Bluetooth, LEARN), **tom em Camelot** com pré-análise da biblioteca e **4 loops** de packs presos ao tempo do deck. Ver [`docs/DJ.md`](docs/DJ.md). **1.7.0:** visual de controladora profissional (jog com anel de LEDs e display, knobs 3D, pads RGB, VU) no celular e no desktop (a mesma tela, escalada para a janela).

Na 1.5, o DJ Mode ganhou **pads PERF** (28 efeitos de performance: brakes, backspin, spinback, rewind, echo out, gate, sweeps…) e **pads SFX** (16 sons por cima da música — chicote, sirene, corneta, engatilhar, chamadas, impactos — em bancos FUNK SUBMUNDO, MANDELÃO, FUNK 150, FUNK RAVE e outros, com importação). Ver [`docs/DJ_FX.md`](docs/DJ_FX.md).

A aba **Estúdio** (1.4) tem a **biblioteca de sons** (11 packs originais gerados pelo próprio app: loops, one-shots, baixos, vocal chops, risers, transições) e o **Remix Studio** (separa uma faixa em vocal, bateria, baixo e outros; MUTE/SOLO, efeito por stem, tempo com key lock e **troca de bateria** pela Drum Machine em sincronia). Ver [`docs/SONS.md`](docs/SONS.md) e [`docs/REMIX.md`](docs/REMIX.md). **Direção (2026-11-26):** os sons de fábrica são sintetizados e serão substituídos por samples reais com licença de redistribuição (CC0 primeiro); auditoria e plano em `docs/SONS.md`.

> **Sobre o Spotify, sem rodeios:** o Android não oferece a apps comuns uma forma de colocar DSP próprio *no lugar* do áudio de outro app. O FX Studio implementa as três aproximações legítimas (captura paralela, captura com substituição e efeitos da plataforma na sessão do Spotify) e um protocolo que mede qual delas funciona no seu Redmi com a sua JBL. Detalhes, fontes e critérios em [`docs/SPOTIFY_COMPATIBILITY.md`](docs/SPOTIFY_COMPATIBILITY.md). A validação no aparelho está **pendente**: siga [`docs/VALIDACAO_REDMI.md`](docs/VALIDACAO_REDMI.md).

## Entregas

| Arquivo | Uso |
|---|---|
| `entregas/FX-Studio-release.apk` | Versão otimizada (R8), assinada e instalável. **Recomendada.** |
| `entregas/FX-Studio-debug.apk` | 1.4.0 de depuração, instalável já (chave debug do ambiente: exige desinstalar a versão anterior). |

Detalhes e SHA-256 em [`entregas/LEIA-ME.md`](entregas/LEIA-ME.md).

## Instalação no celular (Redmi / HyperOS)

1. Copie o APK para o celular: cabo USB (pasta *Download*), Google Drive, Telegram/WhatsApp para você mesmo, ou baixe direto do link recebido.
2. No celular, abra o arquivo pelo app **Arquivos** (ou pela notificação de download).
3. Na primeira vez, o HyperOS pede para **permitir a instalação de apps desta fonte**: *Configurações › Permitir desta fonte*. Volte e toque em **Instalar**.
4. Se aparecer o aviso de verificação de segurança da Xiaomi/Google Play Protect, escolha **Instalar mesmo assim**. O app não é da Play Store, por isso o aviso.
5. Abra o **FX Studio** e conceda **Microfone** (necessário para captura e validação) e **Notificações** (serviço de áudio em primeiro plano).

## Uso rápido: Modo Independente e Drums

1. Conecte a JBL e toque música no Spotify.
2. FX Studio → aba **Efeitos** → **MODO INDEPENDENTE** (seções **FX PADS · DRUM PADS · DRUM MACHINE · KITS**).
3. **DRUM PADS**: toque nos pads (o primeiro toque liga a mesa). ⚙ configura o pad. Os botões de roll/fill tocam frases no BPM. **PARAR** silencia tudo.
4. **DRUM MACHINE**: escolha um ritmo pronto ou toque nos passos, ajuste BPM/swing e dê **PLAY**. **REC** grava seus toques nos pads.
5. **KITS**: troque, salve, renomeie, duplique ou restaure kits; ajuste o mixer de grupos, os efeitos e os envios; importe samples.

## Uso rápido: DJ Mode

1. Conecte a JBL. Aba **DJ**: a tela gira para paisagem e o Spotify pausa.
2. **BIBLIOTECA › + ARQUIVOS** ou **+ PASTA** (seletor do Android) e toque em **A** ou **B**. O BPM é detectado no primeiro carregamento (≈ = incerto, ~ = andamento variável).
3. **PLAY** / **CUE**; jog: prato = scratch, borda = acelerar/frear; tempo fader à direita (para baixo = mais rápido). **SYNC** iguala andamento e batidas com o deck **MASTER**; **Q** liga o quantize.
4. Pads: **HOT** (vazio grava, gravado salta; SHIFT apaga), **LOOP**, **ROLL** (segurar; pad 8 = REV), **JUMP**, **FX** (efeitos rápidos) e **SMPL** (sampler).
5. Mixer: TRIM, HI/MID/LOW (todo à esquerda corta), FILTER, faders, SAMPLER, crossfader (curvas). Duplo toque centraliza.
6. **FX · SAMPLER**: efeitos dos decks e do master, sampler (kit, quantize, Drum Machine seguindo o deck), **BPM · GRADE** (TAP, ×2, ÷2, 1 AQUI…) e **GRAVAÇÕES**. **● REC** grava a mixagem.
7. **SAIR** pausa os decks, finaliza a gravação, desliga o motor do DJ e volta para a orientação e a aba anteriores.

## Uso rápido: processar o áudio (Modos A/B/C)

1. Conecte a JBL. Toque música no Spotify.
2. FX Studio → aba **Efeitos** → fonte **Captura** → escolha a saída:
   - **Paralela**: o Spotify continua tocando e o FX Studio adiciona só ecos/reverbs.
   - **Completa**: silencie o Spotify no volume por app do HyperOS e ouça a versão processada.
3. **INICIAR CAPTURA** → autorize ("tela inteira").
4. Toque nos pads para ligar efeitos (vários ao mesmo tempo). O ícone ⚙ abre os parâmetros. Em **HOLD**, o efeito fica ativo só enquanto o dedo estiver pressionado.
5. **BYPASS** e **ALL OFF** ficam sempre no rodapé.
6. Para testar sem outro app, use a fonte **Teste** (sinal interno) ou **Microfone**.
7. Aba **Direto**: efeitos da plataforma na sessão do player (Modo C).
8. Aba **Validação**: protocolos A/B/C, matriz efeito × modo e diagnóstico/benchmark do motor.

## Compilar a partir do código

Requisitos: Android Studio recente (ou só o SDK), **compileSdk 36**, **NDK 27.3.13750724**, **CMake 3.22.1**, JDK 17+.

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/
./gradlew assembleRelease        # usa keystore.properties se existir; senão, assina com a chave debug
./gradlew testDebugUnitTest      # testes JVM + renderização da UI (screenshots em app/build/screenshots)
./gradlew connectedDebugAndroidTest   # no aparelho, via USB
cd native-tests && cmake -S . -B build -G Ninja && ninja -C build && ./build/dsp_tests   # suíte DSP no host
```

Assinatura de release: crie `keystore.properties` na raiz com `storeFile`, `storePassword`, `keyAlias` e `keyPassword`. A chave usada no APK entregue foi gerada para este projeto; guarde-a se quiser publicar atualizações por cima do mesmo app.

## Stack

Kotlin 2.2 · Jetpack Compose (BOM 2025.12) · Material 3 · Coroutines · kotlinx.serialization · C++17 · **Oboe 1.10** (AAudio/OpenSL ES) · JNI · AGP 8.13 · Gradle 8.14 · minSdk 29 (exigido pelo AudioPlaybackCapture) · targetSdk 36.

## Documentação

- [`docs/SPOTIFY_COMPATIBILITY.md`](docs/SPOTIFY_COMPATIBILITY.md): investigação, limitações comprovadas, modos A/B/C e critérios.
- [`docs/VALIDACAO_REDMI.md`](docs/VALIDACAO_REDMI.md): protocolo reproduzível no aparelho e tabela de resultados.
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md): motor em tempo real, threading, cadeia, extensibilidade.
- [`docs/EFFECTS.md`](docs/EFFECTS.md): os 60 efeitos, parâmetros e compatibilidade por modo.
- [`docs/DRUMS.md`](docs/DRUMS.md): Drum Pads, Drum Machine, Kits, Drum FX, persistência e proteção contra disparos involuntários.
- [`CLAUDE.md`](CLAUDE.md) e [`docs/PROXIMA_SESSAO.md`](docs/PROXIMA_SESSAO.md): memória do projeto, regras e pendências.
- [`docs/DJ.md`](docs/DJ.md): DJ Mode (decks, BPM e grade, SYNC e quantize, efeitos, sampler, gravação, foco de áudio, segundo plano, key lock, limitações).
- [`docs/SONS.md`](docs/SONS.md) e [`docs/REMIX.md`](docs/REMIX.md): biblioteca de sons, loops no tempo do deck, separação em stems (estudo Demucs/Spleeter/Open-Unmix) e Remix Studio.
- [`docs/TESTING.md`](docs/TESTING.md): o que foi testado, resultados e o que está pendente.
- [`docs/screenshots/`](docs/screenshots/): telas renderizadas a partir do código real.

## Limitações conhecidas

- **Validação física pendente:** Modo Independente, Drums e DJ Mode foram testados no computador (4953 verificações nativas, 163 testes JVM/UI), mas não no Redmi com Spotify + JBL. Bluetooth, segundo plano, interrupções, CPU real e escuta dependem do aparelho: Laboratório, abas **I**, **D** e **J** (roteiro em `docs/VALIDACAO_REDMI.md`).
- DJ Mode: key lock, pré-escuta, MIDI, tom, loops e Remix testados no computador, ainda sem medição no aparelho (Validação › J › Autoteste 1.4). Pré-escuta separada por Bluetooth não é prometida (o Android não oferece duas saídas confiáveis). Stems por DSP: úteis, mas menos limpos que IA (ver `docs/REMIX.md`).

- Efeitos no áudio do Spotify dependem do modo aprovado no laboratório (ver relatório). No Modo A só funcionam efeitos aditivos. No Modo C só os efeitos da plataforma.
- A latência do Bluetooth (tipicamente 150–250 ms) soma-se a tudo que o FX Studio toca. O laboratório mede o valor real.
- Pitch Shifter/Harmonizer/Octaver usam deslocamento por delay granular: baixa CPU e latência, com artefatos típicos de "harmonizer" em material polifônico. O Robot usa STFT (latência de ~21 ms). A modulação do Modo Direto é em taxa de controle (~30 Hz).
- A captura exige o consentimento do Android a cada sessão (Android 14+) e mostra o indicador de gravação de tela da Xiaomi.
