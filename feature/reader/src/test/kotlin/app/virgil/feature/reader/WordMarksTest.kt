package app.virgil.feature.reader

import androidx.compose.ui.graphics.Color
import app.virgil.core.model.Language
import app.virgil.core.model.MarkKind
import app.virgil.core.data.termKey
import app.virgil.core.text.TextSegmenter
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WordMarksTest {
    private val paint = MarkPaint(Color.Yellow, Color.Green)

    private fun words(lang: Language, vararg marks: Pair<String, MarkKind>) =
        MarkedWords(mapOf(*marks), TextSegmenter(lang), paint)

    private fun texts(text: String, w: MarkedWords) = markedRanges(text, w).map { (r, k) -> text.substring(r.first, r.last + 1) to k }

    @Test fun realcaPalavrasPelaChaveNormalizada() {
        val text = "Mr. Bennet replied; “Bennet,” she said."
        val got = texts(text, words(Language.EN_GB, "bennet" to MarkKind.Meaning))
        assertThat(got).containsExactly("Bennet" to MarkKind.Meaning, "Bennet" to MarkKind.Meaning)
    }

    @Test fun francesCortaElisaoComoOToque() {
        // "l'amour": o toque separa "l'" de "amour"; marcar "amour" não pode pintar o "l'".
        val text = "Il parle de l’amour et de l'amour."
        val w = words(Language.FR, "amour" to MarkKind.Pronunciation)
        val ranges = markedRanges(text, w)
        assertThat(ranges.map { text.substring(it.first.first, it.first.last + 1) }).containsExactly("amour", "amour")
        // cada faixa realçada coincide exatamente com a palavra que o toque escolheria em qualquer um dos seus caracteres
        val seg = TextSegmenter(Language.FR)
        for ((r, _) in ranges) for (o in r) assertThat(seg.wordAt(text, o)).isEqualTo(r)
    }

    @Test fun contracoesInglesasFicamInteiras() {
        val text = "They don’t know."
        val got = texts(text, words(Language.EN_GB, "don't" to MarkKind.Meaning))
        assertThat(got).containsExactly("don’t" to MarkKind.Meaning)
    }

    @Test fun semMarcasNaoHaFaixas() {
        assertThat(markedRanges("Nada aqui.", words(Language.EN_GB))).isEmpty()
    }

    @Test fun todaFaixaCoincideComOToqueEmQualquerIdioma() {
        val samples = mapOf(
            Language.IT to "L'amore dell'anima, un'ora.",
            Language.DE to "Der Mann sagte: „Guten Tag!“",
            Language.ES to "¿Cómo estás? Está bien.",
        )
        for ((lang, text) in samples) {
            val seg = TextSegmenter(lang)
            val all = seg.words(text).associate { text.substring(it.first, it.last + 1).lowercase().let(::termKey) to MarkKind.Meaning }
            for ((r, _) in markedRanges(text, MarkedWords(all, seg, paint))) for (o in r) assertThat(seg.wordAt(text, o)).isEqualTo(r)
        }
    }
}
