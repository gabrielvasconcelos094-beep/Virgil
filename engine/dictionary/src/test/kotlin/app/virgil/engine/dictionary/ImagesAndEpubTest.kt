package app.virgil.engine.dictionary

import app.virgil.core.model.Language
import app.virgil.engine.dictionary.epub.EpubDictionaryReader
import app.virgil.engine.dictionary.mobi.MobiDictionaryReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** Imagens nos verbetes (MOBI e EPUB) e importação de dicionários EPUB com arquivos sintéticos. */
@RunWith(RobolectricTestRunner::class)
class ImagesAndEpubTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
    private fun gif(w: Int, h: Int): ByteArray = ByteArray(40).also { "GIF89a".toByteArray().copyInto(it); it[6] = w.toByte(); it[7] = (w shr 8).toByte(); it[8] = h.toByte(); it[9] = (h shr 8).toByte() }
    private fun library() = DictionaryLibrary(tmp.newFolder("dicts"), tmp.newFolder("cache"))

    @Test fun sniffReconheceFormatosESabeAsDimensoes() {
        assertEquals(listOf("image/gif", 4, 14), ImageSniffer.sniff(gif(4, 14))!!.let { listOf(it.mime, it.width, it.height) })
        assertEquals(listOf("image/png", 30, 12), ImageSniffer.sniff(png(30, 12))!!.let { listOf(it.mime, it.width, it.height) })
        val jpg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(50, 20, BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()
        assertEquals(listOf("image/jpeg", 50, 20), ImageSniffer.sniff(jpg)!!.let { listOf(it.mime, it.width, it.height) })
        assertNull(ImageSniffer.sniff(ByteArray(100) { 7 }))               // não é imagem (RESC, fonte…)
        assertNull(ImageSniffer.sniff(ByteArray(5)))
    }

    private val words = listOf(
        MiniMobi.Word("cat", "gato <img recindex=\"1\"/> felino"),
        MiniMobi.Word("map", "mapa <img recindex=\"2\"/>"),
        MiniMobi.Word("dog", "cão <img recindex=\"1\"/> <img recindex=\"9\"/>"),   // 9 não existe
    )

    @Test fun mobiGravaSoAsImagensReferenciadasENaoConfundeComOutrosRegistros() = runBlocking {
        val glyph = gif(4, 14); val figure = png(120, 90)
        val bytes = MiniMobi.build("EN-PT figs", 9, 0x16, words, images = listOf(glyph, figure, ByteArray(300) { 3 }))
        val lib = library()
        lib.import("figs.mobi") { ByteArrayInputStream(bytes) }
        assertTrue(lib.importState.value.toString(), lib.importState.value is ImportState.Done)
        assertEquals(2, lib.dictionaries.value[0].imageCount)               // o registro 3 (lixo) e o recindex 9 não entram
        val hit = lib.lookup(Language.EN_GB, "cat").single()
        val img = hit.body.images.single()
        assertEquals(RichText.IMAGE_CHAR, hit.body.text[img.start])
        assertEquals(4 to 14, img.width to img.height)
        assertArrayEquals(glyph, lib.image(hit.dictionaryId, img.target!!.toInt())!!.data)
        assertEquals("image/png", lib.image(hit.dictionaryId, 2)!!.mime)
        // recindex inexistente: o marcador some do texto e o resto fica intacto
        val dog = lib.lookup(Language.EN_GB, "dog").single().body
        assertEquals(1, dog.images.size); assertEquals(1, dog.text.count { it == RichText.IMAGE_CHAR })
        assertEquals("dog", lib.lookup(Language.EN_GB, "dog").single().headword)
        assertNull(lib.image(hit.dictionaryId, 77))
    }

    @Test fun plainTiraOsMarcadoresDeImagem() = runBlocking {
        val lib = library()
        lib.import("f.mobi") { ByteArrayInputStream(MiniMobi.build("t", 9, 0x16, words, images = listOf(gif(4, 14), png(10, 10)))) }
        val body = lib.lookup(Language.EN_GB, "cat").single().body
        assertTrue(body.plain().none { it == RichText.IMAGE_CHAR }); assertTrue(body.plain().contains("gato") && body.plain().contains("felino"))
    }

    @Test fun kf8PuroEhRecusadoComMensagemClara() {
        val f = MiniMobi.write(tmp.root, "kf8.azw3", MiniMobi.build("K", 9, 0x16, words, version = 8))
        try { MobiDictionaryReader.inspect(f); fail() } catch (e: DictionaryFormatException) { assertTrue(e.message!!.contains("KF8")) }
    }

    // ------------------------------------------------------------------ EPUB

    private fun epub(
        entries: String = DEFAULT_ENTRIES, withMarkup: Boolean = true, extra: Map<String, ByteArray> = mapOf("OEBPS/img/cat.png" to png(24, 24)),
        encryption: String? = null, lang: String = "<dc:language>en</dc:language><x-metadata><DictionaryInLanguage>en</DictionaryInLanguage><DictionaryOutLanguage>pt</DictionaryOutLanguage></x-metadata>",
    ): File {
        val out = File(tmp.root, "d${System.nanoTime()}.epub")
        ZipOutputStream(out.outputStream()).use { z ->
            fun put(name: String, data: ByteArray, stored: Boolean = false) {
                val e = ZipEntry(name)
                if (stored) { e.method = ZipEntry.STORED; e.size = data.size.toLong(); e.compressedSize = data.size.toLong(); e.crc = java.util.zip.CRC32().also { it.update(data) }.value }
                z.putNextEntry(e); z.write(data); z.closeEntry()
            }
            put("mimetype", "application/epub+zip".toByteArray(), stored = true)
            put("META-INF/container.xml", """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray())
            if (encryption != null) put("META-INF/encryption.xml", """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><EncryptedData xmlns="http://www.w3.org/2001/04/xmlenc#"><EncryptionMethod Algorithm="$encryption"/></EncryptedData></encryption>""".toByteArray())
            put("OEBPS/content.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Mini EPUB EN-PT</dc:title>$lang</metadata><manifest><item id="p1" href="pt1.xhtml" media-type="application/xhtml+xml"/><item id="p2" href="pt2.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="p1"/><itemref idref="p2"/></spine></package>""".toByteArray())
            val head = """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:idx="https://kindlegen.s3.amazonaws.com/AmazonKindlePublishingGuidelines.pdf"><head><title>x</title></head><body>"""
            val parts = entries.split("<!--page-->")
            put("OEBPS/pt1.xhtml", (head + parts[0] + "</body></html>").toByteArray())
            put("OEBPS/pt2.xhtml", (head + parts.getOrElse(1) { "" } + "</body></html>").toByteArray())
            for ((k, v) in extra) put(k, v)
        }
        return out
    }

    @Test fun epubLeVerbetesFormasImagensEReferenciasCruzadas() = runBlocking {
        val lib = library()
        val f = epub()
        assertTrue(EpubDictionaryReader.looksLikeEpub(f))
        lib.import("mini.epub") { f.inputStream() }
        assertTrue(lib.importState.value.toString(), lib.importState.value is ImportState.Done)
        val meta = lib.dictionaries.value.single()
        assertEquals("Mini EPUB EN-PT", meta.title); assertEquals(Language.EN_GB, meta.sourceLanguage)
        assertEquals(3, meta.entryCount); assertEquals(1, meta.imageCount)

        val cat = lib.lookup(Language.EN_GB, "cat").single()
        assertTrue(cat.body.text.contains("gato")); assertEquals(1, cat.body.images.size); assertEquals(24 to 24, cat.body.images[0].width to cat.body.images[0].height)
        assertTrue("a flexão <idx:infl> não aparece no texto", !cat.body.text.contains("cats"))
        // forma flexionada registrada no EPUB
        val viaForm = lib.lookup(Language.EN_GB, "cats").single()
        assertEquals("cat", viaForm.headword); assertEquals("cat", viaForm.lemma)
        // segundo <idx:orth> do mesmo verbete vira forma
        assertEquals("cat", lib.lookup(Language.EN_GB, "kitty").single().headword)
        // entidades HTML comuns sobrevivem
        assertTrue(lib.lookup(Language.EN_GB, "dog").single().body.text.contains("cão "))
        // referência cruzada entre arquivos do EPUB -> verbete certo
        val link = cat.body.spans.single { it.style == RichText.Style.Link }
        val dog = lib.entryAt(cat.dictionaryId, link.target!!)!!
        assertEquals("dog", dog.headword)
        // o verbete aberto por referência cruzada também traz as dimensões da imagem (sem elas o cartão não consegue reservar espaço)
        assertEquals(24 to 24, dog.body.images.single().let { it.width to it.height })
        // link externo vira texto simples
        assertEquals(1, cat.body.spans.count { it.style == RichText.Style.Link })
    }

    @Test fun referenciaParaAncoraInexistenteViraTexto() = runBlocking {
        val lib = library()
        val f = epub(entries = """<idx:entry><idx:orth value="a"><b>a</b></idx:orth> veja <a href="#nada">nada</a></idx:entry><idx:entry><idx:orth value="b"><b>b</b></idx:orth></idx:entry>""")
        lib.import("x.epub") { f.inputStream() }
        assertTrue(lib.lookup(Language.EN_GB, "a").single().body.spans.none { it.style == RichText.Style.Link })
    }

    @Test fun epubSemMimetypeNoInicioAindaEhLidoComoEpub() = runBlocking {
        val lib = library()
        val src = epub()
        val shuffled = File(tmp.root, "sem-mimetype.epub")
        java.util.zip.ZipFile(src).use { z ->
            ZipOutputStream(shuffled.outputStream()).use { out ->
                for (e in z.entries().toList().filter { it.name != "mimetype" } + z.getEntry("mimetype")) {
                    out.putNextEntry(ZipEntry(e.name)); out.write(z.getInputStream(e).readBytes()); out.closeEntry()
                }
            }
        }
        lib.import("m.epub") { shuffled.inputStream() }
        assertTrue(lib.importState.value.toString(), lib.importState.value is ImportState.Done)
    }

    @Test fun dicionarioDa03SemTabelaDeImagensContinuaFuncionando() = runBlocking {
        val lib = library()
        lib.import("old.mobi") { ByteArrayInputStream(MiniMobi.build("t", 9, 0x16, words, images = listOf(gif(4, 14), png(10, 10)))) }
        val id = lib.dictionaries.value.single().id
        lib.close()
        // simula um banco criado pela versão 0.3: sem a tabela images
        val dbFile = tmp.root.walkTopDown().first { it.name == "$id.db" }
        android.database.sqlite.SQLiteDatabase.openDatabase(dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TABLE images") }
        val reopened = DictionaryLibrary(dbFile.parentFile!!, tmp.newFolder("cache2"))
        val hit = reopened.lookup(Language.EN_GB, "cat").single()
        assertTrue(hit.body.images.isEmpty())                               // sem imagem guardada: o marcador some
        assertTrue(hit.body.text.contains("gato") && hit.body.text.none { it == RichText.IMAGE_CHAR })
        assertNull(reopened.image(id, 1))
        reopened.close()
    }

    @Test fun epubSemMarcacaoDeDicionarioEhRecusado() = runBlocking {
        val lib = library()
        val f = epub(entries = "<p>Era uma vez…</p>")
        lib.import("livro.epub") { f.inputStream() }
        val st = lib.importState.value
        assertTrue(st.toString(), st is ImportState.Failed && st.message.contains("idx:entry"))
        assertTrue(lib.dictionaries.value.isEmpty())
    }

    @Test fun epubComDrmEhRecusadoMasOfuscacaoDeFonteNao() {
        try { EpubDictionaryReader.inspect(epub(encryption = "http://www.w3.org/2001/04/xmlenc#aes128-cbc")); fail() } catch (e: DictionaryFormatException) { assertTrue(e.message!!.contains("DRM")) }
        assertEquals(9, EpubDictionaryReader.inspect(epub(encryption = "http://www.idpf.org/2008/embedding")).inputLanguageId)
    }

    @Test fun epubSemIdiomaDeDicionarioUsaOIdiomaDoLivro() {
        val info = EpubDictionaryReader.inspect(epub(lang = "<dc:language>fr</dc:language>"))
        assertEquals(0x0C, info.inputLanguageId); assertEquals(0, info.outputLanguageId)
    }

    @Test fun naoEhEpubNemMobi() = runBlocking {
        val lib = library()
        lib.import("lixo.txt") { ByteArrayInputStream(ByteArray(2000) { 'a'.code.toByte() }) }
        assertTrue(lib.importState.value is ImportState.Failed)
    }

    private companion object {
        const val DEFAULT_ENTRIES = """
<idx:entry name="default" scriptable="yes" spell="yes" id="e_cat"><idx:short><a id="cat"></a><idx:orth value="cat"><b>cat</b>
<idx:infl><idx:iform value="cats"/></idx:infl></idx:orth><idx:orth value="kitty"/><br/><i>n.</i> <span lang="pt">gato</span> <img src="img/cat.png" alt="gato"/>
veja <a href="pt2.xhtml#dog">dog</a> e <a href="http://exemplo.org/x">site</a>.</idx:short></idx:entry>
<idx:entry name="default" scriptable="yes" spell="yes"><idx:short><idx:orth value="bird"><b>bird</b></idx:orth><br/>pássaro <img src="img/missing.png"/></idx:short></idx:entry>
<!--page-->
<idx:entry name="default" scriptable="yes" spell="yes"><idx:short><a id="dog"></a><idx:orth value="dog"><b>dog</b></idx:orth><br/><span lang="pt">cão&#160;</span>&amp; amigo <img src="img/cat.png"/></idx:short></idx:entry>"""
    }
}
