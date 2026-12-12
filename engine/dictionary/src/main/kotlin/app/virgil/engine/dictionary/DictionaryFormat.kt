package app.virgil.engine.dictionary

/** Erro de leitura de um arquivo de dicionário, com mensagem apropriada para o usuário (pt-BR). */
class DictionaryFormatException(message: String) : Exception(message)

/** Uma entrada do dicionário: palavra-chave, formas flexionadas e o HTML do verbete. */
class DictEntry(val headword: String, val forms: List<String>, val start: Long, val html: String)

/** Dados gerais de um dicionário, lidos sem decodificar todo o conteúdo. */
data class DictionaryInfo(
    val title: String,
    /** Código de idioma do Kindle (byte baixo): 9 = inglês, 22 = português, 12 = francês… 0 = não informado. */
    val inputLanguageId: Int,
    val outputLanguageId: Int,
    val author: String?,
    val publisher: String?,
)

/** Destino dos dados lidos (o armazenamento SQLite, nos testes uma lista). */
interface DictionarySink {
    fun entry(e: DictEntry)
    /** Imagem referenciada por algum verbete; [id] é o número usado em `<img recindex="id">`. Chamado uma vez por imagem. */
    fun image(id: Int, mime: String, width: Int, height: Int, data: ByteArray)
}

/** Reconhece imagens pelos primeiros bytes e lê as dimensões sem decodificar (testável fora do Android). */
object ImageSniffer {
    class Info(val mime: String, val width: Int, val height: Int)

    private fun u16le(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u16be(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun u32be(b: ByteArray, o: Int) = (u16be(b, o) shl 16) or u16be(b, o + 2)
    private fun i32le(b: ByteArray, o: Int) = u16le(b, o) or (u16le(b, o + 2) shl 16)

    fun sniff(b: ByteArray): Info? {
        if (b.size < 24) return null
        // GIF
        if (b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()) return Info("image/gif", u16le(b, 6), u16le(b, 8))
        // PNG
        if ((b[0].toInt() and 0xFF) == 0x89 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()) return Info("image/png", u32be(b, 16), u32be(b, 20))
        // BMP
        if (b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()) return Info("image/bmp", i32le(b, 18), kotlin.math.abs(i32le(b, 22)))
        // JPEG: procura o marcador SOFn
        if ((b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8) {
            var p = 2
            while (p + 9 < b.size) {
                if ((b[p].toInt() and 0xFF) != 0xFF) { p++; continue }
                val m = b[p + 1].toInt() and 0xFF
                if (m == 0xFF) { p++; continue }
                if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return Info("image/jpeg", u16be(b, p + 7), u16be(b, p + 5))
                if (m == 0xD8 || m in 0xD0..0xD7 || m == 0x01) { p += 2; continue }
                p += 2 + u16be(b, p + 2)
            }
            return null
        }
        return null
    }
}
