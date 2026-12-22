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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    val reviews by lazy { ReviewRepository(database, newPerDay = preferences.preferences.map { it.newWordsPerDay }.distinctUntilChanged()) }
    val notebook by lazy { app.virgil.core.data.NotebookRepository(database) }
    val savedData by lazy { app.virgil.core.data.SavedDataRepository(database) }
    val bookFiles by lazy { BookFiles(booksRoot) }
    val bookStore by lazy { BookStore(database, bookFiles) }
    val imports by lazy { ImportController(appContext) }
    val models by lazy { ModelStore(appContext, database) }
    /** Depois de restaurar uma cópia, o modelo pode estar no aparelho sem constar no banco restaurado. */
    fun reconcileModels() { appScope.launch { runCatching { models.reconcile() }.onFailure { android.util.Log.w("Virgil", "modelos não conferidos", it) } } }
    /** Áudios de capítulo gerados (arquivos em files/audio + tabela chapter_audio). */
    val audioStore by lazy {
        app.virgil.engine.audio.ChapterAudioStore(database, java.io.File(appContext.filesDir, "audio")).also { store ->
            // Depois de reinstalar com o backup do Android, o banco volta mas os arquivos de áudio não: limpa as linhas órfãs.
            appScope.launch { runCatching { store.reconcile() } }
        }
    }
    /** Vozes neurais opcionais baixadas pelo usuário (files/voices). */
    val voices by lazy { app.virgil.engine.audio.VoiceStore.of(java.io.File(appContext.filesDir, "voices")) }
    /** Escolhas do leitor para o trabalho em lote (só carregando, bateria mínima). */
    private val batchSettings: kotlinx.coroutines.flow.StateFlow<app.virgil.core.model.power.BatchSettings> by lazy {
        val flow = kotlinx.coroutines.flow.MutableStateFlow(app.virgil.core.model.power.BatchSettings())
        appScope.launch { preferences.preferences.collect { flow.value = app.virgil.core.model.power.BatchSettings(it.batchOnlyWhileCharging, it.batchMinBattery) } }
        flow
    }
    /** O app está à vista? (alguma tela iniciada). O trabalho especulativo e o lote param quando o app vai para o segundo plano. */
    private val appActive: kotlinx.coroutines.flow.StateFlow<Boolean> by lazy {
        val flow = kotlinx.coroutines.flow.MutableStateFlow(true)
        (appContext as? android.app.Application)?.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: android.app.Activity) { started++; flow.value = true }
            // girar a tela recria a atividade (stop + start): isso não é ir para o segundo plano
            override fun onActivityStopped(activity: android.app.Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (!activity.isChangingConfigurations) flow.value = started > 0
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
        flow
    }
    private val conditionSource by lazy { app.virgil.engine.translation.AndroidConditionSource(appContext) }
    val pretranslator by lazy { app.virgil.feature.reader.ChapterPretranslator(
            translator, appScope,
            known = app.virgil.feature.reader.KnownWordsFilter { language, keys -> vocabulary.knownKeys(language, keys) },
            // tarefa pedida: respeita "só carregando"; janela da leitura: trabalho especulativo, para primeiro
            batchGate = app.virgil.engine.translation.BatchGate(conditionSource, batchSettings, appActive, sheddable = false),
            followGate = app.virgil.engine.translation.BatchGate(conditionSource, batchSettings, appActive, sheddable = true),
            db = database,
        ) }
    /** Amostras das vozes neurais (a mesma frase para todas), guardadas no cache do app. */
    val voiceSamples by lazy {
        app.virgil.engine.audio.VoiceSamples(java.io.File(appContext.cacheDir, "voice-samples"), { voices.isInstalled(it) }, { voices.synthesizer(it) })
    }
    val audioPlayer by lazy { app.virgil.engine.audio.ChapterAudioPlayer() }
    val insights by lazy { BookInsights(database) }
    /** Escopo de longa duração para tarefas do app (agendamento de análises). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("Virgil", "falha em tarefa de fundo", e) })
    val analysisScheduler by lazy { AnalysisScheduler(appContext, database, appScope) }
    private val translatorLazy = lazy { LocalTranslationEngine(database, models, appContext.applicationInfo.nativeLibraryDir) }
    val translator by translatorLazy
    /** Evita criar o motor só para responder a onTrimMemory. */
    val translatorIfCreated: LocalTranslationEngine? get() = if (translatorLazy.isInitialized()) translator else null
    /** Voz do sistema (TextToSpeech); criada na primeira tela que precisa dela. */
    val speech by lazy { app.virgil.engine.speech.AndroidSpeechEngine(appContext) }
    /** Ouvir uma palavra fora do leitor (revisão e vocabulário), com a voz e a velocidade escolhidas em Pronúncia. */
    val pronouncer: app.virgil.core.model.Pronouncer by lazy {
        object : app.virgil.core.model.Pronouncer {
            override fun available(language: app.virgil.core.model.Language) = speech.availability(language) == app.virgil.engine.speech.VoiceAvailability.Ready
            override fun speak(text: String, language: app.virgil.core.model.Language) {
                appScope.launch(Dispatchers.Main) {
                    val s = preferences.preferences.first().speech
                    speech.speak(text, language, rate = s.rate, voiceId = s.voices[language.iso639], id = "word:$text")
                }
            }
            override fun stop() = speech.stop()
        }
    }
    /** Dicionários Kindle importados pelo usuário (um arquivo SQLite por dicionário). */
    val dictionaries by lazy { app.virgil.engine.dictionary.DictionaryLibrary(java.io.File(appContext.filesDir, "dictionaries"), appContext.cacheDir) }
    /** Léxicos IPA offline (assets), carregados por idioma sob demanda. */
    val ipa by lazy { app.virgil.engine.speech.AssetIpaSource(appContext) }

    /** Cópia de segurança dos dados do leitor (Ajustes › Cópia de segurança). */
    val userData by lazy { userDataBackup(appContext) }
    val backupController by lazy {
        app.virgil.feature.settings.BackupController(userData, appScope) { out, includeDictionaries, onProgress ->
            exportUserData(database, userData, out, includeDictionaries, onProgress)
        }
    }

    companion object {
        /** Exporta com o banco aberto: grava o diário WAL no banco e trava as gravações enquanto o par banco + diário é copiado. */
        fun exportUserData(
            database: VirgilDatabase, backup: app.virgil.core.data.backup.UserDataBackup,
            out: java.io.OutputStream, includeDictionaries: Boolean, onProgress: (Long) -> Unit,
        ): Long {
            runCatching { database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
            return backup.export(out, includeDictionaries, { block -> database.runInTransaction(Runnable { block() }) }, onProgress)
        }

        fun userDataBackup(context: Context): app.virgil.core.data.backup.UserDataBackup {
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
            return app.virgil.core.data.backup.UserDataBackup(
                context.filesDir, context.getDatabasePath(VirgilDatabase.NAME), VirgilDatabase.VERSION, version,
            )
        }
    }
}
