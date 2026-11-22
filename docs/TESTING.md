# Testes: o que foi executado e o que está pendente

| Camada | Onde roda | Status | Resultado |
|---|---|---|---|
| Suíte DSP C++ (`native-tests/`): 60 efeitos, pads, 45 instrumentos, Drum Machine, Drum FX, disparos involuntários, DJ engine | Host Linux x86-64 | ✅ executada | **4657 verificações, 0 falhas** |
| Testes JVM de estado/presets/regras/Drums/DJ (`app/src/test`) | JVM | ✅ executados | **104/104 aprovados** |
| Renderização da UI com Robolectric (gráficos nativos), incluindo gestos | JVM | ✅ executados | telas renderizadas em `app/build/screenshots/` |
| Compilação do APK debug (NDK, 3 ABIs) | Gradle | ✅ | gerado; 20 funções JNI de Drums exportadas |
| Testes instrumentados (`app/src/androidTest`) | **Aparelho** | ⏳ pendente | compilam; precisam do Redmi via USB |
| Modos I e D (Modo Independente / Drums) com Spotify + JBL | **Aparelho + JBL** | ⏳ pendente | protocolo em `VALIDACAO_REDMI.md` (aba Validação › I e D) |
| DJ Mode com JBL (foco de áudio, segundo plano, interrupções, CPU, latência) | **Aparelho + JBL** | ⏳ pendente | roteiro em `VALIDACAO_REDMI.md` (seção DJ) |
| Modos A/B/C (processar o áudio do Spotify) | **Aparelho + JBL** | ⏳ pendente | idem |

Não há emulador neste ambiente (sem KVM). Nenhum resultado de aparelho foi simulado.

## DJ Mode

**Motor (host, `native-tests/dj_tests.inc`, 13 grupos):** posição exata a 44,1/48/96 kHz e precisão do pitch; independência bit a bit dos decks e curvas do crossfader; transporte, cue, hot cues, loops e beat jump sem cliques; EQ plano (±0,3 dB) e cortes (> 40 dB; médio > 30 dB), trim/fader/filtro; scratch, nudge e busca no jog; carregamento progressivo, buffering e fim da faixa; comandos velhos descartados e pausa geral; FX por deck sincronizados ao BPM do deck; concorrência; marcas salvas aplicadas ao instalar a faixa (inclusive com o motor parado). CPU: 2 decks + EQ + filtro + 4 FX de deck + 2 FX master a ~65× tempo real no host.

**Controlador (JVM, `DjTests`, 23 testes, motor/decodificador/biblioteca falsos):** carregamento progressivo (deck recebe a faixa antes do fim da decodificação) e depois do cache; o carregamento mais recente vence e libera o anterior; deck tocando não é trocado sem confirmação; erro de decodificação/acesso; hot cues e cue persistidos e devolvidos ao motor no próximo carregamento; marcas de uma faixa nunca vão para a seguinte; PLAY durante a partida do motor é entregue uma vez (e descartado se velho); nada toca sem foco ou sem faixa; política de foco (temporária retoma só quem tocava, definitiva não retoma, duck −12 dB); fone desconectado pausa; jog; mixer chega ao motor e persiste; TAP grava o BPM sem o pitch; importação de arquivos/pasta sem duplicatas e remoção (libera permissões); restauração dos decks pausados; busca/ordenação; PCM/waveform; cache (LRU) e JSON.

**Tela real (Robolectric, `DjUiTest`, 6 testes, paisagem 873×393 dp):** entrar inicia o motor mas não toca; PLAY/CUE no toque, jog (prato = scratch com toque/soltura, borda = sem toque), pad de hot cue, fader de canal, crossfader, tempo fader (para baixo = mais rápido) e knob de EQ chegam ao motor; biblioteca carrega no deck escolhido; **toques no painel da biblioteca não atravessam para os decks**; SAIR pausa, desliga o motor e devolve a aba anterior; screenshots `30-dj-mode` e `31-dj-biblioteca`.

Bug encontrado por estes testes e corrigido antes de chegar ao aparelho: com a biblioteca vazia (ou na aba Pastas), toques no painel atravessavam para os controles de baixo (gravavam hot cue, davam PLAY, mexiam no jog). O teste falha sem a correção.

## Drums: os 14 testes obrigatórios

| # | Teste | Automatizado (host/JVM) | Depende do Redmi + Spotify + JBL |
|---|---|---|---|
| 1 | Disparo individual dos pads | ✅ 45 instrumentos × One-shot/Gate: uma batida por toque (uma frase nos fills/rolos), nada depois; parâmetros de pad medidos | escuta guiada (Lab D) |
| 2 | Disparo simultâneo | ✅ 40 pads ao mesmo tempo: saída finita, pool de 32 vozes respeitado | Lab D › Drum Machine + efeitos |
| 3 | Alternância rápida | ✅ 200 toques a 1,3 ms; 3 s de controle concorrente (troca de efeitos, samples, BPM) sem NaN | percepção de estalos (questionário) |
| 4 | Sequenciador contínuo | ✅ precisão de amostra (≤ 3 amostras) a 44,1/48/96 kHz; swing, 32 passos, loop off, mute/solo, gravação quantizada | Lab D › 30 s com precisão do andamento medida |
| 5 | Mudança de BPM tocando | ✅ 120→150 BPM: semicolcheia = 4800 amostras exatas | Lab D › 140 → 90 → 170 BPM |
| 6 | Efeitos simultâneos | ✅ 14 novos Drum FX × 3 taxas + extremos; compressor, limiter, transient, gate, clippers, beat repeat, delay e pitch medidos; troca dos 74 efeitos com o pad soando | Lab D › kit com efeitos |
| 7 | Bypass e All Off | ✅ slot desligado = bit-exato ao seco; intensidade 0 = seco; FX OFF desliga tudo e mantém ajustes; PARAR silencia em < 40 ms | questionário |
| 8 | Persistência | ✅ ida e volta JSON/arquivo, reinício do controlador, arquivo corrompido → fábrica, presets intactos | Lab D › assinatura antes/depois de reabrir o app |
| 9 | Rota Bluetooth | — (só no aparelho) | Lab D › troca de rota com a Drum Machine tocando |
| 10 | Com o Spotify | — | Lab D › questionário + latência medida |
| 11 | Segundo plano | — | Lab D › passos contados com o app oculto |
| 12 | CPU e memória | ✅ kit pesado ~11–14× tempo real no host; 32 vozes ~9–11× | Lab D (CPU do callback) e aba Motor (memória nativa) |
| 13 | Sem estalos | ✅ sem NaN/Inf, limitador, fades de choke/gate/stop | escuta (Lab D) |
| 14 | Recuperação após interrupção | ✅ fila de eventos esvaziada ao reabrir; toques atrasados descartados | Lab D › interrupção por 40 s |

Testes específicos contra **disparos involuntários** (bug relatado no Redmi):

- Nativos (`drums: no involuntary triggers`): 60 s ociosos com os 45 instrumentos = 0 batidas; edições de parâmetros, efeitos, globais e padrão sem PLAY = 0; Random Percussion parada = 0; Repeat após troca de som/modo = 0; `resetPadStates` para Retrigger segurado; toques enfileirados há 3 s descartados (fila esvaziada no `prepare`); STOP cancela ecos da sequência; rolo cancelado ao trocar o som. Com o código anterior, 12 desses checks falhavam (35, 24, 24, 16, 20, 8 e 15 batidas indevidas).
- Compose (`DrumInvoluntaryTriggerTest`): entrar nas seções, trocar de aba e carregar os 13 kits e 13 padrões não chama trigger/perform/play; rolar a tela sobre os sliders não altera Random Percussion/BPM/swing/humanize (antes: Random Percussion ia a 51%); a grade de pads não se move sob o dedo (antes: 348 px); arraste horizontal continua movendo o slider; pad em Retrigger segurado recebe release ao sair da tela.
- No aparelho: Lab D › *Nenhum pad toca sozinho* (20 s sem interação devem dar 0 batidas, listando pad, Repeat ativo e Random Percussion) e a pergunta 7 do questionário.

## Suíte DSP (host)

```bash
cd native-tests
cmake -S . -B build -G Ninja && ninja -C build
./build/dsp_tests ../app/src/test/resources/catalog.json   # também regenera o catálogo
```

Cobertura:

- **Catálogo:** 60 efeitos, 10 por categoria, ids e parâmetros únicos, padrões dentro da faixa.
- **Cada efeito × 4 taxas** (22,05 / 44,1 / 48 / 96 kHz): saída finita, limitada, e **diferente da entrada** (prova de processamento real: diferença > −30 dB).
- **Parâmetros extremos e automação aleatória** a cada ~21 ms: 60 efeitos × 3 cenários, estáveis.
- **Caudas:** 25 s de silêncio após o sinal; a saída nunca cresce (sem instabilidade).
- **NaN/Inf:** cada efeito se recupera após reset; a cadeia nunca deixa NaN chegar à saída.
- **Correção de DSP medida:** pico do Echo em 375 ms ±1,5; Low Pass 500 Hz (24 dB) atenua 8 kHz > 60 dB e preserva 100 Hz ±1 dB; High Pass 2 kHz atenua 100 Hz > 60 dB; Pitch +12 st: 440 → 880 Hz; Octaver: 440 → 220 Hz; Frequency Shifter +200 Hz: 1000 → 1200 Hz com rejeição da imagem > 25 dB (medido ~50 dB); Ring Mod: bandas laterais 30 dB acima do original; Tremolo 100%: modulação > 20 dB; Bitcrusher 3 bits: ≤ 9 níveis; o decay do Hall altera a energia da cauda em > 20 dB; periodicidade do Robot = 120 Hz; DJ Filter centrado transparente; Freeze sustenta com a entrada em silêncio.
- **Cadeia:** os 60 simultâneos estáveis e limitados (0 resets); bypass master transparente; ALL OFF transparente após as caudas; liga/desliga a cada 7 ms sem cliques (inclinação da saída ≤ 8× a da entrada); automação durante a reprodução; spill-over do Echo; modo paralelo (sem vazamento do seco, eco presente); ordem da cadeia respeitada (distorção→LP ≠ LP→distorção); re-trigger no estilo Hold.
- **Longa duração:** 10 minutos de áudio por 8 efeitos (~28× tempo real neste host).
- **Laboratório:** o GCC-PHAT encontra duas cópias atrasadas (120/230 ms ±1 ms); detecção de cliques com latência simulada (erro < 3 ms); separação de bandas.
- **Ring buffer SPSC** entre threads: 2 milhões de frames sem corrupção.
- **Benchmark:** 60 efeitos simultâneos ≈ 17% de um núcleo **deste host x86**. O número do Snapdragon 685 vem do benchmark do app (Validação → Motor) ou do teste instrumentado.

### Bugs encontrados e corrigidos pelos testes

1. Dub Delay auto-oscilava no padrão (ganho do loop > 1).
2. Tape Stop retinha NaN no filtro após reset.
3. Frequency Shifter deslocava no sentido errado (sinal da transformada de Hilbert).
4. Detecção de fim de cauda desligava o Echo antes de a repetição chegar.
5. Guarda contra explosão confundia ganho legítimo em série com instabilidade.
6. **Estagnação de float** no smoother e no limitador: o bypass total nunca liberava a CPU, e o limitador ficava preso em −0,004 dB.
7. (UI) LEDs criavam animações infinitas mesmo apagados, redesenhando a UI continuamente (bateria).
8. (UI) Arredondamento float fazia parâmetros logarítmicos excederem o máximo.

## Testes JVM

```bash
./gradlew testDebugUnitTest
```

- `FxStateTests`: catálogo real (do C++), parâmetros exigidos pela especificação, mapeamento log/linear, 10 presets de fábrica válidos, Toggle/Hold independentes, Hold nunca restaurado "pressionado", clamp e reset de parâmetros, ordem da cadeia, bypass/ALL OFF, aplicar/capturar preset, CRUD de presets com persistência, curvas do Modo Direto, regras da matriz.
- `LabVerdictTests`: só aprova com evidência medida + escuta; captura aberta não basta; Modo A no máximo PARCIAL; Modo C aceita sessão ou global 0; questionário incompleto = inconclusivo.
- `UiScreenshotTest`: renderiza Modo Independente, pads, Rack, parâmetros, Presets, Direto, Validação (B e D), Matriz, Drum Pads (14 e 45 pads com a Drum Machine tocando), Drum Machine, Kits e configuração de pad.
- `PadTests`: pads do Modo Independente, notificação refletindo o estado real (inclui Drum Machine).
- `DrumTests`: catálogo nativo (45 sons, 14 Drum FX), kits de fábrica válidos e distintos, ritmos resolvidos em todos os kits, sincronização por diferença com o motor, CRUD de kits/pads/padrões, gravação puxada do motor, persistência, samples (WAV 8/16/24/32-bit float), reset de Repeat ao mudar o layout, migração do Random Percussion.
- `DrumInvoluntaryTriggerTest`: guardas de UI contra disparos involuntários (acima).
