package app.virgil.engine.audio

import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.readable
import app.virgil.engine.tts.SpeechBlock

/** Quais blocos de um capítulo são lidos em voz alta (a mesma regra vale para o áudio gerado e para a leitura ao vivo). */
object SpokenBlocks {
    private val SPOKEN = setOf(BlockType.Heading, BlockType.Paragraph, BlockType.Quote, BlockType.Verse, BlockType.ListItem)

    /** Blocos falados, com o índice do bloco no capítulo. */
    fun of(doc: ChapterDoc, fromBlock: Int = 0): List<SpeechBlock> =
        doc.blocks.withIndex().filter { (i, b) -> i >= fromBlock && b.type in SPOKEN && b.text.isNotBlank() }.map { (i, b) -> SpeechBlock(i, b.readable) }
}
