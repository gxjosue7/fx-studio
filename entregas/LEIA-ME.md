# Entregas — FX Studio 1.4.0 (pré-escuta, MIDI, tom, Sound Packs, Remix Studio)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-debug.apk | 71950523 | 671f490fd4a6ffd9d6d8f1f634db63e946830ec92f33df698c79e4c7500f2635 |
| FX-Studio-release-unsigned.apk | 9735480 | 7af1262905c9bf325d303a2839a5c8ec0eb579181a9f4674d2cc357a7410b6fb |

- Versão 1.4.0 (versionCode 6), branch main. Pacote com.fxstudio.app · minSdk 29 · targetSdk 36 · ABIs arm64-v8a, armeabi-v7a, x86_64.

## ⚠ Assinatura (leia antes de instalar)

A keystore de release do projeto (**CN=FX Studio**, em `entregas/assinatura/`, que nunca é versionada) **não estava disponível no ambiente desta sessão**. Para não trocar a chave do app, **não foi criada outra**:

- **FX-Studio-release-unsigned.apk** — release com R8 + shrinkResources, **sem assinatura** (não instala assim). Assine com a chave original para instalar **por cima da 1.3.0 sem perder dados**:
  ```bash
  apksigner sign --ks entregas/assinatura/<sua-keystore> --out FX-Studio-release.apk FX-Studio-release-unsigned.apk
  ```
  (ou rode `./gradlew assembleRelease` com o `keystore.properties` na raiz: o build assina sozinho).
- **FX-Studio-debug.apk** — instalável já, assinado com a chave debug **deste ambiente** (`CN=Android Debug`, SHA-256 do certificado `19a97603d7f83b1897a4f074b99e27328f6e1775d989bdf94e4c176518d23649`). Como a assinatura é diferente da instalada, o Android pede para **desinstalar a versão anterior** (isso apaga biblioteca do DJ, presets e kits salvos no app).
- O APK release 1.3.0 assinado continua no histórico do Git (commit a2a58bc).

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
