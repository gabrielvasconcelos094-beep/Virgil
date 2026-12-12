# Virgil 0.4.0 — dicionários EPUB, imagens nos verbetes e interface refinada

## O que há de novo
1. **Dicionários em EPUB.** Em Configurações → Dicionários → *Importar dicionário*, o arquivo pode ser MOBI/AZW **ou** EPUB
   no formato de dicionário do Kindle (marcação `idx:entry`). O formato é reconhecido pelo conteúdo, não pela extensão.
2. **Imagens nos verbetes.** A versão 0.3 descartava as imagens. Agora elas são importadas e aparecem no cartão de consulta:
   símbolos pequenos ficam na linha do texto; figuras maiores aparecem em bloco. Funciona em MOBI e em EPUB.
3. **Interface refinada** (mantendo a identidade "Paper & Forest"):
   - cada tela tem **uma** ação principal em verde cheio ("Importar dicionário", "Baixar", "Salvar no vocabulário"); ações
     secundárias são botões tonais — antes todos eram contornos cinzentos que pareciam desativados;
   - rótulos de seção em caixa de frase (sem versaletes);
   - Configurações: recursos do aparelho (tradução, dicionários, voz) e licenças em grupos com ícone e seta;
   - tela de Dicionários com cartões, direção do idioma em destaque, contagem de imagens e plurais corretos;
   - cartão de consulta: fita terracota ao lado do termo, traduções do dicionário em verde e peso médio, botões de ação
     de verdade ("Salvar no vocabulário", "Ouvir", "Traduzir no contexto (IA)").

## Verificado
- Testes automatizados (host, JVM/Robolectric), todos verdes: `:engine:dictionary` (inclui os testes com o dicionário real,
  via `VIRGIL_TEST_MOBI`), `:feature:reader`, `:feature:settings`, `:core:model`, `:core:data`, `:core:datastore`,
  `:core:designsystem` e `:app` (24 testes). `:engine:dictionary`: 24 testes.
- **Imagens (MOBI):** leitura do registro `primeiraImagem + N − 1` com MOBI sintético (só as imagens referenciadas são
  gravadas; registro de lixo e `recindex` inexistente ignorados; bytes recuperados idênticos); MOBI KF8 recusado;
  no dicionário real (Porto) o mesmo cálculo extrai o `recindex 2` como GIF de 201 px de largura (o logotipo da editora).
  O Porto não tem imagens dentro dos verbetes, então **nenhuma imagem de verbete real foi exibida**.
- **EPUB (sintético):** verbetes, formas flexionadas (`idx:iform`), segundo `idx:orth` como forma, imagem por caminho do zip,
  referência cruzada entre dois arquivos do EPUB abrindo o verbete certo, link externo virando texto, entidades HTML, EPUB sem
  `idx:entry` recusado, DRM recusado e ofuscação de fonte aceita, idioma por `x-metadata` e por `dc:language`.
- **Exibição:** captura Roborazzi do cartão com símbolo em linha e figura em bloco no tema escuro
  (`docs/design/capturas/leitor-dicionario-imagens-escuro.png`) — decodificação real de PNG, legível no escuro.
  e no tema claro (`leitor-dicionario-imagens-claro.png`). Duas falhas apareceram nas capturas e foram corrigidas: a figura
  sobrepunha o texto (altura de linha fixa) e saía com 1/3 do tamanho (dp tratado como px).
- Revisão: referência cruzada para um verbete com imagem traz as dimensões; dicionário importado na 0.3 (sem tabela de
  imagens) continua abrindo sem falhar; EPUB sem `mimetype` no início é reconhecido; âncora inexistente vira texto
  (nunca abre outro verbete).

## Importante: dicionários importados na 0.3
Os que já estão no aparelho foram importados sem imagens. Para ver as imagens, **remova e importe de novo** o dicionário.

## Não verificado
- **O importador de EPUB não foi testado com o seu arquivo**: o anexo não chegou à sessão. Foi escrito conforme o formato
  documentado do Kindle; arquivos fora desse padrão (ou com estrutura diferente) podem ser recusados ou lidos incompletos.
- **Nenhum dicionário com imagens dentro dos verbetes do usuário** foi usado; só imagens sintéticas.
- **Nada foi executado em aparelho.** A avaliação visual vem de capturas do Robolectric, não do seu celular; o desempenho
  de decodificação de imagens e de importação de EPUBs grandes em Android não foi medido.
- Dicionários KF8/AZW3 puros ainda não são lidos (recusados com mensagem).

## Para validar com os seus arquivos
Reenvie o EPUB de dicionário e o dicionário que tem imagens: com eles dá para conferir a estrutura real e ajustar o leitor.
Diga também quais telas ainda incomodam mais na interface.

## APK
`dist/Virgil-0.4.0.apk` (versionCode 4, versionName 0.4.0, assinado com a chave de depuração) —
SHA-256 `f239d9fabb590cd8c8b03f72064c755d225ee1773cfe1cedb5b1c4f6fe362eb6`.
