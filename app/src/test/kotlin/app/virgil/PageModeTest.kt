package app.virgil

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
import app.virgil.core.model.ReadingPreferences
import app.virgil.core.model.ThemeMode
import app.virgil.engine.books.BookFiles
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.importer.BookImporter
import app.virgil.engine.books.importer.ImportOutcome
import app.virgil.engine.books.importer.StagedFile
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.Span
import app.virgil.engine.books.model.SpanStyle
import app.virgil.feature.reader.PageContentTag
import app.virgil.feature.reader.PageReader
import app.virgil.feature.reader.Paginator
import app.virgil.feature.reader.ReaderRoute
import app.virgil.feature.reader.TextGestures
import app.virgil.feature.reader.annotate
import app.virgil.feature.reader.blockBox
import app.virgil.feature.reader.imageSlotPx
import app.virgil.feature.reader.paragraphGapOf
import app.virgil.feature.reader.readingBaseStyle
import app.virgil.feature.reader.styleFor
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 * Modo Página: paginação medida com o mesmo texto que a tela desenha, e o leitor de páginas de ponta a ponta
 * (passar para o lado, atravessar capítulos, tocar numa palavra no meio de um parágrafo que continua noutra página).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PageModeTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val words = ("however little known the feelings or views of such a man may be on his first entering a neighbourhood this truth " +
        "is so well fixed in the minds of the surrounding families that he is considered the rightful property of some one " +
        "or other of their daughters extraordinarily uncharacteristically internationalization misunderstanding").split(" ")

    private fun paragraph(i: Int, n: Int): String = (0 until n).joinToString(" ") { words[(i * 7 + it * 3) % words.size] }.replaceFirstChar { it.uppercase() } + "."

    /** Capítulo sintético com título, parágrafos de tamanhos variados, citação, lista, imagem, separador e um parágrafo enorme. */
    private fun chapter(): ChapterDoc {
        val blocks = mutableListOf<Block>()
        var pos = 0
        fun add(make: (Int) -> Block) { val b = make(pos); blocks += b; pos += b.text.length + 1 }
        add { Block(BlockType.Heading, it, "Capítulo Primeiro", level = 2) }
        repeat(12) { i -> add { Block(BlockType.Paragraph, it, paragraph(i, 25 + (i * 17) % 90), spans = listOf(Span(3, 20, SpanStyle.Italic), Span(30, 38, SpanStyle.Bold))) } }
        add { Block(BlockType.Quote, it, paragraph(3, 60), level = 1) }
        add { Block(BlockType.ListItem, it, paragraph(4, 45), level = 1) }
        add { Block(BlockType.Image, it, "", image = "img/x.jpg", alt = "ilustração") }
        add { Block(BlockType.Separator, it) }
        add { Block(BlockType.Paragraph, it, paragraph(5, 700)) }
        add { Block(BlockType.Heading, it, "Segunda parte", level = 2) }
        repeat(20) { i -> add { Block(BlockType.Paragraph, it, paragraph(i + 20, 10 + (i * 29) % 120)) } }
        return ChapterDoc(0, "Capítulo Primeiro", blocks)
    }

    private fun measurer(ctx: Context, d: Density) = TextMeasurer(createFontFamilyResolver(ctx), d, LayoutDirection.Ltr, 4)

    @Test fun paginacaoCobreOTextoSemPartirPalavrasECabeNaAltura() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = Density(3f, 1f)
        val doc = chapter()
        for ((w, h, size) in listOf(Triple(1080, 1700, 19f), Triple(900, 1100, 24f), Triple(1233, 2200, 15f))) {
            val prefs = ReadingPreferences(fontSizeSp = size)
            val style = readingBaseStyle(prefs, Language.EN_GB, Color.Black)
            val m = measurer(ctx, density)
            val layout = runBlocking { Paginator(m, density, style, prefs).paginate(doc, w, h) }
            val where = "w=$w h=$h size=$size"
            assertThat(layout.pages.size).isGreaterThan(3)

            // 1. os fragmentos de cada bloco, em ordem, reconstroem o bloco inteiro
            val covered = HashMap<Int, Int>()
            var lastBlock = -1
            layout.pages.forEach { page ->
                page.fragments.forEach { f ->
                    assertThat(f.blockIndex).isAtLeast(lastBlock)
                    lastBlock = f.blockIndex
                    val block = doc.blocks[f.blockIndex]
                    assertThat(f.from).isEqualTo(covered[f.blockIndex] ?: 0)
                    assertThat(f.to).isAtLeast(f.from)
                    covered[f.blockIndex] = f.to
                    // 2. nenhuma palavra é partida entre fragmentos
                    if (f.to in 1 until block.text.length) assertThat(block.text[f.to - 1].isLetterOrDigit() && block.text[f.to].isLetterOrDigit()).isFalse()
                }
            }
            doc.blocks.forEachIndexed { i, b -> assertThat(covered[i]).isEqualTo(b.text.length) }
            assertThat(layout.pages.flatMap { it.fragments }.count { doc.blocks[it.blockIndex].type == BlockType.Image }).isEqualTo(1)

            // 3. medidas de novo, fora do paginador, nenhuma página passa da altura
            val gap = with(density) { paragraphGapOf(prefs).toDp() }
            layout.pages.forEachIndexed { n, page ->
                var total = 0
                page.fragments.forEachIndexed { k, f ->
                    val block = doc.blocks[f.blockIndex]
                    val box = blockBox(block, f.blockIndex, prefs.horizontalMarginDp, gap)
                    total += when (block.type) {
                        BlockType.Image -> imageSlotPx(density, h)
                        BlockType.Separator -> 0
                        else -> {
                            val st = styleFor(block, style).let { if (f.from == 0) it else it.copy(textIndent = androidx.compose.ui.text.style.TextIndent.None) }
                            val text = annotate(block, null, Color.Transparent, Color.Transparent, null).subSequence(f.from, f.to)
                            val inset = with(density) { (box.startInset + box.endInset).roundToPx() }
                            val r = m.measure(text, st, constraints = Constraints(maxWidth = w - inset), skipCache = true)
                            with(density) { (if (f.from == 0) box.top.roundToPx() else 0) } + r.size.height +
                                (if (f.lastOfBlock && f.showBottomGap) with(density) { box.bottom.roundToPx() } else 0)
                        }
                    }
                }
                // separador (⁂ + 2×18dp) e as larguras de citação/lista variam por bloco: a folga é de uma linha
                val slack = with(density) { (prefs.fontSizeSp * 1.2f * 3f).toInt() }
                assertThat(total).isAtMost(h + slack)
                if (page.fragments.none { doc.blocks[it.blockIndex].type == BlockType.Separator }) assertThat(total).isAtMost(h)
            }

            // 4. ida e volta posição ↔ página: a página contém o offset (início ≤ offset < início da seguinte)
            for (offset in listOf(0, 1, 77, 1500, 6000, 12_345, doc.charCount - 1)) {
                val p = layout.pageContaining(offset)
                assertThat(layout.pages[p].startOffset).isAtMost(offset)
                if (p < layout.pages.lastIndex) assertThat(layout.pages[p + 1].startOffset).isGreaterThan(offset)
            }
            // o início de cada página volta para a própria página
            layout.pages.forEachIndexed { n, page -> if (n == 0 || page.startOffset > layout.pages[n - 1].startOffset) assertThat(layout.pageContaining(page.startOffset)).isAtLeast(n) }
            println("PAGINACAO $where páginas=${layout.pages.size}")
        }
    }

    @Test fun paginacaoDeCapituloGrandeEMedidaNoHost() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = Density(3f, 1f)
        val blocks = mutableListOf<Block>()
        var pos = 0
        repeat(900) { i -> val b = Block(BlockType.Paragraph, pos, paragraph(i, 40 + (i * 13) % 160)); blocks += b; pos += b.text.length + 1 }
        val doc = ChapterDoc(0, "Grande", blocks)
        val prefs = ReadingPreferences()
        val style = readingBaseStyle(prefs, Language.EN_GB, Color.Black)
        val m = measurer(ctx, density)
        val t0 = System.nanoTime()
        val layout = runBlocking { Paginator(m, density, style, prefs).paginate(doc, 1233, 2300) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("PAGINACAO-TEMPO caracteres=${doc.charCount} páginas=${layout.pages.size} tempo=${ms}ms (host, Robolectric)")
        assertThat(layout.pages.size).isGreaterThan(100)
    }

    @Test fun paginaAbreNoOffsetCortaNoFimDaPaginaEUmToqueNaContinuacaoAcertaAPalavra() {
        val doc = chapter()
        val starts = mutableListOf<Int>()
        val taps = mutableListOf<Pair<Int, Int>>()
        val gestures = TextGestures(onTap = { b, o -> taps += b to o; true }, onBackground = {}, onLongPress = { _, _ -> true }, onDrag = { _, _ -> }, onDragEnd = {})
        var heightPx = 0
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    heightPx = with(LocalDensity.current) { 891.dp.roundToPx() }
                    PageReader(
                        doc = doc, chapterTitle = "Capítulo Primeiro", language = Language.EN_GB, prefs = ReadingPreferences(),
                        selection = null, gestures = gestures, imagePath = { it }, marks = emptyMap(), note = null,
                        target = null, startOffset = 0, hasPrevious = false, nextChapterTitle = null, isLastChapter = true,
                        onVisibleAt = { starts += it }, onTargetConsumed = {}, onPreviousChapter = {}, onNextChapter = {}, onBookEnd = {},
                        topInset = 24.dp, bottomInset = 24.dp, coverBottomPx = 0,
                    )
                }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("1 / ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-claro.png")
        val first = compose.onNodeWithTag(PageContentTag).getBoundsInRoot()
        assertThat(first.bottom.value).isAtMost(891f - 24f - 44f + 1f)

        // vai passando páginas até uma que comece no meio de um parágrafo
        var turns = 0
        while (turns < 12) {
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitForIdle(); turns++
            val start = starts.lastOrNull() ?: 0
            val block = doc.blocks[doc.blockIndexAt(start)]
            if (start > block.start && block.type == BlockType.Paragraph && block.text.length > 3000) {
                val bounds = compose.onNodeWithTag(PageContentTag).getBoundsInRoot()
                assertThat(bounds.bottom.value).isAtMost(891f - 24f - 44f + 1f)
                taps.clear()
                compose.onNodeWithTag(PageContentTag).performTouchInput { click(Offset(width * 0.3f, 40f)) }
                compose.waitForIdle()
                assertThat(taps).hasSize(1)
                val (b, offset) = taps[0]
                assertThat(b).isEqualTo(doc.blockIndexAt(start))
                // o toque cai nas primeiras linhas da página, no texto da continuação (não no começo do parágrafo)
                assertThat(offset + block.start).isAtLeast(start)
                assertThat(offset + block.start).isAtMost(start + 200)
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-continuacao.png")
                return
            }
        }
        throw AssertionError("nenhuma página começou no meio do parágrafo longo (inícios: $starts)")
    }

    @Test fun leitorEmPaginaAtravessaCapitulosVoltaPeloFimEPoeAPalavraAcimaDoCartao() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        val files = BookFiles(tmp.newFolder("books"))
        val epub = tmp.newFile("pp.epub").also { writeEpub(it) }
        val bookId = runBlocking { (BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "pp.epub", "h", BookFormat.EPUB)) as ImportOutcome.Imported).bookId }
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        runBlocking { PreferencesStore(ctx).setReaderHintSeen(true) }
        runBlocking { prefs.update { setReadingMode(ReadingMode.Page) } }
        var dark by mutableStateOf(false)
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db), preferences = prefs, translator = null,
                        imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Chapter I", substring = false).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("1 / ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-livro-claro.png")
        dark = true; compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-livro-escuro.png")
        dark = false; compose.waitForIdle()

        // toque numa palavra da última linha da página: marca, abre o cartão e a página sobe para a palavra ficar acima dele
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(PageContentTag).fetchSemanticsNodes().isNotEmpty() }
        val before = compose.onNodeWithTag(PageContentTag).getBoundsInRoot().top
        compose.onNodeWithTag(PageContentTag).performTouchInput { val p = Offset(width * 0.12f, height - 44f); click(p) }   // um toque: abre o cartão
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Frase").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val during = compose.onNodeWithTag(PageContentTag).getBoundsInRoot().top
        println("PAGINA-CARTAO topo antes=$before durante=$during")
        assertThat(during.value).isLessThan(before.value)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-consulta.png")
        compose.onNodeWithContentDescription("Fechar").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Frase").fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(5_000) { compose.onNodeWithTag(PageContentTag).getBoundsInRoot().top == before }

        // passa as páginas até o capítulo II
        var swipes = 0
        while (compose.onAllNodesWithText("Mr. Bennet was among the earliest", substring = true).fetchSemanticsNodes().isEmpty() && swipes < 20) {
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitForIdle(); swipes++
            runCatching { compose.waitUntil(1_500) { compose.onAllNodesWithText("Mr. Bennet was among the earliest", substring = true).fetchSemanticsNodes().isNotEmpty() } }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-capitulo-2.png")
        compose.onNodeWithText("Mr. Bennet was among the earliest", substring = true).assertIsDisplayed()
        assertThat(swipes).isAtLeast(2) // o capítulo I tem mais de uma página

        // voltando de lado a partir da primeira página do capítulo II cai na última do capítulo I
        compose.onRoot().performTouchInput { swipeRight() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("I am thinking of his marrying one of them", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("I am thinking of his marrying one of them", substring = true).assertIsDisplayed()
        runBlocking { prefs.update { setReadingMode(ReadingMode.Scroll) } }
    }

    private class EchoWord : app.virgil.engine.translation.Translator {
        override val status = kotlinx.coroutines.flow.MutableStateFlow<app.virgil.engine.translation.EngineStatus>(app.virgil.engine.translation.EngineStatus.Ready(app.virgil.engine.translation.ModelCatalog.TranslateGemma4B))
        override fun translate(request: app.virgil.engine.translation.TranslationRequest) = kotlinx.coroutines.flow.flow {
            emit(app.virgil.engine.translation.TranslationEvent.Started)
            emit(app.virgil.engine.translation.TranslationEvent.Done(if (request.kind == app.virgil.core.model.SelectionKind.Word) "respondeu" else "[pt] " + request.text, fromCache = false, millis = 10))
        }
        override fun release() {}
    }

    /** Tradutor com cache próprio: a barra de tradução aparece quando algo fica pronto. */
    private class CachingWord : app.virgil.engine.translation.Translator {
        override val status = kotlinx.coroutines.flow.MutableStateFlow<app.virgil.engine.translation.EngineStatus>(app.virgil.engine.translation.EngineStatus.Ready(app.virgil.engine.translation.ModelCatalog.TranslateGemma4B))
        val cache: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private fun key(r: app.virgil.engine.translation.TranslationRequest) = "${r.kind}|${r.text}|${r.context}"
        override fun translate(request: app.virgil.engine.translation.TranslationRequest) = kotlinx.coroutines.flow.flow {
            cache += key(request)
            emit(app.virgil.engine.translation.TranslationEvent.Done(if (request.kind == app.virgil.core.model.SelectionKind.Word) "respondeu" else "[pt] " + request.text, fromCache = false, millis = 1))
        }
        override fun release() {}
        override suspend fun cached(requests: List<app.virgil.engine.translation.TranslationRequest>) = requests.map { key(it) in cache }
    }

    /**
     * A barra de tradução aparece (primeira tradução pronta) e some (caixa de marcação aberta); nada disso pode refazer as linhas
     * da página: o espaço da barra é reservado enquanto houver tradutor.
     */
    @Test fun barraDeTraducaoEACaixaNaoRefazemAsLinhasDaPagina() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        val files = BookFiles(tmp.newFolder("books"))
        val epub = tmp.newFile("bar.epub").also { writeEpub(it) }
        val bookId = runBlocking { (BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "bar.epub", "h", BookFormat.EPUB)) as ImportOutcome.Imported).bookId }
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        runBlocking { PreferencesStore(ctx).setReaderHintSeen(true) }
        runBlocking { prefs.update { setReadingMode(ReadingMode.Page); setTranslateAhead(false) } }   // sem a janela: a barra só nasce quando o teste pede
        val translator = CachingWord()
        val pre = app.virgil.feature.reader.ChapterPretranslator(translator, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = store, vocabulary = VocabularyRepository(db), preferences = prefs, translator = translator, pretranslator = pre,
                        imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(PageContentTag).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val before = pageHeight()
        assertThat(pre.coverage.value?.anyDone ?: false).isFalse()          // ainda sem barra
        pre.start(bookId, 0, Language.EN_GB, doc, fromBlock = 0, toBlock = 3)
        compose.waitUntil(15_000) { pre.coverage.value?.anyDone == true }
        compose.waitUntil(15_000) { !pre.state.value.running }
        compose.waitForIdle()
        assertThat(pageHeight()).isEqualTo(before)                           // a barra apareceu: a página não mudou
        compose.onNodeWithTag(PageContentTag).performTouchInput { click(Offset(width * 0.12f, height * 0.5f)) }
        compose.waitUntil(8_000) { compose.onAllNodesWithText("respondeu", substring = true).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(150)
        compose.onNodeWithTag(PageContentTag).performTouchInput { click(Offset(width * 0.12f, height * 0.5f)) }   // 2.º toque: mostra as opções de marcar
        compose.waitUntil(8_000) { compose.onAllNodesWithText("O que você quer marcar?").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertThat(pageHeight()).isEqualTo(before)                           // o cartão abriu (a barra some): a página não mudou
        runBlocking { prefs.update { setReadingMode(ReadingMode.Scroll); setTranslateAhead(true) } }
    }

    /** Altura de layout da página (os limites na tela ficam cortados quando a página sobe). */
    private fun pageHeight(): Int = compose.onNodeWithTag(PageContentTag).fetchSemanticsNode().size.height

    private fun footer(): Pair<Int, Int> {
        val re = Regex("(\\d+) / (\\d+)")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("/", substring = true).fetchSemanticsNodes().any { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { re.matches(it.text) } == true } }
        val t = compose.onAllNodesWithText("/", substring = true).fetchSemanticsNodes().flatMap { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty() }.first { re.matches(it.text) }.text
        val m = re.matchEntire(t)!!
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }

    /** Texto longo (um parágrafo da página) para reconhecer a página depois de trocar de modo. */
    private fun pageMarker(): String = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text))
        .fetchSemanticsNodes().flatMap { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }.map { it.text }.first { it.length > 120 }.take(48)

    @Test fun menuTrocaEntreRolagemEPaginaNaMesmaPosicao() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        val files = BookFiles(tmp.newFolder("books"))
        val epub = tmp.newFile("pp.epub").also { writeEpub(it) }
        val bookId = runBlocking { (BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "pp.epub", "h", BookFormat.EPUB)) as ImportOutcome.Imported).bookId }
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        runBlocking { PreferencesStore(ctx).setReaderHintSeen(true) }
        runBlocking { prefs.update { setReadingMode(ReadingMode.Page) } }
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db), preferences = prefs, translator = null,
                        imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(PageContentTag).fetchSemanticsNodes().isNotEmpty() }
        fun menu(item: String) {
            compose.onRoot().performTouchInput { click(Offset(8f, height * 0.5f)) }
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Mais opções").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Mais opções").performClick()      // o modo de leitura mora no menu "⋮"
            compose.onNodeWithText("Modo de leitura").performClick()
            compose.onNodeWithText(item).performClick()
        }
        // vai para a página 5 (o capítulo I tem 11 no tamanho de teste) e guarda um texto que só está nela
        repeat(4) { compose.onRoot().performTouchInput { swipeLeft() }; compose.waitForIdle() }
        compose.waitUntil(5_000) { footer().first == 5 }
        val (n, total) = footer()
        val marker = pageMarker()
        compose.waitForIdle(); Thread.sleep(1_500) // a posição da página chega ao view model antes da troca

        menu("Modo de rolagem")
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(PageContentTag).fetchSemanticsNodes().isEmpty() }
        assertThat(runBlocking { prefs.preferences.first().readingMode }).isEqualTo(ReadingMode.Scroll)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(marker, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(marker, substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pagina-para-rolagem.png")

        menu("Modo página")
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(PageContentTag).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val back = footer()
        println("TROCA-POSICAO página $n/$total → rolagem → página ${back.first}/${back.second}")
        assertThat(back.second).isEqualTo(total)
        assertThat(back.first).isEqualTo(n)
    }

    @Test fun tocarNumaPalavraNaoRefazAsLinhasDaPaginaEmNenhumEstilo() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        val files = BookFiles(tmp.newFolder("books"))
        val epub = tmp.newFile("pp.epub").also { writeEpub(it) }
        val bookId = runBlocking { (BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "pp.epub", "h", BookFormat.EPUB)) as ImportOutcome.Imported).bookId }
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        runBlocking { PreferencesStore(ctx).setReaderHintSeen(true) }
        runBlocking { prefs.update { setReadingMode(ReadingMode.Page) } }
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db), preferences = prefs, translator = EchoWord(),
                        imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(PageContentTag).fetchSemanticsNodes().isNotEmpty() }
        for (style in app.virgil.core.model.TranslationStyle.entries) {
            runBlocking { prefs.update { setTranslationStyle(style) } }
            compose.waitForIdle()
            val before = pageHeight()
            // palavras da última linha da página e do meio: a nota de cada estilo aparece e a altura da página não muda
            for (y in listOf(44f, null)) {
                compose.onNodeWithTag(PageContentTag).performTouchInput { click(Offset(width * 0.12f, y?.let { height - it } ?: (height * 0.5f))) }
                compose.waitUntil(8_000) { compose.onAllNodesWithText("respondeu", substring = true).fetchSemanticsNodes().isNotEmpty() }
                compose.waitForIdle()
                assertThat(pageHeight()).isEqualTo(before)
                compose.onAllNodesWithText("O que você quer marcar?").assertCountEquals(0)      // um toque abre o cartão sem as opções de marcar
                compose.onAllNodesWithText("Frase").assertCountEquals(1)
                compose.onNodeWithContentDescription("Fechar").performClick()
                compose.waitUntil(5_000) { compose.onAllNodesWithText("Frase").fetchSemanticsNodes().isEmpty() }
                compose.waitForIdle()
                assertThat(pageHeight()).isEqualTo(before)
            }
        }
        runBlocking { prefs.update { setTranslationStyle(app.virgil.core.model.TranslationStyle.Popover) } }
    }

    private fun writeEpub(file: File) {
        val long = (1..16).joinToString("") { "<p>${paragraph(it, 40 + it * 6)} “My dear Mr. Bennet,” said his lady to him one day.</p>" } +
            "<p>Mr. Bennet replied that he had not.</p><p>“My dear Mr. Bennet,” replied his wife, “how can you be so tiresome! You must know that I am thinking of his marrying one of them.”</p>"
        val entries = linkedMapOf(
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Pride and Prejudice</dc:title><dc:creator>Jane Austen</dc:creator><dc:language>en</dc:language></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            "OEBPS/nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="c1.xhtml">Chapter I</a></li><li><a href="c2.xhtml">Chapter II</a></li></ol></nav></body></html>""",
            "OEBPS/c1.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Chapter I</h2>$long</body></html>""",
            "OEBPS/c2.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Chapter II</h2><p>Mr. Bennet was among the earliest of those who waited on Mr. Bingley.</p></body></html>""",
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mime.size.toLong(); compressedSize = size; crc = CRC32().apply { update(mime) }.value })
            zip.write(mime); zip.closeEntry()
            entries.forEach { (n, c) -> zip.putNextEntry(ZipEntry(n)); zip.write(c.toByteArray()); zip.closeEntry() }
        }
    }
}
