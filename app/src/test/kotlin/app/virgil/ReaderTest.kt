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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.datastore.PreferencesStore
import app.virgil.core.designsystem.theme.VirgilTheme
import app.virgil.core.model.BookFormat
import app.virgil.core.model.ThemeMode
import app.virgil.engine.books.BookFiles
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.importer.BookImporter
import app.virgil.engine.books.importer.ImportOutcome
import app.virgil.engine.books.importer.StagedFile
import app.virgil.feature.reader.ReaderRoute
import app.virgil.core.model.Language
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.ModelCatalog
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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
 * Leitor de ponta a ponta: importa um EPUB real, abre o leitor, toca numa palavra e confere o
 * cartão de consulta; também salva no vocabulário. Gera capturas em app/build/outputs/roborazzi.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReaderTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: VirgilDatabase
    private lateinit var files: BookFiles
    private var bookId = 0L

    private val chapter1 = listOf(
        "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.",
        "However little known the feelings or views of such a man may be on his first entering a neighbourhood, this truth is so well fixed in the minds of the surrounding families, that he is considered the rightful property of some one or other of their daughters.",
        "“My dear Mr. Bennet,” said his lady to him one day, “have you heard that Netherfield Park is let at last?”",
        "Mr. Bennet replied that he had not.",
        "“But it is,” returned she; “for Mrs. Long has just been here, and she told me all about it.”",
        "Mr. Bennet made no answer.",
        "“Do you not want to know who has taken it?” cried his wife impatiently.",
        "“<i>You</i> want to tell me, and I have no objection to hearing it.”",
        "This was invitation enough.",
        "“Why, my dear, you must know, Mrs. Long says that Netherfield is taken by a young man of large fortune from the north of England; that he came down on Monday in a chaise and four to see the place, and was so much delighted with it, that he agreed with Mr. Morris immediately; that he is to take possession before Michaelmas, and some of his servants are to be in the house by the end of next week.”",
        "“What is his name?”",
        "“Bingley.”",
        "“Is he married or single?”",
        "“Oh! Single, my dear, to be sure! A single man of large fortune; four or five thousand a year. What a fine thing for our girls!”",
        "“How so? How can it affect them?”",
        "“My dear Mr. Bennet,” replied his wife, “how can you be so tiresome! You must know that I am thinking of his marrying one of them.”",
    )

    @Before fun setUp() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        // O DataStore é único no processo: sem isto, a fonte da palavra escolhida por um teste vazaria para os seguintes.
        PreferencesStore(ctx).setWordSource(app.virgil.core.model.WordTranslationSource.Ai)
        PreferencesStore(ctx).setWordTapMode(app.virgil.core.model.WordTapMode.Pronounce)
        PreferencesStore(ctx).setReadingMode(app.virgil.core.model.ReadingMode.Scroll)
        PreferencesStore(ctx).setReaderHintSeen(true)
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        files = BookFiles(tmp.newFolder("books"))
        val epub = tmp.newFile("pp.epub")
        writeEpub(epub)
        val r = BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "pp.epub", "h", BookFormat.EPUB))
        bookId = (r as ImportOutcome.Imported).bookId
    }

    // O banco em memória não é fechado aqui: a regra do Compose destrói a Activity depois do @After,
    // e o leitor ainda grava a posição ao parar (comportamento desejado no app).
    @After fun tearDown() = Unit

    private val sentenceText = "Mr. Bennet replied that he had not."

    /** Dois toques rápidos na mesma palavra (o segundo dentro da janela de 400 ms): o cartão passa a mostrar as opções de marcar. */
    private fun doubleTapWord(xFraction: Float = 0.18f, yFraction: Float = 0.3f) {
        compose.onAllNodesWithText(sentenceText)[0].performTouchInput {
            val p = androidx.compose.ui.geometry.Offset(width * xFraction, height * yFraction)
            click(p); advanceEventTime(60); click(p)
        }
    }

    private fun singleTapWord(xFraction: Float = 0.18f, yFraction: Float = 0.3f) {
        compose.onAllNodesWithText(sentenceText)[0].performTouchInput { click(androidx.compose.ui.geometry.Offset(width * xFraction, height * yFraction)) }
    }

    private fun waitBox() = compose.waitUntil(5_000) { compose.onAllNodesWithText("O que você quer marcar?").fetchSemanticsNodes().isNotEmpty() }
    private fun waitNoBox() = compose.waitUntil(5_000) { compose.onAllNodesWithText("O que você quer marcar?").fetchSemanticsNodes().isEmpty() }
    /** Fecha o cartão (ele cobre o rodapé, então um toque ali não chega ao fundo). */
    private fun closeByBackgroundTap() { compose.onNodeWithContentDescription("Fechar").performClick() }

    /** Um toque abre o cartão completo (tradução, transcrição, dicionário), sem opções de marcar. */
    private fun openCard(xFraction: Float = 0.42f, yFraction: Float = 0.3f) {
        singleTapWord(xFraction, yFraction)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Frase").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun setContentSimple(speech: app.virgil.engine.speech.SpeechEngine? = null, translator: Translator? = null) {
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                        preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                        translator = translator, speech = speech,
                        imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(sentenceText).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun dicaDePrimeiroUsoApareceUmaVezESomeComEntendi() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { PreferencesStore(ctx).setReaderHintSeen(false) }
        setContentSimple()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Entendi").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dica-primeiro-uso.png")
        compose.onNodeWithText("Entendi").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Entendi").fetchSemanticsNodes().isEmpty() }
        val seen = runBlocking { PreferencesStore(ctx).preferences.first().readerHintSeen }
        assertThat(seen).isTrue()
    }

    @Test fun tocarNumaPalavraTambemDispensaADica() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { PreferencesStore(ctx).setReaderHintSeen(false) }
        setContentSimple()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Entendi").fetchSemanticsNodes().isNotEmpty() }
        openCard()
        compose.waitUntil(5_000) { runBlocking { PreferencesStore(ctx).preferences.first().readerHintSeen } }
        closeByBackgroundTap()
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Entendi").fetchSemanticsNodes()).isEmpty()
    }

    /** Tradutor com cache próprio: o que foi traduzido fica "pronto" e a barra de tradução o mostra. */
    private class CachingTranslator : Translator {
        override val status = MutableStateFlow<EngineStatus>(EngineStatus.Ready(ModelCatalog.TranslateGemma4B))
        val cache: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private fun key(r: TranslationRequest) = "${r.kind}|${r.text}|${r.context}"
        override fun translate(request: TranslationRequest) = flow {
            cache += key(request); emit(TranslationEvent.Done("pt:" + request.text, false, 1))
        }
        override fun release() {}
        override suspend fun cached(requests: List<TranslationRequest>) = requests.map { key(it) in cache }
        override suspend fun forget(requests: List<TranslationRequest>) = requests.count { cache.remove(key(it)) }
    }

    /**
     * Capturas do leitor reorganizado (renderizadas no computador, não num aparelho): barra de tradução, controles, folha Traduzir,
     * em claro/escuro, 360 dp e fonte grande.
     */
    private fun capturasDoLeitor(tag: String, dark: Boolean, fontScale: Float) {
        val translator = CachingTranslator()
        val pre = app.virgil.feature.reader.ChapterPretranslator(translator, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        pre.start(bookId, 0, Language.EN_GB, doc, fromBlock = 0, toBlock = 8)
        awaitMain { !pre.state.value.running }
        compose.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, fontScale)) {
                VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        ReaderRoute(
                            bookId = bookId, store = store, vocabulary = VocabularyRepository(db),
                            preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                            translator = translator, pretranslator = pre,
                            imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("It is a truth", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { pre.coverage.value?.anyDone == true }
        compose.waitForIdle(); Thread.sleep(300)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/ux-leitor-barra-$tag.png")
        compose.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.5f, 6f)) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Traduzir").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/ux-leitor-controles-$tag.png")
        compose.onNodeWithText("Traduzir").performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Tradução do capítulo").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/ux-folha-traduzir-$tag.png")
    }

    @Test fun capturasLeitorClaro() = capturasDoLeitor("claro", dark = false, fontScale = 1f)
    @Test fun capturasLeitorEscuro() = capturasDoLeitor("escuro", dark = true, fontScale = 1f)
    @Test fun capturasLeitorFonteGrande() = capturasDoLeitor("fonte-2x", dark = false, fontScale = 2f)
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    @Test fun capturasLeitor360() = capturasDoLeitor("360dp", dark = false, fontScale = 1f)

    /** Modo B: um toque já fala e abre o cartão com as opções de marcar; ainda assim nada é marcado sem escolha. */
    @Test fun modoOferecerMostraAsOpcoesNoPrimeiroToqueESemMarcarNada() {
        runBlocking { PreferencesStore(ApplicationProvider.getApplicationContext()).setWordTapMode(app.virgil.core.model.WordTapMode.Offer) }
        val speech = FakeSpeech(java.util.Collections.synchronizedList(mutableListOf()))
        setContentSimple(speech)
        singleTapWord()
        waitBox()
        assertThat(speech.spoken.first()).isEqualTo("Bennet" to Language.EN_GB)
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-caixa-modo-b.png")
        compose.onAllNodesWithText("Frase").assertCountEquals(1)          // é o cartão completo, com tradução, transcrição e dicionário
        compose.onNodeWithText("Não conheço a pronúncia").performTouchInput { click() }
        awaitMain { runBlocking { db.vocabulary().find("en-GB", "bennet") }?.markKind == "Pronunciation" }
    }

    /** Modo A: o segundo toque fora da janela de 400 ms não é "dois toques": fecha o cartão, sem opções de marcar. */
    @Test fun segundoToqueLentoNaMesmaPalavraFechaOCartaoSemMarcar() {
        val speech = FakeSpeech(java.util.Collections.synchronizedList(mutableListOf()))
        setContentSimple(speech)
        singleTapWord()
        compose.waitUntil(5_000) { speech.spoken.size == 1 }
        Thread.sleep(600)
        singleTapWord()
        compose.waitForIdle()
        assertThat(compose.onAllNodesWithText("Frase").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("O que você quer marcar?").fetchSemanticsNodes()).isEmpty()
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()
    }

    /** Só tocar para ouvir não mexe em dado nenhum: palavra dada como conhecida por leitura continua exatamente como estava. */
    @Test fun tocarParaOuvirNaoEsqueceAPalavraConhecidaPorLeitura() {
        val words = chapter1[0].split(Regex("[^A-Za-z]+")).filter { it.length > 1 }
        val inserted = runBlocking { VocabularyRepository(db).markReadAsKnown(Language.EN_GB, words, bookId, 0) }
        assertThat(inserted).isGreaterThan(5)
        assertThat(runBlocking { db.vocabulary().observeReadCount().first() }).isEqualTo(inserted)
        val speech = FakeSpeech(java.util.Collections.synchronizedList(mutableListOf()))
        setContentSimple(speech)
        singleTapWord()
        compose.waitUntil(5_000) { speech.spoken.size == 1 }
        compose.waitForIdle(); Thread.sleep(400)
        assertThat(runBlocking { db.vocabulary().observeReadCount().first() }).isEqualTo(inserted)   // nenhuma linha esquecida
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()   // e nenhuma entrada nova
    }

    @Test fun leitorAbreTocaPalavraESalva() {
        val vocab = VocabularyRepository(db)
        var dark by mutableStateOf(false)
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = vocab,
                        preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                        translator = null,
                        imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Mr. Bennet replied that he had not.").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-claro.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-escuro.png")
        dark = false

        // Um toque: abre o cartão completo (tradução, Frase/Parágrafo) e NÃO mostra opções de marcar nem marca nada.
        singleTapWord()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Frase").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Tradução local ainda não disponível: nenhum modelo de tradução instalado.").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-consulta.png")
        assertThat(compose.onAllNodesWithText("O que você quer marcar?").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes()).isEmpty()
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()
        closeByBackgroundTap()
        compose.waitForIdle()

        // Dois toques rápidos na mesma palavra: o cartão mostra as três marcas, "Já sei" só quando já há marca.
        doubleTapWord()
        waitBox()
        compose.onNodeWithText("Não conheço o significado").assertIsDisplayed()
        compose.onNodeWithText("Não conheço a pronúncia").assertIsDisplayed()
        compose.onNodeWithText("Tenho dificuldade com ambos").assertIsDisplayed()
        compose.onNodeWithText("Frase").assertIsDisplayed()                   // continua o cartão completo
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-caixa-marcacao.png")
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()   // ver as opções não marca

        // Escolher "Não conheço o significado" grava uma vez; o realce é a confirmação.
        compose.onNodeWithText("Não conheço o significado").performTouchInput { click() }
        fun entry() = runBlocking { db.vocabulary().find("en-GB", "bennet")!! }
        awaitMain { runBlocking { db.vocabulary().find("en-GB", "bennet") } != null }
        val saved = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }
        assertThat(saved).hasSize(1)
        assertThat(saved[0].term).isEqualTo("Bennet")
        assertThat(saved[0].context_sentence).isEqualTo(sentenceText)
        assertThat(saved[0].book_id).isEqualTo(bookId)
        assertThat(entry().markKind).isEqualTo("Meaning")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-marcado.png")

        // Trocar a marca no próprio cartão: "não conheço a pronúncia" (sem duplicar a palavra).
        compose.onNodeWithText("Não conheço a pronúncia").performTouchInput { click() }
        awaitMain { entry().markKind == "Pronunciation" }
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).hasSize(1)

        // "Tenho dificuldade com ambos" é uma categoria nova, salva e realçada como as outras.
        compose.onNodeWithText("Tenho dificuldade com ambos").performTouchInput { click() }
        awaitMain { entry().markKind == "Both" }
        assertThat(runBlocking { vocab.marks(app.virgil.core.model.Language.EN_GB).first() }).containsExactly("bennet", app.virgil.core.model.MarkKind.Both)
        assertThat(entry().lookupCount).isEqualTo(1)

        // "Já sei": o realce some e a palavra continua no vocabulário como conhecida.
        compose.onNodeWithText("Já sei").performTouchInput { click() }
        awaitMain { entry().state == "Known" }
        assertThat(runBlocking { vocab.marks(app.virgil.core.model.Language.EN_GB).first() }).isEmpty()

        // Marcar de novo traz a palavra de volta ao realce.
        compose.waitForIdle(); Thread.sleep(500)
        doubleTapWord(); waitBox()
        compose.onNodeWithText("Não conheço o significado").performTouchInput { click() }
        awaitMain { entry().state != "Known" && entry().markKind == "Meaning" }
        assertThat(runBlocking { vocab.marks(app.virgil.core.model.Language.EN_GB).first() }).containsExactly("bennet", app.virgil.core.model.MarkKind.Meaning)

        // Frase/Parágrafo no mesmo cartão.
        compose.onNodeWithText("Frase").performTouchInput { click() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-frase.png")
    }

    /** Tradutor determinístico: verifica o fluxo da interface sem depender do modelo. */
    private class FakeTranslator : Translator {
        override val status = MutableStateFlow<EngineStatus>(EngineStatus.Ready(ModelCatalog.TranslateGemma4B))
        val requests = mutableListOf<TranslationRequest>()
        override fun translate(request: TranslationRequest) = flow {
            requests += request
            emit(TranslationEvent.Started)
            val text = mapOf("replied" to "respondeu").getOrElse(request.text) { "O Sr. Bennet respondeu que não." }
            emit(TranslationEvent.Done(text, fromCache = false, millis = 850))
        }
        override fun release() {}
    }

    /** Voz de teste: registra a ordem dos eventos (fala antes da tradução). */
    private class FakeSpeech(private val log: MutableList<String>) : app.virgil.engine.speech.SpeechEngine {
        override val ready = MutableStateFlow(true)
        override val speaking = MutableStateFlow<String?>(null)
        val spoken = mutableListOf<Pair<String, Language>>()
        override fun availability(language: Language) = app.virgil.engine.speech.VoiceAvailability.Ready
        override fun voices(language: Language) = emptyList<app.virgil.engine.speech.VoiceOption>()
        override fun speak(text: String, language: Language, rate: Float, voiceId: String?, id: String) {
            log += "fala:$text"; spoken += text to language; speaking.value = id
        }
        val queues = mutableListOf<List<app.virgil.engine.speech.SpeechItem>>()
        override fun speakQueue(items: List<app.virgil.engine.speech.SpeechItem>, language: Language, rate: Float, voiceId: String?) {
            queues += items; log += "fila:${items.size}"; speaking.value = items.first().id
        }
        override fun stop() { speaking.value = null }
        override fun shutdown() {}
    }

    @Test fun leituraDoCapituloEmVozAltaComecaNoBlocoVisivelEParaSemApagarNada() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        val speech = FakeSpeech(mutableListOf())
        // O view model é limpo no fim: vivo, ele continuaria ouvindo o StudyHandoff (objeto global) e atrapalharia os outros testes.
        val owner = androidx.lifecycle.ViewModelStore()
        val vm = androidx.lifecycle.ViewModelProvider(owner, object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>, extras: androidx.lifecycle.viewmodel.CreationExtras): T =
                app.virgil.feature.reader.ReaderViewModel(bookId, store, VocabularyRepository(db), PreferencesRepository(PreferencesStore(ctx)), EchoTranslator(), speech, null, null) as T
        })[app.virgil.feature.reader.ReaderViewModel::class.java]
        try { leituraEmVozAlta(vm, speech, doc) } finally { owner.clear() }
    }

    private fun leituraEmVozAlta(vm: app.virgil.feature.reader.ReaderViewModel, speech: FakeSpeech, doc: app.virgil.engine.books.model.ChapterDoc) {
        awaitMain { vm.state.value.doc != null }
        // lendo desde o começo do capítulo
        vm.readAloud()
        val all = speech.queues.single()
        assertThat(all).isNotEmpty()
        assertThat(all.all { it.id.startsWith(app.virgil.feature.reader.READ_ALOUD) }).isTrue()
        assertThat(all.map { it.text }).contains("Mr. Bennet replied that he had not.")
        assertThat(vm.speaking.value).isEqualTo(all.first().id)
        vm.stopReadAloud()
        assertThat(vm.speaking.value).isNull()

        // com um bloco posterior na tela, a leitura começa nele e os anteriores ficam de fora
        val later = doc.blocks.first { it.text == "Mr. Bennet replied that he had not." }
        vm.onVisibleAt(later.start)
        vm.readAloud()
        val fromLater = speech.queues.last()
        assertThat(fromLater.first().text).isEqualTo("Mr. Bennet replied that he had not.")
        assertThat(fromLater.size).isLessThan(all.size)
        assertThat(fromLater.first().id).isEqualTo("ra:${doc.blockIndexAt(later.start)}:0")
        // parar a leitura não toca na fala de uma palavra (outro id)
        speech.speaking.value = "0:1:5"
        vm.stopReadAloud()
        assertThat(speech.speaking.value).isEqualTo("0:1:5")
    }

    @Test fun traducaoApareceNoCartaoESalvaAutomaticamente() {
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val fake = object : Translator by FakeTranslator() {
            override fun translate(request: TranslationRequest) = flow {
                log += "traducao:${request.text}"
                emit(TranslationEvent.Started)
                kotlinx.coroutines.delay(300)
                emit(TranslationEvent.Done("respondeu", fromCache = false, millis = 300))
            }
        }
        val speech = FakeSpeech(log)
        val ipa = app.virgil.engine.speech.AssetIpaSource(ApplicationProvider.getApplicationContext())
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                        preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                        translator = fake, imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                        speech = speech, ipa = ipa,
                    )
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Mr. Bennet replied that he had not.").fetchSemanticsNodes().isNotEmpty() }
        // Um toque fala a palavra na hora, traduz e abre o cartão completo; nada é salvo sozinho.
        singleTapWord(0.42f, 0.5f)
        compose.waitUntil(5_000) { speech.spoken.isNotEmpty() }
        compose.waitUntil(5_000) { log.contains("traducao:replied") }
        assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Frase").fetchSemanticsNodes().isNotEmpty() }
        // Ordem: áudio já pedido → IPA do léxico → tradução quando pronta.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("/ɹɪˈplaɪd/").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("respondeu").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Salvar no vocabulário").performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-traducao.png")
        assertThat(speech.spoken.first()).isEqualTo("replied" to Language.EN_GB)
        assertThat(log.indexOf("fala:replied")).isLessThan(log.indexOf("traducao:replied"))
        // Repetir pelo cartão: o botão alterna entre ouvir e parar.
        val spokenBefore = speech.spoken.size
        compose.onNodeWithText("Parar").performTouchInput { click() }
        compose.waitUntil(2_000) { compose.onAllNodesWithText("Ouvir").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ouvir").performTouchInput { click() }
        compose.waitForIdle()
        assertThat(speech.spoken.size).isEqualTo(spokenBefore + 1)
        val saved = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }
        assertThat(saved.single().translation).isEqualTo("respondeu")
    }

    private fun miniLibrary(reply: String = "<i>v.</i> responder; <i>n.</i> resposta"): app.virgil.engine.dictionary.DictionaryLibrary {
        val lib = app.virgil.engine.dictionary.DictionaryLibrary(tmp.newFolder(), tmp.newFolder())
        val bytes = MiniMobi.build(
            "Mini EN-PT / Teste", 9, 0x16,
            listOf(
                MiniMobi.Word("Bennet", "[ˈbɛnɪt] <i>n.</i> <span lang=\"pt\">sobrenome</span>; <span lang=\"pt\">família Bennet</span>"),
                MiniMobi.Word("reply", reply),
            ),
        )
        runBlocking { lib.import("mini.mobi") { java.io.ByteArrayInputStream(bytes) } }
        assertThat(lib.dictionaries.value).hasSize(1)
        return lib
    }

    /** Dicionário importado no leitor: um toque na palavra traduz pela IA sozinho e o verbete aparece abaixo da tradução. */
    @Test fun tocarNaPalavraTraduzSozinhoEMostraOVerbete() {
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val fake = object : Translator by FakeTranslator() {
            override fun translate(request: TranslationRequest) = flow {
                log += "traducao:${request.text}"
                emit(TranslationEvent.Started)
                emit(TranslationEvent.Done("respondeu-ia", fromCache = false, millis = 5))
            }
        }
        val lib = miniLibrary()
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                        preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                        translator = fake, imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                        dictionary = lib,
                    )
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Mr. Bennet replied that he had not.").fetchSemanticsNodes().isNotEmpty() }
        openCard()
        // a IA traduz sozinha (sem botão) e o verbete aparece abaixo
        compose.waitUntil(5_000) { compose.onAllNodesWithText("respondeu-ia").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("reply v. responder; n. resposta").fetchSemanticsNodes().isNotEmpty() }
        assertThat(log).containsExactly("traducao:replied")
        compose.onAllNodesWithText("Traduzir no contexto (IA)").assertCountEquals(0)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dicionario-aproximado.png")
        // abrir o cartão não marca a palavra: só o botão "Salvar no vocabulário" grava
        fun rows() = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }
        assertThat(rows()).isEmpty()
        compose.onNodeWithText("Salvar no vocabulário").performTouchInput { click() }
        compose.waitUntil(5_000) { rows().any { it.translation == "respondeu-ia" } }
        lib.close()
    }

    /** Verbete bilíngue: todas as traduções marcadas, exemplos atrás de um toque (verbete sintético). */
    @Test fun verbeteBilingueMarcaTodasAsTraducoesEEscondeExemplos() {
        val fake = object : Translator by FakeTranslator() {
            override fun translate(request: TranslationRequest) = flow {
                emit(TranslationEvent.Started)
                emit(TranslationEvent.Done("respondeu", fromCache = false, millis = 5))
            }
        }
        val lib = miniLibrary(
            "■ <i>v.</i><br/><b>1</b> <span lang=\"pt\">responder</span>; <span lang=\"pt\">retrucar</span> ♦ <i>she did not reply:</i> <span lang=\"pt\">ela não retrucou nada</span>" +
                "<br/><b>2</b> <span lang=\"pt\">replicar</span><br/>■ <i>n.</i> <span lang=\"pt\">resposta</span>",
        )
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                        preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                        translator = fake, imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                        dictionary = lib,
                    )
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Mr. Bennet replied that he had not.").fetchSemanticsNodes().isNotEmpty() }
        openCard()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Exemplos e expressões").fetchSemanticsNodes().isNotEmpty() }
        // o exemplo está escondido; as traduções do verbete aparecem marcadas
        compose.onAllNodesWithText("she did not reply:", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("responder", substring = true).fetchSemanticsNodes().isNotEmpty().let { assertThat(it).isTrue() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dicionario-destaque.png")
        compose.onNodeWithText("Exemplos e expressões").performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("she did not reply:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ocultar exemplos e expressões").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dicionario-exemplos.png")
        lib.close()
    }

    private fun studyVm(tr: Translator, lib: app.virgil.engine.dictionary.DictionaryLibrary?, source: app.virgil.core.model.WordTranslationSource?): app.virgil.feature.reader.StudyViewModel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        val block = doc.blocks.first { it.text == "Mr. Bennet replied that he had not." }
        if (source != null) runBlocking { PreferencesStore(ctx).setWordSource(source) }
        val vm = app.virgil.feature.reader.StudyViewModel(
            bookId, app.virgil.feature.reader.StudyMode.Sentence, 0, block.start, store, VocabularyRepository(db),
            PreferencesRepository(PreferencesStore(ctx)), tr, null, null, lib,
        )
        awaitMain { vm.state.value.unit?.text == "Mr. Bennet replied that he had not." }
        awaitMain { vm.state.value.translation is app.virgil.feature.reader.TranslationUi.Ready }
        return vm
    }

    /** Padrão (IA): mesmo com verbete exato no dicionário, a palavra é traduzida pelo modelo, com a frase como contexto. */
    @Test fun fonteDaPalavraPadraoEIaMesmoComVerbete() {
        val tr = EchoTranslator()
        val lib = miniLibrary()
        val vm = studyVm(tr, lib, null)
        vm.tapWord(4)                                                   // "Bennet": há verbete exato
        awaitMain { vm.state.value.lookup?.translation is app.virgil.feature.reader.TranslationUi.Ready && vm.state.value.lookup?.dictionary?.isNotEmpty() == true }
        assertThat(vm.state.value.lookup!!.dictionary.single().headword).isEqualTo("Bennet")   // o cartão ainda mostra o verbete
        val word = tr.requests.single { it.kind == app.virgil.core.model.SelectionKind.Word }
        assertThat(word.text).isEqualTo("Bennet")
        assertThat(word.context).isEqualTo("Mr. Bennet replied that he had not.")              // tradução no contexto da frase
        lib.close()
    }

    private fun figure(w: Int, h: Int, glyph: Boolean): ByteArray {
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        if (glyph) { g.color = java.awt.Color(0x30, 0x48, 0x3C); g.fillOval(0, 2, w, h - 4) }
        else {
            g.color = java.awt.Color(0xF2, 0xE9, 0xD8); g.fillRect(0, 0, w, h)
            g.color = java.awt.Color(0xB7, 0x79, 0x55); g.fillRect(14, h - 40, 36, 30); g.fillRect(70, h - 62, 36, 52)
            g.color = java.awt.Color(0x30, 0x48, 0x3C); g.drawRect(2, 2, w - 5, h - 5); g.fillOval(w - 60, 14, 34, 34)
        }
        g.dispose()
        return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
    }

    /** Verbete com símbolo em linha e figura em bloco: o cartão mostra as duas imagens (decodificadas de verdade). */
    @Test fun verbeteComImagensNoCartaoEscuro() = verbeteComImagens(true)
    @Test fun verbeteComImagensNoCartaoClaro() = verbeteComImagens(false)

    private fun verbeteComImagens(dark: Boolean) {
        val lib = app.virgil.engine.dictionary.DictionaryLibrary(tmp.newFolder(), tmp.newFolder())
        val bytes = MiniMobi.build(
            "Mini EN-PT / Imagens", 9, 0x16,
            listOf(MiniMobi.Word("Bennet", "<img recindex=\"1\"/> [ˈbɛnɪt] <i>n.</i> <span lang=\"pt\">sobrenome</span>; <span lang=\"pt\">família Bennet</span><br/><img recindex=\"2\"/>")),
            images = listOf(figure(14, 14, true), figure(200, 120, false)),
        )
        runBlocking { lib.import("img.mobi") { java.io.ByteArrayInputStream(bytes) } }
        assertThat(lib.dictionaries.value.single().imageCount).isEqualTo(2)
        runBlocking { PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())).update { setTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) } }
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db),
                        preferences = PreferencesRepository(PreferencesStore(ApplicationProvider.getApplicationContext())),
                        translator = FakeTranslator(), imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                        dictionary = lib,
                    )
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Mr. Bennet replied that he had not.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Mr. Bennet replied that he had not.").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.18f, height / 2f))
        }
        Thread.sleep(1500)                                                  // tradução e verbete chegam por fluxos assíncronos
        compose.waitForIdle()
        Thread.sleep(500); compose.waitForIdle()                         // decodificação das imagens (fora da thread principal)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dicionario-imagens-${if (dark) "escuro" else "claro"}.png")
        lib.close()
    }

    /** Tradutor que devolve "[pt] texto" e registra os pedidos (para verificar pré-tradução e contexto). */
    private class EchoTranslator : Translator {
        override val status = MutableStateFlow<EngineStatus>(EngineStatus.Ready(ModelCatalog.TranslateGemma4B))
        val requests = java.util.Collections.synchronizedList(mutableListOf<TranslationRequest>())
        override fun translate(request: TranslationRequest) = flow {
            requests += request
            emit(TranslationEvent.Started)
            val out = if (request.kind == app.virgil.core.model.SelectionKind.Word) "respondeu" else "[pt] " + request.text
            emit(TranslationEvent.Done(out, fromCache = false, millis = 10))
        }
        override fun release() {}
    }

    @Test fun modoFraseNavegaTraduzPreBuscaESalva() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        val block = doc.blocks.first { it.text == "Mr. Bennet replied that he had not." }
        val tr = EchoTranslator()
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val speech = FakeSpeech(log)
        val vm = app.virgil.feature.reader.StudyViewModel(
            bookId, app.virgil.feature.reader.StudyMode.Sentence, 0, block.start, store, VocabularyRepository(db),
            PreferencesRepository(PreferencesStore(ctx)), tr, speech, app.virgil.engine.speech.AssetIpaSource(ctx),
        )
        awaitMain { vm.state.value.unit?.text == "Mr. Bennet replied that he had not." }
        awaitMain { vm.state.value.translation is app.virgil.feature.reader.TranslationUi.Ready }
        assertThat((vm.state.value.translation as app.virgil.feature.reader.TranslationUi.Ready).text).isEqualTo("[pt] Mr. Bennet replied that he had not.")
        // Pré-tradução apenas da unidade seguinte (nunca do livro inteiro)
        awaitMain { tr.requests.size >= 2 }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertThat(tr.requests.map { it.text }).containsExactly(
            "Mr. Bennet replied that he had not.",
            "“But it is,” returned she; “for Mrs. Long has just been here, and she told me all about it.”",
        ).inOrder()
        assertThat(tr.requests.all { it.kind == app.virgil.core.model.SelectionKind.Sentence }).isTrue()
        val total = vm.state.value.units.size
        println("modo frase: unidade ${vm.state.value.index + 1} de $total")
        assertThat(total).isGreaterThan(15)

        // Próxima: já está no cache da sessão, sem novo pedido para ela
        vm.next()
        awaitMain { vm.state.value.translation is app.virgil.feature.reader.TranslationUi.Ready && vm.state.value.unit!!.text.startsWith("“But it is,”") }
        assertThat(tr.requests.count { it.text.startsWith("“But it is,”") }).isEqualTo(1)

        // Ouvir a frase; tocar na palavra "returned" (IPA, voz, tradução em contexto) e salvar com a tradução da frase
        vm.speakUnit()
        assertThat(speech.spoken.last().first).startsWith("“But it is,”")
        val unit = vm.state.value.unit!!
        vm.tapWord(unit.text.indexOf("returned") + 2)
        awaitMain { (vm.state.value.lookup?.ipa as? app.virgil.feature.reader.IpaUi.Found) != null && vm.state.value.lookup?.translation is app.virgil.feature.reader.TranslationUi.Ready }
        assertThat((vm.state.value.lookup!!.ipa as app.virgil.feature.reader.IpaUi.Found).ipa).isEqualTo("/ɹɪˈtəːnd/")
        assertThat(speech.spoken.last().first).isEqualTo("returned")
        val wordReq = tr.requests.last()
        assertThat(wordReq.kind).isEqualTo(app.virgil.core.model.SelectionKind.Word)
        assertThat(wordReq.context).isEqualTo(unit.text)
        vm.saveWord()
        awaitMain { runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }.any { it.term == "returned" } }
        val saved = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }.first { it.term == "returned" }
        assertThat(saved.context_sentence).isEqualTo(unit.text)
        assertThat(saved.context_translation).isEqualTo("[pt] " + unit.text)

        // Anterior volta; sair entrega a posição ao leitor
        vm.closeLookup()
        vm.previous()
        awaitMain { vm.state.value.unit?.text == "Mr. Bennet replied that he had not." }
        awaitMain { vm.currentPosition() != null && vm.currentPosition()!!.second == block.start }
        vm.leave()
        assertThat(app.virgil.feature.reader.StudyHandoff.position.value).isEqualTo(app.virgil.feature.reader.StudyHandoff.Position(bookId, 0, block.start))
        app.virgil.feature.reader.StudyHandoff.position.value = null
    }

    /** Os quatro estilos de tradução da palavra tocada, no leitor de rolagem (claro e escuro). */
    @Test fun estilosDeTraducaoNoTexto() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        var dark by mutableStateOf(false)
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ReaderRoute(
                        bookId = bookId, store = BookStore(db, files), vocabulary = VocabularyRepository(db), preferences = prefs,
                        translator = EchoTranslator(), imageRoot = { File(files.root, it).absolutePath }, onBack = {}, onOpenTranslationSettings = {},
                    )
                }
            }
        }
        val sentence = "Mr. Bennet replied that he had not."
        compose.waitUntil(10_000) { compose.onAllNodesWithText(sentence).fetchSemanticsNodes().isNotEmpty() }
        fun tapReplied() = compose.onAllNodesWithText(sentence)[0].performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.42f, height * 0.3f)) }

        for (style in app.virgil.core.model.TranslationStyle.entries) {
            runBlocking { prefs.update { setTranslationStyle(style) } }
            compose.waitForIdle()
            tapReplied()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("respondeu", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            val tag = style.name.lowercase()
            if (style == app.virgil.core.model.TranslationStyle.Replace) {
                // a palavra foi trocada no texto; tocar numa palavra depois dela seleciona a palavra certa
                val shown = "Mr. Bennet respondeu that he had not."
                compose.waitUntil(8_000) { compose.onAllNodesWithText(shown).fetchSemanticsNodes().isNotEmpty() }
                val node = compose.onAllNodesWithText(shown)[0]
                val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
                val box = layout.first().getBoundingBox(shown.indexOf("had") + 1)
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-claro.png")
                node.performTouchInput { val p = androidx.compose.ui.geometry.Offset(box.center.x, box.center.y); click(p); advanceEventTime(60); click(p) }
                waitBox()
                compose.onAllNodesWithText("had", substring = false)[0].assertIsDisplayed()          // o cartão mostra a palavra certa
                compose.waitForIdle()
                assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }).isEmpty()   // ver as opções não marca
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-depois.png")
                compose.onNodeWithContentDescription("Fechar").performClick(); waitNoBox()
            } else {
                // os outros estilos não mexem no texto: a frase continua inteira
                assertThat(compose.onAllNodesWithText(sentence).fetchSemanticsNodes()).isNotEmpty()
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-claro.png")
                if (style == app.virgil.core.model.TranslationStyle.Popover) {
                    dark = true; compose.waitForIdle()
                    compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-escuro.png")
                    dark = false; compose.waitForIdle()
                }
                closeByBackgroundTap() // toque no fundo fecha a nota
            }
            compose.waitForIdle()
            runBlocking { prefs.update { setTranslationStyle(app.virgil.core.model.TranslationStyle.Popover) } }
        }
    }

    /** Modo frase na tela: a tradução da palavra fica entre a frase e a tradução da frase; palavras marcadas são realçadas. */
    @Test fun modoFraseMostraAPalavraEntreAFraseEATraducao() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        val block = doc.blocks.first { it.text == "Mr. Bennet replied that he had not." }
        val tr = EchoTranslator()
        var dark by mutableStateOf(false)
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                app.virgil.feature.reader.StudyRoute(
                    bookId = bookId, mode = app.virgil.feature.reader.StudyMode.Sentence, startChapter = 0, startOffset = block.start,
                    store = store, vocabulary = VocabularyRepository(db), preferences = PreferencesRepository(PreferencesStore(ctx)),
                    translator = tr, speech = FakeSpeech(mutableListOf()), ipa = null, onClose = {}, onOpenTranslationSettings = {},
                )
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("[pt] Mr. Bennet replied that he had not.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Mr. Bennet replied that he had not.").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.42f, height * 0.2f))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("respondeu", substring = true).fetchSemanticsNodes().size >= 2 }
        fun top(text: String, substring: Boolean = false) =
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
        val sentenceTop = top("Mr. Bennet replied that he had not.")
        val glossTop = top("respondeu", substring = true)
        val translationTop = top("[pt] Mr. Bennet replied that he had not.")
        assertThat(glossTop).isGreaterThan(sentenceTop)
        assertThat(glossTop).isLessThan(translationTop)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/modo-frase-palavra-claro.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/modo-frase-palavra-escuro.png")
    }

    /** Avança o looper principal do Robolectric até a condição valer (view models fora de composição). */
    @Test fun passarAPaginaSemTocarMarcaAsPalavrasComoConhecidasMasNaoAsTocadasNemQuandoDesligado() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val clockMs = java.util.concurrent.atomic.AtomicLong(1_000_000L)
        val prefsStore = PreferencesStore(ctx)
        // Sem salvamento automático, a palavra tocada não deixa linha no vocabulário: é o caso em que só a lista da sessão a protege.
        runBlocking { prefsStore.setAutoSave(false); prefsStore.setKnownByReading(true) }
        val owner = androidx.lifecycle.ViewModelStore()
        val vm = androidx.lifecycle.ViewModelProvider(owner, object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>, extras: androidx.lifecycle.viewmodel.CreationExtras): T =
                app.virgil.feature.reader.ReaderViewModel(bookId, store, VocabularyRepository(db), PreferencesRepository(prefsStore), EchoTranslator(), null, null, null, { clockMs.get() }) as T
        })[app.virgil.feature.reader.ReaderViewModel::class.java]
        fun settle() = org.robolectric.shadows.ShadowLooper.idleMainLooper(1_500, java.util.concurrent.TimeUnit.MILLISECONDS)
        fun row(term: String) = runBlocking { db.vocabulary().find("en-GB", term) }
        // salto de verdade (sumário, marcador, busca): espera o capítulo terminar de recarregar antes de seguir
        fun jump(offset: Int) { vm.scrollConsumed(); vm.goToChapter(0, offset); awaitMain { vm.state.value.scrollTarget != null }; settle() }
        try {
            awaitMain { vm.state.value.doc != null && vm.prefs.value != null }
            val doc = vm.state.value.doc!!
            vm.onStartReading()
            vm.onVisibleAt(0); settle()                                   // primeira posição: só arma a base

            // o leitor toca em "universally" (sem linha no vocabulário) e fecha o cartão
            val b0 = doc.blocks.indexOfFirst { it.text.startsWith("It is a truth") }
            vm.tapText(b0, doc.blocks[b0].text.indexOf("universally") + 2)
            vm.clearSelection()

            // chega ao parágrafo "This was invitation enough." sem tocar em mais nada
            val inv = doc.blocks.first { it.text.startsWith("This was invitation") }
            clockMs.addAndGet(60_000)
            vm.onVisibleAt(inv.start); settle()
            awaitMain { row("fortune") != null }
            assertThat(row("fortune")!!.origin).isEqualTo("Reading")
            assertThat(row("fortune")!!.state).isEqualTo("Known")
            assertThat(row("universally")).isNull()                       // tocada: nunca marcada por leitura
            assertThat(row("invitation")).isNull()                        // ainda não chegou lá (a palavra está à frente da posição)

            // salto (sumário/busca) para o último parágrafo e folhear: o que ficou no meio ("married") nunca foi lido
            jump(doc.blocks.last().start)
            clockMs.addAndGet(1_000)
            vm.onVisibleAt(doc.blocks.last().start + 10); settle()
            Thread.sleep(300)
            assertThat(row("married")).isNull()

            // com a opção desligada, passar a página não grava nada
            runBlocking { prefsStore.setKnownByReading(false) }
            awaitMain { vm.prefs.value?.knownByReading == false }
            vm.relocate()
            vm.onVisibleAt(0); settle()
            clockMs.addAndGet(60_000)
            vm.onVisibleAt(doc.blocks.last().start); settle()
            Thread.sleep(300)
            assertThat(row("invitation")).isNull()
            assertThat(row("married")).isNull()

            // ligada de novo: a última página do capítulo conta quando o leitor vira para o próximo capítulo
            runBlocking { prefsStore.setKnownByReading(true) }
            awaitMain { vm.prefs.value?.knownByReading == true }
            jump(doc.blocks.last().start)
            vm.onVisibleAt(doc.blocks.last().start + 1); settle()       // posição diferente da anterior, para o rastreador armar a base na última página
            clockMs.addAndGet(60_000)
            vm.nextChapter()
            awaitMain { row("tiresome") != null }
            assertThat(row("tiresome")!!.origin).isEqualTo("Reading")

            // áudio ou leitura em voz alta rolando o texto é escuta: nada é marcado enquanto dura ...
            vm.setListening(true)
            jump(inv.start + 1)
            vm.onVisibleAt(inv.start + 2); settle()
            clockMs.addAndGet(60_000)
            vm.onVisibleAt(doc.blocks.last().start - 3); settle()
            Thread.sleep(300)
            assertThat(row("married")).isNull()
            // ... e o mesmo percurso, sem áudio, marca (prova de que a trava é a escuta e não outra coisa)
            vm.setListening(false)
            jump(inv.start + 1)
            vm.onVisibleAt(inv.start + 2); settle()
            clockMs.addAndGet(60_000)
            vm.onVisibleAt(doc.blocks.last().start - 3); settle()
            awaitMain { row("married") != null }
        } finally {
            owner.clear()
            runBlocking { prefsStore.setAutoSave(true); prefsStore.setKnownByReading(true) }
        }
    }

    private fun awaitMain(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            check(System.currentTimeMillis() < deadline) { "condição não satisfeita a tempo" }
            Thread.sleep(10)
        }
    }

    /** Posição salva além do último capítulo (livro reimportado com menos capítulos): abre o último, sem travar. */
    @Test fun posicaoAlemDoUltimoCapituloAbreOUltimo() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { db.books().savePosition(app.virgil.core.database.entity.ReadingPositionEntity(bookId, 99, 5, System.currentTimeMillis())) }
        val vm = app.virgil.feature.reader.ReaderViewModel(bookId, BookStore(db, files), VocabularyRepository(db), PreferencesRepository(PreferencesStore(ctx)), null)
        awaitMain { vm.state.value.doc != null || vm.state.value.error != null }
        assertThat(vm.state.value.error).isNull()
        assertThat(vm.state.value.chapterIndex).isEqualTo(vm.state.value.chapterCount - 1)
    }

    @Test fun retomaNaPosicaoSalva() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        // Sessão 1: vai para o capítulo II e "fecha" o app.
        val first = app.virgil.feature.reader.ReaderViewModel(bookId, store, VocabularyRepository(db), prefs, null)
        awaitMain { first.state.value.doc != null }
        first.goToChapter(1)
        awaitMain { first.state.value.chapterIndex == 1 && first.state.value.doc?.blocks?.firstOrNull()?.text == "Chapter II" }
        first.onVisible(1, 0.5f)
        first.onStopReading()
        awaitMain { runBlocking { db.books().position(bookId)?.chapterIndex } == 1 }
        val saved = runBlocking { db.books().position(bookId)!! }
        assertThat(saved.charOffset).isGreaterThan(0)
        val progress = runBlocking { db.books().get(bookId)!!.progress }
        assertThat(progress).isGreaterThan(0.5f)
        // Sessão 2: um novo leitor abre direto no mesmo capítulo e bloco.
        val second = app.virgil.feature.reader.ReaderViewModel(bookId, store, VocabularyRepository(db), prefs, null)
        awaitMain { second.state.value.doc != null }
        assertThat(second.state.value.chapterIndex).isEqualTo(1)
        assertThat(second.state.value.scrollTarget?.blockIndex).isEqualTo(1)
    }

    @Test fun analiseDoLivroETelaDeDificuldade() {
        runBlocking {
            app.virgil.engine.analysis.AnalysisWorker.analyze(db, files, bookId)
            db.profiles().upsert(app.virgil.core.database.entity.LanguageProfileEntity("en-GB", "B1", 0))
        }
        val book = runBlocking { db.books().get(bookId)!! }
        assertThat(book.analysisState).isEqualTo("Done")
        val analysis = runBlocking { db.analysis().observe(bookId).first() }
        assertThat(analysis).isNotNull()
        println("Análise: ${analysis!!.levelLow}–${analysis.levelHigh} (confiança ${analysis.confidence})")
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    app.virgil.feature.library.BookDetailsRoute(bookId, app.virgil.engine.analysis.BookInsights(db), onBack = {}, onRead = {}, onSetLevel = {})
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dificuldade estimada").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/analise-livro.png")
    }

    private fun writeEpub(file: File) {
        val body = chapter1.joinToString("") { "<p>$it</p>" }
        val entries = linkedMapOf(
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Pride and Prejudice</dc:title><dc:creator>Jane Austen</dc:creator><dc:language>en</dc:language></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            "OEBPS/nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="c1.xhtml">Chapter I</a></li><li><a href="c2.xhtml">Chapter II</a></li></ol></nav></body></html>""",
            "OEBPS/c1.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Chapter I</h2>$body</body></html>""",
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
