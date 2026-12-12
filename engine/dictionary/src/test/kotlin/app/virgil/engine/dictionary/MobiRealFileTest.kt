package app.virgil.engine.dictionary

import app.virgil.engine.dictionary.mobi.MobiDictionaryReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Teste com um dicionário Kindle real. O arquivo é protegido por direitos autorais e NÃO faz parte do repositório:
 * aponte a variável de ambiente VIRGIL_TEST_MOBI para um dicionário inglês→português (o teste foi escrito com o
 * "Dicionário Moderno de Inglês-Português", Porto Editora, 2012).
 */
class MobiRealFileTest {
    private val path = System.getenv("VIRGIL_TEST_MOBI")

    @Test fun leVerbetesEFormasFlexionadas() {
        assumeTrue("defina VIRGIL_TEST_MOBI para rodar", path != null && File(path).exists())
        val f = File(path)
        val info = MobiDictionaryReader.inspect(f)
        println("título: ${info.title} | idiomas ${info.inputLanguageId}→${info.outputLanguageId}")
        assertEquals(9, info.inputLanguageId)
        val byWord = HashMap<String, MutableList<DictEntry>>()
        val imgs = HashMap<Int, ImageSniffer.Info>()
        val t0 = System.nanoTime()
        var n = 0
        val total = MobiDictionaryReader.read(f, File(System.getProperty("java.io.tmpdir"), "virgil-mobi-test"), sink = object : DictionarySink {
            override fun entry(e: DictEntry) { byWord.getOrPut(e.headword) { ArrayList() } += e; n++ }
            override fun image(id: Int, mime: String, width: Int, height: Int, data: ByteArray) { imgs[id] = ImageSniffer.Info(mime, width, height) }
        })
        println("$total verbetes lidos em ${(System.nanoTime() - t0) / 1_000_000} ms (JVM do host)")
        assertEquals(n, total)
        assertEquals(31622, total)
        assertEquals(listOf("abandoned", "abandoning", "abandons"), byWord["abandon"]!!.single().forms)
        assertTrue("went" in byWord["go"]!!.single().forms)
        assertTrue("mice" in byWord["mouse"]!!.single().forms)
        assertEquals(listOf("children"), byWord["child"]!!.single().forms)
        assertTrue(byWord["abacus"]!!.single().html.contains("ábaco"))
        assertTrue(byWord["lost"]!!.single().html.contains("perdido"))
        assertEquals(2, byWord["a"]!!.size)                 // homógrafos preservados
        // o Porto só tem imagens na parte inicial do livro (não dentro dos verbetes), então nenhuma é extraída
        assertTrue("imagens fora dos verbetes não são gravadas", imgs.isEmpty())
    }

    @Test fun extraiImagemDaParteInicialPeloMesmoCaminhoDosVerbetes() {
        assumeTrue("defina VIRGIL_TEST_MOBI para rodar", path != null && File(path).exists())
        app.virgil.engine.dictionary.mobi.MobiFile.open(File(path)).use { m ->
            val h = app.virgil.engine.dictionary.mobi.MobiHeader(m.record(0))
            val first = h.firstImage ?: error("o arquivo não declara imagens")
            // recindex 2 do Porto é o logotipo GIF da editora: o mesmo cálculo `primeiraImagem + N - 1` que os verbetes usam
            val info = ImageSniffer.sniff(m.record(first + 2 - 1))!!
            println("recindex 2 -> ${info.mime} ${info.width}x${info.height}")
            assertEquals("image/gif", info.mime); assertEquals(201, info.width)
        }
    }
}
