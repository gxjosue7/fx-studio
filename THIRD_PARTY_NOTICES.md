# Avisos de terceiros / Third-party notices

O código do FX Studio é MIT (ver `LICENSE`). Ele usa ou distribui os componentes abaixo, cada um sob a sua própria licença. Este arquivo cumpre os avisos exigidos; as licenças completas ficam nos respectivos projetos.

| Componente | Onde é usado | Licença |
|---|---|---|
| [miniaudio](https://miniaud.io) (`desktop/native/third_party/miniaudio.h`) | áudio do desktop (WASAPI) | Domínio público ou MIT-0 (à escolha; o texto completo está no fim do próprio `miniaudio.h`) |
| [Oboe](https://github.com/google/oboe) | áudio de baixa latência no Android | Apache License 2.0 |
| AndroidX (core, activity, lifecycle) e Jetpack Compose (ui, material3, material-icons) | interface Android | Apache License 2.0 |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | linguagem e bibliotecas | Apache License 2.0 |
| Compose Multiplatform (JetBrains) e Skiko/Skia | interface do desktop | Apache License 2.0; Skia: BSD 3-Clause |
| Runtime Java (JBR/OpenJDK) embutido no instalador do Windows | desktop | GPL v2 com Classpath Exception |
| libgcc / libstdc++ (MinGW-w64), ligadas estaticamente na `fxstudio.dll` | desktop | GPL v3 com GCC Runtime Library Exception |
| Robolectric, JUnit (apenas testes, não distribuídos) | testes | Apache 2.0 / EPL 1.0 |

## Marcas e referências

- O visual do DJ Mode é **inspirado** em controladoras de DJ modernas (por exemplo, a linha Pioneer DJ DDJ). Nenhuma imagem, logotipo, nome de produto ou arte da Pioneer DJ está neste repositório; o desenho é feito em código. "Pioneer DJ" e "DDJ" são marcas de seus titulares, e este projeto **não é afiliado, patrocinado nem endossado** por eles.
- Spotify, JBL, Redmi e demais nomes citados na documentação são marcas de seus titulares e aparecem só para descrever compatibilidade e testes.

## Áudio

Todos os sons incluídos são **gerados por código** pelo próprio app (nenhum arquivo de áudio de terceiros é distribuído). Samples reais só entrarão com licença que permita redistribuição e com créditos aqui; ver `docs/SONS.md`.
