package app.virgil.engine.dictionary

import app.virgil.engine.dictionary.epub.EpubDictionaryReader
import app.virgil.engine.dictionary.mobi.MobiDictionaryReader
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Cobertura da análise de verbetes (tradução x exemplos) em dicionários reais bilíngues: VIRGIL_TEST_DICTS, caminhos separados por ":"
 * (MOBI ou EPUB; fora do repositório), com as mesmas regras de idioma que a biblioteca usa. Só imprime contagens, nunca o conteúdo dos verbetes.
 */
class RealDigestCoverageTest {
    @Test fun quasetodoVerbeteTemTraducaoReconhecida() {
        val paths = System.getenv("VIRGIL_TEST_DICTS")?.split(':')?.filter { it.isNotBlank() && File(it).exists() }.orEmpty()
        assumeTrue("defina VIRGIL_TEST_DICTS para rodar", paths.isNotEmpty())
        for (p in paths) {
            val f = File(p)
            val epub = EpubDictionaryReader.looksLikeEpub(f)
            // os mesmos critérios que a biblioteca aplica ao verbete: idiomas do próprio arquivo
            val info = if (epub) EpubDictionaryReader.inspect(f) else MobiDictionaryReader.inspect(f)
            val translating = info.inputLanguageId != info.outputLanguageId
            val targetKnown = info.outputLanguageId != 0
            var total = 0; var with = 0; var hide = 0
            val sink = object : DictionarySink {
                override fun entry(e: DictEntry) {
                    total++
                    val d = EntryAnalyzer.analyze(EntryHtml.parse(e.html), translating, targetKnown)
                    if (d != null) { with++; if (d.examplesHidden) hide++ }
                }
                override fun image(id: Int, mime: String, width: Int, height: Int, data: ByteArray) {}
            }
            if (epub) EpubDictionaryReader.read(f, sink = sink)
            else MobiDictionaryReader.read(f, File(System.getProperty("java.io.tmpdir"), "vd-cov-${f.name.hashCode()}"), sink = sink)
            println("cobertura ${f.name.take(24)}…: bilíngue=$translating, idioma de saída conhecido=$targetKnown; $with de $total verbetes com tradução reconhecida (${100 * with / maxOf(total, 1)}%); $hide com exemplos ocultáveis")
            // dicionário de definições (mesmo idioma de entrada e saída): nenhum verbete pode ser tratado como tradução
            if (!translating) assertTrue("$p: monolíngue foi analisado", total > 0 && with == 0)
            else assertTrue("$p: cobertura baixa demais", total > 0 && with * 100 / total >= 90)
        }
    }
}
