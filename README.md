# Virgil

Leitor literário para Android com ferramentas de aprendizagem de idiomas que funcionam **inteiramente
no aparelho**: consulta de palavras em contexto, tradução de frases e parágrafos, estimativa de
dificuldade (CEFR) por livro e por capítulo, vocabulário pessoal e revisão espaçada.

Sem conta, sem assinatura, sem anúncios, sem nuvem. A internet só é usada para baixar, uma vez, o
modelo de tradução (e, se o usuário quiser, vozes do próprio Android).

Idiomas: inglês britânico, francês, alemão, italiano e espanhol europeu → português brasileiro.
Livros em português também podem ser lidos.

## Estado atual

| Fase | Conteúdo | Estado |
|---|---|---|
| 0 | Diagnóstico, benchmark de modelos de tradução, decisões de arquitetura | ✅ |
| 1 | Projeto multi-módulo, identidade visual, tema claro/escuro, tipografia, navegação, Room, DataStore | ✅ |
| 2 | Importação EPUB/TXT, biblioteca, leitor, seleção de palavras | ✅ |
| 3 | Motor de tradução local (llama.cpp + modelo único) | ✅ (falta medir no aparelho) |
| 4 | Análise de dificuldade CEFR | ✅ (calibrada na 0.2) |
| 5 | Vocabulário a partir do leitor, revisão FSRS, widget, estatísticas | ✅ |
| 6 | Polimento, verificação, testes de ponta a ponta, APK | ✅ (medições no aparelho pendentes) |
| 0.2 | Pronúncia, IPA, modos Frase/Parágrafo, velocidade da tradução, CEFR calibrado | ✅ ([relatório](docs/entrega-0.2.md)) |
| 0.3 | Importação de dicionários do Kindle (MOBI), consulta instantânea e offline | ✅ ([relatório](docs/entrega-0.3.md)) |
| 0.4 | Dicionários EPUB, imagens nos verbetes e interface refinada | ✅ ([relatório](docs/entrega-0.4.md)) |
| 0.5 | Modos Página, Frase, Parágrafo e Rolagem; marcas "não sei"; tradução no texto em 4 estilos | ✅ ([relatório](docs/entrega-0.5.md)) |
| 0.6 | Tradução da palavra em contexto (IA, dicionário ou desligada); áudio de capítulo (voz do sistema ou voz neural opcional); gerenciador de modelos com exportação e importação verificadas | ✅ ([relatório](docs/entrega-0.6.md)) |
| 0.7 a 1.4 | Janela de tradução à frente, vocabulário que cresce com a leitura, trabalho pesado só quando convém, cartão com o dicionário destacado, interface refeita, cópia de segurança | ✅ ([1.0](docs/entrega-1.0.0.md) · [1.2](docs/entrega-1.2.1.md) · [1.3](docs/entrega-1.3.0.md) · [1.4](docs/entrega-1.4.0.md)) |
| 1.5 | Destaques e notas, caderno, busca no livro, notas de rodapé, palavras do capítulo, revisão com lacuna, abrir EPUB de outros apps; correção de falhas que só apareciam no Android de verdade | ✅ ([relatório](docs/entrega-1.5.0.md)) |

O que já funciona de verdade nesta versão:

- **Biblioteca:** importação de EPUB 2/3 e TXT pelo seletor do Android, em segundo plano e com
  progresso; capas extraídas (ou tipográficas); detecção de duplicatas; recusa clara de EPUB com DRM;
  busca, ordenação, filtro por idioma; exclusão com limpeza dos arquivos.
- **Leitor:** renderização nativa com a tipografia escolhida, hifenização no idioma do livro,
  capítulos, sumário (com âncoras internas), marcadores, retomada automática da posição, progresso,
  modo imersivo, painel "Aa" (fonte, tamanho, entrelinha, parágrafos, margens, alinhamento, tema).
- **Destaques e notas:** destaque uma frase, um parágrafo ou uma expressão em três cores e escreva uma nota. O **Caderno**
  reúne os destaques de todos os livros, abre cada um na passagem e salva tudo em Markdown.
- **Navegação:** busca no livro inteiro (sem diferenciar acentos), notas de rodapé abertas sobre a página, volta ao ponto de
  leitura depois de um salto, tempo que falta no capítulo pelo seu ritmo, imagens ampliáveis.
- **Palavras do capítulo:** as menos comuns, com a tradução do seu dicionário, para salvar antes de ler.
- **Seleção:** toque = palavra (com elisões do francês/italiano), pressão longa + arraste =
  expressão, e expansão para frase ou parágrafo no cartão de consulta; salvar no vocabulário com a
  frase original, o livro e o capítulo.
- **Pronúncia e IPA:** ao tocar numa palavra, ela é pronunciada pela voz do Android na variante do
  livro (inglês britânico, espanhol da Espanha…), com a transcrição fonética do Wiktionary
  (/ˈwɔː.tə/), sem depender do modelo de tradução; Ouvir/Parar; voz e velocidade por idioma.
- **Modos Frase a frase e Parágrafo a parágrafo:** uma unidade por vez com a tradução abaixo
  (ocultável), ouvir e repetir, velocidade, posição "n / total", palavras tocáveis; tradução
  progressiva com pré-tradução só da unidade seguinte.
- **Dificuldade estimada (CEFR):** análise em segundo plano após a importação, com 21
  características (léxico, sintaxe, gramática, expressões e estilo) e modelo calibrado em textos de
  nível conhecido (44% de acerto exato, 90,5% a ±1 nível na validação cruzada), faixa por livro e
  por capítulo, confiança medida e comparação com o nível declarado pelo leitor.
- **Revisão espaçada (FSRS-5):** palavras vencidas + as novas do dia (5 a 25, você escolhe), sempre com a frase do
  livro, lembrando a tradução ou completando a lacuna; som da palavra; desfazer a última resposta; respostas Esqueci/Difícil/Bom/Fácil com o próximo intervalo visível; palavras com memória
  estável (≥ 90 dias) passam a "aprendidas".
- **Widget:** palavra do vocabulário com tradução e frase de origem; frequência de troca e tema
  configuráveis; abre a ficha da palavra ao toque; funciona offline.
- **Progresso:** livros, concluídos, tempo de leitura, minutos por dia e revisões por dia (14 dias),
  leituras em andamento, palavras aprendidas por idioma.
- **Vocabulário, níveis e preferências** persistidos localmente.

- **Tradução local:** um único modelo (TranslateGemma 4B, ou Hy-MT2 1.8B em aparelhos com 4 GB),
  baixado uma vez em segundo plano (retomável, só em Wi-Fi por padrão, SHA-256 verificado) ou
  instalado a partir de um arquivo; executado com llama.cpp no próprio aparelho. Palavra e expressão
  em contexto, frase e parágrafo com texto aparecendo aos poucos; cache local; a última consulta
  cancela a anterior; o modelo é descarregado após inatividade ou sob pressão de memória.

## Instalação

1. Copie o APK (`app/build/outputs/apk/release/app-release.apk` após compilar) para o celular Android (9 ou superior, ARM64).
2. Abra o arquivo e permita "instalar apps desta fonte" quando o Android pedir.
3. Abra o Virgil. Em **Configurações → Tradução**, baixe o modelo recomendado para o seu aparelho
   (TranslateGemma 4B, 2,49 GB, para 6 GB de RAM ou mais; Hy-MT2 1.8B, 1,13 GB, para 4 GB). Por
   padrão o download só acontece em Wi-Fi, pode ser interrompido e retomado, e é verificado por
   SHA-256. Sem internet no aparelho, copie o arquivo `.gguf` para ele e use
   **Instalar a partir de arquivo**.

### Chave de assinatura

O Android só instala uma atualização por cima se ela tiver a mesma assinatura. A chave fica **fora do repositório**. Informe-a em
`local.properties` (que não vai para o Git) ou nas variáveis `VIRGIL_KEYSTORE` e `VIRGIL_KEYSTORE_PASSWORD`:

```
virgil.keystore=/caminho/virgil-release.jks
virgil.keystore.password=...
```

Sem ela o APK sai com a chave de depuração da máquina e não atualiza uma instalação assinada com a chave própria.

## Como usar

- **Importar:** Biblioteca → **+** → escolha um ou vários EPUB ou TXT, ou use **Abrir com** / **Compartilhar** em outro app. O livro aparece com capa (ou capa
  tipográfica) e, em segundo plano, recebe a estimativa de dificuldade.
- **Ler:** toque na capa. Toque no centro da página para mostrar/ocultar os controles (sumário,
  marcadores, capítulos, **Aa** para fonte, tamanho, entrelinha, margens, alinhamento e tema).
- **Consultar:** toque numa palavra para ouvi-la, ver o IPA e a tradução em contexto; pressione e arraste para selecionar
  uma expressão; no cartão, escolha **Frase** ou **Parágrafo** para traduções maiores. As palavras
  consultadas vão para o vocabulário automaticamente (desative em Configurações).
- **Estudar frase a frase:** no leitor, toque no centro da página e use o ícone de tradução da
  barra superior (Frase a frase / Parágrafo a parágrafo). Ao sair, o leitor continua dali.
- **Dificuldade:** pressione a capa e escolha **Sobre o livro e dificuldade** (ou o ícone ⓘ no
  leitor). Informe seu nível em cada idioma em Configurações → Seus níveis para ver a comparação.
- **Revisar:** a aba Revisar mostra as palavras do dia; tente lembrar, revele e avalie
  (Esqueci/Difícil/Bom/Fácil).
- **Widget:** na tela inicial do Android, toque e segure → Widgets → Virgil.

## Pendências conhecidas

Detalhes e justificativas em [docs/entrega.md](docs/entrega.md).

- Medições num celular ARM (latência, memória, bateria): só houve emulador neste ambiente, que não roda a tradução.
- IPA: inglês 94% das palavras dos livros testados; alemão 75%, português 69% (formas flexionadas).
- Tradução da frase de contexto ao salvar uma palavra (a ficha guarda a frase original).

## Documentação

- [Relatório da versão 1.5](docs/entrega-1.5.0.md)
- [Relatório da versão 0.3](docs/entrega-0.3.md) — dicionários do Kindle importáveis ([ADR-0008](docs/adr/0008-dicionarios-kindle.md))
- [Relatório da versão 0.6](docs/entrega-0.6.md) — áudio de capítulo, modelos gerenciáveis, tradução da palavra em contexto ([ADR-0010](docs/adr/0010-audio-ia.md))
- [Relatório da versão 0.5](docs/entrega-0.5.md) — modos de leitura, marcas e tradução no texto ([ADR-0009](docs/adr/0009-modo-pagina.md))
- [Relatório da versão 0.4](docs/entrega-0.4.md) — EPUB, imagens nos verbetes e refinamento da interface
- [Relatório da versão 0.2](docs/entrega-0.2.md) — pronúncia, IPA, modos de estudo, latência, CEFR
- [Relatório de entrega 0.1](docs/entrega.md) — o que foi feito, verificado e o que falta
- [Diagnóstico da análise CEFR](docs/cefr-diagnostico.md) · [Latência da tradução](docs/benchmark/2026-11-latencia.md)

- [Arquitetura e análise técnica](docs/arquitetura.md) — princípios, fluxo de consulta, política de memória, riscos
- [Benchmark de tradução (nov/2026)](docs/benchmark/2026-11-traducao.md) — medições reais de 3 modelos
- Decisões (ADR): [modelo de tradução](docs/adr/0001-modelo-de-traducao.md) ·
  [runtime](docs/adr/0002-runtime-de-inferencia.md) · [EPUB](docs/adr/0003-renderizacao-epub.md) ·
  [dificuldade CEFR](docs/adr/0004-analise-de-dificuldade.md) · [repetição espaçada](docs/adr/0005-repeticao-espacada.md) ·
  [stack e módulos](docs/adr/0006-stack-e-modulos.md) · [voz neural offline](docs/adr/0007-voz-neural-offline.md)
- [Identidade visual](docs/design/identidade-visual.md)

## Compilar

Requisitos: JDK 21, Android SDK com `platforms;android-37.2` e `build-tools;36.0.0`
(a partir da Fase 3 também `ndk;28.2.13676358` e `cmake;3.31.6`).

```bash
git submodule update --init --depth 1      # llama.cpp (third_party/llama.cpp)
echo "sdk.dir=/caminho/para/android-sdk" > local.properties
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # APK minificado (ver "Chave de assinatura")
./gradlew test                   # testes unitários, de banco (Robolectric) e capturas de tela (Roborazzi)
```

Capturas de tela geradas pelos testes ficam em `app/build/outputs/roborazzi/`.

Os testes acima rodam na JVM do computador, que aceita coisas que o Android recusa. Antes de publicar uma versão:

```bash
python3 tools/verificar-api.py          # chamadas que não existem no Android 9 (depois de compilar)
python3 tools/verificar-regex.py        # expressões regulares que o motor do Android recusa
python3 tools/testes-no-aparelho.py     # os testes unitários rodando num Android ligado ao adb (--abi x86_64 em emulador)
```

Testes com o modelo real (opcionais, rodam na JVM do computador):

```bash
cmake -S engine/llama/src/main/cpp -B build-host -DCMAKE_BUILD_TYPE=Release && cmake --build build-host -j
VIRGIL_LLAMA_HOST_LIB=$PWD/build-host/libvirgil_llama.so \
VIRGIL_TEST_MODEL=/caminho/translategemma-4b-it-Q4_K_M.gguf \
./gradlew :engine:llama:testDebugUnitTest :engine:translation:testDebugUnitTest
```

## Estrutura

```
app/                 Application, MainActivity, navegação, AppContainer (injeção manual)
build-logic/         Convention plugins do Gradle
core/model           Tipos de domínio (Kotlin puro)
core/designsystem    Cores, tipografia (Literata, Source Serif 4, EB Garamond, Inter), componentes
core/database        Room: entidades, DAOs, esquema exportado em core/database/schemas
core/datastore       Preferências
core/data            Repositórios
engine/speech        Voz do Android e léxicos IPA (assets/ipa)
feature/*            Biblioteca, Leitor (e modos Frase/Parágrafo), Vocabulário, Revisar, Progresso, Configurações
tools/mt-benchmark   Harness e conjunto de testes usados para escolher o modelo de tradução
tools/cefr-calibration  Calibração do modelo CEFR · tools/ipa-lexicon  geração dos léxicos IPA
tools/tts-eval       Avaliação de vozes neurais (ADR-0007)
docs/                Arquitetura, ADRs, benchmark, design, licenças das fontes
```

## Privacidade

Livros, palavras, traduções, revisões, estatísticas e preferências ficam no armazenamento privado do
app. O Virgil não tem servidor, não coleta telemetria e não envia trechos de livros a lugar nenhum. O cliente de telemetria que vem dentro do ONNX Runtime (vozes
neurais) é retirado do pacote; um teste falha se ele voltar.
O backup automático do Android (se o usuário o ativar no sistema) inclui banco e preferências e
exclui livros e o modelo.
