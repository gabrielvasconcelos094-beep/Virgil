# Auditoria 1.0: UX do leitor, vozes neurais e toque em palavra

Etapa 1 (código e interface atuais). Nada aqui é medição em aparelho: não há emulador. A única medição feita é a análise offline da voz MMS francesa em x86 (seção 3).

## 1. Onde está cada função hoje (passos a partir do texto aberto)

| Operação | Caminho atual | Toques |
|---|---|---|
| Traduzir o capítulo | tocar no fundo (mostra controles) → ícone "Tipografia e tema" (Aa) → aba "Leitura" → rolar até "Tradução do capítulo" → botão | 4 |
| Ver o progresso da tradução | mesmo caminho; só existe dentro dessa folha | 3 |
| Parar/continuar a tradução | idem | 3 |
| Apagar traduções guardadas | Configurações → "Traduções guardadas no aparelho" (tudo ou só as automáticas; nunca por livro, capítulo ou trecho) | 3 |
| Ouvir uma palavra | tocar: abre o cartão grande e toca sozinho se "Tocar ao tocar" estiver ligado | 1 |
| Marcar dificuldade | tocar (salva sozinho como "não sei o significado" se o salvamento automático estiver ligado) → cartão → alterar o chip | 1 a 2 |
| Escolher a voz | Configurações → Pronúncia → "Vozes por idioma" (só vozes do sistema, rotuladas "Voz 1…6") | 3 |
| Voz neural | Configurações → Modelos (baixar) → Leitor → Áudio → card "Voz neural" → Gerar | 5+ |

Barra superior: voltar, marcador, modo de leitura, informações, sumário (5 ícones). Barra inferior: capítulo anterior, "Capítulo N de M", áudio, Aa, próximo. O ícone Aa abre uma folha com três abas (Tema, Fonte, Leitura): a tradução do capítulo está escondida na terceira, sob um ícone que diz "tipografia".

## 2. Toque em palavra (código)

- O texto não usa a seleção do Android: cada parágrafo tem `detectTapGestures(onTap)` e `detectDragGesturesAfterLongPress` próprios (`ChapterContent.kt`). Logo não há conflito com a seleção nativa; o arrastar após toque longo cria "expressão".
- Toque simples → `ReaderViewModel.tapText` → `select()`: abre o cartão de consulta, traduz em contexto (IA), busca IPA e dicionário, toca a pronúncia (se `autoPlay`) e, com `autoSaveLookups`, grava a palavra como "não sei o significado" sem confirmação.
- Marcas existentes (`MarkKind`): Meaning, Pronunciation. Não existe "ambos".
- Para toque duplo com `onDoubleTap`, o Compose espera o tempo de duplo toque (padrão do sistema, ~300 ms) antes de entregar o toque simples; isso atrasaria a pronúncia.

## 3. Vozes

- Catálogo (`VoiceCatalog`): **uma única** voz neural MMS-TTS por idioma (en, fr, de, es, pt; italiano não existe). O código não troca de voz nem de modelo: um sintetizador, um modelo, uma sessão por capítulo.
- O áudio de capítulo com voz do sistema (`SystemSentenceSynthesizer`) é criado com `voiceId = null`: ignora a voz escolhida em Pronúncia e a velocidade. A escolha automática (`pickVoice`) desempata vozes iguais pela ordem de um `Set`, sem critério estável.
- A chave de retomada da geração (`ChapterAudioWorker`) usa `voiceId = "system"`, sem o nome real da voz: se o processo morrer e a voz resolvida mudar, o capítulo é retomado com outra voz no meio do arquivo.
- O modelo MMS do ONNX (revisão fixada, SHA-256 conferido) contém dois nós `RandomNormalLike` sem semente (duração e ruído do VITS). A voz **não** vem desse sorteio. Medição offline (x86, ONNX Runtime; modelo de verificação de locutor WavLM x-vector, `Xenova/wavlm-base-plus-sv`; 32 frases francesas variadas; a mesma frase repetida tem similaridade de cosseno média 0,986; uma voz diferente, o modelo MMS inglês, 0,685):
  - frases sintetizadas **uma a uma** (como o gerador faz hoje): similaridade média entre frases 0,908, mínimo 0,562; duas frases ficam em 0,79 e 0,83 do centro das demais (média 0,968, mínimo 0,892), distância comparável à de outra voz;
  - com o ruído do VITS multiplicado por 0,5 ou por 0 (cópia do grafo em memória): o mesmo agrupamento, ou seja, não é aleatoriedade;
  - as mesmas frases sintetizadas **dentro do contexto** (±2 frases vizinhas): voltam a 0,97, 0,965, 0,967, 0,93 e 0,925 do centro.
  Conclusão: a alternância relatada **foi reproduzida** no francês e vem da síntese isolada de cada frase (o texto curto, sem contexto, desloca a "voz"); sintetizar com contexto a estabiliza. Limites: duas amostras de locutor de um único modelo, 32 frases, recorte do trecho por proporção de caracteres; não há medição em aparelho nem teste de qualidade (WER) com trechos maiores.
- Outras causas confirmadas no código, independentes do MMS: a voz do sistema usada no áudio gerado ignora a escolhida pelo usuário; desempate instável da voz automática; chave de retomada sem o nome da voz; nada impede a leitura ao vivo e o áudio gerado de tocarem juntos.

## 4. Lacunas

1. Tradução: sem ponto de entrada visível, sem visão do capítulo inteiro, sem gerenciamento por trecho.
2. Palavras: pronunciar e marcar misturados; marcação silenciosa; sem "ambos".
3. Voz: sem escolha única persistente que valha para áudio gerado e leitura; sem aviso sobre áudios antigos.
