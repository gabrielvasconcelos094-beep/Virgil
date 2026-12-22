package app.virgil.feature.reader

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.Language
import app.virgil.core.model.MarkKind
import app.virgil.core.model.ReadingPreferences
import app.virgil.core.text.TextSegmenter
import app.virgil.core.designsystem.component.LocalImages
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Tudo de que a paginação depende: se algo muda, as páginas são refeitas. */
private data class PageKey(
    val doc: ChapterDoc, val prefs: ReadingPreferences, val language: Language?,
    val widthPx: Int, val heightPx: Int, val density: Float, val fontScale: Float,
)

private class Paginated(val key: PageKey, val layout: PageLayout)

/** Rótulo de teste do conteúdo de cada página (o texto na área útil, sem o rodapé). */
const val PageContentTag = "page-content"

/**
 * Modo Página: o capítulo dividido em páginas que se passam para o lado.
 *  - antes da primeira página há uma página-ponte (capítulo anterior) e depois da última outra (próximo capítulo ou fim):
 *    ao assentar numa delas o capítulo muda, então atravessar a fronteira é só continuar passando;
 *  - a página mostrada é guardada pelo offset do seu início, então mudar o tamanho da letra ou a largura refaz as
 *    páginas e volta para a que contém o mesmo trecho.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageReader(
    doc: ChapterDoc,
    chapterTitle: String?,
    language: Language?,
    prefs: ReadingPreferences,
    selection: TextSelection?,
    gestures: TextGestures,
    imagePath: (String) -> String,
    marks: Map<String, MarkKind>,
    note: WordNote?,
    /** Pedido de posição (abertura, sumário, marcador, troca de modo); [onTargetConsumed] o dá por atendido. */
    target: ScrollTarget?,
    startOffset: Int,
    hasPrevious: Boolean,
    nextChapterTitle: String?,
    isLastChapter: Boolean,
    onVisibleAt: (Int) -> Unit,
    onTargetConsumed: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onBookEnd: () -> Unit,
    topInset: Dp,
    bottomInset: Dp,
    /** Altura (px) que o cartão de consulta cobre na base da tela; a página sobe para não esconder a palavra tocada. */
    coverBottomPx: Int,
    modifier: Modifier = Modifier,
    passages: Map<Int, List<Passage>> = emptyMap(),
) {
    val colors = Virgil.colors
    val density = LocalDensity.current
    val topPad = topInset + TopRoom
    val bottomPad = bottomInset + FooterRoom
    val marked = remember(marks, language, colors) {
        if (marks.isEmpty()) null else MarkedWords(marks, TextSegmenter(language ?: Language.EN_GB), MarkPaint.of(colors))
    }
    val base = remember(prefs, language, colors) { readingBaseStyle(prefs, language, colors.textReading) }
    // A cor não muda a medida: trocar de tema não refaz as páginas.
    val measureStyle = remember(prefs, language) { readingBaseStyle(prefs, language, androidx.compose.ui.graphics.Color.Black) }
    val gap = with(density) { paragraphGapOf(prefs).toDp() }
    // "Substituir" troca o texto da palavra e refaria as linhas da página já medida: nas páginas ela aparece como balão.
    val pageNote = note?.let { if (it.style == app.virgil.core.model.TranslationStyle.Replace) it.copy(style = app.virgil.core.model.TranslationStyle.Popover) else it }
    val resolver = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    var anchor by remember { mutableIntStateOf(startOffset) }
    var boxTop by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { boxTop = it.positionInRoot().y }) {
        val widthPx = constraints.maxWidth
        val fullHeightPx = constraints.maxHeight
        val heightPx = fullHeightPx - with(density) { (topPad + bottomPad).roundToPx() }
        val pageKey = PageKey(doc, prefs, language, widthPx, heightPx, density.density, density.fontScale)
        val paginated by produceState<Paginated?>(null, pageKey) {
            value = null
            // O Paginator mede com um TextMeasurer só dele: o do tema não é seguro entre threads.
            value = withContext(Dispatchers.Default) {
                val measurer = TextMeasurer(resolver, density, androidx.compose.ui.unit.LayoutDirection.Ltr, 4)
                Paginated(pageKey, Paginator(measurer, density, measureStyle, prefs, { LocalImages.size(imagePath(it)) }).paginate(doc, widthPx, heightPx))
            }
        }
        val ready = paginated?.takeIf { it.key == pageKey }
        if (ready == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.secondary, strokeWidth = 2.dp)
            return@BoxWithConstraints
        }
        val layout = ready.layout
        val lead = if (hasPrevious) 1 else 0
        val count = layout.pages.size
        val initial = lead + layout.pageContaining(target?.offset ?: anchor, SlackChars)

        key(ready) {
            val pager = rememberPagerState(initialPage = initial) { lead + count + 1 }
            LaunchedEffect(target?.token) {
                val t = target ?: return@LaunchedEffect
                val page = lead + layout.pageContaining(t.offset, SlackChars)
                if (pager.currentPage != page) pager.scrollToPage(page)
                anchor = t.offset
                onTargetConsumed()
            }
            LaunchedEffect(pager) {
                snapshotFlow { pager.settledPage }.collect { p ->
                    when {
                        p < lead -> onPreviousChapter()
                        p >= lead + count -> if (isLastChapter) onBookEnd() else onNextChapter()
                        else -> { anchor = layout.pages[p - lead].startOffset; onVisibleAt(anchor) }
                    }
                }
            }

            // O cartão de consulta cobre a base da tela: a página sobe o necessário para a palavra tocada ficar acima dele.
            var selectionBottom by remember { mutableFloatStateOf(-1f) }
            val applied = remember { intArrayOf(0) }
            val limit = with(density) { 12.dp.toPx() }
            val topLimit = with(density) { (topInset + 56.dp).toPx() }
            val wanted = if (selection == null || selectionBottom < 0f || coverBottomPx == 0) 0 else {
                val free = boxTop + fullHeightPx - coverBottomPx - limit
                (selectionBottom - free).coerceIn(0f, (selectionBottom - topLimit).coerceAtLeast(0f)).toInt()
            }
            val shift by animateIntAsState(wanted, label = "page-shift")
            applied[0] = shift

            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 0) { index ->
                val local = index - lead
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    when {
                        local < 0 -> BridgePage("Capítulo anterior", null)
                        local >= count -> BridgePage(if (isLastChapter) "Fim do livro" else "Próximo capítulo", if (isLastChapter) null else nextChapterTitle)
                        else -> {
                            val page = layout.pages[local]
                            Column(
                                Modifier.padding(top = topPad).fillMaxWidth().offset { IntOffset(0, -shift) }.testTag(PageContentTag),
                            ) {
                                page.fragments.forEach { f ->
                                    key(f.blockIndex, f.from) {
                                        val block = doc.blocks[f.blockIndex]
                                        when (block.type) {
                                            BlockType.Image -> BookImage(block, imagePath, prefs.horizontalMarginDp, gestures.onImage, Modifier.height(with(density) { imageSlotPx(density, heightPx, widthPx, prefs.horizontalMarginDp, block.image?.let { LocalImages.size(imagePath(it)) }).toDp() }))
                                            BlockType.Separator -> BookSeparator(base, prefs)
                                            else -> TextBlock(
                                                block, f.blockIndex, f.from, f.to, base, prefs, selection, gestures, gap, marked,
                                                pageNote?.takeIf { it.blockIndex == f.blockIndex },
                                                lastOfBlock = f.lastOfBlock, bottomGap = f.showBottomGap,
                                                onSelectionBottom = { y -> selectionBottom = y + applied[0] },
                                                passages = passages[f.blockIndex].orEmpty(),
                                            )
                                        }
                                    }
                                }
                            }
                            PageFooter(chapterTitle, local + 1, count, bottomInset, prefs.horizontalMarginDp.dp)
                        }
                    }
                }
            }
        }
    }
}

/** Tolerância, em caracteres, ao voltar de uma posição medida em pixels (ver [PageLayout.pageContaining]). */
private const val SlackChars = 32
private val TopRoom = 40.dp
private val FooterRoom = 44.dp

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PageFooter(title: String?, number: Int, total: Int, bottomInset: Dp, margin: Dp) {
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = margin).padding(bottom = bottomInset + 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title.orEmpty(), style = MaterialTheme.typography.labelSmall.copy(fontFamily = VirgilFonts.Literata, letterSpacing = 0.02.em),
            color = Virgil.colors.textSecondary.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Text(
            "$number / $total", style = MaterialTheme.typography.labelSmall.copy(fontFamily = VirgilFonts.Literata),
            color = Virgil.colors.textSecondary.copy(alpha = 0.8f), modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/** Página entre capítulos: aparece por um instante enquanto o capítulo vizinho abre (ou fica, no fim do livro). */
@Composable
private fun BridgePage(label: String, title: String?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 40.dp)) {
            Text("⁂", color = Virgil.colors.secondary, style = MaterialTheme.typography.titleLarge)
            Text(label, style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textSecondary)
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.primary, textAlign = TextAlign.Center)
        }
    }
}
