package app.virgil.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.virgil.core.model.ReadingMode
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.Language
import app.virgil.engine.books.BookStore
import app.virgil.engine.speech.IpaSource
import app.virgil.engine.speech.SpeechEngine
import app.virgil.engine.translation.Translator
import kotlin.math.abs

/** Velocidades oferecidas no modo de estudo (a escolha vale também para o cartão de consulta). */
private val Rates = listOf(0.6f, 0.75f, 0.9f, 1.0f, 1.2f)

@Composable
fun StudyRoute(
    bookId: Long,
    mode: StudyMode,
    startChapter: Int?,
    startOffset: Int?,
    store: BookStore,
    vocabulary: VocabularyRepository,
    preferences: PreferencesRepository,
    translator: Translator?,
    speech: SpeechEngine?,
    ipa: IpaSource?,
    dictionary: app.virgil.engine.dictionary.DictionarySource? = null,
    onClose: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    /** Troca de modo na posição atual (capítulo, offset); quem navega também grava a preferência. */
    onSwitchMode: (ReadingMode, Int, Int) -> Unit = { _, _, _ -> },
) {
    val vm: StudyViewModel = viewModel(
        key = "study-$bookId-$mode-$startChapter-$startOffset",
        factory = viewModelFactory { initializer { StudyViewModel(bookId, mode, startChapter, startOffset, store, vocabulary, preferences, translator, speech, ipa, dictionary) } },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val speaking by vm.speaking.collectAsStateWithLifecycle()
    val marks by vm.marks.collectAsStateWithLifecycle()
    val leave = { vm.leave(); onClose() }
    BackHandler { if (state.lookup != null) vm.closeLookup() else leave() }
    StudyScreen(
        state = state, rate = prefs?.speech?.rate ?: 0.9f, fontSizeSp = prefs?.reading?.fontSizeSp ?: 19f,
        speaking = speaking, vm = vm, onClose = leave, onOpenTranslationSettings = onOpenTranslationSettings, dictionary = dictionary, marks = marks,
        onSwitchMode = { m -> vm.leave(); val (c, o) = vm.currentPosition() ?: (state.chapterIndex to 0); onSwitchMode(m, c, o) },
    )
}

@Composable
internal fun StudyScreen(
    state: StudyUiState,
    rate: Float,
    fontSizeSp: Float,
    speaking: String?,
    vm: StudyViewModel,
    onClose: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    dictionary: app.virgil.engine.dictionary.DictionarySource? = null,
    marks: Map<String, app.virgil.core.model.MarkKind> = emptyMap(),
    onSwitchMode: (ReadingMode) -> Unit = {},
) {
    val unit = state.unit
    val colors = Virgil.colors
    val marked = remember(marks, state.language, colors) {
        if (marks.isEmpty()) null else MarkedWords(marks, app.virgil.core.text.TextSegmenter(state.language ?: Language.EN_GB), MarkPaint.of(colors))
    }
    val sentence = state.mode == StudyMode.Sentence
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Barra de cima: sair · linha fina de progresso com um ponto · posição
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs, vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, if (sentence) "Sair do modo frase" else "Sair do modo parágrafo") }
                ProgressLine(state.progress, Modifier.weight(1f))
                Text(
                    if (state.units.isNotEmpty()) "${state.index + 1}/${state.units.size}" else "",
                    style = MaterialTheme.typography.labelMedium, color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = Spacing.md),
                )
            }

            when {
                state.error != null -> Text(state.error, color = colors.textSecondary, modifier = Modifier.padding(Spacing.screen))
                state.loading || unit == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (state.loading) CircularProgressIndicator(color = colors.secondary, strokeWidth = 2.dp)
                    else TranslationText(state.translation, 15f, onOpenTranslationSettings)
                }
                else -> {
                    // Troca de unidade com um deslize curto para o lado em que o leitor caminha.
                    AnimatedContent(
                        targetState = Triple(state.chapterIndex, state.index, unit),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        transitionSpec = {
                            val forward = targetState.first > initialState.first || (targetState.first == initialState.first && targetState.second >= initialState.second)
                            val dir = if (forward) 1 else -1
                            (slideInHorizontally(tween(200)) { it / 6 * dir } + fadeIn(tween(200))) togetherWith
                                (slideOutHorizontally(tween(160)) { -it / 6 * dir } + fadeOut(tween(120)))
                        },
                        label = "unidade",
                    ) { (_, _, u) ->
                        Column(
                            Modifier.fillMaxSize()
                                .swipeUnits { if (it < 0) vm.next() else vm.previous() }
                                .verticalScroll(rememberScrollState())
                                .padding(start = Spacing.screen + 4.dp, end = Spacing.screen + 4.dp, top = Spacing.xl, bottom = 120.dp),
                        ) {
                            val size = if (sentence) fontSizeSp * 1.45f else fontSizeSp * 1.1f
                            TappableText(
                                text = u.text,
                                selection = state.lookup?.selection?.takeIf { it.blockIndex == state.index }?.let { it.start until it.end },
                                style = TextStyle(
                                    fontFamily = VirgilFonts.Literata, fontSize = size.sp, lineHeight = (size * 1.45f).sp,
                                    color = colors.textReading, hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph,
                                ),
                                onTap = vm::tapWord, marked = marked,
                            )
                            Spacer(Modifier.height(Spacing.lg))
                            TranslateToggle(state.translationVisible, vm::toggleTranslation)
                            // Tradução da palavra tocada: entre a frase e a tradução da frase.
                            val gloss = state.lookup?.let { l -> savedTranslation(l)?.let { l.text to it } }
                            if (gloss != null) {
                                Spacer(Modifier.height(Spacing.md))
                                WordGloss(gloss.first, gloss.second, (size * 0.62f).coerceAtLeast(15f))
                            }
                            if (state.translationVisible) {
                                Spacer(Modifier.height(Spacing.md))
                                TranslationText(state.translation, (size * 0.62f).coerceAtLeast(15f), onOpenTranslationSettings)
                            }
                        }
                    }
                }
            }
        }

        // Pílula flutuante: anterior · ouvir a unidade inteira · próxima · velocidade · modo
        var modeMenu by remember { mutableStateOf(false) }
        val unitPlaying = vm.isUnitSpeaking(speaking)
        Surface(
            shape = RoundedCornerShape(32.dp), color = colors.surfaceRaised, shadowElevation = 10.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.divider),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = Spacing.lg),
        ) {
            Row(Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::previous, enabled = state.hasPrevious) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, if (sentence) "Frase anterior" else "Parágrafo anterior")
                }
                if (vm.hasSpeech) {
                    FilledIconButton(
                        onClick = vm::speakUnit, enabled = unit != null, modifier = Modifier.size(52.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    ) { Icon(if (unitPlaying) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, if (unitPlaying) "Parar" else "Ouvir") }
                }
                IconButton(onClick = vm::next, enabled = state.hasNext) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, if (sentence) "Próxima frase" else "Próximo parágrafo")
                }
                TextButton(onClick = {
                    val i = Rates.indexOfFirst { abs(it - rate) < 0.01f }
                    vm.setRate(Rates[(i + 1).mod(Rates.size)])
                }) { Text("${"%.2f".format(rate).trimEnd('0').trimEnd('.', ',')}×", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary) }
                Box {
                    IconButton(onClick = { modeMenu = true }) { Icon(Icons.Outlined.AutoStories, "Modo de leitura") }
                    ReadingModeMenu(modeMenu, { modeMenu = false }, state.mode.asReadingMode(), onSwitchMode)
                }
            }
        }

        AnimatedVisibility(
            state.lookup != null,
            enter = slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(140)) { it / 2 } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            state.lookup?.let { l ->
                val voiceReady by vm.voiceReady.collectAsStateWithLifecycle()
                val context = LocalContext.current
                val controls = if (!vm.hasSpeech) null else SpeechControls(
                    playing = speaking == l.speechId,
                    availability = remember(voiceReady, state.language) { vm.voiceAvailability() },
                    languageName = (state.language ?: Language.EN_GB).displayNamePt.lowercase().substringBefore(" ("),
                    onPlay = vm::speakWord,
                    onInstallVoice = { openVoiceInstall(context) },
                )
                LookupCard(l, onKind = {}, onSave = vm::saveWord, onClose = vm::closeLookup, onOpenSettings = onOpenTranslationSettings, speech = controls, showKinds = false, onTranslateInContext = vm::translateInContext, onOpenDictionaryEntry = vm::openDictionaryEntry, dictionaryImages = dictionary, mark = marks[app.virgil.core.data.termKey(l.text)], onMark = vm::markWord, onKnown = vm::markKnown)
            }
        }
    }
}

/** Linha fina de progresso com um ponto na ponta (o fio do livro). */
@Composable
private fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    val p = progress.coerceIn(0f, 1f)
    val c = Virgil.colors
    Box(
        modifier.height(12.dp).clearAndSetSemantics { contentDescription = "Progresso do livro: ${(p * 100).toInt()}%" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(c.divider))
        Box(Modifier.fillMaxWidth(p).height(3.dp).clip(CircleShape).background(c.primary))
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(p.coerceAtLeast(0.001f)))
            Box(Modifier.size(9.dp).clip(CircleShape).background(c.primary))
            if (p < 1f) Spacer(Modifier.weight((1f - p).coerceAtLeast(0.001f)))
        }
    }
}

/** Botão sob a frase: liga ou desliga a tradução automática das unidades. */
@Composable
private fun TranslateToggle(on: Boolean, onClick: () -> Unit) {
    val c = Virgil.colors
    Row(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(if (on) c.primary.copy(alpha = 0.12f) else c.surfaceSunken)
            .clickable(onClick = onClick)
            .semantics { contentDescription = if (on) "Ocultar tradução" else "Mostrar tradução" }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.Translate, null, Modifier.size(18.dp), tint = if (on) c.primary else c.textSecondary)
        Text(if (on) "Tradução ligada" else "Traduzir", style = MaterialTheme.typography.labelLarge, color = if (on) c.primary else c.textSecondary)
    }
}

/** A palavra tocada e o seu significado curto, logo abaixo da frase. */
@Composable
private fun WordGloss(word: String, gloss: String, sizeSp: Float) {
    val c = Virgil.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 4.dp).width(3.dp).height((sizeSp * 1.3f).dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
        Spacer(Modifier.width(10.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.textPrimary)) { append(word) }
                append("  ")
                append(gloss)
            },
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.4f).sp), color = c.textSecondary,
            maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TranslationText(t: TranslationUi, sizeSp: Float, onOpenSettings: () -> Unit) {
    val style = MaterialTheme.typography.bodyLarge.copy(fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.45f).sp)
    when (t) {
        TranslationUi.Skipped -> Unit
        TranslationUi.NoModel -> Column {
            Text("Sem modelo de tradução instalado: a frase original, a voz e o IPA continuam disponíveis.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary)
            TextButton(onClick = onOpenSettings, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Ver opções de tradução") }
        }
        TranslationUi.Working, TranslationUi.LoadingModel -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = Virgil.colors.secondary)
            Spacer(Modifier.size(Spacing.sm))
            Text(
                if (t == TranslationUi.LoadingModel) "preparando o modelo de tradução…" else "traduzindo neste aparelho…",
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
        }
        is TranslationUi.Streaming -> Text(t.text, style = style, color = Virgil.colors.textSecondary.copy(alpha = 0.8f))
        is TranslationUi.Ready -> Text(t.text, style = style, color = Virgil.colors.textSecondary)
        is TranslationUi.Failed -> Text(t.message, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
    }
}

/** Texto com palavras tocáveis: o deslocamento real do toque no layout decide a palavra. */
@Composable
private fun TappableText(text: String, selection: IntRange?, style: TextStyle, onTap: (Int) -> Unit, marked: MarkedWords? = null) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val selColor = Virgil.colors.selection
    val annotated: AnnotatedString = remember(text, selection, selColor, marked) {
        buildAnnotatedString {
            append(text)
            applyMarks(text, marked)
            if (selection != null && selection.first >= 0 && selection.last < text.length) {
                addStyle(SpanStyle(background = selColor), selection.first, selection.last + 1)
            }
        }
    }
    Text(
        annotated, style = style, onTextLayout = { layout = it },
        modifier = Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { pos -> layout?.let { onTap(it.getOffsetForPosition(pos)) } } },
    )
}

/** Deslizar para os lados troca de unidade (além dos botões). */
private fun Modifier.swipeUnits(onSwipe: (Float) -> Unit): Modifier = pointerInput(Unit) {
    var total = 0f
    detectHorizontalDragGestures(
        onDragStart = { total = 0f },
        onDragEnd = { if (abs(total) > 120f) onSwipe(total); total = 0f },
        onHorizontalDrag = { _, d -> total += d },
    )
}
