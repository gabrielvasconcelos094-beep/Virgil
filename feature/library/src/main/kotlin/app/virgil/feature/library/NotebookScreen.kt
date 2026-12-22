package app.virgil.feature.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.data.NotebookEntry
import app.virgil.core.data.NotebookRepository
import app.virgil.core.data.StudyExport
import app.virgil.core.designsystem.component.ChipRow
import app.virgil.core.designsystem.component.EmptyState
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Caderno: os destaques e as notas de todos os livros, na ordem do texto. Tocar abre o livro na passagem. */
@Composable
fun NotebookRoute(repo: NotebookRepository, onBack: () -> Unit, onOpen: (bookId: Long, chapterIndex: Int, offset: Int) -> Unit) {
    val entries by remember(repo) { repo.entries() }.collectAsStateWithLifecycle(initialValue = null)
    val list = entries ?: return
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf(longArrayOf()) }   // ids escolhidos; sobrevive à recriação da tela enquanto o seletor está aberto
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ids = pending.toSet()
            val chosen = repo.entries().first().filter { it.id in ids }
            message = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(StudyExport.markdown(chosen).toByteArray()) } }
                    .fold({ "Caderno salvo." }, { "Não foi possível salvar o arquivo." })
            }
        }
    }
    NotebookScreen(list, message, onBack, onOpen, onExport = { shown -> pending = shown.map { it.id }.toLongArray(); message = null; save.launch(StudyExport.fileName("caderno-virgil", "md")) })
}

@Composable
fun NotebookScreen(entries: List<NotebookEntry>, message: String?, onBack: () -> Unit, onOpen: (Long, Int, Int) -> Unit, onExport: (List<NotebookEntry>) -> Unit) {
    var book by rememberSaveable { mutableStateOf<Long?>(null) }
    var notesOnly by rememberSaveable { mutableStateOf(false) }
    val books = remember(entries) { entries.distinctBy { it.bookId } }
    val shown = remember(entries, book, notesOnly) { entries.filter { (book == null || it.bookId == book) && (!notesOnly || it.note != null) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs, vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
                Text("Caderno", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary, modifier = Modifier.weight(1f).padding(start = Spacing.sm))
                if (shown.isNotEmpty()) IconButton(onClick = { onExport(shown) }) { Icon(Icons.Outlined.FileDownload, "Salvar o caderno em um arquivo de texto") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm)) }
            if (entries.isNotEmpty()) ChipRow {
                QuietChip("Com nota", notesOnly, compact = true) { notesOnly = !notesOnly }
                if (books.size > 1) books.forEach { b -> QuietChip(b.bookTitle.let { if (it.length > 28) it.take(27).trimEnd() + "…" else it }, book == b.bookId, compact = true) { book = if (book == b.bookId) null else b.bookId } }
            }
        }
        if (shown.isEmpty()) item {
            EmptyState(
                icon = Icons.Outlined.BorderColor,
                title = if (entries.isEmpty()) "Nenhum destaque ainda" else "Nada com esses filtros",
                message = if (entries.isEmpty()) "No livro, segure uma palavra e arraste, ou escolha Frase ou Parágrafo no cartão, e toque em Destacar." else "Tente remover um dos filtros.",
            )
        }
        shown.groupBy { it.bookId }.forEach { (id, list) ->
            item(key = "book-$id") {
                Column(Modifier.padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.xl, bottom = Spacing.sm)) {
                    Text(list.first().bookTitle, style = MaterialTheme.typography.titleLarge, color = Virgil.colors.textPrimary)
                    list.first().bookAuthor?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary) }
                }
            }
            items(list, key = { it.id }) { h ->
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Abrir no livro") { onOpen(h.bookId, h.chapterIndex, h.offset) }
                        .padding(horizontal = Spacing.screen, vertical = Spacing.md).height(IntrinsicSize.Min),
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Virgil.colors.highlight(h.color).copy(alpha = 0.9f)))
                    Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                        Text(h.text, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textPrimary)
                        h.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(top = Spacing.sm)) }
                        Text(h.chapterTitle ?: "Capítulo ${h.chapterIndex + 1}", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.secondaryInk, modifier = Modifier.padding(top = Spacing.sm))
                    }
                }
            }
        }
    }
}
