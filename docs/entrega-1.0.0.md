# Virgil 1.0 — leitor mais simples, tradução visível, voz única, toque em palavra

> **Correção 1.0.1 (APK `dist/Virgil-1.0.1.apk`, versionCode 16, SHA-256 `04a2e9be13eb9a06a7a2732076ac151830dd0132a358d9cd032d69d578819f1f`).** O 1.0.0 errou ao tirar do toque o cartão da palavra (transcrição fonética, verbetes dos dicionários importados e tradução da IA), deixando-o atrás de "Mais detalhes". No 1.0.1 **um toque volta a abrir o cartão completo** e a mostrar a nota de tradução sobre a palavra, e fala a palavra. O que o modo de toque decide agora é só a marcação: em "Falar; dois toques marcam" as opções de marcar aparecem com dois toques rápidos na mesma palavra ou pelo botão "Marcar" do cartão; em "Falar e oferecer a marcação" elas já vêm no primeiro toque. A caixa pequena (`WordBox`) foi removida. Nada é marcado sem sua escolha. Testes: `:app` 54/0 falhas em 3 execuções limpas seguidas, `:feature:reader` 69/0, `:core:model` 27/0. Os trechos abaixo sobre "caixa de marcação" descrevem o 1.0.0.

APK: `dist/Virgil-1.0.0.apk` (não versionado; versionCode 15) · SHA-256 `a71a3f643bcc262c4e1dd68c7e3f7f8d7ef694b0f794a258590121f94f5b0064`
Documentos do processo: `docs/auditoria-ux-1.0.md` (auditoria), `docs/proposta-ux-1.0.md` (proposta). Capturas: `docs/design/capturas-1.0/` (antes: `docs/design/capturas/`).

**Tudo foi medido no computador (JVM e Robolectric). Não havia aparelho nem emulador.** As capturas são renderizadas no computador; nenhuma medição de voz foi feita num celular.

## O que mudou

### Tradução do capítulo
- **"Traduzir"** está nos controles do leitor (um toque na tela mostra a barra de baixo: ‹ Capítulo N de M › e as ações **Áudio · Traduzir · Texto**).
- **Barra de tradução** abaixo do texto: um segmento por parágrafo, largura proporcional ao tamanho. Traduzido = escuro, em parte = intermediário, pendente = claro, em processamento = pulsa (desligado com "reduzir animações"), posição de leitura = marca mais alta. Tocar num segmento abre a folha já no trecho.
- **Folha "Traduzir"**: estado e contagem; "Traduzir capítulo" / "Traduzir o que falta" / "Continuar a traduzir" / "A partir daqui"; Pausar, Retomar, Cancelar; "Traduzir este trecho"; opções (traduzir à frente, só com o carregador); apagar trecho, capítulo ou livro, com confirmação.
- **O que está "pronto" vem do cache de traduções** (fonte única), não de um contador: vale para o que foi traduzido pela tarefa, pela janela de leitura ou por toque, e sobrevive ao fechamento do app. Pedidos por trecho têm banco v7 (`toBlock`, migração automática testada).
- **Apagar** só toca o cache de traduções e as linhas de tarefa. Teste (`TranslationDeletionTest`): vocabulário, marcas, marcador, nota, posição e o arquivo do livro ficam idênticos depois de apagar trecho, capítulo e livro. O apagar roda sem cancelamento: fechar a folha no meio não deixa a operação pela metade.
- **A arquitetura térmica/de bateria do 0.9 continua**: um item por vez, pausa por calor/bateria, histerese. Não há tradução automática do livro inteiro.

### Voz
- **Causa da alternância (francês), reproduzida no computador**: o MMS sintetizava cada frase isolada; sem contexto, o timbre varia. Com 2 frases de vizinhança a similaridade do locutor sobe a 0,93–0,97 (mínimo de 0,56 nas isoladas). Não era o ruído do modelo.
- **Correção**: o áudio de capítulo neural sintetiza grupos de até 300 caracteres e corta no vale de energia (`PcmSplit`), mantendo uma marca de tempo por frase.
- **Uma voz por idioma**, guardada: Configurações → Voz. Por idioma: "Automática", "Voz 1…6" do sistema e "Voz neural (IA)" (com download se faltar; o italiano não tem), cada uma com "Ouvir". A escolha do sistema é determinística (nota, depois nome) e o áudio gerado grava o **nome real** da voz.
- **Áudios antigos**: o painel mostra "Gerado com: …" e avisa quando não é a voz atual. O arquivo não muda; gerar de novo usa a voz escolhida. Áudios do sistema anteriores ao 1.0 não guardaram o nome da voz: aparecem como "voz do sistema (nome não registrado)" e **não** recebem aviso de divergência (não dá para saber).
- Ouvir um áudio para a leitura em voz alta e vice-versa.

### Ao tocar em uma palavra
- **Modo A (padrão), "Falar; dois toques marcam"**: um toque fala a palavra e mostra a nota; um segundo toque rápido na mesma palavra (400 ms, sem `onDoubleTap`, então a fala não atrasa) abre a caixa pequena.
- **Modo B, "Falar e oferecer a marcação"**: um toque já fala e abre a caixa.
- **Caixa**: "Não conheço o significado", "Não conheço a pronúncia", "Tenho dificuldade com ambos", "Já sei", "Mais detalhes" (abre o cartão completo). Sem duplicatas (a marca troca) e **nada é marcado sem escolha**.
- Só tocar para ouvir **não altera nenhum dado**, nem a palavra dada como conhecida por leitura (teste `tocarParaOuvirNaoEsqueceAPalavraConhecidaPorLeitura`).
- Com leitor de tela (TalkBack) ligado vale o modo B, porque o toque duplo rápido não existe nesse modo de uso.
- Configurações → "Ao tocar em uma palavra" (e na folha "Texto" do leitor, aba Leitura).

### Outros
- Menu "Mais opções" (⋮) reúne "Modo de leitura" e "Sobre o livro e dificuldade". Barras de cima e de baixo opacas (o texto não vaza por trás).
- Backup (Modelos e armazenamento → Exportar tudo / Importar) agora leva a voz escolhida por idioma, as vozes neurais escolhidas e o modo de toque; backups antigos continuam legíveis e não mudam nada.

## Revisão independente (Opus) e o que foi corrigido

| # | Achado | Resolução |
|---|---|---|
| 1 | `PretranslationPersistenceTest.cancelarEContinuarNaMesmaHora…` falhava (3 de 4 execuções) com 2 itens simultâneos | **Não era instabilidade só do teste.** No commit 0.9.0 (worktree) falha 1 de 5; é uma corrida de antes do 1.0. `start()` agora espera o job cancelado terminar (`join`) antes de começar. 6 de 6 execuções passam. |
| 2 | Atualizar a cobertura a cada 6 s refazia o plano do capítulo, o hash e gravava a fila | A cobertura agora só é relida **por evento** (abrir o capítulo, parágrafo terminado pela tarefa ou pela janela, cartão fechado). O plano é montado uma vez por capítulo e só os itens pendentes são consultados; `peek()` olha a fila em memória e o banco **sem gravar a fila** e sem fixar nada. Não há relógio. |
| 3 | No modo Página a barra aparecer/sumir refazia as linhas da página | O espaço da barra é fixo enquanto houver tradutor. Teste novo `barraDeTraducaoEACaixaNaoRefazemAsLinhasDaPagina` (confirmado: falha sem a correção). |
| 4 | Um toque "só para ouvir" esquecia a palavra conhecida por leitura; telas de estudo marcavam sozinhas | Corrigido (acima). O padrão de "Marcar como "não sei" ao consultar no cartão" passou a **desligado** (vale só para Frase/Parágrafo e expressões); quem tinha ligado explicitamente mantém. |
| 5 | Rótulo de áudio antigo com valor inexistente | Tratado como "nome não registrado" (acima). |
| 6 | Exportar/importar | Voz, voz neural e modo de toque no backup; teste de ida e volta e de backup antigo. A marca "ambos" é texto na coluna `mark_kind`: teste de gravar e ler. |
| 7 | Apagar cancelável; TalkBack; chaves de cache sem livro | Apagar sem cancelamento; modo B com leitor de tela; a folha avisa que uma frase igual em outro livro também sai do cache. |

## Testes

Suíte completa (`runall11`, resultados conferidos nos XMLs): 17 módulos com testes, **329 testes, 17 ignorados (dependem de arquivos ou variáveis de ambiente), 0 falhas**. (O 0.9.0 anunciou 385 com outra forma de contar; os números não são comparáveis. O código tem 327 `@Test` agora contra 303 no 0.9.0.)

Novos ou reescritos: migração v6→v7 (6), esquecer do cache (`TranslationCacheTest`), cobertura e apagar (`ChapterPretranslatorTest`, +5), `TranslationDeletionTest`, `VoiceSamplesTest`, síntese agrupada e `PcmSplit` (`TtsCoreTest`), `ReaderTest` (15 + toque que não esquece + modo B + toque lento + capturas), `PageModeTest` (7), `ModelBackupTest` (+2), marca "ambos".

## Limitações (ditas sem rodeio)

- **Nada foi testado num aparelho.** Capturas, tempos e comportamento de toque são do computador (Robolectric).
- **Voz**: a investigação usou um modelo (francês), 32 frases, segmentação proporcional, x86. A síntese agrupada de 300 caracteres não foi medida num aparelho nem em taxa de erro de palavras; as marcas de tempo por frase são estimadas.
- A voz neural vale para o **áudio de capítulo**. A pronúncia da palavra tocada e a leitura em voz alta usam a voz do sistema. Não há voz neural para italiano.
- As telas **Frase e Parágrafo** (estudo) mantêm o cartão antigo; não ganharam os dois modos de toque.
- **TalkBack**: o modo B para leitor de tela foi implementado, mas não testado com o TalkBack real.
- Depois de apagar, a tradução à frente pode voltar a traduzir o ponto atual e os 3 seguintes quando a leitura andar (por desenho: o apagar não a desliga).
- As chaves do cache não incluem o livro: apagar um trecho remove também a mesma frase guardada para outro livro.
- **Não existe exportação do vocabulário** no app (nem existia); o backup cobre modelos, vozes, áudios e as escolhas acima.
- Itens do 0.9 seguem valendo (não há caminho sem tela aberta pelo WorkManager para a tradução em lote).
