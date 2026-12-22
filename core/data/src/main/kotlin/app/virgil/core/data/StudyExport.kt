package app.virgil.core.data

import app.virgil.core.model.VocabularyEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Arquivos que o leitor leva para outros programas. Só texto: nada sai do aparelho sem ele escolher onde salvar. */
object StudyExport {
    /**
     * Planilha: separada por ponto e vírgula e com marca de UTF-8, que é como o Excel em português abre sem perder acentos.
     * O Google Planilhas e o LibreOffice reconhecem o separador sozinhos.
     */
    fun csv(entries: List<VocabularyEntry>): String = buildString {
        append('\uFEFF')
        row(listOf("Palavra", "Tradução", "Idioma", "Frase", "Tradução da frase", "Livro", "Capítulo", "Observações", "Situação", "Data"))
        entries.forEach { e ->
            row(listOf(e.term, e.translation, e.language.displayNamePt, e.contextSentence, e.contextTranslation, e.bookTitle, e.chapterIndex?.let { "${it + 1}" }, e.note, e.state.labelPt, date(e.createdAt)))
        }
    }

    private fun StringBuilder.row(cells: List<String?>) {
        cells.joinTo(this, ";") { c -> c.orEmpty().let { if (it.any { ch -> ch == ';' || ch == '"' || ch == '\n' || ch == '\r' }) "\"" + it.replace("\"", "\"\"") + "\"" else it } }
        append("\r\n")
    }

    /**
     * Anki (Arquivo › Importar): campos separados por tabulação, com os cabeçalhos que o Anki 2.1.54+ entende.
     * Frente: palavra e frase, com a palavra em negrito. Verso: tradução, tradução da frase e origem. Etiquetas: idioma e livro.
     */
    fun anki(entries: List<VocabularyEntry>): String = buildString {
        append("#separator:tab\n#html:true\n#columns:Frente\tVerso\tEtiquetas\n#tags column:3\n")
        entries.filter { it.translation.isNotBlank() }.forEach { e ->
            val front = "<b>${html(e.term)}</b>" + (e.contextSentence?.takeIf { it.isNotBlank() && it != e.term }?.let { "<br><br>" + boldTerm(it, e.term) } ?: "")
            val back = listOfNotNull(html(e.translation), e.contextTranslation?.takeIf { it.isNotBlank() }?.let { "<i>${html(it)}</i>" }, e.note?.takeIf { it.isNotBlank() }?.let(::html), e.bookTitle?.let { "<small>${html(it)}</small>" }).joinToString("<br><br>")
            val tags = listOfNotNull("virgil", e.language.iso639, e.bookTitle?.let(::tag)).joinToString(" ")
            append(front).append('\t').append(back).append('\t').append(tags).append('\n')
        }
    }

    private fun boldTerm(sentence: String, term: String): String {
        val r = TermFinder.find(sentence, term) ?: return html(sentence)
        return html(sentence.substring(0, r.first)) + "<b>" + html(sentence.substring(r.first, r.last + 1)) + "</b>" + html(sentence.substring(r.last + 1))
    }

    private fun html(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\t", " ").replace("\r", "").replace("\n", "<br>")
    private fun tag(s: String) = s.trim().replace(Regex("\\s+"), "_")

    /** Caderno em Markdown: um título por livro, um subtítulo por capítulo, cada destaque como citação e a nota logo abaixo. */
    fun markdown(entries: List<NotebookEntry>): String = buildString {
        append("# Caderno de leitura\n")
        entries.groupBy { it.bookId }.values.forEach { book ->
            val b = book.first()
            append("\n## ").append(b.bookTitle)
            b.bookAuthor?.takeIf { it.isNotBlank() }?.let { append(" (").append(it).append(")") }
            append("\n")
            var chapter = -1
            book.forEach { h ->
                if (h.chapterIndex != chapter) { chapter = h.chapterIndex; append("\n### ").append(h.chapterTitle ?: "Capítulo ${h.chapterIndex + 1}").append("\n") }
                append("\n").append(h.text.trim().lines().joinToString("\n") { "> $it" }).append("\n")
                h.note?.let { append("\n").append(it.trim()).append("\n") }
            }
        }
    }

    fun fileName(prefix: String, extension: String, now: Long = System.currentTimeMillis()) = "$prefix-${date(now)}.$extension"
    private fun date(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(ms))
}

/** Acha a palavra na frase como palavra inteira ("art" não é parte de "party"); aceita ’ no lugar de '. */
object TermFinder {
    fun find(sentence: String, term: String): IntRange? {
        val t = norm(term.trim()); val s = norm(sentence)
        if (t.isEmpty()) return null
        var i = s.indexOf(t, ignoreCase = true)
        while (i >= 0) {
            val end = i + t.length
            if ((i == 0 || !s[i - 1].isLetterOrDigit()) && (end == s.length || !s[end].isLetterOrDigit())) return i until end
            i = s.indexOf(t, i + 1, ignoreCase = true)
        }
        return null
    }

    private fun norm(s: String) = s.replace('’', '\'')
}
