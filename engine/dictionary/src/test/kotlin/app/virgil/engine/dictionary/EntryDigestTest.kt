package app.virgil.engine.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Análise de verbetes (traduções x exemplos). Os verbetes daqui são sintéticos, escritos só para imitar a forma de cada dicionário. */
class EntryDigestTest {
    private fun digest(html: String, translating: Boolean = true) = EntryAnalyzer.analyze(EntryHtml.parse(html), translating)

    private fun EntryView.glossTexts() = glosses.map { it.text }
    private fun EntryView.exampleText() = rich.spans.filter { it.style == RichText.Style.Example }.joinToString(" | ") { rich.text.substring(it.start, it.end).trim() }

    // dicionário com a tradução marcada (lang="pt"): o exemplo é um trecho em itálico que termina em ":"
    private val marked = """<div><b>tide</b> [taɪd] ■ <i>n.</i><br/><b>1</b> <span lang="pt">maré</span>; <span lang="pt">corrente</span> ♦ <i>the tide is out:</i> <span lang="pt">a maré está baixa</span><br/><b>2</b> (fig.) <span lang="pt">tendência</span><br/>■ <i>v.</i> <span lang="pt">fluir</span></div>"""

    @Test fun marcadoSeparaTraducoesDeExemplos() {
        val d = digest(marked)!!
        assertTrue(d.hasGlosses)
        assertEquals(listOf("maré", "corrente", "tendência", "fluir"), d.full.glossTexts())
        assertTrue(d.examplesHidden)
        assertTrue("o exemplo fica marcado", d.full.exampleText().contains("the tide is out"))
        assertFalse("a versão compacta não traz o exemplo", d.compact.rich.text.contains("the tide is out"))
        assertTrue(d.compact.rich.text.contains("maré") && d.compact.rich.text.contains("tendência"))
    }

    @Test fun resumoAgrupaPorClasseSemRepetir() {
        val d = digest(marked)!!
        assertEquals(listOf("n.", "v."), d.summary.map { it.pos })
        assertEquals(listOf("maré", "corrente", "tendência"), d.summary[0].glosses.map { it.text })
        assertEquals(listOf("fluir"), d.summary[1].glosses.map { it.text })
    }

    @Test fun compactoReposicionaOsTrechosMarcados() {
        val d = digest(marked)!!
        for (g in d.compact.glosses) assertEquals(g.text, d.compact.rich.text.substring(g.start, g.end))
        for (g in d.full.glosses) assertEquals(g.text, d.full.rich.text.substring(g.start, g.end))
    }

    @Test fun naoBilingueNaoEhAnalisado() {
        assertNull("dicionário de definições fica como veio", digest(marked, translating = false))
    }

    @Test fun semIdiomaDeSaidaSoAnalisaTraducaoMarcada() {
        val definicao = """<div><b>tide</b> ■ <i>n.</i> the rise and fall of the sea, caused by the moon; a current</div>"""
        assertNull("monolíngue sem idioma de saída não é cortado em vírgulas", EntryAnalyzer.analyze(EntryHtml.parse(definicao), translating = true, targetKnown = false))
        assertNotNull("com traduções marcadas continua valendo", EntryAnalyzer.analyze(EntryHtml.parse(marked), translating = true, targetKnown = false))
        assertNotNull("com o idioma de saída conhecido, o perfil sem marcas vale", EntryAnalyzer.analyze(EntryHtml.parse(definicao), translating = true, targetKnown = true))
    }

    @Test fun semTraducaoReconhecidaNaoEhAnalisado() {
        assertNull(digest("<div><b>tide</b> [taɪd] ■ <i>n.</i></div>"))
    }

    // dicionário sem marcas de idioma: a tradução é o texto simples; o exemplo é negrito + itálico
    private val plain = """<div><b>Haus</b> ■ <i>n.nt.</i> <-es, Häuser><br/><b>1</b> <i>(Gebäude)</i> casa <i>f.</i>; moradia <i>f.</i> <span><b><i>zu Hause sein</i></b></span> estar em casa<br/><b>2</b> [coloq.] lar, edifício</div>"""

    @Test fun semMarcasUsaOTextoSimplesEntreSeparadores() {
        val d = digest(plain)!!
        assertEquals(listOf("casa", "moradia", "lar", "edifício"), d.full.glossTexts().map { it.trim() })
        assertTrue(d.full.exampleText().contains("zu Hause sein"))
        assertTrue("a tradução do exemplo é parte do exemplo", d.full.exampleText().contains("estar em casa"))
        assertFalse(d.compact.rich.text.contains("zu Hause"))
    }

    @Test fun semMarcasNaoTomaGramaticaNemRotuloPorTraducao() {
        val d = digest(plain)!!
        val all = d.full.glossTexts().joinToString(" ")
        for (bad in listOf("Gebäude", "coloq", "Häuser", "n.nt")) assertFalse("'$bad' não é tradução", all.contains(bad))
    }

    @Test fun expressoesDepoisDoLosangoSaemDoCompacto() {
        val d = digest("""<div><b>lamp</b> ■ <i>n.</i> <span lang="pt">lâmpada</span><br/>♦ <i>lamp shade:</i> <span lang="pt">abajur</span></div>""")!!
        assertEquals(listOf("lâmpada"), d.full.glossTexts())
        assertTrue(d.examplesHidden)
        assertFalse(d.compact.rich.text.contains("abajur"))
        assertFalse("o losango sozinho não sobra", d.compact.rich.text.contains("♦"))
        assertTrue(d.compact.rich.text.contains("lâmpada"))
    }

    @Test fun losangoDeExemploNaMesmaLinhaTambemSai() {
        val d = digest("""<div><b>go</b> ■ <i>v.</i><br/><b>1</b> <span lang="pt">ir</span> ♦ <i>go home:</i> <span lang="pt">ir para casa</span></div>""")!!
        assertFalse(d.compact.rich.text.contains("♦"))
        assertTrue(d.compact.rich.text.contains("ir"))
    }

    @Test fun verbeteCurtoSemExemplosNaoEscondeNada() {
        val d = digest("""<div><b>cat</b> ■ <i>n.</i> <span lang="pt">gato</span></div>""")!!
        assertFalse(d.examplesHidden)
        assertEquals(d.full.rich.text, d.compact.rich.text)
    }

    @Test fun rotuloNoFimDaTraducaoNaoEntraNela() {
        val d = digest("""<div><b>port</b> ■ <i>n.</i> <span lang="pt">porto</span><small>NÁUTICA</small></div>""")!!
        assertEquals(listOf("porto"), d.full.glossTexts())
        assertTrue(d.full.rich.spans.any { it.style == RichText.Style.Label })
    }

    @Test fun traducaoEntreParentesesNaoContaComoGlosa() {
        val d = digest("""<div><b>fine</b> ■ <i>adj.</i> <span lang="pt">bom</span> (<span lang="pt">multa</span>)</div>""")!!
        assertEquals(listOf("bom"), d.full.glossTexts())
    }

    // ---------------------------------------------------------------- correspondência com a tradução da IA

    private fun gl(vararg t: String) = t.mapIndexed { i, s -> Gloss(i * 10, i * 10 + s.length, s, null) }

    @Test fun correspondenciaPorRadicalAcertaFormasFlexionadas() {
        val g = gl("responder", "retrucar", "reagir")
        assertEquals(listOf("responder"), EntryAnalyzer.matching(g, "ele respondeu").map { it.text })
        assertEquals(listOf("retrucar"), EntryAnalyzer.matching(g, "Retrucou com raiva").map { it.text })
    }

    @Test fun correspondenciaIgnoraAcentoECaixa() {
        assertEquals(listOf("maré"), EntryAnalyzer.matching(gl("maré", "corrente"), "A MARE subiu").map { it.text })
    }

    @Test fun correspondenciaDeVariasPalavrasExigeTodas() {
        val g = gl("ponto de vista", "opinião")
        assertEquals(emptyList<String>(), EntryAnalyzer.matching(g, "o ponto era claro").map { it.text })
        assertEquals(listOf("ponto de vista"), EntryAnalyzer.matching(g, "seu ponto de vista mudou").map { it.text })
    }

    @Test fun semCertezaNaoDestacaNada() {
        assertTrue(EntryAnalyzer.matching(gl("maré", "corrente"), "oceano").isEmpty())
        assertTrue(EntryAnalyzer.matching(gl("maré"), null).isEmpty())
        assertTrue(EntryAnalyzer.matching(gl("maré"), "   ").isEmpty())
    }

    @Test fun radicalNaoCurtaDemaisParaPalavrasPequenas() {
        // "mar" e "maré" não são a mesma palavra
        assertTrue(EntryAnalyzer.matching(gl("maré"), "o mar").isEmpty())
        assertEquals("casa", EntryAnalyzer.stem("casas"))   // plural simples de palavra curta ainda casa
    }
}
