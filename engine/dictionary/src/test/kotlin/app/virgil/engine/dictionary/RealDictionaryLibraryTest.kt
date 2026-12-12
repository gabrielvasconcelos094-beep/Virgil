package app.virgil.engine.dictionary

import app.virgil.core.model.Language
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Importação e consulta ponta a ponta com um dicionário Kindle real (VIRGIL_TEST_MOBI; fora do repositório). */
@RunWith(RobolectricTestRunner::class)
class RealDictionaryLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun importaEConsultaDeVerdade() = runBlocking {
        val path = System.getenv("VIRGIL_TEST_MOBI")
        assumeTrue("defina VIRGIL_TEST_MOBI para rodar", path != null && File(path).exists())
        val lib = DictionaryLibrary(tmp.newFolder("d"), tmp.newFolder("c"))
        val t0 = System.nanoTime()
        lib.import(File(path).name) { File(path).inputStream() }
        val importMs = (System.nanoTime() - t0) / 1_000_000
        val st = lib.importState.value
        assertTrue(st.toString(), st is ImportState.Done)
        val meta = lib.dictionaries.value.single()
        println("importação: $importMs ms (JVM do host) | ${meta.entryCount} verbetes, ${meta.formCount} formas | banco ${meta.sizeBytes / 1024} KB | origem ${File(path).length() / 1024} KB")
        assertEquals(31622, meta.entryCount)

        fun first(w: String) = runBlocking { lib.lookup(Language.EN_GB, w) }
        assertTrue(first("abacus").single().body.text.contains("ábaco"))
        assertTrue(first("lost").first().body.text.contains("perdido"))
        // formas flexionadas do próprio dicionário (não aproximadas)
        val went = first("went").first()
        assertTrue(went.body.text.contains("went") || went.headword == "went" || went.lemma == "go")
        for (w in listOf("mice", "abandoned", "went", "children", "levelled")) {
            val h = first(w).first(); println("  $w → verbete '${h.headword}' lema=${h.lemma} aproximado=${h.approximate}")
        }
        val viaForm = first("abandoned").first(); assertEquals("abandon", viaForm.headword); assertTrue(!viaForm.approximate)
        assertTrue(first("qwertyzzz").isEmpty())

        // latência de consulta (host, não aparelho)
        val words = listOf("abandon", "mice", "lost", "children", "walking", "level", "quickly", "xyzzy", "lot", "going")
        repeat(200) { for (w in words) first(w) }        // aquecimento
        val n = 3000
        val t1 = System.nanoTime()
        repeat(n / words.size) { for (w in words) first(w) }
        val perMs = (System.nanoTime() - t1) / 1e6 / n
        println("consulta: %.3f ms por palavra (média de %d, JVM do host; latência no aparelho não medida)".format(perMs, n))
        lib.close()
    }
}
