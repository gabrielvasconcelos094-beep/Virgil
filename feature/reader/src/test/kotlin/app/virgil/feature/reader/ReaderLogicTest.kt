package app.virgil.feature.reader

import app.virgil.core.database.entity.HighlightEntity
import app.virgil.core.model.HighlightColor
import app.virgil.core.model.Language
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.analysis.FrequencyList
import app.virgil.engine.books.SearchHit
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReaderLogicTest {
    @Test fun `ritmo soma so o que foi lido em sequencia`() {
        val p = PaceMeter()
        assertThat(p.total).isEqualTo(0)
        p.at(50_000); p.at(50_400); p.at(50_300); p.at(51_000)
        assertThat(p.total).isEqualTo(1_000)                // abrir no meio não conta, voltar um pouco não desconta
        p.jump(); p.at(200_000); p.at(200_500)
        assertThat(p.total).isEqualTo(1_500)
        p.at(400_000); p.at(400_100)                        // salto que ninguém avisou
        assertThat(p.total).isEqualTo(1_600)
        p.reset()
        assertThat(p.total).isEqualTo(0)
    }

    private val doc = ChapterDoc(2, null, listOf(Block(BlockType.Paragraph, 0, "Primeiro parágrafo."), Block(BlockType.Paragraph, 20, "Segundo parágrafo.")))
    private fun h(id: Long, start: Int, end: Int, chapter: Int = 2) = HighlightEntity(id, 1, chapter, start, end, "", null, "Blue", 0, 0)

    @Test fun `destaque que atravessa paragrafos e pintado em cada um`() {
        val m = passagesByBlock(doc, 2, listOf(h(1, 9, 27), h(2, 0, 5, chapter = 1)), SearchHit(2, null, 28, 37, "", 0, 0))
        assertThat(m[0]).containsExactly(Passage(9, 19, HighlightColor.Blue))
        assertThat(m[1]).containsExactly(Passage(0, 7, HighlightColor.Blue), Passage(8, 17, null))
    }

    @Test fun `destaque que cobre a selecao e o menor deles`() {
        val all = listOf(h(1, 0, 100), h(2, 10, 30), h(3, 12, 14))
        assertThat(highlightCovering(all, 2, 11, 20)!!.id).isEqualTo(2)
        assertThat(highlightCovering(all, 2, 90, 120)).isNull()
        assertThat(highlightCovering(all, 0, 11, 20)).isNull()
    }

    @Test fun `palavras do capitulo deixam de fora comuns nomes e numeros`() {
        val d = ChapterDoc(0, null, listOf(
            Block(BlockType.Heading, 0, "Perfunctory"),
            Block(BlockType.Paragraph, 12, "Netherfield was a perfunctory house in 1812. The Perfunctory look of Netherfield was lugubrious."),
        ))
        val words = ChapterVocabulary.candidates(d, Language.EN_GB, TextSegmenter(Language.EN_GB), FrequencyList.load(Language.EN_GB))
        assertThat(words.map { it.key }).containsExactly("perfunctory", "lugubrious").inOrder()
        assertThat(words[0].count).isEqualTo(2)
        assertThat(words[0].offset).isEqualTo(12 + 18)
        assertThat(words[0].sentence).isEqualTo("Netherfield was a perfunctory house in 1812.")
    }
}
