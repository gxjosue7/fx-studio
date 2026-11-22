# Entregas — FX Studio 1.1.0 (Modo Independente + Drums + DJ Mode)

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| FX-Studio-release.apk | 9038236 | d1dcc4819b4f532279299427ccb828514e083cff1a80179874616bcb8d0dc8f3 |
| FX-Studio-debug.apk | 70376641 | dc3fb5d050657a9a05e88af312d0fd810e2419e993a76cdbe1459a5c9c18714e |

- Gerados a partir do commit aff9c95 (branch main): DJ Mode (2 decks, biblioteca pelo seletor do Android, waveforms, jog, CUE/hot cues/loops/beat jump, tempo fader, mixer com EQ/filtro/crossfader, foco de áudio, segundo plano), além do Modo Independente, Drums e Validação (Modo D).
- Pacote: com.fxstudio.app · versionName 1.1.0 (versionCode 2) · minSdk 29 · targetSdk 36 · ABIs arm64-v8a, armeabi-v7a, x86_64.
- Release: R8 + shrinkResources, assinatura APK v2 com a mesma chave do projeto (CN=FX Studio): instala por cima da versão anterior sem perder dados.
- Debug: sem minificação, assinatura debug (não instala por cima da release; desinstale antes).
- Instalação: ver README.md (seção "Instalação no celular"). DJ Mode: ver docs/DJ.md.
