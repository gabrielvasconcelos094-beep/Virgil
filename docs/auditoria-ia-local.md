# Auditoria da IA local do Virgil (etapa 1)

Fonte de cada dado: **[código]** lido no repositório; **[fabricante]** documentação do modelo ou do Android; **[medido]** medição real
neste repositório; **[estimativa]**. Nada foi medido em celular: este ambiente não tem aparelho nem emulador.

## Modelo e runtime

| Item | Valor | Fonte |
|---|---|---|
| Modelo padrão | TranslateGemma 4B, GGUF Q4_K_M, 2.489.909.312 bytes (~2,5 GB) | [código] `ModelCatalog` |
| Alternativa compacta | Hy-MT2 1.8B, Q4_K_M, 1.133.080.448 bytes (~1,1 GB); só um modelo ativo por vez | [código] |
| Recomendação por RAM | Gemma a partir de ~5,5 GB reportados; abaixo disso, Hy-MT2 | [código] |
| Runtime | llama.cpp via JNI (`engine/llama`), `libvirgil_llama.so` | [código] |
| Dispositivo de cálculo | **somente CPU**: `n_gpu_layers = 0`; sem GPU, NPU ou NNAPI | [código] `virgil_llama.cpp` |
| Variantes de CPU | ggml com `GGML_BACKEND_DL` + `GGML_CPU_ALL_VARIANTS` (escolhe NEON/dotprod/i8mm em tempo de execução); só arm64-v8a | [código] `CMakeLists.txt`, `CpuInfo` |
| Threads | núcleos de alto desempenho (freq. ≥ 80% da maior), limitado a 2–4 | [código] `CpuInfo.performanceCores()` |
| Contexto / lote | `n_ctx = 2048`, `n_batch = 256` | [código] |
| Pesos | `mmap` (arquivo de páginas do sistema, sem cópia); `repack = false` | [código] |
| KV cache | prefixo fixo do prompt de palavra reaproveitado entre pedidos (`warmUp`) | [código] |
| Geração | palavra: até 14 tokens e para na primeira linha; frase/parágrafo: até 2×tokens+24 (32–900) | [código] |

## Ciclo de vida

- Carregado **sob demanda** (primeiro pedido ou `warmUp` ao abrir um livro). Carga a frio medida só em computador: 83 s (Gemma) e
  37 s (Hy-MT2) com disco frio; 0,4 s com o arquivo no cache de páginas **[medido, x86]**. Em celular: desconhecido.
- Descarregado **3 min depois** de `release()` (leitor fechado) ou em `onTrimMemory` ≥ 15 e `UI_HIDDEN` (20), se estiver ocioso.
  Enquanto o leitor está aberto o modelo **permanece carregado**, mesmo parado (as páginas mmap podem ser descartadas pelo Android).
- Memória em execução em celular: **desconhecida** (pendência registrada no benchmark de novembro); o arquivo é mapeado, então o RSS
  depende de quantas páginas o sistema mantém.

## Fila e concorrência

- Um **executor de inferência de thread única** (`virgil-inference`, prioridade NORM−1) e um `Mutex`: **uma inferência por vez**.
- Pedido do leitor (palavra, frase, parágrafo): incrementa `generation`, chama `session.cancel()` (a geração em curso cede) e entra
  no mutex. "A última consulta vence".
- Pedido `background=true`: não cancela ninguém; espera o mutex; se um pedido do leitor chegou antes (`generation` mudou) é descartado
  sem resultado (o fluxo fecha) e quem pediu tenta de novo.
- Cache de traduções em Room (`translation_cache`), chave SHA-256 de modelo+operação+idioma+texto+contexto; resultados de fundo
  gravados em lotes de 20 (ou 2 s depois), limpeza a cada 400 gravações (limite de 20 mil itens, itens fixados poupados).

## Trabalho em lote existente (0.6.3–0.8.0)

- `ChapterPretranslator` (escopo do app, **sem serviço em primeiro plano nem WorkManager**; só vive com o processo):
  - `start()` — "Traduzir este capítulo agora": todos os itens do capítulo a partir da posição (frase + cada palavra com ≥3 letras, com a
    frase como contexto), com `pin=true`; um item por vez; estado só em memória (`done/total`); pula palavras já conhecidas; **pausa**
    por economia de bateria/bateria <20%/térmico ≥ MODERATE (consulta a cada 15 s, só no início de cada item).
  - `follow()` — janela do bloco atual + 3 seguintes enquanto o leitor lê; para com o cartão aberto; não roda com a pausa de energia.
- `PowerPolicy` atual (`DevicePowerPolicy`): `PowerManager.isPowerSaveMode`, `ACTION_BATTERY_CHANGED` (nível, carregando) e
  `PowerManager.currentThermalStatus` (API 29+; antes disso, sem informação térmica). **Consulta pontual, sem listener**, e sem histerese.
- **Retomada**: não há estado de bloco persistido. Retomar = repetir o plano e deixar o cache responder (itens prontos voltam do cache
  sem inferência). Funciona, mas não há "estado por bloco" para mostrar nem pausa manual (só "Parar").
- O resultado de um item interrompido no meio não é gravado (`Cancelled` não grava no cache) — **[código]**, correto.

## Outras cargas de IA (não alteradas por esta tarefa)

- Áudio de capítulo (`ChapterAudioWorker`): WorkManager em primeiro plano (`dataSync`) com pontos de retomada a cada 5 frases; síntese
  neural (MMS/ONNX, CPU) ou TextToSpeech do sistema. **Não consulta estado térmico nem bateria.**
- Análise de dificuldade e importação: WorkManager, sem modelo de IA grande.

## Restrições de plataforma

- `minSdk 28`, `targetSdk 36`. [fabricante] `PowerManager.getCurrentThermalStatus()` e `addThermalStatusListener()` existem a partir da
  API 29; `getThermalHeadroom()` a partir da API 30. Em API 28 não há API térmica pública do sistema; resta a temperatura da bateria em
  `ACTION_BATTERY_CHANGED` (`EXTRA_TEMPERATURE`, décimos de °C, disponível desde sempre, mas só da bateria e não do SoC).
- Já declarados: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`. Nenhum wakelock em uso.

## Lacunas para esta tarefa

1. Sem listener térmico: a decisão é tomada só entre itens, com atraso de até 15 s; **a inferência em curso não é interrompida por
   superaquecimento** (uma frase longa pode durar dezenas de segundos em CPU).
2. Sem histerese: um estado térmico oscilando em torno de MODERATE alternaria pausa/retomada.
3. Sem estado por bloco, sem pausa/retomada manual, sem persistência: reabrir o app perde o "progresso" mostrado (o cache evita o
   retrabalho, mas a tela não sabe quanto falta).
4. Sem opção "só carregando" nem limite de bateria configurável (20% fixo).
5. `follow()` roda sem limite de tempo enquanto o leitor está aberto e dá (re)trabalho contínuo de CPU por item; sem orçamento.
6. Sem métricas locais (tempo por bloco, pausas térmicas).
7. Geração de áudio neural ignora condições térmicas e de energia.
