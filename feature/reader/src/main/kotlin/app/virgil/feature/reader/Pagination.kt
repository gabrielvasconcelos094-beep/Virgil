package app.virgil.feature.reader

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.virgil.core.model.ReadingPreferences
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Trecho [from, to) do texto de um bloco que cabe numa página. Um parágrafo longo vira vários fragmentos, um por página.
 * Imagens e separadores são fragmentos vazios (from = to = 0).
 */
class PageFragment(
    val blockIndex: Int,
    val from: Int,
    val to: Int,
    /** O fragmento termina o bloco (o espaço entre parágrafos só vale aqui). */
    val lastOfBlock: Boolean,
    /** Falso no último fragmento da página: o espaço depois dele ficaria em branco no pé da página. */
    val showBottomGap: Boolean,
)

/**
 * Altura reservada a uma imagem no modo Página: a que ela ocupa na largura do texto, sem passar de uma página, com o espaço acima e
 * abaixo. [size] é o tamanho do arquivo em pixels; sem ele (arquivo ilegível) reserva só o lugar do aviso.
 */
fun imageSlotPx(density: Density, heightPx: Int, widthPx: Int, marginDp: Int, size: Pair<Int, Int>?): Int {
    val pad = with(density) { ImagePadding.roundToPx() * 2 }
    val cap = min(with(density) { PageImageMax.roundToPx() }, max(heightPx - pad, 1))
    if (size == null) return min(cap, with(density) { 48.dp.roundToPx() }) + pad
    val w = min(widthPx - with(density) { marginDp.dp.roundToPx() * 2 }, with(density) { size.first.dp.roundToPx() })
    return min(cap, max(1, kotlin.math.ceil(w.toDouble() * size.second / size.first).toInt())) + pad
}

class Page(val fragments: List<PageFragment>, /** Offset, no capítulo, do primeiro caractere da página. */ val startOffset: Int)

class PageLayout(val pages: List<Page>) {
    /**
     * Índice da página que contém o offset do capítulo (a última cujo início não passa dele).
     * [slack] absorve o arredondamento de quem conta a posição em pixels (a rolagem): o topo da tela cai, no máximo,
     * alguns caracteres antes do início da página que se estava lendo.
     */
    fun pageContaining(offset: Int, slack: Int = 0): Int = pageAt(offset + slack)

    private fun pageAt(offset: Int): Int {
        if (pages.isEmpty()) return 0
        var lo = 0
        var hi = pages.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (pages[mid].startOffset <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }
}

/**
 * Divide um capítulo em páginas medindo o texto exatamente como a tela o desenha: mesmo estilo, mesma largura
 * (com os mesmos recuos de citação e lista), mesmo espaço entre parágrafos. O corte cai no fim de uma linha
 * medida; depois o trecho é medido de novo, já recortado, e volta uma linha se ainda passar da altura.
 * Uma palavra nunca é partida entre páginas.
 */
class Paginator(
    private val measurer: TextMeasurer,
    private val density: Density,
    private val base: TextStyle,
    private val prefs: ReadingPreferences,
    /** Tamanho em pixels de uma imagem do livro (caminho como está no bloco). */
    private val imageSize: (String) -> Pair<Int, Int>? = { null },
) {
    private val gap: Dp = with(density) { paragraphGapOf(prefs).toDp() }

    suspend fun paginate(doc: ChapterDoc, widthPx: Int, heightPx: Int): PageLayout {
        val blocks = doc.blocks
        val pages = ArrayList<Page>()
        val current = ArrayList<PageFragment>()
        var used = 0
        var bi = 0
        var from = 0

        fun startOf(f: PageFragment) = blocks[f.blockIndex].start + f.from
        fun flush() {
            if (current.isEmpty()) return
            val last = current.last()
            val fixed = if (last.showBottomGap) current.dropLast(1) + PageFragment(last.blockIndex, last.from, last.to, last.lastOfBlock, false) else current.toList()
            pages += Page(fixed, startOf(fixed.first()))
            current.clear()
            used = 0
        }
        /** Um título não fica sozinho no pé da página: vai para a seguinte com o texto. */
        fun releaseOrphanHeading() {
            if (current.size < 2) return
            val last = current.last()
            if (last.lastOfBlock && blocks[last.blockIndex].type == BlockType.Heading) {
                current.removeAt(current.lastIndex)
                bi = last.blockIndex
                from = 0
            }
        }

        while (bi < blocks.size) {
            currentCoroutineContext().ensureActive()
            val block = blocks[bi]
            when (block.type) {
                BlockType.Image -> {
                    val h = imageSlotPx(density, heightPx, widthPx, prefs.horizontalMarginDp, block.image?.let(imageSize))
                    if (used + h > heightPx && current.isNotEmpty()) { flush(); continue }
                    current += PageFragment(bi, 0, 0, true, true); used += h; bi++
                }
                BlockType.Separator -> {
                    val h = separatorHeight(widthPx)
                    if (used + h > heightPx && current.isNotEmpty()) { flush(); continue }
                    current += PageFragment(bi, 0, 0, true, true); used += h; bi++
                }
                else -> {
                    val box = blockBox(block, bi, prefs.horizontalMarginDp, gap)
                    val top = if (from == 0) with(density) { box.top.roundToPx() } else 0
                    val bottom = with(density) { box.bottom.roundToPx() }
                    val textWidth = textWidthPx(block, box, widthPx)
                    val text = annotated(bi, block)
                    val style = styleFor(block, base)
                    val fit = fit(block.text, text, style, from, heightPx - used - top, textWidth, forced = current.isEmpty())
                    if (fit == null) {
                        releaseOrphanHeading()
                        flush(); continue
                    }
                    val last = fit.cut >= block.text.length
                    current += PageFragment(bi, from, fit.cut, last, true)
                    used += top + fit.height + if (last) bottom else 0
                    if (last) { bi++; from = 0 } else { from = fit.cut; flush() }
                }
            }
        }
        flush()
        if (pages.isEmpty()) pages += Page(emptyList(), 0)
        return PageLayout(pages)
    }

    private val cache = HashMap<Int, AnnotatedString>()
    private fun annotated(index: Int, block: Block): AnnotatedString = cache.getOrPut(index) {
        annotate(block, null, androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.Transparent, null)
    }

    /**
     * Largura do texto como a tela a dá: cada recuo arredondado em pixels separadamente (a soma de dois dps
     * arredondados pode diferir da soma arredondada), menos 1 px de folga. Mais estreito nunca gera menos linhas
     * do que o desenho real, então a medida é sempre a favor da página.
     */
    private fun textWidthPx(block: Block, box: BlockBox, widthPx: Int): Int {
        val margin = prefs.horizontalMarginDp
        val start = with(density) {
            when (block.type) {
                BlockType.Quote -> (margin + 8 * (block.level - 1)).dp.roundToPx() + 2.dp.roundToPx() + 14.dp.roundToPx()
                BlockType.ListItem -> (margin + 12 * (block.level - 1)).dp.roundToPx() + 18.dp.roundToPx()
                else -> box.startInset.roundToPx()
            }
        }
        val end = with(density) { box.endInset.roundToPx() }
        return max(widthPx - start - end - 1, 1)
    }

    private fun separatorHeight(widthPx: Int): Int {
        val style = base.copy(fontSize = base.fontSize * 0.9f, textIndent = TextIndent.None)
        val pad = with(density) { SeparatorPadding.roundToPx() * 2 }
        return measure(AnnotatedString("⁂"), style, widthPx).size.height + pad
    }

    private fun measure(text: AnnotatedString, style: TextStyle, widthPx: Int): TextLayoutResult =
        measurer.measure(text = text, style = style, constraints = Constraints(maxWidth = widthPx), skipCache = true)

    private class Fit(val cut: Int, val height: Int)

    /**
     * Quanto do texto, a partir de [from], cabe em [avail] pixels. Devolve null se nem uma linha cabe (a menos que
     * [forced]: página vazia, então ao menos uma linha entra para a paginação sempre avançar).
     */
    private fun fit(source: String, text: AnnotatedString, style0: TextStyle, from: Int, avail: Int, width: Int, forced: Boolean): Fit? {
        val len = source.length
        val style = if (from == 0) style0 else style0.copy(textIndent = TextIndent.None)
        var windowEnd = min(len, from + Window)
        var layout: TextLayoutResult
        while (true) {
            layout = measure(text.subSequence(from, windowEnd), style, width)
            if (windowEnd == len) break
            // a janela já tem linhas completas além do que cabe: não precisa de mais texto
            if (layout.lineCount > 1 && bottomOf(layout, layout.lineCount - 2) > avail) break
            windowEnd = min(len, windowEnd + (windowEnd - from))
        }
        if (windowEnd == len && layout.size.height <= avail) return Fit(len, layout.size.height)

        val complete = if (windowEnd < len) layout.lineCount - 1 else layout.lineCount
        var lines = 0
        while (lines < complete && bottomOf(layout, lines) <= avail) lines++
        if (lines == 0) {
            if (!forced) return null
            lines = 1
        }
        var cut = from + layout.getLineEnd(lines - 1)
        while (true) {
            cut = snapToWord(source, from, cut)
            if (cut >= len) {
                val whole = measure(text.subSequence(from, len), style, width)
                if (whole.size.height <= avail || whole.lineCount <= 1) return Fit(len, whole.size.height)
                cut = from + whole.getLineEnd(whole.lineCount - 2)
                continue
            }
            val slice = measure(text.subSequence(from, cut), style, width)
            if (slice.size.height <= avail) return Fit(cut, slice.size.height)
            if (slice.lineCount <= 1) return if (forced) Fit(cut, slice.size.height) else null
            cut = from + slice.getLineEnd(slice.lineCount - 2)
        }
    }

    private fun bottomOf(layout: TextLayoutResult, line: Int): Int = ceil(layout.getLineBottom(line)).toInt()

    /** Se o corte cai no meio de uma palavra (hifenização), recua até o começo dela, desde que fique texto antes. */
    private fun snapToWord(source: String, from: Int, cut: Int): Int {
        if (cut <= from || cut >= source.length) return cut
        if (!source[cut - 1].isLetterOrDigit() || !source[cut].isLetterOrDigit()) return cut
        var start = cut
        while (start > from && source[start - 1].isLetterOrDigit()) start--
        return if (start > from) start else cut
    }

    private companion object {
        /** Caracteres medidos de cada vez: uma página tem poucas centenas, então medir o capítulo inteiro seria desperdício. */
        const val Window = 6000
    }
}
