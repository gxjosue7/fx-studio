# Próxima sessão — pendências do plano de evolução

O que já está pronto (até a 1.3.0): DJ Mode completo (decks, BPM/grade, sync, quantize, roll/reverse, efeitos, sampler, gravação, **key lock WSOLA**), **biblioteca com pastas, renomear, arrastar e deslizar para o deck livre, dentro e fora do DJ Mode**. Detalhes em `CLAUDE.md` e `docs/DJ.md`.

## Pendências, em ordem sugerida

1. **Validação física no Redmi** (depende do aparelho, não é código): rodar Validação › J (autoteste com KEY: tom e pior callback de 2 decks, limite 1500 µs), Bluetooth/JBL, scratch, CUE, segundo plano, tela apagada, interrupções. Testar também os gestos novos da biblioteca (deslizar e segurar+arrastar) em dedo real e o scroll ao remover faixas.
2. **Pré-escuta (cue) em saída independente:** barramento de cue por deck; modos SPLIT (L = master mono, R = cue mono) e USB com 4 canais (1/2 master, 3/4 cue) quando o dispositivo tiver ≥ 4 canais; mix e nível do cue; UI; testes. Não prometer saída dupla por Bluetooth (o Android não oferece de forma confiável).
3. **MIDI/USB:** `android.media.midi` (USB e BLE), parser, motor de mapeamento com LEARN e persistência, ações (play, cue, jog, faders, EQ, pads, FX), UI de configuração, testes JVM.
4. **Análise musical:** detecção de tom (chroma + Krumhansl, notação Camelot); analisador em streaming para pré-analisar a biblioteca inteira, **pausado enquanto algum deck toca**; compensação visual da latência na waveform.
5. **Biblioteca de sons (Sound Packs):**
   - pesquisa de referência (Splice, Cymatics, Loopmasters, NI/Maschine, DJcity, BPM Supreme, djay, Serato, rekordbox, VirtualDJ) documentada;
   - **packs de fábrica originais gerados pelo próprio app** (sem conteúdo de terceiros): funk brasileiro (tamborzão, mandelão, 130/150), boom bap, trap/drill, house/techno, EDM, reggaeton/latin, pop/dance, percussão; tipos: loops de bateria, one-shots, kicks, snares, claps, hats, percussão, bass loops, vocal chops, fills, risers, impacts, transições, FX;
   - navegação por gênero/categoria, busca, filtros (BPM/tipo/instrumento), pré-escuta, importação com detecção de formato incompatível, packs próprios, troca de sample por pad;
   - integração com Drum Pads, Drum Machine e DJ Mode; **loops sincronizados ao BPM do deck** (fase/quantize, disparo sincronizado e livre, sem cliques; reaproveitar `KeyLock`); estrutura pronta para packs oficiais futuros;
   - nova aba "Estúdio" (Remix + Sons), sem duplicar motores, bibliotecas nem armazenamento.
6. **Remix Studio (4 stems: vocal, bateria, baixo, outros):** pesquisar Demucs, Spleeter e Open-Unmix (licença, CPU/GPU, memória, temperatura, tempo, qualidade no Redmi Note 13 4G); implementar separação DSP (HPSS) com interface para um backend de ML; tocar mix completo ou stems, volume, MUTE/SOLO, FX por stem, sincronização, exportar stems e mix; **substituição de bateria** com samples dos Drum Pads ou padrões da Drum Machine (ex.: tirar a bateria e colocar funk a 150 BPM em sincronia); sem multitrack complexo.
7. **Fechamento:** estender o Laboratório, regressão completa (nativa + JVM em segundo plano), docs, versão, APKs (mesma assinatura), commits, push em `main`, relatório final.

## Prompt para iniciar a próxima sessão (copie e cole)

```
Projeto FX Studio (Android: Kotlin + Compose + C++/Oboe), repositório gxjosue7/fx-studio, branch main, pasta /home/user/fxstudio. Leia primeiro CLAUDE.md e docs/PROXIMA_SESSAO.md (estado, regras e pendências).

Regras: responda em pt-BR; trabalhe direto na main, sem branch separada; pode fazer push ao finalizar, publicar release e distribuir os APKs (release e debug, mesma assinatura, com SHA-256 no entregas/LEIA-ME.md); nunca versionar a keystore; não remova funcionalidades existentes; não substitua tecnologias importantes sem avaliar o impacto; não incorpore conteúdo protegido sem licença; separe teste automático (computador) de validação física (Redmi Note 13 4G) e nunca diga que algo foi validado fisicamente se não foi.

Objetivo: executar as pendências do plano, na ordem de docs/PROXIMA_SESSAO.md: (2) pré-escuta em saída independente (split cue / USB 4 canais), (3) MIDI/USB com mapeamento e LEARN, (4) detecção de tom e pré-análise da biblioteca sem atrapalhar a reprodução, (5) biblioteca de sons com packs originais e loops sincronizados ao deck, (6) Remix Studio com 4 stems, mute/solo, FX por stem e substituição de bateria, (7) fechamento com testes, docs, APKs e push. Conduza com autonomia; para cada item faça benchmark/pesquisa quando o plano pedir, implemente só o que for aceitável no Redmi Note 13 4G e documente as limitações. No fim, relatório: o que foi implementado, testado, desempenho, o que depende de validação física, pendências, commits e próximas prioridades.
```
