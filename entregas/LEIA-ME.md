# Entregas — FX Studio 1.5.2 (correção: fechava ao abrir) · Remix 1.5.1 · DJ FX 1.5.0

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-debug.apk | 72589499 | 2988de5c86be20665ec42324bc5e00dea254b3a3eea5f4a774972d88059dfdab |
| FX-Studio-release.apk | 10186040 | 3fd180e79c0f6257e32d4cc1f17510dbf408ef69803dc2ab2c51f95b44e7b104 |

- Versão 1.5.2 (versionCode 10), branch main.
- **Corrigido na 1.5.2:** a 1.5.0/1.5.1 fechava ao abrir no celular (`NullPointerException` na inicialização: o banco de Sound FX gerava os sons antes de o estado do motor existir). Atualiza por cima da 1.5.x sem perder dados.
- **Novo na 1.5.1 (Estúdio › REMIX):** a separação começa sozinha ao abrir a faixa; Vocal/Bateria/Baixo avisam até os stems ficarem prontos (antes ficavam mudos, sem efeito); separador novo (HPSS em dois estágios + planura espectral): no teste com voz realista, silenciar o VOCAL agora remove 5,3 dB da voz (antes 0,6 dB) e a BATERIA 2,9 dB (antes −1,0 dB). Stems antigos são refeitos. Sem IA a voz cai, mas não some — detalhes e benchmark em `docs/REMIX.md`. Testado no computador; não ouvido no aparelho.
- **Novo na 1.5.0:** modo de pads **PERF** (28 efeitos de performance por deck: brakes, backspin, spinback, rewind, pitch drop, echo out, gate, sweeps…) e **SFX** (16 pads de sons por cima da música — 74 sons sintetizados pelo app em bancos FUNK SUBMUNDO, MANDELÃO, FUNK 150, FUNK RAVE, TRANSITIONS, DJ SIGNATURE FX, SIRENS & IMPACTS, PERSONAL SOUNDS; importação). Painéis SOUND FX e PERFORMANCE em FX · SAMPLER. Detalhes em `docs/DJ_FX.md`. Testado no computador (5036 verificações nativas, 171 testes JVM); não validado no aparelho.
- **Novo na 1.4.1:** os 8 FX pads de cada deck podem ter qualquer um dos 74 efeitos, escolhidos separadamente para A e B: **SHIFT + pad FX** abre a lista ("Restaurar os 8 padrões deste deck" volta ao original). A escolha fica salva. No MIDI, a função **FX PAD 1–8** de cada deck (LEARN) toca o efeito daquele pad. Testado no computador; não validado no aparelho. Pacote com.fxstudio.app · minSdk 29 · targetSdk 36 · ABIs arm64-v8a, armeabi-v7a, x86_64.

## ⚠ Assinatura (leia antes de instalar)

Os dois APKs são **assinados e instaláveis**, com a mesma chave: a chave debug deste ambiente (`CN=Android Debug`, certificado SHA-256 `19a97603d7f83b1897a4f074b99e27328f6e1775d989bdf94e4c176518d23649`). A keystore original do projeto (**CN=FX Studio**) não existe neste ambiente nem no Git.

- **FX-Studio-release.apk** — recomendado (R8, ~9,8 MB).
- **FX-Studio-debug.apk** — depuração (~72 MB).
- Se o celular tem uma versão assinada com a chave antiga (1.3.0 ou anterior), o Android **não instala por cima**: desinstale o FX Studio antes. Isso apaga a biblioteca do DJ, presets e kits salvos no app. Depois disso, as próximas versões assinadas com esta mesma chave instalam por cima.

## Novo na 1.4.0

- **Pré-escuta (CUE)**: botão 🎧 por canal (pré-fader, depois do EQ/FX), mix CUE↔MASTER e nível; saída **SPLIT** (L = mix, R = fone, em qualquer saída com fio) ou **USB 4 canais** (1/2 caixa, 3/4 fone). Bluetooth com saída dupla não é prometido.
- **MIDI**: controladores USB (conectam sozinhos) e Bluetooth LE; LEARN por função, jog relativo, soft takeover, mapeamento salvo.
- **Tom (Camelot)** em cada faixa e no deck (acompanha o pitch sem KEY); verde quando os dois decks combinam. **ANALISAR TUDO** pré-analisa a biblioteca e pausa enquanto um deck toca.
- **Estúdio › SONS**: 11 packs originais gerados pelo app (187 sons: loops, one-shots, baixos, vocal chops, risers, impacts, transições, FX), busca e filtros, pré-escuta, enviar para pad, importar com validação, packs próprios. **DJ › LOOPS**: 4 loops presos ao tempo do deck.
- **Estúdio › REMIX**: separa uma faixa em vocal/bateria/baixo/outros (DSP no aparelho), MUTE/SOLO, efeito por stem, tempo alvo com key lock, **trocar a bateria** pela Drum Machine em sincronia (novos ritmos Funk Tamborzão e Funk Mandelão 150), exportar stems e mix.
- Validação › J: nova etapa **Autoteste 1.4** (medições no processador do celular).
- Sem regressão: Modo Independente, Drums, Processar Áudio, DJ Mode e Validação (I, D, A, B, C, J). Testes: 4953 verificações nativas e 163 testes JVM, todos aprovados no computador.

## Validação física

Nada desta versão foi validado no Redmi Note 13 4G nesta sessão (não há aparelho no ambiente). Roteiro: `docs/VALIDACAO_REDMI.md`.

<!-- pc:inicio -->
## PC (Windows) — FX Studio Desktop 1.6.0

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-pc.msi | 100503616 | 196ff54aa2627b1f5ee10c8322925827708b7bfd4bd4e24df4b541e9e2e833dc |
| FX-Studio-pc-portatil.zip | 99962793 | 8e772ee51c5d00f7bfde16d1d7496f776469cd303c43959fd34f1bbedbd620bd |

- **FX-Studio-pc.msi**: instalador (Windows 10/11, 64 bits). **FX-Studio-pc-portatil.zip**: sem instalar, extrair e abrir `FX Studio.exe`.
- Abas DJ, Biblioteca e Estúdio (mesmo motor do celular). Áudio pelo WASAPI; faixas WAV, MP3 e FLAC; MIDI USB (conecte antes de abrir o app).
- Gerado automaticamente pelo GitHub Actions (Windows). Testes automáticos no Windows: **houve falha (ver o run no GitHub Actions)**. Não validado fisicamente num PC.
<!-- pc:fim -->

