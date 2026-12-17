package app.virgil

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.virgil.core.data.LanguageProfile
import app.virgil.core.designsystem.component.DifficultyStrip
import app.virgil.core.designsystem.component.TypographicCover
import app.virgil.core.designsystem.theme.VirgilTheme
import app.virgil.core.model.AnalysisState
import app.virgil.core.model.AppPreferences
import app.virgil.core.model.Book
import app.virgil.core.model.BookFormat
import app.virgil.core.model.CefrLevel
import app.virgil.core.model.CefrRange
import app.virgil.core.model.Language
import app.virgil.core.model.LearningState
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.ThemeMode
import app.virgil.core.model.VocabularyEntry
import app.virgil.feature.library.LibraryScreen
import app.virgil.feature.library.LibraryUiState
import app.virgil.feature.settings.SettingsScreen
import app.virgil.feature.vocabulary.VocabularyScreen
import app.virgil.feature.vocabulary.VocabularyUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renderiza as telas com estados de exemplo para revisão visual do design (não são dados do app).
 * Saída em app/build/outputs/roborazzi/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val books = listOf(
        book(1, "Mrs Dalloway", "Virginia Woolf", Language.EN_GB, 0.42f, CefrRange(CefrLevel.B2, CefrLevel.C1, 0.7f)),
        book(2, "Madame Bovary", "Gustave Flaubert", Language.FR, 0.08f, CefrRange(CefrLevel.B2, CefrLevel.B2, 0.6f)),
        book(3, "Die Verwandlung", "Franz Kafka", Language.DE, 0f, CefrRange(CefrLevel.B1, CefrLevel.B2, 0.6f)),
        book(4, "Il fu Mattia Pascal", "Luigi Pirandello", Language.IT, 1f, null),
        book(5, "Niebla", "Miguel de Unamuno", Language.ES, 0.63f, CefrRange(CefrLevel.B2, CefrLevel.C1, 0.5f)),
        book(6, "Pride and Prejudice", "Jane Austen", Language.EN_GB, 0.15f, CefrRange(CefrLevel.C1, CefrLevel.C1, 0.6f)),
    )

    private val words = listOf(
        entry(1, "scarcely", "mal · quase não", "She could scarcely believe what she had witnessed.", "Mrs Dalloway"),
        entry(2, "lambeaux", "restos · farrapos", "Pendant plusieurs jours de suite des lambeaux d'armée en déroute avaient traversé la ville.", "Boule de suif", Language.FR),
        entry(3, "Ungeziefer", "inseto · praga", "…fand er sich in seinem Bett zu einem ungeheueren Ungeziefer verwandelt.", "Die Verwandlung", Language.DE),
        entry(4, "mezzogiorno", "sul", "Quel ramo del lago di Como, che volge a mezzogiorno…", "I promessi sposi", Language.IT),
        entry(5, "exquisita", "deliciosa", "La cena estaba exquisita, aunque el piso de mis tíos es bastante pequeño.", null, Language.ES),
    )

    /** Renderiza o conteúdo no tema claro e depois no escuro (um único setContent por teste). */
    private fun shot(name: String, themes: List<Boolean> = listOf(false, true), scroll: Boolean = false, swipes: Int = 3, content: @Composable () -> Unit) {
        var dark by mutableStateOf(themes.first())
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        themes.forEach { d ->
            dark = d
            compose.waitForIdle()
            if (scroll && d == themes.first()) { repeat(swipes) { compose.onRoot().performTouchInput { swipeUp() } }; compose.waitForIdle() }
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name-${if (d) "escuro" else "claro"}.png")
        }
    }

    @Test fun biblioteca() = shot("biblioteca") {
        LibraryScreen(LibraryUiState(loading = false, books = books, totalBooks = books.size, languages = books.mapNotNull { it.language }.distinct(), current = books.first()), onSearch = {}, onOpenBook = {}, onOpenSettings = {})
    }

    @Test fun bibliotecaVazia() = shot("biblioteca-vazia", listOf(false)) { LibraryScreen(LibraryUiState(loading = false), onSearch = {}, onOpenBook = {}, onOpenSettings = {}) }

    @Test fun vocabulario() = shot("vocabulario") { VocabularyScreen(VocabularyUiState(loading = false, entries = words), {}, {}, {}) }

    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    @Test fun vocabulario360() = shot("vocabulario-360dp", listOf(false, true)) { VocabularyScreen(VocabularyUiState(loading = false, entries = words), {}, {}, {}) }

    @Test fun configuracoes() = shot("configuracoes") {
        run {
            SettingsScreen(
                prefs = AppPreferences(),
                profiles = Language.Learnable.map { LanguageProfile(it, if (it == Language.EN_GB) CefrLevel.B2 else null) },
                onBack = {}, onTheme = {}, onReading = {}, onAutoSave = {}, onLevel = { _, _ -> }, onOpenLicenses = {},
            )
        }
    }

    @Test fun configuracoesTraducaoNaLeitura() {
        var dark by mutableStateOf(false)
        var style by mutableStateOf(app.virgil.core.model.TranslationStyle.Popover)
        var autoUnits by mutableStateOf(true)
        compose.setContent {
            VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    SettingsScreen(
                        prefs = AppPreferences(translationStyle = style, autoTranslateUnits = autoUnits),
                        profiles = Language.Learnable.map { LanguageProfile(it, null) },
                        onBack = {}, onTheme = {}, onReading = {}, onAutoSave = {}, onLevel = { _, _ -> }, onOpenLicenses = {},
                        onTranslationStyle = { style = it }, onAutoTranslateUnits = { autoUnits = it },
                    )
                }
            }
        }
        compose.onNodeWithText("Como a tradução aparece no texto").performScrollTo()
        compose.onNodeWithText("Sublinhado").performScrollTo()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/configuracoes-traducao-claro.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/configuracoes-traducao-escuro.png")
        // escolher um estilo grava a preferência pelo callback; o cartão escolhido fica marcado
        compose.onNodeWithContentDescription("Estilo Sublinhado").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(app.virgil.core.model.TranslationStyle.Underline, style)
        compose.onNodeWithContentDescription("Estilo Sublinhado").assertIsSelected()
        compose.onNodeWithText("Traduzir frases e parágrafos sozinho").performScrollTo()
        compose.onNodeWithText("Traduzir frases e parágrafos sozinho").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertFalse(autoUnits)
    }

    @Test fun configuracoesRecursos() {
        shot("configuracoes-recursos", listOf(false, true), scroll = true) {
            SettingsScreen(
                prefs = AppPreferences(),
                profiles = Language.Learnable.map { LanguageProfile(it, null) },
                onBack = {}, onTheme = {}, onReading = {}, onAutoSave = {}, onLevel = { _, _ -> }, onOpenLicenses = {},
                dictionarySummary = "Porto Editora EN-PT · 31.622 verbetes",
            )
        }
    }

    /** Área sintética da cópia de segurança: um banco de 3,2 MB, livros, dois dicionários e uma cópia anterior guardada. */
    private fun backupController(name: String): app.virgil.feature.settings.BackupController {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val root = java.io.File(ctx.cacheDir, "shots-$name").apply { deleteRecursively(); mkdirs() }
        fun file(path: String, bytes: Int) = java.io.File(root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(bytes)) }
        val db = file("databases/virgil.db", 3_200_000)
        file("books/1/livro.epub", 840_000); file("books/2/livro.epub", 1_250_000)
        file("dictionaries/en-pt.db", 41_000_000); file("dictionaries/fr-pt.db", 23_500_000)
        file("restore/anterior/database/virgil.db", 2_900_000)
        val backup = app.virgil.core.data.backup.UserDataBackup(root, db, app.virgil.core.database.VirgilDatabase.VERSION, "1.4.0")
        return app.virgil.feature.settings.BackupController(backup, kotlinx.coroutines.GlobalScope) { _, _, _ -> 0L }
    }

    @Test fun copiaDeSeguranca() {
        val controller = backupController("backup")
        shot("copia-seguranca") { app.virgil.feature.settings.BackupRoute(controller, onRestart = {}, onBack = {}) }
    }

    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    @Test fun copiaDeSeguranca360() {
        val controller = backupController("backup360")
        shot("copia-seguranca-360dp", listOf(false), scroll = true) { app.virgil.feature.settings.BackupRoute(controller, onRestart = {}, onBack = {}) }
    }

    @Test fun dicionarios() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val lib = app.virgil.engine.dictionary.DictionaryLibrary(java.io.File(ctx.cacheDir, "shots-dicts").apply { deleteRecursively(); mkdirs() }, java.io.File(ctx.cacheDir, "shots-cache"))
        kotlinx.coroutines.runBlocking {
            lib.import("a.mobi") { java.io.ByteArrayInputStream(MiniMobi.build("Dicionário Inglês-Português / Exemplo", 9, 0x16, listOf(MiniMobi.Word("cat", "gato")))) }
            lib.import("b.mobi") { java.io.ByteArrayInputStream(MiniMobi.build("Dictionnaire français-portugais", 0x0C, 0x16, listOf(MiniMobi.Word("chat", "gato")))) }
        }
        val prefs = app.virgil.core.data.PreferencesRepository(app.virgil.core.datastore.PreferencesStore(ctx))
        shot("dicionarios") {
            app.virgil.feature.settings.DictionarySettingsRoute(lib, prefs, kotlinx.coroutines.GlobalScope, onBack = {})
        }
        lib.close()
    }

    @Test fun traducao() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ctx, app.virgil.core.database.VirgilDatabase::class.java).allowMainThreadQueries().build()
        val store = app.virgil.engine.translation.ModelStore(ctx, db)
        val translator = object : app.virgil.engine.translation.Translator {
            override val status = kotlinx.coroutines.flow.MutableStateFlow<app.virgil.engine.translation.EngineStatus>(app.virgil.engine.translation.EngineStatus.NoModel)
            override fun translate(request: app.virgil.engine.translation.TranslationRequest) = kotlinx.coroutines.flow.emptyFlow<app.virgil.engine.translation.TranslationEvent>()
            override fun release() {}
        }
        val voices = app.virgil.engine.audio.VoiceStore(java.io.File(ctx.filesDir, "voices"))
        val audio = app.virgil.engine.audio.ChapterAudioStore(db, java.io.File(ctx.filesDir, "audio"))
        shot("traducao", listOf(false)) { app.virgil.feature.settings.ModelsRoute(store, translator, voices, audio, onOpenAudioLibrary = {}, onBack = {}) }
    }

    @Test fun revisao() {
        val item = app.virgil.core.data.ReviewItem(
            1, "scarcely", Language.EN_GB, "mal · quase não", "She could scarcely believe what she had witnessed.", "Ela mal podia acreditar no que tinha presenciado.",
            "Mrs Dalloway", 2, app.virgil.engine.srs.CardState(),
        )
        val intervals = mapOf(
            app.virgil.engine.srs.Rating.Again to "10 min", app.virgil.engine.srs.Rating.Hard to "1 d",
            app.virgil.engine.srs.Rating.Good to "3 d", app.virgil.engine.srs.Rating.Easy to "16 d",
        )
        shot("revisao") {
            app.virgil.feature.review.ReviewScreen(
                app.virgil.feature.review.ReviewUi.Session(item, revealed = true, position = 3, total = 12, intervals = intervals, shownAt = 0),
                due = 12, reviewedToday = 2, onStart = {}, onReveal = {}, onRate = {}, onKnown = {}, onClose = {},
            )
        }
    }

    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    @Test fun progresso360() = progressoShot("progresso-360dp")

    @Test fun progresso() = progressoShot("progresso")

    private fun progressoShot(name: String) {
        val minutes = listOf(0f, 22f, 35f, 0f, 18f, 41f, 27f, 0f, 12f, 30f, 45f, 25f, 0f, 33f)
        val reviews = listOf(0f, 10f, 14f, 0f, 8f, 20f, 12f, 0f, 6f, 15f, 18f, 9f, 0f, 11f)
        val labels = (9..22).map { if (it == 22) "hoje" else "$it/11" }
        shot(name) {
            app.virgil.feature.progress.ProgressScreen(
                app.virgil.core.data.ProgressSummary(
                    books = 6, finished = 1, readingMs = 288L * 60_000, lookups = 214, vocabulary = 163, reviews = 412,
                    byLanguage = listOf(
                        app.virgil.core.data.LanguageProgress(Language.EN_GB, 92, 31),
                        app.virgil.core.data.LanguageProgress(Language.FR, 51, 12),
                        app.virgil.core.data.LanguageProgress(Language.DE, 20, 2),
                    ),
                ),
                app.virgil.core.data.DailySeries(labels, minutes),
                app.virgil.core.data.DailySeries(labels, reviews),
                listOf(app.virgil.core.data.BookProgress("Mrs Dalloway", 0.42f, false), app.virgil.core.data.BookProgress("Madame Bovary", 0.08f, false)),
            )
        }
    }

    @Test fun capasEMapa() = shot("capas-e-mapa", listOf(false)) {
        Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("Heart of Darkness" to "Joseph Conrad", "Le Rouge et le Noir" to "Stendhal", "Effi Briest" to "Theodor Fontane").forEach { (t, a) ->
                TypographicCover(t, a, modifier = Modifier.width(110.dp))
            }
        }
        Box(Modifier.padding(start = 24.dp, end = 24.dp, top = 240.dp).width(340.dp)) {
            DifficultyStrip(listOf(CefrLevel.B1, CefrLevel.B2, CefrLevel.C1, CefrLevel.B2, CefrLevel.B1, CefrLevel.B2, CefrLevel.C2, CefrLevel.C1, null, CefrLevel.B2), height = 40)
        }
    }

    private fun book(id: Long, t: String, a: String, l: Language, p: Float, d: CefrRange?) = Book(
        id, t, a, l, null, BookFormat.EPUB, null, 20, 400_000, 0, null, p, null, d, AnalysisState.Done,
    )

    private fun entry(id: Long, term: String, tr: String, ctx: String, book: String?, l: Language = Language.EN_GB) = VocabularyEntry(
        id, term, null, l, SelectionKind.Word, tr, ctx, null, null, book, 0, 0, 1, LearningState.New, null,
    )
}
