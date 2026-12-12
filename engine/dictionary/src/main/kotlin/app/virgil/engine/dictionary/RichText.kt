package app.virgil.engine.dictionary

/** Texto com estilos simples, extraído do HTML do verbete (sem depender de Compose). */
data class RichText(val text: String, val spans: List<Span>) {
    /** [Lang]: trecho marcado com `lang="…"` pelo dicionário (as traduções, quando o dicionário as marca). */
    enum class Style { Bold, Italic, Link, Lang }
    /** [target] só vale para Link: posição do verbete referenciado. */
    data class Span(val start: Int, val end: Int, val style: Style, val target: Long? = null)

    companion object { val Empty = RichText("", emptyList()) }
}

/**
 * Converte o HTML de um verbete Kindle em [RichText]. Só entende o que os dicionários usam
 * (b, i, a, br, div, p, span); cores, fontes e imagens são descartadas de propósito.
 */
object EntryHtml {
    private val BLOCK = setOf("div", "p", "br", "h1", "h2", "h3", "li", "tr", "ul", "ol", "mbp:pagebreak")

    fun parse(html: String): RichText {
        val sb = StringBuilder()
        val spans = ArrayList<RichText.Span>()
        val open = ArrayList<Triple<String, Int, Long?>>()   // (tag, início, destino)
        var i = 0
        fun newline() {
            if (sb.isNotEmpty() && sb.last() != '\n') {
                while (sb.isNotEmpty() && sb.last() == ' ') sb.setLength(sb.length - 1)
                sb.append('\n')
            }
        }
        while (i < html.length) {
            val c = html[i]
            if (c == '<') {
                val end = html.indexOf('>', i)
                if (end < 0) break
                val raw = html.substring(i + 1, end)
                i = end + 1
                if (raw.startsWith("!") || raw.startsWith("?")) continue
                val closing = raw.startsWith("/")
                val body = raw.trimStart('/').trimEnd('/').trim()
                val name = body.takeWhile { !it.isWhitespace() }.lowercase()
                if (name in BLOCK) { newline(); if (!closing) continue }
                when {
                    !closing && (name == "b" || name == "strong") -> open += Triple("b", sb.length, null)
                    !closing && (name == "i" || name == "em") -> open += Triple("i", sb.length, null)
                    !closing && name == "span" && Regex("""\blang\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(body) -> open += Triple("lang", sb.length, null)
                    !closing && name == "span" -> open += Triple("span", sb.length, null)
                    closing && name == "span" -> {
                        // fecha o span mais recente (de idioma ou comum)
                        val k = open.indexOfLast { it.first == "lang" || it.first == "span" }
                        if (k >= 0) { val (tg, s0, _) = open.removeAt(k); if (tg == "lang" && sb.length > s0) spans += RichText.Span(s0, sb.length, RichText.Style.Lang) }
                    }
                    !closing && name == "a" -> open += Triple("a", sb.length, Regex("""filepos\s*=\s*"?(\d+)""", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.toLongOrNull())
                    closing && (name == "b" || name == "strong") -> close(open, "b", sb.length, spans, RichText.Style.Bold)
                    closing && (name == "i" || name == "em") -> close(open, "i", sb.length, spans, RichText.Style.Italic)
                    closing && name == "a" -> close(open, "a", sb.length, spans, RichText.Style.Link)
                }
            } else if (c == '&') {
                val semi = html.indexOf(';', i)
                if (semi in i + 2..i + 10) {
                    val ent = decodeEntity(html.substring(i + 1, semi))
                    if (ent != null) { appendText(sb, ent); i = semi + 1; continue }
                }
                appendText(sb, "&"); i++
            } else {
                val next = html.indexOf('<', i).let { if (it < 0) html.length else it }
                val amp = html.indexOf('&', i).let { if (it < 0) html.length else it }
                val stop = minOf(next, amp).coerceAtLeast(i + 1)
                appendText(sb, html.substring(i, stop))
                i = stop
            }
        }
        // fecha o que ficou aberto e apara o fim
        for ((tag, s, t) in open.reversed()) if (tag != "span" && sb.length > s) spans += RichText.Span(s, sb.length, styleOf(tag), t)
        var endLen = sb.length
        while (endLen > 0 && sb[endLen - 1].isWhitespace()) endLen--
        var startCut = 0
        while (startCut < endLen && sb[startCut].isWhitespace()) startCut++
        val text = sb.substring(startCut, endLen)
        val fixed = spans.mapNotNull { sp ->
            val s = (sp.start - startCut).coerceIn(0, text.length); val e = (sp.end - startCut).coerceIn(0, text.length)
            if (e > s) sp.copy(start = s, end = e) else null
        }
        return RichText(text, fixed)
    }

    private fun styleOf(tag: String) = when (tag) { "b" -> RichText.Style.Bold; "i" -> RichText.Style.Italic; "lang" -> RichText.Style.Lang; else -> RichText.Style.Link }

    private fun close(open: ArrayList<Triple<String, Int, Long?>>, tag: String, end: Int, spans: MutableList<RichText.Span>, style: RichText.Style) {
        val k = open.indexOfLast { it.first == tag }
        if (k < 0) return
        val (_, s, t) = open.removeAt(k)
        if (end > s) spans += RichText.Span(s, end, style, t)
    }

    /** Colapsa espaços como o HTML faz (sem criar espaço duplo nem espaço no início de linha). */
    private fun appendText(sb: StringBuilder, s: String) {
        for (ch in s) {
            if (ch == '\n' || ch == '\r' || ch == '\t' || ch == ' ') {
                if (sb.isNotEmpty() && sb.last() != ' ' && sb.last() != '\n') sb.append(' ')
            } else sb.append(ch)
        }
    }

    private fun decodeEntity(e: String): String? = when {
        e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"; e == "nbsp" -> " "
        e == "mdash" -> "—"; e == "ndash" -> "–"; e == "hellip" -> "…"
        e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
        e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
        else -> null
    }
}
