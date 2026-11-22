# DJ Mode

Duas decks independentes com mixer de DJ, tocando faixas do próprio celular. Aba **DJ** (ícone de disco): a tela gira para **paisagem**, esconde as barras do sistema e mantém a tela ligada. **SAIR** (ou voltar) restaura a orientação anterior e a aba de onde você veio.

![DJ Mode](screenshots/30-dj-mode.png)

Layout por convenção de controladora de DJ de dois canais (referência: DDJ-1000): jog no centro de cada deck com display (BPM, pitch, tempo decorrido/restante); IN/OUT/loop e beat jump no alto à esquerda; CUE e PLAY embaixo à esquerda; 8 pads de performance abaixo do jog; tempo fader na borda direita; mixer central com TRIM/HI/MID/LOW/FILTER, VU, faders de canal, assign A/THRU/B e crossfader.

## Spotify, foco de áudio e segundo plano

- Ao entrar, o FX Studio pede o **foco de áudio**: o Spotify (e qualquer player) **pausa**. O DJ Mode não mistura com outros apps.
- **Ligação / aviso de navegação** (perda temporária): os decks que estavam tocando pausam e **retomam** quando o foco volta.
- **Outro player começou a tocar** (perda definitiva): os decks pausam e **não** retomam sozinhos. Ao apertar PLAY o foco é pedido de novo.
- **Notificação que pede "duck"**: o master desce 12 dB e volta depois (indicador DUCK).
- **Fone ou Bluetooth desconectado**: os decks pausam (nunca vão parar no alto-falante tocando).
- **Segundo plano**: com a tela apagada ou outro app aberto, a música continua (serviço em primeiro plano `mediaPlayback`, notificação "DJ Mode · A ▶ Faixa · B ⏸"). **Parar** na notificação desliga o motor e pausa os decks; **All Off** pausa os decks.
- Ao sair do DJ Mode, os decks pausam, o motor do DJ desliga e o foco é devolvido (o Spotify pode voltar a tocar).

## Biblioteca

![Biblioteca](screenshots/31-dj-biblioteca.png)

- **+ ARQUIVOS** (vários de uma vez) e **+ PASTA** (lida recursivamente, até 5000 faixas) usam **somente o seletor do Android**: nenhuma permissão de armazenamento ou de mídia é pedida. O acesso fica guardado (permissão persistente do documento).
- Formatos: o que o celular decodifica (MP3, M4A/AAC, FLAC, WAV, OGG, Opus…). Título, artista, álbum e duração vêm dos metadados (ou do nome do arquivo).
- Busca por título/artista/álbum (sem acento), ordenação (Recentes, Título, Artista, BPM, Duração, Mais tocadas), **Histórico**, **Pastas** (atualizar/remover), remover faixa, BPM ×2/÷2.
- **A / B** carrega a faixa no deck. Um deck **tocando** nunca é substituído sem confirmação.

## Carregamento

A faixa é decodificada **uma vez** para um cache de PCM 16-bit estéreo (≈ 10 MB por minuto a 44,1 kHz) mapeado em memória: busca, hot cues e loops são exatos na amostra e faixas longas não ocupam a RAM. O deck **pode tocar enquanto decodifica** (se a agulha alcançar o fim do trecho decodificado, o deck fica em "buffering"). Na segunda vez a faixa abre instantaneamente. Cache em `cache/dj`, até 2 GB (as menos usadas saem primeiro; as faixas carregadas nunca).

## Deck

| Controle | Comportamento |
|---|---|
| **PLAY** | play/pausa no toque (sem atraso de "tap"), com rampa de 4 ms (sem clique). |
| **CUE** | parado: marca o cue aqui e toca enquanto segurar; ao soltar volta ao cue. Tocando: volta ao cue e pausa. |
| **HOT CUE** (pads A–H) | pad vazio: grava o ponto exato em que está tocando. Pad gravado: salta e toca. **SHIFT + pad** apaga. |
| **LOOP** (pads) | 1/4, 1/2, 1, 2, 4, 8, 16, 32 batidas; tocar o loop ativo sai dele. **IN / OUT / 4 BEAT / EXIT** à esquerda. |
| **JUMP** (pads) | −16, −8, −4, −1, +1, +4, +8, +16 batidas. **BEAT JUMP ◀ ▶**: ±4 (com SHIFT, ±1). |
| **Jog — prato** | tocar = scratch: a música segue o dedo (1 volta = 1,8 s, como um disco de 33⅓). Parado, é busca precisa. |
| **Jog — borda** | tocando: pitch bend temporário (acelera/freia para acertar a batida). Parado: avanço curto audível. |
| **Tempo fader** | ±8 % (padrão), ±16 % ou ±50 % (botão abaixo). **Para baixo = mais rápido** (convenção Pioneer). Duplo toque zera. Pitch convencional (o tom acompanha a velocidade; sem key lock). |
| **TAP** | toque no ritmo (4+ toques): grava o BPM da faixa já descontando o pitch. |
| **Waveform** (topo) | rolagem com a agulha no centro, cue (▲ laranja), hot cues e loop; duplo toque troca o zoom (4/8/16 s). |
| **Visão geral** (no deck) | faixa inteira; toque busca com o deck parado; **tocando exige toque longo** (sem saltos acidentais). |

Loops e saltos em batidas usam o BPM da faixa; sem BPM conhecido usam 120 BPM. A detecção automática de BPM/beatgrid vem na próxima etapa.

## Mixer

- **TRIM** −24…+12 dB · **EQ isolador** de 3 bandas (cruzamentos 250 Hz e 2,5 kHz, Linkwitz-Riley 4ª ordem): à esquerda **corta totalmente** a banda, centro plano, à direita +6 dB · **FILTER** (esquerda passa-baixas, direita passa-altas). Duplo toque centraliza qualquer knob.
- **Fader de canal** com arraste relativo (tocar nunca faz o volume pular), **VU** por canal e master.
- **Crossfader** com curvas **SUAVE** (potência constante), **LINEAR** e **CORTE** (scratch), assign **A / THRU / B** por canal; duplo toque centraliza.
- **MASTER** −24…+6 dB, seguido do limitador do app.

## Persistência

`dj.json` guarda biblioteca, pastas, histórico, contagem de execuções, BPM, cue e hot cues de cada faixa, mixer e o que estava em cada deck. Ao entrar de novo, os decks voltam carregados e **pausados** no início (nada toca sozinho).

## Arquitetura (resumo)

- `DjEngine` (C++): 2 decks + mixer dentro do mesmo fluxo Oboe (`Source::Dj`, modo exclusivo quando disponível), seguido do master compartilhado (limitador). Interpolação cúbica para velocidade variável; crossfade de 3 ms em saltos; comandos com carimbo de tempo (comando com mais de 250 ms é descartado; pausar nunca); faixas e efeitos trocados por ponteiros atômicos e liberados fora da thread de áudio. Sem alocação, lock ou syscall no callback.
- `DjTrack`: cache PCM mapeado, escrita progressiva, contagem de referências; cue/hot cues salvos viajam com a faixa (aplicados mesmo se o motor ainda não estiver rodando).
- `DjController` (Kotlin): biblioteca, carregamento (o mais recente vence; carregamentos antigos são cancelados), marcas, mixer, foco, histórico. `MediaCodecTrackDecoder` decodifica fora da thread de áudio. `DjStore` grava o JSON fora da thread de UI.
- Ver [`ARCHITECTURE.md`](ARCHITECTURE.md) e os testes em [`TESTING.md`](TESTING.md).

## Limitações desta etapa

- **Validação física pendente**: nada foi tocado ainda no Redmi com JBL. Ver o protocolo em [`VALIDACAO_REDMI.md`](VALIDACAO_REDMI.md) (seção DJ).
- Sem **BPM automático, beatgrid, SYNC e quantize** (próxima etapa). Hoje o BPM vem do TAP.
- Sem **key lock** (decisão aprovada: pitch convencional), sem **pré-escuta em fone separado** (split cue), sem UI de **efeitos de DJ** e **sampler** (os slots de FX por deck e master já existem no motor), sem **gravação** e sem modo de validação "J" no Lab.
- Bluetooth adiciona a própria latência (150–250 ms típicos) a tudo, inclusive scratch e CUE.
