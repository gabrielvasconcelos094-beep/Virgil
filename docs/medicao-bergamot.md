# Medição: Bergamot (Marian) como motor de tradução offline

Medição feita para decidir se vale integrar o Bergamot (o motor do Firefox Translations) ao lado
do Gemma. **Nada foi integrado ao app.** Esta página só registra o que foi medido, o que não foi,
e as limitações.

Todos os números abaixo vêm de uma CPU x86 de desktop (4 núcleos, com AVX). **Não são números de
celular ARM.** As amostras são pequenas (12 + 16 frases escritas à mão), então mostram tendência, não
qualidade geral.

## Resumo

| Pergunta | Resposta | Como foi verificado |
|---|---|---|
| Existe modelo para PT-BR? | **Não.** Só existe `pt` (treinado como "português" genérico). | Índice oficial `models.json` (118 pares): nenhuma variante `pt-BR`. |
| Saem frases em português europeu? | **Sim, em parte.** 6 de 28 frases traziam marcas europeias (`ligo-te`, `estavam a rir-se`, `ligar-lhe-ia`…). | Heurística por expressão regular sobre as saídas. É conservadora, mas só captura marcas óbvias. |
| fr/de/it/es → pt direto? | **Não.** Só `X→en` e `en→pt`; o Bergamot encadeia pelo inglês (`Service.pivot`). | Índice `models.json`. Só o inglês→pt é direto. |
| Dá alinhamento palavra a palavra? | **Sim**, no C++ (`ResponseOptions.alignment`, matriz alvo×origem por frase). | Rodado, inclusive em pares com pivô. A ligação Python oficial não consegue ler a matriz (tipo opaco), então usei uma cópia local corrigida; no app, o JNI leria direto do C++. |
| Compila para Android arm64? | **A biblioteca compila** (`libbergamot-translator.a` + `libmarian.a`, AArch64, com Ruy) com o NDK 28.2. | Compilado aqui. **Não foi executada**: não há aparelho, emulador nem qemu. |
| Funciona em ARM de fato? | **Não verificado.** | Veja "O que não foi medido". |
| Modelos exportáveis/importáveis? | **Sim.** Arquivos simples (`.bin`, `.spm`), com SHA-256 no índice, num bucket público. Não dependem de SDK. | Baixados e rodados direto dos arquivos. |
| Licença dos pesos? | **Não confirmada.** O repositório `firefox-translations-models` é MPL-2.0; o índice não traz campo de licença; a licença dos corpora de treino não está declarada. | Lido o LICENSE do repositório e o `models.json`. |
| Tamanho | ~37 MB por direção (31,6 MB modelo + ~4–5 MB atalho léxico + 0,8 MB vocabulário). Inglês→PT: 1 modelo. Os 4 outros idiomas: 4 modelos `X→en` + o `en→pt` = ~185 MB no total. O Gemma 4B usado hoje tem 2,5 GB. | Tamanhos dos arquivos baixados. |
| Velocidade | 0,01–0,6 s por **frase** (a primeira frase de cada modelo inclui o carregamento). 12 frases: 1,8 s; 16 frases: 2,0 s. O Gemma leva cerca de 1,5–2 s por **palavra** na mesma máquina (medido antes). | Cronometrado. Extrapolar para o celular seria chute. |

## Qualidade da palavra no contexto

Dois conjuntos pequenos, sem sobreposição: os 12 casos de `bench_inflected.py` (nos quais eu
ajustei o prompt do Gemma e também a regra de extração do alinhamento) e 16 casos novos
(`testset_heldout.json`), escritos antes de ver qualquer saída.

| | 12 casos (ajustados) | 16 casos (novos) |
|---|---|---|
| Gemma, prompt de forma flexionada (o que o app usa) | 9/12 | 11/16 |
| Bergamot, beam 4: a forma esperada aparece **na frase traduzida** | 9/12 | 14/16 |
| Bergamot, beam 4: forma esperada **extraída pelo alinhamento** | 8/12 | 11/16 |
| Bergamot, beam 1 (padrão do Firefox): extraída pelo alinhamento | 9/12 | 11/16 |

Como ler:

- Só a linha "extraída pelo alinhamento" é comparável ao Gemma: é a resposta que o usuário veria
  ao tocar na palavra. A linha "na frase traduzida" é um teto, não um resultado.
- A pontuação não é idêntica: a do Gemma aceita a forma esperada como trecho de uma resposta
  maior ("Ligo para você" conta); a do Bergamot exige a palavra inteira, com o clítico com hífen
  separado (`levanta-se` conta como `levanta`).
- Com 12–16 casos, a diferença entre 11/16 e 11/16 não significa nada. O que se pode dizer é que
  **o Bergamot não ficou claramente pior nem melhor** nesta amostra.
- Modo de falha do Bergamot: o alinhamento às vezes aponta a palavra vizinha. No conjunto novo,
  3 das 16 extrações trouxeram outra palavra (`andati → eles`, `rufe…an → Eu`,
  `spielten → crianças`), embora a frase traduzida estivesse certa. Melhorar isso exigiria mais
  heurística de extração, que não foi tentada.
- Beam 1 (o padrão da configuração do Firefox) **corrompe palavras** com o atalho léxico
  (`Esqueci-me do meu guarda-chuva` → `equeci-me do meu guarda-`; `nos saiamos` → `nos avamos`).
  Com beam 4 o problema some (e a frase fica mais brasileira: "Eu esqueci meu guarda-chuva").
  Isso reproduz tanto no wheel oficial quanto na minha compilação, então é do modelo/configuração,
  não do meu build. Beam 4 é o que `bench_bergamot.py` usa por padrão.
- Pivô: o custo aparece na frase `dijeron` → "Foi-me dito" (passiva herdada do inglês) no beam 1.
  Com beam 4 saiu "Disseram-me". Não há medição sistemática do custo do pivô.

## O que não foi medido

- **Execução em ARM** (Android): velocidade, correção do int8 com Ruy, memória, bateria. O código
  indica que o formato `.intgemm.alphas.bin` é independente de arquitetura (em ARM o carregador só
  copia a matriz), mas isso é leitura de código, não teste.
- Tamanho final da biblioteca `.so` (as `.a` têm 46 MB sem otimização de tamanho; a `.so` final
  não foi gerada).
- JNI e integração: o Bergamot não tem binding Android pronto; seria preciso escrever o JNI.
- Qualidade em livros reais, em texto longo, e a qualidade da tradução de frase inteira em PT-BR
  (só amostras curtas).
- Licença dos pesos (ver tabela).

## Observações sobre os repositórios

- `mozilla/bergamot-translator` (branch `main`) está parado desde abril de 2022. O desenvolvimento
  ativo (com Ruy/ARM) está em `browsermt/bergamot-translator`, último commit de maio de 2024; foi
  esse que compilei.
- O pacote PyPI `bergamot` 0.4.5 não serve para o nosso caso: só tem wheels para Python ≤3.10 e
  não lê a matriz de alinhamento.

## Como reproduzir

Os modelos não são versionados aqui. Baixe-os de `https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json`
(campo `baseUrl` + `path` de cada arquivo; descompacte o `.gz`) em pastas `en-pt`, `es-en`, `fr-en`,
`de-en`, `it-en`, e compile o módulo Python de `browsermt/bergamot-translator` com
`-DCOMPILE_PYTHON=ON -DUSE_INTGEMM=ON -DUSE_MKL=OFF` e o OpenBLAS instalado (sem BLAS a tradução
aborta), trocando `def_readonly("alignments", …)` em `bindings/python/bergamot.cpp` por uma função
que converta a matriz em listas.

```
python3 tools/mt-benchmark/bench_bergamot.py --module DIR_DO__bergamot.so --models DIR_DOS_MODELOS \
    [--cases tools/mt-benchmark/testset_heldout.json] [--beam 4] --out resultado.json
```

Resultados desta medição: `tools/mt-benchmark/results/bergamot.*.json` e `inflected.heldout.json`.

## Decisão que cabe ao usuário

O motor é tecnicamente viável (alinhamento sim, compilação ARM sim, modelos exportáveis sim, cerca
de 185 MB, ordens de grandeza mais rápido no desktop). Mas:

1. **O português sai europeu em parte das frases** e não existe modelo PT-BR. Isso fere a regra de
   o app traduzir para PT-BR.
2. Fora o inglês, tudo passa pelo pivô inglês.
3. Falta escrever o JNI e validar a execução em ARM antes de qualquer promessa de velocidade.

Se a resposta for seguir, o caminho seria um terceiro motor atrás da interface `Translator`, mantendo
o Gemma. Se o português europeu for inaceitável, a conclusão é não integrar.
