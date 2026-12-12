package app.virgil.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.dao.ChapterAudioRow
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.engine.audio.AudioEngine
import app.virgil.engine.audio.AudioImport
import app.virgil.engine.audio.ChapterAudioPlayer
import app.virgil.engine.audio.ChapterAudioStore
import app.virgil.engine.audio.SafFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun formatSize(bytes: Long): String =
    if (bytes >= 1_000_000_000) String.format(Locale.forLanguageTag("pt-BR"), "%.2f GB", bytes / 1e9)
    else String.format(Locale.forLanguageTag("pt-BR"), "%.1f MB", bytes / 1e6)

internal fun formatClock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

/**
 * Biblioteca de áudios de capítulo gerados. É separada da leitura em voz alta do sistema: aqui há arquivos no aparelho,
 * que tocam sem internet e podem ser apagados sem afetar o texto do livro.
 */
@Composable
fun AudioLibraryRoute(store: ChapterAudioStore, player: ChapterAudioPlayer, database: VirgilDatabase, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library by store.library.collectAsStateWithLifecycle(initialValue = emptyList())
    val total by store.totalBytes.collectAsStateWithLifecycle(initialValue = 0L)
    val state by player.state.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<ChapterAudioRow?>(null) }
    var exporting by remember { mutableStateOf<ChapterAudioRow?>(null) }

    // A reprodução é do app (não há serviço de mídia em segundo plano): sair da tela interrompe.
    DisposableEffect(Unit) { onDispose { player.stop() } }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val row = exporting; exporting = null
        if (uri == null || row == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = "Exportando…"
            message = runCatching {
                val book = database.books().get(row.bookId) ?: error("o livro não está mais na biblioteca")
                val sink = withContext(Dispatchers.IO) { SafFolder(context, uri).sink() }
                store.export(row.id, sink, book.contentHash, row.bookTitle, row.chapterTitle).fold({ "Áudio exportado para a pasta escolhida." }, { "Não foi possível exportar: ${it.message}" })
            }.getOrElse { "Não foi possível exportar: ${it.message}" }
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = "Importando…"
            message = runCatching {
                val source = withContext(Dispatchers.IO) { SafFolder(context, uri).source() }
                val free = context.filesDir.usableSpace
                when (val r = store.import(source, { hash -> database.books().findByHash(hash)?.id }, { id -> database.books().chapters(id).size }, free)) {
                    is AudioImport.Rejected -> r.message
                    is AudioImport.Imported -> buildString {
                        append("${r.count} áudio${if (r.count == 1) "" else "s"} importado${if (r.count == 1) "" else "s"}.")
                        if (r.skipped.isNotEmpty()) append("\nIgnorados:\n" + r.skipped.joinToString("\n") { "• $it" })
                    }
                }
            }.getOrElse { "Não foi possível importar: ${it.message}" }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Áudios gerados", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }
        Text(
            "Arquivos de áudio que o Virgil gerou a partir dos capítulos. Tocam sem internet. Apagar um áudio não apaga o capítulo nem o livro: " +
                "você pode gerá-lo de novo no leitor. Isto é diferente da leitura em voz alta do sistema, que fala o texto ao vivo e não cria arquivos.",
            style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )
        Text("${library.size} áudio${if (library.size == 1) "" else "s"} · ${formatSize(total)} no aparelho", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.accentInk, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm)) }
        TonalButton("Importar áudios de uma pasta", onClick = { importPicker.launch(null) }, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm))

        if (library.isEmpty()) {
            Text(
                "Nenhum áudio gerado ainda. Abra um livro, toque em “Áudio” no leitor e escolha “Gerar áudio do capítulo”.",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg),
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(library, key = { it.id }) { row ->
                val playingThis = state.audioId == row.id
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm)) {
                    Text(row.bookTitle, style = MaterialTheme.typography.titleSmall, color = Virgil.colors.textPrimary)
                    Text(row.chapterTitle ?: "Capítulo ${row.chapterIndex + 1}", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
                    Text(
                        "${AudioEngine.byId(row.engine)?.labelPt ?: row.engine} · ${formatClock(row.durationMs)} · ${formatSize(row.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            if (playingThis) player.toggle() else player.play(row.id, store.file(row))
                        }) { Icon(if (playingThis && state.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playingThis && state.playing) "Pausar" else "Tocar") }
                        TextButton(onClick = { exporting = row; exportPicker.launch(null) }) { Text("Exportar") }
                        TextButton(onClick = { confirmDelete = row }) { Text("Apagar áudio", color = Virgil.colors.error) }
                    }
                    if (playingThis) {
                        Slider(
                            value = state.positionMs.toFloat(), onValueChange = { player.seekTo(it.toLong()) }, valueRange = 0f..state.durationMs.coerceAtLeast(1).toFloat(),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Text("${formatClock(state.positionMs)} / ${formatClock(state.durationMs)}", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.weight(1f))
                            TextButton(onClick = { player.skip(-15_000) }) { Text("−15 s") }
                            TextButton(onClick = { player.skip(15_000) }) { Text("+15 s") }
                            TextButton(onClick = { player.setSpeed(nextSpeed(state.speed)) }) { Text("${speedLabel(state.speed)}×") }
                        }
                        state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
                    }
                }
            }
        }
    }

    confirmDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Apagar este áudio?") },
            text = { Text("Libera ${formatSize(row.sizeBytes)}. O capítulo “${row.chapterTitle ?: "Capítulo ${row.chapterIndex + 1}"}” e o livro não são afetados; você pode gerar o áudio de novo.") },
            confirmButton = { TextButton(onClick = {
                confirmDelete = null
                if (state.audioId == row.id) player.stop()
                scope.launch { store.delete(row.id); message = "Áudio apagado. O texto do capítulo continua no livro." }
            }) { Text("Apagar", color = Virgil.colors.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
}

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f)
internal fun nextSpeed(cur: Float) = SPEEDS[(SPEEDS.indexOfFirst { it >= cur - 0.01f }.let { if (it < 0) 0 else it } + 1) % SPEEDS.size]
internal fun speedLabel(s: Float) = if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString().replace('.', ',')
