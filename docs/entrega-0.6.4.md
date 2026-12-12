# Entrega 0.6.4

- **Traduzir à frente enquanto leio** (painel "Aa" → Leitura, ligado por padrão): mantém traduzidos o bloco atual e os 3 seguintes
  (frases e palavras, com os mesmos pedidos do toque). Acompanha a posição, pausa quando o cartão de consulta abre e para ao sair do leitor.
  O cache é em disco e limitado pelo motor (20 mil entradas); não há o que apagar "atrás" da posição, e a memória (RAM) é a do modelo.
- **Lote por frase (não adotado).** `tools/mt-benchmark/bench_batch.py`, TranslateGemma 4B, 12 casos, 65 palavras: uma chamada por frase
  levou 67 s contra 137 s de uma chamada por palavra, mas acertou 6/12 contra 7/12 (e falhou em palavras simples que a chamada isolada acerta).
  Amostra pequena, CPU de mesa. Resultado em `results/batch.json`. Nada mudou no app por causa disso.
- **Motor de tradução offline tradicional:** ver relatório. Nada integrado.
a1fa078133c3fdba0d4d5fd0d483a327b55919bc946254ee719f59ef7ce0179e  dist/Virgil-0.6.4.apk
