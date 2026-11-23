# FX Studio — memória do projeto (para o Claude)

App Android (Kotlin + Jetpack Compose + C++/Oboe + JNI). Repositório: https://github.com/gxjosue7/fx-studio, branch **main**. Dono: Josué (perfil desenvolvedor). **Responder em pt-BR**, tom calmo e objetivo, explicando o porquê. Não mexer no repositório `gxjosue7/gxjosue7`.

## Regras permanentes
- Trabalhar direto na `main` (sem branch separada). Push **sempre ao finalizar** (autorizado). Releases/APKs podem ser distribuídos.
- Nunca remover funcionalidades existentes; não trocar tecnologias importantes sem avaliar impacto.
- **Nunca versionar** `entregas/assinatura/` nem `keystore.properties` (já no .gitignore). Não alterar a chave de assinatura (CN=FX Studio): as releases precisam instalar por cima das anteriores.
- Commits terminam com as linhas de coautoria/sessão que o ambiente indicar; sem identificadores de modelo no código ou nos commits.
- Nunca afirmar validação física que não ocorreu: separar **automático (computador)** de **físico (Redmi Note 13 4G + JBL/Spotify)**.
- Entregar sempre os APKs (release e debug) em `entregas/` + `LEIA-ME.md` com bytes e SHA-256 (o usuário já ficou chateado quando não vieram).
- Sem conteúdo protegido de terceiros no repositório (sons, músicas): só conteúdo original ou com licença.

## Estado (versão 1.3.0)
- **Modo Independente** (FX Pads, Drum Pads, Drum Machine, kits), **Processar** (rack de 60 efeitos), **Presets**, **Direto**, **Validação** (Laboratório I, D, A, B, C, J).
- **DJ Mode** (aba DJ, paisagem, tela cheia): 2 decks, BPM/grade automáticos, SYNC, QUANTIZE, ROLL/REV com slip, efeitos por deck e master, sampler (DrumEngine), gravação WAV, **key lock (WSOLA próprio)**, scratch com anti-alias.
- **Biblioteca** dentro do DJ Mode e na aba **Biblioteca**: pastas próprias, renomear, mover (menu ou segurar+arrastar), filtro TODOS/PASTAS/ARQUIVOS, deslizar para a direita = carregar no deck que não está tocando.

## Mapa do código
- `app/src/main/cpp/dsp/`: `DjEngine` (decks, mixer, EQ, FX, sync), `DjAnalysis` (BPM/grade), `KeyLock` (WSOLA), `MixRecorder`, `DjSelfTest`; `DrumEngine`, 60 efeitos. `android/FxEngine` (Oboe, fontes, callback). JNI em `JniBridge.cpp`.
- `state/`: `DjController` (biblioteca, decks, análise, sync, FX, sampler, pastas), `DjModels` (`DjState`, `DjLibrary` helpers puros), `DjStore` (dj.json, salva fora da thread de UI), `DjFx`, `DjRecorder`.
- `ui/`: `DjScreen`, `DjPanels`, `DjLibraryScreen` (painel único), `LibraryScreen` (aba), `LabScreen`, `AppRoot` (`Tab`).
- `validation/`: Laboratório (`LabEngine`, `DjLab`, `VerdictRules`).
- Docs: `docs/DJ.md`, `ARCHITECTURE.md`, `TESTING.md`, `VALIDACAO_REDMI.md`, `README.md`, `entregas/LEIA-ME.md`, `docs/PROXIMA_SESSAO.md` (pendências e prompt da próxima sessão).

## Regras de áudio em tempo real (não quebrar)
- Callback de áudio sem alocação, trava ou syscall. Comunicação por atômicos e anéis com timestamp (eventos velhos >250 ms são descartados, exceto "soltar": pause, cue, jog, roll, reverse). Liberação de memória pelo anel de retire, fora do callback.
- Pior callback do key lock: ~125 µs/deck no computador; no aparelho só vale após o autoteste do modo J.

## Como testar
- Nativo: `cd native-tests && cmake -S . -B build && cmake --build build -j4 && build/dsp_tests` (filtro `FX_ONLY="nome"`). Atual: 4839 verificações.
- JVM/Robolectric: `./gradlew --offline -q :app:testDebugUnitTest` (rodar em segundo plano: passa do limite de 600 s em primeiro plano). Atual: ver `docs/TESTING.md`.
- Lições: `AlertDialog` com `BasicTextField` no slot de texto trava o Robolectric/Compose (medição intrínseca): usar `Dialog` próprio. No teste de UI, não usar `runBlocking` na main nem `withContext(Main)` no DjLab.
- Build: `./gradlew --offline :app:assembleRelease :app:assembleDebug`; conferir o certificado do APK com `apksigner verify --print-certs`.

## Pendências (resto do plano)
Ver `docs/PROXIMA_SESSAO.md`: pré-escuta (split cue/USB), MIDI/USB, detecção de tom + pré-análise da biblioteca, biblioteca de sons (packs originais), Remix Studio (4 stems).
