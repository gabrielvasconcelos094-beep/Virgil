package app.virgil.feature.review

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.virgil.core.data.ReviewItem
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.ReviewRepository
import app.virgil.core.data.ReviewSnapshot
import app.virgil.core.data.TermFinder
import app.virgil.core.designsystem.component.ChipRow
import app.virgil.core.designsystem.component.ListenButton
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.model.Pronouncer
import app.virgil.core.model.ReviewMode
import app.virgil.core.designsystem.component.EmptyState
import app.virgil.core.designsystem.component.ScreenHeader
import app.virgil.core.designsystem.component.ThinProgress
import app.virgil.core.designsystem.theme.ForeignTermStyle
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.engine.srs.Rating
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ReviewUi {
    data object Idle : ReviewUi
    data class Session(
        val current: ReviewItem,
        val revealed: Boolean,
        val position: Int,
        val total: Int,
        val intervals: Map<Rating, String>,
        val shownAt: Long,
        /** Há uma resposta desta sessão para desfazer. */
        val canUndo: Boolean = false,
    ) : ReviewUi
    data class Finished(val reviewed: Int, val canUndo: Boolean = false) : ReviewUi
}

class ReviewViewModel(private val repo: ReviewRepository, private val clock: () -> Long = System::currentTimeMillis) : ViewModel() {
    private val _ui = MutableStateFlow<ReviewUi>(ReviewUi.Idle)
    val ui: StateFlow<ReviewUi> = _ui.asStateFlow()
    private val queue = ArrayDeque<ReviewItem>()
    private var total = 0
    private var done = 0

    /** Última resposta, com tudo o que é preciso para voltar atrás: a palavra como estava no banco e a fila da sessão. */
    private class Undo(val snapshot: ReviewSnapshot, val rated: Boolean, val item: ReviewItem, val queue: List<ReviewItem>, val total: Int, val done: Int)
    private var undo: Undo? = null
    /** Uma resposta por vez: dois toques rápidos não avaliam a mesma palavra duas vezes. */
    private var busy = false

    fun start() = viewModelScope.launch {
        queue.clear(); queue.addAll(repo.sessionQueue())
        total = queue.size; done = 0; undo = null
        next()
    }

    fun reveal() = _ui.update { (it as? ReviewUi.Session)?.copy(revealed = true) ?: it }

    fun rate(rating: Rating) {
        val s = _ui.value as? ReviewUi.Session ?: return
        answer(s, rated = true) {
            val again = repo.rate(s.current, rating, clock() - s.shownAt)
            // "Esqueci": a palavra volta algumas posições adiante na mesma sessão.
            if (again != null) { queue.add(minOf(3, queue.size), again); total++ }
        }
    }

    private fun answer(s: ReviewUi.Session, rated: Boolean, record: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val before = repo.snapshot(s.current.id)?.let { Undo(it, rated, s.current, queue.toList(), total, done) }
                record()
                undo = before
                done++
                next()
            } finally { busy = false }
        }
    }

    /** Volta à palavra da última resposta, com o agendamento e a situação que ela tinha. */
    fun undo() {
        val u = undo ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                repo.undo(u.snapshot, u.rated)
                undo = null
                queue.clear(); queue.addAll(u.queue); total = u.total; done = u.done
                _ui.value = ReviewUi.Session(u.item, true, done + 1, total, repo.preview(u.item), clock())
            } finally { busy = false }
        }
    }

    fun markKnown() {
        val s = _ui.value as? ReviewUi.Session ?: return
        answer(s, rated = false) { repo.markKnown(s.current.id) }
    }

    fun close() { queue.clear(); _ui.value = ReviewUi.Idle }

    private fun next() {
        val item = queue.removeFirstOrNull()
        _ui.value = if (item == null) {
            if (total == 0) ReviewUi.Idle else ReviewUi.Finished(done, canUndo = undo != null)
        } else ReviewUi.Session(item, false, done + 1, total, repo.preview(item), clock(), canUndo = undo != null)
    }
}

@Composable
fun ReviewRoute(repo: ReviewRepository, preferences: PreferencesRepository, pronouncer: Pronouncer? = null) {
    val vm: ReviewViewModel = viewModel(factory = viewModelFactory { initializer { ReviewViewModel(repo) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    val now = remember(ui) { System.currentTimeMillis() }
    val due by remember(repo, ui) { repo.dueCount(now) }.collectAsStateWithLifecycle(initialValue = 0)
    val today by remember(repo, ui) { repo.reviewsSince(ReviewRepository.startOfDay(now)) }.collectAsStateWithLifecycle(initialValue = 0)
    val untranslated by remember(repo) { repo.untranslated }.collectAsStateWithLifecycle(initialValue = 0)
    val prefs by preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val p = prefs ?: return
    ReviewScreen(
        ui, due, today, onStart = { vm.start() }, onReveal = vm::reveal, onRate = vm::rate, onKnown = vm::markKnown, onClose = { pronouncer?.stop(); vm.close() },
        mode = p.reviewMode, newPerDay = p.newWordsPerDay, pronouncer = pronouncer, onUndo = vm::undo, untranslated = untranslated,
        onMode = { m -> scope.launch { preferences.update { setReviewMode(m) } } },
        onNewPerDay = { n -> scope.launch { preferences.update { setNewWordsPerDay(n) } } },
    )
}

@Composable
fun ReviewScreen(
    ui: ReviewUi,
    due: Int,
    reviewedToday: Int,
    onStart: () -> Unit,
    onReveal: () -> Unit,
    onRate: (Rating) -> Unit,
    onKnown: () -> Unit,
    onClose: () -> Unit,
    mode: ReviewMode = ReviewMode.Word,
    newPerDay: Int = 15,
    pronouncer: Pronouncer? = null,
    onUndo: () -> Unit = {},
    onMode: (ReviewMode) -> Unit = {},
    onNewPerDay: (Int) -> Unit = {},
    untranslated: Int = 0,
) {
    when (ui) {
        ReviewUi.Idle -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            ScreenHeader(
                title = "Revisar",
                subtitle = when (due) { 0 -> "Nenhuma palavra para hoje"; 1 -> "1 palavra para revisar"; else -> "$due palavras para revisar" },
            )
            if (due > 0) {
                Column(Modifier.padding(horizontal = Spacing.screen)) {
                    Text(
                        "As palavras voltam no momento em que estão prestes a ser esquecidas, sempre com a frase do livro em que você as encontrou.",
                        style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary,
                    )
                    Spacer(Modifier.height(Spacing.xl))
                    Button(onClick = onStart, colors = ButtonDefaults.buttonColors(containerColor = Virgil.colors.primary, contentColor = Virgil.colors.onPrimary)) {
                        Text("Começar revisão")
                    }
                    if (reviewedToday > 0) {
                        Spacer(Modifier.height(Spacing.md))
                        Text("$reviewedToday revisões hoje", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                    }
                }
            } else {
                EmptyState(
                    icon = Icons.Outlined.Spa,
                    title = if (reviewedToday > 0) "Revisão em dia" else "Nada pendente",
                    message = if (reviewedToday > 0) "Você revisou $reviewedToday ${if (reviewedToday == 1) "palavra" else "palavras"} hoje. As próximas voltam quando for a hora."
                    else "As palavras que você consultar nos livros voltarão aqui em intervalos espaçados, sempre com a frase em que apareceram.",
                )
            }
            if (untranslated > 0) {
                Text(
                    if (untranslated == 1) "Uma palavra do seu vocabulário está sem tradução. Escreva a tradução na ficha dela, em Vocabulário, para ela entrar na revisão."
                    else "$untranslated palavras do seu vocabulário estão sem tradução. Escreva a tradução na ficha de cada uma, em Vocabulário, para elas entrarem na revisão.",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                    modifier = Modifier.padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.xl),
                )
            }
            Column(Modifier.padding(top = Spacing.xl, bottom = Spacing.xxl)) {
                SectionLabel("O que o cartão pergunta")
                ChipRow { ReviewMode.entries.forEach { m -> QuietChip(m.labelPt, m == mode) { onMode(m) } } }
                Text(mode.hintPt, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))
                SectionLabel("Palavras novas por dia", Modifier.padding(top = Spacing.lg))
                ChipRow { (NewPerDay + newPerDay).distinct().sorted().forEach { n -> QuietChip("$n", n == newPerDay) { onNewPerDay(n) } } }
            }
        }
        is ReviewUi.Finished -> Column(Modifier.fillMaxSize()) {
            ScreenHeader("Revisar")
            EmptyState(
                icon = Icons.Outlined.Spa, title = "Sessão concluída",
                message = "${ui.reviewed} ${if (ui.reviewed == 1) "revisão" else "revisões"}. Bom momento para voltar ao livro.",
                action = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        OutlinedButton(onClick = onClose) { Text("Fechar") }
                        if (ui.canUndo) TextButton(onClick = onUndo) { Text("Desfazer a última resposta") }
                    }
                },
            )
        }
        is ReviewUi.Session -> ReviewCard(ui, mode, pronouncer, onReveal, onRate, onKnown, onUndo, onClose)
    }
}

@Composable
private fun ReviewCard(
    s: ReviewUi.Session, mode: ReviewMode, pronouncer: Pronouncer?,
    onReveal: () -> Unit, onRate: (Rating) -> Unit, onKnown: () -> Unit, onUndo: () -> Unit, onClose: () -> Unit,
) {
    val item = s.current
    val gap = remember(item.id, mode) { if (mode == ReviewMode.Cloze) item.context?.let { TermFinder.find(it, item.term) } else null }
    val cloze = gap != null && !s.revealed      // sem a palavra na frase não há lacuna: o cartão pergunta a tradução
    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.screen)) {
        Row(Modifier.fillMaxWidth().padding(top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Text("${s.position} de ${s.total}", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textSecondary, modifier = Modifier.weight(1f))
            if (s.canUndo) IconButton(onClick = onUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Desfazer a última resposta") }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Encerrar revisão") }
        }
        ThinProgress((s.position - 1).toFloat() / s.total.coerceAtLeast(1))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = Spacing.xl), verticalArrangement = Arrangement.Center) {
            Text(item.language.displayNamePt, style = MaterialTheme.typography.labelSmall, color = Virgil.colors.secondaryInk)
            Spacer(Modifier.height(Spacing.sm))
            if (cloze) {
                Text(item.translation, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = VirgilFonts.Inter, fontWeight = FontWeight.Medium), color = Virgil.colors.primary)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.term, style = ForeignTermStyle.copy(fontSize = ForeignTermStyle.fontSize * 1.4f, lineHeight = ForeignTermStyle.lineHeight * 1.4f), color = Virgil.colors.textPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (pronouncer?.available(item.language) == true) ListenButton("Ouvir ${item.term}") { pronouncer.speak(item.term, item.language) }
            }
            item.context?.let { ctx ->
                Spacer(Modifier.height(Spacing.lg))
                Text(
                    if (cloze) withGap(ctx, gap, Virgil.colors.primary) else highlighted(ctx, item.term, Virgil.colors.textPrimary),
                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata, fontStyle = FontStyle.Italic),
                    color = Virgil.colors.textSecondary,
                )
            }
            AnimatedVisibility(s.revealed, enter = fadeIn(tween(160))) {
                Column(Modifier.padding(top = Spacing.xl)) {
                    Box(Modifier.fillMaxWidth().border(1.dp, Virgil.colors.divider, VirgilShapes.medium).padding(Spacing.lg)) {
                        Column {
                            Text(item.translation, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = VirgilFonts.Inter, fontWeight = FontWeight.Medium), color = Virgil.colors.primary)
                            item.contextTranslation?.let {
                                Spacer(Modifier.height(Spacing.sm))
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary)
                            }
                            val origin = listOfNotNull(item.bookTitle, item.chapterIndex?.let { "capítulo ${it + 1}" }).joinToString(" · ")
                            if (origin.isNotEmpty()) {
                                Spacer(Modifier.height(Spacing.sm))
                                Text(origin, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
        if (!s.revealed) {
            Button(
                onClick = onReveal, modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
                colors = ButtonDefaults.buttonColors(containerColor = Virgil.colors.primary, contentColor = Virgil.colors.onPrimary),
            ) { Text(if (cloze) "Mostrar palavra" else "Mostrar tradução") }
            TextButton(onClick = onKnown, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = Spacing.lg)) { Text("Já conheço esta palavra") }
        } else {
            // com letra grande os quatro botões não cabem numa linha sem partir as palavras
            val perRow = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f) 2 else 4
            Rating.entries.chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = Spacing.xl), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    row.forEach { r ->
                        OutlinedButton(onClick = { onRate(r) }, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 10.dp)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(r.labelPt, style = MaterialTheme.typography.labelLarge, color = if (r == Rating.Again) Virgil.colors.accentInk else Virgil.colors.primary, textAlign = TextAlign.Center)
                                Text(s.intervals[r].orEmpty(), style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun highlighted(sentence: String, term: String, color: androidx.compose.ui.graphics.Color) = buildAnnotatedString {
    append(sentence)
    TermFinder.find(sentence, term)?.let { addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal), it.first, it.last + 1) }
}

/** A frase com um traço no lugar da palavra, sempre do mesmo tamanho: o comprimento não entrega a resposta. */
private fun withGap(sentence: String, gap: IntRange?, color: androidx.compose.ui.graphics.Color) = buildAnnotatedString {
    if (gap == null) { append(sentence); return@buildAnnotatedString }
    append(sentence.substring(0, gap.first))
    withStyle(SpanStyle(color = color, fontStyle = FontStyle.Normal, fontWeight = FontWeight.SemiBold)) { append("\u2009________\u2009") }
    append(sentence.substring(gap.last + 1))
}

private val NewPerDay = listOf(5, 10, 15, 25)
