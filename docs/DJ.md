# DJ Mode

Duas decks independentes com músicas do celular, BPM automático com grade de batidas, SYNC de andamento e fase, QUANTIZE, efeitos por deck e no master, sampler integrado aos Drums e gravação da mixagem. Aba **DJ** (ícone de disco): a tela gira para **paisagem**, esconde as barras do sistema e não apaga. **SAIR** (ou voltar) pausa os decks, desliga o motor do DJ, finaliza uma gravação em andamento e restaura a orientação e a aba anteriores.

![DJ Mode](screenshots/30-dj-mode.png)

Organização funcional de uma controladora de dois canais (referência: Pioneer DDJ-1000), com a identidade visual do FX Studio:
- **Deck:** jog no centro com display (BPM, pitch, tempo decorrido/restante); IN/OUT/loop e beat jump no alto; SHIFT (**trava**: um toque prende, o próximo solta), CUE e PLAY embaixo à esquerda; 8 pads de performance com 6 modos; SYNC, MASTER e tempo fader à direita.
- **Mixer:** TRIM/HI/MID/LOW/FILTER, VU, faders, MASTER, nível do SAMPLER, curva e assign A/THRU/B, crossfader.
- **Topo:** SAIR, faixas e BPM, estado do motor, **Q** (quantize), **● REC**, **FX · SAMPLER** e **BIBLIOTECA**.

## Spotify, foco de áudio e segundo plano

- Ao entrar, o FX Studio pede o **foco de áudio**: o Spotify (e qualquer player) **pausa**. O DJ Mode não mistura com outros apps.
- **Ligação / aviso de navegação** (perda temporária): os decks que tocavam pausam e **voltam** quando o foco retorna.
- **Outro player começou a tocar** (perda definitiva): os decks pausam e **não** voltam sozinhos. O PLAY pede o foco de novo.
- **Aviso curto que pede "duck"**: o master desce 12 dB e volta (indicador DUCK).
- **Fone ou Bluetooth desconectado**: os decks pausam (nunca vão parar no alto-falante tocando).
- **Segundo plano / tela apagada**: a música continua (serviço em primeiro plano `mediaPlayback`; notificação "DJ Mode · A ▶ Faixa · B ⏸ · ● REC 03:12"). **Parar** na notificação desliga o motor, pausa os decks e finaliza a gravação; **All Off** pausa os decks.
- **Nada toca sozinho**: ao reabrir o app ou voltar ao DJ Mode, os decks voltam carregados e pausados, e os efeitos voltam desligados.

## Biblioteca e carregamento

![Biblioteca no DJ Mode](screenshots/31-dj-biblioteca.png)

![Biblioteca fora do DJ Mode](screenshots/36-biblioteca-fora-do-dj.png)

- **+ ARQUIVOS** e **+ IMPORTAR PASTA** (recursiva, até 5000 faixas) usam **somente o seletor do Android**: nenhuma permissão de armazenamento ou de mídia. O acesso fica guardado (permissão persistente do documento).
- Formatos: os que o celular decodifica (MP3, M4A/AAC, FLAC, WAV, OGG, Opus…). Metadados (título, artista, álbum, duração) ou o nome do arquivo.
- Busca sem acento, ordenação (Recentes, Título, Artista, BPM, Duração, Mais tocadas), **Histórico**, remover, BPM ×2/÷2.
- **Dentro e fora do DJ Mode:** o mesmo painel aparece sobre os decks (botão BIBLIOTECA) e como a aba **Biblioteca** do app. É o mesmo controlador e o mesmo arquivo (`dj.json`): nada duplicado. Fora do DJ, A/B ou deslizar deixam a faixa pronta num deck para quando o DJ Mode abrir.
- **Pastas:**
  - **+ NOVA PASTA** cria uma pasta do app (só um rótulo: os arquivos não são movidos nem copiados). As pastas importadas também aparecem e podem ser renomeadas (o nome real no celular não muda).
  - Filtro **TODOS** (pastas e depois as faixas soltas), **PASTAS** (só pastas) e **ARQUIVOS** (todas as faixas, de qualquer pasta). Toque numa pasta para abrir; **‹ VOLTAR** sai. A busca acha faixas dentro de pastas.
  - **⋮ da faixa:** Renomear, **Mover para pasta…**, Remover. **⋮ da pasta:** Renomear, Atualizar (importada), Desfazer pasta (as faixas ficam) ou Remover pasta e faixas (importada, com confirmação).
- **Segurar e arrastar:** segure uma faixa e arraste: uma faixa de destinos aparece no topo (SEM PASTA, cada pasta, + NOVA PASTA). Solte sobre uma delas. Arrastar nunca carrega deck.
- **Deslizar para o deck livre:** deslize uma faixa para a **direita** (como na fila do Spotify): ela vai para o deck que **não está tocando**. O fundo mostra a cor e a letra do deck de destino enquanto desliza. Regras:
  - um deck vazio vem primeiro; com os dois parados e carregados, vai para o que tocou há mais tempo (B no empate);
  - **se os dois estão tocando, nada é carregado** ("DECKS OCUPADOS"): um deck ao vivo nunca é cortado;
  - a biblioteca continua aberta para o próximo deslize; um deslize curto não faz nada; rolar a lista na vertical nunca vira deslize.
- **Carregamento:** a faixa é decodificada **uma vez** para um cache PCM 16-bit estéreo mapeado em memória (≈ 10 MB/min a 44,1 kHz), com busca/hot cues/loops exatos na amostra. O deck **toca enquanto decodifica** ("buffering" se a agulha alcançar o fim decodificado). Na 2ª vez abre na hora. Cache de até 2 GB (as menos usadas saem; as carregadas nunca).
- Um deck **tocando** nunca é substituído sem confirmação.

## BPM automático e grade de batidas

Na primeira vez que uma faixa é carregada, o app analisa o áudio decodificado (em segundo plano, ~0,3 s por 5 min no computador de testes) e guarda o resultado na biblioteca. Nas próximas vezes a análise não roda de novo.

- **Como funciona:**
  - envelope de ataques em 3 bandas;
  - candidatos de andamento por autocorrelação, com preferência pela faixa usual de DJ (75–185 BPM);
  - escolha pelo candidato mais coerente na faixa inteira;
  - decisão de oitava pela posição de bumbo/caixa. Por exemplo: drum & bass é 174, não 87, e hip-hop é 90, não 180;
  - fase pelos picos de ataque;
  - primeiro tempo do compasso (downbeat) pelo bumbo e pelo contratempo.
- **Precisão medida em testes** (10 estilos sintéticos: house, techno, rock, balada, hip-hop com swing, drum & bass, funk 130 e 150):
  - BPM a ±0,002;
  - grade a ≤ 2,8 ms da batida real ao longo da faixa inteira;
  - downbeat correto (no house, o downbeat pode cair meio compasso deslocado; a correção é 1 toque).
- **Confiança:** abaixo de 12% o app **não mostra BPM** (ruído, ambiente, faixas sem batida). Entre 12% e 60% o BPM aparece com **≈**.
- **Andamento variável** (bateria ao vivo, discos antigos): o BPM local é medido a cada ~20 s. Uma variação acima de 1,5% marca a faixa com **~**: a grade vira uma média, e o SYNC alinha só por trechos.
- **Correção manual** (painel **BPM · GRADE**, ou toque no BPM do deck):
  - TAP, ×2, ÷2, ±0,1, ±0,01;
  - **1 AQUI** (a agulha num tempo 1 vira início de compasso);
  - deslocar a grade ±10 ms ou ±1 tempo;
  - **ANALISAR DE NOVO** e APAGAR BPM.

  BPM manual e grade ajustada à mão ficam salvos por faixa e nunca são sobrescritos por uma análise.
- A grade aparece nas waveforms: linhas finas nos tempos e fortes nos compassos, mais um contador de tempo do compasso.

## SYNC e QUANTIZE

- **SYNC** (por deck): o deck passa a seguir o **master**, que é o outro deck ou o escolhido em **MASTER**.
  - Iguala o andamento, usando ×½, ×1 ou ×2, o que exigir menor mudança: 70 segue 140 sem mudar a velocidade.
  - **Trava a fase das batidas.** Quando liga, depois de um PLAY ou de um salto, faz um ajuste instantâneo com crossfade de 3 ms. Depois corrige o desvio com até ±4% de velocidade, imperceptível.
  - Enquanto segue o master, o tempo fader do deck fica travado (verde) e mostra o pitch aplicado. **Ao desligar, o deck mantém o andamento** (o fader assume esse valor, sem pulo).
  - Medido nos testes: o deck seguidor fica a menos de 4 ms das batidas do master por 30 s, verificado no próprio áudio.
  - Exige BPM nas duas faixas.
- **QUANTIZE** (botão **Q**, ligado por padrão):
  - hot cues, CUE parado e loop in caem no tempo mais próximo;
  - loop out arredonda para tempos inteiros (ou ¼, ½);
  - auto loops e rolls começam no tempo ou na divisão;
  - **salto para hot cue tocando mantém a fase**: aterrissa na mesma fração de tempo, então o tempo 1 do cue cai no próximo tempo;
  - os pads do sampler esperam a divisão escolhida.

## Deck

| Controle | Comportamento |
|---|---|
| **PLAY / CUE** | no toque (sem atraso de "tap"); CUE estilo CDJ (parado: marca e toca enquanto segura; tocando: volta e pausa). |
| **Pads — HOT** | A–H: vazio grava (na grade com Q), gravado salta e toca; **SHIFT + pad** apaga. |
| **Pads — LOOP** | 1/4 a 32 tempos; tocar o loop ativo sai dele. IN / OUT / 4 BEAT / EXIT à esquerda. BEAT JUMP ◀ ▶: ±4 (SHIFT: ±1). |
| **Pads — FX** | 8 pads por deck (SHIFT + pad escolhe o efeito de cada um): ECHO, REVERB, FLANGER, PHASER, SWEEP, REPEAT, CRUSH e **REV** (liga/desliga no deck; usa os 2 slots). **REV** (pad 8, veio do antigo banco ROLL) toca ao contrário **enquanto segura** e volta onde a música estaria (censor); é a mesma implementação de antes. O pad **pisca em RGB (vermelho → verde → azul) só enquanto o efeito está realmente rodando**: efeito ligado com o deck tocando, ou REV enquanto reverte; ligado com o deck parado fica aceso sem piscar; ao desligar/soltar, para. |
| **Pads — MEUS** | banco livre, **vazio por padrão**, **por deck**, em **2 páginas de 8** (**SHIFT** = pads 9–16, como no SMPL/PERF). Toque num pad vazio abre a lista: **REV**, os 28 efeitos de **PERFORMANCE** e os 74 **efeitos** (ou "Deixar vazio" / "Esvaziar os 16 pads"). Para trocar um pad já preenchido, **toque de novo na aba MEUS** (vira **EDIT**): nesse modo qualquer pad abre a lista em vez de disparar. Fora do EDIT, cada pad faz o que o efeito faz no banco de origem (efeito = liga/desliga, REV e performance = segurar). Salvo em `dj.json` (`customPads`). |
| **Pads — SMPL** | sampler: pads 1–8 do kit (SHIFT: 9–16). |
| **Jog** | prato = scratch (1 volta = 1,8 s, disco de 33⅓); borda = pitch bend tocando, avanço curto parado. Scratch rápido com leitura anti-aliasing (−16,7 dB de aliasing a 3×). |
| **Tempo fader** | ±8 / 16 / 50 %; para baixo = mais rápido; duplo toque zera. Com **KEY** desligado, o tom acompanha a velocidade (pitch de vinil). |
| **KEY** (key lock) | botão por deck, abaixo de MASTER: muda o BPM **sem mudar o tom**. Desliga sozinho durante scratch e REV, e volta ao soltar. |
| **Waveform / visão geral** | zoom 4/8/16 s (duplo toque); visão geral: toque busca com o deck parado, **toque longo** tocando. |

## Efeitos

![Efeitos](screenshots/32-dj-efeitos.png)

Painel **FX · SAMPLER › EFEITOS**: colunas **DECK A · MASTER · DECK B**, 2 slots em cada.
- **Catálogo:** os mesmos 74 efeitos do app (60 do rack + 14 dos Drums), as mesmas instâncias DSP, sem cópias. Os 22 de DJ aparecem primeiro: Echo e Delay com BPM, Ping Pong, Dub Delay, Hall/Plate Reverb, Flanger, Phaser, Filter Sweep e Auto Filter, Beat Repeat, Stutter, Glitch, Bitcrusher, Distortion, Lo-Fi, Tape Stop, Reverse Delay, Reverse Reverb, Freeze, Tremolo, Vinyl.
- **Controles:** ON, LEVEL (wet) e todos os parâmetros do efeito (até 8, com valor).
- **BPM SYNC:** os efeitos com tempo próprio (Echo BPM, Beat Repeat, Filter Sweep) leem o andamento do deck, e os do master leem o do master do SYNC. Para os de tempo em ms ou LFO em Hz, o seletor **BEAT** (1/8 a 8 tempos ou LIVRE) recalcula o parâmetro quando o andamento muda.
- **Roll e Reverse** são funções do deck (pads ROLL/REV), com slip e quantize.
- Trocar parâmetro só escreve valores atômicos. Trocar efeito cria a instância fora da thread de áudio e a entrega por ponteiro atômico.

## Sampler (Drums integrados)

![Sampler](screenshots/33-dj-sampler.png)

O mesmo motor dos Drums toca dentro do DJ (nenhum motor duplicado): kits, sons sintetizados, samples importados, efeitos e Drum Machine.
- **Pads:** modo **SMPL** nos decks (1–8; SHIFT 9–16); no painel **SAMPLER**, os 16 pads para ouvir e escolher, volume do pad e **IMPORTAR SAMPLE**.
- **Quantize dos pads:** OFF, 1/16, 1/8 (padrão), 1/4, 1 compasso, na grade do deck que toca. Um toque até 30 ms depois de uma divisão toca na hora; pads em modo gate/repeat são sempre imediatos.
- **Drum Machine segue o deck:** usa o andamento e o compasso do master (passo 0 na linha de compasso). Sem deck tocando com BPM, usa o próprio BPM.
- **Nível do SAMPLER** no mixer e no painel. O sampler vai direto para o master, então entra na gravação.
- **Disparos involuntários** (bug antigo dos Drum Pads), verificado por testes:
  - nenhum pad toca por recomposição, restauração de estado, troca de modo/tela ou só pelo relógio do deck;
  - os painéis sobre os pads bloqueiam os toques.

## Gravação da mixagem

![Gravações](screenshots/35-dj-gravacoes.png)

- **● REC** grava a **saída final do DJ**: decks, efeitos, sampler e limitador. É a saída do próprio app, capturada dentro do motor: notificações e outros apps **não** entram.
- **Formato:** WAV 16-bit estéreo, ~11 MB por minuto a 48 kHz, com dither TPDF.
- **Controles:** pausar e retomar, **FINALIZAR**, **DESCARTAR**. Com uma gravação em andamento, o botão do topo mostra a duração e abre o painel, para nunca parar por acidente.
- **Desempenho:** a thread de áudio só copia para um anel sem lock e um escritor grava o arquivo. Se o armazenamento atrasar, amostras são descartadas e contadas, nunca travam o som.
- **Robustez:**
  - armazenamento cheio para a gravação com aviso e mantém o arquivo até ali;
  - o cabeçalho é atualizado a cada segundo, então mesmo se o app for morto o arquivo é tocável;
  - para começar, exige 200 MB livres.
- **Gravações:** lista com duração e tamanho; **A/B** abre a gravação num deck para conferir; **COMPARTILHAR** (FileProvider); **SALVAR EM MÚSICA** (copia para Música/FX Studio pela MediaStore, sem permissão); **APAGAR**.
- **Custo** (computador de testes): o gravador não muda o tempo de processamento do áudio. No celular, a gravação usa 1 núcleo leve para escrever cerca de 190 KB/s. Medição real: modo J do Laboratório.

## Permissões

| Permissão | Para quê | Quando |
|---|---|---|
| Notificações | mostrar o serviço em primeiro plano (tocar com a tela apagada / em outro app) | ao ligar o motor do DJ |
| Microfone | **só** a etapa de latência do Laboratório (o DJ Mode nunca grava o microfone) | ao executar a etapa |
| Armazenamento / mídia | **nenhuma**: músicas pelo seletor do Android (permissão por documento) e gravações na pasta do app | — |
| Salvar em Música | MediaStore (Android 10+), sem permissão | ao tocar em SALVAR EM MÚSICA |

## Persistência

- **`dj.json`:** biblioteca, pastas, histórico, contagem de execuções; BPM, grade, confiança e cue/hot cues de cada faixa; mixer; quantize; master do sync; efeitos de cada slot (voltam desligados); ajustes do sampler; o que estava em cada deck.
- **Drums:** kits e samples continuam em `drums.json`.
- **Gravações:** `Android/data/com.fxstudio.app/files/Music/DJ/` (o que é salvo em Música fica fora do app).

## Validação no aparelho: modo J

**Validação › J.** As etapas automáticas rodam o motor de verdade no celular:
- **autoteste** (análise, posição, SYNC, EQ, crossfader, os 22 efeitos em deck e master, sampler, gravação, folga de CPU);
- **sessão ao vivo de 30 s** com dois decks, SYNC, efeitos, sampler e gravação, medindo CPU, falhas de buffer e memória.

As etapas físicas pedem uma ação sua: latência pelo microfone, troca de rota, segundo plano, tela apagada, ligação/outro player, sessão de 10 min e escuta guiada.

O relatório exportável separa automático de físico e nunca aprova etapa não executada. Roteiro em [`VALIDACAO_REDMI.md`](VALIDACAO_REDMI.md).

## Arquitetura (resumo)

- **`DjEngine` (C++):**
  - 2 decks e o mixer no fluxo Oboe do DJ (`Source::Dj`, exclusivo quando disponível), seguidos do sampler (`DrumEngine` no relógio de batidas do deck) e do master com limitador;
  - interpolação cúbica, mais leitura por média no scratch rápido; crossfade de 3 ms em saltos;
  - SYNC por bloco (andamento + PLL de fase); quantize na grade; roll e reverse com slip;
  - comandos com carimbo de tempo: descartados após 250 ms, menos as solturas (pausa, soltar o jog, fim do roll/reverse);
  - sem alocação, lock ou syscall no callback.
- **`DjAnalysis`:** análise de BPM, grade e downbeat (thread de IO).
- **`MixRecorder`:** gravação, com anel SPSC e thread escritora.
- **`DjSelfTest`:** autoteste offline, executado igual no computador e no celular.
- **Kotlin:**
  - `DjController`: biblioteca, carregamento, análise, grade, sync, efeitos, sampler, foco;
  - `DjRecorder`: arquivos WAV; `DjFx`: catálogo de efeitos;
  - `DjLab`: modo J; `DjStore`: JSON fora da thread de UI.

Detalhes em [`ARCHITECTURE.md`](ARCHITECTURE.md); testes em [`TESTING.md`](TESTING.md).

## Key lock (KEY)

Muda o andamento sem mudar o tom. Botão **KEY** em cada deck; vale também com SYNC.

**Como funciona (WSOLA, código próprio, sem bibliotecas novas):**

- a faixa é lida em grãos de ~43 ms (passo de ~21 ms) na velocidade original, a partir da posição atual do deck;
- cada grão novo procura, numa janela de ±10 ms, o ponto que melhor se encaixa no anterior (correlação), e os dois se cruzam suavemente;
- custo constante por grão, sem picos e sem latência adicional: CUE, hot cues e saltos continuam imediatos (re-sincroniza em ~5 ms);
- durante **scratch** e **REV** o key lock fica desligado (o som de vinil é o esperado) e volta com um cruzamento de 10 ms.

**Medições automáticas** (computador de testes, blocos de 192 amostras, orçamento de 4 ms):

| Item | Resultado |
|---|---|
| Tom a ±8 % (48 kHz e 44,1 kHz) | erro abaixo de 0,4 % (autoteste: 0,00 %) |
| Andamento | exato (o deck avança na velocidade do fader) |
| Velocidade 1,00× | transparente (SNR acima de 60 dB) |
| Batidas a +6 % | no tempo, sem batidas duplicadas |
| Pior callback, 1 deck | 125 µs com KEY contra 71 µs sem (3 % do orçamento) |
| Pior callback, 2 decks (autoteste) | 180 µs |

**Por que não Signalsmith Stretch** (MIT, avaliada antes): no mesmo computador, o preset padrão teve pior callback de 2,6 a 5,4 ms com 2 decks, até 135 % do orçamento, e 120 ms de latência interna. WSOLA ficou 15 a 30 vezes abaixo, com qualidade suficiente para a faixa de DJ (±8 a ±16 %). Em ±50 % o WSOLA ainda funciona, mas soa mais "granulado".

**No Redmi:** o autoteste do modo J mede o tom e o pior callback de 2 decks com KEY no próprio aparelho, e marca problema acima de 1500 µs. **Ainda não foi rodado no aparelho.**

## Limitações desta versão

- **Validação física pendente:** os testes automatizados rodaram no computador (nativo e JVM/Robolectric). O modo J ainda precisa rodar no seu Redmi com a JBL. Latência de scratch/CUE pelo Bluetooth, aquecimento e CPU real só valem depois disso.
- **Key lock:** a qualidade cai em andamentos extremos (±50 %); vozes sustentadas podem soar levemente "granuladas".
- **Sem pré-escuta em fone separado (split cue)** nem controle MIDI/USB: dependem de hardware/rotas que o Android não oferece de forma confiável com um único fluxo de saída. Ficam para o futuro.
- **Análise de BPM:** roda no primeiro carregamento, não na biblioteca inteira de uma vez (exigiria decodificar todas as faixas).
- **Andamento variável:** em músicas com tempo variável a grade é uma média, e o SYNC corrige por trechos.
- **Formatos protegidos (DRM)** e faixas de streaming (Spotify) não podem ser carregados nos decks.
- **Bluetooth** soma a própria latência (150–250 ms típicos) a tudo que sai do celular, inclusive scratch e CUE.


## 1.7.0: visual de controladora (mobile)

Redesign **visual** do DJ Mode (a lógica e o motor de áudio não mudaram): a tela passa a parecer uma controladora profissional compacta (referência: Pioneer DDJ).

- **Biblioteca de componentes** em `ui/components/Hardware.kt` (compartilhada com o desktop, desenhada em `Canvas`, sem imagens): `Hw` (paleta: preto/grafite, aço, laranja, verde), `hwPlate` (placa grafite com bisel, textura e parafusos), `hwWell` (cavidade para displays e trilhos), `hwKeyFace` (botão físico: afunda ao pressionar, LED na borda), `HwRoundButton` (PLAY/CUE: aro de metal com anel luminoso), `HwPad` (pad RGB com relevo, contorno, brilho ao acender e flash ao tocar), `HwKnob` (knob 3D: base emborrachada recartilhada, tampa de metal escovado, marcas acesas ao redor, anel de brilho ao girar), faders (`drawFaderSlotV`/`drawFaderCapV`/`drawFaderCapH`: trilho, escala, tampa com ranhuras e traço luminoso), `HwMeter` (VU em segmentos verde/âmbar/vermelho com halo) e o jog (`hwJogBase` estático em cache + `drawJogLive` dinâmico).
- **Jog wheel:** carcaça de metal, anel de LEDs (72 segmentos, acesos até o **progresso real da faixa**, com cabeça brilhante), prato emborrachado com sulcos, serrilha e reflexo, marcador que gira com a posição do disco, anel de toque ao arrastar, e **display central** (BPM, ▶/❚❚, pitch/SYNC, tempo decorrido e restante) com arco de progresso.
- **Mixer:** knobs 3D (TRIM, HI/MID/LOW, FILTER, MASTER, SAMPLER) com tamanho proporcional à altura, faders de canal com escala, crossfader com régua A/B, VU dos canais e do master **com os níveis reais** (nada é inventado para animar), chave de assign A/THRU/B.
- **Pads e teclas:** pads maiores (34 dp), contorno RGB, brilho pelo estado real (cue gravado, loop ativo, efeito ligado, sample tocando) e flash ao toque; teclas com LED (SYNC, KEY, Q, MASTER, PFL, SHIFT, abas de modo).
- Paleta do app: grafite + laranja (`Fx.Orange`); barra de navegação, `Knob`, `GlowButton` e `Panel` dos outros modos usam os mesmos materiais.
- **Teste visual (computador):** `desktop/src/test/.../DjScreenshotTest.kt` desenha a tela real fora da janela em vários tamanhos (celular e desktop) e salva PNGs em `desktop/build/screenshots/`. O `DjUiTest` (Robolectric) continua a testar os controles em paisagem. **Não** substitui olhar no Redmi.

### Desktop (1.7.0, fase 2)

O desktop usa a **mesma** tela do celular, escalada: abaixo de 1000 dp de largura nada muda; acima, o controlador inteiro é ampliado por densidade (`hwScale` em `DjScreen.kt`: `min(largura/880 dp, altura/420 dp)`, máx. 2,6×), então jog, knobs, faders, pads e textos mantêm as proporções e a controladora aparece inteira, sem rolagem, de 1100×640 até 4K/ultrawide. A altura que sobra (janelas são mais altas que celulares) centraliza o jog entre a forma de onda e os pads. Em janela grande (`LocalHwWide`) entra o acabamento extra: plaquetas **DECK A/B**, **MIXER**/**CH A**/**CH B**, **TEMPO**, **escala em dB** entre os VUs do master, knobs maiores. O cabeçalho do app (abas DJ · BIBLIOTECA · ESTÚDIO) também é uma placa com teclas de LED laranja. Instalador/portátil pelo workflow do Windows (`desktop-v1.7.0`).

### 1.7.1: bancos de pads, pisca RGB e volume

- **Bancos de pads por deck:** HOT · LOOP · FX · SMPL · PERF · SFX · **MEUS**. Os bancos **ROLL** e **JUMP** foram removidos (o BEAT JUMP ◀ ▶ e a função de roll no motor/MIDI continuam); o **REV** do ROLL foi para o banco **FX** (pad 8, mesma implementação) e o banco **MEUS** é livre (2 páginas de 8 por deck) para colocar qualquer efeito (ver tabela do deck).
- **FX pads piscam em RGB** só quando o efeito está realmente rodando (regra em `fxPadBlinking`). Corrigido junto um defeito antigo: o pad FX só se atualizava quando outro estado mudava (por MIDI ou ao ligar de outro lugar ficava apagado até o próximo toque).
- **Volume dos sons de PERF e SFX** (medido em `perf: levels` e no teste do catálogo SFX; música de referência a −11 dBFS RMS): os **74 Sound FX** tinham todos pico de −1 dBFS, mas o nível percebido (RMS dos trechos que soam) ia de **−25,5 a −2 dB**; os transientes (clique de gatilho, recarga, chicotes, risers) ficavam 10–15 dB abaixo das sirenes. Agora `SfxFactory::matchLoudness` leva os baixos até −13 dB RMS (no máximo +18 dB) com um **limitador look-ahead suave** (pico de −1 dBFS preservado, sem clipping nem distorção; os já fortes não mudam): o mais baixo passou a −16,6 dB. O **nível padrão do banco SFX** era −3 dB e passou a **0 dB** (arquivos antigos com −3 migram uma vez; valores escolhidos pelo usuário ficam). Nos **PERF**: o **Noise Sweep** somava só ~1 dB no ápice (agora +4 dB acima da música), o **Vinyl Noise** estava a −48 dB (agora ~−36 dB, chiado + estalos mais fortes) e as caudas de **Echo/Delay/Spiral/Reverb Out** começavam 4–5 dB abaixo do som seco (agora no nível dele). O limitador do master segue protegendo a soma.

### Desktop: teclado nos pads MEUS e troca de saída de áudio

- **Teclado (só no desktop, banco MEUS):** deck A = **A S D F** (linha de cima) e **Z X C V** (linha de baixo); deck B = **U I O P** e **H J K L**, da esquerda para a direita e de cima para baixo. A tecla faz exatamente o que o clique no pad faz (mesmo código) e só vale enquanto o deck está no banco MEUS. A tecla **SHIFT** do teclado é o SHIFT da controladora (segunda página, pads 9–16), mas **só no deck em que você clicou por último com o mouse**; o rótulo do deck mostra "TECLADO MEUS · …" em laranja no deck ativo. As teclas não disparam enquanto a biblioteca, um painel ou um diálogo estão abertos (para digitar na busca), nem com Ctrl/Alt/Meta. Repetição automática da tecla é ignorada; se o banco muda com a tecla pressionada, o pad é solto. Código: `ui/components/PadKeys.kt` (`PadKeyRegistry`), encaminhado pela janela em `Main.kt`. Outros bancos podem entrar depois.
- **Troca de saída de áudio (Windows):** ao trocar o dispositivo padrão (fone Bluetooth → alto-falante → fone com fio) o Windows podia parar a saída e o motor ficava mudo: CUE e play/pause não respondiam até reabrir o app. Agora o motor tem um **vigia** (`FxEngine::watchdogLoop`): a cada 300 ms confere se o dispositivo parou, foi interrompido ou ficou ~1 s sem callback de áudio e **reabre a saída no dispositivo padrão atual**, mantendo decks, faixas e efeitos (e a taxa de amostragem do motor). Testado no computador com um dispositivo parado por trás (`DeviceChangeTest`); **não validado** com fones reais no Windows.

### Comportamento corrigido junto (1.7.0)

- **SHIFT é uma trava:** um toque prende, outro solta (antes era preciso segurar o dedo).
- **Efeitos que param o deck** (Vinyl/Quick/Slow Brake, Brake Echo, Turntable Stop, Spinback, Spinback Echo, Reverse Spin, Start/Stop e os quatro *Out*): antes um segundo toque no pad **reiniciava** o efeito (o deck sempre acabava parado) e, depois da parada, o pad não fazia nada. Agora: **segundo toque durante a frenagem cancela** e a música volta à velocidade normal em ~0,22 s (nos *Out*, dentro da janela de captura o deck segue tocando e o eco já capturado termina sozinho); **segundo toque depois que o deck parou religa** a música (partida com rampa de ~0,35 s). Só vale para o mesmo pad e enquanto o deck não foi mexido; um PLAY/PAUSE manual esquece a parada. Testado no motor (`perf: second press cancels a stopping effect`).
- **Biblioteca (scroll):** deslizar para a direita só vira "carregar no deck" se o movimento for claramente horizontal (≥ 2× mais em x que em y); a deriva diagonal de um scroll com o polegar fica com a lista (antes travava a lista até soltar o dedo). Pressão longa para arrastar: 200 ms a mais que a do sistema.

## 1.4.0: pré-escuta, MIDI, tom e loops

### Pré-escuta (CUE no fone)
- Botão **🎧 CUE** em cada canal do mixer (vários ao mesmo tempo). O sinal é **pré-fader e depois do EQ/filtro/FX** (como num mixer de DJ): dá para ouvir a próxima música com o fader fechado.
- Painel **PRÉ-ESCUTA**: **MIX** (CUE ↔ MASTER) e **NÍVEL** do fone; saída:
  - **DESLIGADA** — saída estéreo normal (o cue não é ouvido).
  - **SPLIT** — uma saída estéreo com fio: **esquerdo = mix (mono), direito = fone (mono)**. Com um cabo Y: um lado na caixa, outro no fone.
  - **USB 4 CANAIS** — interface USB com ≥ 4 saídas: **1/2 = master, 3/4 = fone**. Sem interface, volta para DESLIGADA com aviso; se a interface é desconectada, o motor reabre na saída padrão em estéreo e o painel mostra o roteamento **real** (não o pedido).
- **Bluetooth:** o Android não oferece duas saídas de áudio independentes de forma confiável a um app; pré-escuta separada por Bluetooth **não é prometida**. SPLIT pelo Bluetooth funciona tecnicamente, mas os dois lados chegam ao mesmo aparelho.
- O master nunca é alterado pelo cue (verificado: bit-idêntico com e sem o barramento de cue). A gravação continua sendo só o master.

### MIDI
- `android.media.midi`: controladores **USB** (classe MIDI, via OTG) conectam sozinhos; **Bluetooth LE MIDI** com **PROCURAR BLUETOOTH MIDI** (pede a permissão de Bluetooth).
- Painel **MIDI**: toque numa função (PLAY, CUE, SYNC, 🎧, KEY, 8 HOT CUES, 8 PADS do sampler, LOOP 4, SAIR DO LOOP, FX 1/2, JOG toque/giro, PITCH, FADER, TRIM, EQ, FILTRO, CROSSFADER, MASTER, MIX da pré-escuta) e mexa no controle: **LEARN**. Jog: o tipo de encoder relativo é detectado (complemento de dois ou deslocado de 64). **INV** inverte; **SOFT TAKEOVER** evita saltos quando o knob físico está longe do valor do app. Mapeamento salvo em `midi.json`.
- As ações passam pelas mesmas funções do toque na tela (mesmas regras: CUE sem faixa não faz nada, etc.).
- Limitações: sem LEDs de retorno para o controlador; sem mapeamentos prontos de fabricantes; jog a 128 passos por volta (ajustável no código).

### Tom (Camelot)
- A análise da faixa agora também detecta o tom (chroma por picos espectrais + perfis de Krumhansl–Kessler). Aparece na biblioteca (`8A Am`) e no deck (código Camelot). Sem KEY, o código acompanha a mudança de pitch (±1 semitom a cada ~6 %); fica **verde** quando os dois decks são harmonicamente compatíveis (mesmo código, ±1, ou relativo maior/menor).
- **ANALISAR TUDO (BPM · TOM)** na biblioteca: analisa toda a biblioteca em segundo plano, uma faixa por vez, **pausando enquanto algum deck toca** (uma decodificação em andamento é abandonada e refeita depois). As faixas decodificadas ficam no cache (carregam na hora depois).
- Precisão: 24/24 tons em faixas sintéticas; em música real algoritmos desse tipo erram mais (tipicamente confundem relativo maior/menor ou quinta). Faixas analisadas antes da 1.4 são reanalisadas uma vez (BPM manual e grade editada são preservados).
- A posição desenhada na waveform agora compensa a latência de saída (o playhead fica onde o som está sendo ouvido).

### Loops (painel LOOPS)
- 4 slots com loops dos packs (ou importados): ▶ entra na próxima **batida** ou **compasso** da grade do deck master (ou na hora, sem deck com BPM); ■ para no fim do loop. **KEY** mantém o tom quando o deck tem outro BPM. Detalhes em `docs/SONS.md`.

### FX pads por deck (1.4.1)
Os 8 FX pads (modo FX dos pads) de cada deck aceitam qualquer um dos 74 efeitos, escolhidos separadamente em A e B: **SHIFT + pad** abre a lista do pad; "Restaurar os 8 padrões deste deck" volta para ECHO, REVERB, FLANGER, PHASER, SWEEP, REPEAT, CRUSH, BRAKE. Fica salvo em `dj.json` (`quickFx`). Trocar o efeito de um pad que está ligado desliga o efeito antigo. No MIDI, **FX PAD 1–8 · deck A/B** toca o efeito escolhido naquele pad.
