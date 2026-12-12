# Entrega 0.7.0

## Fecha o app ao tocar numa palavra (provável causa, não reproduzida)
Na 0.6.4 a tradução à frente pedia itens ao motor em segundo plano. O motor atende "a última consulta vence": um toque cancelava
o item de fundo, o fluxo fechava sem resultado, e `first { … }` lançava `NoSuchElementException` numa corrente iniciada no escopo do
app, sem tratador de exceção, o que encerra o processo no Android. Correções: pedidos de fundo (`background`) não cancelam nem
atrasam um toque e cedem a vez; fluxos sem resultado são tratados (tenta de novo); todo o trabalho de fundo captura exceções; o
escopo do app ganhou um `CoroutineExceptionHandler` que só registra no log. A causa foi deduzida do código, não vista num aparelho.

## Google ML Kit como motor de tradução (opcional; a IA continua)
- Modelos e armazenamento → "Motor de tradução": IA do aparelho (padrão) ou Google ML Kit; lista de idiomas com baixar/remover
  (precisa do idioma do livro e do português), opção de baixar só no Wi-Fi.
- Frases: direto do ML Kit. Palavras: o ML Kit não traduz palavra no contexto; o motor traduz o começo da frase até a palavra e sem
  a palavra, e fica com a diferença ("They talked" → "Eles conversaram"; "They" → "Eles"). Se a diferença não for limpa, traduz a palavra sozinha.
- Com o ML Kit, "traduzir à frente" e "traduzir o capítulo" somem (não há o que guardar: a tradução é imediata).
- Verificado no computador (com um backend de teste no lugar do ML Kit): lógica da diferença, idiomas não baixados, releitura dos
  idiomas após reabrir o app, troca de motor. Só no aparelho: o download dos modelos, a qualidade e a velocidade reais do ML Kit.
- O ML Kit é um serviço do Google com termos próprios; foi acrescentado à tela de licenças.
48ec161fcde82d5ccda60a88749930799c6e5ba472a236b1147530fa476f8e72  dist/Virgil-0.7.0.apk
