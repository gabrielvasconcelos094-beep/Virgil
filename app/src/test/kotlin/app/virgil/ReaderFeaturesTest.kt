package app.virgil

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.datastore.PreferencesStore
import app.virgil.core.designsystem.theme.VirgilTheme
import app.virgil.core.model.BookFormat
import app.virgil.core.model.Language
import app.virgil.core.model.ReadingMode
import app.virgil.core.model.ThemeMode
import app.virgil.core.model.WordTapMode
import app.virgil.engine.books.BookFiles
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.importer.BookImporter
import app.virgil.engine.books.importer.ImportOutcome
import app.virgil.engine.books.importer.StagedFile
import app.virgil.engine.dictionary.DictionaryHit
import app.virgil.engine.dictionary.DictionaryImage
import app.virgil.engine.dictionary.DictionarySource
import app.virgil.engine.dictionary.RichText
import app.virgil.feature.reader.ReaderRoute
import app.virgil.feature.reader.ReaderViewModel
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Destaques, notas de rodapé, busca, saltos, imagem ampliada e palavras do capítulo, no leitor de verdade com um EPUB sintético. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReaderFeaturesTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: VirgilDatabase
    private lateinit var files: BookFiles
    private var bookId = 0L
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val noted = "The lamplighter crossed the harbour before dusk.1 Nobody watched him go."
    private val second = "He carried a lantern, a ladder and a slender hope of supper."

    @Before fun setUp() = runBlocking {
        PreferencesStore(ctx).setReadingMode(ReadingMode.Scroll)
        PreferencesStore(ctx).setWordTapMode(WordTapMode.Pronounce)
        PreferencesStore(ctx).setReaderHintSeen(true)
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        files = BookFiles(tmp.newFolder("books"))
        val epub = tmp.newFile("lamp.epub").also(::writeEpub)
        bookId = (BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "lamp.epub", "h", BookFormat.EPUB)) as ImportOutcome.Imported).bookId
    }

    private var dark by mutableStateOf(false)

    private fun open(dictionary: DictionarySource? = null, speech: app.virgil.engine.speech.SpeechEngine? = null) {
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                        preferences = PreferencesRepository(PreferencesStore(ctx)), translator = null, dictionary = dictionary, speech = speech,
                        onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        waitText(noted)
    }

    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(text: String) = compose.waitUntil(10_000) { has(text) }
    private fun waitGone(text: String) = compose.waitUntil(10_000) { !has(text) }
    private fun shot(name: String) { compose.waitForIdle(); captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    private fun awaitMain(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            check(System.currentTimeMillis() < deadline) { "condição não satisfeita a tempo" }
            Thread.sleep(10)
        }
    }

    /** Toca exatamente no caractere [index] do parágrafo. */
    private fun tapChar(paragraph: String, index: Int) {
        val node = compose.onNodeWithText(paragraph)
        val out = ArrayList<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
        val box = out.first().getBoundingBox(index)
        node.performTouchInput { click(Offset(box.center.x, box.center.y)) }
    }

    private fun openControls() { compose.onNodeWithText(second).performTouchInput { click(Offset(width - 2f, height - 2f)) }; compose.waitForIdle()
        if (!has("Buscar")) { compose.onNodeWithText("0%").let { }; compose.onNodeWithText(second).performTouchInput { click(Offset(1f, height + 20f)) } }
        waitText("Buscar")
    }

    @Test fun destacarUmaFraseEscreverNotaEReencontrar() {
        open()
        tapChar(second, 5)
        waitText("Frase")
        assertThat(has("Destacar")).isFalse()                      // na palavra o cartão continua como era
        compose.onNodeWithText("Frase").performClick()
        waitText("Destacar")
        compose.onNodeWithText("Destacar").performClick()
        waitText("Escrever uma nota")
        shot("destaque-cartao")
        compose.onNodeWithText("Escrever uma nota").performClick()
        waitText("Nota (opcional)")
        compose.onNode(hasSetTextAction()).performTextInput("slender hope: esperança magra")
        compose.onNodeWithText("Azul").performClick()
        shot("destaque-editor")
        compose.onNodeWithText("Salvar").performClick()
        waitGone("Nota (opcional)")
        val h = runBlocking { db.highlights().observeForBook(bookId).first() }.single()
        assertThat(h.text).isEqualTo(second)
        assertThat(h.note).isEqualTo("slender hope: esperança magra")
        assertThat(h.color).isEqualTo("Blue")
        compose.onNodeWithContentDescription("Fechar").performClick()
        waitGone("Frase")
        dark = true; shot("destaque-texto-escuro"); dark = false; shot("destaque-texto-claro")
        // tocar numa palavra do trecho destacado mostra a nota no cartão
        tapChar(second, 5)
        waitText("esperança magra")
        compose.onNodeWithText("slender hope: esperança magra").performClick()
        waitText("Remover destaque")
        compose.onNodeWithText("Remover destaque").performClick()
        waitGone("esperança magra")
        assertThat(runBlocking { db.highlights().observeForBook(bookId).first() }).isEmpty()
    }

    @Test fun chamadaDeNotaAbreANotaEAPalavraAoLadoContinuaSendoConsulta() {
        open()
        tapChar(noted, noted.indexOf("1"))
        waitText("Until 1890 the lamps")
        assertThat(has("Frase")).isFalse()
        shot("nota-de-rodape")
        compose.onNodeWithContentDescription("Fechar nota").performClick()
        waitGone("Until 1890 the lamps")
        tapChar(noted, noted.indexOf("dusk") + 1)
        waitText("Frase")
        compose.onNodeWithText("Frase").performClick()
        // a frase termina no ponto: nem o número da nota nem a frase seguinte entram
        waitText("The lamplighter crossed the harbour before dusk.")
        compose.onNodeWithContentDescription("Fechar").performClick()
        waitGone("Parágrafo")
        // ir até a página da nota e voltar ao mesmo ponto
        tapChar(noted, noted.indexOf("1"))
        waitText("Abrir a página da nota")
        compose.onNodeWithText("Abrir a página da nota").performClick()
        waitText("Voltar ao começo")
        compose.onNodeWithText("Voltar ao começo").performClick()
        waitText(noted)
        waitGone("Voltar ao começo")
    }

    @Test fun buscarNoLivroPercorrerOcorrenciasEVoltar() {
        open()
        openControls()
        shot("controles-com-busca")
        compose.onNodeWithText("Buscar").performClick()
        waitText("Palavra ou trecho do livro")
        compose.onNode(hasSetTextAction()).performTextInput("CAFE")
        waitText("2 ocorrências")
        shot("busca")
        compose.onAllNodesWithText("café", substring = true)[0].performClick()
        waitText("1 de 2")
        shot("busca-no-texto")
        compose.onNodeWithContentDescription("Próxima ocorrência").performClick()
        waitText("2 de 2")
        compose.onNodeWithText("Voltar ao começo").performClick()
        waitText(noted)
        waitGone("2 de 2")
    }

    @Test fun imagemDoLivroAbreAmpliadaEFecha() {
        open()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("A map of the harbour").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("A map of the harbour").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Fechar imagem").fetchSemanticsNodes().isNotEmpty() }
        shot("imagem-ampliada")
        compose.onNodeWithContentDescription("Fechar imagem").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Fechar imagem").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun palavrasDoCapituloMostraAsIncomunsComATraducaoDoDicionario() {
        val dict = object : DictionarySource {
            override fun hasDictionaryFor(language: Language) = true
            override suspend fun lookup(language: Language, term: String): List<DictionaryHit> {
                if (term.lowercase() != "slender") return emptyList()
                val text = "slender adj. 1 delgado, esbelto"
                val at = text.indexOf("delgado"); val at2 = text.indexOf("esbelto")
                return listOf(DictionaryHit("d", "Dicionário de teste", "slender", RichText(text, listOf(RichText.Span(at, at + 7, RichText.Style.Lang), RichText.Span(at2, at2 + 7, RichText.Style.Lang))), translating = true))
            }
            override suspend fun image(dictionaryId: String, imageId: Int): DictionaryImage? = null
            override suspend fun entryAt(dictionaryId: String, position: Long): DictionaryHit? = null
        }
        open(dict)
        openControls()
        compose.onNodeWithContentDescription("Mais opções").performClick()
        waitText("Palavras do capítulo")
        compose.onNodeWithText("Palavras do capítulo").performClick()
        waitText("delgado, esbelto")
        assertThat(compose.onAllNodesWithContentDescription("Já conheço Nobody").fetchSemanticsNodes()).isEmpty()                          // comum: fora
        shot("palavras-do-capitulo")
        compose.onNodeWithContentDescription("Guardar slender").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("slender já está no vocabulário").fetchSemanticsNodes().isNotEmpty() }
        val row = runBlocking { db.vocabulary().find("en-GB", "slender")!! }
        assertThat(row.translation).isEqualTo("delgado, esbelto")
        assertThat(row.contextSentence).isEqualTo(second)
        compose.onNodeWithContentDescription("Já conheço slender").performClick()
        waitGone("delgado, esbelto")
        assertThat(runBlocking { db.vocabulary().find("en-GB", "slender")!!.state }).isEqualTo("Known")
    }

    @Test fun destaqueENotaTambemNoModoPagina() {
        runBlocking { PreferencesStore(ctx).setReadingMode(ReadingMode.Page); BookStore(db, files).addHighlight(bookId, 0, 10, 40, "x", app.virgil.core.model.HighlightColor.Lilac) }
        open()
        tapChar(noted, noted.indexOf("1"))
        waitText("Until 1890 the lamps")
        shot("pagina-nota-e-destaque")
    }

    /** Até a 1.4 abrir o livro no meio somava a posição inteira ao "lido na sessão". */
    @Test fun abrirNoMeioDoLivroNaoContaComoTextoLido() {
        val store = BookStore(db, files)
        runBlocking { val o = store.open(bookId)!!; store.savePosition(o, 1, 900) }
        var now = 1_000_000L
        lateinit var vm: ReaderViewModel
        compose.runOnUiThread { vm = ReaderViewModel(bookId, store, VocabularyRepository(db), PreferencesRepository(PreferencesStore(ctx)), null, null, null, null, clock = { now }) }
        awaitMain { vm.state.value.doc != null }
        compose.runOnUiThread { vm.onStartReading(); vm.onVisibleAt(900); now += 20_000; vm.onVisibleAt(1_300); now += 20_000; vm.onStopReading() }
        awaitMain { runBlocking { db.query("SELECT COUNT(*) FROM reading_sessions", null).use { it.moveToFirst(); it.getInt(0) } == 1 } }
        db.query("SELECT chars_advanced, pace_measured FROM reading_sessions", null).use { it.moveToFirst(); assertThat(it.getInt(0)).isEqualTo(400); assertThat(it.getInt(1)).isEqualTo(1) }
        androidx.lifecycle.ViewModelStore().apply { put("vm", vm) }.clear()   // vivo, continuaria ouvindo o StudyHandoff (objeto global)
    }

    private object QuietSpeech : app.virgil.engine.speech.SpeechEngine {
        override val ready = kotlinx.coroutines.flow.MutableStateFlow(true)
        override val speaking = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        override fun availability(language: app.virgil.core.model.Language) = app.virgil.engine.speech.VoiceAvailability.Ready
        override fun voices(language: app.virgil.core.model.Language) = emptyList<app.virgil.engine.speech.VoiceOption>()
        override fun speak(text: String, language: app.virgil.core.model.Language, rate: Float, voiceId: String?, id: String) {}
        override fun speakQueue(items: List<app.virgil.engine.speech.SpeechItem>, language: app.virgil.core.model.Language, rate: Float, voiceId: String?) {}
        override fun stop() {}
        override fun shutdown() {}
    }

    /** Em 393 dp o botão "Ouvir" do cartão ficava com uma letra por linha e "Copiar" saía da tela. */
    @Config(qualifiers = "w360dp-h740dp-xxhdpi")
    @Test fun telaEstreitaComLetraGrande() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        open(speech = QuietSpeech)
        openControls(); shot("estreita-controles")
        compose.onNodeWithText(noted).performTouchInput { click(Offset(1f, height - 1f)) }; compose.waitForIdle()
        tapChar(second, second.indexOf("ladder"))
        waitText("Ouvir")
        shot("estreita-cartao")
        val ouvir = compose.onNodeWithText("Ouvir").fetchSemanticsNode().boundsInRoot
        val copiar = compose.onNodeWithContentDescription("Copiar texto").fetchSemanticsNode().boundsInRoot
        val density = ctx.resources.displayMetrics.density
        assertThat(ouvir.height / density).isLessThan(72f)
        assertThat(copiar.right / density).isAtMost(360f)
        assertThat(copiar.width / density).isAtLeast(40f)
        compose.onNodeWithText("Frase").performClick()
        waitText("Destacar"); shot("estreita-frase")
    }

    // ------------------------------------------------------------------ EPUB sintético

    @Test fun abrirUmaPassagemDoCadernoGuardaOPontoDeLeitura() = runBlocking {
        val saved = noted.length + 10   // dentro do segundo parágrafo
        db.books().savePosition(app.virgil.core.database.entity.ReadingPositionEntity(bookId, 0, saved, 1))
        app.virgil.feature.reader.StudyHandoff.position.value = app.virgil.feature.reader.StudyHandoff.Position(bookId, 1, 0, visit = true)
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                ReaderRoute(
                    bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                    preferences = PreferencesRepository(PreferencesStore(ctx)), translator = null, dictionary = null,
                    onBack = {}, onOpenTranslationSettings = {},
                )
            }
        }
        runCatching { compose.waitUntil(10_000) { compose.onAllNodesWithText("Voltar", substring = true).fetchSemanticsNodes().isNotEmpty() } }.onFailure { shot("falha-visita"); throw it }
        shot("leitor-visita")
        // sair durante a visita não troca o ponto de leitura pelo da passagem (a gravação espera 1,2 s de tela parada)
        compose.mainClock.advanceTimeBy(3_000); Thread.sleep(1_500); compose.waitForIdle()
        assertThat(db.books().position(bookId)!!.let { it.chapterIndex to it.charOffset }).isEqualTo(0 to saved)
        compose.onNodeWithText("Voltar", substring = true).performClick()
        waitText(second)
    }

    private fun png(): ByteArray {
        val b = Bitmap.createBitmap(600, 360, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.rgb(226, 220, 200))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 96, 82); strokeWidth = 5f; style = Paint.Style.STROKE }
            drawCircle(300f, 180f, 120f, p); drawLine(40f, 320f, 560f, 60f, p); drawRect(60f, 60f, 200f, 150f, p)
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun writeEpub(f: File) {
        fun page(body: String) = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>$body</body></html>""".toByteArray()
        val filler = (1..14).joinToString("") { "<p>The road went on past the mill and the low stone wall, and the evening came down over it slowly, as it always had, day $it of the season.</p>" }
        val parts = linkedMapOf(
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            "c.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>The Lamplighter</dc:title><dc:creator>Test Author</dc:creator><dc:language>en-GB</dc:language></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/><item id="n" href="n.xhtml" media-type="application/xhtml+xml"/><item id="m" href="map.png" media-type="image/png"/></manifest><spine><itemref idref="a"/><itemref idref="b"/><itemref idref="n"/></spine></package>""".toByteArray(),
            "nav.xhtml" to page("""<nav epub:type="toc"><ol><li><a href="a.xhtml">The Harbour</a></li><li><a href="b.xhtml">The Road</a></li><li><a href="n.xhtml">Notes</a></li></ol></nav>"""),
            "a.xhtml" to page("""<h1>The Harbour</h1><p>The lamplighter crossed the harbour before dusk.<a id="r1" epub:type="noteref" href="n.xhtml#n1"><sup>1</sup></a> Nobody watched him go.</p><p>$second</p><p><img src="map.png" alt="A map of the harbour"/></p><p>The gulls had settled.</p>"""),
            "b.xhtml" to page("<h1>The Road</h1><p>At the café he asked for bread.</p>$filler<p>The café had closed by then.</p>"),
            "n.xhtml" to page("""<h1>Notes</h1><p id="n1"><a href="a.xhtml#r1">1</a>. Until 1890 the lamps were lit by hand.</p><p id="n2">2. Another note.</p>"""),
            "map.png" to png(),
        )
        ZipOutputStream(f.outputStream()).use { z ->
            val mt = "application/epub+zip".toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mt.size.toLong(); crc = CRC32().apply { update(mt) }.value }); z.write(mt); z.closeEntry()
            parts.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
    }
}
