package app.virgil

import android.content.Context
import app.virgil.core.data.LibraryRepository
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.ProfileRepository
import app.virgil.core.data.ProgressRepository
import app.virgil.core.data.ReviewRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.datastore.PreferencesStore
import app.virgil.engine.books.BookFiles
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.importer.ImportController
import app.virgil.engine.analysis.AnalysisScheduler
import app.virgil.engine.analysis.BookInsights
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import app.virgil.engine.translation.LocalTranslationEngine
import app.virgil.engine.translation.ModelStore

/**
 * Grafo de dependências do app (injeção manual — ADR-0006).
 * Tudo é criado de forma preguiçosa: abrir o app não abre o banco antes da primeira tela precisar.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: VirgilDatabase by lazy { VirgilDatabase.getInstance(appContext) }
    private val preferencesStore by lazy { PreferencesStore(appContext) }

    val preferences by lazy { PreferencesRepository(preferencesStore) }
    val booksRoot by lazy { java.io.File(appContext.filesDir, "books") }
    val library by lazy { LibraryRepository(database, booksRoot) }
    val vocabulary by lazy { VocabularyRepository(database) }
    val profiles by lazy { ProfileRepository(database) }
    val progress by lazy { ProgressRepository(database) }
    val reviews by lazy { ReviewRepository(database) }
    val bookFiles by lazy { BookFiles(booksRoot) }
    val bookStore by lazy { BookStore(database, bookFiles) }
    val imports by lazy { ImportController(appContext) }
    val models by lazy { ModelStore(appContext, database) }
    /** Áudios de capítulo gerados (arquivos em files/audio + tabela chapter_audio). */
    val audioStore by lazy {
        app.virgil.engine.audio.ChapterAudioStore(database, java.io.File(appContext.filesDir, "audio")).also { store ->
            // Depois de reinstalar com o backup do Android, o banco volta mas os arquivos de áudio não: limpa as linhas órfãs.
            appScope.launch { runCatching { store.reconcile() } }
        }
    }
    /** Vozes neurais opcionais baixadas pelo usuário (files/voices). */
    val voices by lazy { app.virgil.engine.audio.VoiceStore.of(java.io.File(appContext.filesDir, "voices")) }
    val pretranslator by lazy { app.virgil.feature.reader.ChapterPretranslator(translator, appScope) }
    val audioPlayer by lazy { app.virgil.engine.audio.ChapterAudioPlayer() }
    val insights by lazy { BookInsights(database) }
    /** Escopo de longa duração para tarefas do app (agendamento de análises). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("Virgil", "falha em tarefa de fundo", e) })
    val analysisScheduler by lazy { AnalysisScheduler(appContext, database, appScope) }
    private val translatorLazy = lazy { LocalTranslationEngine(database, models, appContext.applicationInfo.nativeLibraryDir) }
    private val llmEngine by translatorLazy
    /** Tradutor offline do Google ML Kit (opção ao lado da IA do aparelho). */
    val mlKit: app.virgil.engine.translation.MlKitBackend by lazy { app.virgil.engine.translation.GoogleMlKitBackend() }
    /** O que a interface usa: escolhe entre a IA do aparelho e o ML Kit conforme a preferência. */
    val translator: app.virgil.engine.translation.Translator by lazy {
        app.virgil.engine.translation.SwitchableTranslator(
            llmEngine, app.virgil.engine.translation.MlKitTranslator(mlKit),
            preferences.preferences.map { it.translationEngine }.distinctUntilChanged(), appScope,
        )
    }
    /** Evita criar o motor só para responder a onTrimMemory. */
    val translatorIfCreated: LocalTranslationEngine? get() = if (translatorLazy.isInitialized()) llmEngine else null
    /** Voz do sistema (TextToSpeech); criada na primeira tela que precisa dela. */
    val speech by lazy { app.virgil.engine.speech.AndroidSpeechEngine(appContext) }
    /** Léxicos IPA offline (assets), carregados por idioma sob demanda. */
    /** Dicionários Kindle importados pelo usuário (um arquivo SQLite por dicionário). */
    val dictionaries by lazy { app.virgil.engine.dictionary.DictionaryLibrary(java.io.File(appContext.filesDir, "dictionaries"), appContext.cacheDir) }
    val ipa by lazy { app.virgil.engine.speech.AssetIpaSource(appContext) }
}
