# Virgil 1.1.1: toque na palavra mais rápido quando a tradução já está guardada

Problema relatado: com o trecho já traduzido, tocar numa palavra ainda demorava para mostrar a tradução no contexto.

**Não havia aparelho para medir.** O que segue vem da leitura do caminho do toque e de testes no computador. O ganho real de tempo no celular não foi medido.

## O que encontrei e mudei

1. **O toque esperava gravações no disco antes de receber a resposta.** Ao achar a tradução no cache, o motor registrava o uso e a consulta no histórico (duas transações) e só depois entregava o resultado ao cartão. Com a tradução do capítulo gravando ao mesmo tempo, essas gravações entravam na fila do banco. Agora a tradução sai na hora e o uso e o histórico são gravados logo depois, em segundo plano. Nada deixou de ser registrado (teste atualizado: ele espera a gravação).
2. **O cache esperava a gravação de um lote para responder.** A leitura de um resultado usava a mesma trava da gravação em disco. Agora a trava protege só as filas em memória, e a gravação acontece fora dela. O lote em gravação continua visível para quem procura, então nenhum resultado "some" no meio. Teste novo: 300 gravações e esvaziamentos simultâneos, sem nenhuma busca falhando.
3. **Um toque que achava o resultado no cache interrompia o trabalho de fundo à toa.** Agora só o toque que realmente precisa do modelo cancela a geração em andamento.
4. **A palavra que o toque escolhe nem sempre era a que o plano traduzia.** Em formas como "est-ce" (francês), o toque escolhia a forma inteira e o plano traduzia só "est". O plano agora usa a mesma regra do toque. Teste novo: todas as letras de palavras em 5 idiomas, com apóstrofos e hifens, caem em palavras do plano. Tocar exatamente sobre o apóstrofo não seleciona nada (como antes).

## O que continua sem pré-tradução (limites reais)
- Palavras de menos de 3 letras e palavras que você já marcou como conhecidas (inclusive "conhecidas por leitura") ficam fora do plano do capítulo. Tocar nelas ainda roda o modelo. Dá para desligar "Palavras que passo sem tocar ficam como conhecidas" em Configurações.
- A tradução à frente cobre só o parágrafo atual e os 3 seguintes. Se você ler mais rápido do que ela traduz, o toque cai no modelo.
- A primeira tradução após o app ficar um tempo parado inclui carregar o modelo.

## Verificação (no computador)
- Suíte completa (22 módulos): **331 testes, 0 falhas**, contados nos relatórios XML.
- APK: `dist/Virgil-1.1.1.apk` (não versionado), versionCode 18, SHA-256 `2bca10bf0b750831f715f73f8e466bb858dd4866665a6d1584c0897dd1840945`.
- Nada foi medido num celular.
