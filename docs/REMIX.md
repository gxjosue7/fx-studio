# Remix Studio — separação em 4 stems no Redmi Note 13 4G

Aba **Estúdio › REMIX**. Pega uma faixa da biblioteca do DJ, separa em **vocal, bateria, baixo e outros**, toca os 4 em sincronia com volume, MUTE/SOLO, 1 efeito por stem, tempo (BPM alvo + key lock) e **troca de bateria** (a Drum Machine dos Drums toca no relógio da faixa). Exporta os stems (WAV), o mix dos stems (WAV, sem FX) e o resultado completo (com FX e bateria) pela gravação em tempo real.

## Estudo: Demucs, Spleeter e Open-Unmix

| | Demucs v4 (HT-Demucs) | Spleeter (Deezer) | Open-Unmix (sigsep) |
|---|---|---|---|
| Código | MIT | MIT | MIT |
| Pesos | etiqueta MIT no repositório, mas há questionamento aberto porque o treino usa MUSDB (uso de pesquisa) + 800 músicas extras | MIT segundo o artigo JOSS; ambiguidade sobre os pesos ainda sem resposta oficial | **UMX-L: CC BY-NC-SA 4.0 (não comercial)**; UMX-HQ treinado só no MUSDB |
| Qualidade (SDR médio MUSDB18-HQ, publicado) | ~9,0 dB (9,2 dB a versão fine-tuned) | bem abaixo do Demucs | intermediária |
| Tamanho | export ONNX ≈ 316 MB (≈ 166 MB com pesos fp16), relatado por terceiros | checkpoints TensorFlow 1 (2019) | LSTM por alvo, menor que o Demucs |
| No Snapdragon 685 (CPU 4×A73 + 4×A53, Adreno 610) | inviável em tempo útil sem aceleração: modelo híbrido transformer, centenas de MB e memória de pico alta; minutos por música e aquecimento | possível com TFLite, mas qualidade fraca e licença dos pesos incerta | UMX-L vetado (licença não comercial); UMX-HQ dá resultado modesto |

Fontes: [README do Demucs](https://raw.githubusercontent.com/adefossez/demucs/main/README.md), [artigo Hybrid Transformers (9,00/9,20 dB)](https://ar5iv.labs.arxiv.org/html/2211.08553), [discussão da licença dos pesos HT-Demucs](https://huggingface.co/adefossez/HTDemucs/discussions/1), [export ONNX do HT-Demucs (tamanhos)](https://huggingface.co/adowu/htdemucs-onnx), [artigo JOSS do Spleeter](https://joss.theoj.org/papers/10.21105/joss.02154.pdf), [Spleeter 4stems ONNX (ambiguidade dos pesos)](https://huggingface.co/Best-Practice/spleeter-4stems-onnx), [Open-Unmix no PyPI (licença UMX-L)](https://pypi.org/project/openunmix/), [documentação Open-Unmix](https://sigsep.github.io/open-unmix).

Os números acima são **os publicados pelos projetos/terceiros**, não medidos neste projeto. Nenhum modelo foi rodado no Redmi.

### Decisão

1. **Nenhum modelo de IA embutido** nesta versão: por licença (UMX-L não comercial; pesos do Demucs/Spleeter com dúvida aberta), por tamanho do APK (+166–316 MB) e por custo no Snapdragon 685 (tempo, memória e temperatura sem NPU utilizável pelo app).
2. **Separação por DSP no aparelho** (abaixo), rápida e sem conteúdo de terceiros, com qualidade honestamente inferior a uma IA.
3. **Interface pronta para um backend de ML**: os stems são arquivos de cache no mesmo formato das faixas do DJ (`filesDir/stems/<chave>/{vocals,drums,bass,other}.pcm`). Um separador futuro (ex.: modelo quantizado com licença compatível, ou separação feita no computador e importada) só precisa escrever esses 4 arquivos: o player, o mixer, a troca de bateria e a exportação não mudam.

## O separador DSP (`StemSeparator.cpp`)

- STFT 2048 / salto 512 (Hann, 75 %), **uma FFT complexa por quadro para os dois canais** (empacotamento L + iR).
- **HPSS** (Fitzgerald 2010): harmônico = mediana de 17 quadros no tempo; percussivo = mediana de 17 bins na frequência **ou o excesso instantâneo sobre o nível sustentado** (pega o bumbo que cai sobre uma nota de baixo); máscaras suaves H²/(H²+P²).
- **bateria** = parte percussiva; **baixo** = harmônico abaixo de ~120 Hz (cruzamento cosseno até 250 Hz); **vocal** = harmônico na faixa da voz (150 Hz–10 kHz) ponderado pelo quanto o bin está **no centro do estéreo**; **outros** = o que sobra, calculado no tempo (x − bateria − baixo − vocal).
- As máscaras são reais e iguais para L e R e "outros" é o resto exato: **os 4 stems sempre somam a faixa original** (verificado: erro ≤ 3 LSB em 16 bits).

### Qualidade medida (computador, faixa sintética de teste)

SDR por stem: vocal 7,6 dB · bateria 4,0 dB · baixo 15,1 dB · outros 9,1 dB. Música real é mais difícil que o sinal de teste: espere vazamentos.

### Limitações conhecidas

- Instrumentos no centro (synth lead, guitarra solo) vazam para "vocal"; vozes dobradas/abertas no estéreo vão para "outros".
- Notas de baixo com ataque forte vazam para "bateria"; reverbs longos se espalham.
- **Faixa mono**: não há pista estéreo; toda a região média harmônica vira "vocal".
- Para tirar a bateria e colocar outra (o caso principal), o resultado é bom: o chimbal cai > 12 dB e os transientes saem quase todos.

## 1.5.1: benchmark e correção ("mexi no vocal e nada mudou")

**Relato do uso real:** ao baixar o Vocal, a Bateria ou o Baixo, nada mudava; só o "Outros" mexia, e baixava a música toda.

**Causas encontradas:**
1. **Uso:** antes de apertar SEPARAR, a faixa inteira toca no canal "Outros", e Vocal/Bateria/Baixo aceitavam toques sem efeito, sem avisar. Agora a separação **começa sozinha** ao abrir a faixa; até chegar a 100% os três canais recusam o toque com aviso, e a tela explica isso.
2. **Algoritmo:** o HPSS de um estágio só chamava de "voz" o que era sustentado **e** no centro. Voz real tem sílabas e vibrato: varia no tempo e era classificada como bateria. Num sinal de teste com voz realista (sílabas, vibrato de 6 %, teclado sustentado no centro), silenciar o VOCAL tirava só **0,6 dB** da voz e silenciar a BATERIA tirava **−1,0 dB** — exatamente o "não mudou nada".

**Como os apps fazem:** djay (Neural Mix), Serato Stems, rekordbox (Track Separation), VirtualDJ (Stems) e Moises usam **redes neurais treinadas**, no aparelho ou na nuvem. Sem IA, a técnica de referência é o **HPSS em dois estágios** (Fitzgerald; Tachibana et al. para voz cantada): uma escala longa separa o que é sustentado (baixo, teclados) do que varia (voz, melodia) e uma escala curta separa a voz da bateria.

**O que mudou no separador (`StemSeparator.cpp`):**
- medianas no tempo em duas escalas (0,36 s e 58 ms) + mediana em frequência;
- a parte que varia no tempo é dividida pela **planura espectral**: a voz tem picos harmônicos e vai para o Vocal; o ruído plano (caixa, chimbal) vai para a Bateria;
- na região grave, o que é curto e muda (bumbo) vai para a Bateria e o que é sustentado fica no Baixo;
- o peso do centro estéreo ficou suave (a voz tem reverb nas laterais), e as máscaras foram "afiadas" (expoente 1,5);
- os stems feitos pelo separador antigo são refeitos (pasta `v2`).

| Sinal de teste | Antes (1.5.0) | Agora (1.5.1) |
|---|---|---|
| Voz realista: silenciar VOCAL remove | 0,6 dB | **5,3 dB** |
| Silenciar BATERIA remove | −1,0 dB | **2,9 dB** |
| Silenciar BAIXO remove | 14,9 dB | **15,1 dB** |
| Teste antigo (voz de tom fixo): SDR vocal / bateria / baixo / outros | 7,6 / 4,0 / 15,1 / 9,1 dB | 4,4 / 4,2 / 15,2 / 5,8 dB |
| Velocidade (computador) | ~18× tempo real | ~11× tempo real |

**Limites que continuam (honestamente):** sem IA, a voz cai cerca de 5 dB (fica mais baixa e "atrás", não some), a bateria cai pouco quando o bumbo divide frequência com o baixo, e teclados no centro vazam para o Vocal. Para "tirar a voz" de verdade, o caminho é um modelo de IA (ver o estudo acima e `docs/PROXIMA_SESSAO.md`). Nada disso foi ouvido no Redmi ainda.

## Desempenho

| Medida | Computador (x86, host) | Redmi Note 13 4G |
|---|---|---|
| Separação | ~18–19× tempo real (faixa de 5 min ≈ 16 s) | **medir**: Validação › J › Autoteste 1.4 mostra "stems_velocidade" e a estimativa para 5 min |
| Remix 4 stems + key lock + 4 FX | ~50–95× tempo real; pior bloco de 192 quadros 135–736 µs (picos da VM) | **medir**: "remix_4stems_keylock_fx" (orçamento do callback ≈ 4000 µs) |
| Disco | 4 stems = 4 × o cache da faixa (5 min ≈ 4 × 53 MB) | idem |

O key lock dos stems usa **uma única busca WSOLA na mixagem** que comanda os grãos dos 4 stems (`KeyLock::processLinked`): os stems continuam alinhados à amostra e o custo é próximo ao do key lock de um deck.

## Troca de bateria

1. Separe os stems. 2. Ligue **TROCAR A BATERIA** e escolha o ritmo (ex.: **Funk Mandelão 150**, novo na Drum Machine). 3. Ajuste **TEMPO** (ex.: 150) — com KEY LOCK a voz não muda de tom.
O stem de bateria é silenciado e a Drum Machine (mesmo kit e padrão dos Drums) segue o **relógio de batidas do Remix** — o mesmo mecanismo que já faz o sampler seguir o deck no DJ Mode. Exige BPM e grade (análise da biblioteca).

## O que depende do aparelho

Velocidade real da separação, pior callback do Remix com key lock, temperatura numa sessão longa, escuta da qualidade dos stems. Nada disso foi validado fisicamente.
