# ADR-0008 — Dicionários do Kindle importáveis

**Estado:** aceito (versão 0.3.0)

## Contexto
O usuário já tem dicionários no Kindle e quer o mesmo no Virgil: consulta mais rápida que o modelo de
tradução e um dicionário dentro do app. Amostra analisada: *Dicionário Moderno de Inglês-Português*
(Porto Editora, 2012; MOBI de 3 MB, 31.622 verbetes, 36.155 formas flexionadas).

## Formato (o que a amostra mostrou, não o que se supõe)
- Contêiner PalmDB/MOBI, versão 7, texto UTF-8 comprimido com **HUFF/CDIC** (a mesma família usada por
  KF8; PalmDOC também é aceito).
- O HTML decodificado **não contém** marcas `idx:`: o kindlegen as move para o índice. Os verbetes são
  `<div>` seguidos, sem separador explícito — a fronteira vem do índice ortográfico (INDX): cada entrada tem
  rótulo, posição inicial (tag 1), comprimento (tag 2) e grupo de flexão (tag 42).
- Os rótulos usam a codificação "65002": cada byte indexa a tabela ORDT2 do cabeçalho do índice.
- O índice de flexões guarda regras (pequenos programas: apagar/inserir letras no fim ou no início do lema).
  Aplicadas ao lema, geram as formas (abandon → abandoned, abandoning, abandons; go → went; level → levelled).
- Há entradas sem tag 1: são nós intermediários do índice e são ignoradas.

## Decisões
1. **Leitor próprio em Kotlin** (`engine:dictionary`). O comportamento documentado do KindleUnpack (GPL) foi a
   referência do formato (TAGX, ORDT, regras de flexão); o código Kotlin foi escrito do zero, sem copiar trechos,
   e conferido contra o dicionário real (ver relatório 0.3).
2. **Um arquivo SQLite por dicionário** (`files/dictionaries/<id>.db`): remover = apagar o arquivo, sem migrar o
   banco principal. Tabelas `entries` (chave normalizada, HTML), `forms` (forma → verbete) e `meta`.
3. **Descompressão em arquivo temporário**, nunca o texto inteiro em memória (dicionários grandes passam de 100 MB).
4. **Recusas honestas:** arquivo que não é MOBI, MOBI com DRM (campo de criptografia ≠ 0), compressão não
   suportada, livro sem índice ortográfico ("não é um dicionário").
5. **Idioma:** o código de idioma do cabeçalho MOBI decide em que livros o dicionário é consultado
   (inglês→português só é consultado em livros em inglês).
6. **Consulta:** chave exata (mesma caixa primeiro, homógrafos preservados) → forma flexionada registrada pelo
   próprio dicionário → *(só inglês)* dedução aproximada da forma base por sufixos, **sempre rotulada**
   "forma base provável". Sem verbete, nada é mostrado — nunca se inventa definição.
7. **UX:** o verbete aparece imediatamente no cartão. Por padrão ("Dicionário antes da IA") uma palavra com
   verbete **exato ou flexão registrada** não chama o modelo (uma dedução aproximada nunca dispensa o modelo —
   é justamente a palavra que o dicionário não tem); o botão "Traduzir no contexto (IA)" roda o modelo sob demanda. Desligável.
8. **Vocabulário:** sem tradução da IA, a ficha guarda as traduções que o dicionário marca (`lang="pt"`) ou, se
   não houver marcação, o texto do verbete truncado. Quando a IA responde depois, ela **substitui** essa tradução
   na mesma ficha (sem duplicar nem contar nova consulta).

## Limites conhecidos
- Só MOBI/AZW sem DRM (não há leitor de StarDict/DSL/EPUB-dicionário).
- O texto do verbete é mostrado como o dicionário o escreveu (inclui a pronúncia do próprio dicionário, que
  pode usar símbolos diferentes do IPA do Wiktionary mostrado pelo Virgil).
- Imagens dentro dos verbetes são descartadas. A importação roda no escopo do app (não é um serviço em
  primeiro plano): se o Android encerrar o processo no meio, a importação é descartada e deve ser repetida.
- Dedução aproximada de forma base existe só para inglês.
- Direitos autorais: dicionários comerciais são do usuário; o Virgil não os distribui nem os envia a lugar algum.
