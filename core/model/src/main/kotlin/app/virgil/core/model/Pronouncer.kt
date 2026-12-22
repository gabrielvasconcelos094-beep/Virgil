package app.virgil.core.model

/** Fala uma palavra ou frase com a voz do sistema que o leitor escolheu para o idioma. */
interface Pronouncer {
    /** Há voz instalada para [language]? Sem ela a interface não mostra o botão de ouvir. */
    fun available(language: Language): Boolean
    fun speak(text: String, language: Language)
    fun stop()
}
