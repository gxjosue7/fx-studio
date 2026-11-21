# Entregas — FX Studio 1.0.0 (Modo Independente + Drums)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-release.apk | 8759684 | 4739967e9ce8704ad34518b330ac4e7ab1c40304d69075c8ba8ebbc5cf74a8df |
| FX-Studio-debug.apk | 70543460 | e2206fe9798eba68cb474715d69ae8bf367026d0bc1e75f597a47b8e750542b6 |

- Gerados a partir do commit d1bf1c7 (branch main): Modo Independente, Drum Pads (45 instrumentos), Drum Machine, Kits e Drum FX.
- Pacote: com.fxstudio.app · versionName 1.0.0 · minSdk 29 · targetSdk 36 · ABIs arm64-v8a, armeabi-v7a, x86_64.
- Release: R8 + shrinkResources, assinatura APK v2 com a mesma chave do projeto (CN=FX Studio): instala por cima da versão anterior sem perder dados.
- Debug: sem minificação, assinatura debug (não instala por cima da release; desinstale antes).
- Instalação: ver README.md (seção "Instalação no celular").
