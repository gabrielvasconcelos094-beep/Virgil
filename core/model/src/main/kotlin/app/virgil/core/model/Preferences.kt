package app.virgil.core.model

/** Aparência do app e do leitor. [dark] nulo = segue o sistema. */
enum class ThemeMode(val labelPt: String, val dark: Boolean?) {
    System("Automático", null),
    Light("Claro", false),
    Sepia("Sépia", false),
    Mist("Névoa", false),
    Dark("Escuro", true),
    Graphite("Grafite", true),
    Black("Preto", true),
    ;

    fun isDark(systemDark: Boolean): Boolean = dark ?: systemDark
}

enum class ReadingFont(val labelPt: String) {
    Literata("Literata"),
    SourceSerif("Source Serif"),
    EbGaramond("EB Garamond"),
    Inter("Inter (sem serifa)"),
}

enum class TextAlign { Start, Justify }

/** Como o livro é lido: rolagem contínua, páginas que passam para o lado, ou uma frase por vez. */
enum class ReadingMode(val labelPt: String) {
    Scroll("Modo de rolagem"),
    Page("Modo página"),
    Sentence("Modo frase"),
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
    /** Mantém a tela acesa enquanto o leitor está aberto. */
    val keepScreenOn: Boolean = false,
    /** Brilho da tela só no leitor; 0 = o do sistema. */
    val brightness: Float = 0f,
)

enum class WidgetRefresh(val minutes: Long, val labelPt: String) {
    Hourly(60, "A cada hora"),
    Every3h(180, "A cada 3 horas"),
    Every6h(360, "A cada 6 horas"),
    Daily(1440, "Uma vez por dia"),
}

/** O que a frente do cartão de revisão pergunta. */
enum class ReviewMode(val labelPt: String, val hintPt: String) {
    Word("Lembrar a tradução", "Você vê a palavra e a frase do livro e lembra o que ela quer dizer."),
    Cloze("Completar a frase", "Você vê a tradução e a frase do livro com uma lacuna e lembra a palavra. Sem frase guardada, o cartão pergunta a tradução."),
}

enum class ShelfSort(val labelPt: String) { Recent("Recentes"), Title("Título"), Author("Autor"), Progress("Progresso") }

enum class WidgetTheme(val labelPt: String) { System("Seguir o sistema"), Light("Claro"), Dark("Escuro") }

/**
 * O que um toque numa palavra do texto faz (Rolagem e Página). Nos dois modos o toque fala a palavra e abre o cartão com a
 * tradução no contexto, a transcrição fonética e os dicionários; a diferença é só quando as opções de marcar aparecem.
 */
enum class WordTapMode(val labelPt: String, val hintPt: String) {
    /** O cartão abre sem opções de marcar; dois toques rápidos na mesma palavra as mostram. */
    Pronounce("Falar; dois toques marcam", "Um toque fala a palavra e mostra o cartão com a tradução, a transcrição e o dicionário. Dois toques rápidos na mesma palavra mostram, no cartão, as opções de marcar."),
    /** O cartão já abre com as opções de marcar. */
    Offer("Falar e oferecer a marcação", "Um toque fala a palavra e mostra o cartão já com as opções de marcar. Mais direto, com um pouco mais de coisa na tela."),
}

data class AppPreferences(
    val theme: ThemeMode = ThemeMode.System,
    val reading: ReadingPreferences = ReadingPreferences(),
    val autoSaveLookups: Boolean = false,
    val wordTapMode: WordTapMode = WordTapMode.Pronounce,
    val widgetRefresh: WidgetRefresh = WidgetRefresh.Every3h,
    val widgetTheme: WidgetTheme = WidgetTheme.System,
    val widgetShowExample: Boolean = true,
    val dailyReviewLimit: Int = 40,
    val onboardingDone: Boolean = false,
    val speech: SpeechPreferences = SpeechPreferences(),
    val readingMode: ReadingMode = ReadingMode.Scroll,
    val translationStyle: TranslationStyle = TranslationStyle.Popover,
    /** Modos frase/parágrafo: traduzir cada unidade com a IA automaticamente ao chegar nela. */
    val autoTranslateUnits: Boolean = true,
    val wordSource: WordTranslationSource = WordTranslationSource.Ai,
    /** Mantém traduzidos os próximos parágrafos enquanto você lê, para tocar numa palavra só mostrar. */
    val translateAhead: Boolean = true,
    /** Palavras das páginas que o leitor passou sem tocar em nada ficam como conhecidas (somem dos realces e das revisões). */
    val knownByReading: Boolean = true,
    /** Tarefas grandes de IA (traduzir um capítulo) só rodam com o aparelho carregando. */
    val batchOnlyWhileCharging: Boolean = false,
    /** Abaixo deste percentual, fora da tomada, as tarefas grandes de IA esperam. */
    val batchMinBattery: Int = 20,
    /** A dica de primeiro uso do leitor (tocar na palavra, tocar no meio para os controles) já foi vista. */
    val readerHintSeen: Boolean = false,
    val reviewMode: ReviewMode = ReviewMode.Word,
    /** Palavras novas que entram na revisão por dia. */
    val newWordsPerDay: Int = 15,
    val shelfSort: ShelfSort = ShelfSort.Recent,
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
    /** Idiomas (iso639) em que a voz neural é a escolhida para o áudio de capítulo; nos demais vale a voz do sistema. */
    val neural: Set<String> = emptySet(),
)

/**
 * De onde vem a tradução curta de uma palavra tocada (a nota que aparece no cartão, no texto e no vocabulário).
 * Os verbetes dos dicionários importados aparecem no cartão em qualquer opção.
 */
enum class WordTranslationSource(val labelPt: String, val hintPt: String) {
    Ai("IA do aparelho", "Traduz a palavra no contexto da frase (\"allé\" em \"je suis allé\" vira \"fui\"). Padrão."),
    Dictionary("Dicionário", "Usa o verbete do dicionário importado. Sem verbete, nada é traduzido sozinho."),
    Off("Desligada", "Não traduz sozinho. O botão \"Traduzir no contexto\" continua no cartão."),
    ;

    /** O que fazer ao tocar numa palavra. [hasEntry]: há verbete (inclusive o deduzido pela forma base, que o cartão rotula como tal); [aiReady]: há modelo de tradução utilizável. */
    fun plan(hasEntry: Boolean, aiReady: Boolean): WordPlan = when (this) {
        Ai -> WordPlan.RunAi   // sempre: sem modelo o cartão avisa, em vez de pedir outro toque
        Dictionary -> if (hasEntry) WordPlan.UseDictionary else WordPlan.Nothing
        Off -> WordPlan.Nothing
    }
}

enum class WordPlan { RunAi, UseDictionary, Nothing }
