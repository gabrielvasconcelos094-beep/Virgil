package app.virgil.core.model

enum class ThemeMode { System, Light, Dark }

enum class ReadingFont(val labelPt: String) {
    Literata("Literata"),
    SourceSerif("Source Serif"),
    EbGaramond("EB Garamond"),
    Inter("Inter (sem serifa)"),
}

enum class TextAlign { Start, Justify }

/** Como o livro é lido: rolagem contínua, páginas que passam para o lado, ou unidade a unidade (frase, parágrafo). */
enum class ReadingMode(val labelPt: String) {
    Scroll("Modo de rolagem"),
    Page("Modo página"),
    Sentence("Modo frase"),
    Paragraph("Modo parágrafo"),
}

/** Onde aparece a tradução de uma palavra tocada no texto. */
enum class TranslationStyle(val labelPt: String) {
    Popover("Balão"),
    Highlight("Destaque"),
    Underline("Sublinhado"),
    Replace("Substituir"),
}

/** Tipografia do leitor. Valores em sp/dp para independência de densidade. */
data class ReadingPreferences(
    val font: ReadingFont = ReadingFont.Literata,
    val fontSizeSp: Float = 19f,
    val lineHeight: Float = 1.55f,
    val paragraphSpacingEm: Float = 0.6f,
    val horizontalMarginDp: Int = 24,
    val align: TextAlign = TextAlign.Start,
    val hyphenate: Boolean = true,
)

enum class WidgetRefresh(val minutes: Long, val labelPt: String) {
    Hourly(60, "A cada hora"),
    Every3h(180, "A cada 3 horas"),
    Every6h(360, "A cada 6 horas"),
    Daily(1440, "Uma vez por dia"),
}

enum class WidgetTheme(val labelPt: String) { System("Seguir o sistema"), Light("Claro"), Dark("Escuro") }

data class AppPreferences(
    val theme: ThemeMode = ThemeMode.System,
    val reading: ReadingPreferences = ReadingPreferences(),
    val autoSaveLookups: Boolean = true,
    val widgetRefresh: WidgetRefresh = WidgetRefresh.Every3h,
    val widgetTheme: WidgetTheme = WidgetTheme.System,
    val widgetShowExample: Boolean = true,
    val dailyReviewLimit: Int = 40,
    val onboardingDone: Boolean = false,
    val speech: SpeechPreferences = SpeechPreferences(),
    val dictionary: DictionaryPreferences = DictionaryPreferences(),
    val readingMode: ReadingMode = ReadingMode.Scroll,
    val translationStyle: TranslationStyle = TranslationStyle.Popover,
    /** Modos frase/parágrafo: traduzir cada unidade com a IA automaticamente ao chegar nela. */
    val autoTranslateUnits: Boolean = true,
)

/**
 * Pronúncia. [rate] é a velocidade relativa (1 = normal) usada no cartão de consulta e nos modos
 * de frase/parágrafo. [voices] guarda a voz escolhida por idioma (ISO 639-1 → id da voz do sistema);
 * sem escolha, o Virgil usa a melhor voz offline da variante certa.
 */
data class SpeechPreferences(
    val autoPlay: Boolean = true,
    val showIpa: Boolean = true,
    val rate: Float = 0.9f,
    val voices: Map<String, String> = emptyMap(),
)

/**
 * Dicionários importados. [dictionaryFirst]: nas consultas de palavra com verbete no dicionário, mostrar só o dicionário
 * (instantâneo) e deixar a tradução contextual por IA sob demanda — evita carregar o modelo e economiza bateria.
 */
data class DictionaryPreferences(
    val dictionaryFirst: Boolean = true,
)
