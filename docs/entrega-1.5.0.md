# Virgil 1.5.0: destaques, notas e um leitor que funciona no Android de verdade

Nesta rodada o app rodou, pela primeira vez, num Android (emulador com Android 11), e não só em testes no computador. Isso mostrou falhas que nenhum teste anterior acusava. Elas vêm primeiro, porque mudam o que o app já deveria estar fazendo no seu celular.

## Falhas que só apareciam no aparelho

O Java do computador aceita métodos e expressões regulares que o Android recusa. Os testes passavam; o celular, não.

1. **A dificuldade dos livros (CEFR) falhava em qualquer Android.** As expressões da análise usavam uma opção, `(?U)`, que o motor do Android recusa. Todo livro terminava como "não foi possível analisar". Corrigido; ao abrir a 1.5 os livros são analisados de novo sozinhos.
2. **Importar um dicionário em EPUB falhava em qualquer Android** (outra expressão recusada). Dicionários do Kindle (MOBI) não eram afetados.
3. **Importar livros EPUB falhava no Android 9, 10, 11 e 12.** O app usava um método que só existe do Android 13 em diante.
4. **O app carregava um cliente de telemetria da Microsoft.** A biblioteca das vozes neurais (ONNX Runtime 1.29), presente desde a 0.6, liga sozinha, a cada abertura do app, um componente que lê o identificador do aparelho, o idioma e o tipo de rede e prepara o envio de dados de uso dela. Isso contrariava a promessa do Virgil. O componente saiu do pacote, e o envio está desligado também na biblioteca. Um teste falha se ele voltar. *Não capturei o tráfego das versões anteriores: sei o que o código faz, não o que chegou a ser enviado. Nada no código lê seus livros ou suas palavras para esse envio.*
5. **O app não declarava que usa o mecanismo de voz**, exigência do Android 11 em diante para enxergar a voz instalada em alguns aparelhos.

Para isso não se repetir, `tools/` ganhou três conferências: chamadas que não existem na versão mínima do Android, expressões regulares que o motor do Android recusa e os testes unitários rodando dentro do Android.

## Outras falhas corrigidas

- **As ilustrações dos livros nunca apareciam**, em nenhuma versão: o caminho da imagem ignorava a pasta do livro.
- **O texto lido por sessão era inflado.** Abrir um livro na metade somava a metade inteira como lida.
- **Em telas de até 393 dp** (comuns) o botão "Ouvir" do cartão saía com uma letra por linha, e "Copiar" ficava fora da tela. Conferido agora em 360 dp com letra 30% maior.
- Remover um dicionário deixava para trás um arquivo auxiliar.
- Um modelo de tradução presente no aparelho, mas ausente do banco restaurado de uma cópia, volta a valer depois de conferido, sem novo download.

## Novo no leitor

- **Destaques e notas:** no cartão, escolha Frase ou Parágrafo (ou arraste sobre uma expressão) e toque em Destacar. Três cores e uma nota.
- **Notas de rodapé** abrem sobre a página, sem perder o lugar.
- **Buscar** no livro inteiro, sem diferenciar maiúsculas nem acentos.
- **Voltar:** depois de um salto (sumário, busca, link, destaque), um botão leva de volta ao ponto de leitura.
- **Palavras do capítulo:** as menos comuns do capítulo, com a tradução do seu dicionário.
- **Tempo que falta no capítulo**, pelo seu ritmo medido. Só aparece depois de pelo menos 5 minutos e 5.000 caracteres lidos na 1.5.
- **Imagens** abrem ampliadas ao toque.

## Novo na biblioteca, no vocabulário e na revisão

- **Caderno:** destaques e notas de todos os livros. Tocar abre a passagem; ver uma passagem não muda o ponto em que você estava lendo. Salva tudo em um arquivo Markdown.
- **Abrir com / Compartilhar:** um EPUB recebido de outro app é importado e aberto. O **+** aceita vários arquivos de uma vez, e a ordem da estante fica guardada.
- **Revisão:** completar a frase (lacuna), ouvir a palavra, desfazer a última resposta e escolher quantas palavras novas entram por dia.
- **Vocabulário:** ouvir, ver a palavra no livro, salvar em planilha (CSV) ou em cartões para o Anki.

O cartão da palavra e as marcações do dicionário continuam como estavam. Destaques, notas e as novas preferências entram na cópia de segurança.

@@TESTES@@
