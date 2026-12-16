package app.virgil.engine.dictionary

import java.text.Normalizer

/** Uma tradução da palavra dentro do verbete: o trecho [start, end) do texto, sem exemplos nem rótulos. */
data class Gloss(val start: Int, val end: Int, val text: String, val pos: String?)

/** As traduções de uma classe gramatical, sem repetição, para a linha de resumo do cartão. */
data class PosSummary(val pos: String?, val glosses: List<Gloss>)

/**
 * O verbete em duas versões: a completa e a compacta (sem exemplos nem expressões). Em ambas, [rich] traz os estilos
 * [RichText.Style.Gloss] (a tradução) e [RichText.Style.Example] (exemplos, expressões e tudo o que vem depois do primeiro exemplo).
 */
class EntryView(val rich: RichText, val glosses: List<Gloss>)

class EntryDigest(val full: EntryView, val compact: EntryView, val summary: List<PosSummary>, val examplesHidden: Boolean) {
    /** Há traduções reconhecidas? Sem elas (ex.: dicionário só de definições) o cartão mostra o verbete como veio. */
    val hasGlosses: Boolean get() = full.glosses.isNotEmpty()
}

/**
 * Descobre, num verbete de dicionário bilíngue, quais trechos são a tradução da palavra e quais são exemplos e expressões.
 * Roda na hora da consulta, sobre o texto já lido: dicionários já importados passam a ter o destaque sem importar de novo.
 *
 * Os dicionários da Porto Editora seguem a mesma forma: classes gramaticais depois de "■", sentidos numerados, exemplos e
 * expressões depois de "♦". Dois perfis, conforme a marcação do dicionário:
 *  - **Marcado**: as traduções vêm em trechos de idioma (`lang="pt"`). Entra aí o inglês, o francês e o espanhol.
 *    O exemplo começa num trecho em itálico que termina em ":".
 *  - **Sem marcas** (alemão): a tradução é o texto simples entre vírgulas e ponto e vírgula; o exemplo é um trecho em negrito e
 *    itálico, seguido da sua tradução.
 * Dicionário de definições (mesmo idioma de entrada e saída) não passa por aqui.
 */
object EntryAnalyzer {
    private val numberStart = Regex("""^\d+\s""")

    fun analyze(rt: RichText, translating: Boolean, targetKnown: Boolean = true): EntryDigest? {
        if (!translating || rt.text.isBlank()) return null
        val marked = rt.spans.any { it.style == RichText.Style.Lang }
        if (!marked && !targetKnown) return null
        val glosses = ArrayList<Gloss>()
        val examples = ArrayList<IntRange>()           // [início, fim) como IntRange(início, fim - 1)
        var pos: String? = null
        var inIdioms = false
        var lineStart = 0
        val text = rt.text
        while (lineStart <= text.length) {
            val nl = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            val lineEnd = nl
            val raw = text.substring(lineStart, lineEnd)
            val lead = raw.length - raw.trimStart().length
            val trimmed = raw.trim()
            val first = lineStart + lead
            if (trimmed.isNotEmpty()) {
                when {
                    trimmed.startsWith("■") -> {
                        inIdioms = false
                        pos = firstItalic(rt, first, lineEnd)?.let { text.substring(it.start, it.end).trim() } ?: pos
                        processHead(rt, marked, first + 1, lineEnd, pos, glosses, examples)
                    }
                    trimmed.startsWith("♦") -> { inIdioms = true; examples += lineStart until lineEnd + 1 }
                    inIdioms -> examples += lineStart until lineEnd + 1
                    else -> {
                        val num = numberStart.find(trimmed)
                        val headStart = if (num != null) first + num.value.length else first
                        val header = num == null && lineStart == 0
                        if (header) pos = firstItalic(rt, first, lineEnd)?.let { text.substring(it.start, it.end).trim() } ?: pos
                        // no cabeçalho a palavra-chave (em negrito) fica de fora: o que vem depois dela é gramática, não tradução
                        processHead(rt, marked, if (header) afterHeadword(rt, first) else headStart, lineEnd, pos, glosses, examples)
                    }
                }
            }
            if (nl >= text.length) break
            lineStart = nl + 1
        }
        if (glosses.isEmpty()) return null
        val withMarks = rt.copy(
            spans = rt.spans + glosses.map { RichText.Span(it.start, it.end, RichText.Style.Gloss) } +
                examples.map { RichText.Span(it.first, minOf(it.last + 1, text.length), RichText.Style.Example) },
        )
        val full = EntryView(withMarks, glosses)
        val compact = compact(withMarks, glosses, examples)
        return EntryDigest(full, compact, summarize(glosses), examplesHidden = examples.isNotEmpty())
    }

    // ------------------------------------------------------------------ uma linha

    private fun processHead(
        rt: RichText, marked: Boolean, from: Int, lineEnd: Int, pos: String?,
        glosses: MutableList<Gloss>, examples: MutableList<IntRange>,
    ) {
        if (from >= lineEnd) return
        val exStart = exampleStart(rt, marked, from, lineEnd)
        val headEnd = exStart ?: lineEnd
        if (exStart != null) examples += exStart until lineEnd
        if (marked) {
            for (sp in rt.spans) {
                if (sp.style != RichText.Style.Lang || sp.start < from || sp.end > headEnd) continue
                if (parenDepth(rt.text, from, sp.start) > 0) continue        // complemento de regência, ex.: "(for, a)"
                trimmedGloss(rt.text, sp.start, sp.end, pos, rt.spans.filter { it.style == RichText.Style.Label })?.let { glosses += it }
            }
        } else {
            plainGlosses(rt, from, headEnd, pos, glosses)
        }
    }

    /** Onde o primeiro exemplo da linha começa (ou nulo se não há). */
    private fun exampleStart(rt: RichText, marked: Boolean, from: Int, lineEnd: Int): Int? {
        val inLine = rt.spans.filter { it.start >= from && it.end <= lineEnd }
        return if (marked) {
            inLine.filter { it.style == RichText.Style.Italic && rt.text.substring(it.start, it.end).trimEnd().endsWith(":") }.minOfOrNull { it.start }
        } else {
            // exemplo = negrito e itálico no mesmo trecho
            val bolds = inLine.filter { it.style == RichText.Style.Bold }
            inLine.filter { it.style == RichText.Style.Italic }.mapNotNull { i -> bolds.firstOrNull { b -> b.start <= i.start && b.end >= i.end }?.let { b -> minOf(b.start, i.start) } }.minOrNull()
        }
    }

    private fun firstItalic(rt: RichText, from: Int, to: Int) = rt.spans.filter { it.style == RichText.Style.Italic && it.start >= from && it.end <= to }.minByOrNull { it.start }

    private fun parenDepth(text: String, from: Int, to: Int): Int {
        var d = 0
        for (i in from until minOf(to, text.length)) when (text[i]) { '(' -> d++; ')' -> d = maxOf(0, d - 1) }
        return d
    }

    // ------------------------------------------------------------------ perfil sem marcas

    private fun plainGlosses(rt: RichText, from: Int, to: Int, pos: String?, out: MutableList<Gloss>) {
        val text = rt.text
        // pedaços entre ";" e "," fora de parênteses, colchetes, chaves e ângulos
        var depth = 0
        var segStart = from
        fun flush(end: Int) { if (end > segStart) cleanSegment(rt, segStart, end, pos)?.let { out += it } }
        val styled = rt.spans.filter { it.style == RichText.Style.Italic || it.style == RichText.Style.Label }
        for (i in from until to) {
            when (text[i]) {
                '(', '[', '{', '<' -> depth++
                ')', ']', '}', '>' -> depth = maxOf(0, depth - 1)
                // vírgula dentro de um trecho em itálico ("v.tr.,intr.") é da gramática, não separa traduções
                ';', ',' -> if (depth == 0 && styled.none { i >= it.start && i < it.end }) { flush(i); segStart = i + 1 }
            }
        }
        flush(to)
    }

    /** Fim das palavras-chave em negrito no começo da linha (pode haver mais de uma: "africano, africana"). */
    private fun afterHeadword(rt: RichText, lineFirst: Int): Int {
        var p = lineFirst
        while (true) {
            val b = rt.spans.firstOrNull { it.style == RichText.Style.Bold && it.start == p } ?: return p
            p = b.end
            while (p < rt.text.length && rt.text[p] in " ,") p++
        }
    }

    /** Tira do pedaço o que não é tradução: rótulos, parênteses, gênero e classe no começo e no fim. */
    private fun cleanSegment(rt: RichText, start: Int, end: Int, pos: String?): Gloss? {
        val text = rt.text
        var s = start; var e = end
        fun skipLead(): Boolean {
            while (s < e && text[s].isWhitespace()) s++
            if (s >= e) return false
            val c = text[s]
            if (c == '*' || c == '•' || c == '|') { s++; return true }
            val close = when (c) { '(' -> ')'; '[' -> ']'; '{' -> '}'; '<' -> '>'; else -> null }
            if (close != null) {
                val k = text.indexOf(close, s)
                if (k in s until e) { s = k + 1; return true }
                return false
            }
            val sp = rt.spans.firstOrNull { (it.style == RichText.Style.Italic || it.style == RichText.Style.Label) && it.start == s && it.end <= e }
            if (sp != null) { s = sp.end; return true }
            return false
        }
        while (skipLead()) { /* repete */ }
        fun skipTail(): Boolean {
            while (e > s && text[e - 1].isWhitespace()) e--
            if (e <= s) return false
            val sp = rt.spans.firstOrNull { it.style == RichText.Style.Italic && it.end == e && it.start >= s }
            if (sp != null && text.substring(sp.start, sp.end).trim().let { it.length <= 8 && it.endsWith(".") }) { e = sp.start; return true }
            return false
        }
        while (skipTail()) { /* repete */ }
        if (e <= s) return null
        // trecho que é negrito (número de sentido, termo) ou link (remissão) não é tradução
        if (rt.spans.any { (it.style == RichText.Style.Bold || it.style == RichText.Style.Link) && it.start <= s && it.end >= e }) return null
        return trimmedGloss(text, s, e, pos)
    }

    private fun trimmedGloss(text: String, start: Int, end: Int, pos: String?, labels: List<RichText.Span> = emptyList()): Gloss? {
        var s = start; var e = end
        // rótulo colado no fim da tradução (ex.: "diretamente" + versalete "AO" do acordo ortográfico) não faz parte dela
        while (true) { val l = labels.firstOrNull { it.end == e && it.start >= s && it.start < e } ?: break; e = l.start }
        while (s < e && (text[s].isWhitespace() || text[s] in ",;.")) s++
        while (e > s && (text[e - 1].isWhitespace() || text[e - 1] in ",;")) e--
        if (e <= s) return null
        val g = text.substring(s, e)
        if (g.none { it.isLetter() }) return null
        return Gloss(s, e, g, pos)
    }

    // ------------------------------------------------------------------ resumo e versão compacta

    private fun summarize(glosses: List<Gloss>): List<PosSummary> {
        val order = LinkedHashMap<String?, LinkedHashMap<String, Gloss>>()
        for (g in glosses) {
            val key = fold(headWords(g.text).joinToString(" "))
            if (key.isEmpty()) continue
            order.getOrPut(g.pos) { LinkedHashMap() }.putIfAbsent(key, g)
        }
        return order.map { (pos, m) -> PosSummary(pos, m.values.take(MAX_SUMMARY)) }
    }

    /** Tira do texto o que está marcado como exemplo; o que sobra fica separado de forma limpa. */
    private fun compact(rt: RichText, glosses: List<Gloss>, examples: List<IntRange>): EntryView {
        val text = rt.text
        val drop = BooleanArray(text.length)
        for (r in examples) {
            var a = r.first
            // junto com o separador que ficaria sobrando antes do exemplo ("...; ")
            while (a > 0 && (text[a - 1] == ' ' || text[a - 1] == ';' || text[a - 1] == ',' || text[a - 1] == '♦' || text[a - 1] == '\u00A0')) a--
            for (i in a..minOf(r.last, text.length - 1)) drop[i] = true
        }
        val map = IntArray(text.length + 1)
        val sb = StringBuilder()
        for (i in text.indices) { map[i] = sb.length; if (!drop[i]) sb.append(text[i]) }
        map[text.length] = sb.length
        val spans = rt.spans.mapNotNull { sp ->
            if (sp.style == RichText.Style.Example) return@mapNotNull null
            val s = map[sp.start]; val e = map[sp.end]
            if (e > s) sp.copy(start = s, end = e) else null
        }
        val g = glosses.mapNotNull { x ->
            val s = map[x.start]; val e = map[x.end]
            if (e > s) x.copy(start = s, end = e) else null
        }
        // linhas que ficaram vazias saem
        val cleaned = RichText(sb.toString(), spans)
        return EntryView(cleaned, g)
    }

    // ------------------------------------------------------------------ palavras e comparação

    private val articles = setOf("o", "a", "os", "as", "um", "uma", "de", "da", "do", "das", "dos", "em", "no", "na", "que", "se", "ao", "à", "por", "para", "com", "e", "ou")

    /** Palavras do texto sem o que está entre parênteses nem artigos e preposições soltos. */
    internal fun headWords(g: String): List<String> =
        g.replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ").split(Regex("""[^\p{L}\p{N}-]+""")).map { it.trim('-') }.filter { it.length >= 2 && fold(it) !in articles }

    fun fold(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val endings = listOf(
        "assemos", "essemos", "issemos", "aremos", "eremos", "iremos", "ariam", "eriam", "iriam", "assem", "essem", "issem",
        "avam", "iam", "aram", "eram", "iram", "ando", "endo", "indo", "ados", "adas", "idos", "idas", "ado", "ada", "ido", "ida",
        "ei", "ou", "eu", "iu", "am", "em", "ar", "er", "ir", "as", "es", "os", "a", "e", "o", "s",
    )

    /** Radical aproximado em português: tira a terminação mais longa (infinitivo, passado, plural, gênero), deixando ao menos 3 letras. */
    internal fun stem(word: String): String {
        val w = fold(word)
        for (suf in endings) if (w.endsWith(suf) && w.length - suf.length >= 3) {
            val st = w.dropLast(suf.length)
            // radical curto demais ("mar" de "maré"): só vale a palavra inteira, sem o "s" do plural
            return if (st.length < 4) w.removeSuffix("s") else st
        }
        return w.removeSuffix("s").takeIf { w.length > 3 } ?: w
    }

    /**
     * Quais [glosses] dizem o mesmo que a tradução [contextual] (a da IA, no contexto da frase)? Compara radicais, então
     * "respondeu" acerta "responder". Uma tradução com várias palavras vale se todas as palavras de conteúdo dela aparecem
     * na tradução contextual. Sem correspondência segura a lista é vazia: melhor não destacar nada do que destacar errado.
     */
    fun matching(glosses: List<Gloss>, contextual: String?): List<Gloss> {
        if (contextual.isNullOrBlank()) return emptyList()
        val ctx = headWords(contextual).map { stem(it) }.toSet()
        if (ctx.isEmpty()) return emptyList()
        return glosses.filter { g ->
            val words = headWords(g.text)
            words.isNotEmpty() && words.all { stem(it) in ctx }
        }
    }

    const val MAX_SUMMARY = 5
}
