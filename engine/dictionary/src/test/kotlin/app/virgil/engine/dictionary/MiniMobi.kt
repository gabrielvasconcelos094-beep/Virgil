package app.virgil.engine.dictionary

import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Monta um dicionário Kindle mínimo (sem compressão, sem flexões, rótulos em UTF-8) para testar o leitor e a
 * importação sem depender de um arquivo com direitos autorais.
 */
object MiniMobi {
    private fun ByteArrayOutputStream.u8(v: Int) = write(v)
    private fun ByteArrayOutputStream.u16(v: Int) { write(v shr 8); write(v) }
    private fun ByteArrayOutputStream.u32(v: Long) { write((v shr 24).toInt()); write((v shr 16).toInt()); write((v shr 8).toInt()); write(v.toInt()) }
    private fun varint(v: Int): ByteArray {
        val parts = ArrayList<Int>(); var x = v
        do { parts += x and 0x7F; x = x shr 7 } while (x > 0)
        parts.reverse()
        return ByteArray(parts.size) { i -> (parts[i] or if (i == parts.size - 1) 0x80 else 0).toByte() }
    }

    class Word(val word: String, val definition: String)

    fun build(title: String, inputLang: Int, outputLang: Int, words: List<Word>, encryption: Int = 0, images: List<ByteArray> = emptyList(), version: Int = 6): ByteArray {
        // texto: um <div> por verbete
        val text = ByteArrayOutputStream(); val starts = ArrayList<Int>(); val lens = ArrayList<Int>()
        for (w in words) {
            val b = "<div><b>${w.word}</b> ${w.definition}</div>".toByteArray()
            starts += text.size(); lens += b.size; text.write(b)
        }
        val textBytes = text.toByteArray()
        val textRecs = textBytes.toList().chunked(4096).map { it.toByteArray() }.ifEmpty { listOf(ByteArray(0)) }

        // registro de dados do índice ortográfico
        val entries = words.indices.map { i ->
            val e = ByteArrayOutputStream()
            val label = words[i].word.toByteArray()
            e.u8(label.size); e.write(label)
            e.u8(0x03)                       // controle: tags 1 e 2 presentes
            e.write(varint(starts[i])); e.write(varint(lens[i]))
            e.toByteArray()
        }
        val data = ByteArrayOutputStream()
        val hdrLen = 192
        data.write("INDX".toByteArray()); data.u32(hdrLen.toLong()); data.u32(0); data.u32(0); data.u32(1)
        val body = ByteArrayOutputStream(); val offs = ArrayList<Int>()
        for (e in entries) { offs += hdrLen + body.size(); body.write(e) }
        val idxt = hdrLen + body.size()
        data.u32(idxt.toLong()); data.u32(entries.size.toLong()); data.u32(65001)
        while (data.size() < hdrLen) data.u8(0)
        data.write(body.toByteArray())
        data.write("IDXT".toByteArray()); for (o in offs) data.u16(o)
        while (data.size() % 4 != 0) data.u8(0)

        // registro de cabeçalho do índice: INDX + TAGX
        val head = ByteArrayOutputStream()
        head.write("INDX".toByteArray()); head.u32(hdrLen.toLong()); head.u32(0); head.u32(0); head.u32(2)
        head.u32(0); head.u32(1); head.u32(65001)         // idxt, count (1 registro de dados), codepage
        while (head.size() < hdrLen) head.u8(0)
        head.write("TAGX".toByteArray()); head.u32(12 + 12); head.u32(1)
        head.u8(1); head.u8(1); head.u8(1); head.u8(0)
        head.u8(2); head.u8(1); head.u8(2); head.u8(0)
        head.u8(0); head.u8(0); head.u8(0); head.u8(1)
        while (head.size() < 0xB8 + 64) head.u8(0)

        val full = title.toByteArray()
        val rec0 = ByteArray(16 + 232 + full.size + 8)
        fun put32(o: Int, v: Long) { rec0[o] = (v shr 24).toByte(); rec0[o + 1] = (v shr 16).toByte(); rec0[o + 2] = (v shr 8).toByte(); rec0[o + 3] = v.toByte() }
        fun put16(o: Int, v: Int) { rec0[o] = (v shr 8).toByte(); rec0[o + 1] = v.toByte() }
        put16(0, 1); put32(4, textBytes.size.toLong()); put16(8, textRecs.size); put16(10, 4096); put16(12, encryption)
        System.arraycopy("MOBI".toByteArray(), 0, rec0, 16, 4)
        put32(20, 232); put32(28, 65001)
        put32(0x28, (1 + textRecs.size).toLong()); put32(0x2C, 0xFFFFFFFFL); put32(0x24, version.toLong())
        // registros de imagem vêm depois do índice (cabeçalho do índice + dados do índice)
        put32(0x6C, if (images.isEmpty()) 0xFFFFFFFFL else (1 + textRecs.size + 2).toLong())
        put32(16 + 0x50, inputLang.toLong()); put32(16 + 0x54, outputLang.toLong())
        put32(0x54, (16 + 232).toLong()); put32(0x58, full.size.toLong())
        System.arraycopy(full, 0, rec0, 16 + 232, full.size)

        val records = ArrayList<ByteArray>()
        records += rec0; records += textRecs; records += head.toByteArray(); records += data.toByteArray(); records += images
        val header = ByteArray(78)
        System.arraycopy("BOOKMOBI".toByteArray(), 0, header, 60, 8)
        header[76] = (records.size shr 8).toByte(); header[77] = records.size.toByte()
        val table = ByteArrayOutputStream()
        var offset = 78 + 8 * records.size + 2
        for ((i, r) in records.withIndex()) { table.u32(offset.toLong()); table.u32((2 * i).toLong()); offset += r.size }
        val file = ByteArrayOutputStream()
        file.write(header); file.write(table.toByteArray()); file.u16(0)
        for (r in records) file.write(r)
        return file.toByteArray()
    }

    fun write(dir: File, name: String, bytes: ByteArray): File = File(dir, name).also { it.writeBytes(bytes) }
}
