package app.virgil.engine.dictionary.mobi

import app.virgil.engine.dictionary.DictionaryFormatException

/** Utilitários dos registros de índice (INDX/TAGX) usados pelos dicionários Kindle. */
internal object Indx {
    fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()

    /** Inteiro de largura variável: 7 bits por byte, o último byte tem o bit alto ligado. Retorna (bytes consumidos, valor). */
    fun varint(b: ByteArray, offset: Int): Pair<Int, Int> {
        var v = 0; var used = 0
        while (true) {
            if (offset + used >= b.size) throw DictionaryFormatException("Índice corrompido.")
            val c = b[offset + used].toInt() and 0xFF
            used++
            v = (v shl 7) or (c and 0x7F)
            if (c and 0x80 != 0) return used to v
            if (used > 5) throw DictionaryFormatException("Índice corrompido.")
        }
    }

    class Tag(val id: Int, val valuesPerEntry: Int, val mask: Int, val endOfControl: Boolean)
    class TagSection(val controlBytes: Int, val tags: List<Tag>) {
        fun has(id: Int) = tags.any { it.id == id }
    }

    fun tagSection(rec: ByteArray, start: Int): TagSection {
        if (start < 0 || start + 12 > rec.size || String(rec, start, 4, Charsets.ISO_8859_1) != "TAGX") throw DictionaryFormatException("Índice sem tabela TAGX.")
        val first = u32(rec, start + 4).toInt()
        val cbc = u32(rec, start + 8).toInt()
        val tags = ArrayList<Tag>()
        var i = 12
        while (i + 4 <= first && start + i + 4 <= rec.size) {
            tags += Tag(rec[start + i].toInt() and 0xFF, rec[start + i + 1].toInt() and 0xFF, rec[start + i + 2].toInt() and 0xFF, (rec[start + i + 3].toInt() and 0xFF) == 1)
            i += 4
        }
        return TagSection(cbc, tags)
    }

    /** Lê as marcas de uma entrada: byte(s) de controle seguidos de valores variáveis. */
    fun tagMap(ts: TagSection, d: ByteArray, startPos: Int): Map<Int, List<Int>> {
        data class Pending(val tag: Tag, val count: Int?, val bytes: Int?)
        val pending = ArrayList<Pending>()
        var ctrlIdx = 0
        var p = startPos + ts.controlBytes
        for (tag in ts.tags) {
            if (tag.endOfControl) { ctrlIdx++; continue }
            if (startPos + ctrlIdx >= d.size) break
            var v = (d[startPos + ctrlIdx].toInt() and 0xFF) and tag.mask
            if (v == 0) continue
            if (v == tag.mask) {
                if (Integer.bitCount(tag.mask) > 1) {
                    val (used, n) = varint(d, p); p += used
                    pending += Pending(tag, null, n)
                } else pending += Pending(tag, 1, null)
            } else {
                var m = tag.mask
                while (m and 1 == 0) { m = m shr 1; v = v shr 1 }
                pending += Pending(tag, v, null)
            }
        }
        val out = LinkedHashMap<Int, List<Int>>()
        for (pd in pending) {
            val vals = ArrayList<Int>()
            if (pd.count != null) {
                repeat(pd.count * pd.tag.valuesPerEntry) { val (u, x) = varint(d, p); p += u; vals += x }
            } else {
                var total = 0
                while (total < pd.bytes!!) { val (u, x) = varint(d, p); p += u; total += u; vals += x }
            }
            out[pd.tag.id] = vals
        }
        return out
    }
}

/** Cabeçalho de um registro INDX. */
internal class IndxHeader(val rec: ByteArray) {
    init { if (rec.size < 0xB8 || String(rec, 0, 4, Charsets.ISO_8859_1) != "INDX") throw DictionaryFormatException("Registro de índice inválido.") }
    val headerLength = Indx.u32(rec, 4).toInt()
    val idxtStart = Indx.u32(rec, 20).toInt()
    val count = Indx.u32(rec, 24).toInt()
    val code = Indx.u32(rec, 28)
    val ordtType = Indx.u32(rec, 0xA4).toInt()
    val ordtEntries = Indx.u32(rec, 0xA8).toInt()
    private val ordt1 = Indx.u32(rec, 0xAC).toInt()
    private val ordt2 = Indx.u32(rec, 0xB0).toInt()

    /** Tabela ORDT2: caracteres de 16 bits indexados pelos bytes dos rótulos (codificação "65002" dos dicionários). */
    val ordt2Table: IntArray? by lazy {
        if (code == 0xFDEAL || ordtEntries > 0) {
            if (ordt2 <= 0 || ordt2 + 4 + 2 * ordtEntries > rec.size || String(rec, ordt2, 4, Charsets.ISO_8859_1) != "ORDT") throw DictionaryFormatException("Tabela ORDT inválida.")
            IntArray(ordtEntries) { Indx.u16(rec, ordt2 + 4 + 2 * it) }
        } else null
    }

    /** Posições das entradas dentro de um registro de dados do índice (tabela IDXT). */
    fun entryOffsets(): IntArray {
        if (rec.size < idxtStart + 4 + 2 * count) throw DictionaryFormatException("Índice corrompido.")
        val o = IntArray(count + 1) { if (it < count) Indx.u16(rec, idxtStart + 4 + 2 * it) else idxtStart }
        return o
    }
}

/** Regras de flexão dos dicionários Kindle: pequenos programas que transformam o lema em formas flexionadas. */
internal object InflectionRules {
    /**
     * Aplica uma regra ao lema (em bytes UTF-8). Retorna null quando a regra não se aplica a este lema
     * (a regra tenta apagar letras que não existem) — nesse caso a forma é simplesmente descartada.
     */
    fun apply(word: ByteArray, rule: ByteArray, from: Int, to: Int): ByteArray? {
        val arr = java.io.ByteArrayOutputStream()
        val list = ArrayList<Byte>(word.size + 8).apply { for (b in word) add(b) }
        var mode = -1
        var pos = list.size
        for (k in from until to) {
            val ab = rule[k].toInt() and 0xFF
            when {
                ab in 0x0A..0x13 -> {
                    if (mode != 2 && mode != 3) { mode = 2; pos = list.size }
                    pos -= ab - 0x0A
                    if (pos < 0) return null
                }
                ab > 0x13 -> {
                    if (mode == -1) return null
                    when (mode) {
                        1 -> { list.add(pos, ab.toByte()); pos++ }
                        2 -> list.add(pos, ab.toByte())
                        3 -> { pos--; if (pos < 0 || pos >= list.size || (list.removeAt(pos).toInt() and 0xFF) != ab) return null }
                        4 -> { if (pos >= list.size || (list.removeAt(pos).toInt() and 0xFF) != ab) return null }
                        else -> return null
                    }
                }
                ab == 1 -> { if (mode != 1 && mode != 4) pos = 0; mode = 1 }
                ab == 2 -> { if (mode != 2 && mode != 3) pos = list.size; mode = 2 }
                ab == 3 -> { if (mode != 2 && mode != 3) pos = list.size; mode = 3 }
                ab == 4 -> { if (mode != 1 && mode != 4) pos = 0; mode = 4 }
                else -> return null
            }
        }
        for (b in list) arr.write(b.toInt())
        return arr.toByteArray()
    }
}

/** Acesso de teste às regras de flexão (a regra inteira é o array). */
object InflectionRulesAccess {
    fun apply(word: ByteArray, rule: ByteArray): ByteArray? = InflectionRules.apply(word, rule, 0, rule.size)
}
