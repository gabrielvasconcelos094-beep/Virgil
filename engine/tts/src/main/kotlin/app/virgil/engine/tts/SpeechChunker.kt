package app.virgil.engine.tts

import app.virgil.core.model.Language
import app.virgil.core.text.TextSegmenter

/** Um trecho falado de uma vez: [start, end) em índices do texto original do bloco. */
data class SpeechUnit(val blockIndex: Int, val start: Int, val end: Int, val text: String, val endsBlock: Boolean)

/** Bloco do capítulo (parágrafo, título…) como o gerador o recebe. */
data class SpeechBlock(val index: Int, val text: String)

/**
 * Divide o capítulo em frases. Frases acima de [maxChars] são quebradas na vírgula/ponto e vírgula/dois-pontos mais
 * próximos do limite (e, na falta deles, no espaço), porque os motores neurais perdem qualidade e memória em
 * entradas longas; o sintetizador do sistema aceita até `getMaxSpeechInputLength()` (≈ 4000), muito acima disso.
 */
class SpeechChunker(language: Language, private val maxChars: Int = 220) {
    private val segmenter = TextSegmenter(language)

    fun units(blocks: List<SpeechBlock>): List<SpeechUnit> {
        val out = ArrayList<SpeechUnit>()
        for (b in blocks) {
            val start = out.size
            for (r in segmenter.sentences(b.text)) {
                val sentence = b.text.substring(r.first, r.last + 1)
                split(sentence, r.first).forEach { (s, e) ->
                    val t = b.text.substring(s, e).trim()
                    if (t.any { it.isLetterOrDigit() }) out += SpeechUnit(b.index, s, e, t, endsBlock = false)
                }
            }
            if (out.size > start) out[out.size - 1] = out.last().copy(endsBlock = true)
        }
        return out
    }

    private fun split(sentence: String, base: Int): List<Pair<Int, Int>> {
        if (sentence.length <= maxChars) return listOf(base to base + sentence.length)
        val parts = ArrayList<Pair<Int, Int>>()
        var from = 0
        while (sentence.length - from > maxChars) {
            val window = sentence.substring(from, from + maxChars)
            var cut = window.lastIndexOfAny(charArrayOf(',', ';', ':', '—', '–')).takeIf { it > maxChars / 3 }?.plus(1)
                ?: window.lastIndexOf(' ').takeIf { it > maxChars / 3 }?.plus(1)
                ?: maxChars
            parts += (base + from) to (base + from + cut)
            from += cut
        }
        if (from < sentence.length) parts += (base + from) to (base + sentence.length)
        return parts
    }
}
