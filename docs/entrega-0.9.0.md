# Virgil 0.9.0 — gestão térmica e de bateria da IA local

APK: `dist/Virgil-0.9.0.apk` (não versionado; versionCode 14) · SHA-256 `9f69a417619c3d0d0c5ab7cbf43b7cd6a34a91db46713e14a8d3dd69707521fa`
Auditoria que precedeu o trabalho: `docs/auditoria-ia-local.md`.

## O que foi implementado

- **Regra de decisão pura** (`core/model/.../power/BatchPolicy.kt`): dado o estado do aparelho e as escolhas do leitor, devolve *Run*, *Throttle* ou *Pause(motivo)*. Com histerese: depois de pausar por calor só volta após ficar em "leve" ou melhor por 2 min seguidos; depois de pausar por bateria baixa só volta 3 pontos acima do mínimo ou ao ligar o carregador.
- **Condições reais do aparelho** (`engine/translation/.../BatchGate.kt`): `PowerManager.currentThermalStatus` + `addThermalStatusListener` (Android 10+), `ACTION_BATTERY_CHANGED` (nível, tomada, saúde `OVERHEAT`), `isPowerSaveMode` + `ACTION_POWER_SAVE_MODE_CHANGED`. Ouvintes só existem enquanto alguém aguarda a decisão; não há sondagem em intervalo e nenhum wakelock.
- **Tradução do capítulo reescrita** (`ChapterPretranslator`): um item por vez, parágrafo a parágrafo, estados *Pendente / Em processamento / Concluído / Com erro* por parágrafo, tarefa *Preparando / Em andamento / Pausada / Interrompida / Concluída / Cancelada*, com Pausar, Retomar e Cancelar.
- **Persistência** (banco v6, migração automática, testada): `pretranslation_jobs` (estado, motivo da pausa, contadores e medições) e `pretranslation_errors` (um erro por parágrafo). O que está "pronto" não é gravado ali: vem do cache de traduções, que já é a fonte única e já é usado pelo toque.
- **Interface**: faixa de parágrafos colorida pelo estado, contagem de concluídos/pendentes/com erro, mensagens em pt-BR com o motivo da pausa, botão "Continuar" quando o app foi encerrado no meio. Configurações → "Tradução em lote e bateria": "Processar IA somente quando o dispositivo estiver carregando" e bateria mínima (10/20/30/50%).
- **Motor**: `cancelBackground()` interrompe só o item de fundo em andamento (nunca um toque) sem mexer na geração; `cached()` consulta em lote o que já está pronto; itens de pedido de capítulo são gravados na hora (não ficam na fila em memória).

## Como funciona a gestão térmica

| Estado do Android | Lote pedido ("Traduzir o capítulo") | Tradução à frente (especulativa) |
|---|---|---|
| nenhum/leve | roda | roda |
| moderado | segue em ritmo reduzido (descansa o tempo do último item); se estiver **carregando**, pausa | **pausa** |
| severo | pausa e interrompe o item em andamento | pausa |
| crítico ou pior | pausa (mensagem própria) | pausa |

Android 9 (minSdk 28) não tem API térmica pública: só vale o sinal de superaquecimento da bateria, tratado como "severo". Nenhuma temperatura fixa foi inventada e nenhuma decisão usa uma leitura isolada em °C (a temperatura da bateria só é registrada). Não se usa `getThermalHeadroom`.

## Como funciona a gestão de bateria

Fora da tomada: pausa abaixo do mínimo escolhido (padrão 20%) e quando a economia de bateria do Android está ligada. "Só com o carregador" vale para o lote **e** para a tradução à frente. Não há detector de "descarga rápida" (ruído, sem base). Nenhuma afirmação sobre preservar a saúde da bateria é feita: o app só reduz o trabalho quando o sistema ou o leitor indicam que convém.

## Pausa e retomada

Antes de cada item a tarefa consulta o portão; se não puder, mostra o motivo e **espera sem consumir nada** até uma mudança (ouvinte, ou o prazo de resfriamento). Se a condição ruim chega no meio de um item, ele é interrompido e **nunca gravado**; na retomada o mesmo item é refeito do zero. Retomar depois de fechar o app ou de o processo morrer: o painel oferece "Continuar" (não retoma sozinho); o plano é refeito e o cache pula o que já existe — nenhum item roda duas vezes. Falha de um trecho vira erro daquele parágrafo e a tarefa segue; falta de modelo ou modelo que não carrega pausa com "Retomar" (sem laço de tentativas). App em segundo plano pausa a tarefa (girar a tela não conta).

## Blocos

Bloco = parágrafo do capítulo (unidade de progresso e de persistência). A unidade de inferência continua sendo a frase e a palavra-na-frase, porque a chave do cache precisa ser idêntica à do toque; agrupar frases num prompt só reduziu a qualidade (7/12 → 6/12, medido no desktop, `docs/benchmark/2026-11-traducao.md`). O tamanho do bloco, portanto, não é um número escolhido: é o parágrafo do livro, e a frase nunca é cortada.

## O que a tradução imediata preserva

O toque numa palavra não passa por nenhuma destas regras. Ele continua cancelando o item de fundo e tendo prioridade; depois de um toque o lote espera 3 s antes de voltar.

## Testes

Suíte completa (`runall10`): 22 módulos, **385 testes, 19 ignorados (dependem de arquivos/variáveis de ambiente), 0 falhas**. Novos: `BatchPolicyTest` (15), `BatchGateTest` (6), `BatchPretranslationTest` (20), `PretranslationPersistenceTest` (5), migração v5→v6, `cached/existing/cancelBackground` no cache. Os 16 cenários da especificação:

1 palavra sem lote · 2 toque durante o lote · 3 blocos em sequência · 4 pausa e retomada manual · 5 app encerrado no meio · 6 retomada após reinício · 7 bateria abaixo do limite · 8 carregador · 9 economia de bateria · 10 aquecimento · 11 retomada após pausa térmica · 12 modelo indisponível · 13 falha de inferência · 14 sem duplicados · 15 sem processamento simultâneo · 16 tradução imediata e recursos existentes preservados.

## O que foi medido

**Nada em aparelho real.** Não há emulador nem celular neste ambiente. Os cenários acima rodaram com aparelho e motor **simulados** (objetos falsos que mudam temperatura, bateria e carregador); provam a lógica de decisão, a persistência e a ausência de duplicados, não o comportamento térmico de um telefone. As medições que o app registra (tempo por item, nº de itens, pausas por calor e por bateria, pico térmico visto, bateria no início e no fim, pico de memória via `VmHWM`) são **diretas, no aparelho do leitor, e só passam a existir quando ele usar**; não há estimativa de tempo restante nem de consumo em mWh. Os números de latência do repositório continuam sendo de um desktop x86.

## Limitações

- Não há caminho **sem o app aberto** (WorkManager com "requer carregando"): "aguardando carregador" só funciona com o app em primeiro plano. Foi uma decisão consciente, porque exige cuidados (wakelock do `doWork`, descarregamento do modelo sob pressão de memória, limite de tempo do serviço `dataSync` no targetSdk 36) que não dá para validar sem aparelho.
- O worker de **áudio de capítulo não usa** esta política.
- A tradução à frente continua **ligada por padrão** (é a maior carga sustentada); agora ela cede primeiro, mas o padrão não foi mudado.
- Android 9 só tem o sinal de superaquecimento da bateria.
- O tempo de resfriamento (2 min), o descanso em "moderado" e a espera de 3 s após um toque são valores de projeto, não calibrados em aparelho.
- Após 40 interrupções seguidas por toques, a tarefa se pausa sozinha pedindo "Retomar"; não testado em celular lento.
- `ModelStoreTest."arquivo truncado nao conta como instalado"` falhou uma vez e passou em três reexecuções; `ModelStore.kt` não foi alterado nesta versão. Trata-se de intermitência pré-existente, não investigada.
