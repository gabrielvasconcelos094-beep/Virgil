package app.virgil.engine.dictionary

import app.virgil.core.model.Language
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** EPUB de dicionário convertido (sem `idx:entry`; negrito e itálico em classes de CSS): arquivo sintético, escrito para imitar essa forma. */
@RunWith(RobolectricTestRunner::class)
class CalibreEpubTest {
    @get:Rule val tmp = TemporaryFolder()

    private val css = ".bold{font-weight:bold}.italic{font-style:italic}.calibre9{font-size:0.75em}"
    private val body = """
        <div class="calibre1"><span class="c"><span class="calibre2"><span class="bold">nube</span></span></span> [ˈnube] <span class="italic">s.f.</span> <span xml:lang="pt">nuvem</span>
          <div class="calibre3">&#160;♦ <span class="italic">nube de verano</span> <span xml:lang="pt">pé-d'água</span></div></div>
        <div class="calibre1"><span class="c"><span class="calibre2"><span class="bold">río</span></span></span> [ˈrio] <span class="italic">s.m.</span> <span xml:lang="pt">rio</span></div>
        <p>Prefácio sem verbete.</p>
    """

    private fun epub(body: String = this.body, name: String = "calibre.epub"): File {
        val out = File(tmp.root, name)
        ZipOutputStream(out.outputStream()).use { z ->
            fun put(name: String, data: String) { z.putNextEntry(ZipEntry(name)); z.write(data.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("content.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Mini ES-PT</dc:title><dc:language>es</dc:language></metadata><manifest><item id="p1" href="p1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="p1"/></spine></package>""")
            put("style.css", css)
            put("p1.xhtml", """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title><link rel="stylesheet" href="style.css"/></head><body>$body</body></html>""")
        }
        return out
    }

    @Test fun epubConvertidoEhImportadoEOsEstilosViramMarcacaoDoVerbete() = runBlocking {
        val lib = DictionaryLibrary(tmp.newFolder("dicts"), tmp.newFolder("cache"))
        val f = epub()
        lib.import("es.epub") { f.inputStream() }
        assertTrue(lib.importState.value.toString(), lib.importState.value is ImportState.Done)
        val meta = lib.dictionaries.value.single()
        assertEquals(2, meta.entryCount)                    // o prefácio não é verbete
        assertEquals(Language.ES, meta.sourceLanguage)

        val nube = lib.lookup(Language.ES, "nube").single()
        assertTrue(nube.translating)
        val t = nube.body.text
        assertTrue(t.contains("nuvem") && t.contains("pé-d'água"))
        // o itálico e o idioma da tradução sobrevivem à conversão
        assertTrue(nube.body.spans.any { it.style == RichText.Style.Italic && t.substring(it.start, it.end).contains("s.f.") })
        assertTrue(nube.body.spans.any { it.style == RichText.Style.Lang && t.substring(it.start, it.end).contains("nuvem") })
        // e o verbete já passa pela análise: a tradução é "nuvem"; a expressão (♦) é exemplo e some da versão compacta
        val d = EntryAnalyzer.analyze(nube.body, nube.translating)!!
        assertEquals(listOf("nuvem"), d.full.glosses.map { it.text })
        assertTrue(d.examplesHidden)
        assertFalse(d.compact.rich.text.contains("pé-d'água"))
        assertEquals("rio", lib.lookup(Language.ES, "río").single().body.text.substringAfterLast(' '))
    }

    @Test fun dicionarioDeDefinicoesNaoEhMarcadoComoTraducao() = runBlocking {
        val lib = DictionaryLibrary(tmp.newFolder("d2"), tmp.newFolder("c2"))
        val bytes = MiniMobi.build("Mini EN-EN", 9, 9, listOf(MiniMobi.Word("tide", "<i>n.</i> the rise and fall of the sea")))
        lib.import("m.mobi") { java.io.ByteArrayInputStream(bytes) }
        val hit = lib.lookup(Language.EN_GB, "tide").single()
        assertFalse(hit.translating)
        assertEquals(null, EntryAnalyzer.analyze(hit.body, hit.translating))
    }

    @Test fun epubMonolingueSemIdiomaDeSaidaNaoViraTraducao() = runBlocking {
        val lib = DictionaryLibrary(tmp.newFolder("d3"), tmp.newFolder("c3"))
        val f = epub(
            """<div class="calibre1"><span class="c"><span class="calibre2"><span class="bold">nube</span></span></span> <span class="italic">s.f.</span> masa de vapor de agua, condensada, que flota en la atmósfera, y puede cubrir el cielo</div>""",
            "mono.epub",
        )
        lib.import("mono.epub") { f.inputStream() }
        assertTrue(lib.importState.value.toString(), lib.importState.value is ImportState.Done)
        val hit = lib.lookup(Language.ES, "nube").single()
        assertFalse(hit.targetKnown)
        assertEquals(null, EntryAnalyzer.analyze(hit.body, hit.translating, hit.targetKnown))
    }
}
