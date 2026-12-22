package app.virgil.engine.books.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Lugar no livro: capítulo e offset no texto do capítulo. */
data class BookPlace(val chapterIndex: Int, val offset: Int)

/**
 * De que arquivo do EPUB veio cada capítulo, para resolver os links internos (notas, remissões).
 * As âncoras dentro de cada arquivo já estão em [ChapterDoc.anchors].
 */
@Serializable
data class BookLinks(
    /** Arquivo de origem de cada capítulo, na ordem. */
    @SerialName("c") val chapterFiles: List<String> = emptyList(),
    /** Arquivo → capítulo, inclusive as páginas sem texto (que levam ao capítulo seguinte). */
    @SerialName("f") val files: Map<String, Int> = emptyMap(),
)

/** Trecho de um link interno no texto de um bloco. [note] = é a chamada de uma nota ("1", "*", "[3]"), não um link de navegação. */
data class LinkSpan(val start: Int, val end: Int, val href: String, val note: Boolean)

private val NoteMark = Regex("""^[\[(]?(\d{1,4}|[ivxlc]{1,6}|[*†‡§¶]{1,4}|[a-z])[\])]?\.?$""", RegexOption.IGNORE_CASE)

/** Links internos do bloco (os externos, para sites, não levam a lugar nenhum num leitor offline). */
fun Block.internalLinks(): List<LinkSpan> = spans.filter { it.style == SpanStyle.Link && it.href != null && !it.href.contains(':') }.map { sp ->
    val s = sp.start.coerceIn(0, text.length)
    val e = sp.end.coerceIn(s, text.length)
    val label = text.substring(s, e).trim()
    // a chamada de nota está depois do texto a que se refere; o mesmo número no começo do parágrafo é a volta da nota para o texto
    LinkSpan(s, e, sp.href!!, note = s > 0 && NoteMark.matches(label))
}

/**
 * Link sob o toque em [offset]. A chamada de uma nota é um algarismo pequeno: um toque ao lado dela, fora de uma palavra, também vale.
 */
fun Block.linkAt(offset: Int): LinkSpan? {
    val links = internalLinks()
    links.firstOrNull { offset >= it.start && offset < it.end }?.let { return it }
    if (text.getOrNull(offset)?.isLetterOrDigit() == true) return null
    return links.firstOrNull { it.note && offset >= it.start - 2 && offset <= it.end + 1 }
}

/**
 * O texto do bloco para segmentar, consultar e ler em voz alta: as chamadas de nota viram espaços, com o mesmo comprimento, então os
 * offsets valem nos dois. Sem isto "flowers¹" seria a palavra "flowers1", "herself.¹ For" uma frase só, e a voz leria "um".
 */
val Block.readable: String
    get() {
        if (spans.none { it.style == SpanStyle.Link }) return text
        val marks = internalLinks().filter { it.note }
        if (marks.isEmpty()) return text
        val c = text.toCharArray()
        marks.forEach { m -> for (i in m.start until m.end) c[i] = ' ' }
        return String(c)
    }

/**
 * Texto de [start, end) sem as chamadas de nota ("herself.1" → "herself."): é o que vai para a tradução, para a voz e para o
 * vocabulário. Sem chamadas no trecho, devolve o próprio trecho.
 */
fun Block.textWithoutNoteMarks(start: Int = 0, end: Int = text.length): String {
    val s = start.coerceIn(0, text.length)
    val e = end.coerceIn(s, text.length)
    if (spans.none { it.style == SpanStyle.Link }) return text.substring(s, e)
    val marks = internalLinks().filter { it.note && it.start < e && it.end > s }
    if (marks.isEmpty()) return text.substring(s, e)
    val sb = StringBuilder(e - s)
    var i = s
    marks.sortedBy { it.start }.forEach { m ->
        if (m.start > i) sb.append(text, i, m.start)
        i = maxOf(i, minOf(m.end, e))
    }
    if (i < e) sb.append(text, i, e)
    return sb.toString()
}
