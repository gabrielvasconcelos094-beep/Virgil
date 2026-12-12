package app.virgil.feature.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import app.virgil.core.model.TranslationStyle
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WordNoteTest {
    private val source = "Mr. Bennet replied that he had not."
    private val start = source.indexOf("replied")
    private val end = start + "replied".length

    private fun note(text: String, style: TranslationStyle = TranslationStyle.Replace) = WordNote(0, start, end, text, style)

    @Test fun substituirTrocaAPalavraEMapeiaOsToquesDeVolta() {
        val (shown, map) = AnnotatedString(source).replacingWord(note("respondeu"), Color.Green, Color.Yellow)
        assertThat(shown.text).isEqualTo("Mr. Bennet respondeu that he had not.")
        // antes da palavra: igual; dentro da tradução: a própria palavra; depois: deslocado pela diferença de tamanho
        assertThat(map.toSource(shown.text.indexOf("Bennet"))).isEqualTo(source.indexOf("Bennet"))
        assertThat(map.toSource(shown.text.indexOf("respondeu") + 4)).isEqualTo(start)
        for (w in listOf("that", "he", "had", "not")) {
            assertThat(map.toSource(shown.text.indexOf(w))).isEqualTo(source.indexOf(w))
            assertThat(map.toDisplay(source.indexOf(w))).isEqualTo(shown.text.indexOf(w))
        }
    }

    @Test fun substituirComTraducaoMaisCurtaTambemMapeia() {
        val (shown, map) = AnnotatedString(source).replacingWord(note("sim"), Color.Green, Color.Yellow)
        assertThat(shown.text).isEqualTo("Mr. Bennet sim that he had not.")
        for (w in listOf("that", "he", "had", "not")) assertThat(map.toSource(shown.text.indexOf(w))).isEqualTo(source.indexOf(w))
    }

    @Test fun substituirPreservaOsEstilosDoRestoDoTexto() {
        val styled = androidx.compose.ui.text.buildAnnotatedString {
            append(source)
            addStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic), source.indexOf("not"), source.indexOf("not") + 3)
        }
        val (shown, _) = styled.replacingWord(note("respondeu"), Color.Green, Color.Yellow)
        val italic = shown.spanStyles.first { it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic }
        assertThat(shown.text.substring(italic.start, italic.end)).isEqualTo("not")
    }

    @Test fun glossCurtoPegaOPrimeiroSentido() {
        assertThat(shortGloss("cobriu; cobrir; tampar")).isEqualTo("cobriu")
        assertThat(shortGloss("respondeu")).isEqualTo("respondeu")
        assertThat(shortGloss("cobrir (algo) com um pano")).isEqualTo("cobrir com um pano")
        assertThat(shortGloss("uma tradução extremamente longa que não cabe sobre a palavra", 20)).hasLength(20)
        assertThat(shortGloss("   ")).isEmpty()
    }

    @Test fun estilosColoremAPalavraSelecionada() {
        for (st in listOf(TranslationStyle.Popover, TranslationStyle.Highlight, TranslationStyle.Underline)) {
            val out = AnnotatedString(source).withWordStyle(note("respondeu", st), Color.Green, Color.Yellow)
            assertThat(out.text).isEqualTo(source) // esses estilos não mudam o texto nem o layout
            val span = out.spanStyles.single()
            assertThat(source.substring(span.start, span.end)).isEqualTo("replied")
        }
    }

    private fun lookup(t: TranslationUi) = LookupUi(
        TextSelection(0, start, end, app.virgil.core.model.SelectionKind.Word), "replied", source, t, saved = false,
    )

    /** O balão sobre a palavra só mostra a tradução da IA no contexto; texto de verbete (classe gramatical etc.) nunca. */
    @Test fun balaoSoUsaATraducaoDaIa() {
        assertThat(wordNote(lookup(TranslationUi.Ready("respondeu", false)), TranslationStyle.Popover)?.text).isEqualTo("respondeu")
        for (t in listOf(TranslationUi.Skipped, TranslationUi.NoModel, TranslationUi.Working)) {
            assertThat(wordNote(lookup(t), TranslationStyle.Popover)).isNull()
        }
    }
}
