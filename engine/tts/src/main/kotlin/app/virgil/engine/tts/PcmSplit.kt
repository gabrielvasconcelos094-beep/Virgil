package app.virgil.engine.tts

import kotlin.math.abs

/**
 * Corta o áudio de um trecho com várias frases nas fronteiras entre elas. Como o modelo neural não tem pontuação, a fronteira
 * real não é conhecida: parte-se da posição proporcional ao número de caracteres de cada frase e procura-se, até
 * [searchFraction] do trecho para cada lado, o ponto de menor energia (o "vale" entre duas palavras). O resultado é uma
 * estimativa: os tempos por frase são aproximados, o áudio em si não é alterado.
 */
object PcmSplit {
    /** [weights]: caracteres de cada frase (≥ 1). Devolve uma faixa [início, fim) em amostras por frase, cobrindo tudo. */
    fun boundaries(samples: ShortArray, sampleRate: Int, weights: List<Int>, searchFraction: Double = 0.15): List<IntRange> {
        require(weights.isNotEmpty())
        if (weights.size == 1) return listOf(0 until samples.size)
        val total = weights.sum().toDouble()
        val frame = (sampleRate / 100).coerceAtLeast(1)            // 10 ms
        val energy = IntArray(samples.size / frame + 1)
        for (i in energy.indices) {
            var s = 0L
            val from = i * frame; val to = minOf(samples.size, from + frame)
            for (k in from until to) s += abs(samples[k].toInt())
            energy[i] = if (to > from) (s / (to - from)).toInt() else Int.MAX_VALUE
        }
        val cuts = ArrayList<Int>()
        var acc = 0
        for (k in 0 until weights.size - 1) {
            acc += weights[k]
            val ideal = (samples.size * acc / total).toInt()
            val radius = (samples.size * searchFraction * weights[k] / total).toInt().coerceAtLeast(frame)
            val lo = ((ideal - radius) / frame).coerceIn(0, energy.size - 1)
            val hi = ((ideal + radius) / frame).coerceIn(lo, energy.size - 1)
            var best = lo
            for (f in lo..hi) if (energy[f] < energy[best] || (energy[f] == energy[best] && abs(f * frame - ideal) < abs(best * frame - ideal))) best = f
            cuts += (best * frame + frame / 2).coerceIn((cuts.lastOrNull() ?: 0), samples.size)
        }
        val out = ArrayList<IntRange>()
        var from = 0
        for (c in cuts) { out += from until c; from = c }
        out += from until samples.size
        return out
    }
}
