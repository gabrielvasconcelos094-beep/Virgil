# Entrega 0.6.1 — correções

1. **Voz neural em inglês não é britânica.** O MMS-TTS "eng" é um modelo único de inglês, sem sotaque definido; não existe
   alternativa britânica livre e offline compatível com a licença do projeto (Piper "alba" exige o espeak-ng, GPL). O
   catálogo agora diz isso no título da voz. Para sotaque britânico use a voz do sistema (en-GB).
2. **Modo Frase toca a voz neural da frase.** Se o capítulo tem áudio gerado com a voz neural, "reproduzir" toca só o trecho
   daquela frase: o app usa a linha do tempo (`.timeline.json`) gravada na geração, que liga cada frase (bloco + posição)
   a um intervalo do WAV. Sem áudio neural (ou sem trecho para a frase), usa a voz do sistema como antes. Verificado na JVM:
   a localização do trecho. Não verificado fora do aparelho: o MediaPlayer tocando e parando no fim do trecho.
3. **Modo parágrafo removido.** Preferência antiga "Paragraph" migra para Frase.
4. **Tradução da palavra em contexto.** Duas estratégias novas foram medidas nos mesmos 12 casos manuais e **não superaram**
   o prompt atual (Gemma 9/12): exemplos no prompt deram Gemma 8/12 e Hy-MT2 4/12 (`tools/mt-benchmark/results/fewshot.json`);
   o alinhamento em dois passos (traduzir a frase e copiar o trecho) fez o modelo copiar a frase inteira. Nada foi trocado.
   Amostra pequena: indica tendência, não qualidade geral. O TranslateGemma continua sendo a melhor opção para palavras.
SHA-256 do APK: 78d43fa57f0ca35b5ad3dc0eb5c2d509753c6e2b0917fd9498feaa79dabe4df7
