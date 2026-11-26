# DJ FX e Sound FX (1.5.0)

Duas ferramentas novas no DJ Mode, sem sair dos decks:

- **PERF** (modo dos pads de cada deck): 28 efeitos de performance que agem **no deck**: brakes, spins, rewinds, pitch, echo out, gate, sweeps…
- **SFX** (modo dos pads): 16 pads de **sons disparados por cima da música** (chicotes, sirenes, corneta, engatilhar, chamadas, impactos…), em bancos por estilo. Deck A mostra os pads 1–8 e deck B os 9–16: os 16 ficam à mão ao mesmo tempo.

Configuração no painel **FX · SAMPLER**: abas **SOUND FX** (bancos, pads, sons) e **PERFORMANCE** (quais efeitos ficam em cada pad PERF de cada deck, LATCH).

## Efeitos de performance (processamento real, `DjPerformance.cpp` + `DjEngine::motionStep`)

| Família | Efeito | O que faz | Toque |
|---|---|---|---|
| Brake | Vinyl Brake | velocidade cai linearmente até parar em 1 tempo (o tom desce junto, como vinil) | 1 toque |
| | Quick Brake | parada em 1/4 de tempo | 1 toque |
| | Slow Brake | curva cosseno em 4 tempos | 1 toque |
| | Brake Hold | para em 1/2 tempo e **sustenta parado**; ao soltar, sobe em 60 ms e volta **onde a música estaria** (slip) | segurar |
| | Brake Echo | brake de 2 tempos com eco 3/4 que continua depois da parada | 1 toque |
| | Turntable Stop | desligar o prato: 1,4 s com leve "wow" | 1 toque |
| | Start / Stop | tocando: desliga o motor (0,8 s); parado: partida (0,45 s) | 1 toque |
| Spin | Backspin | puxão para trás (até −3,5×) desacelerando em 1 tempo e **volta no tempo** (slip) — o clássico antes do drop | 1 toque |
| | Spinback / Spinback Echo | giro para trás de 2 tempos que termina parado, com reverb / eco | 1 toque |
| | Reverse Spin | toca ao contrário desacelerando | 1 toque |
| | Rewind / Tape Rewind / Scratch Rewind | volta rápido (fita: acelera exponencial; scratch: 2 vai-e-volta antes) e **recomeça no início do compasso** | 1 toque |
| Pitch | Pitch Drop / Pitch Rise | uma oitava abaixo / até o dobro em 1 tempo; ao soltar, volta no tempo | segurar |
| | Scratch | vai-e-volta de 1/2 tempo enquanto segura; volta no tempo | segurar |
| Echo out | Echo Out / Delay Out / Spiral Echo / Reverb Out | o deck para depois de capturar 1/4 tempo (reverb: 1/2) e o eco (3/4), ping-pong (1/4), espiral (1/2 → 1/16, acelerando e subindo) ou reverb continua até sumir | 1 toque |
| Filtro | Gate 1/8, Gate 1/16 (transform) | abre/fecha o som travado na grade | segurar |
| | Sweep Up / Sweep Down | passa-altas sobe / passa-baixas desce em 4 tempos | segurar |
| | Filter Drop | passa-baixas fecha em 1/2 tempo | segurar |
| Textura | Noise Sweep | riser de ruído de 4 tempos por cima, termina sozinho | 1 toque |
| | Vinyl Noise | chiado + estalos | liga/desliga |

Efeitos que **terminam parando o deck** (brakes, Turntable Stop, spinbacks, Reverse Spin, Start/Stop, Echo/Delay/Spiral/Reverb Out): **tocar de novo no mesmo pad** durante o efeito o **cancela** (volta ao normal) e, depois que o deck parou, **religa** a música.

- **LATCH** (aba PERFORMANCE): os efeitos de segurar ficam ligados até tocar de novo.
- Leitura em velocidade alta com o mesmo anti-aliasing do scratch; perto de parado o som some (sem "DC"); durante um efeito de movimento o deck não lidera nem segue o SYNC; "soltar" nunca é descartado (como ROLL/CUE).
- Já existiam e continuam: ROLL/slip roll, REV/censor, os 74 efeitos dos slots (flanger, phaser, bitcrusher, distortion, lo-fi, vinyl, tape stop, stutter, beat repeat, ping pong…) e os 8 FX pads configuráveis por deck (1.4.1).

## Sound FX (`SfxFactory.cpp`: 74 sons sintetizados pelo app — legado; ver direção em `docs/SONS.md`)

Nenhum sample de terceiros. Cada som é gerado por síntese/processamento (osciladores, ruído filtrado, modos metálicos inarmônicos, vozes por formantes, motor por pulsos de combustão, instrumentos do `DrumSynth`, reverb/eco do próprio motor).

| Categoria | Sons |
|---|---|
| Chicotes e impactos | chicote, chicote + reverb, chicote grave, chicote duplo, impacto grave, impacto metálico, batida metálica, explosão cinematográfica, impacto reverso, sub drop, bass drop, boom cinematográfico |
| Mecânicos e ação (design sonoro estilizado) | engatilhando, clique de gatilho, recarga, disparo curto, rajada, mecanismo metálico, engatilhar + clique |
| Sirenes e chamadas | sirene policial (wail), yelp, eletrônica (dois tons), alarme, buzina elétrica, air horn, air horn triplo, corneta de baile, apito, apito de samba, "Ei!", "Ô!", "Uh!", vocal chop "Ah" |
| Automotivos | motor acelerando, turbo + blow-off, derrapagem, freada, buzina de carro, carro passando (doppler e pan), moto, motor grave |
| Eletrônicos | laser, zap, glitch, estática de rádio, impacto digital, synth hit, sub hit, electro sweep |
| Transições (seguem o BPM) | riser 4 tempos, downlifter 2, snare build 4 (1/4 → 1/32), snare roll 2, crash reverso 1, noise sweep 2, filter drop |
| Funk brasileiro | pontinho, pontinho duplo, tuin, bolhas, corneta, trompete, gaita, sax, stab rave (hoover), assobio "fiu-fiu", grito "Uuu!", marcador "Tá!", virada com voz, montagem (MTG), tamborzão, sino submundo, grave 808, "Ei!" com eco |

Os sons com duração em tempos (risers, builds, rolls, crash reverso, virada) leem a posição pelo relógio de batidas do deck: terminam exatamente no tempo forte em qualquer BPM.

### Bancos de fábrica (16 pads cada)

FUNK SUBMUNDO (escuro: sino, grave 808, chicote grave, estática, glitch, engatilhar), MANDELÃO (grave, tuin, pontinhos, chicote, montagem, vocal chop), FUNK 150 (tamborzão, corneta, air horn, chamadas, virada com voz, snare build/roll, apito de samba), FUNK RAVE (stab hoover, synth hit, laser, sweeps, sirene eletrônica), TRANSITIONS, DJ SIGNATURE FX (air horns, chamadas, metais, assobios), SIRENS & IMPACTS (sirenes em grupo de corte, automotivos, explosões), PERSONAL SOUNDS (vazio, para os seus sons).

Referência de estilos usada para montar os bancos (sem copiar faixas): funk carioca/tamborzão (~130 BPM, tambor/atabaque, pontinhos e chamadas), funk 150 (aceleração para 150 BPM que se popularizou nos bailes do Rio), mandelão (SP: minimalista, grave 808 pesado, "tuin", montagens com voz repetida), funk rave (mistura com sintetizadores de rave/hardstyle) e submundo/bruxaria (estética escura e distorcida). MTG = montagem.

### Pads, banco e importação

- Cada pad: som, **modo** (ONE SHOT, HOLD, TOGGLE, LOOP), **quantize** (livre, 1/16, tempo, compasso do deck que toca; até 1/32 atrasado toca na hora), **volume**, **pitch** (±12 st), **duração** máxima, envio para **reverb** e **delay** (sincronizado ao BPM), **grupo de corte** (sirenes cortam umas às outras).
- Vozes: 16 audíveis, um pad se re-dispara sem empilhar, a voz mais antiga é roubada com fade, **STOP ALL** (ou SHIFT + pad SFX) silencia em ~10 ms, PAUSA GERAL também para tudo. Disparar um som nunca altera posição nem BPM dos decks (testado).
- Bancos: escolher, criar, duplicar (para personalizar um de fábrica), apagar os seus, restaurar os de fábrica. Tudo salvo em `sfx.json`.
- Catálogo: busca, categorias, ★ favoritos, ▶ pré-escuta, USAR, **IMPORTAR** (WAV, MP3, AAC, FLAC, OGG… até 60 s, com motivo quando recusa) — os importados também aparecem em Estúdio › SONS (pack "Meus sons"). "MEUS / PACKS" mostra também os 187 sons dos packs de fábrica.
- MIDI: **PERF PAD 1–16** por deck, **SOUND FX PAD 1–16** e **SOUND FX: PARAR TUDO** (LEARN).

## Pesquisa e licenças

Organização inspirada em bibliotecas de DJ/produção (Splice, Cymatics, Loopmasters, Native Instruments, coleções de DJ drops): categorias por função (impactos, transições, sirenes, vocais, FX), bancos por estilo, favoritos e pré-escuta. **Nenhum arquivo dessas bibliotecas foi usado**: as licenças "royalty-free" delas permitem usar os samples dentro de músicas, mas em geral não permitem redistribuir os arquivos originais isoladamente (como dentro de um app). Bancos CC0 (ex.: Freesound) exigiriam verificar a licença de cada arquivo; optou-se (na 1.5.0) por **síntese própria** para todos os 74 sons. **Decisão revista em 2026-11-26:** a síntese não atingiu a qualidade esperada; a direção agora é **samples reais com licença de redistribuição (prioridade CC0)** — ver `docs/SONS.md` (§3–§7). Os 74 sons sintetizados ficam como conteúdo básico/legado; não criar novos sons simulados.

## Desempenho (computador) e o que falta validar no aparelho

- Sampler com 16 vozes + reverb + eco: ~300× tempo real; pior bloco de 192 quadros 94 µs no autoteste.
- Os 74 sons são gerados em ~0,5 s no total (o mais lento ~35 ms), fora da thread de áudio, quando o banco é carregado.
- **Depende do Redmi:** pior callback real do sampler e dos efeitos (Validação › J › Autoteste 1.4/1.5), escuta dos sons pela JBL, resposta dos pads ao toque, uso prolongado.
