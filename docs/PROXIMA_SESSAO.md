# Próxima sessão — pendências do plano de evolução

O que já está pronto (até a 1.4.0): pré-escuta (SPLIT/USB 4 canais), MIDI com LEARN, tom + pré-análise da biblioteca, Sound Packs originais + loops no tempo do deck, Remix Studio com 4 stems e troca de bateria. Até a 1.3.0: DJ Mode completo (decks, BPM/grade, sync, quantize, roll/reverse, efeitos, sampler, gravação, **key lock WSOLA**), **biblioteca com pastas, renomear, arrastar e deslizar para o deck livre, dentro e fora do DJ Mode**. Detalhes em `CLAUDE.md` e `docs/DJ.md`.

## EM ANDAMENTO: expansão de DJ FX e Sound Effects (parar aqui e continuar)

**Pronto e testado no computador (sem regressão: dj 1258, studio 1037, cue 1017 verificações OK), ainda SEM UI e SEM testes próprios:**
- `dsp/DjPerformance.{h,cpp}`: ids `PerfFx` (28 efeitos), `TailFx` (echo 3/4 tempo, ping-pong 1/4, spiral 1/2→1/16, reverb Schroeder; desliga sozinho em silêncio), `PerfPost` (gate 1/8 e 1/16 travado na grade, sweep up HP 4 tempos, sweep down LP 4 tempos, filter drop 1/2 tempo, noise sweep 4 tempos, vinyl noise).
- `DjEngine`: comando `kPerf` (index = id, value 1 = aperta/liga, 0 = solta/desliga; soltar nunca é descartado). Efeitos de movimento no `renderDeck` (`motionStep`): vinyl/quick/slow brake, brake hold (slip, volta onde a música estaria), brake echo, turntable stop, start/stop, backspin (slip), spinback (+reverb), spinback echo, reverse spin, rewind / tape rewind / scratch rewind (caem no início do compasso), pitch drop/rise e scratch (segurar, slip). *_OUT: captura 1/4 tempo (reverb 1/2), o seco some e o deck pausa com a cauda tocando. Durante um movimento sem slip o deck não lidera/segue o SYNC nem dá relógio. `DeckState` ganhou `motion`, `perfPost`, `tail`.
- `dsp/SfxPlayer.{h,cpp}` em `DjEngine::sfx()`: 16 pads, ONE SHOT/HOLD/TOGGLE/LOOP, quantize off/1/16/tempo/compasso (até 1/32 atrasado toca na hora), ganho, pitch ±12, duração máx., envio reverb/delay compartilhado, choke, pad se re-dispara (sem empilhar), roubo de voz com fade (16 audíveis), STOP ALL 10 ms, sons com duração em tempos seguem o relógio. Mixado depois do crossfader com os loops; `pauseAll` para tudo.

**Falta (ordem):**
1. `dsp/SfxFactory.{h,cpp}`: catálogo de ~70 SFX sintetizados (chicote seco/reverb/grave, impactos graves/metálicos, explosão, impacto reverso, sub drop, bass drop; pistola engatilhando, clique de gatilho, recarga, disparo curto, rajada estilizada, mecanismo metálico; sirene policial wail/yelp, eletrônica, alarme, buzina, air horn, corneta de baile, apito/apito de samba, chamadas vocais por formantes "ei!", "ô!", "uh!"; motor acelerando, turbo/blow-off, derrapagem, freada, buzina de carro, passagem com doppler, moto, motor grave; laser, zap, glitch, estática de rádio, digital impact, synth hit, sub hit, electro sweep; snare build/roll e riser/downlifter/crash reverse com duração em tempos; funk: pontinho, bolha, corneta, trompete, gaita, sax stab, rave stab/hoover, assobio, grito, marcador vocal, tuin/montagem).
2. JNI: `nativeDjPerf(deck, id, on)` (= `command(kPerf)`), `nativeSfxRender(id, sr)`, `nativeSfxSet/Pad/Trigger/Release/StopAll/State`; exportar `motion/perfPost/tail` no `nativeDjState` (DeckLive.SIZE 22 → 25).
3. Kotlin: `state/DjPerf.kt` (28 efeitos: rótulo, família, HOLD/TOGGLE/ONE SHOT, cor), `studio/SfxBanks.kt` (bancos de fábrica FUNK SUBMUNDO, MANDELÃO, FUNK 150, FUNK RAVE, TRANSITIONS, DJ SIGNATURE FX, SIRENS & IMPACTS, PERSONAL SOUNDS; bancos do usuário; pad = som + modo + quantize + ganho + pitch + duração + reverb + delay; `sfx.json`), SFX como itens do `SoundLibrary` (busca, favoritos, pré-escuta, importação já existentes), carregar os pads no motor ao abrir o DJ.
4. UI do DJ: modos de pad **PERF** (2 páginas de 8 por deck, cor por família, aceso enquanto ativo) e **SFX** (banco atual, 8 pads + SHIFT = 16, nível do pad aceso), botão ■ STOP SFX, painel **SOUND FX** (bancos, editor do pad, catálogo com busca/favoritos/pré-escuta, importar).
5. Testes nativos (curvas de brake/spin, slip, *_OUT, gate na grade, sampler: modos, quantize, choke, roubo, STOP ALL, sem alterar BPM do deck, CPU de 16 vozes), JVM, UI, autoteste no Laboratório; docs (DJ.md, SONS.md com pesquisa de estilos e licenças), versão 1.5.0, APKs, push.

## Pendências, em ordem sugerida

1. **Assinatura da release 1.4.0**: a keystore (CN=FX Studio) não estava no ambiente da sessão 1.4.0. Assinar `entregas/FX-Studio-release-unsigned.apk` com a chave original (ou rodar `assembleRelease` com o `keystore.properties`) e substituir pelo `FX-Studio-release.apk`. Se a keystore se perdeu, decidir conscientemente uma nova chave (exige desinstalar o app no celular).
2. **Validação física no Redmi** (depende do aparelho): Validação › J completa, incluindo o **Autoteste 1.4** (stems: velocidade real; Remix com key lock: pior callback), SPLIT com fone com fio, interface USB 4 canais (se houver), controlador MIDI USB/BLE (se houver), gestos da biblioteca, tom em músicas reais, loops no compasso, troca de bateria no Remix, temperatura numa sessão longa.
3. **Remix com IA (opcional)**: avaliar um modelo de separação com licença compatível e versão quantizada (ex.: exportar para ONNX/TFLite) — só se o tempo e a temperatura no Snapdragon 685 forem aceitáveis; a interface já aceita stems externos (mesmo formato de cache). Alternativa: separar no computador e importar os stems.
4. **MIDI**: LEDs de retorno, mapeamentos prontos de controladores populares, sensibilidade do jog configurável na tela.
5. **Pré-escuta**: botão de "split" com o master em estéreo quando a interface tem 4 canais (hoje 1/2 estéreo + 3/4 estéreo); medidor de nível do fone.
6. **Sons**: tom dos packs ajustável (transposição), mais variações por gênero, exportar/compartilhar packs do usuário via manifesto.

## Prompt para iniciar a próxima sessão (copie e cole)

```
Projeto FX Studio (Android: Kotlin + Compose + C++/Oboe), repositório gxjosue7/fx-studio, branch main, pasta /home/user/fxstudio. Leia primeiro CLAUDE.md e docs/PROXIMA_SESSAO.md (estado, regras e pendências).

Regras: responda em pt-BR; trabalhe direto na main, sem branch separada; pode fazer push ao finalizar, publicar release e distribuir os APKs (release e debug, mesma assinatura, com SHA-256 no entregas/LEIA-ME.md); nunca versionar a keystore; não remova funcionalidades existentes; não substitua tecnologias importantes sem avaliar o impacto; não incorpore conteúdo protegido sem licença; separe teste automático (computador) de validação física (Redmi Note 13 4G) e nunca diga que algo foi validado fisicamente se não foi.

Objetivo: executar as pendências de docs/PROXIMA_SESSAO.md (assinatura da release 1.4.0 com a chave original, melhorias de MIDI/pré-escuta/sons, avaliação de IA para stems) e corrigir o que a validação física no Redmi apontar (relatórios do Laboratório que eu enviar). Conduza com autonomia; para cada item faça benchmark/pesquisa quando o plano pedir, implemente só o que for aceitável no Redmi Note 13 4G e documente as limitações. No fim, relatório: o que foi implementado, testado, desempenho, o que depende de validação física, pendências, commits e próximas prioridades.
```
