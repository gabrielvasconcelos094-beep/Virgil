package app.virgil.engine.dictionary.mobi

import app.virgil.engine.dictionary.DictEntry
import app.virgil.engine.dictionary.DictionaryFormatException
import app.virgil.engine.dictionary.DictionaryInfo
import app.virgil.engine.dictionary.DictionarySink
import app.virgil.engine.dictionary.ImageSniffer

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

/**
 * Lê dicionários no formato Kindle (MOBI/AZW com índice ortográfico). Os verbetes são localizados pelo índice
 * (INDX), não por marcas no HTML — o kindlegen move as marcas `idx:` para o índice.
 */
object MobiDictionaryReader {
    /** Valida o arquivo e lê os metadados. Lança [DictionaryFormatException] com mensagem em português para entradas inválidas. */
    fun inspect(file: File): DictionaryInfo = MobiFile.open(file).use { m ->
        val h = header(m)
        DictionaryInfo(
            title = h.title() ?: file.nameWithoutExtension,
            inputLanguageId = h.inputLanguage,
            outputLanguageId = h.outputLanguage,
            author = h.exth[100]?.let { String(it, Charsets.UTF_8).trim() }?.takeIf { it.isNotEmpty() },
            publisher = h.exth[101]?.let { String(it, Charsets.UTF_8).trim() }?.takeIf { it.isNotEmpty() },
        )
    }

    private fun header(m: MobiFile): MobiHeader {
        val h = MobiHeader(m.record(0))
        if (!h.isMobi) throw DictionaryFormatException("Este arquivo é um Palm Doc antigo, não um dicionário Kindle.")
        if (h.version == 8) throw DictionaryFormatException("Este dicionário está no formato KF8 (AZW3), que o Virgil ainda não lê. Dicionários MOBI/AZW clássicos funcionam.")
        if (h.encryption != 0) throw DictionaryFormatException("Este arquivo tem proteção contra cópia (DRM) e não pode ser importado.")
        if (h.compression != TextDecompressor.NONE && h.compression != TextDecompressor.PALMDOC && h.compression != TextDecompressor.HUFF_CDIC) {
            throw DictionaryFormatException("Compressão ${h.compression} não suportada.")
        }
        if (h.orthIndex == MobiHeader.NONE || h.orthIndex <= 0 || h.orthIndex >= m.recordCount) {
            throw DictionaryFormatException("Este livro não é um dicionário (não tem índice de verbetes).")
        }
        return h
    }

    /**
     * Percorre todos os verbetes. O texto é descomprimido para um arquivo temporário em [workDir] (apagado ao final).
     * [onProgress] recebe uma fração 0..1 (descompressão = 60%, índice = 40%).
     */
    fun read(file: File, workDir: File, onProgress: (Float) -> Unit = {}, sink: DictionarySink): Int {
        workDir.mkdirs()
        val textFile = File.createTempFile("mobi-text", ".bin", workDir)
        try {
            MobiFile.open(file).use { m ->
                val h = header(m)
                decompressToFile(m, h, textFile) { done, total -> onProgress(0.6f * done / total) }
                val charset: Charset = if (h.textEncoding == 1252) Charset.forName("windows-1252") else Charsets.UTF_8
                RandomAccessFile(textFile, "r").use { text -> return readIndex(m, h, text, charset, onProgress, sink) }
            }
        } finally {
            textFile.delete()
        }
    }

    private class Inflection(val m: MobiFile, val h: MobiHeader) {
        val groupSection: Indx.TagSection
        val datas = ArrayList<ByteArray>()
        val starts = ArrayList<Int>()
        val counts = ArrayList<Int>()

        init {
            val head = m.record(h.inflIndex.toInt())
            val ih = IndxHeader(head)
            groupSection = Indx.tagSection(head, ih.headerLength)
            for (j in 0 until ih.count) {
                val d = m.record(h.inflIndex.toInt() + 1 + j)
                datas += d; starts += Indx.u32(d, 0x14).toInt(); counts += Indx.u32(d, 0x18).toInt()
            }
        }

        /** (registro, posição do índice no registro, contagem, índice local) para um índice global. */
        private fun locate(v0: Int): IntArray? {
            var v = v0; var i = 0
            while (i < counts.size && v >= counts[i]) { v -= counts[i]; i++ }
            return if (i == counts.size) null else intArrayOf(i, v)
        }

        private fun offsetOf(i: Int, local: Int): Int = Indx.u16(datas[i], starts[i] + 4 + 2 * local)

        /** Regras (bytes) do grupo [group]. */
        fun rulesOf(group: Int): List<Pair<ByteArray, IntRange>> {
            val loc = locate(group) ?: return emptyList()
            val (di, local) = loc[0] to loc[1]
            val d = datas[di]
            val off = offsetOf(di, local)
            if (off >= d.size) return emptyList()
            val tm = Indx.tagMap(groupSection, d, off + 1)
            val ruleIds = tm[0x1A] ?: return emptyList()
            return ruleIds.mapNotNull { rv ->
                val l = locate(rv) ?: return@mapNotNull null
                val rd = datas[l[0]]
                val ro = offsetOf(l[0], l[1])
                if (ro >= rd.size) return@mapNotNull null
                val len = rd[ro].toInt() and 0xFF
                if (ro + 1 + len > rd.size) return@mapNotNull null
                rd to (ro + 1 until ro + 1 + len)
            }
        }
    }

    /** Imagens maiores que isso não são guardadas (limite de leitura de uma linha do SQLite no Android). */
    const val MAX_IMAGE_BYTES = 1_000_000

    private val RecIndex = Regex("""\brecindex\s*=\s*"?(\d+)""", RegexOption.IGNORE_CASE)

    private fun readIndex(m: MobiFile, h: MobiHeader, text: RandomAccessFile, charset: Charset, onProgress: (Float) -> Unit, sink: DictionarySink): Int {
        val seenImages = HashSet<Int>()
        fun emitImages(html: String) {
            val first = h.firstImage ?: return
            for (mt in RecIndex.findAll(html)) {
                val n = mt.groupValues[1].toIntOrNull() ?: continue
                if (n < 1 || !seenImages.add(n)) continue
                val idx = first + n - 1
                if (idx >= m.recordCount) continue
                val data = runCatching { m.record(idx) }.getOrNull() ?: continue
                if (data.size > MAX_IMAGE_BYTES) continue
                val info = ImageSniffer.sniff(data) ?: continue          // ignora RESC, fontes e o que não for imagem
                sink.image(n, info.mime, info.width, info.height, data)
            }
        }
        val orthRec = h.orthIndex.toInt()
        val head = m.record(orthRec)
        val oh = IndxHeader(head)
        val tags = Indx.tagSection(head, oh.headerLength)
        val hasLength = tags.has(0x02)
        val ordt = oh.ordt2Table
        val infl = if (h.inflIndex != MobiHeader.NONE && h.inflIndex > 0 && h.inflIndex < m.recordCount) runCatching { Inflection(m, h) }.getOrNull() else null
        val textLen = text.length()

        // Dicionários sem comprimento por verbete: o fim de cada um é o início do seguinte.
        val starts: LongArray? = if (hasLength) null else sortedStarts(m, orthRec, oh, tags)

        var count = 0
        for (r in 0 until oh.count) {
            val d = m.record(orthRec + 1 + r)
            val ph = IndxHeader(d)
            val offs = ph.entryOffsets()
            for (j in 0 until ph.count) {
                val s = offs[j]; val e = offs[j + 1]
                val labelLen = d[s].toInt() and 0xFF
                if (s + 1 + labelLen > d.size) continue
                val map = runCatching { Indx.tagMap(tags, d, s + 1 + labelLen) }.getOrNull() ?: continue
                val start = map[0x01]?.firstOrNull()?.toLong() ?: continue   // entradas sem posição são nós intermediários do índice
                val len: Long = map[0x02]?.firstOrNull()?.toLong() ?: run {
                    val st = starts!!
                    val k = java.util.Arrays.binarySearch(st, start)
                    val nxt = if (k >= 0 && k + 1 < st.size) st[k + 1] else textLen
                    nxt - start
                }
                if (start < 0 || len <= 0 || start + len > textLen) continue
                val headword = label(d, s + 1, labelLen, ordt, oh.ordtType, charset)
                if (headword.isBlank()) continue
                val forms = if (infl != null) forms(infl, headword, map[0x2A]) else emptyList()
                val buf = ByteArray(len.toInt())
                text.seek(start); text.readFully(buf)
                val html = String(buf, charset)
                emitImages(html)
                sink.entry(DictEntry(headword, forms, start, html))
                count++
            }
            onProgress(0.6f + 0.4f * (r + 1) / oh.count)
        }
        return count
    }

    private fun sortedStarts(m: MobiFile, orthRec: Int, oh: IndxHeader, tags: Indx.TagSection): LongArray {
        val all = ArrayList<Long>()
        for (r in 0 until oh.count) {
            val d = m.record(orthRec + 1 + r)
            val ph = IndxHeader(d); val offs = ph.entryOffsets()
            for (j in 0 until ph.count) {
                val labelLen = d[offs[j]].toInt() and 0xFF
                val map = runCatching { Indx.tagMap(tags, d, offs[j] + 1 + labelLen) }.getOrNull() ?: continue
                map[0x01]?.firstOrNull()?.let { all += it.toLong() }
            }
        }
        return all.distinct().sorted().toLongArray()
    }

    private fun label(d: ByteArray, from: Int, len: Int, ordt: IntArray?, ordtType: Int, charset: Charset): String {
        if (ordt == null) return String(d, from, len, charset)
        val sb = StringBuilder()
        var p = 0
        while (p < len) {
            val off = if (ordtType == 0) ((d[from + p].toInt() and 0xFF) shl 8 or (d.getOrElse(from + p + 1) { 0 }.toInt() and 0xFF)).also { p += 2 }
            else (d[from + p].toInt() and 0xFF).also { p += 1 }
            sb.appendCodePoint(if (off < ordt.size) ordt[off] else off)
        }
        return sb.toString()
    }

    private fun forms(infl: Inflection, headword: String, groups: List<Int>?): List<String> {
        if (groups.isNullOrEmpty()) return emptyList()
        val word = headword.toByteArray(Charsets.UTF_8)
        val out = LinkedHashSet<String>()
        for (g in groups) {
            for ((rd, range) in runCatching { infl.rulesOf(g) }.getOrDefault(emptyList())) {
                val bytes = InflectionRules.apply(word, rd, range.first, range.last + 1) ?: continue
                val f = decodeStrict(bytes) ?: continue
                if (f != headword) out += f
            }
        }
        return out.toList()
    }

    private fun decodeStrict(b: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) { null }
}
