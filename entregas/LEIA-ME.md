# Entregas — FX Studio 1.4.1 (FX pads escolhidos por deck) · base 1.4.0

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-debug.apk | 72048827 | 28e97ed11556a6805e4385e7a9f06c61b9fedacf7052369dbb41d39c802fa88a |
| FX-Studio-release.apk | 9833435 | 0e202abaf18bc7be25898a1d5f63725b0c88ee6a1fbcea21c1f46bb23e50781b |

- Versão 1.4.1 (versionCode 7), branch main.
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
