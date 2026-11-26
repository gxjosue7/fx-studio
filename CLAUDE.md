# FX Studio — memória do projeto (para o Claude)

App Android (Kotlin + Jetpack Compose + C++/Oboe + JNI). Repositório: https://github.com/gxjosue7/fx-studio, branch **main**. Dono: Josué (perfil desenvolvedor). **Responder em pt-BR**, tom calmo e objetivo, explicando o porquê. Não mexer no repositório `gxjosue7/gxjosue7`.

## Regras permanentes
- Trabalhar direto na `main` (sem branch separada). Push **sempre ao finalizar** (autorizado). Releases/APKs podem ser distribuídos.
- Nunca remover funcionalidades existentes; não trocar tecnologias importantes sem avaliar impacto.
- **Nunca versionar** `entregas/assinatura/` nem `keystore.properties` (já no .gitignore). Não alterar a chave de assinatura (CN=FX Studio): as releases precisam instalar por cima das anteriores.
- Commits terminam com as linhas de coautoria/sessão que o ambiente indicar; sem identificadores de modelo no código ou nos commits.
- Nunca afirmar validação física que não ocorreu: separar **automático (computador)** de **físico (Redmi Note 13 4G + JBL/Spotify)**.
- Versão PC na mesma pasta `entregas/`, nome + "pc" (`FX-Studio-pc.msi`, `FX-Studio-pc-portatil.zip`), gerada pelo workflow do Windows com bytes/SHA-256 no LEIA-ME.
- Entregar sempre os APKs (release e debug) em `entregas/` + `LEIA-ME.md` com bytes e SHA-256 (o usuário já ficou chateado quando não vieram).
- Sem conteúdo protegido de terceiros no repositório (sons, músicas): só conteúdo original ou com licença.
- **BIBLIOTECA DE SONS = SAMPLES REAIS (decisão de 2026-11-26).** A biblioteca atual (187 sons dos packs, 74 Sound FX, 45 instrumentos dos Drums, FX Pads) é **100% sintetizada e foi considerada insuficiente**. **Não criar mais sons simulados/sintetizados para preencher a biblioteca**; incorporar **samples reais** (WAV/FLAC/OGG) de bibliotecas gratuitas **com licença que permita incorporar e redistribuir dentro do app** (prioridade **CC0**; CC BY só com tela de créditos; nada de NC/ND, "royalty-free só dentro de músicas", Mixkit/Pixabay/Looperman sem autorização). Sem origem/licença comprovada = "desconhecida" = não usar. Registrar fonte, autor, URL e licença por arquivo. Detalhes, fontes avaliadas, critérios e plano em **`docs/SONS.md`** (topo). Baixar da Freesound/Sonniss exige conta do Josué: usar Chrome Tools logado ou download manual dele; nunca burlar login; a API da Freesound é só não comercial.

## Estado (versão 1.7.1)
- **Modo Independente** (FX Pads, Drum Pads, Drum Machine, kits), **Processar** (rack de 60 efeitos), **Presets**, **Direto**, **Validação** (Laboratório I, D, A, B, C, J).
- **DJ Mode** (aba DJ, paisagem, tela cheia): 2 decks, BPM/grade automáticos, SYNC, QUANTIZE, ROLL/REV com slip, efeitos por deck e master, sampler (DrumEngine), gravação WAV, **key lock (WSOLA próprio)**, scratch com anti-alias.
- **1.4.0**: pré-escuta (PFL por canal, SPLIT L/R, USB 4 canais), MIDI (USB/BLE, LEARN, soft takeover), tom Camelot + pré-análise da biblioteca (pausa com deck tocando), aba **Estúdio** (SONS: 11 packs originais gerados pelo app; REMIX: 4 stems por DSP, MUTE/SOLO, FX por stem, tempo + key lock, troca de bateria), DJ › LOOPS (4 loops no relógio do deck), Validação › J › Autoteste 1.4.
- **1.4.1**: FX pads configuráveis por deck (SHIFT + pad FX; `DjState.quickFx`; MIDI FX_PAD).
- **1.5.0**: DJ FX e Sound FX (`docs/DJ_FX.md`): pads **PERF** (28 efeitos: brakes, spins, rewinds, pitch, echo out, gate, sweeps; `DjPerformance`, `DjEngine::motionStep`, comando `kPerf`) e **SFX** (sampler de 16 pads `SfxPlayer`, 74 sons sintetizados `SfxFactory`, bancos `SfxController`/`sfx.json`), painéis SOUND FX e PERFORMANCE, MIDI.
- **1.5.1**: Remix corrigido — separação automática ao abrir a faixa, canais Vocal/Bateria/Baixo bloqueados com aviso até os stems ficarem prontos, separador HPSS em dois estágios + planura espectral (voz removida 0,6 → 5,3 dB no teste realista); stems em pasta `v2`. Ver `docs/REMIX.md`.
- **1.5.2**: corrige o fechamento ao abrir (NPE no `AppGraph`: lambda lia `status` declarado depois; `sfx.pushAll()` agora roda no `init`). Lição: no `AppGraph`, propriedade lida por lambda chamada na construção tem de ser declarada ANTES; teste `startupLoadsTheSoundFxBankWithoutCrashing`.
- **Assinatura (atualizado em 1.7.1):** a chave em uso é a debug gerada no ambiente de 2026-11-26, certificado SHA-256 **4d8401e6…** (APKs 1.7.0 e 1.7.1 instalados pelo Josué): **todo APK novo tem de usar ESSA chave** para instalar por cima (`apksigner verify --print-certs` confere). Ela só existe em `~/.android/debug.keystore` do ambiente (o Android Gradle a cria sozinho se faltar, com chave NOVA): num ambiente recriado a atualização por cima quebra. Guardar a chave fora do ambiente está pendente de decisão do Josué (o commit da keystore no repositório foi barrado pela segurança e contraria a regra de não versionar). Histórico: a keystore original CN=FX Studio nunca foi encontrada e a chave debug anterior (19a97603…) também se perdeu.
- (histórico) A keystore CN=FX Studio não existe no ambiente nem no Git. Desde 1.4.1 a release é assinada com a chave debug do ambiente (fallback do build.gradle quando falta `keystore.properties`), certificado SHA-256 19a97603…: NUNCA entregar APK sem assinatura. Criar chave nova foi bloqueado (regra de não trocar a chave).
- **Biblioteca** dentro do DJ Mode e na aba **Biblioteca**: pastas próprias, renomear, mover (menu ou segurar+arrastar), filtro TODOS/PASTAS/ARQUIVOS, deslizar para a direita = carregar no deck que não está tocando.

## Redesign visual 1.7.0 — controladora de DJ (decisão de 2026-11-26)
- **Direção:** a FX Studio deve parecer uma controladora física profissional (Pioneer DDJ): preto/grafite, metal satinado, jog wheels grandes com anel de LEDs e display central, knobs 3D, faders com trilho e escala, pads RGB com relevo, VU em segmentos, laranja (controles) e verde (áudio/reprodução). Sem neon exagerado, sem "cards arredondados" nem botões planos.
- **Execução em duas fases obrigatórias e sequenciais, cada uma com commit próprio e push:** (1) Android/mobile; (2) desktop. Para esta tarefa o Josué mandou trabalhar **na branch da sessão** (`ccr-e9050dec-dbfk0c`) e **não fazer merge na main sem autorização** (isso vale no lugar da regra "direto na main" para o redesign).
- **Fase 2 (desktop) — feita:** o `DjScreen` escala o controlador inteiro por densidade em janelas grandes (`hwScale`: 1× abaixo de 1000 dp de largura, depois `min(largura/880, altura/420)` até 2,6×), com `LocalHwWide` ligando o acabamento extra (placas DECK A/B e MIXER, TEMPO, escala de dB no VU master, parafusos); cabeçalho do app desktop (`Main.kt`) com teclas de hardware; rótulos de `Canvas` do desktop com busca robusta de fonte (`PlatformUi.labelTypeface`). Testado em 1100×640, 1280×1024, 1360×800, 1920×1080, 2560×1080 e 2560×1440 (`DjScreenshotTest`). Versão do desktop 1.7.0 (workflow publica `desktop-v1.7.0`).
- **Fase 1 (mobile) — feita:** `ui/components/Hardware.kt` (compartilhado com o desktop: `Hw`, `hwPlate`, `hwWell`, `hwKeyFace`, `HwRoundButton`, `HwPad`, `HwKnob`, `drawFader*`, `HwMeter`, `hwJogBase`/`drawJogLive`, `LocalHwWide`), `DjScreen.kt` reescrito visualmente (jog, display, transporte, pads, mixer, faders, VU, teclas), `Controls.kt`/`Theme.kt`/`AppRoot.kt` (paleta grafite + `Fx.Orange`, `Knob`, `GlowButton`, `Panel`). Detalhes em `docs/DJ.md` (seção 1.7.0).
- **Regras do redesign:** só visual; nunca alterar o motor para fazer efeito visual; nunca criar controle que não funciona nem inventar nível/estado: LEDs, VU, anel do jog e pads leem o estado real; componentes reutilizáveis em `Hardware.kt`; o que o celular e o desktop desenham é o MESMO código (desktop compila `DjScreen.kt` e `components/**`).
- **Verificação visual no computador:** `./gradlew -p desktop test --tests '*DjScreenshotTest*'` gera PNGs em `desktop/build/screenshots/` (precisa da `libfxstudio.so` Linux em `desktop/resources/linux-x64/`, ignorada no Git: `cmake -G Ninja -S desktop/native -B <dir> -DJNI_INCLUDE=$JAVA_HOME/include -DJNI_INCLUDE_MD=$JAVA_HOME/include/linux`). Isso não substitui ver no Redmi.
- **1.7.1 (ajustes do Josué após testar no celular):** bancos de pads do deck = HOT · LOOP · FX · SMPL · PERF · SFX · **MEUS** (ROLL e JUMP removidos; **REV** agora é o pad 8 do FX, `DjFx.REV`; **MEUS** = 8 pads livres por deck, vazios, `DjState.customPads`, entradas = id de efeito, `rev` ou `perf:<id>`); FX pads piscam RGB só com o efeito realmente rodando (`fxPadBlinking`, `HwPad(rgbBlink)`); volume: `SfxFactory::matchLoudness` (limitador look-ahead), SFX master padrão 0 dB (`SfxBankState.levelsMigrated`), níveis de Noise Sweep / Vinyl / caudas em `DjPerformance.cpp`. Detalhes em `docs/DJ.md` (seção 1.7.1).
- **Comportamentos corrigidos junto:** SHIFT virou trava (toque liga/desliga); efeitos PERF que param o deck (brakes, Turntable Stop, spinbacks, Reverse Spin, Start/Stop, *Out*): segundo toque durante o efeito cancela e, depois da parada, religa (`DjEngine::startPerf`, `lastStopId`; teste nativo "perf: second press…"); scroll da biblioteca do DJ não trava mais com deriva diagonal (`rowIntent` em `DjLibraryScreen.kt`).
- Ambiente (nuvem) já preparado nesta sessão: SDK em `/opt/android-sdk` (`local.properties` com `sdk.dir`, ignorado no Git); o Robolectric/Maven dá 429 às vezes: repetir.

## Desktop Windows (1.6.0 → 1.7.0 com o redesign)
- `desktop/`: build Gradle separado (Compose Multiplatform 1.9.3) que compila as MESMAS telas/controladores do celular (DJ, Biblioteca, Estúdio) + arquivos de plataforma em `desktop/src/main/kotlin` (AppGraph, PlatformUi, DesktopAudio, DesktopMidi, Main). Ganchos de plataforma compartilhados: `ui/PlatformUi.kt` (Android e desktop com as mesmas declarações).
- Nativo: `desktop/native` (miniaudio/WASAPI no lugar do Oboe, mesma interface do `FxEngine`); DLL cruzada com MinGW (`cmake -DCMAKE_TOOLCHAIN_FILE=mingw-toolchain.cmake`), copiada para `desktop/resources/windows-x64/fxstudio.dll` (versionada). Linux `.so` só para testes locais.
- Testes: `./gradlew -p desktop test` (motor real, `FXSTUDIO_NULL_AUDIO=1`). Instalador: workflow `.github/workflows/desktop-windows.yml` (MSI + zip, release `desktop-v1.6.0`).
- Windows: `File.renameTo` não sobrescreve → usar `moveReplacing`; caminhos UTF-8 → `FileUtf8.h`.
- Pendente: validar o workflow no GitHub, teste físico no PC, APKs não regerados (mudanças Android só de refatoração).

## Mapa do código
- `app/src/main/cpp/dsp/`: `DjEngine` (decks, mixer, EQ, FX, sync), `DjAnalysis` (BPM/grade), `KeyLock` (WSOLA), `MixRecorder`, `DjSelfTest`, `DjKey` (tom), `OutputLayout` (cue), `LoopPlayer`, `SoundFactory`, `StemSeparator`, `RemixEngine`, `StudioIo`, `StudioSelfTest`, `DjPerformance`, `SfxPlayer`, `SfxFactory`; `DrumEngine`, 60 efeitos. `android/FxEngine` (Oboe, fontes, callback). JNI em `JniBridge.cpp`.
- `state/`: `DjController` (biblioteca, decks, análise, sync, FX, sampler, pastas), `DjModels` (`DjState`, `DjLibrary` helpers puros), `DjStore` (dj.json, salva fora da thread de UI), `DjFx`, `DjRecorder`.
- `midi/` (parser, mapper/LEARN, `MidiController`, `AndroidMidi`), `studio/` (`SoundPacks`, `SoundLibrary`, `SfxBanks`, `RemixController`, `AndroidStudio`), `state/DjPerf.kt`, `state/DjCue.kt`.
- `ui/`: `StudioScreen` (aba Estúdio), `DjCueMidiPanels`, `DjSfxPanels`, `DjScreen`, `DjPanels`, `DjLibraryScreen` (painel único), `LibraryScreen` (aba), `LabScreen`, `AppRoot` (`Tab`).
- `validation/`: Laboratório (`LabEngine`, `DjLab`, `VerdictRules`).
- Docs: `docs/SONS.md` (**biblioteca de sons: auditoria, direção, licenças**), `docs/DJ.md`, `ARCHITECTURE.md`, `TESTING.md`, `VALIDACAO_REDMI.md`, `README.md`, `entregas/LEIA-ME.md`, `docs/PROXIMA_SESSAO.md` (pendências e prompt da próxima sessão).

## Regras de áudio em tempo real (não quebrar)
- Callback de áudio sem alocação, trava ou syscall. Comunicação por atômicos e anéis com timestamp (eventos velhos >250 ms são descartados, exceto "soltar": pause, cue, jog, roll, reverse). Liberação de memória pelo anel de retire, fora do callback.
- Pior callback do key lock: ~125 µs/deck no computador; no aparelho só vale após o autoteste do modo J.

## Como testar
- Nativo: `cd native-tests && cmake -S . -B build && cmake --build build -j4 && build/dsp_tests` (filtro `FX_ONLY="nome"`). Atual: ~5040 verificações.
- JVM/Robolectric: `./gradlew --offline -q :app:testDebugUnitTest` (rodar em segundo plano: passa do limite de 600 s em primeiro plano). Atual: 171 testes. Ambiente novo: instalar SDK/NDK (cmdline-tools → platforms;android-36, build-tools;36.0.0, ndk;27.3.13750724, cmake;3.22.1), `local.properties` com `sdk.dir`, primeiro build online (Maven Central dá 429 às vezes: repetir); o Robolectric baixa `android-all-instrumented` (~200 MB) para `~/.m2`.
- Teste de UI com corrotina que volta para a Main (Robolectric com looper pausado): usar `pumpUntil` (StudioUiTest.kt), não `compose.waitUntil`.
- Lições: `AlertDialog` com `BasicTextField` no slot de texto trava o Robolectric/Compose (medição intrínseca): usar `Dialog` próprio. No teste de UI, não usar `runBlocking` na main nem `withContext(Main)` no DjLab.
- Build: `./gradlew :app:assembleRelease :app:assembleDebug` (sem `-PunsignedRelease`: assina); conferir o certificado do APK com `apksigner verify --print-certs`.

## Biblioteca de sons: realidade atual (auditoria 2026-11-26)
- **0 arquivos de áudio no repositório**; tudo é gerado por código C++ (`SoundFactory`, `SfxFactory`, `DrumSynth`, `Sources`). Nenhum sample de terceiros; nenhum sample real distribuído. Sem permissão INTERNET (offline). Sem Web Audio (app nativo).
- `PackManifest` (`SoundPacks.kt`, exige licença) **só é usado em testes**: falta o instalador de packs OFFICIAL, o diretório `assets/samplepacks`, metadados de licença por som e tela de créditos. Limites de importação inconsistentes (Drums 10 s/16 slots × Estúdio/SFX 60 s).
- Próxima etapa: curadoria de samples reais (Freesound CC0 etc.) conforme `docs/SONS.md` §4–§7.

## Pendências
Ver `docs/PROXIMA_SESSAO.md` (validação física da 1.3 e 1.4, assinatura da release, backend de IA para stems).
