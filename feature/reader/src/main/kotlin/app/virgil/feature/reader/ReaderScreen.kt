package app.virgil.feature.reader

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import app.virgil.core.model.power.PauseReason
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.designsystem.component.ChipRow
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.component.ReadingControls
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.model.ReadingMode
import app.virgil.core.model.ReadingPreferences
import app.virgil.engine.books.BookStore
import app.virgil.engine.translation.Translator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter

@Composable
fun ReaderRoute(
    bookId: Long,
    store: BookStore,
    vocabulary: VocabularyRepository,
    preferences: PreferencesRepository,
    translator: Translator?,
    imageRoot: (String) -> String,
    onBack: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onBookDetails: () -> Unit = {},
    speech: app.virgil.engine.speech.SpeechEngine? = null,
    ipa: app.virgil.engine.speech.IpaSource? = null,
    dictionary: app.virgil.engine.dictionary.DictionarySource? = null,
    audio: ReaderAudio? = null,
    pretranslator: ChapterPretranslator? = null,
    /** Troca o modo de leitura na posição atual (capítulo, offset). Quem navega também grava a preferência. */
    onSwitchMode: ((ReadingMode, Int, Int) -> Unit)? = null,
) {
    val vm: ReaderViewModel = viewModel(key = "reader-$bookId", factory = viewModelFactory { initializer { ReaderViewModel(bookId, store, vocabulary, preferences, translator, speech, ipa, dictionary) } })
    val state by vm.state.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()

    // Sessão de leitura acompanha o ciclo de vida (tela visível = lendo).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> vm.onStartReading()
                Lifecycle.Event.ON_STOP -> vm.onStopReading()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // O áudio gerado toca dentro do app (não há serviço de mídia em segundo plano): sair do leitor o interrompe.
    DisposableEffect(audio) { onDispose { audio?.player?.stop() } }

    val p = prefs ?: return
    ReaderWindowEffects(p.reading)
    // Tradução à frente: acompanha a leitura e deixa no cache o bloco atual e os próximos; pausa com o cartão aberto.
    val lookupOpen = state.lookup != null
    LaunchedEffect(pretranslator, p.translateAhead, state.doc, state.language, lookupOpen) {
        val pt = pretranslator ?: return@LaunchedEffect
        val doc = state.doc; val language = state.language
        if (!p.translateAhead || doc == null || language == null) { pt.stopFollowing(); return@LaunchedEffect }
        while (true) {
            val offset = vm.currentPosition()?.second ?: 0
            pt.follow(bookId, state.chapterIndex, language, doc, doc.blocks.indexOfLast { it.start <= offset }.coerceAtLeast(0), paused = lookupOpen)
            kotlinx.coroutines.delay(1_500)
        }
    }
    DisposableEffect(pretranslator) { onDispose { pretranslator?.stopFollowing() } }
    ReaderScreen(
        state = state,
        reading = p.reading,
        vm = vm,
        bookmarked = state.doc != null && vm.currentPosition()?.let { (c, o) -> vm.bookmarkNear(c, o) } != null,
        bookmarks = bookmarks.map { BookmarkRow(it.id, it.chapterIndex, it.charOffset, it.excerpt) },
        imagePath = imageRoot,
        onBack = onBack,
        onOpenTranslationSettings = onOpenTranslationSettings,
        onBookDetails = onBookDetails,
        theme = p.theme,
        translationStyle = p.translationStyle,
        mode = if (p.readingMode == ReadingMode.Page) ReadingMode.Page else ReadingMode.Scroll,
        // Rolagem e Página são o mesmo leitor com outro desenho: só trocam a preferência. Frase e Parágrafo são outra tela.
        onMode = { mode: ReadingMode ->
            vm.hideControls()
            if (mode == ReadingMode.Scroll || mode == ReadingMode.Page) vm.setReadingMode(mode)
            else onSwitchMode?.let { switch ->
                val (c, o) = vm.currentPosition() ?: (state.chapterIndex to 0)
                switch(mode, c, o)
            }
        },
        modes = if (onSwitchMode != null) OfferedModes else OfferedModes.filter { it == ReadingMode.Scroll || it == ReadingMode.Page },
        dictionary = dictionary,
        audio = audio,
        pretranslator = pretranslator,
        bookId = bookId,
        appPrefs = p,
    )
}

data class BookmarkRow(val id: Long, val chapterIndex: Int, val charOffset: Int, val excerpt: String)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ReaderScreen(
    state: ReaderUiState,
    reading: ReadingPreferences,
    vm: ReaderViewModel,
    bookmarked: Boolean,
    bookmarks: List<BookmarkRow>,
    imagePath: (String) -> String,
    onBack: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onBookDetails: () -> Unit,
    theme: app.virgil.core.model.ThemeMode,
    translationStyle: app.virgil.core.model.TranslationStyle = app.virgil.core.model.TranslationStyle.Popover,
    mode: ReadingMode = ReadingMode.Scroll,
    onMode: ((ReadingMode) -> Unit)? = null,
    modes: List<ReadingMode> = OfferedModes,
    dictionary: app.virgil.engine.dictionary.DictionarySource? = null,
    audio: ReaderAudio? = null,
    pretranslator: ChapterPretranslator? = null,
    bookId: Long = 0,
    appPrefs: app.virgil.core.model.AppPreferences = app.virgil.core.model.AppPreferences(),
) {
    val paged = mode == ReadingMode.Page
    var cardHeight by remember { mutableIntStateOf(0) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) } // "toc" | "type"
    val marks by vm.marks.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var followAudio by rememberSaveable { mutableStateOf(true) }
    val speakingId by vm.speaking.collectAsStateWithLifecycle()
    val readingAloud = speakingId?.startsWith(READ_ALOUD) == true
    val audioPlayback = audio?.player?.state?.collectAsStateWithLifecycle()?.value
    // O áudio tocando só guia a rolagem se for deste capítulo: a linha do tempo é de outro capítulo/livro caso contrário.
    val bookAudio = remember(audio, bookId) { audio?.store?.forBook(bookId) }?.collectAsStateWithLifecycle(initialValue = emptyList())?.value.orEmpty()
    val audioIsThisChapter = audioPlayback?.audioId?.let { id -> bookAudio.firstOrNull { it.id == id }?.chapterIndex == state.chapterIndex } == true
    // Acompanhar o trecho falado (leitura ao vivo ou áudio gerado): rola até o parágrafo quando ele sai do campo de visão.
    val spokenBlock = if (readingAloud) speakingId?.removePrefix(READ_ALOUD)?.substringBefore(':')?.toIntOrNull()
        else audioPlayback?.takeIf { it.playing && audioIsThisChapter }?.block
    val listeningNow = readingAloud || audioPlayback?.playing == true
    LaunchedEffect(listeningNow) { vm.setListening(listeningNow) }
    LaunchedEffect(spokenBlock, followAudio, paged) {
        val b = spokenBlock ?: return@LaunchedEffect
        if (paged || !followAudio || state.lookup != null) return@LaunchedEffect
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == b + 1 }
        val comfortable = item != null && item.offset >= 0 && item.offset + item.size <= info.viewportEndOffset * 0.8f
        if (!comfortable) listState.animateScrollToItem(b + 1)
    }
    Immersive(hidden = !state.controlsVisible && sheet == null)

    BackHandler(enabled = state.lookup != null || state.controlsVisible) {
        if (state.lookup != null) vm.clearSelection() else vm.hideControls()
    }

    // Ao voltar da Página para a Rolagem, a lista precisa mostrar a posição que a Página estava (e vice-versa).
    val firstMode = remember { booleanArrayOf(true) }
    LaunchedEffect(paged) { if (firstMode[0]) firstMode[0] = false else vm.relocate() }
    // Restaura a posição pedida (abertura, sumário, marcador). Na Página quem atende o pedido é o próprio leitor de páginas.
    LaunchedEffect(state.scrollTarget, paged) {
        if (paged) return@LaunchedEffect
        val t = state.scrollTarget ?: return@LaunchedEffect
        listState.scrollToItem(t.blockIndex + 1)
        if (t.fraction > 0f) {
            val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == t.blockIndex + 1 }?.size ?: 0
            if (size > 0) listState.scrollToItem(t.blockIndex + 1, (size * t.fraction).toInt())
        }
        vm.scrollConsumed()
    }
    // Mantém a passagem selecionada visível acima do cartão de consulta.
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(state.lookup?.selection?.blockIndex, paged) {
        if (paged) return@LaunchedEffect
        val sel = state.lookup?.selection ?: return@LaunchedEffect
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == sel.blockIndex + 1 } ?: return@LaunchedEffect
        val cardTop = info.viewportEndOffset - with(density) { 300.dp.roundToPx() }
        val itemBottom = item.offset + item.size
        if (itemBottom > cardTop) {
            // Rola o suficiente para o fim do parágrafo ficar acima do cartão, sem tirar seu início da tela.
            val delta = minOf(itemBottom - cardTop, item.offset - info.viewportStartOffset - with(density) { 72.dp.roundToPx() }).coerceAtLeast(0)
            if (delta > 0) listState.animateScrollBy(delta.toFloat())
        }
    }
    // Informa a posição visível (o view model salva com debounce).
    LaunchedEffect(listState, state.doc, paged) {
        if (paged) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            // a primeira leitura é a da lista ainda no lugar antigo (troca de modo, capítulo novo): só vale o que vem depois
            .drop(1)
            .filter { state.scrollTarget == null }
            .collect { (index, offset) ->
                if (index == 0) { vm.onVisible(0, 0f); return@collect }
                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                val blocks = state.doc?.blocks?.size ?: 0
                if (index - 1 < blocks) vm.onVisible(index - 1, if (info == null || info.size == 0) 0f else (offset.toFloat() / info.size).coerceIn(0f, 1f))
                else vm.reachedEnd()
            }
    }

    Box(
        Modifier.fillMaxSize().background(Virgil.colors.background)
            .pointerInput(Unit) { detectTapGestures(onTap = { vm.onBackgroundTap() }) },
    ) {
        val doc = state.doc
        when {
            state.error != null -> Text(state.error, color = Virgil.colors.textSecondary, modifier = Modifier.align(Alignment.Center).padding(32.dp))
            doc == null -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Virgil.colors.secondary, strokeWidth = 2.dp)
            else -> {
                val top = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
                val bottom = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
                val gestures = remember(vm) { TextGestures(vm::tapText, vm::onBackgroundTap, vm::startExpression, vm::extendExpression, vm::finishExpression) }
                val note = remember(state.lookup, translationStyle) { wordNote(state.lookup, translationStyle) }
                if (paged) {
                    val start = remember { vm.currentPosition()?.second ?: 0 }
                    PageReader(
                        doc = doc, chapterTitle = state.chapterTitle, language = state.language, prefs = reading,
                        selection = state.lookup?.selection, gestures = gestures, imagePath = imagePath, marks = marks, note = note,
                        target = state.scrollTarget, startOffset = start,
                        hasPrevious = state.chapterIndex > 0, nextChapterTitle = state.nextChapterTitle, isLastChapter = state.isLastChapter,
                        onVisibleAt = vm::onVisibleAt, onTargetConsumed = vm::scrollConsumed,
                        onPreviousChapter = vm::previousChapterAtEnd, onNextChapter = vm::nextChapter, onBookEnd = vm::reachedEnd,
                        topInset = top, bottomInset = bottom,
                        coverBottomPx = if (state.lookup != null) cardHeight else 0,
                    )
                } else ChapterContent(
                    doc = doc, chapterTitle = state.chapterTitle, language = state.language, prefs = reading,
                    selection = state.lookup?.selection, listState = listState,
                    contentPadding = PaddingValues(top = top + 8.dp, bottom = bottom + if (state.lookup != null) 260.dp else 24.dp),
                    gestures = gestures,
                    imagePath = imagePath, nextChapterTitle = state.nextChapterTitle, isLastChapter = state.isLastChapter,
                    onNextChapter = vm::nextChapter, marks = marks, note = note,
                )
            }
        }

        // Linha de progresso discreta, sempre visível no rodapé.
        if (!paged && !state.controlsVisible && state.lookup == null && doc != null) {
            Text(
                "${(state.progress * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 6.dp),
            )
        }

        AnimatedVisibility(state.controlsVisible, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.TopCenter)) {
            TopControls(state, bookmarked, onBack, onToc = { sheet = "toc" }, onBookmark = vm::toggleBookmarkHere, onInfo = onBookDetails, mode = mode, modes = modes, onMode = onMode)
        }
        AnimatedVisibility(state.controlsVisible, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.BottomCenter)) {
            BottomControls(state, onPrev = vm::previousChapter, onNext = vm::nextChapter, onType = { sheet = "type" }, onAudio = { sheet = "audio" }, audioActive = readingAloud || audioPlayback?.playing == true)
        }
        AnimatedVisibility(
            state.lookup != null,
            enter = slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(140)) { it / 2 } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { cardHeight = it.height },
        ) {
            state.lookup?.let { l ->
                val speaking by vm.speaking.collectAsStateWithLifecycle()
                val voiceReady by vm.voiceReady.collectAsStateWithLifecycle()
                val context = androidx.compose.ui.platform.LocalContext.current
                val controls = if (!vm.hasSpeech) null else SpeechControls(
                    playing = speaking == l.speechId,
                    availability = remember(voiceReady, state.language) { vm.voiceAvailability() },
                    languageName = (state.language ?: app.virgil.core.model.Language.EN_GB).displayNamePt.lowercase().substringBefore(" ("),
                    onPlay = vm::speak,
                    onInstallVoice = { openVoiceInstall(context) },
                )
                LookupCard(
                    l, onKind = vm::expand, onSave = vm::saveSelection, onClose = vm::clearSelection, onOpenSettings = onOpenTranslationSettings, speech = controls,
                    onTranslateInContext = vm::translateInContext, onOpenDictionaryEntry = vm::openDictionaryEntry, dictionaryImages = dictionary,
                    mark = marks[app.virgil.core.data.termKey(l.text)], onMark = vm::markWord, onKnown = vm::markKnown,
                )
            }
        }
    }

    when (sheet) {
        "toc" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Virgil.colors.surface) {
            TocSheet(state, bookmarks, onJump = { c, o -> sheet = null; vm.goToChapter(c, o); vm.hideControls() }, onDeleteBookmark = vm::deleteBookmark)
        }
        "audio" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Virgil.colors.surface) {
            val voiceReady by vm.voiceReady.collectAsStateWithLifecycle()
            val context = androidx.compose.ui.platform.LocalContext.current
            AudioSheet(
                audio = audio, bookId = bookId, chapterIndex = state.chapterIndex, chapterTitle = state.chapterTitle, language = state.language,
                readingAloud = readingAloud, availability = remember(voiceReady, state.language) { vm.voiceAvailability() }, hasSystemSpeech = vm.hasSpeech, paged = paged,
                follow = followAudio, onFollow = { followAudio = it },
                onReadAloud = { audio?.player?.stop(); vm.readAloud(); sheet = null; vm.hideControls() },
                preferNeural = state.language?.let { it.iso639 in (appPrefs.speech.neural) } == true,
                systemVoice = remember(voiceReady, state.language, appPrefs.speech.voices) { vm.systemVoiceName() },
                onStopReadAloud = vm::stopReadAloud,
                onInstallVoice = { openVoiceInstall(context) },
            )
        }
        "type" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Virgil.colors.surface) {
            ReadingSheet(reading, theme, appPrefs, vm, pretranslator, bookId, state)
        }
    }
}

@Composable
private fun TopControls(state: ReaderUiState, bookmarked: Boolean, onBack: () -> Unit, onToc: () -> Unit, onBookmark: () -> Unit, onInfo: () -> Unit, mode: ReadingMode, modes: List<ReadingMode>, onMode: ((ReadingMode) -> Unit)? = null) {
    var modeMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Virgil.colors.background.copy(alpha = 0.97f)).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs, vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar à biblioteca") }
            Column(Modifier.weight(1f)) {
                Text(state.title, style = MaterialTheme.typography.titleSmall.copy(fontFamily = VirgilFonts.Literata), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textPrimary)
                state.chapterTitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textSecondary) }
            }
            IconButton(onClick = onBookmark) {
                Icon(if (bookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder, if (bookmarked) "Remover marcador" else "Marcar esta página", tint = if (bookmarked) Virgil.colors.accent else Virgil.colors.textPrimary)
            }
            if (onMode != null) {
                Box {
                    IconButton(onClick = { modeMenu = true }) { Icon(Icons.Outlined.AutoStories, "Modo de leitura") }
                    ReadingModeMenu(modeMenu, { modeMenu = false }, mode, onMode, modes)
                }
            }
            IconButton(onClick = onInfo) { Icon(Icons.Outlined.Info, "Sobre o livro e dificuldade") }
            IconButton(onClick = onToc) { Icon(Icons.AutoMirrored.Outlined.List, "Sumário e marcadores") }
        }
        VirgilDivider()
    }
}

@Composable
private fun BottomControls(state: ReaderUiState, onPrev: () -> Unit, onNext: () -> Unit, onType: () -> Unit, onAudio: () -> Unit, audioActive: Boolean) {
    Column(Modifier.fillMaxWidth().background(Virgil.colors.background.copy(alpha = 0.97f)).navigationBarsPadding()) {
        VirgilDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs, vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrev, enabled = state.chapterIndex > 0) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Capítulo anterior") }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Capítulo ${state.chapterIndex + 1} de ${state.chapterCount}", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textPrimary)
                Text("${(state.progress * 100).toInt()}% do livro", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
            }
            IconButton(onClick = onAudio) { Icon(Icons.Outlined.Headphones, "Áudio: ler em voz alta e áudio do capítulo", tint = if (audioActive) Virgil.colors.primary else Virgil.colors.textPrimary) }
            IconButton(onClick = onType) { Icon(Icons.Outlined.TextFields, "Tipografia e tema") }
            IconButton(onClick = onNext, enabled = !state.isLastChapter) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Próximo capítulo") }
        }
    }
}

/** Folha "Aa": Tema, Fonte e Leitura (como a tradução aparece ao tocar numa palavra). Cada linha altera uma preferência real. */
@Composable
private fun ReadingSheet(reading: ReadingPreferences, theme: app.virgil.core.model.ThemeMode, prefs: app.virgil.core.model.AppPreferences, vm: ReaderViewModel, pretranslator: ChapterPretranslator?, bookId: Long, state: ReaderUiState) {
    var tab by rememberSaveable { mutableIntStateOf(1) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = Spacing.lg)) {
        TabRow(
            selectedTabIndex = tab, containerColor = Virgil.colors.surface, contentColor = Virgil.colors.primary,
            indicator = { pos -> TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[tab]), height = 2.dp, color = Virgil.colors.primary) },
            divider = { VirgilDivider() },
        ) {
            Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Tema") })
            Tab(tab == 1, onClick = { tab = 1 }, text = { Text("Fonte") })
            Tab(tab == 2, onClick = { tab = 2 }, text = { Text("Leitura") })
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            when (tab) {
                0 -> {
                    SectionLabel("Aparência")
                    app.virgil.core.designsystem.component.ThemePicker(theme) { vm.setTheme(it) }
                }
                1 -> ReadingControls(reading, vm::setReading)
                else -> {
                    if (pretranslator != null) PretranslationSection(pretranslator, bookId, state, vm, prefs.batchOnlyWhileCharging, prefs.translateAhead)
                    SectionLabel("Como a tradução aparece no texto", Modifier.padding(top = Spacing.md))
                    ChipRow { app.virgil.core.model.TranslationStyle.entries.forEach { s -> QuietChip(s.labelPt, prefs.translationStyle == s) { vm.setTranslationStyle(s) } } }
                    SwitchRow("Marcar palavras tocadas como \"não sei\"", "A palavra entra no vocabulário e fica realçada até você marcar \"Já sei\"", prefs.autoSaveLookups) { vm.setAutoSave(it) }
                    SwitchRow("Palavras que passo sem tocar ficam como conhecidas", "Ao virar a página sem tocar em nada; folhear rápido e pular não contam", prefs.knownByReading) { vm.setKnownByReading(it) }
                }
            }
        }
    }
}

@Composable
private fun TocSheet(state: ReaderUiState, bookmarks: List<BookmarkRow>, onJump: (Int, Int) -> Unit, onDeleteBookmark: (Long) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        TabRow(
            selectedTabIndex = tab, containerColor = Virgil.colors.surface, contentColor = Virgil.colors.primary,
            indicator = { pos -> TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[tab]), height = 2.dp, color = Virgil.colors.primary) },
            divider = { VirgilDivider() },
        ) {
            Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Sumário") })
            Tab(tab == 1, onClick = { tab = 1 }, text = { Text("Marcadores (${bookmarks.size})") })
        }
        LazyColumn(Modifier.fillMaxWidth().height(460.dp)) {
            if (tab == 0) {
                items(state.toc) { t ->
                    val current = t.chapterIndex == state.chapterIndex
                    Text(
                        t.title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata),
                        color = if (current) Virgil.colors.primary else Virgil.colors.textPrimary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { onJump(t.chapterIndex, t.charOffset) }
                            .padding(start = Spacing.screen + (16 * t.depth).dp, end = Spacing.screen, top = Spacing.md, bottom = Spacing.md),
                    )
                }
            } else {
                if (bookmarks.isEmpty()) {
                    item { Text("Nenhum marcador. Toque no ícone de marcador no topo para guardar uma passagem.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(Spacing.screen)) }
                }
                items(bookmarks, key = { it.id }) { b ->
                    Row(Modifier.fillMaxWidth().clickable { onJump(b.chapterIndex, b.charOffset) }.padding(start = Spacing.screen, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Capítulo ${b.chapterIndex + 1}", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.secondaryInk)
                            Text(b.excerpt, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VirgilFonts.Literata), maxLines = 2, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textPrimary)
                        }
                        IconButton(onClick = { onDeleteBookmark(b.id) }) { Icon(Icons.Outlined.Delete, "Remover marcador", tint = Virgil.colors.textSecondary) }
                    }
                }
            }
        }
    }
}

/** Oculta as barras do sistema durante a leitura; reaparecem com os controles ou com um gesto da borda. */
@Composable
private fun Immersive(hidden: Boolean) {
    val view = LocalView.current
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(hidden) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}


/** Abre a instalação de dados de voz do mecanismo do sistema (ou as configurações de voz). */
internal fun openVoiceInstall(context: android.content.Context) {
    val install = android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    val settings = android.content.Intent("com.android.settings.TTS_SETTINGS").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(install) }.recoverCatching { context.startActivity(settings) }
}

/** "Traduzir o capítulo agora": deixa no cache a tradução de cada frase e palavra, para tocar só mostrar. */
@Composable
private fun PretranslationSection(p: ChapterPretranslator, bookId: Long, state: ReaderUiState, vm: ReaderViewModel, onlyCharging: Boolean, ahead: Boolean) {
    val st by p.state.collectAsStateWithLifecycle()
    val doc = state.doc
    val language = state.language
    // Ao abrir: se este capítulo ficou pela metade antes de o app ser encerrado, mostra o que já está pronto.
    LaunchedEffect(bookId, state.chapterIndex, doc, language) { if (doc != null && language != null) p.inspect(bookId, state.chapterIndex, language, doc) }
    val mine = st.bookId == bookId && st.chapterIndex == state.chapterIndex
    SectionLabel("Tradução do capítulo")
    SwitchRow("Traduzir à frente enquanto leio", "Mantém traduzidos o parágrafo atual e os 3 seguintes; para quando você toca numa palavra, o aparelho esquenta ou a bateria baixa", ahead) { vm.setTranslateAhead(it) }
    SwitchRow("Traduzir o capítulo só com o carregador", "A tradução em lote fica aguardando enquanto o aparelho não estiver carregando", onlyCharging) { vm.setBatchOnlyWhileCharging(it) }
    Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            "Traduz de uma vez as frases e as palavras deste capítulo, a partir de onde você está, um parágrafo por vez. Depois, tocar numa palavra só mostra o resultado. Usa o processador e a bateria; funciona com o app aberto e para sozinha se o aparelho esquentar ou a bateria ficar baixa.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
        )
        if (mine) {
            st.message()?.let {
                val attention = st.phase == JobPhase.Paused
                Text(it, style = MaterialTheme.typography.labelLarge, color = if (attention) Virgil.colors.primary else Virgil.colors.textSecondary)
            }
            if (st.blocks.isNotEmpty()) {
                BlockStrip(st.blocks, st.currentBlock)
                Text(
                    "${st.blocksDone} concluídos · ${st.blocksPending} pendentes" + (if (st.blocksError > 0) " · ${st.blocksError} com erro" else "") + " · ${st.blocks.size} parágrafos",
                    style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary,
                )
                Text("${st.done} de ${st.total} itens (frases e palavras)", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
            }
            if (st.skippedKnown > 0 && st.running) Text("${st.skippedKnown} palavras que você já conhece ficaram de fora.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
            if (st.phase == JobPhase.Finished) st.stats?.takeIf { it.inferredItems > 0 }?.let { m ->
                Text(
                    "Medido neste aparelho: ${m.inferredItems} itens traduzidos pelo modelo, ${m.avgItemMs} ms em média; ${m.thermalPauses} pausas por calor, ${m.batteryPauses} por bateria.",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                )
            }
            st.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
        } else {
            st.error?.takeIf { st.bookId == bookId }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
        }
        val begin = {
            if (doc != null && language != null) {
                val from = if (mine && st.phase == JobPhase.Interrupted) st.fromBlock
                else vm.currentPosition()?.let { (_, o) -> doc.blocks.indexOfLast { it.start <= o }.coerceAtLeast(0) } ?: 0
                p.start(bookId, state.chapterIndex, language, doc, from)
            }
        }
        if (!mine && st.running) {
            val where = if (st.bookId == bookId) "o capítulo ${st.chapterIndex + 1}" else "outro livro"
            Text("A tradução de $where está em andamento. Pause ou cancele para traduzir este capítulo.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.primary)
            st.message()?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary) }
        }
        if (st.running) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                val manuallyPaused = st.phase == JobPhase.Paused && (st.pause == PauseReason.Manual || st.pause == PauseReason.ModelUnavailable)
                if (manuallyPaused) TonalButton("Retomar", onClick = p::resume, compact = true)
                else TonalButton("Pausar", onClick = p::pause, compact = true)
                TonalButton("Cancelar", onClick = p::cancel, compact = true)
            }
        } else {
            TonalButton(
                when {
                    mine && st.phase == JobPhase.Interrupted -> "Continuar a traduzir o capítulo"
                    mine && st.phase == JobPhase.Cancelled && st.done > 0 -> "Continuar a traduzir o capítulo"
                    else -> "Traduzir este capítulo agora"
                },
                onClick = begin, enabled = doc != null && language != null, compact = true,
            )
        }
    }
}

/** Faixa de parágrafos: cada traço é um parágrafo (ou um grupo deles, se forem muitos), colorido pelo estado. */
@Composable
private fun BlockStrip(blocks: List<BlockState>, current: Int) {
    val maxSegments = 60
    val per = (blocks.size + maxSegments - 1) / maxSegments
    val segments = blocks.chunked(per.coerceAtLeast(1))
    val curSeg = if (current >= 0) current / per.coerceAtLeast(1) else -1
    Row(Modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        segments.forEachIndexed { i, g ->
            val color = when {
                i == curSeg -> Virgil.colors.primary
                g.any { it == BlockState.Error } -> Virgil.colors.error
                g.all { it == BlockState.Done } -> Virgil.colors.primary.copy(alpha = 0.55f)
                else -> Virgil.colors.textSecondary.copy(alpha = 0.18f)
            }
            Box(Modifier.weight(1f).fillMaxHeight().background(color))
        }
    }
}
