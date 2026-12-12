# Entrega 0.6.3

- **Tocar na palavra traduz na hora, sem segundo toque.** A causa: a "fonte da tradução da palavra" podia estar em Dicionário/Desligada,
  e então o cartão só mostrava o botão "Traduzir no contexto (IA)". A opção saiu; a IA sempre traduz ao tocar (e, sem modelo instalado,
  o cartão avisa em vez de pedir outro toque). Preferência antiga é ignorada.
- **Traduzir o capítulo agora** (painel "Aa" → Leitura): pede ao motor cada frase e cada palavra (com a frase como contexto, o mesmo
  pedido do toque) a partir da posição atual, com progresso, parar e continuar. Fica no cache do motor; depois tocar só lê o cache.
  Funciona com o app aberto (sem serviço em segundo plano). O tempo depende do aparelho; no benchmark de mesa, uma palavra levou cerca
  de 1,5 s, então um capítulo grande pode levar bastante tempo.
- Modelos: nenhum acrescentado. O catálogo tem TranslateGemma 4B e Hy-MT2 1.8B; o Index-Translate-2B foi medido e ficou atrás.
e9e2f12771cf31110f5750afa27efc7b0db002ebe7c677dff439691694f0abc3  dist/Virgil-0.6.3.apk
