package app.virgil.feature.reader

import app.virgil.core.database.entity.HighlightEntity
import app.virgil.core.model.HighlightColor
import app.virgil.engine.books.SearchHit
import app.virgil.engine.books.model.BookPlace
import app.virgil.engine.books.model.ChapterDoc

/**
 * Quanto texto foi lido em sequência na sessão, em caracteres do livro. Saltos (sumário, busca, marcador, nota) recomeçam a conta do
 * lugar novo, e a posição em que o livro abriu não entra: só o que passou pela tela em ordem.
 */
internal class PaceMeter {
    private var from = -1L
    private var max = -1L
    private var done = 0L

    val total: Long get() = done + if (from >= 0) (max - from).coerceAtLeast(0) else 0

    /** Nova sessão: zera tudo; a primeira posição informada vira o começo. */
    fun reset() { from = -1; max = -1; done = 0 }

    /** Salto: o que já foi lido fica; a próxima posição é um novo começo. */
    fun jump() { done = total; from = -1; max = -1 }

    fun at(position: Long) {
        if (from >= 0 && position - max > MAX_STEP) jump()
        if (from < 0) { from = position; max = position } else if (position > max) max = position
    }

    private companion object {
        /** Avanço maior que este entre duas posições seguidas não é leitura (umas cinco telas de uma vez): vale como salto. */
        const val MAX_STEP = 6_000L
    }
}

/** Nota de rodapé aberta por um toque na sua chamada. [text] nulo = ainda carregando. */
data class FootnoteUi(val mark: String, val text: String?, val place: BookPlace, val token: Long = System.nanoTime())

/** Lugar de onde o leitor saltou, para poder voltar. */
data class ReturnPoint(val place: BookPlace, val progress: Float)

data class SearchUi(
    val query: String = "",
    val hits: List<SearchHit> = emptyList(),
    val running: Boolean = false,
    val fraction: Float = 0f,
    val limited: Boolean = false,
    /** Ocorrência mostrada no texto agora (índice em [hits]). */
    val current: Int? = null,
)

/** Trecho pintado no texto de um bloco: um destaque do leitor ou, com [color] nulo, o achado da busca. */
data class Passage(val start: Int, val end: Int, val color: HighlightColor?)

/** Destaques e achado da busca de um capítulo, por índice de bloco e com offsets do bloco. */
internal fun passagesByBlock(doc: ChapterDoc?, chapterIndex: Int, highlights: List<HighlightEntity>, hit: SearchHit?): Map<Int, List<Passage>> {
    if (doc == null) return emptyMap()
    val out = HashMap<Int, MutableList<Passage>>()
    fun add(start: Int, end: Int, color: HighlightColor?) {
        var i = doc.blockIndexAt(start)
        while (i < doc.blocks.size && doc.blocks[i].start < end) {
            val b = doc.blocks[i]
            val s = (start - b.start).coerceIn(0, b.text.length)
            val e = (end - b.start).coerceIn(s, b.text.length)
            if (e > s) out.getOrPut(i) { ArrayList() } += Passage(s, e, color)
            i++
        }
    }
    highlights.forEach { h -> if (h.chapterIndex == chapterIndex) add(h.startOffset, h.endOffset, HighlightColor.of(h.color)) }
    if (hit != null && hit.chapterIndex == chapterIndex) add(hit.start, hit.end, null)
    return out
}

/** Destaque que contém o trecho [start, end) do capítulo (o menor, se houver mais de um). */
internal fun highlightCovering(highlights: List<HighlightEntity>, chapterIndex: Int, start: Int, end: Int): HighlightEntity? =
    highlights.filter { it.chapterIndex == chapterIndex && it.startOffset <= start && it.endOffset >= end }.minByOrNull { it.endOffset - it.startOffset }

/** Distância, em caracteres, a partir da qual ir para outro ponto do mesmo capítulo é um salto (umas duas telas). */
internal const val JUMP_CHARS = 1_500

/** Depois de ler este tanto no lugar novo, o "voltar" some sozinho: o leitor decidiu ficar. */
internal const val RETURN_EXPIRES_CHARS = 4_000
