# Virgil 1.3.0: acabamento da interface

Rodada de polimento, sem mudar a identidade (paleta, Literata, capas orgânicas) e sem tirar nenhuma função. Cada mudança abaixo foi conferida em capturas de tela geradas no computador (claro e escuro; 360 dp onde o layout muda). Nada foi testado num celular.

## O que mudou
1. **Leitor: o "0%" do rodapé não se mistura mais com o texto.** Em modo de rolagem, as linhas passavam por baixo do número e as letras atravessavam os algarismos. Agora uma névoa na cor do papel, de 30 dp, apaga as linhas que chegam ao rodapé e o número fica limpo. (O modo Página não tem esse número e não mudou.)
2. **Vocabulário: filtros ocupam duas linhas, não cinco.** Idiomas pelas siglas (EN, FR, DE, IT, ES, as mesmas da Biblioteca) e "Últimos 7 dias" virou "7 dias", com chips menores. Todos os filtros continuam a um toque. A primeira palavra aparece bem mais acima.
3. **Progresso: gráficos mais legíveis.** O dia de hoje é a barra de cor cheia e os dias anteriores ficam mais claros; abaixo de cada gráfico aparece o pico do período ("pico: 45 min"), que dá a escala. Tocar numa barra continua mostrando o valor daquele dia.

## O que conferi e deixei como está
- **Revisão**: o cartão fica centralizado de propósito; não é falha de layout.
- **Cartão do dicionário**: não foi alterado.
- **Biblioteca**: o título aparece na capa gerada e embaixo dela, e alguns autores longos são cortados com "…". Não mexi: é o desenho da estante que você já aprovou. Se incomodar, é fácil ajustar.
- Textos em pt-BR: não há caracteres invisíveis nas strings do app.

## Testes
- Suíte completa (22 módulos): **350 testes, 0 falhas** (18 ignorados: dependem dos seus arquivos reais).
- Capturas novas/atualizadas: Vocabulário e Progresso em 360 dp (`vocabulario-360dp-*`, `progresso-360dp-*`), mais as de sempre em `app/build/outputs/roborazzi`.
- APK: `dist/Virgil-1.3.0.apk` (não versionado), versionCode 21, SHA-256 `6b12edd76ef44a8bda34e2afc27ee2341affafb672631c29a3ce3bc5c947b0f6`.
