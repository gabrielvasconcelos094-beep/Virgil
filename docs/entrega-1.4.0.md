# Virgil 1.4.0: correções e cópia de segurança dos seus dados

Rodada de auditoria: procurei falhas reais no código, nos textos e no layout e corrigi cada uma com uma prova (teste ou captura). A identidade visual (paleta, Literata, capas orgânicas) e o cartão do dicionário não mudaram, e nenhuma função foi retirada. Nada foi testado num celular: tudo foi conferido com testes e capturas geradas no computador.

## Falhas encontradas e corrigidas

1. **O leitor podia fechar sozinho ao abrir um livro.** Se a posição salva apontava para um capítulo que não existe mais (por exemplo, livro reimportado com outra divisão de capítulos), `ReaderViewModel.loadChapter` acessava a lista fora do limite. Agora abre o último capítulo que existe; um livro sem capítulos com texto mostra uma mensagem em vez de travar.
   *Prova:* o teste `ReaderTest.posicaoAlemDoUltimoCapituloAbreOUltimo` falha sem a correção (a tela quebra) e passa com ela.
2. **Os seus dados não tinham cópia sob seu controle.** Modelos, vozes e áudios podiam ser exportados, mas livros, vocabulário, revisões, progresso, marcações, traduções guardadas e preferências, não. A única proteção era o backup automático do Android, que você não controla. Ver "Novo" abaixo.
3. **O backup automático do Android podia ser pulado por inteiro.** Os dicionários importados não estavam excluídos. O Android tem um limite de cerca de 25 MB por app, e um dicionário grande passa disso sozinho. Quando passa, o Android pula o backup inteiro, vocabulário junto. Agora `dictionaries/` (e a nova área `restore/`) ficam fora do backup na nuvem.
4. **Uma nota na tela Dicionários apontava para um ajuste que não existe mais** ("Ajustes › Tradução ao tocar numa palavra"). O texto agora descreve o que o cartão de fato faz.
5. **Números em formato americano.** A tela Dicionários mostrava "0.0 MB", e Configurações formatava tamanhos com `Locale.US`. Tamanhos, decimais e milhares agora seguem o pt-BR em todas as telas: "4,3 MB", "31.622 verbetes", "1,25×", "Entrelinha 1,6". Ficou tudo num só lugar, `PtFormat`, coberto por teste.
6. **Uma frase confusa em Configurações.** "0 guardadas, cerca de 0 B; 0 de capítulos traduzidos de propósito" virou "Nenhuma guardada ainda.", ou "Guardadas: N, cerca de X MB. Dessas, P são de capítulos que você mandou traduzir, e o app não as apaga sozinho."
7. **Widget: as duas fileiras de opções não tinham título.** Agora se chamam "Trocar a palavra" e "Cores do widget".

## Novo: Configurações › Seus dados › Cópia de segurança

**Exportar meus dados** grava um `.zip` onde você escolher (Drive, pasta Downloads, cartão). O arquivo leva:
- o banco inteiro: vocabulário, revisões, progresso, marcações e traduções guardadas;
- os arquivos dos livros;
- as preferências;
- os dicionários, se você ligar a opção (a tela mostra quanto eles somam).

A tela mostra o tamanho aproximado e uma barra de progresso. A cópia do banco é feita com as gravações travadas, para o banco e o diário saírem coerentes.

**Restaurar de um arquivo** funciona em três passos:
1. O arquivo é conferido antes de qualquer coisa mudar. A conferência recusa um .zip que não é do Virgil, um arquivo corrompido, uma cópia sem banco, uma cópia de versão mais nova e caminhos perigosos dentro do .zip.
2. Você confirma vendo a data da cópia e a versão do Virgil que a gerou. Sem a confirmação nada acontece: se você sair do app com a pergunta aberta, a cópia conferida é descartada na próxima abertura e seus dados ficam como estão.
3. O app reinicia e a troca acontece antes de o banco abrir.

Os dados que você tinha **não são apagados**: ficam guardados no aparelho, e "Voltar a esses dados" desfaz a restauração. A cópia anterior só some quando você toca em "Apagar".

Fica de fora: modelos, vozes e áudios de capítulo (eles já têm exportação própria em Modelos e armazenamento).

## Testes
- `UserDataBackupTest` (8 testes) cobre:
  - a ida e volta, a desistência e o desfazer;
  - as recusas de arquivos inválidos, inclusive uma exportação que falhou no meio (o .zip sem a marca de fim é recusado);
  - uma cópia conferida mas não confirmada, que não é aplicada;
  - uma volta interrompida no meio, que não perde os dados anteriores.
- `UserDataBackupAppTest` usa o banco Room real, o arquivo de preferências e os arquivos de livros, pela mesma função de exportação do app. O teste:
  1. exporta;
  2. muda tudo depois da cópia;
  3. restaura e confere que voltou exatamente ao que foi exportado;
  4. desfaz e confere que voltou ao estado de antes da restauração.
- `PtFormatTest` cobre a formatação pt-BR.
- Suíte completa (22 tarefas de teste, rodada limpa): **359 testes, 0 falhas** (14 ignorados: dependem dos seus arquivos reais ou dos modelos baixados).
- Novas capturas: `copia-seguranca-claro`, `copia-seguranca-escuro` e `copia-seguranca-360dp-claro`, com dados sintéticos.

## Limites honestos
- O reinício depois da restauração, a gravação pelo seletor de arquivos do Android e a restauração num segundo aparelho não foram testados num celular. Os testes rodam no computador (Robolectric).
- Se a restauração falhar no meio (falta de espaço, por exemplo), as trocas já feitas são desfeitas e você continua com os dados que tinha. Ao abrir a tela Cópia de segurança, aparece uma vez o aviso "A restauração não pôde ser concluída… Seus dados continuam como estavam" (ou "Restauração concluída", quando deu certo).
- Se o app morrer no meio da troca, a sobra é guardada em `restore/`, nunca apagada.
- Os caminhos dos livros no banco são relativos à pasta `books/`, então a cópia funciona em outro aparelho. Isso foi conferido no código, não num segundo aparelho.
- Deixei como estavam: os filtros do Vocabulário em 360 dp (já reduzidos na 1.3.0) e o cartão do dicionário, que não foi alterado; por isso não há captura nova dele.

## APK
`dist/Virgil-1.4.0.apk` (não versionado), versionCode 22, SHA-256 `7e336e2b014dbccfca6dc7b112fe962c547e0f42c5cba40965751f562b6237f1`.
