# Virgil 0.5.0: modos de leitura, marcas "não sei" e tradução no texto

APK: `dist/Virgil-0.5.0.apk` (não versionado; SHA-256 `93ad4a6abe4495b5c306f66822e8946acf205573b2764c76048467bf38232925`).

## O que mudou
1. **Quatro modos de leitura**, escolhidos pelo menu "Modo de leitura" em qualquer um deles: Página (passa para o lado), Frase, Parágrafo e Rolagem. O modo escolhido é lembrado e o livro abre direto nele; o Voltar sempre leva à biblioteca. Detalhes do Página em [ADR-0009](adr/0009-modo-pagina.md).
2. **Modo Frase** como na referência: barra de progresso fina, a frase em destaque, botão de ouvir a frase inteira, interruptor de tradução automática (a IA traduz cada frase ao avançar, só se ligado), a tradução da palavra tocada entre a frase e a tradução da IA. **Modo Parágrafo** no mesmo estilo; ambos passam para o lado.
3. **Palavra tocada vira "não sei o significado"** (grava no toque, sem apertar nada). Tocando de novo, o cartão permite trocar por "não sei a pronúncia" ou "já sei". Marcas aparecem como realce no texto (mel = significado; sálvia com sublinhado = pronúncia) em todos os modos. Banco de dados passou à versão 3 com migração testada.
4. **Tradução no texto em quatro estilos** (Balão, Destaque, Sublinhado, Substituir), com pré-visualização nas Configurações; o balão aparece acima da palavra tocada, junto da pronúncia e do dicionário importado.
5. Interface editorial refinada (Paper & Forest): fichas, barra e pílula do modo Frase, tokens de marca com contraste medido ([identidade visual](design/identidade-visual.md)).

## Verificado no host (JVM/Robolectric; não há emulador nem aparelho neste ambiente)
- Todos os módulos passam: `core:model`, `core:database` (inclui migração v2→v3), `core:data`, `core:datastore`, `core:designsystem`, `engine:dictionary`, `feature:reader`, `feature:settings`; `app`: 34 testes, 0 falhas.
- Paginação: os fragmentos de cada bloco reconstroem o texto sem partir palavras; nenhuma página medida passa da altura (3 tamanhos de tela/fonte); ida e volta posição↔página; toque numa palavra na continuação de um parágrafo que atravessa páginas devolve o offset certo; atravessar capítulos nos dois sentidos; a página sobe para a palavra ficar acima do cartão; troca Rolagem↔Página pelo menu mantendo a posição (página 5/11 → rolagem, com o texto da página à vista → página 5/11); tocar numa palavra não muda a altura da página em nenhum dos quatro estilos (Substituir aparece como balão nas páginas); a pronúncia da palavra toca sozinha ao tocar (já existia, ligada à preferência de reprodução automática).
- Tempo de paginação medido no host: capítulo sintético de 696.312 caracteres → 749 páginas em ≈1,5 s (JVM do host com Robolectric; **não é número de aparelho**). Roda fora da thread principal.
- Os testes de interface conferem as quatro estilos de tradução (inclusive tocar numa palavra depois de "Substituir"), marcas, modo Frase com palavra entre frase e tradução, e navegação (frase → parágrafo → rolagem; Voltar cai na biblioteca).

## Não verificado
- **Nada foi executado em aparelho real**: gestos, fluidez, fontes, TTS e desempenho em celular são desconhecidos. As capturas são de Robolectric.
- O **importador de dicionário EPUB** nunca foi validado com o arquivo do usuário (o anexo não chegou); só com arquivos sintéticos. Dicionários MOBI importados na 0.3 precisam ser removidos e reimportados para mostrar imagens.
- Com a página deslocada para cima pelo cartão de consulta, a primeira linha pode ficar sob um recorte de tela (notch) em aparelhos reais.
- Não há ainda um item de configuração para escolher o modo padrão; a escolha é pelo menu dentro da leitura.
- O cartão de consulta ficou uma linha mais baixo ("Já sei" passou para a linha de baixo, ao lado de "No vocabulário"), mas continua ocupando cerca de metade da tela.
