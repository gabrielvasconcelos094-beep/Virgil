# ADR-0010 — Áudio de capítulo e modelos gerenciáveis (0.6)

Complementa o [ADR-0007](0007-voz-neural-offline.md) (que decidiu não integrar voz neural em 0.1–0.5 por causa da licença do espeak-ng).

## Pedido
1. O TextToSpeech do Android continua sendo o motor principal e padrão. Motores de IA são extras opcionais.
2. Escolher um capítulo e gerar um arquivo de áudio completo, guardado no aparelho, tocável offline e apagável sem perder o texto.
3. Gerenciar todos os modelos (TranslateGemma 4B, Hy-MT2 1.8B e vozes): baixar, listar, apagar, exportar, importar, recuperar; identificar por versão, idioma, integridade e compatibilidade.
4. Biblioteca de áudios gerados.
5. Interface que separe "ler em voz alta (sistema, ao vivo)" de "áudio gerado", e instalados / disponíveis / exportados.

## Avaliação dos motores

Medições feitas nesta máquina (CPU x86-64, sem aparelho Android). WER = erro de palavras de uma transcrição Whisper small int8 do áudio gerado; **não é avaliação auditiva humana**. RTF = tempo de síntese ÷ duração do áudio.

| Motor | Idiomas do Virgil | Tamanho | Licença do modelo | Dependência de fonemizador | Qualidade medida | RTF (x86) |
|---|---|---|---|---|---|---|
| **TextToSpeech do Android** (`synthesizeToFile`) | os seis | 0 (vem com o aparelho) | do fornecedor da voz do sistema | embutido no sistema | não medida aqui (depende do aparelho) | n/d aqui |
| **MMS-TTS** (Meta, ONNX por Xenova), VITS por grafemas | en, fr, de, es, pt — **sem italiano** | ≈114 MB por idioma (fp32) | **CC-BY-NC-4.0** (uso não comercial) | **nenhuma** (usa letras) | WER por frase: fr 25%, en 6%, de 7%, es 12%, pt 10%; total 12% (19/160 palavras) | 0,11–0,12 |
| Piper (via sherpa-onnx) | os seis | ≈63 MB + 19 MB espeak-ng-data | por voz (algumas CC0, outras com restrições) | **espeak-ng, GPL-3** | WER 0% nos 3 idiomas testados | 0,10 |
| Kokoro v1.0 | sem alemão | ≈360 MB | Apache-2.0 | espeak-ng (GPL-3) fora do inglês | WER 0–11% | 0,7–0,95 |

Variante int8 do MMS: medida e descartada (mais lenta, RTF 1,03 em francês, e pior: WER fr 24% contra 10% na amostra de duas frases).

## Decisão

1. **Sistema primeiro.** A geração de áudio de capítulo usa `TextToSpeech.synthesizeToFile` por padrão (sem download, seis idiomas). A leitura ao vivo também usa o sistema.
2. **MMS-TTS como opção, baixada pelo usuário.** É a única via medida que cobre cinco idiomas **sem fonemizador GPL**, o que evita o impasse do ADR-0007. Ela entra como "voz neural (IA)", **nunca é padrão e os pesos nunca vão no APK**.
3. **Licença, dita sem rodeios:** os pesos do MMS-TTS são **CC-BY-NC-4.0 (uso não comercial)**. Por isso: download opcional com aviso e aceite (`VoiceCatalog.LICENSE_NOTICE_PT`), atribuição à Meta e a Xenova na tela de licenças, e nenhuma redistribuição pelo app. Um uso comercial do Virgil exigiria outra voz.
4. **Italiano: só voz do sistema.** Não existe `facebook/mms-tts-ita`; o app diz isso na interface em vez de oferecer um botão que não funciona.
5. **Formato: WAV PCM 16 bits mono**, gravado em fluxo (sem manter o capítulo inteiro na memória). Um capítulo de 20 minutos ≈ 38 MB. AAC via MediaCodec reduziria ~10×, mas não foi feito: não há aparelho para validar o codec e o WAV é verificável byte a byte. Fica como melhoria.
6. **Pausas e retomada.** Pausas de 380 ms entre frases e 800 ms entre parágrafos; frases limitadas a 220 caracteres; números e abreviações expandidos por idioma antes de sintetizar. Ponto de retomada a cada 5 trechos (`.part` + `.state`), e uma linha do tempo (`.timeline.json`) usada para o texto acompanhar o áudio.
7. **Geração em segundo plano** num worker em primeiro plano (WorkManager, tipo `dataSync`), com notificação. Não usa rede.
8. **Reprodução dentro do app** (`MediaPlayer`), sem serviço de mídia em segundo plano nesta versão: sair do leitor ou fechar o app interrompe. É uma limitação declarada.

## Modelos: um formato para todos
- Todo modelo (tradução e voz) é descrito por um **manifesto** (`manifest.json`: esquema, id, tipo, versão, idiomas, motor, licença, arquivos com tamanho e SHA-256). O mesmo formato descreve o catálogo do app.
- **Vários instalados, um ativo** (tradução). Baixar um novo não apaga os outros.
- **Exportar** grava, numa pasta escolhida pelo seletor do sistema (SAF), uma subpasta por modelo, verificando o SHA-256 durante a cópia. **Importar** recusa: manifesto ausente ou ilegível, esquema mais novo, id desconhecido, versão diferente da que o app usa, arquivos diferentes do catálogo, falta de espaço, ou hash que não confere; copia para arquivo temporário e só então renomeia.
- **Backup completo** grava todos os modelos instalados mais `virgil-config.json` (modelo ativo); **Restaurar** reimporta e reativa o modelo.
- **Sobrevivência:** modelos, vozes e áudios ficam fora do backup na nuvem (limite de ~25 MB); na transferência entre aparelhos do Android 12+ eles acompanham (a exclusão de `models/` foi removida). Contra "desinstalar o app", o caminho é a exportação para fora do armazenamento do app. O Android apaga os dados do app ao desinstalar; não há como evitar isso sem a pasta externa.

## Biblioteca de áudios
Tabela `chapter_audio` (banco v4, migração automática testada). Apagar um áudio remove o arquivo, a linha do tempo e a linha do banco; **não** toca no capítulo. Apagar um livro apaga também os áudios dele. Exportação/importação de áudio: pasta com `.wav`, `.timeline.json` e `.audio.json` (hash do livro, capítulo, SHA-256); só importa se o livro estiver na biblioteca.

## O que não foi verificado
ONNX Runtime em arm64, `synthesizeToFile` (o formato de saída depende do fornecedor da voz), `MediaPlayer`, notificação do serviço em primeiro plano, seletor de pastas e transferência entre aparelhos: tudo exige aparelho e não pôde ser testado aqui.

## Adendo (0.6.2): voz neural britânica
Candidatas: Piper `en_GB` (alba, alan, jenny_dioco, cori…, ONNX) e Kokoro-82M (`bf_emma`, `bm_george`…, Apache-2.0, ONNX). As duas
precisam converter texto em fonemas britânicos antes do modelo (Piper: espeak-ng, GPL; Kokoro: léxico do misaki, com espeak-ng
para palavras ausentes). Sem esse conversor offline e com licença compatível, o áudio sairia errado, então nenhuma foi integrada.
Hoje o inglês britânico é a voz do sistema (en-GB); o MMS neural "eng" não tem sotaque definido.
