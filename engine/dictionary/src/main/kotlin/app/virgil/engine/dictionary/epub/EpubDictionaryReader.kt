package app.virgil.engine.dictionary.epub

import app.virgil.engine.dictionary.DictEntry
import app.virgil.engine.dictionary.DictionaryFormatException
import app.virgil.engine.dictionary.DictionaryInfo
import app.virgil.engine.dictionary.DictionarySink
import app.virgil.engine.dictionary.ImageSniffer
import app.virgil.engine.dictionary.KindleLanguages
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipFile

/**
 * Leitor de dicionários em EPUB no formato de dicionário do Kindle: o texto traz a marcação `idx:`
 * (`idx:entry`, `idx:orth value="…"`, `idx:infl`/`idx:iform value="…"`) e o OPF declara
 * `DictionaryInLanguage`/`DictionaryOutLanguage` em `x-metadata`.
 *
 * Só lê o que a marcação diz: um EPUB comum (sem `idx:entry`) é recusado em vez de ter palavras adivinhadas.
 * As imagens são caminhos dentro do zip; recebem ids sequenciais e o HTML do verbete passa a usar `recindex="N"`,
 * o mesmo vocabulário do leitor de MOBI, para que a camada de exibição seja única.
 */
object EpubDictionaryReader {
    const val MAX_IMAGE_BYTES = 1_000_000

    /**
     * O arquivo é um zip (assinatura `PK\x03\x04`)? EPUBs feitos à mão ou por outras ferramentas nem sempre trazem o
     * `mimetype` no começo; o que falta de EPUB é dito por [inspect] (ex.: sem container.xml), em vez de um erro de MOBI.
     */
    fun looksLikeEpub(file: File): Boolean = runCatching {
        file.inputStream().use { ins ->
            val head = ByteArray(4)
            ins.read(head) == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3 && head[3].toInt() == 4
        }
    }.getOrDefault(false)

    private class Package(val opfPath: String, val title: String, val inLang: String?, val outLang: String?, val spine: List<String>)

    private val FontObfuscation = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

    fun inspect(file: File): DictionaryInfo = ZipFile(file).use { zip ->
        val pkg = readPackage(zip)
        val inId = KindleLanguages.idOf(pkg.inLang)
        if (inId == 0) throw DictionaryFormatException("Não foi possível identificar o idioma do dicionário no EPUB.")
        DictionaryInfo(pkg.title.ifBlank { file.nameWithoutExtension }, inId, KindleLanguages.idOf(pkg.outLang), null, null)
    }

    fun read(file: File, onProgress: (Float) -> Unit = {}, sink: DictionarySink): Int = ZipFile(file).use { zip ->
        val pkg = readPackage(zip)
        val docs = pkg.spine
        // Passagem 1: numera os verbetes e registra onde cada âncora está (referências cruzadas).
        val anchors = HashMap<String, Long>()
        var ordinal = 0L
        for ((i, path) in docs.withIndex()) {
            val doc = parse(zip, path) ?: continue
            var first = true
            for (e in doc.getElementsByTag("idx:entry")) {
                if (first) { anchors.putIfAbsent(path, ordinal); first = false }
                e.attr("id").takeIf { it.isNotEmpty() }?.let { anchors["$path#$it"] = ordinal }
                for (el in e.getAllElements()) {
                    el.attr("id").takeIf { it.isNotEmpty() }?.let { anchors["$path#$it"] = ordinal }
                    if (el.tagName() == "a") el.attr("name").takeIf { it.isNotEmpty() }?.let { anchors["$path#$it"] = ordinal }
                }
                ordinal++
            }
            onProgress(0.25f * (i + 1) / docs.size)
        }
        if (ordinal == 0L) throw DictionaryFormatException("Este EPUB não tem a marcação de dicionário do Kindle (idx:entry), então não é um dicionário que o Virgil consiga ler.")

        // Passagem 2: gera os verbetes.
        val images = HashMap<String, Int>()      // caminho no zip -> id
        val rejected = HashSet<String>()
        var emitted = 0; ordinal = 0L
        for ((i, path) in docs.withIndex()) {
            val doc = parse(zip, path) ?: continue
            for (e in doc.getElementsByTag("idx:entry")) {
                val start = ordinal++
                val orths = e.getElementsByTag("idx:orth")
                val headword = orths.firstNotNullOfOrNull { o -> o.attr("value").trim().ifEmpty { ownText(o) }.ifEmpty { null } } ?: continue
                val forms = LinkedHashSet<String>()
                for (o in orths) {
                    val v = o.attr("value").trim().ifEmpty { ownText(o) }
                    if (v.isNotEmpty() && v != headword) forms += v
                }
                for (f in e.getElementsByTag("idx:iform")) f.attr("value").trim().takeIf { it.isNotEmpty() }?.let { if (it != headword) forms += it }
                e.getElementsByTag("idx:infl").remove()
                rewriteMedia(e, path, zip, images, rejected, sink)
                rewriteLinks(e, path, anchors)
                for (x in e.getElementsByTag("idx:orth") + e.getElementsByTag("idx:short")) x.unwrap()
                sink.entry(DictEntry(headword, forms.toList(), start, e.html()))
                emitted++
            }
            onProgress(0.25f + 0.75f * (i + 1) / docs.size)
        }
        emitted
    }

    // ------------------------------------------------------------------ pacote

    private fun xmlDoc(ins: InputStream): Document = Jsoup.parse(ins, null, "", Parser.xmlParser()).also { it.outputSettings().prettyPrint(false) }

    private fun parse(zip: ZipFile, path: String): Document? {
        val entry = zip.getEntry(path) ?: return null
        return zip.getInputStream(entry).use { xmlDoc(it) }
    }

    private fun local(e: Element) = e.tagName().substringAfter(':').lowercase()

    private fun readPackage(zip: ZipFile): Package {
        zip.getEntry("META-INF/encryption.xml")?.let { enc ->
            val d = zip.getInputStream(enc).use { xmlDoc(it) }
            val bad = d.getAllElements().any { local(it) == "encryptionmethod" && it.attr("Algorithm") !in FontObfuscation }
            if (bad) throw DictionaryFormatException("Este EPUB tem proteção (DRM) e não pode ser importado.")
        }
        val container = zip.getEntry("META-INF/container.xml") ?: throw DictionaryFormatException("O arquivo não é um EPUB válido (falta o container.xml).")
        val opfPath = zip.getInputStream(container).use { xmlDoc(it) }.getAllElements().firstOrNull { local(it) == "rootfile" }?.attr("full-path")
            ?.takeIf { it.isNotEmpty() } ?: throw DictionaryFormatException("O arquivo não é um EPUB válido (sem arquivo OPF).")
        val opf = parse(zip, opfPath) ?: throw DictionaryFormatException("O arquivo OPF do EPUB não foi encontrado.")
        val all = opf.getAllElements()
        val manifest = HashMap<String, Pair<String, String>>()   // id -> (href, media-type)
        for (it in all) if (local(it) == "item") manifest[it.attr("id")] = it.attr("href") to it.attr("media-type")
        val spine = all.filter { local(it) == "itemref" }.mapNotNull { manifest[it.attr("idref")] }
            .filter { it.second.contains("html") || it.second.contains("xml") }
            .map { resolve(opfPath, it.first.substringBefore('#')) }
        if (spine.isEmpty()) throw DictionaryFormatException("O EPUB não tem páginas de texto.")
        fun meta(name: String) = all.firstOrNull { local(it) == name }?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val inLang = meta("dictionaryinlanguage") ?: meta("language")
        return Package(opfPath, meta("title") ?: "", inLang, meta("dictionaryoutlanguage"), spine)
    }

    // ------------------------------------------------------------------ conteúdo do verbete

    private fun ownText(o: Element): String {
        val c = o.clone(); c.getElementsByTag("idx:infl").remove(); return c.text().trim()
    }

    /** `<img src>` → `<img recindex="N"/>`; a imagem vai ao [sink] uma única vez. */
    private fun rewriteMedia(e: Element, doc: String, zip: ZipFile, ids: HashMap<String, Int>, rejected: HashSet<String>, sink: DictionarySink) {
        for (img in e.getElementsByTag("img").toList()) {
            val src = img.attr("src").substringBefore('#')
            val path = if (src.isEmpty()) null else resolve(doc, src)
            val id = path?.let { p ->
                ids[p] ?: run {
                    if (p in rejected) return@run null
                    val entry = zip.getEntry(p)
                    val data = entry?.takeIf { it.size in 1..MAX_IMAGE_BYTES.toLong() }?.let { zip.getInputStream(it).use { s -> s.readBytes() } }
                    val info = data?.let { ImageSniffer.sniff(it) }
                    if (data == null || info == null) { rejected += p; null }
                    else (ids.size + 1).also { n -> ids[p] = n; sink.image(n, info.mime, info.width, info.height, data) }
                }
            }
            if (id == null) img.remove() else {
                val alt = img.attr("alt")
                img.clearAttributes(); img.attr("recindex", id.toString()); if (alt.isNotEmpty()) img.attr("alt", alt)
            }
        }
    }

    /** `<a href="arquivo#id">` → `<a filepos="N">`; links externos ou sem destino viram texto simples. */
    private fun rewriteLinks(e: Element, doc: String, anchors: Map<String, Long>) {
        for (a in e.getElementsByTag("a").toList()) {
            val href = a.attr("href")
            if (href.isEmpty()) { if (a.childNodeSize() == 0) a.remove() else a.unwrap(); continue }
            val target = if (href.contains("://") || href.startsWith("mailto:")) null else {
                val file = if (href.substringBefore('#').isEmpty()) doc else resolve(doc, href.substringBefore('#'))
                val frag = href.substringAfter('#', "")
                // âncora que não existe: o link vira texto (abrir o primeiro verbete do arquivo seria um destino errado)
                if (frag.isEmpty()) anchors[file] else anchors["$file#$frag"]
            }
            if (target == null) a.unwrap() else { a.clearAttributes(); a.attr("filepos", target.toString()) }
        }
    }

    private fun resolve(base: String, rel: String): String = runCatching {
        URI("x:/" + base.replace(" ", "%20")).resolve(rel.replace(" ", "%20")).path.removePrefix("/").let { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
    }.getOrDefault(rel)
}
