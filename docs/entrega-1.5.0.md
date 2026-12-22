# Virgil 1.5.0: destaques, notas e um leitor que funciona no Android de verdade

Nesta rodada o app rodou, pela primeira vez, num Android (emulador com Android 11), e não só em testes no computador. Isso mostrou falhas que nenhum teste anterior acusava. Elas vêm primeiro, porque mudam o que o app já deveria estar fazendo no seu celular.

## Falhas que só apareciam no aparelho

O Java do computador aceita métodos e expressões regulares que o Android recusa. Os testes passavam; o celular, não.

1. **A dificuldade dos livros (CEFR) falhava em qualquer Android.** As expressões da análise usavam uma opção, `(?U)`, que o motor do Android recusa. Todo livro terminava como "não foi possível analisar". Corrigido; ao abrir a 1.5 os livros são analisados de novo sozinhos.
2. **Importar um dicionário em EPUB falhava em qualquer Android** (outra expressão recusada). Dicionários do Kindle (MOBI) não eram afetados.
3. **Importar livros EPUB falhava no Android 9, 10, 11 e 12.** O app usava um método que só existe do Android 13 em diante.
4. **O app carregava um cliente de telemetria da Microsoft.** A biblioteca das vozes neurais (ONNX Runtime 1.29), presente desde a 0.6, liga sozinha, a cada abertura do app, um componente que lê o identificador do aparelho, o idioma e o tipo de rede e prepara o envio de dados de uso dela. Isso contrariava a promessa do Virgil. O componente saiu do pacote, e o envio está desligado também na biblioteca. Um teste falha se ele voltar. *Não capturei o tráfego das versões anteriores: sei o que o código faz, não o que chegou a ser enviado. Nada no código lê seus livros ou suas palavras para esse envio.*
5. **O app não declarava que procura o mecanismo de voz**, como o Android pede a partir da versão 11. Não sei se isso chegou a afetar o seu aparelho.
6. **Depois de restaurar uma cópia, o app fechava e não reabria.** O texto diz "Restaurar e reiniciar", mas o reinício se perdia. Os dados estavam certos ao abrir à mão. Corrigido e repetido cinco vezes no emulador, sem falhar.
7. **Editar uma palavra do vocabulário era quase impossível:** o teclado cobria o campo, e "Salvar" ficava fora de alcance. A ficha agora abre inteira, acima do teclado. Cancelar também descarta de fato o que foi escrito.

Para isso não se repetir, `tools/` ganhou três conferências: chamadas que não existem na versão mínima do Android, expressões regulares que o motor do Android recusa e os testes unitários rodando dentro do Android.

## Outras falhas corrigidas

- **As ilustrações dos livros nunca apareciam**, em nenhuma versão: o caminho da imagem ignorava a pasta do livro.
- **O texto lido por sessão era inflado.** Abrir um livro na metade somava a metade inteira como lida.
- **Em telas de até 393 dp** (comuns) o botão "Ouvir" do cartão saía com uma letra por linha, e "Copiar" ficava fora da tela. Conferido agora em 360 dp com letra 30% maior.
- Palavras sem tradução ficavam fora da revisão sem explicação; a tela Revisar agora diz quantas são e o que fazer.
- Um arquivo mandado por outro app com o Virgil em outra aba falhava em silêncio; agora ele leva à Biblioteca, onde aparecem o andamento e o motivo.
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

## O que foi conferido, e onde

- **No computador:** suíte completa, **400 testes, 0 falhas**, 18 ignorados porque dependem dos seus arquivos reais ou dos modelos baixados.
- **Conferências novas:** nenhuma chamada sem proteção que falte no Android 9; 113 expressões regulares, nenhuma recusada pelo motor do Android.
- **No Android 11 (emulador), os testes unitários dos módulos:** dados, banco, análise, livros, dicionários, tradução e áudio. Único que não passou: um livro de 4 milhões de caracteres, que estourou o tempo no processador emulado.
- **No Android 11 (emulador), a versão final minificada, tela a tela:** exportar uma cópia na 1.4.0, desinstalar, instalar a 1.5.0 e restaurar; desfazer a restauração; abrir um EPUB vindo de outro app e pelo seletor; arquivo inválido; destacar, anotar e abrir pelo Caderno; buscar; salvar e editar uma palavra; revisar com lacuna e desfazer; modo Página.

## O que não foi conferido

- **Nenhum celular de verdade.** O emulador não tem processador ARM de 64 bits, então a tradução local não rodou nele, e não tinha voz instalada, então nenhum som foi ouvido.
- O APK entregue é o ARM de 64 bits; o que rodou no emulador é a mesma versão compilada para x86. Depois dela só mudaram o texto "Voltar ao começo", a data e um título na ficha da palavra e o tamanho do título nas capas pequenas.
- Vários arquivos compartilhados de uma vez por outro app (só a leitura do pedido está coberta por teste).
- A cópia da 1.4.0 usada no teste tinha uma palavra e nenhum livro, dicionário ou modelo.

## Instalação: leia antes

As versões até a 1.4.0 foram assinadas com uma chave que se perdeu. O Android não instala a 1.5.0 por cima delas:

1. No Virgil atual: **Configurações › Cópia de segurança › Exportar meus dados**, com os dicionários ligados. Guarde o arquivo fora do app.
2. Em **Modelos e armazenamento**, exporte os modelos, as vozes e os áudios que quiser manter.
3. Desinstale o Virgil. **Isso apaga o que estiver nele.**
4. Instale a 1.5.0 e use **Restaurar de um arquivo**.

A cópia de segurança existe desde a 1.4.0. Em uma versão anterior, instale antes a 1.4.0. Da 1.5.0 em diante, as atualizações instalam por cima, desde que a mesma chave seja usada (ver o README).

## APK

`dist/Virgil-1.5.0.apk` (não versionado), versionCode 23, 31 MB. SHA-256 `4fd96366c5a4d15e0c09e14ee2531e20a94481cc730c61605b83a9d844079469`. Certificado `CN=Virgil`, SHA-256 `718a6e98293cdaa4af6d2c7678521cc628b886e433f969913a13f9027ef18546`.
