# Entregas — FX Studio 1.2.1 (Modo Independente + Drums + DJ Mode + key lock)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-release.apk | 9333792 | d7ea4cae67c1f3495f0bd0209ca1463df0bd2926addda2e9bb6340d3b9717628 |
| FX-Studio-debug.apk | 70983536 | 4ac7496f638e4bbaa53f3956db036c313c37d550ec8bad8ff5f653bd7a903dd4 |

- Gerados a partir do commit 65c6b6c + versão 1.2.1 (versionCode 4), branch main.
- Novo na 1.2.1: **KEY (key lock)** por deck no DJ: muda o BPM sem mudar o tom (desliga sozinho no scratch/REV). Testado no computador; medição no Redmi pelo autoteste do modo J.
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
