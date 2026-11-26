# Próxima sessão — pendências do plano de evolução

O que já está pronto (até a 1.5.0): DJ FX (pads PERF, 28 efeitos) e Sound FX (16 pads, 74 sons, bancos) — ver docs/DJ_FX.md. Até a 1.4.0: pré-escuta (SPLIT/USB 4 canais), MIDI com LEARN, tom + pré-análise da biblioteca, Sound Packs originais + loops no tempo do deck, Remix Studio com 4 stems e troca de bateria. Até a 1.3.0: DJ Mode completo (decks, BPM/grade, sync, quantize, roll/reverse, efeitos, sampler, gravação, **key lock WSOLA**), **biblioteca com pastas, renomear, arrastar e deslizar para o deck livre, dentro e fora do DJ Mode**. Detalhes em `CLAUDE.md` e `docs/DJ.md`.

## Pendências, em ordem sugerida

1. **Chave de assinatura definitiva (urgente, o Josué quer só ATUALIZAR, não reinstalar)**: a 1.7.0/1.7.1 usam a chave debug 4d8401e6… que só existe no ambiente de build (`~/.android/debug.keystore`); se o ambiente for recriado, a próxima versão não instala por cima. Preservar essa chave fora do ambiente (decisão do Josué: segredo do GitHub Actions, ou commitar a keystore debug com os riscos descritos no `CLAUDE.md`). Texto anterior: a keystore original (CN=FX Studio) se perdeu; as releases usam a chave debug do ambiente, que muda quando o ambiente é recriado. Decidir com o Josué uma chave definitiva guardada fora do repositório (ex.: segredo do GitHub Actions) para as próximas versões instalarem por cima.
2. **Validação física no Redmi** (depende do aparelho): Validação › J completa, incluindo o **Autoteste 1.4** (stems: velocidade real; Remix com key lock: pior callback), SPLIT com fone com fio, interface USB 4 canais (se houver), controlador MIDI USB/BLE (se houver), gestos da biblioteca, tom em músicas reais, loops no compasso, troca de bateria no Remix, temperatura numa sessão longa.
3. **Remix com IA (opcional)**: avaliar um modelo de separação com licença compatível e versão quantizada (ex.: exportar para ONNX/TFLite) — só se o tempo e a temperatura no Snapdragon 685 forem aceitáveis; a interface já aceita stems externos (mesmo formato de cache). Alternativa: separar no computador e importar os stems.
4. **MIDI**: LEDs de retorno, mapeamentos prontos de controladores populares, sensibilidade do jog configurável na tela.
5. **Pré-escuta**: botão de "split" com o master em estéreo quando a interface tem 4 canais (hoje 1/2 estéreo + 3/4 estéreo); medidor de nível do fone.
6. **Sons — PRIORIDADE (substitui "mais variações por gênero")**: **samples reais** de bibliotecas gratuitas com licença de redistribuição (CC0 primeiro), no lugar de mais síntese. Plano completo, fontes, critérios e lacunas em **`docs/SONS.md`** (§3–§7). Ordem: combinar com o Josué o fluxo de download (Chrome Tools logado na Freesound/Sonniss ou download manual) → curadoria + manifesto de licenças → `AssetPackInstaller` + metadados/créditos → remontar bancos SFX e kits. **Nunca preencher lacunas com sons sintetizados.** Depois: transposição de tom dos packs, exportar/compartilhar packs via manifesto.

## Prompt para iniciar a próxima sessão (copie e cole)

```
Projeto FX Studio (Android: Kotlin + Compose + C++/Oboe), repositório gxjosue7/fx-studio, branch main, pasta /home/user/fxstudio. Leia primeiro CLAUDE.md e docs/PROXIMA_SESSAO.md (estado, regras e pendências).

Regras: responda em pt-BR; trabalhe direto na main, sem branch separada; pode fazer push ao finalizar, publicar release e distribuir os APKs (release e debug, mesma assinatura, com SHA-256 no entregas/LEIA-ME.md); nunca versionar a keystore; não remova funcionalidades existentes; não substitua tecnologias importantes sem avaliar o impacto; não incorpore conteúdo protegido sem licença; separe teste automático (computador) de validação física (Redmi Note 13 4G) e nunca diga que algo foi validado fisicamente se não foi.

Atenção: a biblioteca de sons deve virar de SAMPLES REAIS com licença de redistribuição (leia docs/SONS.md, topo); não crie sons sintetizados para preencher a biblioteca.

Objetivo: executar as pendências de docs/PROXIMA_SESSAO.md (assinatura da release 1.4.0 com a chave original, melhorias de MIDI/pré-escuta/sons, avaliação de IA para stems) e corrigir o que a validação física no Redmi apontar (relatórios do Laboratório que eu enviar). Conduza com autonomia; para cada item faça benchmark/pesquisa quando o plano pedir, implemente só o que for aceitável no Redmi Note 13 4G e documente as limitações. No fim, relatório: o que foi implementado, testado, desempenho, o que depende de validação física, pendências, commits e próximas prioridades.
```
