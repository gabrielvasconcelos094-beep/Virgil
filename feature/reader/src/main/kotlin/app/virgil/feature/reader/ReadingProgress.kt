package app.virgil.feature.reader

import app.virgil.core.data.VocabularyRepository
import app.virgil.core.data.termKey
import app.virgil.core.model.Language
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.readable

/** Trecho do capítulo [from, to) que o leitor deixou para trás lendo. */
internal data class PassedSpan(val chapter: Int, val from: Int, val to: Int)

/**
 * Decide quando um trecho foi mesmo "lido", e não pulado. Recebe a posição só quando ela assenta (rolagem parada, página
 * mostrada, unidade de estudo exibida) e compara com a posição assentada anterior:
 *
 * - só conta avanço: voltar, pular por sumário/marcador/busca ou trocar de capítulo apenas reposiciona a base;
 * - o primeiro ponto depois de qualquer salto só arma a base (não marca nada);
 * - trecho maior que [maxSpan] ou mais rápido que [maxCharsPerSecond] (folhear sem ler) é descartado.
 */
internal class ReadingTracker(
    private val maxSpan: Int = 5_000,
    private val maxCharsPerSecond: Double = 110.0,
) {
    private var chapter = -1
    private var baseline = -1
    private var baselineAt = 0L

    /** Esquece a base: o próximo ponto apenas a rearma. Chamar em saltos, troca de capítulo e ao parar de ler. */
    fun reset() { chapter = -1; baseline = -1 }

    fun settle(chapter: Int, offset: Int, now: Long): PassedSpan? {
        if (baseline < 0 || chapter != this.chapter) { arm(chapter, offset, now); return null }
        if (offset == baseline) return null
        if (offset < baseline) { arm(chapter, offset, now); return null }
        val from = baseline
        val elapsed = (now - baselineAt).coerceAtLeast(1L)
        val span = offset - from
        arm(chapter, offset, now)
        if (span > maxSpan) return null
        if (span * 1000.0 / elapsed > maxCharsPerSecond) return null
        return PassedSpan(chapter, from, offset)
    }

    private fun arm(chapter: Int, offset: Int, now: Long) { this.chapter = chapter; baseline = offset; baselineAt = now }
}

internal object PassedWords {
    /**
     * Palavras (chave normalizada → forma no texto) cujo INÍCIO cai em [span], menos as de [excluded].
     * Ficam de fora: números, letras soltas e nomes próprios no meio da frase (maiúscula; no alemão todo substantivo é
     * maiúsculo, então ali a regra não se aplica).
     */
    fun extract(doc: ChapterDoc, span: PassedSpan, language: Language, seg: TextSegmenter, excluded: Set<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (b in doc.blocks) {
            if (b.type == BlockType.Image || b.type == BlockType.Separator || b.text.isBlank()) continue
            val bStart = b.start
            val bEnd = b.start + b.text.length
            if (bEnd <= span.from || bStart >= span.to) continue
            val lo = (span.from - bStart).coerceAtLeast(0)
            val hi = (span.to - bStart).coerceAtMost(b.text.length)
            val text = b.readable
            val sentences = seg.sentences(text)
            for (w in seg.words(text)) {
                if (w.first < lo || w.first >= hi) continue
                val token = text.substring(w.first, w.last + 1)
                if (token.any { it.isDigit() } || token.count { it.isLetter() } < 2) continue
                if (language != Language.DE && token[0].isUpperCase() && !startsSentence(text, sentences, w.first)) continue
                val key = termKey(token)
                if (key.isEmpty() || key in excluded) continue
                out.putIfAbsent(key, token)
            }
        }
        return out
    }

    /** Não há letras entre o começo da frase e a palavra (aspas e travessões de abertura não contam). */
    private fun startsSentence(text: String, sentences: List<IntRange>, at: Int): Boolean {
        val s = sentences.lastOrNull { it.first <= at } ?: return true
        return text.substring(s.first, at).none { it.isLetterOrDigit() }
    }
}

/**
 * "Passou a página sem tocar em nada": as palavras do trecho lido viram conhecidas. Guarda o que o leitor consultou
 * nesta sessão (com o salvamento automático desligado uma palavra tocada não deixa linha no vocabulário) para nunca marcá-las.
 */
internal class ReadingProgressMarker(
    private val vocabulary: VocabularyRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tracker: ReadingTracker = ReadingTracker(),
) {
    private val touched = HashSet<String>()

    fun reset() = tracker.reset()

    /** Registra o que o leitor consultou: palavra, expressão, frase ou parágrafo (todas as palavras do trecho ficam de fora). */
    fun touch(text: String, seg: TextSegmenter) {
        touched += termKey(text)
        seg.words(text).forEach { touched += termKey(text.substring(it.first, it.last + 1)) }
    }

    /** Posição assentada. Devolve quantas palavras foram gravadas como conhecidas. */
    suspend fun settle(doc: ChapterDoc, chapter: Int, offset: Int, language: Language, seg: TextSegmenter, bookId: Long?, count: Boolean = true): Int {
        val span = tracker.settle(chapter, offset, clock()) ?: return 0
        if (!count) return 0   // a base avança, mas o trecho não vira "conhecido" (o leitor leu com ajuda da tradução)
        if (language == Language.PT_BR) return 0   // só idiomas em estudo
        val words = PassedWords.extract(doc, span, language, seg, touched)
        if (words.isEmpty()) return 0
        return vocabulary.markReadAsKnown(language, words.values, bookId, chapter)
    }
}
