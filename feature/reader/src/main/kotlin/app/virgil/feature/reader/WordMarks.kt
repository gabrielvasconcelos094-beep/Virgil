package app.virgil.feature.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import app.virgil.core.data.termKey
import app.virgil.core.designsystem.theme.VirgilColors
import app.virgil.core.model.MarkKind
import app.virgil.core.text.TextSegmenter

/** Cores do realce das palavras marcadas (vêm da paleta; nos dois temas o texto mantém contraste acima de 4,5:1). */
data class MarkPaint(val meaning: Color, val pronunciation: Color) {
    companion object {
        fun of(c: VirgilColors) = MarkPaint(c.markMeaning, c.markPronunciation)
    }
}

/** Marcas do idioma do livro + o segmentador que decide onde cada palavra começa e termina (o mesmo do toque). */
class MarkedWords(val marks: Map<String, MarkKind>, val segmenter: TextSegmenter, val paint: MarkPaint)

/**
 * Faixas realçadas de [text]: cada palavra cuja chave ([termKey]) está em [marks]. Usa [TextSegmenter.words],
 * que corta apóstrofos como o toque faz (em francês "l'amour" vira "l'" + "amour"; marcar "amour" não pinta o "l'").
 */
internal fun markedRanges(text: String, words: MarkedWords): List<Pair<IntRange, MarkKind>> {
    if (words.marks.isEmpty() || text.isEmpty()) return emptyList()
    val out = ArrayList<Pair<IntRange, MarkKind>>()
    for (r in words.segmenter.words(text)) {
        val kind = words.marks[termKey(text.substring(r.first, r.last + 1))] ?: continue
        out += r to kind
    }
    return out
}

/** Aplica o realce: mel preenchido = não sei o significado; sálvia com sublinhado = não sei a pronúncia. */
internal fun AnnotatedString.Builder.applyMarks(text: String, words: MarkedWords?) {
    if (words == null) return
    for ((r, kind) in markedRanges(text, words)) {
        val style = when (kind) {
            MarkKind.Meaning -> SpanStyle(background = words.paint.meaning)
            MarkKind.Pronunciation -> SpanStyle(background = words.paint.pronunciation, textDecoration = TextDecoration.Underline)
            // ambos: o preenchimento do significado com o sublinhado da pronúncia (a cor sozinha não diferencia)
            MarkKind.Both -> SpanStyle(background = words.paint.meaning, textDecoration = TextDecoration.Underline)
        }
        addStyle(style, r.first, r.last + 1)
    }
}
