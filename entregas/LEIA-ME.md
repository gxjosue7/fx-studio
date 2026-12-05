# Entregas — FX Studio 1.7.1 (Android) · PC 1.7.1 pelo workflow do Windows

## Atualizar por cima (assinatura)

Os APKs 1.7.1 são assinados com a **mesma chave da 1.7.0** (certificado SHA-256 `4d8401e68c4c6322d9b3832655579c8d809daaa198865fba8da095ef178617f5`): **instalam por cima da 1.7.0, sem desinstalar**. Quem está na 1.5.2 ou anterior (chave `19a97603…`, perdida) precisa desinstalar uma vez. **Cuidado para as próximas versões:** essa chave só existe no ambiente de build; para continuar atualizando por cima ela tem de ser preservada fora do ambiente (ver `docs/PROXIMA_SESSAO.md`).

**Downloads: página de Releases do repositório** (Release única `v1.7.1` com `FX-Studio-android.apk` e `FX-Studio-windows.msi`). Os binários não ficam mais no Git (o histórico foi limpo para o repositório ficar público e leve). SHA-256 do APK release 1.7.1: `ddcc5d467a2ba7375e01e7655b6f3b4500bf64614ca3231efde1d924d7cbf1ec` (10235192 bytes). O APK debug deixou de ser publicado.

- **Novo na 1.7.1:** bancos de pads **HOT · LOOP · FX · SMPL · PERF · SFX · MEUS** (**ROLL** e **JUMP** removidos); **REV** agora é o pad 8 do banco **FX**; **MEUS** é um banco livre e vazio (por deck, 2 páginas de 8 com SHIFT; toque de novo na aba para editar) onde se coloca qualquer efeito; os **FX pads piscam em RGB** enquanto o efeito está realmente rodando; **volume maior** nos Sound FX (níveis igualados com limitador suave; banco SFX em 0 dB em vez de −3 dB) e nos sons de PERF (Noise Sweep, Vinyl Noise e caudas de Echo/Reverb Out). Detalhes em `docs/DJ.md` (seção 1.7.1).
- Testado no computador: 5170 verificações nativas, 184 testes JVM/Robolectric, 8 testes do desktop. **Não validado no aparelho:** o volume (ouvido na JBL), a aparência do pisca RGB e o toque nos novos bancos precisam ser conferidos no Redmi.

- **Novo na 1.7.0 (Android):** visual de **controladora profissional** no DJ Mode (jog com anel de LEDs e display central, knobs 3D, faders com escala, pads RGB, VU em segmentos, teclas físicas com LED) e nos componentes dos demais modos (paleta grafite + laranja). Detalhes em `docs/DJ.md` (seção 1.7.0). **SHIFT agora é trava** (um toque prende, outro solta). **Efeitos PERF que param o deck** (Vinyl/Quick/Slow Brake, Brake Echo, Turntable Stop, Spinback, Reverse Spin, Start/Stop e os *Out*): segundo toque durante o efeito cancela e a música volta; depois da parada, o mesmo pad religa o deck. **Biblioteca do DJ:** o scroll não trava mais quando o polegar desvia para a direita.
- Testado no computador: 5153 verificações nativas, 177 testes JVM/Robolectric (incl. `DjUiTest` em paisagem), 6 testes do desktop, renderização visual da tela do DJ em vários tamanhos (celular e desktop). **Não validado no aparelho** (Redmi Note 13 4G + JBL/Spotify): aparência real, toque nos pads/jog/faders, fluidez e os efeitos de parada precisam ser conferidos no celular.
- Versão 1.5.2 (anterior) (versionCode 10), branch main.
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
## PC (Windows) — FX Studio Desktop 1.7.1

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-windows.msi | 100507712 | ab0215c5dbfa4ca28d9192e71e8d441ba2d3b1a851b317577764b9aba21b7256 |

- **Download:** na página de **Releases** do repositório (tag `desktop-v1.7.1`); os binários do PC não ficam mais no Git (passavam de 95 MiB, perto do limite de 100 MiB do GitHub).
- **FX-Studio-windows.msi**: instalador (Windows 10/11, 64 bits). Não há mais versão portátil (zip).
- Abas DJ, Biblioteca e Estúdio (mesmo motor do celular). Áudio pelo WASAPI; faixas WAV, MP3 e FLAC; MIDI USB (conecte antes de abrir o app).
- fxstudio.dll: **compilada neste run (MinGW do runner)**. Testes automáticos no Windows: **todos aprovados**. Não validado fisicamente num PC.
<!-- pc:fim -->

