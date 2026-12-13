# Entrega 0.8.0

Tudo abaixo foi verificado só em testes no computador (JVM e Robolectric). **Nada foi executado em aparelho ou emulador**: bateria,
temperatura, fluidez, rolagem real e o tempo de tradução continuam sem medição neste ambiente.

## O que já era assim (confirmado no código, não mudou)

- **Traduções já ficavam em arquivo**, no banco do aparelho (`translation_cache`, chave = modelo + operação + idioma + texto +
  contexto), e sobrevivem ao fechar o app. Não estavam acumuladas na RAM.
- **O modelo é carregado com mmap** (os pesos são lidos do arquivo, sem cópia para a RAM) e descarregado após 3 minutos parado ou quando o
  Android pede memória.
- **Áudio neural já era gravado em disco**: cada frase vai para um arquivo WAV (`files/audio/...`), com ponto de retomada a cada 5 frases;
  só uma frase de áudio está na memória por vez. Aparece na biblioteca de áudios, toca sem internet e pode ser apagado.
  Não foi mudado, nem comprimido (WAV ocupa cerca de 2 MB por minuto; compressão e cópia para uma pasta pública não foram feitas).

## O que mudou

1. **Traduções em fundo não sujam mais o histórico.** Antes, até a pré-tradução gravava uma "consulta" por item, o que inflava o número
   de consultas do Progresso e gerava uma gravação extra a cada acerto de cache. Agora só o toque do leitor conta.
2. **Escrita em lote.** O trabalho de fundo grava as traduções em grupos de 20 (ou 2 s depois, ou ao pausar o app), e a limpeza do cache
   roda a cada 400 gravações, em vez de a cada inserção.
3. **Capítulos traduzidos de propósito ficam fixados.** "Traduzir este capítulo agora" marca as traduções com o livro; a limpeza do cache
   (limite de 20 mil itens) só apaga as não fixadas. Apagar o livro apaga as fixadas dele. Banco passou para a versão 5, com migração
   automática testada (nada é apagado).
4. **A pré-tradução pula palavras que você já conhece** (consulta em lote ao vocabulário, sem carregar nada na memória) e **pausa** com
   economia de bateria ligada (fora da tomada), bateria abaixo de 20% (fora da tomada) ou aparelho aquecido (Android 10+). A tradução à
   frente enquanto você lê volta sozinha quando melhora; "Traduzir este capítulo agora" mostra "Em pausa: motivo" e continua sozinho.
5. **Palavras que você passou sem tocar viram conhecidas** (ligado por padrão; Configurações e folha de leitura):
   - conta só avanço: voltar, pular por sumário/marcador/busca, trocar de capítulo, folhear rápido (mais de ~110 caracteres por
     segundo) ou saltar mais de 5.000 caracteres não marcam nada; o primeiro ponto depois de um salto só reposiciona;
   - vale na rolagem e nas páginas; a última página conta ao virar o capítulo;
   - ficam de fora as palavras que você tocou, as das frases ou expressões que consultou (guardado na sessão: com salvamento automático
     desligado a palavra tocada não deixa linha) e nomes próprios no meio da frase (exceto em alemão, onde todo substantivo é maiúsculo);
   - não rebaixa nem altera palavras já existentes (novas, em aprendizado, marcadas), não cria cartão de revisão e não aparece em
     listas, contagens, widget nem realces (origem "Leitura" no banco);
   - tocar depois numa dessas palavras a devolve como palavra nova sua; com salvamento automático desligado a linha de leitura é
     apagada em vez de virar entrada;
   - **áudio e leitura em voz alta não contam** (é escuta, e rolam o texto sozinhos);
   - **Estudo (frase/parágrafo)**: avançar de unidade conta só se a tradução não estava na tela. Como a tradução automática vem ligada
     por padrão, nesse modo, na configuração padrão, **nada é marcado**; é intencional (não dá para saber o que você entendeu sozinho).
   - Configurações mostra quantas palavras foram marcadas assim e permite esquecê-las; as consultadas por você não são tocadas.
6. **Configurações → Traduções guardadas no aparelho**: quantidade, tamanho aproximado, quantas são de capítulos fixados, e botões para
   apagar as automáticas ou todas.

## Limites conhecidos

- Com salvamento automático desligado, o que você consultou em sessões anteriores não é lembrado (só há linha no vocabulário se foi
  salvo); ali uma palavra já consultada e não salva pode ser marcada como conhecida numa leitura posterior.
- Nomes próprios no início de frase não são distinguidos de palavras comuns e podem ser marcados.
- Não há exportação/importação do vocabulário no app (o banco entra no backup do Android); as linhas de leitura estão no mesmo banco.
- Pré-tradução em segundo plano com o app fechado (WorkManager, carregando) não foi feita: o modelo é descarregado entre itens quando
  o Android pede memória, o que a tornaria lenta; fica como opção.

## Verificação

Suíte completa com log novo, resultado e SHA-256 do APK no fim deste documento.

**Suíte completa** (22 módulos, log novo): todos passaram, incluindo a migração v4→v5, o cache de tradução, o plano de pré-tradução
(mesma chave de cache no plano, no toque do Leitor e no toque do Estudo, em 5 idiomas), o rastreador de leitura e o teste de ponta a
ponta do Leitor (passar página, folhear, saltar, chapter-end, escuta, opção desligada).

**APK** `dist/Virgil-0.8.0.apk` (versionCode 13; assinado com a chave de debug, como as anteriores; a pasta `dist/` não é versionada):

```
eeacaf9f090d189365d61bceaf96fab546c9826ff6a554c78b1d8f0f462e7c2e  dist/Virgil-0.8.0.apk
```
