package app.virgil.core.model

/** Cor de um destaque. Os tons não repetem os das palavras marcadas (mel e sálvia), para uma coisa não parecer a outra. */
enum class HighlightColor(val labelPt: String) {
    Rose("Rosa"),
    Blue("Azul"),
    Lilac("Lilás"),
    ;

    companion object {
        fun of(name: String?): HighlightColor = entries.firstOrNull { it.name == name } ?: Rose
    }
}
