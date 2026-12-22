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
import androidx.compose.foundation.border
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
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
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Spellcheck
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
    // Leitor de tela ligado: um toque já oferece a marcação (o toque duplo rápido não é possível com TalkBack).
    run {
        val am = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
        vm.screenReader = am?.isTouchExplorationEnabled == true
    }
    // Parágrafo em que o leitor está (a barra de tradução marca esse ponto).
    var readingBlock by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.doc, state.chapterIndex) {
        val doc = state.doc ?: return@LaunchedEffect
        while (true) {
            val offset = vm.currentPosition()?.second ?: 0
            readingBlock = doc.blocks.indexOfLast { it.start <= offset }.coerceAtLeast(0)
            kotlinx.coroutines.delay(1_000)
        }
    }
    // O que já está traduzido no capítulo todo, lido do cache. Só por evento: ao abrir o capítulo, quando a tarefa ou a janela
    // de leitura termina um parágrafo, quando o cartão fecha (as palavras sabidas podem ter mudado). Sem relógio; nunca roda o modelo.
    val jobState = pretranslator?.state?.collectAsStateWithLifecycle()?.value
    val jobBlocksDone = jobState?.takeIf { it.bookId == bookId && it.chapterIndex == state.chapterIndex }?.blocksDone ?: 0
    val jobPhase = jobState?.phase
    val followTick = pretranslator?.coverageTick?.collectAsStateWithLifecycle()?.value ?: 0
    LaunchedEffect(lookupOpen) { if (!lookupOpen) pretranslator?.invalidateCoverage() }
    LaunchedEffect(pretranslator, state.doc, state.language, state.chapterIndex, jobBlocksDone, jobPhase, lookupOpen, followTick) {
        val pt = pretranslator ?: return@LaunchedEffect
        val doc = state.doc ?: return@LaunchedEffect; val language = state.language ?: return@LaunchedEffect
        pt.refreshCoverage(bookId, state.chapterIndex, language, doc)
    }
    ReaderScreen(
        state = state,
        reading = p.reading,
        vm = vm,
        bookmarked = state.doc != null && vm.currentPosition()?.let { (c, o) -> vm.bookmarkNear(c, o) } != null,
        bookmarks = bookmarks.map { BookmarkRow(it.id, it.chapterIndex, it.charOffset, it.excerpt) },
        imagePath = vm::imagePath,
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
        readingBlock = readingBlock,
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
    readingBlock: Int = 0,
) {
    val paged = mode == ReadingMode.Page
    var cardHeight by remember { mutableIntStateOf(0) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) } // "toc" | "type" | "audio" | "translate" | "search" | "words"
    var focusBlock by rememberSaveable { mutableStateOf<Int?>(null) }
    val marks by vm.marks.collectAsStateWithLifecycle()
    val highlights by vm.highlights.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val passages = remember(state.doc, highlights, search.current, search.hits) {
        passagesByBlock(state.doc, state.chapterIndex, highlights, search.current?.let { search.hits.getOrNull(it) })
    }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }      // destaque aberto para edição
    var image by rememberSaveable { mutableStateOf<String?>(null) }      // imagem ampliada
    var imageAlt by rememberSaveable { mutableStateOf<String?>(null) }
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
    // Barra de tradução do capítulo: só aparece quando há algo traduzido (ou uma tradução em andamento) neste capítulo.
    val coverage = pretranslator?.coverage?.collectAsStateWithLifecycle()?.value?.takeIf { it.bookId == bookId && it.chapterIndex == state.chapterIndex }
    val jobNow = pretranslator?.state?.collectAsStateWithLifecycle()?.value?.takeIf { it.bookId == bookId && it.chapterIndex == state.chapterIndex }
    val overlay = if (state.lookup != null || state.footnote != null) true else null      // o cartão da consulta (ou da nota) ocupa o rodapé
    val showBar = state.doc != null && overlay == null && (coverage?.anyDone == true || jobNow?.running == true)
    var controlsHeight by remember { mutableIntStateOf(0) }

    BackHandler(enabled = state.lookup != null || state.footnote != null || state.controlsVisible) {
        if (state.footnote != null) vm.closeFootnote() else if (state.lookup != null) vm.clearSelection() else vm.hideControls()
    }

    // Ao voltar da Página para a Rolagem, a lista precisa mostrar a posição que a Página estava (e vice-versa).
    val density = androidx.compose.ui.platform.LocalDensity.current
    val firstMode = remember { booleanArrayOf(true) }
    LaunchedEffect(paged) { if (firstMode[0]) firstMode[0] = false else vm.relocate() }
    // Restaura a posição pedida (abertura, sumário, marcador). Na Página quem atende o pedido é o próprio leitor de páginas.
    LaunchedEffect(state.scrollTarget, paged) {
        if (paged) return@LaunchedEffect
        val t = state.scrollTarget ?: return@LaunchedEffect
        listState.scrollToItem(t.blockIndex + 1)
        // o achado da busca fica com um pouco do texto anterior à vista, não colado na borda
        val lead = if (search.current != null) with(density) { 96.dp.roundToPx() } else 0
        if (lead > 0) {
            val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == t.blockIndex + 1 }?.size ?: 0
            listState.scrollBy(size * t.fraction - lead)
        } else if (t.fraction > 0f) {
            val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == t.blockIndex + 1 }?.size ?: 0
            if (size > 0) listState.scrollToItem(t.blockIndex + 1, (size * t.fraction).toInt())
        }
        vm.scrollConsumed()
    }
    // Mantém a passagem selecionada visível acima do cartão de consulta.
    LaunchedEffect(state.lookup?.selection?.blockIndex, overlay, paged) {
        if (paged || overlay == null) return@LaunchedEffect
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
                val gestures = remember(vm) { TextGestures(vm::tapText, vm::onBackgroundTap, vm::startExpression, vm::extendExpression, vm::finishExpression, onImage = { path, alt -> image = path; imageAlt = alt }) }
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
                        topInset = top, // fixo enquanto houver tradutor: a barra aparece e some (cartão, primeira tradução) sem refazer as linhas da página
                        bottomInset = bottom + if (pretranslator != null) 48.dp else 0.dp,
                        coverBottomPx = if (overlay != null) cardHeight else 0, passages = passages,
                    )
                } else ChapterContent(
                    doc = doc, chapterTitle = state.chapterTitle, language = state.language, prefs = reading,
                    selection = state.lookup?.selection, listState = listState,
                    contentPadding = PaddingValues(top = top + 8.dp, bottom = bottom + if (overlay != null) 260.dp else if (showBar) 64.dp else 24.dp),
                    gestures = gestures,
                    imagePath = imagePath, nextChapterTitle = state.nextChapterTitle, isLastChapter = state.isLastChapter,
                    onNextChapter = vm::nextChapter, marks = marks, note = note, passages = passages,
                )
            }
        }

        // Linha de progresso discreta, sempre visível no rodapé. O texto rola por baixo: uma névoa na cor do papel apaga as linhas
        // que chegam ao número, em vez de deixá-las atravessar os algarismos.
        if (!paged && !state.controlsVisible && overlay == null && doc != null && !showBar) {
            val paper = Virgil.colors.background
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().height(30.dp)
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(paper.copy(alpha = 0f), paper.copy(alpha = 0.96f), paper))),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Text(
                    "${(state.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }

        // Dica de primeiro uso: some de vez com "Entendi" ou no primeiro toque numa palavra (o gesto já foi aprendido).
        val showHint = !appPrefs.readerHintSeen && doc != null && !state.controlsVisible && state.lookup == null && sheet == null
        LaunchedEffect(state.lookup != null) { if (state.lookup != null && !appPrefs.readerHintSeen) vm.dismissReaderHint() }
        AnimatedVisibility(showHint, enter = fadeIn(tween(220)), exit = fadeOut(tween(160)), modifier = Modifier.align(Alignment.BottomCenter)) {
            ReaderHint(onDismiss = vm::dismissReaderHint, modifier = Modifier.navigationBarsPadding().padding(start = Spacing.screen, end = Spacing.screen, bottom = if (showBar) 56.dp else 28.dp))
        }

        if (showBar && pretranslator != null) {
            val barBottom = if (state.controlsVisible) with(density) { controlsHeight.toDp() } else 0.dp
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .then(if (state.controlsVisible) Modifier else Modifier.navigationBarsPadding())
                    .padding(bottom = barBottom)
                    .background(Virgil.colors.background)
                    .padding(horizontal = Spacing.screen),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TranslationBar(coverage, jobNow, readingBlock, onSegment = { focusBlock = it; sheet = "translate" }, modifier = Modifier.weight(1f))
                if (!paged) Text("${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(start = Spacing.sm))
            }
        }
        val jumped = state.returnTo != null || search.current != null
        AnimatedVisibility(jumped && overlay == null && doc != null, enter = fadeIn(tween(180)), exit = fadeOut(tween(140)), modifier = Modifier.align(Alignment.BottomCenter)) {
            JumpBar(
                state.returnTo, search, onReturn = vm::returnFromJump, onHit = vm::openHit, onDismiss = { vm.dismissReturn(); vm.closeSearchHit() },
                modifier = (if (state.controlsVisible) Modifier.padding(bottom = with(density) { controlsHeight.toDp() }) else Modifier.navigationBarsPadding())
                    .padding(horizontal = Spacing.screen).padding(bottom = if (showBar) 56.dp else if (state.controlsVisible) Spacing.sm else 36.dp),
            )
        }
        AnimatedVisibility(state.controlsVisible, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.TopCenter)) {
            TopControls(state, bookmarked, onBack, onToc = { sheet = "toc" }, onBookmark = vm::toggleBookmarkHere, onInfo = onBookDetails, onWords = { sheet = "words" }, mode = mode, modes = modes, onMode = onMode)
        }
        AnimatedVisibility(state.controlsVisible, enter = fadeIn(tween(160)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.BottomCenter)) {
            Box(Modifier.onSizeChanged { controlsHeight = it.height }) {
                BottomControls(
                    state, onPrev = vm::previousChapter, onNext = vm::nextChapter, onType = { sheet = "type" }, onAudio = { sheet = "audio" },
                    audioActive = readingAloud || audioPlayback?.playing == true,
                    onTranslate = if (pretranslator != null) ({ focusBlock = null; sheet = "translate" }) else null,
                    translating = jobNow?.running == true,
                    onSearch = { sheet = "search" },
                    minutesLeft = vm.minutesLeftInChapter(),
                )
            }
        }
        AnimatedVisibility(
            overlay != null,
            enter = slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(140)) { it / 2 } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { cardHeight = it.height },
        ) {
            val footnote = state.footnote
            if (footnote != null) FootnoteCard(footnote, onOpen = vm::openFootnotePlace, onClose = vm::closeFootnote)
            else state.lookup?.let { l ->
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
                    mark = marks[app.virgil.core.data.termKey(l.text)], onMark = vm::markWord, onKnown = vm::markKnown, onShowMarking = vm::showMarking,
                    highlight = vm.selectedHighlight(highlights), onHighlight = vm::highlightSelection,
                    onEditHighlight = { editing = vm.selectedHighlight(highlights)?.id },
                )
            }
        }
    }

    when (sheet) {
        "toc" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Virgil.colors.surface) {
            TocSheet(
                state, bookmarks, highlights, onJump = { c, o -> sheet = null; vm.closeSearchHit(); vm.jumpTo(c, o); vm.hideControls() },
                onDeleteBookmark = vm::deleteBookmark, onEditHighlight = { editing = it },
            )
        }
        "search" -> ModalBottomSheet(onDismissRequest = { sheet = null }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Virgil.colors.surface) {
            SearchSheet(search, onQuery = vm::setSearch, onOpen = { i -> sheet = null; vm.openHit(i); vm.hideControls() })
        }
        "words" -> ModalBottomSheet(onDismissRequest = { sheet = null }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Virgil.colors.surface) {
            ChapterWordsSheet(vm, state, onJump = { o -> sheet = null; vm.jumpTo(state.chapterIndex, o); vm.hideControls() })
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
        "translate" -> ModalBottomSheet(onDismissRequest = { sheet = null; focusBlock = null }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Virgil.colors.surface) {
            if (pretranslator != null) TranslateSheet(pretranslator, bookId, state, vm, readingBlock, focusBlock, appPrefs.batchOnlyWhileCharging, appPrefs.translateAhead)
        }
        "type" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Virgil.colors.surface) {
            ReadingSheet(reading, theme, appPrefs, vm)
        }
    }
    highlights.firstOrNull { it.id == editing }?.let { h ->
        ModalBottomSheet(onDismissRequest = { editing = null }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Virgil.colors.surface) {
            HighlightEditor(h, onSave = { note, color -> vm.updateHighlight(h.id, note, color); editing = null }, onDelete = { vm.deleteHighlight(h.id); editing = null })
        }
    }
    image?.let { ImageViewer(imagePath(it), imageAlt, onClose = { image = null }) }
}

@Composable
private fun TopControls(state: ReaderUiState, bookmarked: Boolean, onBack: () -> Unit, onToc: () -> Unit, onBookmark: () -> Unit, onInfo: () -> Unit, onWords: () -> Unit, mode: ReadingMode, modes: List<ReadingMode>, onMode: ((ReadingMode) -> Unit)? = null) {
    var more by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Virgil.colors.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs, vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar à biblioteca") }
            Column(Modifier.weight(1f)) {
                Text(state.title, style = MaterialTheme.typography.titleSmall.copy(fontFamily = VirgilFonts.Literata), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textPrimary)
                state.chapterTitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textSecondary) }
            }
            IconButton(onClick = onBookmark) {
                Icon(if (bookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder, if (bookmarked) "Remover marcador" else "Marcar esta página", tint = if (bookmarked) Virgil.colors.accent else Virgil.colors.textPrimary)
            }
            IconButton(onClick = onToc) { Icon(Icons.AutoMirrored.Outlined.List, "Sumário, marcadores e destaques") }
            // Modo de leitura e informações do livro ficam juntos num menu: são coisas que se mexe poucas vezes por livro.
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Outlined.MoreVert, "Mais opções") }
                DropdownMenu(more, { more = false }) {
                    if (onMode != null) DropdownMenuItem(
                        text = { Text("Modo de leitura") }, leadingIcon = { Icon(Icons.Outlined.AutoStories, null) },
                        onClick = { more = false; modeMenu = true },
                    )
                    DropdownMenuItem(
                        text = { Text("Palavras do capítulo") }, leadingIcon = { Icon(Icons.Outlined.Spellcheck, null) },
                        onClick = { more = false; onWords() },
                    )
                    DropdownMenuItem(
                        text = { Text("Sobre o livro e dificuldade") }, leadingIcon = { Icon(Icons.Outlined.Info, null) },
                        onClick = { more = false; onInfo() },
                    )
                }
                if (onMode != null) ReadingModeMenu(modeMenu, { modeMenu = false }, mode, onMode, modes)
            }
        }
        VirgilDivider()
    }
}

/**
 * Controles de baixo: navegação entre capítulos na primeira linha; na segunda, as três coisas que se faz com o texto
 * (ouvir, traduzir, ajustar a leitura), cada uma com ícone e nome.
 */
@Composable
private fun BottomControls(
    state: ReaderUiState, onPrev: () -> Unit, onNext: () -> Unit, onType: () -> Unit, onAudio: () -> Unit, audioActive: Boolean,
    onTranslate: (() -> Unit)? = null, translating: Boolean = false, onSearch: () -> Unit = {}, minutesLeft: Int? = null,
) {
    Column(Modifier.fillMaxWidth().background(Virgil.colors.background).navigationBarsPadding()) {
        VirgilDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrev, enabled = state.chapterIndex > 0) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Capítulo anterior") }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Capítulo ${state.chapterIndex + 1} de ${state.chapterCount}", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textPrimary)
                val left = when {
                    minutesLeft == null -> ""
                    minutesLeft <= 1 -> ", capítulo quase no fim"
                    minutesLeft < 60 -> ", faltam $minutesLeft min no capítulo"
                    else -> ", faltam ${minutesLeft / 60} h ${minutesLeft % 60} min no capítulo"
                }
                Text("${(state.progress * 100).toInt()}% do livro$left", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
            }
            IconButton(onClick = onNext, enabled = !state.isLastChapter) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Próximo capítulo") }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = Spacing.xs), horizontalArrangement = Arrangement.SpaceEvenly) {
            ControlAction(Icons.Outlined.Search, "Buscar", "Buscar no livro", onSearch)
            ControlAction(Icons.Outlined.Headphones, "Áudio", "Áudio: ler em voz alta e áudio do capítulo", onAudio, active = audioActive)
            if (onTranslate != null) ControlAction(Icons.Outlined.Translate, "Traduzir", "Tradução do capítulo", onTranslate, active = translating)
            ControlAction(Icons.Outlined.TextFields, "Texto", "Tipografia e tema", onType)
        }
    }
}

@Composable
private fun ControlAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, description: String, onClick: () -> Unit, active: Boolean = false) {
    val tint = if (active) Virgil.colors.primary else Virgil.colors.textPrimary
    Column(
        Modifier.defaultMinSize(minWidth = 72.dp, minHeight = 48.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = description, onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

/** Folha "Aa": Tema, Fonte e Leitura (como a tradução aparece ao tocar numa palavra). Cada linha altera uma preferência real. */
@Composable
private fun ReadingSheet(reading: ReadingPreferences, theme: app.virgil.core.model.ThemeMode, prefs: app.virgil.core.model.AppPreferences, vm: ReaderViewModel) {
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
                    SectionLabel("Como a tradução aparece no texto", Modifier.padding(top = Spacing.md))
                    ChipRow { app.virgil.core.model.TranslationStyle.entries.forEach { s -> QuietChip(s.labelPt, prefs.translationStyle == s) { vm.setTranslationStyle(s) } } }
                    SectionLabel("Ao tocar em uma palavra", Modifier.padding(top = Spacing.md))
                    ChipRow { app.virgil.core.model.WordTapMode.entries.forEach { m -> QuietChip(m.labelPt, prefs.wordTapMode == m) { vm.setWordTapMode(m) } } }
                    Text(prefs.wordTapMode.hintPt + " Com um leitor de tela ligado (TalkBack), um toque sempre fala e oferece a marcação.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs))
                    SwitchRow("Palavras que passo sem tocar ficam como conhecidas", "Ao virar a página sem tocar em nada; folhear rápido e pular não contam", prefs.knownByReading) { vm.setKnownByReading(it) }
                }
            }
        }
    }
}

@Composable
private fun TocSheet(
    state: ReaderUiState, bookmarks: List<BookmarkRow>, highlights: List<app.virgil.core.database.entity.HighlightEntity>,
    onJump: (Int, Int) -> Unit, onDeleteBookmark: (Long) -> Unit, onEditHighlight: (Long) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        TabRow(
            selectedTabIndex = tab, containerColor = Virgil.colors.surface, contentColor = Virgil.colors.primary,
            indicator = { pos -> TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[tab]), height = 2.dp, color = Virgil.colors.primary) },
            divider = { VirgilDivider() },
        ) {
            Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Sumário", maxLines = 1) })
            Tab(tab == 1, onClick = { tab = 1 }, text = { Text(if (bookmarks.isEmpty()) "Marcadores" else "Marcadores ${bookmarks.size}", maxLines = 1) })
            Tab(tab == 2, onClick = { tab = 2 }, text = { Text(if (highlights.isEmpty()) "Destaques" else "Destaques ${highlights.size}", maxLines = 1) })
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
            } else if (tab == 2) {
                if (highlights.isEmpty()) {
                    item { Text("Nenhum destaque. Segure uma palavra e arraste, ou toque nela e escolha Frase ou Parágrafo; depois toque em Destacar.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(Spacing.screen)) }
                }
                items(highlights, key = { it.id }) { h ->
                    Row(Modifier.fillMaxWidth().clickable { onJump(h.chapterIndex, h.startOffset) }.padding(start = Spacing.screen, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.sm).height(androidx.compose.foundation.layout.IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(4.dp).fillMaxHeight().background(Virgil.colors.highlight(app.virgil.core.model.HighlightColor.of(h.color)).copy(alpha = 0.9f)))
                        Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                            Text("Capítulo ${h.chapterIndex + 1}", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.secondaryInk)
                            Text(h.text, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VirgilFonts.Literata), maxLines = 3, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textPrimary)
                            h.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Virgil.colors.textSecondary) }
                        }
                        IconButton(onClick = { onEditHighlight(h.id) }) { Icon(Icons.Outlined.Edit, "Editar destaque", tint = Virgil.colors.textSecondary) }
                    }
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

@Composable
private fun ReaderHint(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(app.virgil.core.designsystem.theme.VirgilShapes.medium)
            .background(Virgil.colors.surfaceRaised)
            .border(1.dp, Virgil.colors.divider, app.virgil.core.designsystem.theme.VirgilShapes.medium)
            .padding(start = Spacing.lg, top = Spacing.md, bottom = Spacing.md, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text("Toque numa palavra para ouvir e ver a tradução, a pronúncia e o dicionário.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
            Text("Toque no meio da página para os capítulos, o texto, o áudio e a tradução.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        }
        TextButton(onClick = onDismiss) { Text("Entendi") }
    }
}
