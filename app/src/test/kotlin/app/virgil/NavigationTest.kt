package app.virgil

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import app.virgil.core.model.BookFormat
import app.virgil.core.model.ReadingMode
import app.virgil.engine.books.importer.BookImporter
import app.virgil.engine.books.importer.ImportOutcome
import app.virgil.engine.books.importer.StagedFile
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Navegação entre os modos de leitura com o grafo real do app: abrir direto no modo salvo,
 * trocar de modo substituindo a tela e o Voltar sempre caindo na biblioteca.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class NavigationTest {
    @get:Rule(order = 0) val workManager = object : org.junit.rules.ExternalResource() {
        override fun before() = WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext<Context>())
    }
    @get:Rule(order = 1) val tmp = TemporaryFolder()

    private val container get() = (ApplicationProvider.getApplicationContext<Context>() as VirgilApplication).container

    private fun prepare(mode: ReadingMode) = runBlocking {
        // o banco do app é um só por processo: cada teste começa com a estante vazia
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.database.clearAllTables() }
        val epub = tmp.newFile("livro.epub")
        writeEpub(epub)
        val r = BookImporter(container.database, container.bookFiles, tmp.newFolder("stage")).import(StagedFile(epub, "livro.epub", "h", BookFormat.EPUB))
        check(r is ImportOutcome.Imported)
        container.preferences.update { setReadingMode(mode) }
        assertThat(container.preferences.preferences.first().readingMode).isEqualTo(mode)
    }

    @get:Rule(order = 2) val compose = createAndroidComposeRule<MainActivity>()

    private fun waitText(t: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
    private fun waitDesc(d: String) = compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(d).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(d: String) = compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(d).fetchSemanticsNodes().isEmpty() }
    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test fun abreNoModoFraseEVoltaParaABiblioteca() {
        prepare(ReadingMode.Sentence)
        waitText("Pride and Prejudice")          // a estante já lista o livro importado
        compose.onNodeWithText("Pride and Prejudice").performClick()
        waitDesc("Sair do modo frase")
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/modo-frase-claro.png")
        back()
        gone("Sair do modo frase")
        waitText("Pride and Prejudice")          // de volta à biblioteca, não ao leitor
        assertThat(compose.onAllNodesWithContentDescription("Modo de leitura").fetchSemanticsNodes()).isEmpty()
    }

    @Test fun trocaDeModoSubstituiATelaEOVoltarVaiParaABiblioteca() {
        prepare(ReadingMode.Sentence)
        waitText("Pride and Prejudice")
        compose.onNodeWithText("Pride and Prejudice").performClick()
        waitDesc("Sair do modo frase")

        // frase → parágrafo
        compose.onNodeWithContentDescription("Modo de leitura").performClick()
        compose.onNodeWithText("Modo parágrafo").performClick()
        waitDesc("Sair do modo parágrafo")
        assertThat(runBlocking { container.preferences.preferences.first().readingMode }).isEqualTo(ReadingMode.Paragraph)

        // parágrafo → rolagem (leitor)
        compose.onNodeWithContentDescription("Modo de leitura").performClick()
        compose.onNodeWithText("Modo de rolagem").performClick()
        waitText("Mr. Bennet replied that he had not.")

        // Voltar: uma vez só, direto para a biblioteca
        back()
        waitText("Pride and Prejudice")
        assertThat(compose.onAllNodesWithText("Mr. Bennet replied that he had not.").fetchSemanticsNodes()).isEmpty()
    }

    private fun writeEpub(file: File) {
        val entries = linkedMapOf(
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Pride and Prejudice</dc:title><dc:creator>Jane Austen</dc:creator><dc:language>en</dc:language></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""",
            "OEBPS/nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="c1.xhtml">Chapter I</a></li></ol></nav></body></html>""",
            "OEBPS/c1.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Chapter I</h2><p>Mr. Bennet replied that he had not.</p><p>This was invitation enough.</p></body></html>""",
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mime.size.toLong(); compressedSize = size; crc = CRC32().apply { update(mime) }.value })
            zip.write(mime); zip.closeEntry()
            entries.forEach { (n, c) -> zip.putNextEntry(ZipEntry(n)); zip.write(c.toByteArray()); zip.closeEntry() }
        }
    }
}
