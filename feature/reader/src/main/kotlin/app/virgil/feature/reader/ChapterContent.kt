package app.virgil.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import app.virgil.core.designsystem.component.TranslationBubble
import app.virgil.core.designsystem.component.TranslationTag
import app.virgil.core.designsystem.component.translationWordTint
import app.virgil.core.model.TranslationStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.virgil.core.designsystem.component.FileImage
import app.virgil.core.designsystem.component.LocalImages
import androidx.compose.foundation.layout.BoxWithConstraints
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.Language
import app.virgil.core.model.ReadingPreferences
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.readable
import app.virgil.engine.books.model.SpanStyle as DocSpan
import app.virgil.core.model.TextAlign as PrefAlign

/** Callbacks de interação com o texto. Offsets são relativos ao texto do bloco. */
class TextGestures(
    val onTap: (blockIndex: Int, offset: Int) -> Boolean,
    /** Toque no texto fora de uma palavra (espaço, pontuação, fim de linha): equivale a tocar no fundo. */
    val onBackground: () -> Unit,
    val onLongPress: (blockIndex: Int, offset: Int) -> Boolean,
    val onDrag: (blockIndex: Int, offset: Int) -> Unit,
    val onDragEnd: () -> Unit,
    /** Toque numa imagem do livro (caminho relativo, descrição). */
    val onImage: (path: String, description: String?) -> Unit = { _, _ -> },
)

@Composable
fun ChapterContent(
    doc: ChapterDoc,
    chapterTitle: String?,
    language: Language?,
    prefs: ReadingPreferences,
    selection: TextSelection?,
    listState: LazyListState,
    contentPadding: PaddingValues,
    gestures: TextGestures,
    imagePath: (String) -> String,
    nextChapterTitle: String?,
    isLastChapter: Boolean,
    onNextChapter: () -> Unit,
    modifier: Modifier = Modifier,
    marks: Map<String, app.virgil.core.model.MarkKind> = emptyMap(),
    /** Tradução curta da palavra tocada, no estilo escolhido (balão, destaque, sublinhado ou substituição). */
    note: WordNote? = null,
    /** Destaques e achado da busca, por bloco. */
    passages: Map<Int, List<Passage>> = emptyMap(),
) {
    val colors = Virgil.colors
    val marked = remember(marks, language, colors) {
        if (marks.isEmpty()) null else MarkedWords(marks, app.virgil.core.text.TextSegmenter(language ?: Language.EN_GB), MarkPaint.of(colors))
    }
    val base = remember(prefs, language, colors) { readingBaseStyle(prefs, language, colors.textReading) }
    val paragraphGap = with(LocalDensity.current) { paragraphGapOf(prefs).toDp() }
    val startsWithHeading = doc.blocks.firstOrNull()?.type == BlockType.Heading

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        item(key = "header") {
            if (!startsWithHeading && !chapterTitle.isNullOrBlank()) {
                Text(
                    chapterTitle.uppercase(),
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.14.em),
                    color = colors.secondaryInk,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = prefs.horizontalMarginDp.dp).padding(top = 24.dp, bottom = 28.dp),
                )
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
        itemsIndexed(doc.blocks, key = { _, b -> b.start * 8 + b.type.ordinal }) { index, block ->
            val sel = selection?.takeIf { it.blockIndex == index }
            BlockView(
                block = block, index = index, base = base, prefs = prefs, selection = sel, gestures = gestures,
                imagePath = imagePath, paragraphGap = paragraphGap, marked = marked,
                note = note?.takeIf { it.blockIndex == index }, passages = passages[index].orEmpty(),
            )
        }
        item(key = "footer") {
            ChapterFooter(nextChapterTitle, isLastChapter, onNextChapter, prefs.horizontalMarginDp)
        }
    }
}

/** Estilo-base do texto do livro, igual na rolagem, nas páginas e na paginação. */
fun readingBaseStyle(prefs: ReadingPreferences, language: Language?, color: Color): TextStyle = TextStyle(
    fontFamily = VirgilFonts.reading(prefs.font),
    fontSize = prefs.fontSizeSp.sp,
    lineHeight = (prefs.fontSizeSp * prefs.lineHeight).sp,
    color = color,
    textAlign = if (prefs.align == PrefAlign.Justify) TextAlign.Justify else TextAlign.Start,
    hyphens = if (prefs.hyphenate) Hyphens.Auto else Hyphens.None,
    lineBreak = LineBreak.Paragraph,
    // Idioma do livro: hifenização e quebra de linha seguem as regras do idioma certo.
    localeList = language?.let { LocaleList(it.tag) },
    textIndent = if (prefs.paragraphSpacingEm < 0.05f) TextIndent(firstLine = 1.4.em) else TextIndent.None,
)

/** Espaço entre parágrafos (em sp, convertido para dp onde for usado). */
fun paragraphGapOf(prefs: ReadingPreferences) = (prefs.fontSizeSp * prefs.paragraphSpacingEm).sp

/**
 * Medidas de um bloco de texto: recuos laterais do texto (já com a barra da citação ou o marcador da lista)
 * e os espaços acima e abaixo. A rolagem desenha com elas e a paginação mede com elas, então os dois concordam.
 */
data class BlockBox(val startInset: Dp, val endInset: Dp, val top: Dp, val bottom: Dp)

fun blockBox(block: Block, index: Int, marginDp: Int, paragraphGap: Dp): BlockBox {
    val margin = marginDp.dp
    return when (block.type) {
        BlockType.Quote -> BlockBox(margin + (8 * (block.level - 1)).dp + 2.dp + 14.dp, margin, 0.dp, paragraphGap)
        BlockType.ListItem -> BlockBox(margin + (12 * (block.level - 1)).dp + 18.dp, margin, 0.dp, paragraphGap)
        BlockType.Verse -> BlockBox(margin + 18.dp, margin, 0.dp, paragraphGap.coerceAtLeast(10.dp))
        BlockType.Heading -> BlockBox(margin, margin, if (index == 0) 8.dp else 20.dp, 18.dp)
        else -> BlockBox(margin, margin, 0.dp, paragraphGap)
    }
}

/** Altura reservada de uma imagem no modo Página (cada imagem ocupa um espaço fixo, sem depender do arquivo). */
val PageImageMax = 420.dp
val ImagePadding = 12.dp
val SeparatorPadding = 18.dp

@Composable
private fun BlockView(
    block: Block,
    index: Int,
    base: TextStyle,
    prefs: ReadingPreferences,
    selection: TextSelection?,
    gestures: TextGestures,
    imagePath: (String) -> String,
    paragraphGap: Dp,
    marked: MarkedWords?,
    note: WordNote?,
    passages: List<Passage>,
) {
    when (block.type) {
        BlockType.Image -> BookImage(block, imagePath, prefs.horizontalMarginDp, gestures.onImage, Modifier.heightIn(max = PageImageMax))
        BlockType.Separator -> BookSeparator(base, prefs)
        else -> TextBlock(
            block, index, 0, block.text.length, base, prefs, selection, gestures, paragraphGap, marked, note,
            lastOfBlock = true, bottomGap = true, passages = passages,
        )
    }
}

@Composable
internal fun BookImage(block: Block, imagePath: (String) -> String, marginDp: Int, onImage: (String, String?) -> Unit, modifier: Modifier) {
    val path = block.image?.let(imagePath)
    val size = remember(path) { path?.let(LocalImages::size) }
    // O espaço da imagem é reservado antes de ela carregar (o texto abaixo não pula), e uma vinheta pequena não é esticada até a largura da página.
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = marginDp.dp, vertical = ImagePadding), contentAlignment = Alignment.Center) {
        if (path == null || size == null) {
            Text(
                "Imagem indisponível" + (block.alt?.let { ": $it" } ?: ""), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
        } else {
            val ratio = size.second.toFloat() / size.first
            val w = minOf(maxWidth, size.first.dp, maxHeight / ratio)
            FileImage(
                path = path, contentDescription = block.alt ?: "Imagem", contentScale = ContentScale.Fit, targetWidthPx = 1080,
                placeholder = { Box(Modifier.size(w, w * ratio)) },
                modifier = Modifier.size(w, w * ratio).clickable(onClickLabel = "Ampliar imagem") { onImage(block.image!!, block.alt) },
            )
        }
    }
}

@Composable
internal fun BookSeparator(base: TextStyle, prefs: ReadingPreferences) {
    Text(
        "⁂", textAlign = TextAlign.Center, color = Virgil.colors.secondary,
        style = base.copy(fontSize = (prefs.fontSizeSp * 0.9f).sp, textIndent = TextIndent.None),
        modifier = Modifier.fillMaxWidth().padding(vertical = SeparatorPadding),
    )
}

/**
 * Trecho [from, to) de um bloco de texto. Na rolagem é o bloco inteiro; no modo Página, um fragmento dele.
 * O texto é anotado inteiro (marcas, seleção, nota) e só depois recortado, para as palavras partidas entre páginas
 * continuarem sendo uma palavra só. Os toques voltam ao offset do bloco inteiro.
 */
@Composable
internal fun TextBlock(
    block: Block,
    index: Int,
    from: Int,
    to: Int,
    base: TextStyle,
    prefs: ReadingPreferences,
    selection: TextSelection?,
    gestures: TextGestures,
    paragraphGap: Dp,
    marked: MarkedWords?,
    note: WordNote?,
    /** O espaço depois do bloco só vale quando o fragmento é o fim do bloco e não o fim da página. */
    lastOfBlock: Boolean,
    bottomGap: Boolean,
    modifier: Modifier = Modifier,
    /** Avisa a posição vertical (na tela) do fim da palavra selecionada, para o cartão de consulta não a cobrir. */
    onSelectionBottom: ((Float) -> Unit)? = null,
    passages: List<Passage> = emptyList(),
) {
    val colors = Virgil.colors
    val first = from == 0
    val box = blockBox(block, index, prefs.horizontalMarginDp, paragraphGap)
    val style = styleFor(block, base).let { if (first) it else it.copy(textIndent = TextIndent.None) }
    val tint = translationWordTint()
    val sel = selection?.takeIf { it.blockIndex == index }
    val plain = remember(block, sel, colors, marked, note, passages) {
        annotate(block, sel, if (note != null) Color.Transparent else colors.selection, colors.secondaryInk, marked, passages) { c -> if (c == null) colors.accent.copy(alpha = 0.38f) else colors.highlight(c) }
    }
    // Substituir troca a palavra pela tradução (com mapa de offsets); os outros estilos só colorem a palavra.
    val replaced = remember(plain, note, colors) {
        if (note?.style == TranslationStyle.Replace) plain.replacingWord(note, colors.primary, tint) else null
    }
    val full = replaced?.first ?: remember(plain, note, colors) { note?.let { plain.withWordStyle(it, colors.primary, tint) } ?: plain }
    val map = replaced?.second
    val dFrom = map?.toDisplay(from) ?: from
    val dTo = if (to >= block.text.length) full.length else (map?.toDisplay(to) ?: to)
    val shown = remember(full, dFrom, dTo) { if (dFrom == 0 && dTo == full.length) full else full.subSequence(dFrom.coerceIn(0, full.length), dTo.coerceIn(dFrom.coerceIn(0, full.length), full.length)) }
    // A nota (balão/etiqueta) só aparece sobre o fragmento que contém a palavra inteira.
    val overlay = note?.takeIf { it.style != TranslationStyle.Replace && it.start >= from && it.end <= to }
        ?.let { it.copy(start = it.start - from, end = it.end - from) }
    val toSource: (Int) -> Int = { d -> map?.toSource(d + dFrom) ?: (d + dFrom) }
    val topGap = if (first) box.top else 0.dp
    val bottom = if (lastOfBlock && bottomGap) box.bottom else 0.dp

    val content: @Composable (Modifier) -> Unit = { m -> SelectableText(shown, style, index, gestures, toSource, overlay, sel, from, onSelectionBottom, m) }
    when (block.type) {
        BlockType.Quote -> Row(modifier.padding(start = prefs.horizontalMarginDp.dp + (8 * (block.level - 1)).dp, end = box.endInset, top = topGap, bottom = bottom).height(IntrinsicSize.Min)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(colors.divider))
            Spacer(Modifier.width(14.dp))
            content(Modifier.weight(1f))
        }
        BlockType.ListItem -> Row(modifier.padding(start = prefs.horizontalMarginDp.dp + (12 * (block.level - 1)).dp, end = box.endInset, top = topGap, bottom = bottom)) {
            if (first) Text("•", style = style.copy(color = colors.secondary, textIndent = TextIndent.None), modifier = Modifier.width(18.dp)) else Spacer(Modifier.width(18.dp))
            content(Modifier.weight(1f))
        }
        else -> content(modifier.padding(start = box.startInset, end = box.endInset, top = topGap, bottom = bottom))
    }
}

private class LayoutHolder {
    var layout: TextLayoutResult? = null
    var rootY: Float = 0f
}

/**
 * Texto do livro com gestos de seleção:
 *  - toque: palavra (fora de uma palavra, o toque equivale a tocar no fundo: alterna os controles);
 *  - pressão longa + arraste: expressão (várias palavras no mesmo parágrafo).
 * [toSource] leva um offset do texto mostrado ao offset do bloco inteiro.
 */
@Composable
private fun SelectableText(
    text: AnnotatedString,
    style: TextStyle,
    index: Int,
    gestures: TextGestures,
    toSource: (Int) -> Int,
    note: WordNote?,
    selection: TextSelection?,
    from: Int,
    onSelectionBottom: ((Float) -> Unit)?,
    modifier: Modifier,
) {
    val holder = remember { LayoutHolder() }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val toSourceNow by rememberUpdatedState(toSource)
    Box(modifier.fillMaxWidth()) {
        Text(
            text,
            style = style,
            onTextLayout = { holder.layout = it; layoutResult = it },
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { holder.rootY = it.positionInRoot().y }
                .pointerInput(index, gestures) {
                    detectTapGestures(onTap = { pos ->
                        val offset = holder.layout?.let { offsetAt(it, pos) }?.let { toSourceNow(it) }
                        if (offset == null || !gestures.onTap(index, offset)) gestures.onBackground()
                    })
                }
                .pointerInput(index, gestures) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { pos -> holder.layout?.let { l -> offsetAt(l, pos)?.let { gestures.onLongPress(index, toSourceNow(it)) } } },
                        onDrag = { change, _ ->
                            holder.layout?.let { l -> gestures.onDrag(index, toSourceNow(l.getOffsetForPosition(change.position))) }
                            change.consume()
                        },
                        onDragEnd = { gestures.onDragEnd() },
                        onDragCancel = { gestures.onDragEnd() },
                    )
                },
        )
        val l = layoutResult
        if (note != null && l != null) WordNoteOverlay(l, note, style.fontSize)
        // posição do fim da palavra selecionada (se estiver neste fragmento) para quem precisa evitar o cartão
        if (onSelectionBottom != null && l != null && selection != null) {
            val s = (selection.start - from).coerceAtLeast(0)
            val len = l.layoutInput.text.length
            androidx.compose.runtime.LaunchedEffect(l, selection) {
                if (selection.start >= from && s < len) onSelectionBottom(holder.rootY + l.getLineBottom(l.getLineForOffset(s)))
            }
        }
    }
}

/**
 * Balão (acima) ou etiqueta (abaixo) da tradução, desenhados a partir da caixa da palavra no layout:
 * não ocupam espaço, então o texto não muda de lugar quando a nota aparece.
 */
@Composable
private fun WordNoteOverlay(layout: TextLayoutResult, note: WordNote, fontSize: androidx.compose.ui.unit.TextUnit) {
    val len = layout.layoutInput.text.length
    if (len == 0 || note.start >= len) return
    val first = note.start.coerceIn(0, len - 1)
    val last = (note.end - 1).coerceIn(first, len - 1)
    val line = layout.getLineForOffset(first)
    val a = layout.getBoundingBox(first)
    val right = if (layout.getLineForOffset(last) == line) layout.getBoundingBox(last).right else layout.getLineRight(line)
    val center = (a.left + right) / 2f
    val width = layout.size.width
    val tag = (fontSize.value * 0.62f).coerceAtLeast(10f).sp
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 3.dp.roundToPx() }
    val above = note.style == TranslationStyle.Popover
    val place = Modifier.layout { measurable, constraints ->
        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = (width * 0.9f).toInt().coerceAtLeast(1)))
        layout(0, 0) {
            val x = (center - p.width / 2f).toInt().coerceIn(0, (width - p.width).coerceAtLeast(0))
            val y = if (above) (a.top - p.height - gap).toInt() else (layout.getLineBottom(line) - p.height * 0.12f).toInt()
            p.place(x, y)
        }
    }
    if (above) TranslationBubble(note.text, (fontSize.value * 0.7f).coerceAtLeast(12f).sp, place)
    else TranslationTag(note.text, tag, place)
}

/** Offset do caractere sob o ponto, ou null se o ponto estiver fora da área ocupada pelo texto da linha. */
internal fun offsetAt(layout: TextLayoutResult, pos: Offset): Int? {
    if (pos.y < 0 || pos.y > layout.size.height) return null
    val line = layout.getLineForVerticalPosition(pos.y)
    val left = layout.getLineLeft(line)
    val right = layout.getLineRight(line)
    if (pos.x < left - 4f || pos.x > right + 4f) return null
    return layout.getOffsetForPosition(pos).coerceIn(0, (layout.layoutInput.text.length - 1).coerceAtLeast(0))
}

fun styleFor(block: Block, base: TextStyle): TextStyle = when (block.type) {
    BlockType.Heading -> base.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = base.fontSize * (if (block.level <= 1) 1.3f else if (block.level == 2) 1.18f else 1.06f),
        lineHeight = base.fontSize * 1.6f,
        textAlign = if (block.level <= 2) TextAlign.Center else TextAlign.Start,
        hyphens = Hyphens.None,
        textIndent = TextIndent.None,
    )
    BlockType.Quote -> base.copy(fontSize = base.fontSize * 0.95f, textIndent = TextIndent.None)
    BlockType.Verse, BlockType.Preformatted -> base.copy(textAlign = TextAlign.Start, hyphens = Hyphens.None, textIndent = TextIndent.None)
    BlockType.ListItem -> base.copy(textIndent = TextIndent.None)
    else -> base
}

fun annotate(
    block: Block,
    selection: TextSelection?,
    selectionColor: androidx.compose.ui.graphics.Color,
    noteColor: androidx.compose.ui.graphics.Color,
    marked: MarkedWords? = null,
    passages: List<Passage> = emptyList(),
    passageColor: (app.virgil.core.model.HighlightColor?) -> Color = { Color.Transparent },
): AnnotatedString =
    buildAnnotatedString {
        append(block.text)
        val len = block.text.length
        // o destaque é o fundo da passagem; a palavra marcada e a seleção ficam por cima dele
        passages.forEach { p ->
            val s = p.start.coerceIn(0, len)
            val e = p.end.coerceIn(s, len)
            if (e > s) addStyle(SpanStyle(background = passageColor(p.color)), s, e)
        }
        applyMarks(block.readable, marked)
        block.spans.forEach { sp ->
            val s = sp.start.coerceIn(0, len)
            val e = sp.end.coerceIn(s, len)
            if (e <= s) return@forEach
            val style = when (sp.style) {
                DocSpan.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                DocSpan.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                DocSpan.Superscript -> SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.7.em)
                DocSpan.Subscript -> SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = 0.7.em)
                DocSpan.SmallCaps -> SpanStyle(fontFeatureSettings = "smcp, c2sc")
                DocSpan.Link -> SpanStyle(color = noteColor)
            }
            addStyle(style, s, e)
        }
        if (selection != null) {
            val s = selection.start.coerceIn(0, len)
            val e = selection.end.coerceIn(s, len)
            if (e > s) addStyle(SpanStyle(background = selectionColor), s, e)
        }
    }

@Composable
private fun ChapterFooter(nextTitle: String?, isLast: Boolean, onNext: () -> Unit, margin: Int) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = margin.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("⁂", color = Virgil.colors.secondary, style = MaterialTheme.typography.titleLarge)
        if (isLast) {
            Text("Fim do livro", style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textSecondary)
        } else if (nextTitle != null) {
            TextButton(onClick = onNext) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PRÓXIMO CAPÍTULO", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.secondaryInk)
                    Text(nextTitle, style = MaterialTheme.typography.titleMedium.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.primary, textAlign = TextAlign.Center)
                }
            }
        }
        Spacer(Modifier.height(120.dp))
    }
}
