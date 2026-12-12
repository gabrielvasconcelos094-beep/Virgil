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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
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

        // Toque sobre "Bennet" na frase curta: o deslocamento real do texto decide a palavra.
        compose.onNodeWithText("Mr. Bennet replied that he had not.").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.18f, height / 2f))
        }
        // A palavra já fica marcada no toque ("não sei o significado"), sem apertar nada.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Tradução local ainda não disponível: nenhum modelo de tradução instalado.").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-consulta.png")
        val saved = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }
        assertThat(saved).hasSize(1)
        assertThat(saved[0].term).isEqualTo("Bennet")
        assertThat(saved[0].context_sentence).isEqualTo("Mr. Bennet replied that he had not.")
        assertThat(saved[0].book_id).isEqualTo(bookId)
        assertThat(saved[0].lookup_count).isEqualTo(1)
        fun entry() = runBlocking { db.vocabulary().find("en-GB", "bennet")!! }
        assertThat(entry().markKind).isEqualTo("Meaning")

        // Editar a marca: "não sei a pronúncia".
        compose.onNodeWithText("Não sei a pronúncia").performTouchInput { click() }
        awaitMain { entry().markKind == "Pronunciation" }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-marca-pronuncia.png")

        // Tocar de novo na mesma palavra fecha o cartão; tocar outra vez reabre sem contar nova consulta.
        compose.onAllNodesWithText("Mr. Bennet replied that he had not.")[0].performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.18f, height * 0.3f))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("Mr. Bennet replied that he had not.")[0].performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.18f, height * 0.3f))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes().isNotEmpty() }
        assertThat(entry().lookupCount).isEqualTo(1)
        assertThat(entry().markKind).isEqualTo("Pronunciation")

        // "Já sei": o realce some e a palavra continua no vocabulário como conhecida.
        compose.onNodeWithText("Já sei").performTouchInput { click() }
        awaitMain { entry().state == "Known" }
        assertThat(runBlocking { vocab.marks(app.virgil.core.model.Language.EN_GB).first() }).isEmpty()
        assertThat(entry().lookupCount).isEqualTo(1)

        // Marcar de novo traz a palavra de volta ao realce.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("Mr. Bennet replied that he had not.")[0].performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.18f, height * 0.3f))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Não sei o significado").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Não sei o significado").performTouchInput { click() }
        awaitMain { entry().state != "Known" && entry().markKind == "Meaning" }
        assertThat(runBlocking { vocab.marks(app.virgil.core.model.Language.EN_GB).first() }).containsExactly("bennet", app.virgil.core.model.MarkKind.Meaning)

        // Frase: expande a seleção a partir da palavra.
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
        compose.onNodeWithText("Mr. Bennet replied that he had not.").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.42f, height / 2f))
        }
        // Ordem: cartão com a palavra → áudio já pedido → IPA do léxico → tradução quando pronta.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("/ɹɪˈplaɪd/").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Parar").assertIsDisplayed()     // tocando
        compose.waitUntil(5_000) { compose.onAllNodesWithText("respondeu").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No vocabulário").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-traducao.png")
        assertThat(speech.spoken.first()).isEqualTo("replied" to Language.EN_GB)
        assertThat(log.indexOf("fala:replied")).isLessThan(log.indexOf("traducao:replied"))
        // Repetir: parar e tocar de novo.
        compose.onNodeWithText("Parar").performTouchInput { click() }
        compose.waitUntil(2_000) { compose.onAllNodesWithText("Ouvir").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ouvir").performTouchInput { click() }
        compose.waitForIdle()
        assertThat(speech.spoken).hasSize(2)
        val saved = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }
        assertThat(saved.single().translation).isEqualTo("respondeu")
    }

    private fun miniLibrary(): app.virgil.engine.dictionary.DictionaryLibrary {
        val lib = app.virgil.engine.dictionary.DictionaryLibrary(tmp.newFolder(), tmp.newFolder())
        val bytes = MiniMobi.build(
            "Mini EN-PT / Teste", 9, 0x16,
            listOf(
                MiniMobi.Word("Bennet", "[ˈbɛnɪt] <i>n.</i> <span lang=\"pt\">sobrenome</span>; <span lang=\"pt\">família Bennet</span>"),
                MiniMobi.Word("reply", "<i>v.</i> responder; <i>n.</i> resposta"),
            ),
        )
        runBlocking { lib.import("mini.mobi") { java.io.ByteArrayInputStream(bytes) } }
        assertThat(lib.dictionaries.value).hasSize(1)
        return lib
    }

    /**
     * Dicionário importado no leitor:
     *  - fonte da palavra = Dicionário (a padrão é a IA);
     *  - "replied" só tem dedução aproximada → o rótulo "forma base provável" aparece e o modelo NÃO roda;
     *  - "Bennet" tem verbete exato → o modelo NÃO roda; a ficha guarda as traduções marcadas do dicionário;
     *    "Traduzir no contexto (IA)" roda o modelo e SUBSTITUI a tradução na mesma ficha (sem duplicar).
     */
    @Test fun dicionarioImportadoResponderAntesDaIA() {
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val fake = object : Translator by FakeTranslator() {
            override fun translate(request: TranslationRequest) = flow {
                log += "traducao:${request.text}"
                emit(TranslationEvent.Started)
                emit(TranslationEvent.Done("respondeu-ia", fromCache = false, millis = 5))
            }
        }
        val lib = miniLibrary()
        runBlocking { PreferencesStore(ApplicationProvider.getApplicationContext()).setWordSource(app.virgil.core.model.WordTranslationSource.Dictionary) }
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
        compose.onNodeWithText("Mr. Bennet replied that he had not.").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.42f, height / 2f))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("reply v. responder; n. resposta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("forma base provável (deduzida, não consta no dicionário)").assertIsDisplayed()
        assertThat(log).isEmpty()                                     // fonte "Dicionário": o verbete deduzido responde, o modelo não roda
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dicionario-aproximado.png")

        log.clear()
        compose.onAllNodesWithText("Mr. Bennet replied that he had not.")[0].performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.18f, height / 2f))
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Traduzir no contexto (IA)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Bennet [ˈbɛnɪt] n. sobrenome; família Bennet").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/leitor-dicionario.png")
        assertThat(log).isEmpty()                                     // verbete exato → modelo não chamado
        fun rows() = runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }
        compose.waitUntil(5_000) { rows().size == 2 }
        assertThat(rows().first { it.term == "Bennet" }.translation).isEqualTo("sobrenome; família Bennet")

        compose.onNodeWithText("Traduzir no contexto (IA)").performTouchInput { click() }
        awaitMain { rows().first { it.term == "Bennet" }.translation == "respondeu-ia" }
        assertThat(log).containsExactly("traducao:Bennet")
        assertThat(rows()).hasSize(2)                                  // a mesma ficha foi atualizada
        assertThat(rows().first { it.term == "Bennet" }.lookup_count).isEqualTo(1)
        lib.close()
    }

    /** Modo Frase com dicionário: palavra com verbete → Skipped, o modelo só traduz a unidade, e a unidade retoma. */
    @Test fun modoFraseComDicionario() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = BookStore(db, files)
        val doc = runBlocking { store.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        val block = doc.blocks.first { it.text == "Mr. Bennet replied that he had not." }
        val tr = EchoTranslator()
        val lib = miniLibrary()
        runBlocking { PreferencesStore(ctx).setWordSource(app.virgil.core.model.WordTranslationSource.Dictionary) }
        val vm = app.virgil.feature.reader.StudyViewModel(
            bookId, app.virgil.feature.reader.StudyMode.Sentence, 0, block.start, store, VocabularyRepository(db),
            PreferencesRepository(PreferencesStore(ctx)), tr, null, null, lib,
        )
        awaitMain { vm.state.value.unit?.text == "Mr. Bennet replied that he had not." }
        awaitMain { vm.state.value.translation is app.virgil.feature.reader.TranslationUi.Ready }
        val before = tr.requests.map { it.text }.toList()
        vm.tapWord(4)                                                   // "Bennet"
        awaitMain { vm.state.value.lookup?.dictionary?.isNotEmpty() == true }
        assertThat(vm.state.value.lookup!!.translation).isEqualTo(app.virgil.feature.reader.TranslationUi.Skipped)
        assertThat(vm.state.value.lookup!!.dictionary.single().headword).isEqualTo("Bennet")
        assertThat(tr.requests.filter { it.kind == app.virgil.core.model.SelectionKind.Word }).isEmpty()
        assertThat(tr.requests.map { it.text }).containsAtLeastElementsIn(before)
        vm.closeLookup()
        awaitMain { vm.state.value.lookup == null && vm.state.value.translation is app.virgil.feature.reader.TranslationUi.Ready }
        // IA sob demanda
        vm.tapWord(4)
        awaitMain { vm.state.value.lookup?.dictionary?.isNotEmpty() == true }
        vm.translateInContext()
        awaitMain { vm.state.value.lookup?.translation is app.virgil.feature.reader.TranslationUi.Ready }
        assertThat(tr.requests.count { it.kind == app.virgil.core.model.SelectionKind.Word }).isEqualTo(1)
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

    /** "Desligada": nada é traduzido sozinho (nem com verbete, nem sem), e o botão manual continua funcionando. */
    @Test fun fonteDaPalavraDesligadaNaoChamaIa() {
        val tr = EchoTranslator()
        val lib = miniLibrary()
        val vm = studyVm(tr, lib, app.virgil.core.model.WordTranslationSource.Off)
        vm.tapWord(4)
        awaitMain { vm.state.value.lookup?.dictionary?.isNotEmpty() == true }
        assertThat(vm.state.value.lookup!!.translation).isEqualTo(app.virgil.feature.reader.TranslationUi.Skipped)
        vm.closeLookup()
        vm.tapWord(0)                                                   // "Mr": sem verbete
        Thread.sleep(300); org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertThat(vm.state.value.lookup!!.translation).isEqualTo(app.virgil.feature.reader.TranslationUi.Skipped)
        assertThat(tr.requests.filter { it.kind == app.virgil.core.model.SelectionKind.Word }).isEmpty()
        vm.translateInContext()
        awaitMain { vm.state.value.lookup?.translation is app.virgil.feature.reader.TranslationUi.Ready }
        assertThat(tr.requests.count { it.kind == app.virgil.core.model.SelectionKind.Word }).isEqualTo(1)
        lib.close()
    }

    /** "Dicionário": sem verbete, nada é traduzido sozinho. */
    @Test fun fonteDaPalavraDicionarioSemVerbeteNaoChamaIa() {
        val tr = EchoTranslator()
        val lib = miniLibrary()
        val vm = studyVm(tr, lib, app.virgil.core.model.WordTranslationSource.Dictionary)
        vm.tapWord(0)                                                   // "Mr": sem verbete exato
        Thread.sleep(300); org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertThat(vm.state.value.lookup!!.translation).isEqualTo(app.virgil.feature.reader.TranslationUi.Skipped)
        assertThat(tr.requests.filter { it.kind == app.virgil.core.model.SelectionKind.Word }).isEmpty()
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
        runBlocking { PreferencesStore(ApplicationProvider.getApplicationContext()).setWordSource(app.virgil.core.model.WordTranslationSource.Dictionary) }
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
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Traduzir no contexto (IA)").fetchSemanticsNodes().isNotEmpty() }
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
            compose.waitUntil(5_000) { compose.onAllNodesWithText("respondeu", substring = true).fetchSemanticsNodes().size >= 2 }
            compose.waitForIdle()
            val tag = style.name.lowercase()
            if (style == app.virgil.core.model.TranslationStyle.Replace) {
                // a palavra foi trocada no texto; tocar numa palavra depois dela seleciona a palavra certa
                val shown = "Mr. Bennet respondeu that he had not."
                compose.waitUntil(5_000) { compose.onAllNodesWithText(shown).fetchSemanticsNodes().isNotEmpty() }
                val node = compose.onAllNodesWithText(shown)[0]
                val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
                val box = layout.first().getBoundingBox(shown.indexOf("had") + 1)
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-claro.png")
                node.performTouchInput { click(androidx.compose.ui.geometry.Offset(box.center.x, box.center.y)) }
                compose.waitUntil(5_000) { compose.onAllNodesWithText("had", substring = false).fetchSemanticsNodes().isNotEmpty() }
                compose.waitForIdle()
                assertThat(runBlocking { db.vocabulary().observe(null, null, null, null, null).first() }.map { it.term }).contains("had")
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-depois.png")
            } else {
                // os outros estilos não mexem no texto: a frase continua inteira
                assertThat(compose.onAllNodesWithText(sentence).fetchSemanticsNodes()).isNotEmpty()
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-claro.png")
                if (style == app.virgil.core.model.TranslationStyle.Popover) {
                    dark = true; compose.waitForIdle()
                    compose.onRoot().captureRoboImage("build/outputs/roborazzi/traducao-estilo-$tag-escuro.png")
                    dark = false; compose.waitForIdle()
                }
                tapReplied() // segundo toque na mesma palavra fecha o cartão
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

    @Test fun modoParagrafoUsaParagrafoInteiroEMostraTela() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tr = EchoTranslator()
        val prefs = PreferencesRepository(PreferencesStore(ctx))
        compose.setContent {
            VirgilTheme(ThemeMode.Light) {
                app.virgil.feature.reader.StudyRoute(
                    bookId = bookId, mode = app.virgil.feature.reader.StudyMode.Paragraph, startChapter = 0, startOffset = 0,
                    store = BookStore(db, files), vocabulary = VocabularyRepository(db), preferences = prefs,
                    translator = tr, speech = FakeSpeech(mutableListOf()), ipa = null, onClose = {}, onOpenTranslationSettings = {},
                )
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("[pt] Chapter I").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1/", substring = true).assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Próximo parágrafo")).performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("[pt] " + chapter1[0]).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/modo-paragrafo.png")
        assertThat(tr.requests.first { it.text == chapter1[0] }.kind).isEqualTo(app.virgil.core.model.SelectionKind.Paragraph)
        // Ocultar e revelar a tradução
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Ocultar tradução")).performTouchInput { click() }
        compose.waitUntil(2_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Mostrar tradução")).fetchSemanticsNodes().isNotEmpty() }
        assertThat(compose.onAllNodesWithText("[pt] " + chapter1[0]).fetchSemanticsNodes()).isEmpty()
        // desligada, a tradução da unidade não chama o modelo de novo ao mudar de unidade
        val before = tr.requests.size
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Próximo parágrafo")).performTouchInput { click() }
        compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle()
        assertThat(tr.requests.size).isEqualTo(before)
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Mostrar tradução")).performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("[pt] " + chapter1[1]).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Avança o looper principal do Robolectric até a condição valer (view models fora de composição). */
    private fun awaitMain(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            check(System.currentTimeMillis() < deadline) { "condição não satisfeita a tempo" }
            Thread.sleep(10)
        }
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
