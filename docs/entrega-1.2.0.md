# Virgil 1.2.0: o verbete do dicionário mostra a tradução, não a definição

Problema relatado: ao tocar numa palavra, o verbete abre no cartão, mas boa parte do texto é gramática, exemplos e expressões, e não a tradução.

Os dicionários usados para medir foram os cinco que você enviou (alemão, inglês, francês, espanhol e o monolíngue de português). Nenhum trecho deles está no repositório: os testes de verbete usam HTML sintético, e a medição nos arquivos reais só roda quando você aponta `VIRGIL_TEST_DICTS`.

## O que mudou no cartão

1. **Linha de resumo por classe gramatical**, antes do verbete: `s.m.  tabuado · tablado · sobrado`. Até 5 traduções por classe, sem repetir.
2. **Destaque da tradução que corresponde à da IA.** O Virgil compara a tradução no contexto que o modelo deu (por exemplo "respondeu") com as traduções do verbete ("responder") pelo radical da palavra, e marca no resumo e no verbete a que bate. Se não houver correspondência segura, não destaca nada: é uma heurística e prefere errar por omissão.
3. **Exemplos e expressões ficam atrás de um toque** ("Exemplos e expressões" / "Ocultar exemplos e expressões"). O verbete completo continua inteiro, a um toque. Nada foi removido.
4. **Traduções em cor de destaque; exemplos e rótulos (área, registro, região) mais discretos.**
5. A regra anterior continua: a tradução guardada, a do balão e a do vocabulário vêm só da IA. O verbete nunca as substitui.

## Como funciona (e por que não precisa importar de novo)

A análise roda na hora da consulta, sobre o texto do verbete já guardado. Os dicionários que você já importou passam a ter o recurso sem reimportar. Ela segue a forma comum dos dicionários da Porto Editora (classe depois de "■", sentidos numerados, exemplos e expressões depois de "♦") em dois perfis:

- **Com marca de idioma** (inglês, francês, espanhol): a tradução é o trecho marcado como português; o exemplo começa num itálico terminado em ":".
- **Sem marca** (alemão): a tradução é o texto simples entre vírgulas e ponto e vírgula, sem gênero, rótulos e grupos entre parênteses ou colchetes; o exemplo é o trecho em negrito e itálico com a sua tradução.
- **Dicionário monolíngue** (idioma de entrada igual ao de saída, como o Grande Dicionário da Língua Portuguesa): não é analisado e aparece como sempre. Não há tradução para destacar.

## Correção: o dicionário de espanhol em EPUB não importava
O EPUB Porto de Espanhol-Português é uma conversão do Calibre, sem a marcação `idx:entry` do Kindle, e a importação terminava com a mensagem de que o arquivo "não tem a marcação de dicionário do Kindle". Agora o Virgil reconhece esse formato (verbete = bloco que começa com a palavra-chave em negrito; negrito, itálico e versalete lidos da folha de estilos) e importa. Verificado nos 28.814 verbetes do arquivo.

## Medição nos seus arquivos (teste só com contagens)

| Dicionário | Verbetes | Com tradução reconhecida | Com exemplos ocultáveis |
|---|---|---|---|
| Alemão-Português | 92.233 | 90.889 (98%) | 11.803 |
| Inglês-Português | 31.622 | 31.157 (98%) | 8.608 |
| Francês-Português | 29.458 | 29.419 (99%) | 9.099 |
| Espanhol-Português (EPUB) | 28.814 | 28.708 (99%) | 4.353 |

"Reconhecida" quer dizer que a análise achou pelo menos uma tradução no verbete. Os poucos verbetes sem tradução reconhecida aparecem como vinham. **Isto mede a cobertura, não a exatidão de cada trecho**: a exatidão foi conferida por amostras lidas à mão, e os casos mais difíceis (alemão, onde a tradução não tem marca) ainda podem trazer um trecho de gênero ou de complemento junto da tradução.

## Limites
- O destaque depende de a IA e o dicionário usarem a mesma palavra. Quando a IA parafraseia, nada é destacado.
- Não há aparelho aqui: os testes de tela são no computador (Robolectric). A altura do cartão foi conferida nas imagens geradas; o cartão já rola quando passa de 300 dp.
- Sem modelo de IA instalado não há tradução em contexto, então não há o que destacar (o resumo e a ocultação dos exemplos funcionam do mesmo jeito).

## Opções que não foram feitas (decisão sua)
- Usar a primeira tradução limpa do dicionário como tradução salva quando não houver modelo de IA. Muda a regra "a tradução salva vem só da IA".
- Mandar as traduções do dicionário ao modelo como dica. Mudaria o texto enviado ao modelo e invalidaria as traduções de capítulo já feitas.

## Verificação (no computador)
Testes novos: análise de verbetes (17), EPUB convertido e dicionário de definições (2), cartão com resumo, destaque e exemplos sob demanda (1, com imagens em `app/build/outputs/roborazzi`, feitas com verbete sintético), cobertura nos arquivos reais (opcional, com variável de ambiente).

Suíte completa (22 módulos): **352 testes, 0 falhas** (18 ignorados: são os que dependem dos seus arquivos reais). APK: `dist/Virgil-1.2.0.apk` (não versionado), versionCode 19, SHA-256 `2cd81fb4ecfe15be759fe09587cae835abfbc645b10ec473bab4a0ea930b6513`. Nada foi medido num celular.
