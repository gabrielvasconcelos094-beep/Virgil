# Virgil 0.6.0: tradução da palavra em contexto, áudio de capítulo e modelos gerenciáveis

APK: `dist/Virgil-0.6.0.apk` (não versionado; SHA-256 `a737cc28e4e5c57ef311eaf231d9d662275164ccda0df9e2316f01634c57132f`; assinado com a chave de depuração, como as versões anteriores; 30,6 MB, dos quais 32 MB descomprimidos são o ONNX Runtime arm64).

## O que mudou
1. **Tradução da palavra tocada, com fonte escolhida:** Configurações e folha "Aa" › Leitura: **IA (padrão)**, **dicionário** ou **desligada**. Com a IA, a palavra é traduzida **no contexto da frase**, na forma flexionada ("Je suis allé" → "fui", não "ir"). Sem modelo instalado, o verbete do dicionário é usado como reserva. Expressões, frases e parágrafos continuam indo para a IA.
2. **Áudio do capítulo inteiro**, gerado e guardado no aparelho (WAV 16 bits mono, com linha do tempo). Duas vozes: **voz do sistema** (padrão, sem download) e **voz neural opcional** (MMS-TTS; en, fr, de, es, pt; **não há italiano**). Tocar não precisa de internet; apagar não mexe no texto.
3. **Leitura em voz alta ao vivo** (voz do sistema, do trecho na tela até o fim do capítulo) separada do áudio gerado, no painel "Áudio" do leitor. A tela rola acompanhando o parágrafo falado (modo Rolagem).
4. **Modelos e armazenamento:** vários modelos de tradução instalados (um em uso), vozes, tamanhos, versões, "funciona sem internet"; exportar/importar com manifesto e SHA-256; backup de tudo e restauração (inclui o modelo ativo).
5. **Biblioteca de áudios gerados:** tocar (com posição, ±15 s, velocidade), apagar, exportar e importar.
6. Folha "Aa" do leitor em três abas (Tema, Fonte, Leitura).

Decisões e avaliação dos motores: [ADR-0010](adr/0010-audio-ia.md).

## Licença das vozes neurais (dito sem rodeios)
Os pesos MMS-TTS são **CC-BY-NC 4.0: uso não comercial**. Por isso a voz neural é **opcional, baixada pelo usuário depois de aceitar o aviso, nunca padrão e nunca dentro do APK**. A voz do sistema continua sendo o motor principal. Piper e Kokoro dependem do espeak-ng (GPL-3) e não foram integrados.

## Verificado no host (JVM/Robolectric/ONNX Runtime desktop; não há aparelho nem emulador)
- Suíte completa: todos os módulos passam (`core:model`, `core:text`, `core:modelpack` 16 testes, `engine:tts`, `core:database` com migração v3→v4, `core:datastore`, `core:data`, `core:designsystem`, `engine:books`, `engine:translation` com 6 testes do `ModelStore`, `engine:analysis`, `engine:srs`, `engine:speech`, `engine:audio`, `engine:dictionary`, `feature:*`) e `app`: 45 testes, 0 falhas (duas execuções completas seguidas). Em uma execução anterior um teste de página estourou o tempo de espera de 8 s de Compose sob carga e passou nas seguintes.
- **Geração de capítulo inteiro** pelo worker (voz sintética no lugar do motor): título + frases na ordem, WAV, linha do tempo, registro no banco, duração igual à do cabeçalho.
- **Apagar o áudio preserva o texto** (verificado no banco e **pela interface**: clique em "Apagar áudio" → confirmação → arquivo e linha somem, capítulos intactos). Apagar o livro apaga os áudios.
- **Exportar e importar áudio:** bytes idênticos na volta; byte corrompido, livro ausente e capítulo inexistente são recusados.
- **Modelos:** exportar → apagar → importar devolve os mesmos SHA-256; arquivo alterado, versão errada, manifesto de esquema mais novo, id desconhecido, falta de espaço e arquivo parcial são recusados sem deixar nada instalado; backup completo + configuração restaurados numa pasta vazia; vários modelos instalados, troca do ativo.
- **Download** com retomada por HTTP Range, SHA-256 e cancelamento (servidor local de teste).
- **MMS-TTS com o código do app (ONNX Runtime desktop), capítulos de 4 frases:** 15,7–20,3 s de áudio em ≈1,8–2,3 s (RTF ≈ 0,11–0,12, CPU x86 — **não é número de aparelho**); nenhuma letra descartada na tokenização nos cinco idiomas. WER por frase com Whisper small (**não é avaliação auditiva**): fr 25%, en 6%, de 7%, es 12%, pt 10%; total 12% (19/160 palavras). O francês é o mais fraco ("M. Dupont" distorcido).
- **Tradução da palavra em contexto**, benchmark com 12 casos escritos à mão (llama-server real): TranslateGemma 4B 9/12 com o prompt de forma flexionada (7/12 com o anterior); Hy-MT2 1.8B 3–4/12 (fraco em palavras isoladas em contexto, por exemplo "allé" → "para lá"). Amostra pequena. O TranslateGemma usa o novo prompt; o Hy-MT2 mantém o antigo. Os dois modelos traduzem; o Gemma é bem melhor para a palavra em contexto.
- **Voz baixada em segundo plano aparece como instalada** na interface sem reiniciar (o `VoiceStore` é uma instância única por pasta, compartilhada com os workers; teste com duas "instâncias" pedindo a mesma pasta).
- **Restaurar o modelo em uso** a partir do backup funciona logo após importar (`restoreActive`, sem depender do fluxo assíncrono do Room), e recusa modelo ausente ou com arquivo faltando.
- **Reinstalação com o banco restaurado e sem os arquivos** (o caso do backup automático do Android): os áudios órfãos somem da biblioteca (`reconcile`, idempotente), o texto dos livros fica intacto, e um modelo cujo arquivo falta não conta como instalado.
- **Voz do sistema a 24 kHz** (a taxa típica do `TextToSpeech`, diferente dos 16 kHz do MMS): cabeçalho, pausas, duração e linha do tempo seguem a taxa real; mudar de taxa no meio da geração falha com mensagem clara e não deixa arquivo final misturado.
- O aviso da licença **CC-BY-NC** aparece ao tocar em baixar uma voz e nada é baixado até aceitar (testado pela interface).
- O texto só acompanha o áudio gerado se ele for do capítulo aberto.
- Leitura ao vivo: a fila de trechos começa no bloco visível, os ids permitem acompanhar o texto, parar não interrompe a pronúncia de uma palavra.
- Telas: Modelos e armazenamento (seções, vozes, aviso do italiano, botões habilitados conforme o estado), Biblioteca de áudios, navegação do app.

## NÃO verificado (exige aparelho)
- **ONNX Runtime em arm64** (a biblioteca está no APK, mas nunca rodou no ARM), tempo e memória da voz neural no celular, e a convivência com o modelo de tradução carregado.
- **`TextToSpeech.synthesizeToFile`**: o formato do arquivo gerado depende da voz do fornecedor; o app espera WAV PCM 16 bits e **falha com mensagem** se vier outra coisa. Também não medi a qualidade da voz do sistema.
- **`MediaPlayer`** (tocar, pausar, posição, velocidade) e a **leitura ao vivo** com o `TextToSpeech` real (a fila de 3 trechos).
- **Notificação do serviço em primeiro plano** e pedido de permissão de notificação; **seletor de pastas (SAF)** para exportar/importar; **transferência entre aparelhos** (a regra de backup permite levar modelos, vozes e áudios no Android 12+; o comportamento real depende do fabricante).
- **Recuperação após reinstalar:** reinstalar apaga os dados do app; os modelos só voltam se tiverem sido **exportados antes** para uma pasta fora do app. O que foi testado na JVM é o ciclo exportar → apagar → importar.
- Nenhuma avaliação auditiva humana das vozes.

## Limites conhecidos
- O áudio gerado toca **dentro do app**: não há serviço de mídia em segundo plano, então sair do leitor ou fechar o app o interrompe. A leitura ao vivo com a voz do sistema também depende de o app estar vivo.
- Italiano: só voz do sistema. Não há controle de velocidade na geração (a velocidade é aplicada ao tocar).
- O texto só acompanha o áudio no modo Rolagem, rolando até o parágrafo (não há destaque da frase). No modo Página não acompanha.
- Fica de fora, por não existir funcionalidade por trás: "Atualizar", "Editar frase", "Adicionar à lista", "Guia de gramática", tradução "ao lado" da palavra e toque nas bordas para virar página (os toques nas bordas caem sobre o texto e abririam consultas).
- O arquivo de dicionário EPUB do usuário nunca chegou; dicionários MOBI importados na 0.3 precisam ser removidos e reimportados para mostrar imagens.
