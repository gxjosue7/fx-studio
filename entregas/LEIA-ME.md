# Entregas — FX Studio 1.0.0 (Modo Independente + Drums)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-release.apk | 8792452 | 64c374a1fca56f38351fa8aba5628e993480175b1c632d8e3374dcc0260acc3c |
| FX-Studio-debug.apk | 71981196 | 3695803110c4ef6739dea81f831eabab40a871eb720ab28c78de9011818f6a9e |

- Gerados a partir do commit da06a7a (branch main): Modo Independente, Drums e a correção dos pads que disparavam sozinhos; Validação com Modo D.
- Pacote: com.fxstudio.app · versionName 1.0.0 · minSdk 29 · targetSdk 36 · ABIs arm64-v8a, armeabi-v7a, x86_64.
- Release: R8 + shrinkResources, assinatura APK v2 com a mesma chave do projeto (CN=FX Studio): instala por cima da versão anterior sem perder dados.
- Debug: sem minificação, assinatura debug (não instala por cima da release; desinstale antes).
- Instalação: ver README.md (seção "Instalação no celular").
