package app.virgil.feature.reader

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.power.PauseReason
import kotlinx.coroutines.launch

/** O sistema pediu para reduzir animações (escala de duração zero): a barra não pulsa. */
@Composable
internal fun reducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** "12 de 40 parágrafos traduzidos" — a mesma frase serve à tela e ao leitor de tela. */
internal fun ChapterCoverage?.summary(): String =
    if (this == null || blocks.isEmpty()) "Nada traduzido neste capítulo ainda"
    else "$doneBlocks de ${blocks.size} parágrafos traduzidos"

/** Parágrafo da cobertura que contém [docBlock], ou o mais próximo antes dele (imagens e separadores não entram na cobertura). */
internal fun ChapterCoverage.blockAtOrBefore(docBlock: Int): Int? =
    blocks.lastOrNull { it.blockIndex <= docBlock }?.blockIndex ?: blocks.firstOrNull()?.blockIndex

/**
 * Barra segmentada do capítulo: um trecho por parágrafo, com largura proporcional ao tamanho do texto.
 * Traduzido = escuro; pendente = claro; em andamento = intermediário (pulsa de leve, salvo "reduzir animações");
 * posição de leitura = traço vertical mais alto. O estado não depende só da cor: tom, altura do traço e o texto de acessibilidade.
 * A área de toque tem 48 dp de altura; a barra desenhada tem 6 dp.
 */
@Composable
internal fun TranslationBar(
    coverage: ChapterCoverage?,
    job: PretranslationState?,
    readingBlock: Int,
    onSegment: (Int) -> Unit,
    modifier: Modifier = Modifier,
    selectedBlock: Int? = null,
    onStep: ((Int) -> Unit)? = null,
    openLabel: String = "Abrir a tradução do capítulo",
) {
    val blocks = coverage?.blocks.orEmpty()
    val total = blocks.sumOf { it.weight }.coerceAtLeast(1)
    val running = job?.takeIf { it.running }?.currentDocBlock ?: -1
    val still = reducedMotion()
    val pulse = if (still || running < 0) 0.5f else {
        val t = rememberInfiniteTransition(label = "tradução em andamento")
        t.animateFloat(0.3f, 0.7f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulso").value
    }
    val ink = Virgil.colors.textPrimary
    val accent = Virgil.colors.primary
    val summary = coverage.summary()
    val steps = if (onStep == null) emptyList() else listOf(
        CustomAccessibilityAction("Parágrafo anterior") { onStep(-1); true },
        CustomAccessibilityAction("Próximo parágrafo") { onStep(1); true },
    )
    Box(
        modifier.fillMaxWidth().height(48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = summary + (selectedBlock?.let { b -> blocks.firstOrNull { it.blockIndex == b }?.let { ", trecho selecionado: ${stateWord(it)}" } } ?: "")
                role = Role.Button
                onClick(openLabel) { onSegment(selectedBlock ?: readingBlock); true }
                customActions = steps
            }
            .pointerInput(blocks) {
                detectTapGestures { p ->
                    if (blocks.isEmpty()) return@detectTapGestures
                    val at = (p.x / size.width * total).toInt()
                    var acc = 0
                    val hit = blocks.firstOrNull { acc += it.weight; at < acc } ?: blocks.last()
                    onSegment(hit.blockIndex)
                }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val barH = 6.dp.toPx(); val top = (size.height - barH) / 2
            val w = size.width
            // trilho: onde ainda não há nada para mostrar, um traço claro de ponta a ponta
            drawRect(ink.copy(alpha = 0.10f), Offset(0f, top), Size(w, barH))
            var acc = 0
            val gap = if (blocks.size * 3.dp.toPx() < w) 1.dp.toPx() else 0f
            blocks.forEach { b ->
                val x0 = acc.toFloat() / total * w; acc += b.weight; val x1 = acc.toFloat() / total * w
                val color: Color = when {
                    b.blockIndex == running -> ink.copy(alpha = pulse)
                    b.complete -> ink.copy(alpha = 0.78f)
                    b.started -> ink.copy(alpha = 0.38f)
                    else -> ink.copy(alpha = 0.10f)
                }
                drawRect(color, Offset(x0, top), Size((x1 - x0 - gap).coerceAtLeast(1f), barH))
                if (b.blockIndex == selectedBlock) drawRect(accent, Offset(x0, top + barH + 2.dp.toPx()), Size((x1 - x0 - gap).coerceAtLeast(2.dp.toPx()), 2.dp.toPx()))
            }
            // posição de leitura: traço vertical mais alto que a barra
            val here = blocks.indexOfLast { it.blockIndex <= readingBlock }.coerceAtLeast(0)
            if (blocks.isNotEmpty()) {
                val before = blocks.take(here).sumOf { it.weight }
                val x = (before + blocks[here].weight / 2f) / total * w
                drawRect(accent, Offset(x - 1.dp.toPx(), top - 5.dp.toPx()), Size(2.dp.toPx(), barH + 10.dp.toPx()))
            }
        }
    }
}

private fun stateWord(b: BlockCoverage) = when {
    b.complete -> "traduzido"
    b.started -> "parcialmente traduzido, ${b.done} de ${b.total} itens"
    else -> "ainda não traduzido"
}

/** Legenda curta da barra: nada depende só da cor. */
@Composable
private fun BarLegend() {
    val ink = Virgil.colors.textPrimary
    val accent = Virgil.colors.primary
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun item(alpha: Float, label: String) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(width = 14.dp, height = 6.dp)) { drawRect(ink.copy(alpha = alpha)) }
                Text(label, style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
            }
        }
        item(0.78f, "traduzido"); item(0.38f, "em parte"); item(0.10f, "pendente")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(width = 2.dp, height = 12.dp)) { drawRect(accent) }
            Text("aqui", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
        }
    }
}

/** Folha "Traduzir": estado do capítulo, tradução de um trecho ou do capítulo, pausa e apagar. */
@Composable
internal fun TranslateSheet(
    p: ChapterPretranslator,
    bookId: Long,
    state: ReaderUiState,
    vm: ReaderViewModel,
    readingBlock: Int,
    initialBlock: Int?,
    onlyCharging: Boolean,
    ahead: Boolean,
) {
    val st by p.state.collectAsStateWithLifecycle()
    val coverage by p.coverage.collectAsStateWithLifecycle()
    val doc = state.doc
    val language = state.language
    val scope = rememberCoroutineScope()
    LaunchedEffect(bookId, state.chapterIndex, doc, language) { if (doc != null && language != null) p.inspect(bookId, state.chapterIndex, language, doc) }
    val mine = st.bookId == bookId && st.chapterIndex == state.chapterIndex
    val cov = coverage?.takeIf { it.bookId == bookId && it.chapterIndex == state.chapterIndex }
    var selected by remember { mutableStateOf<Int?>(null) }
    val current = selected ?: initialBlock ?: cov?.blockAtOrBefore(readingBlock)
    val selectedCov = cov?.blocks?.firstOrNull { it.blockIndex == current }
    var confirm by remember { mutableStateOf<String?>(null) }   // "capitulo" | "livro"
    val otherRunning = st.running && !mine
    val busyHere = st.running && mine
    val canStart = doc != null && language != null && !st.running

    fun step(delta: Int) {
        val list = cov?.blocks ?: return
        val i = list.indexOfFirst { it.blockIndex == current }.coerceAtLeast(0)
        selected = list[(i + delta).coerceIn(0, list.lastIndex)].blockIndex
    }

    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
        Text("Tradução do capítulo", style = MaterialTheme.typography.titleLarge, color = Virgil.colors.textPrimary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm))
        Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(cov.summary(), style = MaterialTheme.typography.bodyLarge, color = Virgil.colors.textPrimary)
            Text(
                "Cada traço é um parágrafo. A tradução fica guardada no aparelho e funciona sem internet.",
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
        }
        TranslationBar(cov, st.takeIf { mine }, readingBlock, onSegment = { selected = it }, selectedBlock = current, onStep = ::step, openLabel = "Selecionar o trecho", modifier = Modifier.padding(horizontal = Spacing.screen))
        Box(Modifier.padding(horizontal = Spacing.screen)) { BarLegend() }

        // ---------------------------------------------------------------- capítulo
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (mine) {
                st.message()?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = if (st.phase == JobPhase.Paused) Virgil.colors.primary else Virgil.colors.textSecondary) }
                if (st.total > 0 && st.running) Text("${st.done} de ${st.total} itens (frases e palavras) neste pedido", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                if (st.skippedKnown > 0 && st.running) Text("${st.skippedKnown} palavras que você já conhece ficaram de fora.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                st.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
                if (st.phase == JobPhase.Finished) st.stats?.takeIf { it.inferredItems > 0 }?.let { m ->
                    Text(
                        buildString {
                            append("${m.inferredItems} itens traduzidos pelo modelo, ${m.avgItemMs} ms cada em média.")
                            val pauses = m.thermalPauses + m.batteryPauses
                            if (pauses > 0) append(" Pausou $pauses ${if (pauses == 1) "vez" else "vezes"} por bateria ou aparelho quente demais.")
                        },
                        style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                    )
                }
            } else st.error?.takeIf { st.bookId == bookId }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
            if (otherRunning) {
                val where = if (st.bookId == bookId) "o capítulo ${st.chapterIndex + 1}" else "outro livro"
                Text("A tradução de $where está em andamento. Pause ou cancele para traduzir este capítulo.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.primary)
            }
            if (st.running) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    val manuallyPaused = st.phase == JobPhase.Paused && (st.pause == PauseReason.Manual || st.pause == PauseReason.ModelUnavailable)
                    if (manuallyPaused) TonalButton("Retomar", onClick = p::resume, compact = true) else TonalButton("Pausar", onClick = p::pause, compact = true)
                    TonalButton("Cancelar", onClick = p::cancel, compact = true)
                }
            } else if (cov?.complete == true) {
                Text("O capítulo inteiro está traduzido.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    TonalButton(
                        if (mine && st.phase == JobPhase.Interrupted) "Continuar a traduzir" else if (cov?.anyDone == true) "Traduzir o que falta" else "Traduzir capítulo",
                        onClick = {
                            if (doc != null && language != null) {
                                if (mine && st.phase == JobPhase.Interrupted) p.start(bookId, state.chapterIndex, language, doc, st.fromBlock, st.toBlock)
                                else p.start(bookId, state.chapterIndex, language, doc, 0)
                            }
                        },
                        compact = true, enabled = canStart,
                    )
                    TextButton(enabled = canStart, onClick = {
                        if (doc != null && language != null) p.start(bookId, state.chapterIndex, language, doc, doc.blocks.indexOfLast { it.start <= (vm.currentPosition()?.second ?: 0) }.coerceAtLeast(0))
                    }) { Text("A partir daqui") }
                }
                Text(
                    "Traduz frases e palavras parágrafo por parágrafo e guarda o resultado no aparelho. Roda com o app aberto e pausa sozinha se a bateria ficar baixa.",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                )
            }
        }

        VirgilDivider(Modifier.padding(horizontal = Spacing.screen))

        // ---------------------------------------------------------------- trecho escolhido
        if (doc != null && current != null) {
            Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    "“" + doc.blocks.getOrNull(current)?.text.orEmpty().trim().let { if (it.length > 140) it.take(140).trimEnd() + "…" else it } + "”",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textPrimary,
                )
                Text(
                    "Parágrafo ${(cov?.blocks?.indexOfFirst { it.blockIndex == current } ?: 0) + 1}" + (selectedCov?.let { " · " + stateWord(it) } ?: ""),
                    style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    if (selectedCov?.complete != true) TonalButton("Traduzir este trecho", onClick = {
                        if (doc != null && language != null) p.start(bookId, state.chapterIndex, language, doc, fromBlock = current, toBlock = current)
                    }, compact = true, enabled = canStart)
                    if (selectedCov?.started == true) TextButton(onClick = {
                        if (doc != null && language != null) scope.launch { p.forget(bookId, state.chapterIndex, language, doc, current, current) }
                    }) { Text("Apagar a tradução do trecho", color = Virgil.colors.error) }
                }
                if (busyHere) Text("Há uma tradução em andamento. Pause ou cancele para traduzir outro trecho.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
            }
        }
        VirgilDivider(Modifier.padding(horizontal = Spacing.screen))

        // ---------------------------------------------------------------- opções
        SectionLabel("Opções")
        SwitchRow("Traduzir à frente enquanto leio", "Mantém traduzidos o parágrafo atual e os 3 seguintes; espera enquanto o cartão de uma palavra está aberto e pausa se a bateria ficar baixa", ahead) { vm.setTranslateAhead(it) }
        SwitchRow("Traduzir o capítulo só com o carregador", "A tradução em lote fica aguardando enquanto o aparelho não estiver carregando", onlyCharging) { vm.setBatchOnlyWhileCharging(it) }

        // ---------------------------------------------------------------- apagar
        SectionLabel("Apagar traduções", Modifier.padding(top = Spacing.md))
        Text(
            "Só as traduções guardadas são apagadas. O livro, o ponto onde você parou, marcadores, notas e o vocabulário continuam como estão. Você pode traduzir de novo quando quiser. As traduções são guardadas por texto: uma frase igual em outro livro também sai e será traduzida de novo quando aparecer.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Row(Modifier.padding(horizontal = Spacing.xs)) {
            TextButton(enabled = cov?.anyDone == true || st.running, onClick = { confirm = "capitulo" }) { Text("Apagar deste capítulo", color = Virgil.colors.error) }
            TextButton(onClick = { confirm = "livro" }) { Text("Apagar do livro todo", color = Virgil.colors.error) }
        }
    }

    confirm?.let { which ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (which == "capitulo") "Apagar a tradução deste capítulo?" else "Apagar a tradução do livro todo?") },
            text = {
                Text(
                    (if (which == "capitulo") "As traduções deste capítulo saem do aparelho e a tradução em andamento é interrompida. " else "As traduções de todos os capítulos deste livro saem do aparelho e a tradução em andamento é interrompida. ") +
                        "O livro, o progresso, os marcadores, as notas e o vocabulário não são afetados.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        if (which == "capitulo") { if (doc != null && language != null) p.forget(bookId, state.chapterIndex, language, doc) }
                        else { p.forgetBook(bookId); if (doc != null && language != null) p.refreshCoverage(bookId, state.chapterIndex, language, doc) }
                    }
                }) { Text("Apagar", color = Virgil.colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
    }
}
