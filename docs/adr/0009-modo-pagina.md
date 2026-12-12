# ADR-0009: modo Página por medição de texto

Status: aceito (0.5)

## Contexto
O leitor rola um `LazyColumn`. O modo Página precisa dividir o capítulo em telas que se passam para o lado, mantendo a seleção de palavras, as marcas, o balão de tradução e a posição salva.

## Decisão
- **Mesmo leitor, outro desenho.** Rolagem e Página usam o mesmo `ReaderViewModel` e a mesma tela; trocar de modo só grava a preferência e a posição (offset no capítulo) é mantida. Frase e Parágrafo continuam sendo outra tela.
- **Paginação por medição** (`Paginator`): cada fragmento é medido com `TextMeasurer`, com o mesmo estilo, largura (recuos de citação e lista em pixels arredondados um a um, menos 1 px de folga) e espaços que a tela desenha. O corte cai no fim de uma linha medida; o trecho é medido de novo, já recortado (a quebra de parágrafo otimizada muda ao cortar), e volta uma linha se ainda passar. Cortes no meio de palavra (hifenização) recuam para o começo da palavra. Título não fica sozinho no pé da página. Imagens ocupam um espaço fixo que sempre cabe numa página.
- **Um parágrafo = vários fragmentos `(bloco, de, até)`.** O texto é anotado inteiro (marcas, seleção, nota) e só depois recortado, então uma palavra nunca é partida e os toques voltam ao offset do bloco.
- **Posição por offset.** A página mostrada é lembrada pelo offset do seu início; mudar fonte, margens ou largura refaz as páginas (fora da thread principal) e volta à página que contém o mesmo trecho.
- **Fronteira entre capítulos:** páginas-ponte antes e depois; ao assentar numa delas o capítulo muda. Voltar a partir da primeira página abre o capítulo anterior na última página.
- **Cartão de consulta:** a página sobe o necessário para a palavra tocada ficar acima dele.

## Limites conhecidos
- Estilo "Substituir" muda o comprimento do texto da palavra tocada; se isso criar uma linha a mais, a última linha da página pode ficar cortada até a seleção ser limpa (previsto pela análise, não coberto por teste).
- A última linha de cada página, em texto justificado, não é justificada (o Compose não justifica a última linha de um trecho).
- Nenhuma medição em aparelho real: o tempo de paginação citado nos relatórios é de JVM no host.
