package app.virgil.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.virgil.feature.reader.ReaderRoute
import app.virgil.AppContainer
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.feature.library.BookDetailsRoute
import app.virgil.feature.library.LibraryRoute
import app.virgil.feature.progress.ProgressRoute
import app.virgil.feature.review.ReviewRoute
import app.virgil.feature.settings.LicensesScreen
import app.virgil.feature.settings.SettingsRoute
import app.virgil.feature.settings.ModelsRoute
import app.virgil.feature.settings.AudioLibraryRoute
import app.virgil.feature.vocabulary.VocabularyRoute
import app.virgil.core.model.ReadingMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable object LibraryDest
@Serializable object VocabularyDest
@Serializable object ReviewDest
@Serializable object ProgressDest
@Serializable object SettingsDest
@Serializable object LicensesDest
@Serializable object SpeechDest
@Serializable object DictionaryDest
@Serializable data class StudyDest(val bookId: Long, val mode: String, val chapter: Int, val offset: Int)
@Serializable object TranslationDest
@Serializable object AudioLibraryDest
@Serializable object BackupDest
@Serializable object NotebookDest
@Serializable data class BookDetailsDest(val bookId: Long)
@Serializable data class ReaderDest(val bookId: Long)

private data class TopLevel(val route: Any, val routeClass: KClass<*>, val label: String, val icon: ImageVector)

private val TopLevels = listOf(
    TopLevel(LibraryDest, LibraryDest::class, "Biblioteca", Icons.AutoMirrored.Outlined.LibraryBooks),
    TopLevel(VocabularyDest, VocabularyDest::class, "Vocabulário", Icons.Outlined.Translate),
    TopLevel(ReviewDest, ReviewDest::class, "Revisar", Icons.Outlined.Spa),
    TopLevel(ProgressDest, ProgressDest::class, "Progresso", Icons.Outlined.Insights),
)

@Composable
fun VirgilApp(container: AppContainer, openEntryId: Long? = null, onEntryOpened: () -> Unit = {}, arrivals: Int = 0, openBookId: Long? = null, onBookOpened: () -> Unit = {}) {
    val nav = rememberNavController()
    // Toque no widget: vai para o vocabulário e abre a ficha.
    androidx.compose.runtime.LaunchedEffect(openEntryId) {
        if (openEntryId != null) nav.navigate(VocabularyDest) { launchSingleTop = true }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val showBar = TopLevels.any { t -> destination?.hierarchy?.any { it.hasRoute(t.routeClass) } == true }

    // Destino de cada modo de leitura: rolagem (e página) no leitor; frase na tela de estudo.
    // chapter < 0 = retomar da posição salva do livro.
    fun destinationFor(bookId: Long, mode: ReadingMode, chapter: Int, offset: Int): Any = when (mode) {
        ReadingMode.Sentence -> StudyDest(bookId, "Sentence", chapter, offset)
        ReadingMode.Scroll, ReadingMode.Page -> ReaderDest(bookId)
    }
    val openScope = androidx.compose.runtime.rememberCoroutineScope()
    /** Abre o livro direto no modo salvo (sem passar pelo leitor), para o Voltar sempre cair na biblioteca. */
    fun openBook(id: Long, fromDetails: Boolean = false) {
        openScope.launch {
            val mode = container.preferences.preferences.first().readingMode
            val dest = destinationFor(id, mode, -1, 0)
            if (fromDetails) nav.navigate(dest) { popUpTo<BookDetailsDest> { inclusive = true } } else nav.navigate(dest)
        }
    }
    // Chegaram arquivos de outro app: a biblioteca mostra o andamento e, se algo der errado, o motivo.
    androidx.compose.runtime.LaunchedEffect(arrivals) {
        if (arrivals > 0) nav.popBackStack(LibraryDest, inclusive = false)
    }
    // Livro recebido de outro app ("Abrir com" Virgil), já importado.
    androidx.compose.runtime.LaunchedEffect(openBookId) {
        if (openBookId != null) {
            nav.popBackStack(LibraryDest, inclusive = false)
            openBook(openBookId)
            onBookOpened()
        }
    }
    /** Abre o livro numa passagem escolhida no caderno ou no vocabulário; o leitor oferece a volta ao ponto em que estava. */
    fun openPassage(bookId: Long, chapter: Int, offset: Int) {
        openScope.launch {
            val mode = container.preferences.preferences.first().readingMode.let { if (it == ReadingMode.Sentence) ReadingMode.Scroll else it }
            app.virgil.feature.reader.StudyHandoff.position.value = app.virgil.feature.reader.StudyHandoff.Position(bookId, chapter, offset, visit = true)
            nav.navigate(destinationFor(bookId, mode, chapter, offset))
        }
    }
    /** Troca de modo substitui a tela atual (Voltar continua levando à biblioteca) e leva a posição junto. */
    fun switchMode(bookId: Long, mode: ReadingMode, chapter: Int, offset: Int, fromStudy: Boolean) {
        container.appScope.launch { container.preferences.update { setReadingMode(mode) } }
        val dest = destinationFor(bookId, mode, chapter, offset)
        // só o leitor recebe a posição por repasse; as telas de estudo já recebem capítulo e offset no destino
        if (dest is ReaderDest) app.virgil.feature.reader.StudyHandoff.position.value = app.virgil.feature.reader.StudyHandoff.Position(bookId, chapter, offset)
        if (fromStudy) nav.navigate(dest) { popUpTo<StudyDest> { inclusive = true } } else nav.navigate(dest) { popUpTo<ReaderDest> { inclusive = true } }
    }

    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val widgetScope = androidx.compose.runtime.rememberCoroutineScope()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBar) {
                Column {
                    VirgilDivider()
                    NavigationBar(containerColor = Virgil.colors.background, tonalElevation = 0.dp) {
                        TopLevels.forEach { t ->
                            val selected = destination?.hierarchy?.any { it.hasRoute(t.routeClass) } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    nav.navigate(t.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(t.icon, contentDescription = null) },
                                label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Virgil.colors.primary,
                                    selectedTextColor = Virgil.colors.primary,
                                    indicatorColor = Virgil.colors.surfaceSunken,
                                    unselectedIconColor = Virgil.colors.textSecondary,
                                    unselectedTextColor = Virgil.colors.textSecondary,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = LibraryDest,
            modifier = Modifier.fillMaxSize().padding(padding),
            // Transições discretas: um esmaecimento curto, sem deslizamentos chamativos.
            enterTransition = { fadeIn(tween(180)) },
            exitTransition = { fadeOut(tween(120)) },
            popEnterTransition = { fadeIn(tween(180)) },
            popExitTransition = { fadeOut(tween(120)) },
        ) {
            composable<LibraryDest> {
                SafeArea {
                    LibraryRoute(
                        repo = container.library,
                        store = container.bookStore,
                        imports = container.imports,
                        onOpenBook = { id -> openBook(id) },
                        onOpenSettings = { nav.navigate(SettingsDest) },
                        onBookDetails = { id -> nav.navigate(BookDetailsDest(id)) },
                        preferences = container.preferences, notebook = container.notebook,
                        onOpenNotebook = { nav.navigate(NotebookDest) },
                    )
                }
            }
            composable<VocabularyDest> { SafeArea { VocabularyRoute(container.vocabulary, openEntryId = openEntryId, onEntryConsumed = onEntryOpened, pronouncer = container.pronouncer, onOpenInBook = ::openPassage) } }
            composable<NotebookDest> { SafeArea(includeBottom = true) { app.virgil.feature.library.NotebookRoute(container.notebook, onBack = { nav.popBackStack() }, onOpen = ::openPassage) } }
            composable<ReviewDest> { SafeArea { ReviewRoute(container.reviews, container.preferences, container.pronouncer) } }
            composable<ProgressDest> { SafeArea { ProgressRoute(container.progress) } }
            composable<SettingsDest> {
                SafeArea(includeBottom = true) {
                    SettingsRoute(
                        prefsRepo = container.preferences,
                        profileRepo = container.profiles,
                        vocabulary = container.vocabulary,
                        savedData = container.savedData,
                        onBack = { nav.popBackStack() },
                        onOpenLicenses = { nav.navigate(LicensesDest) },
                        onOpenTranslation = { nav.navigate(TranslationDest) },
                        onOpenSpeech = { nav.navigate(SpeechDest) },
                        onOpenDictionaries = { nav.navigate(DictionaryDest) },
                        dictionarySummary = dictionarySummary(container),
                        onWidgetChanged = { widgetScope.launch { app.virgil.widget.WidgetUpdateWorker.schedule(context, replace = true) } },
                        translationSummary = translationSummary(container),
                        onOpenAudioLibrary = { nav.navigate(AudioLibraryDest) },
                        audioSummary = audioSummary(container),
                        onOpenBackup = { nav.navigate(BackupDest) },
                    )
                }
            }
            composable<ReaderDest> { entry ->
                val dest = entry.toRoute<ReaderDest>()
                ReaderRoute(
                    bookId = dest.bookId,
                    store = container.bookStore,
                    vocabulary = container.vocabulary,
                    preferences = container.preferences,
                    translator = container.translator,
                    speech = container.speech,
                    ipa = container.ipa,
                    dictionary = container.dictionaries,
                    pretranslator = container.pretranslator,
                    onSwitchMode = { mode, c, o -> switchMode(dest.bookId, mode, c, o, fromStudy = false) },
                    onBack = { nav.popBackStack() },
                    onOpenTranslationSettings = { nav.navigate(TranslationDest) },
                    onBookDetails = { nav.navigate(BookDetailsDest(dest.bookId)) },
                    audio = remember(container) { app.virgil.feature.reader.ReaderAudio(container.audioStore, container.audioPlayer, container.voices, onOpenModels = { nav.navigate(TranslationDest) }, onOpenVoices = { nav.navigate(SpeechDest) }) },
                )
            }
            composable<BookDetailsDest> { entry ->
                val id = entry.toRoute<BookDetailsDest>().bookId
                SafeArea(includeBottom = true) {
                    BookDetailsRoute(
                        bookId = id, insights = container.insights, onBack = { nav.popBackStack() },
                        onRead = { openBook(id, fromDetails = true) },
                        onSetLevel = { nav.navigate(SettingsDest) },
                    )
                }
            }
            composable<TranslationDest> {
                SafeArea(includeBottom = true) {
                    ModelsRoute(container.models, container.translator, container.voices, container.audioStore, onOpenAudioLibrary = { nav.navigate(AudioLibraryDest) }, onBack = { nav.popBackStack() }, preferences = container.preferences)
                }
            }
            composable<AudioLibraryDest> {
                SafeArea(includeBottom = true) { AudioLibraryRoute(container.audioStore, container.audioPlayer, container.database, onBack = { nav.popBackStack() }) }
            }
            composable<StudyDest> { entry ->
                val d = entry.toRoute<StudyDest>()
                app.virgil.feature.reader.StudyRoute(
                    bookId = d.bookId, mode = app.virgil.feature.reader.StudyMode.valueOf(d.mode), startChapter = d.chapter.takeIf { it >= 0 }, startOffset = d.offset.takeIf { d.chapter >= 0 },
                    store = container.bookStore, vocabulary = container.vocabulary, preferences = container.preferences,
                    translator = container.translator, speech = container.speech, ipa = container.ipa, dictionary = container.dictionaries,
                    audio = remember(container) { app.virgil.feature.reader.ReaderAudio(container.audioStore, container.audioPlayer, container.voices, onOpenModels = { nav.navigate(TranslationDest) }, onOpenVoices = { nav.navigate(SpeechDest) }) },
                    onClose = { nav.popBackStack() }, onOpenTranslationSettings = { nav.navigate(TranslationDest) },
                    onSwitchMode = { mode, c, o -> switchMode(d.bookId, mode, c, o, fromStudy = true) },
                )
            }
            composable<SpeechDest> {
                SafeArea(includeBottom = true) {
                    app.virgil.feature.settings.SpeechSettingsRoute(
                        container.preferences, container.speech, onBack = { container.speech.stop(); container.audioPlayer.stop(); nav.popBackStack() },
                        voices = container.voices, samples = container.voiceSamples, player = container.audioPlayer, onOpenModels = { nav.navigate(TranslationDest) },
                    )
                }
            }
            composable<DictionaryDest> {
                SafeArea(includeBottom = true) {
                    app.virgil.feature.settings.DictionarySettingsRoute(container.dictionaries, container.preferences, container.appScope, onBack = { nav.popBackStack() })
                }
            }
            composable<BackupDest> {
                SafeArea(includeBottom = true) {
                    app.virgil.feature.settings.BackupRoute(
                        container.backupController,
                        onRestart = { app.virgil.RestartActivity.restart(context) },
                        onBack = { nav.popBackStack() },
                    )
                }
            }
            composable<LicensesDest> { SafeArea(includeBottom = true) { LicensesScreen(onBack = { nav.popBackStack() }) } }
        }
    }
}


@Composable
private fun translationSummary(container: AppContainer): String? {
    val installed by container.models.installed.collectAsState()
    return installed?.let { "${it.displayName} em uso · funciona sem internet" }
}

@Composable
private fun audioSummary(container: AppContainer): String? {
    val total by container.audioStore.totalBytes.collectAsState(initial = 0L)
    return if (total > 0) "%.1f MB de áudios de capítulo no aparelho".format(java.util.Locale.forLanguageTag("pt-BR"), total / 1e6) else null
}

@Composable
private fun dictionarySummary(container: AppContainer): String? {
    val list by container.dictionaries.dictionaries.collectAsState()
    if (list.isEmpty()) return null
    val active = list.count { it.enabled }
    return "$active de ${list.size} ativo${if (active == 1) "" else "s"} · " + "${app.virgil.core.model.PtFormat.thousands(list.filter { it.enabled }.sumOf { it.entryCount }.toLong())} verbetes"
}
