# Proposta UX 1.0 (etapa 3, revisada após o parecer do Opus)

Preserva a identidade visual (papel quente, Literata, fita terracota, sem sombras e cartões novos). Nenhuma função é removida.

## Decisões

**Voz**
1. O gerador neural passa a sintetizar **trechos de até ~260 caracteres dentro do mesmo parágrafo** (frases consecutivas juntas), não frase a frase. O trecho é cortado em frases no vale de energia mais próximo da posição proporcional (±15%) e o silêncio de pausa é reinserido; as marcas de tempo por frase ficam aproximadas (isso é dito no relatório). A voz do sistema continua frase a frase: a voz dela é fixada por `setVoice`.
2. Uma escolha por idioma, persistida: voz do sistema (nomeada, com "Ouvir") ou a voz neural MMS quando instalada (uma só por idioma; italiano não tem). A escolha vale para pronúncia, leitura ao vivo, áudio gerado e chave de retomada. "Automática" grava a voz resolvida e desempata por nome.
3. Trocar a voz nunca mexe em arquivos: o áudio guarda a voz que o gerou; os de outra voz ganham o selo "voz anterior" e o convite para gerar de novo. Leitura ao vivo e áudio gerado se interrompem mutuamente; o player não encadeia arquivos.
4. Amostra: a mesma frase para todas as vozes; a da neural é gerada uma vez e guardada no cache.

**Tradução**
1. Ícone "Traduzir" (com legenda) na barra inferior; folha "Tradução do capítulo" com: traduzir o capítulo, a partir daqui, faixa de parágrafos, contagens, Pausar/Retomar/Cancelar, apagar (trecho, capítulo, livro). "Traduzir à frente" e o "só carregando" vão para ela. Sai da aba Leitura.
2. Faixa segmentada fina no rodapé do leitor: largura proporcional ao texto, escuro = traduzido, claro = pendente, pulsa = em andamento (sem pulsar se o sistema pedir menos animação), marca de posição de leitura, área de toque de 48 dp, descrição falada ("12 de 40 parágrafos traduzidos"), não depende só de cor. Só aparece quando o capítulo tem tradução ou há tarefa. Esconde com o cartão aberto; no modo Página soma sua altura ao recuo inferior. Tocar num trecho abre a folha nele.
3. Estado do capítulo todo: ao abrir, `plan` + `cached` sem fixar nada, fora da thread principal; depois atualiza por progresso da tarefa, toques e exclusões. "Concluída" passa a ser derivado do cache, não do contador gravado.
4. Trecho: `toBlock` no job (migração v7 aditiva + teste). Apagar: por chaves do plano (trecho/capítulo) e por `book_id` (livro, incluindo traduções de toque); antes pausa a tarefa do capítulo; não toca em vocabulário, marcas, marcadores, notas, progresso nem no arquivo do livro (testado).

**Palavras**
1. Toque simples: pronuncia + nota de tradução curta no contexto (sem botões). Segundo toque rápido na mesma palavra (dentro do tempo de duplo toque do sistema, sem `onDoubleTap`, para não atrasar a pronúncia): caixa de marcação pequena (Não conheço o significado / Não conheço a pronúncia / Tenho dificuldade com ambos + "Já sei" + "Mais detalhes" que abre o cartão completo atual). Modo B: o toque já mostra a caixa. Expressão (toque longo e arrasto) e Frase/Parágrafo continuam como estão.
2. Nada é gravado sem escolha: "Marcar palavras tocadas como não sei" e "Tocar ao tocar" são absorvidos pela nova seção "Ao tocar em uma palavra" (valores migrados). `MarkKind.Both` é nova (coluna de texto, sem migração de esquema); realce combinado.
3. TalkBack: com serviço de acessibilidade ligado, a caixa de marcação continua alcançável pelo modo B e por uma ação de acessibilidade na nota.
4. Os três renderizadores (rolagem, página, estudo) recebem os dois modos.

**Controles**
- Barra superior de 5 para 4 ícones: voltar, marcador, sumário e menu ⋮ ("Modo de leitura", "Sobre o livro"). Inferior com palavra: ‹ cap. e % › · Áudio · Traduzir · Aa.

## Ordem
Voz → estado do capítulo/exclusão → faixa e folha → toques → controles → capturas antes/depois (renderizadas no host, não em aparelho).
