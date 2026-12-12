# Virgil 0.3.0 — dicionários do Kindle

## O que há de novo
- **Configurações → Dicionários → Importar dicionário…**: escolha um arquivo MOBI/AZW de dicionário (sem DRM),
  igual ao que você instala no Kindle. Importação com progresso; lista com idioma, número de verbetes, tamanho,
  liga/desliga e remoção.
- **Consulta instantânea e offline:** ao tocar numa palavra, o verbete aparece no cartão antes de qualquer
  tradução; formas flexionadas (*went*, *mice*, *abandoned*) levam ao verbete certo. Referências cruzadas do
  dicionário ("pret. de *to lose*") são tocáveis.
- **Dicionário antes da IA** (ligado por padrão; desligue em Configurações → Dicionários): palavra com verbete
  exato (ou flexão registrada no dicionário) → resposta só do dicionário, sem carregar o modelo; se a forma base
  foi apenas deduzida, o verbete aparece rotulado "forma base provável" e o modelo roda normalmente; "Traduzir no contexto (IA)" roda o modelo quando você quiser. Frases e parágrafos continuam usando o modelo.
- Funciona no leitor e nos modos Frase/Parágrafo.

## Verificado (testes automatizados)
Dicionário real (*Dicionário Moderno de Inglês-Português*, Porto Editora, 2012; não faz parte do repositório,
teste ativado por `VIRGIL_TEST_MOBI`):
- 31.622 verbetes lidos; 36.155 formas flexionadas; abandon → abandoned/abandoning/abandons, go → went,
  mouse → mice, child → children; homógrafos (`a` ×2) preservados.
- Importação ponta a ponta e consultas conferidas (abacus → ábaco, lost → perdido).
Sem o arquivo real, um dicionário Kindle mínimo montado nos testes cobre: leitura, recusa de arquivo inválido
e de DRM, importação sem restos em caso de falha, caixa/homógrafos, ativar/desativar/remover, referências
cruzadas, regras de flexão, conversão do HTML, o fluxo completo na tela do leitor (o modelo é chamado para uma
forma só deduzida e **não** é chamado para verbete exato; "Traduzir no contexto" substitui a tradução na mesma ficha,
sem duplicar) e o modo Frase com dicionário (a tradução da unidade retoma depois da consulta). Capturas em
`app/build/outputs/roborazzi/leitor-dicionario*.png`.

## Medido (somente no computador de desenvolvimento, JVM)
- Importação do dicionário de 3 MB: ~0,6–0,9 s; banco resultante ~15,9 MB.
- Consulta: ~0,2 ms por palavra (média de 3.000).
**Não foi medido em aparelho Android.** Em um celular os números serão maiores; a diferença esperada em relação
ao modelo de tradução (segundos) é de ordens de grandeza, mas isso não foi medido aqui.

## Limites
Veja o [ADR-0008](adr/0008-dicionarios-kindle.md) (apenas MOBI/AZW sem DRM; sem imagens; importação não
sobrevive se o Android encerrar o app; dedução aproximada só para inglês). Nada foi executado em aparelho físico.

## APK
`dist/Virgil-0.3.0.apk` (versionCode 3, versionName 0.3.0, assinado com a chave de depuração) — SHA-256 `fa26dec44a17b50977721b609434d1de2daacca8ca91119fa9aa0e562f0de3e4`.
