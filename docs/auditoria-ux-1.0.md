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
- O modelo MMS do ONNX (revisão fixada, SHA-256 conferido) contém dois nós `RandomNormalLike` **sem semente** (duração e ruído do VITS): cada frase é sorteada de novo e não há entrada para controlar isso. Medição offline (x86, ONNX Runtime, 8 frases francesas x 4 repetições e 2 frases longas x 3): F0 mediano por frase 89 a 124 Hz (mediana 101 Hz), um único grupo, sem sinal de duas vozes; dentro de frases longas, F0 por quarto de 103 a 117 Hz. Conclusão honesta: a alternância relatada **não foi reproduzida** no MMS francês com esse teste; as causas confirmadas no código (sistema ignorando a voz escolhida, desempate instável, chave de retomada sem a voz) bastam para produzir duas vozes e serão corrigidas; o sorteio interno do MMS não pode ser fixado sem trocar o modelo.

## 4. Lacunas

1. Tradução: sem ponto de entrada visível, sem visão do capítulo inteiro, sem gerenciamento por trecho.
2. Palavras: pronunciar e marcar misturados; marcação silenciosa; sem "ambos".
3. Voz: sem escolha única persistente que valha para áudio gerado e leitura; sem aviso sobre áudios antigos.
