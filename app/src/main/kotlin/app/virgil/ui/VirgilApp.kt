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
import app.virgil.feature.settings.TranslationModelRoute
import app.virgil.feature.vocabulary.VocabularyRoute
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
fun VirgilApp(container: AppContainer, openEntryId: Long? = null, onEntryOpened: () -> Unit = {}) {
    val nav = rememberNavController()
    // Toque no widget: vai para o vocabulário e abre a ficha.
    androidx.compose.runtime.LaunchedEffect(openEntryId) {
        if (openEntryId != null) nav.navigate(VocabularyDest) { launchSingleTop = true }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val showBar = TopLevels.any { t -> destination?.hierarchy?.any { it.hasRoute(t.routeClass) } == true }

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
                        onOpenBook = { id -> nav.navigate(ReaderDest(id)) },
                        onOpenSettings = { nav.navigate(SettingsDest) },
                        onBookDetails = { id -> nav.navigate(BookDetailsDest(id)) },
                    )
                }
            }
            composable<VocabularyDest> { SafeArea { VocabularyRoute(container.vocabulary, openEntryId = openEntryId, onEntryConsumed = onEntryOpened) } }
            composable<ReviewDest> { SafeArea { ReviewRoute(container.reviews) } }
            composable<ProgressDest> { SafeArea { ProgressRoute(container.progress) } }
            composable<SettingsDest> {
                SafeArea(includeBottom = true) {
                    SettingsRoute(
                        prefsRepo = container.preferences,
                        profileRepo = container.profiles,
                        onBack = { nav.popBackStack() },
                        onOpenLicenses = { nav.navigate(LicensesDest) },
                        onOpenTranslation = { nav.navigate(TranslationDest) },
                        onOpenSpeech = { nav.navigate(SpeechDest) },
                        onOpenDictionaries = { nav.navigate(DictionaryDest) },
                        dictionarySummary = dictionarySummary(container),
                        onWidgetChanged = { widgetScope.launch { app.virgil.widget.WidgetUpdateWorker.schedule(context, replace = true) } },
                        translationSummary = translationSummary(container),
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
                    onStudy = { mode, c, o -> nav.navigate(StudyDest(dest.bookId, mode.name, c, o)) },
                    imageRoot = { rel -> java.io.File(container.booksRoot, rel).absolutePath },
                    onBack = { nav.popBackStack() },
                    onOpenTranslationSettings = { nav.navigate(TranslationDest) },
                    onBookDetails = { nav.navigate(BookDetailsDest(dest.bookId)) },
                )
            }
            composable<BookDetailsDest> { entry ->
                val id = entry.toRoute<BookDetailsDest>().bookId
                SafeArea(includeBottom = true) {
                    BookDetailsRoute(
                        bookId = id, insights = container.insights, onBack = { nav.popBackStack() },
                        onRead = { nav.navigate(ReaderDest(id)) { popUpTo<BookDetailsDest> { inclusive = true } } },
                        onSetLevel = { nav.navigate(SettingsDest) },
                    )
                }
            }
            composable<TranslationDest> {
                SafeArea(includeBottom = true) { TranslationModelRoute(container.models, container.translator, onBack = { nav.popBackStack() }) }
            }
            composable<StudyDest> { entry ->
                val d = entry.toRoute<StudyDest>()
                app.virgil.feature.reader.StudyRoute(
                    bookId = d.bookId, mode = app.virgil.feature.reader.StudyMode.valueOf(d.mode), startChapter = d.chapter, startOffset = d.offset,
                    store = container.bookStore, vocabulary = container.vocabulary, preferences = container.preferences,
                    translator = container.translator, speech = container.speech, ipa = container.ipa, dictionary = container.dictionaries,
                    onClose = { nav.popBackStack() }, onOpenTranslationSettings = { nav.navigate(TranslationDest) },
                )
            }
            composable<SpeechDest> {
                SafeArea(includeBottom = true) {
                    app.virgil.feature.settings.SpeechSettingsRoute(container.preferences, container.speech, onBack = { container.speech.stop(); nav.popBackStack() })
                }
            }
            composable<DictionaryDest> {
                SafeArea(includeBottom = true) {
                    app.virgil.feature.settings.DictionarySettingsRoute(container.dictionaries, container.preferences, container.appScope, onBack = { nav.popBackStack() })
                }
            }
            composable<LicensesDest> { SafeArea(includeBottom = true) { LicensesScreen(onBack = { nav.popBackStack() }) } }
        }
    }
}


@Composable
private fun translationSummary(container: AppContainer): String? {
    val installed by container.models.installed.collectAsState()
    return installed?.let { "${it.displayName} instalado · funciona sem internet" }
}

@Composable
private fun dictionarySummary(container: AppContainer): String? {
    val list by container.dictionaries.dictionaries.collectAsState()
    if (list.isEmpty()) return null
    val active = list.count { it.enabled }
    return "$active de ${list.size} ativo${if (active == 1) "" else "s"} · " + "%,d verbetes".format(list.filter { it.enabled }.sumOf { it.entryCount })
}
