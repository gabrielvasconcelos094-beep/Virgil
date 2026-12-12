# Entrega 0.7.1

- **Google ML Kit removido.** No aparelho, baixar um idioma falhou com um erro interno do SDK ("Attempt to invoke virtual method … on a
  null object reference"; causa não investigada, possivelmente ligada à versão de release). Além disso, o ML Kit só oferece baixar e
  apagar modelos: não há como exportar nem importar os arquivos, e o Virgil exige que tudo o que ele usa possa ser guardado e
  restaurado sem depender do Google (ver ADR-0010 e a tela Modelos e armazenamento). Sem isso, a opção foi abortada: código,
  dependência, tela e aviso de licença saíram.
- Permanecem a correção do fechamento ao tocar na palavra (pedidos de fundo cedem a vez ao toque, fluxos interrompidos tratados,
  tratador de exceções no escopo do app) e o resto da 0.7.0.
3d27d1de7bbec2727d1cc8428137bdb112065704f13745251d425ce1436c97eb  dist/Virgil-0.7.1.apk
