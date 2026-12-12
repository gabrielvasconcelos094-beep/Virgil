package app.virgil.engine.dictionary.mobi

import app.virgil.engine.dictionary.DictionaryFormatException

import java.io.File
import java.io.OutputStream

/** Descompressão do texto de um MOBI: PalmDOC (LZ77) e HUFF/CDIC. Escrito a partir da especificação do formato. */
internal object TextDecompressor {
    const val NONE = 1
    const val PALMDOC = 2
    const val HUFF_CDIC = 17480

    /** Descomprime todo o texto para [out] (arquivo temporário: o texto de um dicionário grande pode ter centenas de MB). */
    fun decompressTo(mobi: MobiFile, h: MobiHeader, out: OutputStream, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val decoder: (ByteArray) -> ByteArray = when (h.compression) {
            NONE -> { b -> b }
            PALMDOC -> ::palmDoc
            HUFF_CDIC -> HuffCdic.load(mobi, h)::unpack
            else -> throw DictionaryFormatException("Compressão ${h.compression} não suportada.")
        }
        for (i in 1..h.textRecords) {
            val rec = trimTrailing(mobi.record(i), h.extraFlags)
            out.write(decoder(rec))
            if (i % 64 == 0) onProgress(i, h.textRecords)
        }
    }

    /** Remove as entradas extras (flags de bits 1..15 usam inteiro variável às costas; o bit 0 é o "multibyte overlap"). */
    fun trimTrailing(rec: ByteArray, flags: Int): ByteArray {
        var end = rec.size
        for (bit in 15 downTo 1) {
            if ((flags and (1 shl bit)) == 0) continue
            var n = 0; var shift = 0; var p = end
            while (p > 0) {
                p--
                val c = rec[p].toInt() and 0xFF
                n = n or ((c and 0x7F) shl shift)
                shift += 7
                if ((c and 0x80) != 0) break
            }
            end = (end - n).coerceAtLeast(0)
        }
        if ((flags and 1) != 0 && end > 0) end = (end - ((rec[end - 1].toInt() and 3) + 1)).coerceAtLeast(0)
        return if (end == rec.size) rec else rec.copyOf(end)
    }

    fun palmDoc(b: ByteArray): ByteArray {
        val o = java.io.ByteArrayOutputStream(b.size * 3)
        var buf = ByteArray(b.size * 4 + 64); var n = 0
        fun put(x: Int) { if (n == buf.size) buf = buf.copyOf(buf.size * 2); buf[n++] = x.toByte() }
        var i = 0
        while (i < b.size) {
            val c = b[i++].toInt() and 0xFF
            when {
                c == 0 || c in 9..0x7F -> put(c)
                c in 1..8 -> { repeat(c) { if (i < b.size) put(b[i++].toInt() and 0xFF) } }
                c >= 0xC0 -> { put(' '.code); put(c xor 0x80) }
                else -> {
                    if (i >= b.size) break
                    val v = (c shl 8) or (b[i++].toInt() and 0xFF)
                    val dist = (v shr 3) and 0x7FF; val len = (v and 7) + 3
                    if (dist == 0 || dist > n) throw DictionaryFormatException("Dados PalmDOC corrompidos.")
                    repeat(len) { put(buf[n - dist].toInt() and 0xFF) }
                }
            }
        }
        o.write(buf, 0, n)
        return o.toByteArray()
    }
}

/** Decodificador HUFF/CDIC (compressão de dicionários Kindle mais novos). */
internal class HuffCdic private constructor(
    private val dict1: IntArray,
    private val minCode: LongArray,
    private val maxCode: LongArray,
    private val cdics: List<ByteArray>,
    private val bits: Int,
) {
    // Cada frase do dicionário é um trecho literal ou, recursivamente, outro trecho comprimido.
    private val cache = HashMap<Int, ByteArray>()

    private fun phrase(idx: Int): Pair<ByteArray, Boolean> {
        val c = cdics[idx ushr bits]
        val j = idx and ((1 shl bits) - 1)
        val pos = u16(c, 16 + 2 * j)
        val l = u16(c, 16 + pos)
        val len = l and 0x7FFF
        return c.copyOfRange(18 + pos, 18 + pos + len) to ((l and 0x8000) != 0)
    }

    fun unpack(data: ByteArray, depth: Int = 0): ByteArray {
        if (depth > 32) throw DictionaryFormatException("Dados HUFF/CDIC corrompidos.")
        val out = java.io.ByteArrayOutputStream(data.size * 4)
        var bitsLeft = data.size * 8
        val padded = data.copyOf(data.size + 8)
        var pos = 0
        var x = readLong(padded, 0)
        var n = 32
        while (true) {
            if (n <= 0) { pos += 4; x = readLong(padded, pos); n += 32 }
            val code = ((x ushr n) and 0xFFFFFFFFL)
            val t = dict1[(code ushr 24).toInt()]
            var codeLen = t and 0x1F
            if (codeLen == 0) throw DictionaryFormatException("Dados HUFF/CDIC corrompidos.")
            val term = (t and 0x80) != 0
            var maxc = ((t.toLong() and 0xFFFFFFFFL) ushr 8)
            maxc = ((maxc + 1) shl (32 - codeLen)) - 1
            if (!term) {
                while (codeLen < 32 && code < minCode[codeLen]) codeLen++
                maxc = maxCode[codeLen]
            }
            n -= codeLen; bitsLeft -= codeLen
            if (bitsLeft < 0) break
            val idx = ((maxc - code) ushr (32 - codeLen)).toInt()
            val bytes = cache[idx] ?: run {
                val (slice, literal) = phrase(idx)
                val v = if (literal) slice else unpack(slice, depth + 1)
                cache[idx] = v
                v
            }
            out.write(bytes)
        }
        return out.toByteArray()
    }

    companion object {
        private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()
        private fun readLong(b: ByteArray, o: Int): Long {
            var v = 0L
            for (k in 0 until 8) v = (v shl 8) or (b[o + k].toLong() and 0xFF)
            return v
        }

        fun load(mobi: MobiFile, h: MobiHeader): HuffCdic {
            if (h.huffRecord <= 0 || h.huffCount < 2) throw DictionaryFormatException("Tabelas HUFF/CDIC ausentes.")
            val huff = mobi.record(h.huffRecord)
            if (huff.size < 24 || String(huff, 0, 4, Charsets.ISO_8859_1) != "HUFF") throw DictionaryFormatException("Registro HUFF inválido.")
            val off1 = u32(huff, 8).toInt(); val off2 = u32(huff, 12).toInt()
            val dict1 = IntArray(256) { u32(huff, off1 + 4 * it).toInt() }
            val minCode = LongArray(33); val maxCode = LongArray(33)
            for (len in 1..32) {
                val mn = u32(huff, off2 + (len - 1) * 8); val mx = u32(huff, off2 + (len - 1) * 8 + 4)
                minCode[len] = mn shl (32 - len)
                maxCode[len] = ((mx + 1) shl (32 - len)) - 1
            }
            var bits = 0
            val cdics = (1 until h.huffCount).map { k ->
                val c = mobi.record(h.huffRecord + k)
                if (c.size < 16 || String(c, 0, 4, Charsets.ISO_8859_1) != "CDIC") throw DictionaryFormatException("Registro CDIC inválido.")
                if (k == 1) bits = u32(c, 12).toInt()
                c
            }
            if (bits !in 1..16) throw DictionaryFormatException("Tabela CDIC inválida.")
            return HuffCdic(dict1, minCode, maxCode, cdics, bits)
        }
    }
}

internal fun decompressToFile(mobi: MobiFile, h: MobiHeader, target: File, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
    target.outputStream().buffered(1 shl 16).use { TextDecompressor.decompressTo(mobi, h, it, onProgress) }
}
