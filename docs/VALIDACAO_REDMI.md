# Protocolo de validação no Redmi Note 13 4G + JBL

Testes **reproduzíveis**, feitos dentro do app (aba **Validação**). Cada modo gera um relatório (`.md` + `.json`), salvo no aparelho e compartilhável. Use o **mesmo** procedimento sempre: mesma música, volume e distância.

## Preparação (sempre igual)

1. Instale `FX-Studio-release.apk` (ou o debug).
2. Conecte a JBL por Bluetooth. Volume de mídia do celular em ~70%, JBL em volume moderado.
3. Spotify oficial: escolha **uma música fixa** com bateria marcada e anote o nome.
4. Celular a ~30 cm da JBL, ambiente silencioso, sem falar durante as medições (elas usam o microfone).
5. No FX Studio, conceda **Microfone** e **Notificações** quando solicitado.

## Modo I — Modo Independente (FX Pads)

1. Aba **Efeitos** → **MODO INDEPENDENTE** → **ATIVAR MESA**. Dê play no Spotify.
2. **Validação → I → INICIAR NOVO TESTE**: *Preparação*, *Latência*, *Vários pads*, *Mudança de rota* (troque a saída durante os 40 s), *Escuta guiada*.
3. Questionário → salvar/compartilhar.

## Modo D — Drums (Drum Pads e Drum Machine)

1. **Efeitos › Modo Independente › DRUM PADS › ATIVAR**. Escolha um kit com bumbo, caixa e chimbal (ex.: Trap ou Rock). Dê play no Spotify.
2. **Validação → D → INICIAR NOVO TESTE** e execute em ordem:
   - *Preparação* e *Latência* (microfone perto da JBL).
   - *Nenhum pad toca sozinho*: **não toque em nada** por 20 s. Deve dar **0 batidas**; se algo disparar, o relatório diz qual pad, se havia Repeat ativo e o valor do Random Percussion.
   - *Drum Machine + efeitos + mudança de BPM*: 30 s a 140 → 90 → 170 BPM; mede precisão do andamento (aprovado entre 95% e 105%), CPU do callback (< 80%), XRuns e eventos perdidos. Seu padrão é restaurado.
   - *Segundo plano*: ao executar, saia do app (Início) ou bloqueie a tela por ~20 s e volte. Conta os passos tocados com o app oculto.
   - *Mudança de rota*: durante 40 s, desligue e religue o Bluetooth da JBL.
   - *Recuperação após interrupção*: durante 40 s, toque um vídeo em outro app, receba uma notificação ou ligação.
   - *Persistência*: execute, feche o FX Studio (remova dos recentes), reabra e execute de novo; as assinaturas devem ser iguais.
   - *Escuta guiada*: toque bumbo, caixa, chimbal fechado/aberto, palmas, prato, tom e o Drum Fill.
3. Questionário (9 perguntas, incluindo "algum pad tocou sozinho?") → salvar/compartilhar.

O Modo D só é aprovado com **todas** as medições aprovadas e todas as respostas boas. Spotify + Bluetooth só pode ser considerado validado depois deste teste no aparelho.

## Modo J — DJ Mode (sem computador, tudo pelo app)

**Antes:** na aba **DJ**, adicione algumas músicas (BIBLIOTECA › + PASTA) e carregue **uma em cada deck** (de preferência com batida marcada; espere o BPM aparecer). Conecte a JBL. Volte e abra **Validação › J › INICIAR NOVO TESTE**. O motor do DJ é ligado pelo próprio teste e os decks voltam pausados no fim de cada etapa.

Automáticas (o app faz sozinho; deixe o celular parado):
1. **Preparação** — confere decks carregados, BPM, foco de áudio e saída.
2. **Autoteste do motor no aparelho** — ~5 s: análise de BPM, posição, SYNC, EQ, crossfader, os 22 efeitos do DJ em deck e master, quantize do sampler, gravação, key lock (tom e pior callback de 2 decks com KEY) e folga de CPU **no processador do seu Redmi**.
2b. **Autoteste 1.4** — alguns segundos: isolamento da pré-escuta, detecção de tom, velocidade e exatidão da separação em 4 stems (mostra a estimativa para uma faixa de 5 min), Remix com 4 stems + key lock + efeitos (pior callback; acima de 2000 µs fica ATENÇÃO: use o Remix sem KEY LOCK se houver falhas), loops na grade do deck e os 154 tipos de som de fábrica.
3. **Sessão ao vivo de 30 s** — os dois decks tocam juntos (SYNC se houver BPM), com efeitos nos decks e no master, pads do sampler e gravação. Mede CPU, falhas de buffer, memória, sincronia e o arquivo gravado. (Usa o seu som: baixe o volume se quiser.)

Físicas (pedem uma ação sua):
4. **Latência** — microfone perto da JBL; mede o atraso real até a caixa (base para avaliar CUE e scratch pelo Bluetooth).
5. **Troca de rota** — durante os 40 s, desligue o Bluetooth da JBL (os decks devem **pausar**, sem ir para o alto-falante) e religue.
6. **Segundo plano** — ao executar, abra outro app em até 5 s e fique nele ~20 s.
7. **Tela apagada** — ao executar, apague a tela em até 5 s, espere ~20 s e desbloqueie.
8. **Interrupções** — durante os 40 s, receba uma ligação (deve pausar e voltar sozinho) ou dê play num vídeo em outro app (deve pausar e **não** voltar).
9. **Sessão longa (10 min)** — deixe tocando; mede CPU, falhas e memória ao longo do tempo. Avalie você o aquecimento.
10. **Escuta guiada** — na aba DJ faça cada ação da lista (deck A/B, crossfader, EQ, filtro, SYNC, efeito no deck e no master, ROLL, scratch, sampler, ouvir a gravação) e marque o que ouviu. Itens da 1.4: **PRÉ-ESCUTA SPLIT** (fone com fio: esquerdo = mix, direito = deck com 🎧; pode usar um cabo Y para a caixa), **USB 4 canais** (só se tiver a interface), **MIDI** (só se tiver controlador: LEARN de PLAY e de um fader), **tom** no deck depois de ANALISAR TUDO, **LOOP** de pack entrando no compasso e **Estúdio** (separar, MUTE/SOLO, trocar bateria em sincronia). Marque "Não ouvi" no que não tiver hardware para testar e anote no campo de observações.

Questionário (10 perguntas) → **SALVAR / COMPARTILHAR** o relatório (.md e .json). O modo J só é aprovado com **todas** as etapas aprovadas, latência medida e respostas boas; o relatório separa o que foi automático do que dependeu de você e marca como **NÃO EXECUTADO** o que não rodou.

## Modo A — Captura paralela

1. Aba **Efeitos** → fonte **Captura** → saída **Paralela** → **INICIAR CAPTURA** → autorize ("tela inteira").
2. Volte ao Spotify e dê play. Volte ao FX Studio → **Validação → A → INICIAR NOVO TESTE**.
3. Execute em ordem: *Preparação*, *Sinal capturado*, *Duplicação e atraso*, *Latência*, *Efeito audível*.
4. *Escuta guiada*: ligue cada efeito, ouça ~5 s na JBL e marque Ouvi / Não ouvi / Com problema.
5. Responda o questionário → **SALVAR** → **COMPARTILHAR** (envie o texto).

## Modo B — Captura com substituição

1. Com a captura ativa (como no Modo A), troque a saída para **Completa**.
2. Silencie **somente o Spotify** no volume por app do HyperOS: *Configurações › Som e vibração › Assistente de som › Ajustar som de mídia em vários apps*. O nome pode variar por versão. Mantenha o volume de mídia geral alto.
3. **Validação → B → INICIAR NOVO TESTE** e execute todas as etapas. A etapa decisiva é *Captura com o Spotify mudo*.
4. Escuta guiada + questionário → salvar/compartilhar.
5. Ao terminar, restaure o volume do Spotify.

## Modo C — Direto

1. Pare a captura (não é usada). Dê play no Spotify.
2. Com o FX Studio aberto, **pause e retome** a música (para o Spotify anunciar a sessão), **ou** abra *Spotify › Configurações › Reprodução › Equalizador*.
3. **Validação → C → INICIAR NOVO TESTE** → *Sessão detectada*, *Anexar*, *Efeito audível*.
4. Se a sessão não for detectada, execute *Sessão global 0*.
5. Escuta guiada + questionário → salvar/compartilhar.

## Medições automáticas: como interpretar

| Medição | Método | Aprovado quando |
|---|---|---|
| Sinal capturado | Nível da captura por 5 s | pico > −50 dBFS |
| Duplicação (A) | GCC-PHAT entre a captura e o microfone, com a cópia muda e com a cópia ativa | informa a defasagem da cópia em ms |
| Original silenciado (B) | Mesmo método: com a cópia muda deve haver **silêncio**; com a cópia ativa, **um único** pico | sem pico do original |
| Latência | 5 cliques de 2 kHz injetados na saída, detectados no microfone (inclui Bluetooth) | ≥ 3 cliques detectados |
| Efeito audível (A) | Repetição do Echo 400 ms detectada no microfone no atraso esperado | pico encontrado ± 35 ms |
| Efeito audível (B/C) | Razão agudos/graves com Low Pass 400 Hz ligado × desligado | queda ≥ 8 dB |

## Registro de resultados (preencher)

Os resultados do modo J vêm no relatório exportado pelo app (Validação › J › compartilhar). Cole aqui ou envie o arquivo.


| Data | Spotify (versão) | HyperOS (build) | Modo | Veredito do app | Latência (ms) | Defasagem da cópia (ms) | Observações |
|---|---|---|---|---|---|---|---|
| | | | I | | | — | |
| | | | D | | | — | |
| | | | A | | | | |
| | | | B | | | | |
| | | | C | | | | |

### Efeitos confirmados por modo (escuta guiada)

| Efeito | A | B | C |
|---|---|---|---|
| Echo | | | n/a |
| Hall Reverb | | | (Reverb direto) |
| Ping Pong / Tape Delay | | | n/a |
| Shimmer Reverb | | | n/a |
| Flanger / Phaser | n/a | | n/a |
| Low Pass / High Pass | n/a | | |
| Distortion / Pitch Shifter / Tape Stop | n/a | | n/a |
| Tremolo / Auto Pan / Auto Filter | n/a | | |

Envie os relatórios compartilhados pelo app. Com eles dá para ajustar a matriz efeito × modo com dados reais e priorizar a evolução da biblioteca nos efeitos compatíveis com o modo aprovado.

## Testes instrumentados (opcional, via USB)

Com a depuração USB ativada e o Redmi conectado ao computador:

```bash
./gradlew connectedDebugAndroidTest
```

Eles verificam no aparelho: carregamento da biblioteca nativa, fluxo Oboe rodando e produzindo áudio, os 60 efeitos simultâneos estáveis, liga/desliga de cada efeito com parâmetros extremos, bypass e injeção de clique, e benchmark de CPU no Snapdragon 685.
