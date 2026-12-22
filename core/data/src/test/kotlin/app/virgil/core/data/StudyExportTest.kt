package app.virgil.core.data

import app.virgil.core.model.HighlightColor
import app.virgil.core.model.Language
import app.virgil.core.model.LearningState
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.VocabularyEntry
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StudyExportTest {
    private fun entry(term: String, translation: String, sentence: String?, note: String? = null) = VocabularyEntry(
        1, term, null, Language.EN_GB, SelectionKind.Word, translation, sentence, null, 1, "Mrs Dalloway", 2, 0, 1, LearningState.New, note,
    )

    @Test fun `planilha escapa aspas separador e quebra de linha`() {
        val csv = StudyExport.csv(listOf(entry("hush", "silêncio; calma", "“A \"hush\"”,\nshe said.")))
        assertThat(csv).startsWith("\uFEFFPalavra;Tradução;")
        assertThat(csv).contains("hush;\"silêncio; calma\";")
        assertThat(csv).contains(";\"“A \"\"hush\"\"”,\nshe said.\";")
        assertThat(csv).contains(";Mrs Dalloway;3;")
    }

    @Test fun `anki tem um cartao por linha com a palavra em negrito e sem html do texto`() {
        val out = StudyExport.anki(listOf(entry("art", "arte", "The party <of> art\tand\nlife."), entry("vazia", "", null)))
        val lines = out.trimEnd().lines()
        assertThat(lines.take(4)).containsExactly("#separator:tab", "#html:true", "#columns:Frente\tVerso\tEtiquetas", "#tags column:3").inOrder()
        assertThat(lines).hasSize(5)                                  // sem tradução não vira cartão
        val f = lines[4].split("\t")
        assertThat(f).hasSize(3)
        assertThat(f[0]).isEqualTo("<b>art</b><br><br>The party &lt;of&gt; <b>art</b> and<br>life.")
        assertThat(f[1]).isEqualTo("arte<br><br><small>Mrs Dalloway</small>")
        assertThat(f[2]).isEqualTo("virgil en Mrs_Dalloway")
    }

    @Test fun `palavra e achada inteira na frase`() {
        fun f(s: String, t: String) = TermFinder.find(s, t)?.let { s.substring(it.first, it.last + 1) to it.first }
        assertThat(f("The party of art.", "art")).isEqualTo("art" to 13)
        assertThat(f("Scarcely a word", "scarcely")).isEqualTo("Scarcely" to 0)
        assertThat(f("I can’t go", "can't")).isEqualTo("can’t" to 2)
        assertThat(f("The party", "art")).isNull()
    }

    @Test fun `caderno agrupa por livro e capitulo`() {
        fun h(id: Long, book: Long, title: String, chapter: Int, text: String, note: String?) =
            NotebookEntry(id, book, title, "Autora", chapter, if (chapter == 0) "The Harbour" else null, 0, text, note, HighlightColor.Rose, 0)
        val md = StudyExport.markdown(listOf(h(1, 1, "A", 0, "um\ndois", "nota"), h(2, 1, "A", 0, "três", null), h(3, 1, "A", 4, "quatro", null), h(4, 2, "B", 0, "cinco", null)))
        assertThat(md).isEqualTo(
            "# Caderno de leitura\n\n## A (Autora)\n\n### The Harbour\n\n> um\n> dois\n\nnota\n\n> três\n\n### Capítulo 5\n\n> quatro\n\n## B (Autora)\n\n### The Harbour\n\n> cinco\n",
        )
    }
}
