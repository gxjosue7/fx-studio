# Biblioteca de sons (Sound Packs)

Aba **Estúdio › SONS** e painel **LOOPS** no DJ Mode.

## Referências estudadas (o que foi aproveitado)

Comparação qualitativa feita a partir do conhecimento público dos produtos (sem copiar conteúdo, nomes de packs ou sons):

| Referência | O que oferece | Aproveitado no FX Studio |
|---|---|---|
| Splice, Loopmasters, Cymatics | catálogo grande por gênero/tipo, busca por BPM, tom e instrumento, pré-escuta imediata | filtros por gênero, categoria/tipo, faixa de BPM e busca por texto; ▶ instantâneo |
| Native Instruments (Maschine Expansions) | packs organizados por estilo com kits, one-shots e loops prontos para os pads | packs por gênero com one-shots + loops; "PAD" leva o som para um pad |
| DJcity, BPM Supreme | ferramentas e transições para DJ (intros, risers) | risers, impacts, transições e FX em todos os packs |
| djay, Serato, rekordbox, VirtualDJ | samplers/loops no tempo do deck, disparo quantizado | 4 slots de loop no relógio do deck, quantize por tempo/compasso, parada no fim do loop, key lock |

## Packs de fábrica (originais, gerados pelo app)

**Nenhum áudio de terceiros.** Cada som é sintetizado na hora pelo `SoundFactory` nativo a partir de uma receita determinística (gênero, tipo, BPM, compassos, tom, semente): baterias e one-shots com os 45 instrumentos do `DrumSynth`; baixos (808 com glide ou saw filtrado), **vocal chops por síntese de formantes** (vogais), risers, impacts, transições e FX sintetizados. Padrões rítmicos escritos para o projeto (convenções de gênero, não cópias de gravações). Licença: livre para usar nas músicas e mixagens do usuário.

11 packs × 17 itens = **187 sons**:

- Gêneros: Funk Tamborzão (130), Funk Mandelão (150), Boom Bap (90), Trap (140), Drill (142), House (124), Techno (132), EDM (128), Reggaeton/Latin (95), Pop/Dance (118), Percussão (110).
- Cada pack: 2 loops de bateria, loop de percussão, loop de baixo, vocal chop, kick, snare, clap, hi-hat, 2 percussões, virada, riser (4 compassos), impact, transição (2 compassos), 2 FX.
- Loops com duração exata de compassos inteiros (emendam sem cliques).

## Funções

- **Pré-escuta** (▶): AudioTrack próprio, independente do motor (toca junto com o que estiver tocando).
- **PAD**: o som vai para um pad dos Drums pelos **mesmos slots de sample** (Drum Pads, Drum Machine e sampler do DJ). Sem segundo armazenamento.
- **L1–L4**: carrega o loop num slot do DJ Mode. No painel **LOOPS** do DJ: ▶/■, quantize (LIVRE / TEMPO / COMP.), KEY (mantém o tom quando o deck tem outro BPM) e nível.
- **Importar**: WAV/MP3/AAC/FLAC/OGG (decodificadores do Android). Recusa com motivo: formato incompatível, silêncio, < 50 ms, > 60 s, mais de 2 canais. Sons > 2,5 s viram loop com BPM estimado pela duração (1/2/4/8 compassos entre 70 e 180 BPM). Vão para "Meus sons" (pack do usuário); packs próprios podem ser criados.
- **Packs oficiais futuros**: `PackManifest` valida um manifesto JSON (id, nome, versão, **licença obrigatória**, itens com arquivos dentro da pasta do pack, tipos conhecidos). Nenhum pack externo é distribuído.

## Loops sincronizados ao deck (`LoopPlayer`)

A posição do loop é **derivada do relógio de batidas** do deck master: `posição = ((batida − início) mod batidas_do_loop) / batidas_do_loop × quadros`. Por isso não há deriva: segue pitch, SYNC, nudge e correções de fase. Início na próxima batida ou compasso da grade (ou imediato sem relógio), parada imediata ou no fim do ciclo, fades de 4 ms. Com KEY, usa o mesmo WSOLA dos decks.

Medido no computador: loop renderizado a 130 BPM num deck a 124 BPM — começa no compasso, **todas as batidas a < 1 ms das batidas do deck por 20 s**, continua alinhado após +6 % de pitch; sem key lock o tom acompanha o tempo, com key lock fica (440 Hz ±1 %).

## Limitações

- A análise automática de BPM erra em padrões sincopados (tamborzão, trap, drill: acha 162/105/106 em vez de 130/140/142). Os packs levam o BPM nos metadados, então os loops não dependem dela; músicas do usuário nesses estilos podem precisar de ajuste manual da grade.
- Os sons sintetizados não substituem bibliotecas profissionais gravadas; são originais e livres.
