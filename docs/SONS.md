# Biblioteca de sons (Sound Packs)

Aba **Estúdio › SONS** e painel **LOOPS** no DJ Mode.

> ## ⚠ DIREÇÃO DEFINIDA (auditoria de 2026-11-26) — LEIA ANTES DE MEXER EM SONS
>
> **A biblioteca atual é 100% sintetizada pelo app e não atinge a qualidade desejada.** Decisão do Josué: a FX Studio passa a ter **samples reais, gravados, de qualidade profissional, de bibliotecas gratuitas com licença que permita incorporar e redistribuir dentro do app**. **Não criar mais sons simulados/sintetizados para "preencher" a biblioteca** (nem vocal chops por formantes, nem sirenes/hoovers por oscilador, nem "baterias" por modelo). Síntese continua válida só para o que é processamento (efeitos, PERF, motor dos Drums), nunca como substituto de amostra gravada.
> Seções abaixo: **1** estado atual (auditoria) · **2** problemas · **3** nova direção e critérios · **4** fontes e licenças · **5** autenticação/Chrome · **6** integração técnica · **7** pendências. O restante do documento descreve o que existe hoje (packs sintetizados).

## 1. Auditoria: como a biblioteca funciona hoje

**Arquivos de áudio no repositório: 0.** Não há `.wav/.mp3/.ogg/.flac` em nenhum lugar (`app/src/main/assets` e `res/raw` não existem; `desktop/resources` só tem a DLL). Tudo é gerado em tempo de execução pelo código C++:

| Parte | Quantidade | Origem | Onde |
|---|---|---|---|
| Packs de fábrica (Estúdio › SONS, loops DJ) | 11 packs × 17 = **187 sons** | **Sintetizados** (receita determinística: gênero, tipo, BPM, tom, semente) | `SoundFactory.cpp`/`.h` (render), `SoundPacks.kt` (`FactoryPacks`, `PackGenre`, `SoundKind`) |
| Sound FX do DJ (pads SFX) | **74 sons** (12 chicotes/impactos, 7 mecânicos, 10 sirenes/chamadas, 8 automotivos, 8 eletrônicos, 7 transições, 14 funk) | **Sintetizados** (osciladores, ruído filtrado, modos metálicos, "vozes" por formantes, motor por pulsos, `DrumSynth`) | `SfxFactory.cpp` (`sfxCatalog()`), `SoundPacks.kt` (`SfxPacks`) |
| Drum Pads / Drum Machine / 12 kits | **45 instrumentos** + 13 ritmos | **Sintetizados em tempo real** (`DrumSynth.cpp`) | `DrumEngine.cpp`, `DrumSynth.cpp`, `DrumFactory.kt` |
| FX Pads (Modo Independente) | fontes procedurais | **Sintetizadas** ("nothing is a pre-recorded sample", `Sources.h`) | `Sources.cpp`, `PadBank.cpp` |
| PERF (28 efeitos), 74 efeitos de slot, 60 efeitos do rack | — | **Processamento** do áudio do deck/entrada (não são sons) | `DjPerformance.cpp`, `DjEngine::motionStep`, `effects/` |
| Samples do usuário ("Meus sons", importados) | variável | **Reais, mas do usuário** (licença é responsabilidade dele) | `SoundLibrary.import`, `SampleDecoder.kt` |
| **Samples reais de terceiros distribuídos** | **0** | — | — |

Nada usa Web Audio API/osciladores de navegador: o app é Android nativo (Kotlin/Compose + C++/Oboe) e desktop (miniaudio/WASAPI). "Síntese" aqui = código C++ no motor.

**Origem/licença dos sons:** os 187 + 74 + 45 + FX Pads são código original do projeto (licença registrada no próprio pack: "Conteúdo original gerado pelo FX Studio"). Não há arquivo de terceiros, logo não há dúvida de procedência — **e também não há nenhum sample real**. Não existe nenhum sample cuja origem seja "desconhecida" no repositório.

**Estrutura técnica (para não reinvestigar):**
- **Modelo:** `SoundItem` (id, packId, name, genre, kind, bpm, bars, root, minor, variant, seed, `file`, durationS, tags, `sfx`, `sfxBeats`) e `SoundPack` (`origin`: FACTORY / USER / **OFFICIAL**, `license`, `author`, `version`). `SoundItem.file != null` = WAV em disco; `sfx != null` = Sound FX nativo; senão = render do `SoundFactory`.
- **Carregamento:** `SoundLibrary.audio(item)` (Kotlin, off-main, `Dispatchers.IO`): WAV → `readWav` (`SampleDecoder.parseWav`, PCM 8/16/24/32 e float, qualquer taxa, mono/estéreo); sfx → `bridge.renderSfx`; fábrica → `bridge.render`. Cache LRU de 64 MB (float estéreo). Resultado é sempre float PCM.
- **Reprodução:** pré-escuta = `AudioTrack` próprio (`SoundPreview`, independente do motor). Pads SFX = `SfxPlayer` (C++, 16 pads, 24 vozes, quantize, modos ONE SHOT/HOLD/TOGGLE/LOOP, choke, envios de reverb/eco): o `Sample` fica **inteiro em RAM** (`std::vector<float>` estéreo), trocado por ponteiro atômico e liberado fora do callback. Loops = `LoopPlayer` no relógio de batidas do deck (+ key lock WSOLA). Drum Pads/Drum Machine/sampler do DJ = **16 slots de sample** do `DrumEngine` (`DrumController.importSample`, ids `sample:<slot>`).
- **Pads:** `SfxPadConf.sound` = id de `SoundItem` (ex.: `sfx_air_horn`). 8 bancos de 16 pads em `SfxFactoryBanks` (`SfxBanks.kt`: FUNK SUBMUNDO, MANDELÃO, FUNK 150, FUNK RAVE, TRANSITIONS, DJ SIGNATURE FX, SIRENS & IMPACTS, PERSONAL SOUNDS vazio), salvos em `sfx.json` (`SfxController`). Estúdio › SONS → "PAD" manda um som para um slot dos Drums; "L1–L4" para os loops do DJ.
- **Modo independente:** Drum Pads/Drum Machine/Kits usam `DrumSynth` ou "sample:<slot>"; kits de fábrica (`DrumFactory.kt`) só referenciam instrumentos sintetizados; samples do usuário persistem como PCM float cru em `FileSampleStore` (`sample_<slot>.f32`, dentro de `drums.json`). FX Pads = fontes procedurais (`Sources.cpp`).
- **Importação:** 3 caminhos, **com limites diferentes**: Drums (`DrumScreens.kt`, `DrumPadSheet.kt`, `DjPanels.kt`) até **10 s** (`SampleDecoder.MAX_SECONDS`) e **16 slots**; Estúdio › SONS e SFX (`StudioScreen.kt`, `DjSfxPanels.kt`) até **60 s** (`SoundLibrary.MAX_IMPORT_S`), gravados como WAV 16-bit em `userDir` (pack "Meus sons"). Formatos: WAV direto; MP3/OGG/M4A/AAC/FLAC por `MediaCodec` (Android).
- **Organização:** categorias (`SoundKind.Category`: Loops, One-shots, FX, SFX), filtros por gênero/tipo/BPM/texto, favoritos (★, em `sounds.json`), bancos de pads, packs do usuário. **Não há** tags de licença na interface, nem "autor/fonte" por som, nem filtro por licença.
- **`PackManifest`** (`SoundPacks.kt`): valida manifesto JSON (id, nome, versão, **licença obrigatória**, itens com `file` dentro da pasta, sem `..`). **Só é chamado nos testes** (`StudioTests.kt`): **não existe instalador, leitor de `assets/` nem pasta de packs** — é o ponto de entrada previsto para os packs reais, mas está incompleto.
- **Internet:** nenhuma dependência. O `AndroidManifest.xml` **não tem permissão INTERNET** e não há cliente HTTP no código: tudo funciona offline. Consequência: samples reais terão de **ir dentro do APK/instalador** (ou ser baixados manualmente pelo usuário), a menos que se adicione INTERNET de propósito.
- **Latência/desempenho:** Oboe `LowLatency`, `Exclusive` quando disponível (`FxEngine.cpp`); sampler com 16 vozes + reverb + eco ~300× tempo real, pior bloco de 192 quadros 94 µs (computador); 74 SFX gerados em ~0,5 s. **Latência real de toque→som no Redmi Note 13 4G nunca foi medida** (só o computador). Com samples reais o custo muda: leitura de RAM em vez de síntese (barato), mas **memória** passa a pesar (60 s estéreo 48 kHz float ≈ 23 MB por sample; manter one-shots curtos e loops de poucos compassos).
- **Testes:** `StudioTests.kt`, `StudioUiTest.kt`, `PerfSfxTests.kt` (JVM); `native-tests/dsp_tests.cpp` ("sfx: catalog", "sfx: sampler", `StudioSelfTest`).

## 2. Problemas identificados

1. **Nenhum sample real**: kits, packs e Sound FX são "simulações". Qualidade percebida abaixo de bibliotecas de DJ/produção (Splice, Loopmasters etc.), que é o padrão esperado.
2. **Vocal chops, chamadas ("Ei!", "Ô!", "Uh!"), gritos, trompete, sax, gaita, sirenes, motores, derrapagem, "carro passando"** são imitações por formantes/osciladores: o tipo de som em que síntese soa menos convincente.
3. **Funk (tamborzão/mandelão):** os "loops de bateria" são padrões escritos pelo projeto tocados com instrumentos sintetizados; nenhuma gravação real de tamborzão, atabaque, pontinhos ou vocais de baile.
4. **Sem metadados de procedência por som** (autor, URL, licença, atribuição): só uma string de licença por pack. Não dá para incorporar CC-BY nem rastrear CC0.
5. **`PackManifest` sem instalador**, sem `assets/`, sem pasta de packs oficiais: a infraestrutura para samples reais está pela metade.
6. **Limites de importação inconsistentes** (10 s e 16 slots nos Drums × 60 s no Estúdio/SFX).
7. Sem validação física do desempenho/latência no aparelho (pendência já registrada).
8. A decisão anterior ("síntese própria para todos os 74 sons, eliminando a dúvida de procedência") trocou **qualidade** por **segurança jurídica**. A pesquisa abaixo mostra que existe caminho que dá as duas coisas (CC0 verificado por arquivo).

## 3. Nova direção e critérios obrigatórios

**Prioridade: arquivos reais (de preferência WAV 24/16-bit, 44,1/48 kHz) de bibliotecas gratuitas com licença que autorize expressamente incorporar e redistribuir dentro de software.**

Critérios (um sample só entra se cumprir todos):
1. **Licença documentada por arquivo**, com URL da página do arquivo, autor, data de download e texto/identificador da licença, registrados em manifesto (`LICENCAS_SAMPLES` do pack — ver §6).
2. **Preferência absoluta: CC0 / domínio público.** Sem exigir atribuição, sem restrição comercial, redistribuível.
3. **CC BY** só se o app tiver tela de créditos que liste cada autor/obra/licença (e a licença permita redistribuir o arquivo dentro do app). Decisão por pack, registrada aqui.
4. **Proibido:** CC BY-NC, CC BY-ND, CC BY-SA sem avaliar impacto, "Sampling+", "free download" sem licença clara, "royalty-free" que só permite usar **em músicas/projetos** mas **não** redistribuir o arquivo (como a maioria dos packs comerciais/gratuitos de produtores), conteúdo de DJ drops/vocais de terceiros, e **qualquer arquivo sem origem comprovada → classificar "desconhecida" e NÃO usar**.
5. **Redistribuição:** os arquivos vão **dentro do APK/MSI** como parte do software. Isso é "incorporação e redistribuição em software"; só licenças que permitam redistribuição do arquivo qualificam. **Nunca** expor os arquivos como biblioteca avulsa/soundboard/download separado sem licença que permita (CC0 permite; "embutido em projeto" não).
6. **Qualidade:** gravação real, sem clipping, silêncio de cabeça/cauda aparado, normalizada, one-shots secos, loops com duração em compassos inteiros e BPM/tom nos metadados, nome padronizado. Audição obrigatória antes de entrar (descartar o que soar amador).
7. **Não "completar" lacunas com síntese.** Se uma categoria não tiver bom conteúdo livre, ela fica menor ou vazia e a lacuna é registrada em §7. Os sons sintetizados atuais continuam funcionando (não remover funcionalidades), mas viram **"básicos/legado"**, não a biblioteca principal.
8. Nada de treinar/derivar modelos de IA com esses arquivos (várias licenças proíbem).
9. Sem conteúdo protegido de terceiros (música, DJ drops, vocais de faixas), mesmo "sample" de funk de faixa conhecida.

## 4. Fontes avaliadas (licenciamento)

Legenda: ✅ verificado lendo a página oficial nesta auditoria · 🔎 só por resultado de busca/fonte secundária (confirmar na fonte antes de usar) · ❓ não verificado.

| Fonte | Licença | Download | Incorporar/redistribuir no app? | Veredito |
|---|---|---|---|---|
| **Freesound** (freesound.org) ✅ | **Por arquivo**: CC0, CC BY, CC BY-NC (e Sampling+ antigo). Resumo oficial da FAQ: CC0 "você pode fazer praticamente o que quiser… até vender, mas não pode dizer que é o autor". | Conta gratuita obrigatória para baixar o original; **API: original exige OAuth2**; previews (OGG/MP3) mais fáceis mas com qualidade menor. | **Sim, somente os arquivos CC0** (e CC BY com créditos). **Atenção:** os **Termos da API** dizem que a API é **gratuita só para uso não comercial**; uso comercial exige contato/licenciamento. Logo: baixar **manualmente** pelo site (ou combinar com a Freesound) e **registrar a licença de cada arquivo**; não usar a API para baixar em massa nem dentro do app. Filtrar sempre por `license:"Creative Commons 0"`. Cada upload é de um usuário: desconfiar de uploads que são trechos de faixas/filmes conhecidos marcados como CC0 por engano (CC0 do uploader não vale se ele não era o dono). | **Principal fonte** para scratch, vinyl stop, backspin, sirenes, air horns, vocal chops genéricos, impactos, risers, mecânicos/ambientes. **Exige conta + (idealmente) Chrome/navegador logado** — ver §5. |
| **Sonniss GameAudioGDC** 🔎 (sonniss.com/gameaudiogdc) | Licença própria da Sonniss ("royalty-free", mundial, não exclusiva). Fontes secundárias: pode usar comercialmente, **sem atribuição**; **não pode** treinar IA; **não pode** redistribuir os sons **avulsos/como biblioteca** (só embutidos em projeto/jogo/app). A página oficial devolveu 403 ao acesso automatizado e o texto que achei é um espelho **não oficial**. | Cadastro (e-mail) para baixar os bundles de vários GB. | **Provável sim**, por ser "embutido em aplicativo", mas **confirmar o texto da licença do ano do bundle** (vem em `License.pdf` dentro do download) — risco: um **banco de sons dentro de um app de soundboard/sampler** pode ser lido como "distribuição como biblioteca". Perguntar à Sonniss por escrito se necessário. | Ótima qualidade (profissional) para impactos, risers, whooshes, mecânicos, motores, ambientes. **Condicionada à leitura do `License.pdf`**. |
| **Mixkit** (mixkit.co) ✅ parcial | "Sound Effects Free License" (texto abre em *modal*, **não consegui ler o corpo**). Termos de uso (lidos): proíbem **sublicenciar, vender, e "agregar/coletar Itens e disponibilizá-los em base de estoque/inventário"**. Páginas dizem: comercial ok, sem atribuição. | Sem conta para a maioria. | **Não presumir.** O corpo da licença e os Termos apontam contra empacotar vários arquivos num app/biblioteca. **Só usar com autorização escrita**. | **Evitar** como base. Pode servir para ouvir referência (tem "DJ record scratch"). |
| **Citizen DJ** (Library of Congress) ✅ | Oficial: todo áudio do site é "livre para usar do ponto de vista de direitos autorais"; **cada item deve trazer declaração de uso**. Gravações em domínio público/CC0/CC BY (Free Music Archive etc.). **Gravação ≠ composição:** checar também a obra musical. Projeto experimental do LC Labs (pode sair do ar). | Sem conta. | **Sim, item a item**, registrando a declaração de uso de cada um. | Bom para **loops/vozes históricas, breaks, vocais** (jazz, blues, discursos) — **não é funk/eletrônico**; aplicação limitada. Cuidado: "free to use" ≠ "pode redistribuir o arquivo": no domínio público sim; em itens CC BY exige créditos. |
| **Pixabay** (sons) 🔎 | Content License: uso comercial ok, sem atribuição; **proíbe vender/distribuir como arquivo "standalone"** (sem esforço criativo). Há conteúdo CC0 separado. | Sem conta para a maioria. | **Não** como biblioteca embutida (equivale a redistribuir arquivos). Só o que estiver marcado CC0. | Baixa prioridade. |
| **Looperman** 🔎 | "Royalty-free, uso comercial e não comercial" **dentro das músicas**, sob termos do site; uploads de usuários, **não é CC0** e muitos loops são derivados de material protegido. | Conta gratuita. | **Não** (não autoriza redistribuir o arquivo). | Descartar para embutir. |
| **99Sounds** 🔎 (99 Drum Samples etc.) | "Royalty-free" do produtor; sem CC0 declarado. Packs gratuitos costumam proibir redistribuição do arquivo isolado. | Cadastro/e-mail. | **Não presumir**: precisa do texto. | Verificar um a um; baixa prioridade. |
| **Samples From Mars, Cymatics free, Splice free, Loopmasters free, SampleSwap, Zapsplat** 🔎/❓ | Licenças "royalty-free" que permitem usar **em músicas** mas **proíbem redistribuir os arquivos** (Zapsplat diz isso expressamente) | Cadastro | **Não.** | Descartar (já era a conclusão da 1.5.0 para Splice/Cymatics/Loopmasters). |
| **OpenGameArt (filtro CC0)**, **Kenney (áudio CC0)**, **Wikimedia Commons / Internet Archive (itens PD/CC0)**, **ccMixter (CC0)** ❓ | CC0/PD **por item** (não verificado nesta auditoria) | Sem conta (OGA/Kenney/Archive) | **Sim se CC0/PD confirmado no item** | **A explorar** (sessão seguinte): especialmente UI/impactos/risers e material de domínio público. |

**Funk brasileiro / tamborzão / mandelão / vocal chops de baile:** não encontrei nenhuma biblioteca gratuita **com licença de redistribuição** para esse estilo (os packs de funk de produtores são "royalty-free p/ músicas", sem redistribuição, e os vocais de baile costumam ser de faixas protegidas). Caminhos honestos: (a) **Freesound CC0** (atabaque, tamborim, agogô, cuíca, apitos, buzinas, vozes de torcida genéricas); (b) **Citizen DJ / Archive** para percussão e vozes de domínio público; (c) **gravações originais** feitas/contratadas para o projeto (instrumentos reais, vozes de quem autorizar por escrito); (d) **contato com produtores** para licença específica de redistribuição. **Não** preencher com síntese.

## 5. Contas, autenticação e Chrome

- **Freesound** — exige **conta gratuita** para baixar originais. A **API v2** existe (busca, metadados, previews); o **download do original exige OAuth2** (com o consentimento do usuário logado) e os **Termos da API limitam a API a uso não comercial** (comercial: negociar). Para a FX Studio: usar a API **só para pesquisar/triar** (se o Josué quiser, com chave própria dele) e baixar os originais **pelo navegador logado**, arquivo a arquivo, gravando a licença.
- **Sonniss** — cadastro por e-mail para receber o link do bundle (gigabytes): é **download manual** do Josué (ou via navegador logado).
- **Looperman/99Sounds/etc.** — descartados para embutir.
- **Citizen DJ, Kenney, OpenGameArt, Archive** — sem login.
- **Chrome Tools / Claude no Chrome:** **necessário** para baixar da Freesound **e** da Sonniss com a conta do Josué (o ambiente em nuvem desta sessão não tem as credenciais dele e **não vamos burlar autenticação**). Ele precisa estar logado no Chrome e permitir a automação; só então o Claude consegue abrir as páginas dos arquivos, **ler a licença de cada um**, baixar e preencher o manifesto. Sem Chrome Tools, o fluxo alternativo é o Josué baixar manualmente e colocar os arquivos em `entregas/`/pasta combinada. **Não** precisa de Chrome para Citizen DJ/Kenney/OpenGameArt/Archive (download direto).

## 6. Integração técnica prevista (não implementada ainda)

1. **Local dos arquivos:** `app/src/main/assets/samplepacks/<pack>/…` (e o mesmo conteúdo em `desktop/resources`), com **`pack.json`** (`PackManifest`: `origin=OFFICIAL`, `license` do pack) e, por som, **fonte, autor, URL, licença, data** (estender `SoundItem` com `source`, `author`, `licenseId`, `url`, `attribution`). Um **`CREDITOS.md`** gerado + tela "Créditos e licenças" no app (obrigatória se houver qualquer CC BY).
2. **Formato:** guardar **FLAC ou OGG** (APK menor; hoje a release tem ~10 MB) e decodificar na instalação/primeira abertura para o cache; WAV só para curtos. **Conferir** se o desktop (miniaudio) decodifica o formato escolhido (FLAC sim; OGG precisa de stb_vorbis — não verificado).
3. **Instalador de packs** `AssetPackInstaller`: lê `assets/samplepacks`, valida com `PackManifest.parse` (já exige licença), registra em `SoundLibrary.packs` como OFFICIAL, **sem copiar duas vezes** para disco além do cache. Reaproveitar `SoundLibrary.audio` (item com `file`).
4. **Pads/Independente:** manter o fluxo atual (Estúdio › SONS → PAD → slot do DrumEngine; SFX → `SfxPadConf.sound`). Novos bancos SFX de fábrica devem referenciar ids de samples reais (`SfxFactoryBanks`), e os kits dos Drums precisam de **kits de samples reais** (hoje só instrumentos sintéticos: avaliar mais de 16 slots ou kit por pack). Unificar limites de importação (10 s × 60 s).
5. **Memória/desempenho:** one-shots ≤ 3 s, loops de 2–4 compassos; medir RAM e latência no Redmi (Validação › J) antes de afirmar qualquer coisa.
6. **Testes:** validar todos os manifestos (licença obrigatória, arquivo existe, sem NC/ND), teste que falha se um pack OFFICIAL não tiver fonte/licença por item, e teste de carregamento dos samples reais (`StudioTests`).
7. **Redistribuição:** MSI/APK podem conter os samples; **nunca** publicar a pasta de samples como download avulso, a menos que a licença (CC0) permita e o Josué decida.

## 7. Pendências e próximas etapas

1. **Aprovar com o Josué** o fluxo de aquisição: Chrome Tools logado na Freesound (e Sonniss, se ele quiser), ou download manual dele.
2. **Priorizar categorias** (sugestão): (1) DJ Scratch/Vinyl Stop/Backspin/Rewind/Spinback; (2) sirenes, air horns, DJ drops genéricos (sem marcas/vozes de terceiros); (3) kicks/snares/claps/hats/percussão (kits reais); (4) risers/impacts/sweeps/whooshes/downlifters; (5) mecânicos/motores/ambientes; (6) funk (percussão brasileira real, vocais **só com autorização**).
3. **Curadoria Freesound CC0** (filtro `license:"Creative Commons 0"`, WAV, ≥ 44,1 kHz), **ouvir** cada candidato, registrar manifesto; ler o `License.pdf` da Sonniss antes de decidir usá-la.
4. Explorar Kenney, OpenGameArt (CC0), Internet Archive, Wikimedia Commons, ccMixter e Citizen DJ para o que a Freesound não cobrir.
5. Implementar `AssetPackInstaller`, metadados de licença no `SoundItem`, tela de créditos, testes de licença e (re)montagem dos bancos SFX/kits com samples reais; migrar os sons sintéticos para "legado/básicos".
6. Medir RAM/latência no Redmi Note 13 4G (físico) — **não afirmar** sem teste.

---

## (Estado anterior à auditoria) Referências estudadas (o que foi aproveitado)

Comparação qualitativa feita a partir do conhecimento público dos produtos (sem copiar conteúdo, nomes de packs ou sons):

| Referência | O que oferece | Aproveitado no FX Studio |
|---|---|---|
| Splice, Loopmasters, Cymatics | catálogo grande por gênero/tipo, busca por BPM, tom e instrumento, pré-escuta imediata | filtros por gênero, categoria/tipo, faixa de BPM e busca por texto; ▶ instantâneo |
| Native Instruments (Maschine Expansions) | packs organizados por estilo com kits, one-shots e loops prontos para os pads | packs por gênero com one-shots + loops; "PAD" leva o som para um pad |
| DJcity, BPM Supreme | ferramentas e transições para DJ (intros, risers) | risers, impacts, transições e FX em todos os packs |
| djay, Serato, rekordbox, VirtualDJ | samplers/loops no tempo do deck, disparo quantizado | 4 slots de loop no relógio do deck, quantize por tempo/compasso, parada no fim do loop, key lock |

## (Legado) Packs de fábrica sintetizados

**Nenhum áudio de terceiros.** Cada som é sintetizado na hora pelo `SoundFactory` nativo a partir de uma receita determinística (gênero, tipo, BPM, compassos, tom, semente): baterias e one-shots com os 45 instrumentos do `DrumSynth`; baixos (808 com glide ou saw filtrado), **vocal chops por síntese de formantes** (vogais), risers, impacts, transições e FX sintetizados. Padrões rítmicos escritos para o projeto (convenções de gênero, não cópias de gravações). Licença: livre para usar nas músicas e mixagens do usuário.

11 packs × 17 itens = **187 sons**:

- Gêneros: Funk Tamborzão (130), Funk Mandelão (150), Boom Bap (90), Trap (140), Drill (142), House (124), Techno (132), EDM (128), Reggaeton/Latin (95), Pop/Dance (118), Percussão (110).
- Cada pack: 2 loops de bateria, loop de percussão, loop de baixo, vocal chop, kick, snare, clap, hi-hat, 2 percussões, virada, riser (4 compassos), impact, transição (2 compassos), 2 FX.
- Loops com duração exata de compassos inteiros (emendam sem cliques).

## Funções

- **Pré-escuta** (▶): AudioTrack próprio, independente do motor (toca junto com o que estiver tocando).
- **PAD**: o som vai para um pad dos Drums pelos **mesmos slots de sample** (Drum Pads, Drum Machine e sampler do DJ). Sem segundo armazenamento.
- **L1–L4**: carrega o loop num slot do DJ Mode. No painel **LOOPS** do DJ: ▶/■, quantize (LIVRE / TEMPO / COMP.), KEY (mantém o tom quando o deck tem outro BPM) e nível.
- **Importar**: WAV/MP3/AAC/FLAC/OGG (decodificadores do Android). Recusa com motivo: formato incompatível, silêncio, < 50 ms, > 60 s, mais de 2 canais. Sons > 2,5 s viram loop com BPM estimado pela duração (1/2/4/8 compassos entre 70 e 180 BPM). Vão para "Meus sons" (pack do usuário); packs próprios podem ser criados.
- **Packs oficiais futuros**: `PackManifest` valida um manifesto JSON (id, nome, versão, **licença obrigatória**, itens com arquivos dentro da pasta do pack, tipos conhecidos). Nenhum pack externo é distribuído.

## Loops sincronizados ao deck (`LoopPlayer`)

A posição do loop é **derivada do relógio de batidas** do deck master: `posição = ((batida − início) mod batidas_do_loop) / batidas_do_loop × quadros`. Por isso não há deriva: segue pitch, SYNC, nudge e correções de fase. Início na próxima batida ou compasso da grade (ou imediato sem relógio), parada imediata ou no fim do ciclo, fades de 4 ms. Com KEY, usa o mesmo WSOLA dos decks.

Medido no computador: loop renderizado a 130 BPM num deck a 124 BPM — começa no compasso, **todas as batidas a < 1 ms das batidas do deck por 20 s**, continua alinhado após +6 % de pitch; sem key lock o tom acompanha o tempo, com key lock fica (440 Hz ±1 %).

## Limitações

- A análise automática de BPM erra em padrões sincopados (tamborzão, trap, drill: acha 162/105/106 em vez de 130/140/142). Os packs levam o BPM nos metadados, então os loops não dependem dela; músicas do usuário nesses estilos podem precisar de ajuste manual da grade.
- **Os sons sintetizados não substituem bibliotecas profissionais gravadas** (confirmado pelo Josué em 2026-11-26): são originais e livres, mas ficam como conteúdo básico/legado; a biblioteca principal passa a ser de samples reais (ver topo).
