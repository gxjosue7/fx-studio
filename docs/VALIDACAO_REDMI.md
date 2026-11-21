# Protocolo de validação no Redmi Note 13 4G + JBL

Testes **reproduzíveis**, feitos dentro do app (aba **Validação**). Cada modo gera um relatório (`.md` + `.json`), salvo no aparelho e compartilhável. Use o **mesmo** procedimento sempre: mesma música, volume e distância.

## Preparação (sempre igual)

1. Instale `FX-Studio-release.apk` (ou o debug).
2. Conecte a JBL por Bluetooth. Volume de mídia do celular em ~70%, JBL em volume moderado.
3. Spotify oficial: escolha **uma música fixa** com bateria marcada e anote o nome.
4. Celular a ~30 cm da JBL, ambiente silencioso, sem falar durante as medições (elas usam o microfone).
5. No FX Studio, conceda **Microfone** e **Notificações** quando solicitado.

## Modo A — Captura paralela

1. Aba **Efeitos** → fonte **Captura** → saída **Paralela** → **INICIAR CAPTURA** → autorize ("tela inteira").
2. Volte ao Spotify e dê play. Volte ao FX Studio → **Validação → A → INICIAR NOVO TESTE**.
3. Execute em ordem: *Preparação*, *Sinal capturado*, *Duplicação e atraso*, *Latência*, *Efeito audível*.
4. *Escuta guiada*: ligue cada efeito, ouça ~5 s na JBL e marque Ouvi / Não ouvi / Com problema.
5. Responda o questionário → **SALVAR** → **COMPARTILHAR** (envie o texto).

## Modo B — Captura com substituição

1. Com a captura ativa (como no Modo A), troque a saída para **Completa**.
2. Silencie **somente o Spotify** no volume por app do HyperOS: *Configurações › Som e vibração › Assistente de som › Ajustar som de mídia em vários apps*. O nome pode variar por versão. Mantenha o volume de mídia geral alto.
3. **Validação → B → INICIAR NOVO TESTE** e execute todas as etapas. A etapa decisiva é *Captura com o Spotify mudo*.
4. Escuta guiada + questionário → salvar/compartilhar.
5. Ao terminar, restaure o volume do Spotify.

## Modo C — Direto

1. Pare a captura (não é usada). Dê play no Spotify.
2. Com o FX Studio aberto, **pause e retome** a música (para o Spotify anunciar a sessão), **ou** abra *Spotify › Configurações › Reprodução › Equalizador*.
3. **Validação → C → INICIAR NOVO TESTE** → *Sessão detectada*, *Anexar*, *Efeito audível*.
4. Se a sessão não for detectada, execute *Sessão global 0*.
5. Escuta guiada + questionário → salvar/compartilhar.

## Medições automáticas: como interpretar

| Medição | Método | Aprovado quando |
|---|---|---|
| Sinal capturado | Nível da captura por 5 s | pico > −50 dBFS |
| Duplicação (A) | GCC-PHAT entre a captura e o microfone, com a cópia muda e com a cópia ativa | informa a defasagem da cópia em ms |
| Original silenciado (B) | Mesmo método: com a cópia muda deve haver **silêncio**; com a cópia ativa, **um único** pico | sem pico do original |
| Latência | 5 cliques de 2 kHz injetados na saída, detectados no microfone (inclui Bluetooth) | ≥ 3 cliques detectados |
| Efeito audível (A) | Repetição do Echo 400 ms detectada no microfone no atraso esperado | pico encontrado ± 35 ms |
| Efeito audível (B/C) | Razão agudos/graves com Low Pass 400 Hz ligado × desligado | queda ≥ 8 dB |

## Registro de resultados (preencher)

| Data | Spotify (versão) | HyperOS (build) | Modo | Veredito do app | Latência (ms) | Defasagem da cópia (ms) | Observações |
|---|---|---|---|---|---|---|---|
| | | | A | | | | |
| | | | B | | | | |
| | | | C | | | | |

### Efeitos confirmados por modo (escuta guiada)

| Efeito | A | B | C |
|---|---|---|---|
| Echo | | | n/a |
| Hall Reverb | | | (Reverb direto) |
| Ping Pong / Tape Delay | | | n/a |
| Shimmer Reverb | | | n/a |
| Flanger / Phaser | n/a | | n/a |
| Low Pass / High Pass | n/a | | |
| Distortion / Pitch Shifter / Tape Stop | n/a | | n/a |
| Tremolo / Auto Pan / Auto Filter | n/a | | |

Envie os relatórios compartilhados pelo app. Com eles dá para ajustar a matriz efeito × modo com dados reais e priorizar a evolução da biblioteca nos efeitos compatíveis com o modo aprovado.

## Testes instrumentados (opcional, via USB)

Com a depuração USB ativada e o Redmi conectado ao computador:

```bash
./gradlew connectedDebugAndroidTest
```

Eles verificam no aparelho: carregamento da biblioteca nativa, fluxo Oboe rodando e produzindo áudio, os 60 efeitos simultâneos estáveis, liga/desliga de cada efeito com parâmetros extremos, bypass e injeção de clique, e benchmark de CPU no Snapdragon 685.
