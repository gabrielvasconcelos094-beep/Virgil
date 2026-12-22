package app.virgil.engine.books

import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import java.text.Normalizer

/** Ocorrência no texto: onde está (offsets do capítulo) e o trecho em volta, com a posição do achado dentro dele. */
data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String?,
    val start: Int,
    val end: Int,
    val snippet: String,
    val matchStart: Int,
    val matchEnd: Int,
)

/**
 * Texto preparado para busca: minúsculas, sem acentos, aspas e apóstrofos unificados, ligaduras abertas (œ → oe, ß → ss) e sem hifens
 * invisíveis. [map] leva cada caractere preparado ao caractere original, então o achado volta com os offsets certos.
 */
class FoldedText private constructor(val text: String, private val map: IntArray) {
    fun toSource(i: Int): Int = map[i.coerceIn(0, map.lastIndex)]

    companion object {
        fun of(raw: String): FoldedText {
            val sb = StringBuilder(raw.length + 8)
            var map = IntArray(raw.length + 16)
            fun put(c: Char, at: Int) {
                if (sb.length + 1 >= map.size) map = map.copyOf(map.size * 2)
                map[sb.length] = at
                sb.append(c)
            }
            raw.forEachIndexed { i, ch ->
                when (ch) {
                    '\u00AD', '\u200B', '\u2060' -> Unit
                    '’', '‘', 'ʼ', '`' -> put('\'', i)
                    '“', '”', '„', '«', '»' -> put('"', i)
                    '–', '—', '‑' -> put('-', i)
                    'œ', 'Œ' -> { put('o', i); put('e', i) }
                    'æ', 'Æ' -> { put('a', i); put('e', i) }
                    'ß', 'ẞ' -> { put('s', i); put('s', i) }
                    else -> when {
                        ch.isWhitespace() -> put(' ', i)
                        ch.code < 128 -> put(ch.lowercaseChar(), i)
                        Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                        else -> put(Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)[0].lowercaseChar(), i)
                    }
                }
            }
            map[sb.length] = raw.length
            return FoldedText(sb.toString(), map.copyOf(sb.length + 1))
        }
    }
}

/** Busca de uma palavra ou frase no texto de um capítulo, sem diferenciar maiúsculas nem acentos. */
object BookSearch {
    const val MAX_HITS = 300
    const val MIN_QUERY = 2
    private const val AROUND = 60

    fun fold(query: String): String = FoldedText.of(query).text.trim().replace(Regex(" +"), " ")

    /** Ocorrências no capítulo, no máximo [limit]. [folded] é a consulta já preparada por [fold]. */
    fun inChapter(doc: ChapterDoc, title: String?, folded: String, limit: Int = MAX_HITS): List<SearchHit> {
        if (folded.length < MIN_QUERY) return emptyList()
        val out = ArrayList<SearchHit>()
        for (b in doc.blocks) {
            if (b.type == BlockType.Image || b.type == BlockType.Separator || b.text.length < folded.length / 2) continue
            val f = FoldedText.of(b.text)
            var from = 0
            while (true) {
                val at = f.text.indexOf(folded, from)
                if (at < 0) break
                val s = f.toSource(at)
                val e = f.toSource(at + folded.length - 1) + 1
                out += hit(doc.index, title, b.start, b.text, s, e)
                if (out.size >= limit) return out
                from = at + folded.length
            }
        }
        return out
    }

    private fun hit(chapter: Int, title: String?, blockStart: Int, text: String, s: Int, e: Int): SearchHit {
        // o trecho começa e termina entre palavras
        var a = (s - AROUND).coerceAtLeast(0)
        if (a > 0) { while (a < s && !text[a - 1].isWhitespace()) a++ }
        var z = (e + AROUND).coerceAtMost(text.length)
        if (z < text.length) { while (z > e && !text[z].isWhitespace()) z-- }
        val lead = if (a > 0) "…" else ""
        val snippet = lead + text.substring(a, z).replace('\n', ' ') + if (z < text.length) "…" else ""
        return SearchHit(chapter, title, blockStart + s, blockStart + e, snippet, lead.length + (s - a), lead.length + (e - a))
    }
}
