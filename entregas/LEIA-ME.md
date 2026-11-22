# Entregas — FX Studio 1.2.0 (Modo Independente + Drums + DJ Mode completo)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-release.apk | 9284640 | 7262b5132ea087fe71c6a62b5db0c948caab1f7516027e9aa3d20e895963ac8b |
| FX-Studio-debug.apk | 70934384 | 99d0282f5f440517635d9ef557f0ecc3ed3f14f26056a693b09e5077ab8597c1 |

- Gerados a partir do commit 8cf12a5 (branch main), versão 1.2.0 (versionCode 3).
- DJ Mode completo:
  - BPM automático com grade de batidas, SYNC de andamento e fase, QUANTIZE;
  - roll e reverse com slip;
  - efeitos por deck e no master (74 efeitos, BPM sync);
  - sampler com os kits dos Drums;
  - gravação da mixagem em WAV;
  - Laboratório modo J.
- Sem regressão: Modo Independente, Drums, Processar Áudio e Validação (I, D, A, B, C).
- Pacote: com.fxstudio.app · minSdk 29 · targetSdk 36 · ABIs arm64-v8a, armeabi-v7a, x86_64.
- Release: R8 + shrinkResources, assinatura APK v2 com a mesma chave do projeto (CN=FX Studio): instala por cima da versão anterior sem perder dados.
- Debug: sem minificação, assinatura debug (não instala por cima da release; desinstale antes).
- Instalação: ver README.md (seção "Instalação no celular"). DJ Mode: docs/DJ.md. Testes no aparelho: Validação › J (docs/VALIDACAO_REDMI.md).
