package app.virgil.engine.dictionary

import app.virgil.core.model.Language
import app.virgil.engine.dictionary.mobi.InflectionRulesAccess
import app.virgil.engine.dictionary.mobi.MobiDictionaryReader

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
class DictionaryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val words = listOf(
        MiniMobi.Word("abandon", "<i>v.</i> abandonar; <i>n.</i> despreocupação"),
        MiniMobi.Word("Turkey", "<i>n.</i> Turquia"),
        MiniMobi.Word("turkey", "<i>n.</i> peru"),
        MiniMobi.Word("walk", "<i>v.</i> andar &amp; caminhar<br/>passeio"),
    )

    private fun library(): DictionaryLibrary = DictionaryLibrary(tmp.newFolder("dicts"), tmp.newFolder("cache"))

    private suspend fun DictionaryLibrary.importMini(en: Boolean = true) {
        val bytes = MiniMobi.build("Mini EN-PT", if (en) 9 else 0x0C, 0x16, words)
        import("mini.mobi") { ByteArrayInputStream(bytes) }
    }

    @Test fun leDicionarioMinimo() {
        val f = MiniMobi.write(tmp.root, "mini.mobi", MiniMobi.build("Mini EN-PT", 9, 0x16, words))
        val info = MobiDictionaryReader.inspect(f)
        assertEquals("Mini EN-PT", info.title); assertEquals(9, info.inputLanguageId); assertEquals(0x16, info.outputLanguageId)
        val got = ArrayList<String>()
        val n = MobiDictionaryReader.read(f, tmp.newFolder("w"), sink = object : DictionarySink {
            override fun entry(e: DictEntry) { got += e.headword }
            override fun image(id: Int, mime: String, width: Int, height: Int, data: ByteArray) = Unit
        })
        assertEquals(4, n); assertEquals(listOf("abandon", "Turkey", "turkey", "walk"), got)
    }

    @Test fun rejeitaArquivosInvalidos() {
        val notMobi = MiniMobi.write(tmp.root, "x.mobi", ByteArray(500) { 1 })
        try { MobiDictionaryReader.inspect(notMobi); fail() } catch (e: DictionaryFormatException) { assertTrue(e.message!!.contains("MOBI")) }
        val drm = MiniMobi.write(tmp.root, "drm.mobi", MiniMobi.build("X", 9, 0x16, words, encryption = 2))
        try { MobiDictionaryReader.inspect(drm); fail() } catch (e: DictionaryFormatException) { assertTrue(e.message!!.contains("DRM")) }
    }

    @Test fun importaEConsulta() = runBlocking {
        val lib = library()
        lib.importMini()
        assertTrue(lib.importState.value is ImportState.Done)
        assertEquals(1, lib.dictionaries.value.size)
        assertEquals(Language.EN_GB, lib.dictionaries.value[0].sourceLanguage)
        assertEquals(4, lib.dictionaries.value[0].entryCount)
        assertTrue(lib.hasDictionaryFor(Language.EN_GB)); assertTrue(!lib.hasDictionaryFor(Language.FR))

        val hit = lib.lookup(Language.EN_GB, "Abandon,").single()          // pontuação e caixa são normalizadas
        assertEquals("abandon", hit.headword); assertNull(hit.lemma)
        assertEquals("abandon v. abandonar; n. despreocupação", hit.body.text.replace("\n", " "))
        assertTrue(hit.body.spans.any { it.style == RichText.Style.Italic })
        assertEquals("walk v. andar & caminhar\npasseio", lib.lookup(Language.EN_GB, "walk").single().body.text)
        // homógrafos: o caso exato vem primeiro
        assertEquals(listOf("Turkey", "turkey"), lib.lookup(Language.EN_GB, "Turkey").map { it.headword })
        assertEquals(listOf("turkey", "Turkey"), lib.lookup(Language.EN_GB, "turkey").map { it.headword })
        // sem verbete → vazio (nunca inventa)
        assertTrue(lib.lookup(Language.EN_GB, "zzzz").isEmpty())
        // idioma diferente do dicionário → não consulta
        assertTrue(lib.lookup(Language.FR, "abandon").isEmpty())
        // flexão deduzida é sinalizada como aproximada
        val approx = lib.lookup(Language.EN_GB, "walked").single()
        assertEquals("walk", approx.lemma); assertTrue(approx.approximate)
    }

    @Test fun removeEDesativa() = runBlocking {
        val lib = library(); lib.importMini()
        val id = lib.dictionaries.value[0].id
        lib.setEnabled(id, false)
        assertTrue(lib.lookup(Language.EN_GB, "walk").isEmpty()); assertTrue(!lib.hasDictionaryFor(Language.EN_GB))
        lib.setEnabled(id, true); assertTrue(lib.lookup(Language.EN_GB, "walk").isNotEmpty())
        // persistência: nova instância sobre a mesma pasta enxerga o dicionário
        val again = DictionaryLibrary(java.io.File(tmp.root, "dicts"), java.io.File(tmp.root, "cache"))
        assertEquals(1, again.dictionaries.value.size)
        again.close()
        lib.remove(id)
        assertTrue(lib.dictionaries.value.isEmpty()); assertTrue(java.io.File(tmp.root, "dicts").listFiles()!!.isEmpty())
    }

    @Test fun falhaNaImportacaoNaoDeixaRestos() = runBlocking {
        val lib = library()
        lib.import("lixo.mobi") { ByteArrayInputStream(ByteArray(2000)) }
        assertTrue(lib.importState.value is ImportState.Failed)
        assertTrue(lib.dictionaries.value.isEmpty())
        assertTrue(java.io.File(tmp.root, "dicts").listFiles()!!.isEmpty())
    }

    @Test fun referenciaCruzadaPorPosicao() = runBlocking {
        val lib = library(); lib.importMini()
        val id = lib.dictionaries.value[0].id
        val first = lib.entryAt(id, 0)!!; assertEquals("abandon", first.headword)
        assertEquals("walk", lib.entryAt(id, 10_000)!!.headword)             // posição além do último início → último verbete
    }

    @Test fun regrasDeFlexao() {
        // regra Kindle: "\u0002gni" = inserir no fim "ing" (letras ao contrário)
        fun r(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        val ing = InflectionRulesAccess.apply("walk".toByteArray(), r(0x02, 'g'.code, 'n'.code, 'i'.code))
        assertEquals("walking", String(ing!!))
        // apagar 'e' final e inserir "ing": \u000b (recuar 1) ... \u0003 'e' depois \u0002 gni
        val making = InflectionRulesAccess.apply("make".toByteArray(), r(0x03, 'e'.code, 0x02, 'g'.code, 'n'.code, 'i'.code))
        assertEquals("making", String(making!!))
        // regra que apaga letra inexistente é descartada (não gera forma errada)
        assertNull(InflectionRulesAccess.apply("walk".toByteArray(), r(0x03, 'e'.code)))
    }

    @Test fun candidatasDeRaizEmIngles() {
        assertTrue("walk" in EnglishStems.candidates("walked")); assertTrue("stop" in EnglishStems.candidates("stopped"))
        assertTrue("make" in EnglishStems.candidates("making")); assertTrue("city" in EnglishStems.candidates("cities"))
    }

    @Test fun htmlDoVerbete() {
        val t = EntryHtml.parse("""<div height="25"><span><font size="+1"><b>go</b></font></span> [gəυ] <i>v.</i><br/><b>1</b> <span lang="pt">ir</span>; &lt;x&gt; <a filepos=0000000042>to lose</a></div>""")
        assertEquals("go [gəυ] v.\n1 ir; <x> to lose", t.text)
        assertTrue(t.spans.any { it.style == RichText.Style.Bold && t.text.substring(it.start, it.end) == "go" })
        val link = t.spans.single { it.style == RichText.Style.Link }
        assertEquals("to lose", t.text.substring(link.start, link.end)); assertEquals(42L, link.target)
    }
}
