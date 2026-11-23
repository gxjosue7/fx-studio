# Entregas — FX Studio 1.3.0 (Modo Independente + Drums + DJ Mode + biblioteca com pastas)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-release.apk | 9366560 | 4609d9e2f3bb8c63059f1dd41cfea2552131799aefd6102c3177da7cad57e912 |
| FX-Studio-debug.apk | 71180144 | af87207f5609c29ded0b33cbcb6231397bb9f01b1d5822813cdd386e16711085 |

- Versão 1.3.0 (versionCode 5), branch main.
- Novo na 1.3.0: **biblioteca** com pastas (criar, nomear, mover, segurar e arrastar), renomear faixas, filtro TODOS/PASTAS/ARQUIVOS, **deslizar a faixa para a direita = carregar no deck que não está tocando**, aba **Biblioteca** fora do DJ Mode, remoção sem travar o scroll.
- Da 1.2.1: **KEY (key lock)** por deck no DJ: muda o BPM sem mudar o tom (desliga sozinho no scratch/REV). Testado no computador; medição no Redmi pelo autoteste do modo J.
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
