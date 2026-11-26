# Testes: o que foi executado e o que está pendente

| Camada | Onde roda | Status | Resultado |
|---|---|---|---|
| Suíte DSP C++ (`native-tests/`): 60 efeitos, pads, 45 instrumentos, Drum Machine, Drum FX, disparos involuntários, DJ engine, análise de BPM, sync/quantize, sampler, gravação, key lock, autoteste | Host Linux x86-64 | ✅ executada | **5153 verificações, 0 falhas** (1.7.0: + segundo toque nos efeitos de parada) |
| Testes JVM/Robolectric de estado/presets/regras/Drums/DJ (biblioteca, pastas, gestos)/Lab + telas (`app/src/test`) | JVM | ✅ executados | **163/163 aprovados** |
| Renderização da UI com Robolectric (gráficos nativos), incluindo gestos | JVM | ✅ executados | telas renderizadas em `app/build/screenshots/` |
| Compilação dos APKs debug e release (NDK, 3 ABIs) | Gradle | ✅ | gerados e verificados (assinatura, versão, funções JNI do DJ) |
| Testes instrumentados (`app/src/androidTest`) | **Aparelho** | ⏳ pendente | compilam; precisam do Redmi via USB |
| Modos I e D (Modo Independente / Drums) com Spotify + JBL | **Aparelho + JBL** | ⏳ pendente | protocolo em `VALIDACAO_REDMI.md` (aba Validação › I e D) |
| DJ Mode no aparelho (modo J: autoteste e sessão ao vivo automáticos; latência, rota, segundo plano, tela apagada, interrupções, 10 min, escuta) | **Aparelho + JBL** | ⏳ pendente | Validação › J — roteiro em `VALIDACAO_REDMI.md` |
| Modos A/B/C (processar o áudio do Spotify) | **Aparelho + JBL** | ⏳ pendente | idem |

Não há emulador neste ambiente (sem KVM). Nenhum resultado de aparelho foi simulado.


## 1.5.0: DJ FX (PERF) e Sound FX (SFX)

| Recurso | Computador (nativo) | JVM / Robolectric | Aparelho |
|---|---|---|---|
| Efeitos de transporte | vinyl brake para em ~1 tempo cobrindo ~1/2 tempo de música, tom cai, silêncio depois; backspin anda para trás e volta no tempo (slip, erro < 10 ms); brake hold sustenta parado e volta no tempo; rewind cai no início do compasso; pitch drop = uma oitava e volta no tempo; start/stop parte do zero até a velocidade normal; os 17 efeitos de movimento terminam sem NaN/estouro com soltar | pads PERF enviam aperta/solta certos, deck vazio não dispara, LATCH, liga/desliga, configuração por deck salva, MIDI PERF PAD | ⏳ escuta, resposta ao toque |
| Echo out / pós | echo out: deck pausa, eco audível depois e some (tail se desliga), próximo PLAY normal; gate 1/16 travado na grade (energia aberto/fechado > 100×); sweep down remove 5 kHz e volta ao soltar; noise sweep termina em 4 tempos | — | ⏳ |
| Sound FX | 74 sons em 7 categorias, finitos, −1 dBFS, duração exata dos sincronizados, determinísticos; sampler: one shot, re-disparo sem empilhar, HOLD, TOGGLE em loop, quantize no compasso (±4 amostras), toque velho descartado, ≤ 16 vozes, STOP ALL < 15 ms, grupo de corte, roll de 2 tempos a 150 BPM termina no tempo 2, envio de reverb; 16 vozes + envios ~300× tempo real; **disparar sons não altera posição nem BPM do deck**; pausa geral para os sons | bancos de fábrica (8, 16 pads, todos os sons existem no catálogo nativo), SFX na biblioteca (busca, favoritos), carregar/disparar/editar/substituir som (sincronizado ganha quantize), criar/duplicar/apagar/restaurar banco, `sfx.json`, MIDI SFX PAD/STOP; telas: pads PERF e SFX nos decks, painéis SOUND FX e PERFORMANCE | ⏳ |
| Laboratório | autoteste 1.5 (74 sons, 16 vozes: pior bloco 94 µs, brake e echo out) | regra do modo J inalterada (etapa já exigida) | ⏳ Validação › J |

## 1.4.0: pré-escuta, MIDI, tom, Sound Packs, Remix (o que foi testado e onde)

| Recurso | Computador (nativo) | JVM / Robolectric | Aparelho |
|---|---|---|---|
| Pré-escuta (PFL) | barramento só com o deck em 🎧, pré-fader e pós-EQ, mix 0/0,5/1, nível −6 dB, silêncio sem PFL, troca sem cliques, **master bit-idêntico com o cue ligado**; layouts estéreo/SPLIT/4 canais e queda para estéreo informada | roteamento (planos, USB sem 4 canais → desligado com aviso, desconexão), persistência, `dj.json` antigo; painel PRÉ-ESCUTA e botão 🎧 na tela | ⏳ fone com fio (SPLIT), interface USB 4 canais |
| MIDI | — | parser (running status, real-time, SysEx, mensagem partida), LEARN e substituição, jog relativo (2 codificações), soft takeover, pitch bend 14 bits, persistência, controlador → DJ (CUE, fader, jog, PFL, pad, crossfader); painel MIDI com LEARN | ⏳ controlador USB e Bluetooth LE |
| Tom | 24 tons em faixas sintéticas: **24/24 exatos**; ruído sem tom confiável; silêncio e faixa curta recusados; cancelamento; Camelot; 5 min em ~0,14 s | Camelot, tom com pitch/KEY, compatibilidade harmônica; pré-análise da biblioteca, **espera enquanto um deck toca**, decodificação abandonada e refeita; playhead atrás da latência de saída | ⏳ músicas reais |
| Sons / loops | 154 receitas (11 gêneros × 14 tipos) finitas, −1 dBFS, loops com duração exata, determinismo, gêneros diferentes; loops a 130 BPM num deck a 124: começam no compasso, **todas as batidas < 1 ms por 20 s**, seguem +6 % de pitch, param no fim do ciclo; key lock mantém 440 Hz | catálogo (11 packs, 187 itens, ids estáveis), filtros e busca, manifesto (licença obrigatória, caminhos), biblioteca (render, cache, pré-escuta, pad, loops, importação com validação, packs do usuário); painel LOOPS e aba SONS | ⏳ escuta e tempo no aparelho |
| Remix | **stems somam a faixa (≤ 3 LSB)**; SDR vocal 7,6 / bateria 4,0 / baixo 15,1 / outros 9,1 dB; ~18× tempo real; cancelamento e disco cheio; todos os stems = original; solo, mute (chimbal −12 dB+), tempo 1,25×, key lock mantém 330 Hz, relógio de batidas; arquivos e WAV | controlador (abrir, separar, reabrir sem separar de novo, mixer, FX, trocar bateria, exportações, fechar liberando tudo); fluxo completo na aba Estúdio | ⏳ velocidade, CPU e temperatura |
| Laboratório | autoteste 1.4 no host (isolamento −119 dB, tom, stems, Remix, loops, sons) | regra do modo J exige a etapa nova (ATENÇÃO aprova, falha/ausente reprova) | ⏳ Validação › J |

**Nota de tempo no computador:** as verificações de "pior callback" (key lock do DJ, Remix) medem tempo real e oscilam na VM de testes: com o Gradle rodando em paralelo o autoteste do DJ chegou a 1791–2607 µs; rodando sozinho, 148–295 µs (limite 600 µs). Rode a suíte nativa sem outros processos pesados.

## DJ Mode

**Onde cada coisa foi validada.** Computador (host, nativo): motor, análise, sync, gravação, autoteste. JVM/Robolectric: controlador, regras do Lab, tela real em paisagem. **Aparelho: ainda nada** — o modo J do Laboratório é o instrumento para isso (as etapas automáticas usam o mesmo autoteste do computador, agora no processador do celular).

**Motor (host, `native-tests/dj_tests.inc`):** posição a 44,1/48/96 kHz e pitch; independência dos decks e curvas do crossfader; transporte, cue, hot cues, loops e beat jump sem cliques; EQ (plano ±0,3 dB, cortes > 40 dB) e filtro; jog; carregamento progressivo; comandos velhos e pausa geral; FX por deck no BPM; concorrência; marcas salvas; **quantize** (hot cue/cue/loop in na grade, loop out em tempos inteiros, auto loop na divisão, salto de hot cue preservando a fase — aterrissa antes do cue para o tempo 1 cair no próximo tempo); **roll e reverse com slip** (dentro de ½ tempo, retorno onde a música estaria); **SYNC** (andamento = master, fase travada logo ao ligar, **seguidor a < 4 ms das batidas do master por 30 s medido no próprio áudio**, segue mudança de pitch do master, re-trava após salto, ×½ sem mudar velocidade, sem grade não sincroniza); **relógio de batidas**; **scratch anti-aliasing** (−16,7 dB de aliasing a 3,00× verificado).

**Análise de BPM (`dj_analysis_tests.inc`):** 10 faixas sintéticas de 150 s com andamento conhecido, timing humano e ruído — house 124/128 (48 kHz), rock 120/100, hip-hop 90 com swing, techno 140, drum & bass 174, balada 76, funk 130/150: BPM a ±0,002, grade ≤ 2,8 ms em todas as batidas, downbeat correto; andamento 118→126 marcado como variável e com confiança limitada; ruído, pad sem batida e silêncio sem BPM; faixa curta recusada; cancelamento; faixa de 5 min em ~0,3 s.

**Sampler e gravação (`dj_sampler_rec_tests.inc`):** Drum Machine seguindo o deck (passos nas semicolcheias do deck, passo 0 no compasso, < 2 ms); pad quantizado espera a próxima divisão e um toque 20 ms atrasado toca na hora; sem relógio é imediato; **relógio + quantize + sync sem toque = silêncio total (nenhum disparo involuntário)**; WAV idêntico à mixagem (±2 LSB de dither), pausa, cancelar apaga, anel cheio conta descartes sem bloquear (10 s empurrados em < 200 ms), armazenamento cheio (ENOSPC) com arquivo válido até a falha, cabeçalho atualizado durante a gravação, pausa/retomada concorrentes; **autoteste do aparelho** executado no host com todos os critérios.

**Controlador (JVM, `DjTests` 23 + `DjFeatureTests` 12):** carregamento progressivo/cache, o mais recente vence, deck tocando protegido, erros, marcas, PLAY durante a partida do motor, foco, fone desconectado, jog, mixer, TAP, biblioteca; análise no 1º carregamento e reaproveitada, detecção incerta não vira BPM, BPM manual e grade editada preservados, 1 AQUI/deslocar/×2/÷2/±0,01, re-análise; SYNC com master e desligar sem pulo de andamento, SYNC sem grade recusado; quantize/roll/reverse; efeitos em deck e master com BPM SYNC (250 ms a 120 BPM → acompanha o pitch), FX pads, efeitos nunca restaurados ligados; sampler; gravador (início, duração, pausa, armazenamento cheio, permissão, pouco espaço, cancelar, lista); `dj.json` antigo carrega com os campos novos.

**Tela real (Robolectric, `DjUiTest` 11, paisagem 873×393 dp):** entrar não toca; transporte, jog, faders, crossfader, tempo fader, EQ; biblioteca; **toques nos painéis não atravessam para os decks**; SAIR; SYNC/Q/REC pela tela (REC gravando abre o painel, nunca para por acidente); pads ROLL/REV (soltam ao tirar o dedo, mesmo deslizando), FX e SMPL; **pads do sampler não disparam por recomposição, mudanças do mixer nem restauração de estado**; painéis de efeitos, grade e sampler; capturas `30`–`35`.

**Laboratório (`LabVerdictTests`, `UiScreenshotTest.labModeJ`):** o modo J só aprova com todas as etapas aprovadas + latência medida + respostas boas; etapa não executada, pulada ou com atenção reprova; sem motor de áudio o autoteste fica "NÃO EXECUTADO" e a sessão ao vivo reprova (nenhum sucesso simulado); relatório separa automático × físico.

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
