# Relatório de compatibilidade com o Spotify oficial

**Status: validação no aparelho PENDENTE.** Este relatório descreve o que foi investigado e o que foi construído. Ele separa **fatos documentados**, **relatos de terceiros** e **hipóteses**. Nada aqui foi medido no Redmi Note 13 4G com a JBL: o ambiente de desenvolvimento não tem o aparelho, e o app traz um laboratório para fazer essa medição (ver `VALIDACAO_REDMI.md`).

---

## 1. A pergunta

Um app Android comum, sem root e sem modificar o Spotify, consegue **inserir efeitos no caminho do áudio original** que chega à JBL, de modo que a música continue sem interrupção, sem duplicação, com o efeito audível e liga/desliga em tempo real?

## 2. O que a plataforma permite (fatos, documentação oficial)

| Mecanismo | O que faz | Serve para inserir DSP próprio no áudio do Spotify? |
|---|---|---|
| **AudioPlaybackCapture** (Android 10+) | Entrega ao app uma **cópia** do áudio de outros apps (usos MEDIA/GAME/UNKNOWN), mediante consentimento do MediaProjection e a permissão RECORD_AUDIO. Só funciona se o app de origem permitir captura (`allowAudioPlaybackCapture` / `ALLOW_CAPTURE_BY_ALL`). | **Não substitui** o original: a doc descreve a API como uma forma de "copiar o áudio tocado por outros apps". O original continua indo para a saída. |
| **AudioEffect na sessão do player** (Equalizer, BassBoost, Virtualizer, EnvironmentalReverb, PresetReverb, LoudnessEnhancer, DynamicsProcessing) | Anexa efeitos **embutidos do Android** à sessão de áudio de outro app, **no caminho original**. Exige saber o ID da sessão, anunciado pelo próprio player via `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` ou `ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`. | **Só com efeitos da plataforma.** A classe AudioEffect controla "efeitos fornecidos pelo framework de áudio do Android", e um app comum não carrega bibliotecas de efeito próprias no `audioserver`. |
| **Sessão 0 (mix global)** | Efeitos de inserção na sessão 0. | Uso **obsoleto** segundo a documentação; o comportamento varia por aparelho. |
| **AudioPolicy dinâmica com roteamento (LOOP_BACK sem RENDER)** | Desviaria o áudio de outros apps para o app, removendo-o da saída. Ou seja, interceptação real. | Exige `MODIFY_AUDIO_ROUTING`, permissão de **sistema/privilegiada**, indisponível para apps comuns. A captura comum usa LOOP_BACK **e** RENDER: o som continua tocando. |

**Conclusão técnica:** não existe API pública que permita a um app comum colocar **DSP próprio** (echo, flanger, pitch…) **no lugar** do áudio original de outro app. Há duas aproximações legítimas, e cada uma tem um custo:

- **Captura**: DSP completo, mas sobre uma **cópia**. O original continua tocando, o que gera duplicação, a menos que o original seja silenciado.
- **AudioEffect na sessão**: no caminho original, sem duplicação, mas **só com os efeitos da plataforma**, e só se o player anunciar a sessão.

## 3. O que se sabe do Spotify (relatos de usuários, não verificados)

1. **Sessão de áudio para equalizadores (afeta o Modo C):** na comunidade do Spotify há relatos de que, a partir da versão ~9.1.6, **Wavelet e Poweramp Equalizer deixaram de detectar a sessão do Spotify**. Segundo esses relatos, o 9.1.2.1253 funcionava e o 9.1.6.1145 já não. A moderação reconheceu o problema e o encaminhou ao time técnico, sem prazo. Se isso continuar valendo, o Modo C **não funcionará** com o Spotify atual.
2. **Captura (afeta os Modos A/B):** um usuário de **Redmi Note 14 Pro com HyperOS 3.0.302.0 e Spotify 9.1.80.2221** relatou que o áudio do Spotify **passou a aparecer** em gravações de tela com áudio interno, e que antes não aparecia. Se isso valer para o Redmi Note 13 4G, a captura funciona, mas continua sendo uma cópia.

Fontes:
- [Android — Capturar reprodução de áudio (av-capture)](https://developer.android.com/media/platform/av-capture)
- [AudioPlaybackCaptureConfiguration](https://developer.android.com/reference/android/media/AudioPlaybackCaptureConfiguration)
- [AudioEffect](https://developer.android.com/reference/android/media/audiofx/AudioEffect)
- [Spotify Community — "Equalizer and system audio effects not working"](https://community.spotify.com/t5/Android/Equalizer-and-system-audio-effects-not-working/td-p/7299118)
- [Spotify Community — "Spotify audio is being captured by Android screen recordings"](https://community.spotify.com/t5/Android/Spotify-audio-is-being-captured-by-Android-screen-recordings/td-p/7555778)
- [Spotify Community — "Request: Maintain Proper Audio Session ID Support for Android"](https://community.spotify.com/t5/Spotify-for-Developers/Request-Maintain-Proper-Audio-Session-ID-Support-for-Android/td-p/7234492)
- Comentário de código do AOSP (espelho, fonte secundária) sobre mixes LOOP_BACK_AND_RENDER: exigem apenas projeção de áudio; outras rotas exigem MODIFY_AUDIO_ROUTING.

## 4. O que o FX Studio implementa (três modos de integração)

| Modo | Como funciona | Duplicação | Efeitos disponíveis | Depende de |
|---|---|---|---|---|
| **A — Captura paralela** | Captura o Spotify e toca **somente o que o efeito acrescenta** (`saída = cadeia − seco`). O original segue tocando o sinal seco. | O original e a cópia coexistem por natureza. Para efeitos **aditivos** (echo, delay, reverb), o resultado ouvido é original + ecos, que é o que esses efeitos produzem. Os ecos chegam com o atraso extra do pipeline, que o laboratório mede. | Os 20 efeitos de delay/reverb + Octaver/Harmonizer (marcados "aditivos"). Filtros, distorção e pitch **não** funcionam: o original continua sem efeito. | Spotify permitir captura |
| **B — Captura com substituição** | O usuário silencia **só o Spotify** no volume por app do HyperOS; o FX Studio toca a versão processada completa. | Nenhuma, **se** o original realmente ficar mudo e a captura continuar recebendo o áudio. Isso é desconhecido: depende de como o HyperOS aplica o volume por app (antes ou depois do ponto de captura). | Todos os 60 | Captura permitida **e** captura imune ao volume por app |
| **C — Direto** | Efeitos da plataforma na sessão do Spotify (DynamicsProcessing com EQ de 24 bandas para filtros; modulação em ~30 Hz para auto-filter/tremolo/auto-pan; EnvironmentalReverb; BassBoost; Virtualizer; LoudnessEnhancer). Também permite a sessão global 0 (experimental). | Nenhuma: é o caminho original | ~13 equivalentes parciais (ver `EFFECTS.md`, coluna C) | Spotify anunciar a sessão (relatos indicam que não anuncia mais) |

O FX Studio também se registra como **painel de efeitos do sistema** (`DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`). Se o botão *Equalizador* do Spotify abrir o FX Studio, a sessão é entregue diretamente. É uma segunda rota de descoberta, também legítima.

O motor DSP funciona **independentemente** dessas limitações, com **microfone** e **sinal de teste interno**. Esse sinal é sempre rotulado "Sinal de teste interno" e nunca é apresentado como Spotify.

## 5. Critérios de aceitação (da especificação) e como são verificados

| Critério | Verificação automática (microfone ouvindo a JBL) | Verificação humana |
|---|---|---|
| 1. Spotify continua tocando | — | Pergunta 1 |
| 2. Música não é interrompida | Medidor de captura contínuo | Pergunta 1 |
| 3. Sem duplicação/cancelamento indesejado | **GCC-PHAT** entre o áudio capturado e o microfone: detecta cada cópia da música que chega à JBL e o atraso entre elas | Pergunta 2 |
| 4. Efeitos modificam o som ouvido na JBL | Modo A: detecção da repetição do Echo (pico de correlação no atraso esperado). Modos B/C: **queda de agudos medida** com Low Pass 400 Hz ligado/desligado | Pergunta 3 + escuta guiada por efeito |
| 5. Ativar/desativar em tempo real | Liga/desliga durante a medição | Pergunta 4 |

Um modo só recebe **APROVADO** com evidência medida **e** confirmação de escuta (`VerdictRules.kt`, coberto por testes unitários). Abrir a captura com sucesso **não** aprova nada. Há um teste unitário específico para isso.

## 6. Resultado esperado (hipótese a confirmar no aparelho)

- **Modo C** provavelmente **reprova** com o Spotify atual (sessão não anunciada). O laboratório registra se alguma sessão chega e testa a sessão 0 como alternativa.
- **Modo A** provavelmente funciona **parcialmente**, só para echo/delay/reverb, se a captura do Spotify estiver liberada no HyperOS.
- **Modo B** é a **alternativa tecnicamente mais próxima** do objetivo (todos os efeitos, sem duplicação). Depende de um único fato medível: a captura continua recebendo o áudio quando o Spotify é silenciado pelo volume por app. A etapa "Captura com o Spotify mudo" responde exatamente isso.

## 7. Se nenhum modo for aprovado

A limitação fica comprovada pelo próprio relatório exportado do laboratório (medições e registro de eventos com horário). As alternativas restantes, sem contornar proteções, são:

1. tocar a música por um player que anuncie a sessão (Modo C com YouTube Music, Poweramp etc., segundo os mesmos relatos);
2. usar o FX Studio com o microfone (fonte própria);
3. aguardar o Spotify restabelecer o anúncio de sessão (já reconhecido pela moderação).
