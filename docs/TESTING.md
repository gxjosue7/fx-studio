# Testes: o que foi executado e o que está pendente

| Camada | Onde roda | Status | Resultado |
|---|---|---|---|
| Suíte DSP C++ (`native-tests/`) | Host Linux x86-64 | ✅ executada | **3218 verificações, 0 falhas** |
| Testes JVM de estado/presets/regras (`app/src/test`) | JVM | ✅ executados | **18/18 aprovados** |
| Renderização da UI com Robolectric (gráficos nativos) | JVM | ✅ executados | **8/8 telas renderizadas**, screenshots em `docs/screenshots/` |
| Compilação do APK debug e release (R8) | Gradle | ✅ | ambos gerados e verificados (assinatura v2, alinhamento 16 KB, símbolos JNI = 20/20) |
| Testes instrumentados (`app/src/androidTest`) | **Aparelho** | ⏳ pendente | compilam; precisam do Redmi via USB (`./gradlew connectedDebugAndroidTest`) |
| Validação dos 3 modos com Spotify + JBL | **Aparelho + JBL** | ⏳ pendente | protocolo em `VALIDACAO_REDMI.md` (aba Validação do app) |

Não há emulador neste ambiente (sem KVM). Nenhum resultado de aparelho foi simulado.

## Suíte DSP (host)

```bash
cd native-tests
cmake -S . -B build -G Ninja && ninja -C build
./build/dsp_tests ../app/src/test/resources/catalog.json   # também regenera o catálogo
```

Cobertura:

- **Catálogo:** 60 efeitos, 10 por categoria, ids e parâmetros únicos, padrões dentro da faixa.
- **Cada efeito × 4 taxas** (22,05 / 44,1 / 48 / 96 kHz): saída finita, limitada, e **diferente da entrada** (prova de processamento real: diferença > −30 dB).
- **Parâmetros extremos e automação aleatória** a cada ~21 ms: 60 efeitos × 3 cenários, estáveis.
- **Caudas:** 25 s de silêncio após o sinal; a saída nunca cresce (sem instabilidade).
- **NaN/Inf:** cada efeito se recupera após reset; a cadeia nunca deixa NaN chegar à saída.
- **Correção de DSP medida:** pico do Echo em 375 ms ±1,5; Low Pass 500 Hz (24 dB) atenua 8 kHz > 60 dB e preserva 100 Hz ±1 dB; High Pass 2 kHz atenua 100 Hz > 60 dB; Pitch +12 st: 440 → 880 Hz; Octaver: 440 → 220 Hz; Frequency Shifter +200 Hz: 1000 → 1200 Hz com rejeição da imagem > 25 dB (medido ~50 dB); Ring Mod: bandas laterais 30 dB acima do original; Tremolo 100%: modulação > 20 dB; Bitcrusher 3 bits: ≤ 9 níveis; o decay do Hall altera a energia da cauda em > 20 dB; periodicidade do Robot = 120 Hz; DJ Filter centrado transparente; Freeze sustenta com a entrada em silêncio.
- **Cadeia:** os 60 simultâneos estáveis e limitados (0 resets); bypass master transparente; ALL OFF transparente após as caudas; liga/desliga a cada 7 ms sem cliques (inclinação da saída ≤ 8× a da entrada); automação durante a reprodução; spill-over do Echo; modo paralelo (sem vazamento do seco, eco presente); ordem da cadeia respeitada (distorção→LP ≠ LP→distorção); re-trigger no estilo Hold.
- **Longa duração:** 10 minutos de áudio por 8 efeitos (~28× tempo real neste host).
- **Laboratório:** o GCC-PHAT encontra duas cópias atrasadas (120/230 ms ±1 ms); detecção de cliques com latência simulada (erro < 3 ms); separação de bandas.
- **Ring buffer SPSC** entre threads: 2 milhões de frames sem corrupção.
- **Benchmark:** 60 efeitos simultâneos ≈ 17% de um núcleo **deste host x86**. O número do Snapdragon 685 vem do benchmark do app (Validação → Motor) ou do teste instrumentado.

### Bugs encontrados e corrigidos pelos testes

1. Dub Delay auto-oscilava no padrão (ganho do loop > 1).
2. Tape Stop retinha NaN no filtro após reset.
3. Frequency Shifter deslocava no sentido errado (sinal da transformada de Hilbert).
4. Detecção de fim de cauda desligava o Echo antes de a repetição chegar.
5. Guarda contra explosão confundia ganho legítimo em série com instabilidade.
6. **Estagnação de float** no smoother e no limitador: o bypass total nunca liberava a CPU, e o limitador ficava preso em −0,004 dB.
7. (UI) LEDs criavam animações infinitas mesmo apagados, redesenhando a UI continuamente (bateria).
8. (UI) Arredondamento float fazia parâmetros logarítmicos excederem o máximo.

## Testes JVM

```bash
./gradlew testDebugUnitTest
```

- `FxStateTests`: catálogo real (do C++), parâmetros exigidos pela especificação, mapeamento log/linear, 10 presets de fábrica válidos, Toggle/Hold independentes, Hold nunca restaurado "pressionado", clamp e reset de parâmetros, ordem da cadeia, bypass/ALL OFF, aplicar/capturar preset, CRUD de presets com persistência, curvas do Modo Direto, regras da matriz.
- `LabVerdictTests`: só aprova com evidência medida + escuta; captura aberta não basta; Modo A no máximo PARCIAL; Modo C aceita sessão ou global 0; questionário incompleto = inconclusivo.
- `UiScreenshotTest`: renderiza Rack, Rack completo, parâmetros (Echo, Auto Filter), Presets, Direto, Validação (Modo B) e Matriz.
