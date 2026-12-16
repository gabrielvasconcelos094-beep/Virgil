# Virgil 1.1.0: sem o freio por aquecimento e com o design revisado

APK: `dist/Virgil-1.1.0.apk` (não versionado). versionCode 17, SHA-256 `a5823c2e7b0c7a484e979c115d6c29d4a748b1b600a976765f5b925e33930938`.
Capturas: `docs/design/capturas-1.1/`. As capturas foram renderizadas no computador (Robolectric). Não havia aparelho nem emulador.

## Trava por aquecimento

### Tradução (capítulo e tradução à frente)
- **Removido o freio.** Antes havia pausas entre os itens com o aparelho "morno", e a tradução parava em estado térmico moderado ou grave. Agora ela roda sempre em velocidade normal.
- **Ficou uma única proteção:** a pausa quando o Android declara estado térmico **crítico** (ou pior), ou quando a bateria acusa superaquecimento (`BATTERY_HEALTH_OVERHEAT`). Nesse ponto o próprio sistema já está perto de desligar o aparelho. A tradução volta sozinha depois de 30 s fora desse estado.
- As pausas por bateria baixa, economia de bateria e "só carregando" continuam como antes, e todas são configuráveis.
- **Textos corrigidos:** a folha "Traduzir", a opção "Traduzir à frente" e as Configurações não dizem mais que a tradução para quando o aparelho esquenta.
- **Testes:** `BatchPolicyTest`, `BatchPretranslationTest`, `BatchGateTest` e `PretranslationPersistenceTest` foram atualizados. Um teste confirma que o aparelho morno não segura nem a janela de leitura nem o lote.

### Áudio
- **O código de geração de áudio nunca teve freio por calor.** `ChapterAudioWorker` não consulta o estado térmico.
- O limite de 2 a 4 threads da voz neural (MMS) é uma escolha de desempenho, não uma trava de temperatura, e não foi alterado.

## Design e uso

- **Opções que ficavam escondidas fora da tela.** Antes, as fileiras de opções rolavam de lado. Agora elas quebram em linhas, então tudo fica à vista. Isso vale para o tema ("Escuro", "Grafite", "Preto"), as fontes, os níveis, a ordenação e os idiomas da Biblioteca, e os filtros do Vocabulário.
- **Capas geradas.** O título não quebra mais no meio da palavra ("Darkne / ss"). A fonte diminui até a palavra mais longa caber e o título inteiro caber na capa.
- **"Continuar lendo" na Biblioteca.** Um destaque no alto da Biblioteca mostra o último livro aberto e ainda não terminado: capa, título, autor e progresso. Um toque abre o livro na posição salva. O destaque some durante a busca e com filtro de idioma. Teste: `ContinueReadingTest`.
- **Dica de primeiro uso no leitor.** Na primeira abertura aparece uma dica: "Toque numa palavra para ouvir e ver a tradução, a pronúncia e o dicionário. Toque no meio da página para os capítulos, o texto, o áudio e a tradução."
  - Ela some de vez com "Entendi" ou no primeiro toque numa palavra.
  - Testes: `dicaDePrimeiroUsoApareceUmaVezESomeComEntendi` e `tocarNumaPalavraTambemDispensaADica`.
- **Configurações reorganizadas.**
  - "Recursos no aparelho" (Modelos, Dicionários, Voz, Áudios gerados) foi para o topo.
  - As duas seções sobre o toque numa palavra viraram uma só: modo de toque, falar a palavra e como a tradução aparece.
  - Nenhuma opção foi removida.
- **Folha "Traduzir" mais limpa.** O resultado medido mostra os itens traduzidos e o tempo médio. As pausas só aparecem quando houve alguma.

## Verificação (no computador)
- Suíte completa depois de todas as mudanças (22 módulos): **329 testes, 0 falhas**, contados nos relatórios XML.
- Nas execuções anteriores, o `:core:data` aparecia como "FAIL" só por causa de avisos de recurso não fechado (CloseGuard) do Robolectric; o XML dele tem 6 testes e 0 falhas.
- A dica de primeiro uso fica marcada como vista no início dos outros testes do leitor (`PageModeTest`, `NavigationTest`), para o resultado não depender da ordem dos testes.
- Nada foi medido num celular. O efeito real da remoção do freio sobre a temperatura e a velocidade depende do aparelho.
