package app.virgil.feature.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.TranslationStyle

/**
 * Tradução curta da palavra tocada, desenhada no texto conforme o estilo escolhido.
 * [start, end) são offsets no texto do bloco (fonte), o mesmo da seleção.
 */
data class WordNote(val blockIndex: Int, val start: Int, val end: Int, val text: String, val style: TranslationStyle)

/** O que o cartão já sabe da palavra: a tradução da IA, ou o resumo do dicionário (instantâneo). Sem nenhum dos dois, não há nota. */
internal fun wordNote(l: LookupUi?, style: TranslationStyle): WordNote? {
    if (l == null || l.selection.kind != SelectionKind.Word) return null
    val gloss = savedTranslation(l)?.let(::shortGloss) ?: return null
    return WordNote(l.selection.blockIndex, l.selection.start, l.selection.end, gloss, style)
}

/** Primeiro sentido da tradução, curto o bastante para caber sobre a palavra ("cobriu; cobrir; tampar" → "cobriu"). */
internal fun shortGloss(full: String, max: Int = 28): String {
    val first = full.split(';', '\n').firstOrNull { it.isNotBlank() }?.trim() ?: return ""
    val cleaned = first.replace(Regex("\\s*\\([^)]*\\)\\s*"), " ").trim().ifEmpty { first }
    return if (cleaned.length <= max) cleaned else cleaned.take(max - 1).trimEnd() + "…"
}

/**
 * Mapa entre o texto mostrado e o texto-fonte quando o estilo Substituir troca a palavra pela tradução.
 * Toques depois da palavra trocada continuam caindo na palavra certa; tocar na tradução equivale a tocar na palavra.
 */
internal class DisplayMap(val start: Int, val end: Int, val newLength: Int) {
    private val delta get() = newLength - (end - start)

    fun toSource(display: Int): Int = when {
        display < start -> display
        display < start + newLength -> start
        else -> display - delta
    }

    fun toDisplay(source: Int): Int = when {
        source < start -> source
        source < end -> start
        else -> source + delta
    }
}

/** Palavra com a cor do estilo (verde), aplicada sobre o texto do bloco já anotado. Só cor, fundo e sublinhado: nada que mude a largura da palavra, para tocar não refazer as linhas (nem as páginas). */
internal fun AnnotatedString.withWordStyle(note: WordNote, green: Color, tint: Color): AnnotatedString {
    val len = length
    val s = note.start.coerceIn(0, len)
    val e = note.end.coerceIn(s, len)
    if (e <= s) return this
    return buildAnnotatedString {
        append(this@withWordStyle)
        val span = when (note.style) {
            TranslationStyle.Popover -> SpanStyle(color = green, background = tint)
            TranslationStyle.Highlight -> SpanStyle(color = green, background = tint)
            TranslationStyle.Underline -> SpanStyle(color = green, textDecoration = TextDecoration.Underline)
            TranslationStyle.Replace -> return@buildAnnotatedString
        }
        addStyle(span, s, e)
    }
}

/** Estilo Substituir: a palavra sai e entra a tradução no mesmo lugar, e o mapa permite tocar com os offsets certos. */
internal fun AnnotatedString.replacingWord(note: WordNote, green: Color, tint: Color): Pair<AnnotatedString, DisplayMap> {
    val len = length
    val s = note.start.coerceIn(0, len)
    val e = note.end.coerceIn(s, len)
    val out = buildAnnotatedString {
        append(subSequence(0, s))
        pushStyle(SpanStyle(color = green, fontWeight = FontWeight.SemiBold, background = tint))
        append(note.text)
        pop()
        append(subSequence(e, len))
    }
    return out to DisplayMap(s, e, note.text.length)
}
