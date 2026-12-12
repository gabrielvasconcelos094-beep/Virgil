package app.virgil.engine.dictionary.mobi

import app.virgil.engine.dictionary.DictionaryFormatException

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Contêiner PalmDB/MOBI lido direto do disco (registro a registro): um dicionário Kindle
 * grande não cabe inteiro na memória de um celular.
 */
class MobiFile private constructor(private val raf: RandomAccessFile, private val offsets: LongArray, private val length: Long) : Closeable {
    val recordCount: Int get() = offsets.size

    fun record(i: Int): ByteArray {
        if (i < 0 || i >= offsets.size) throw DictionaryFormatException("Registro $i fora do arquivo (arquivo truncado ou corrompido).")
        val start = offsets[i]
        val end = if (i + 1 < offsets.size) offsets[i + 1] else length
        if (end < start || end > length) throw DictionaryFormatException("Arquivo truncado ou corrompido.")
        val buf = ByteArray((end - start).toInt())
        raf.seek(start)
        raf.readFully(buf)
        return buf
    }

    override fun close() = raf.close()

    companion object {
        fun open(file: File): MobiFile {
            val raf = RandomAccessFile(file, "r")
            try {
                val length = raf.length()
                if (length < 78 + 8) throw DictionaryFormatException("O arquivo é pequeno demais para ser um livro Kindle.")
                val head = ByteArray(78)
                raf.readFully(head)
                val magic = String(head, 60, 8, Charsets.ISO_8859_1)
                if (magic != "BOOKMOBI" && magic != "TEXtREAd") throw DictionaryFormatException("Este arquivo não é MOBI/AZW (formato Kindle).")
                val n = ((head[76].toInt() and 0xFF) shl 8) or (head[77].toInt() and 0xFF)
                if (n < 2) throw DictionaryFormatException("Arquivo MOBI vazio.")
                val table = ByteArray(8 * n)
                raf.readFully(table)
                val offs = LongArray(n) { i ->
                    var v = 0L
                    for (k in 0 until 4) v = (v shl 8) or (table[8 * i + k].toLong() and 0xFF)
                    v
                }
                return MobiFile(raf, offs, length)
            } catch (e: Throwable) {
                raf.close()
                throw e
            }
        }
    }
}

/** Campos do registro 0 que importam para ler o dicionário. */
class MobiHeader(val r0: ByteArray) {
    private fun u16(o: Int) = if (o + 2 <= r0.size) ((r0[o].toInt() and 0xFF) shl 8) or (r0[o + 1].toInt() and 0xFF) else 0
    private fun u32(o: Int): Long = if (o + 4 <= r0.size) {
        ((r0[o].toLong() and 0xFF) shl 24) or ((r0[o + 1].toLong() and 0xFF) shl 16) or ((r0[o + 2].toLong() and 0xFF) shl 8) or (r0[o + 3].toLong() and 0xFF)
    } else 0L

    val compression = u16(0)
    val textLength = u32(4)
    val textRecords = u16(8)
    val encryption = u16(12)
    val isMobi = r0.size > 24 && String(r0, 16, 4, Charsets.ISO_8859_1) == "MOBI"
    val headerLength = u32(20).toInt()
    /** 65001 = UTF-8, 1252 = Windows-1252. */
    val textEncoding = u32(28).toInt()
    val orthIndex: Long = if (isMobi && headerLength >= 0x30) u32(0x28) else NONE
    val inflIndex: Long = if (isMobi && headerLength >= 0x30) u32(0x2C) else NONE
    val inputLanguage = u32(16 + 0x50).toInt() and 0xFF
    val outputLanguage = u32(16 + 0x54).toInt() and 0xFF
    /** Versão do formato MOBI: 6/7 = MOBI clássico; 8 = KF8 (AZW3). */
    val version = u32(0x24).toInt()
    /** Índice do primeiro registro de imagem (`recindex` N → este + N − 1); null quando o livro não tem imagens. */
    val firstImage: Int? = u32(0x6C).let { if (!isMobi || it == 0L || it == NONE) null else it.toInt() }
    val huffRecord = u32(0x70).toInt()
    val huffCount = u32(0x74).toInt()
    private val exthFlags = u32(0x80)
    /** Bits de dados extras no fim de cada registro de texto. */
    val extraFlags = if (isMobi && headerLength >= 0xE4) u16(0xF2) else 0

    /** Registros EXTH (tipo → dados). */
    val exth: Map<Int, ByteArray> by lazy {
        val out = LinkedHashMap<Int, ByteArray>()
        if (isMobi && (exthFlags and 0x40L) != 0L) {
            val p = 16 + headerLength
            if (p + 12 <= r0.size && String(r0, p, 4, Charsets.ISO_8859_1) == "EXTH") {
                val count = u32(p + 8).toInt()
                var q = p + 12
                repeat(count) {
                    if (q + 8 > r0.size) return@repeat
                    val type = u32(q).toInt()
                    val len = u32(q + 4).toInt()
                    if (len < 8 || q + len > r0.size) return@repeat
                    out.putIfAbsent(type, r0.copyOfRange(q + 8, q + len))
                    q += len
                }
            }
        }
        out
    }

    fun title(): String? {
        val exthTitle = exth[503]?.let { String(it, Charsets.UTF_8).trim() }?.takeIf { it.isNotEmpty() }
        if (exthTitle != null) return exthTitle
        val off = u32(0x54).toInt(); val len = u32(0x58).toInt()
        return if (off in 0 until r0.size && len in 1..r0.size - off) String(r0, off, len, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() } else null
    }

    companion object { const val NONE = 0xFFFFFFFFL }
}
