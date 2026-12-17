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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.data.backup.BackupFormatException
import app.virgil.core.data.backup.UserDataBackup
import app.virgil.core.designsystem.component.PrimaryButton
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.model.PtFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.text.DateFormat
import java.util.Date

/**
 * Exportação e restauração dos dados do leitor. Roda no escopo do app: sair da tela não interrompe uma exportação no meio
 * (o que deixaria um arquivo pela metade).
 */
class BackupController(
    val backup: UserDataBackup,
    private val scope: CoroutineScope,
    /** Grava a cópia com o banco travado para escrita (ver [UserDataBackup.export]). */
    private val export: suspend (out: OutputStream, includeDictionaries: Boolean, onProgress: (Long) -> Unit) -> Long,
) {
    sealed interface State {
        data object Idle : State
        data class Exporting(val done: Long, val total: Long) : State
        data class Exported(val bytes: Long) : State
        data object Checking : State
        data class Ready(val staged: UserDataBackup.Staged) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Resultado da última restauração aplicada na abertura do app: lido uma vez por processo (sobrevive a girar a tela). */
    val lastResult: UserDataBackup.ApplyResult? = backup.takeLastResult()

    val busy: Boolean get() = _state.value is State.Exporting || _state.value is State.Checking

    fun exportTo(open: () -> OutputStream?, includeDictionaries: Boolean) {
        if (busy) return
        val total = backup.estimateBytes(includeDictionaries)
        _state.value = State.Exporting(0, total)
        scope.launch {
            _state.value = runCatching {
                withContext(Dispatchers.IO) {
                    val out = open() ?: error("o local escolhido não aceitou o arquivo")
                    out.use { export(it, includeDictionaries) { done -> _state.value = State.Exporting(done, total) } }
                }
            }.fold({ State.Exported(it) }, { State.Failed("Não foi possível exportar: ${it.message ?: "erro desconhecido"}.") })
        }
    }

    fun stageFrom(open: () -> InputStream?) {
        if (busy) return
        _state.value = State.Checking
        scope.launch {
            _state.value = runCatching {
                withContext(Dispatchers.IO) { (open() ?: error("o arquivo não pôde ser aberto")).use { backup.stage(it) } }
            }.fold({ State.Ready(it) }, { e ->
                State.Failed(if (e is BackupFormatException) e.message!! else "Não foi possível ler o arquivo: ${e.message ?: "erro desconhecido"}.")
            })
        }
    }

    fun cancelStaged() { backup.cancelStaged(); _state.value = State.Idle }

    /** O leitor confirmou: a restauração fica marcada para a próxima abertura. */
    fun confirmStaged(): Boolean {
        val ok = backup.confirmStaged()
        _state.value = if (ok) State.Idle else State.Failed("A cópia conferida não está mais disponível. Escolha o arquivo de novo.")
        return ok
    }

    fun dismiss() { if (!busy) _state.value = State.Idle }
}

@Composable
fun BackupRoute(controller: BackupController, onRestart: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by controller.state.collectAsStateWithLifecycle()
    val backup = controller.backup
    var includeDictionaries by rememberSaveable { mutableStateOf(false) }
    // relido quando algo muda na área de restauração (cancelar, apagar a cópia anterior)
    var revision by remember { mutableIntStateOf(0) }
    val dictBytes = remember(revision) { backup.dictionariesBytes() }
    val estimate = remember(revision, includeDictionaries) { backup.estimateBytes(includeDictionaries) }
    val hasPrevious = remember(revision, state) { backup.hasPrevious() }
    val previousBytes = remember(revision, state) { if (hasPrevious) backup.previousBytes() else 0L }
    val pending = remember(revision, state) { backup.hasPending() && state !is BackupController.State.Ready }
    var confirmUndo by remember { mutableStateOf(false) }
    var confirmDeletePrevious by remember { mutableStateOf(false) }
    // resultado da última restauração aplicada na abertura do app, mostrado uma vez
    val lastResult = controller.lastResult

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) controller.exportTo({ context.contentResolver.openOutputStream(uri, "wt") }, includeDictionaries)
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) controller.stageFrom { context.contentResolver.openInputStream(uri) }
    }
    LaunchedEffect(state) { revision++ }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xxl)) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Cópia de segurança", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }
        Text(
            "Guarde num arquivo seus livros, vocabulário, revisões, progresso, marcações, traduções guardadas e preferências. " +
                "Serve para trocar de aparelho ou para reinstalar o Virgil sem perder nada. Modelos, vozes e áudios de capítulo " +
                "têm exportação própria em Modelos e armazenamento.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )

        when (lastResult) {
            UserDataBackup.ApplyResult.APPLIED -> Text(
                "Restauração concluída. Os dados de antes continuam guardados mais abaixo.",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.primary,
                modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
            )
            UserDataBackup.ApplyResult.FAILED -> Text(
                "A restauração não pôde ser concluída (falta de espaço, por exemplo). Seus dados continuam como estavam.",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.error,
                modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
            )
            else -> Unit
        }
        if (pending) {
            Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    if (backup.pendingIsUndo()) "A volta aos dados anteriores está pronta e acontece quando o Virgil reiniciar."
                    else "Há uma restauração pronta. Ela acontece quando o Virgil reiniciar.",
                    style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.primary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    PrimaryButton("Reiniciar agora", onClick = onRestart, compact = true)
                    TextButton(onClick = { controller.cancelStaged(); revision++ }) { Text("Cancelar") }
                }
            }
            VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg))
        }

        SectionLabel("Exportar")
        if (dictBytes > 0) {
            SwitchRow(
                "Incluir os dicionários", "Mais ${PtFormat.bytes(dictBytes)}. Sem eles, a cópia fica bem menor; ao restaurar, os dicionários do aparelho continuam como estão, e num aparelho novo você os importa de novo.",
                includeDictionaries,
            ) { includeDictionaries = it }
        }
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text("Cerca de ${PtFormat.bytes(estimate)} antes da compressão.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
            PrimaryButton(
                "Exportar meus dados",
                onClick = { createDoc.launch("virgil-dados-${java.text.SimpleDateFormat("yyyy-MM-dd", PtFormat.locale).format(Date())}.zip") },
                enabled = !controller.busy && !pending, icon = Icons.Outlined.Upload,
            )
            when (val st = state) {
                is BackupController.State.Exporting -> {
                    Text("Exportando… ${PtFormat.bytes(st.done)} de cerca de ${PtFormat.bytes(st.total)}", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                    LinearProgressIndicator(
                        progress = { if (st.total > 0) (st.done.toFloat() / st.total).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth(), color = Virgil.colors.primary, trackColor = Virgil.colors.divider,
                    )
                }
                is BackupController.State.Exported -> Text(
                    "Cópia salva (${PtFormat.bytes(st.bytes)} de dados). Guarde o arquivo fora do aparelho para ele valer como cópia de segurança.",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.primary,
                )
                else -> Unit
            }
        }

        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg))
        SectionLabel("Restaurar")
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(
                "Substitui os livros, o vocabulário, o progresso e as preferências deste aparelho pelos da cópia. " +
                    "Os dados atuais ficam guardados, e você pode voltar a eles aqui. O Virgil reinicia para concluir.",
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
            TonalButton(
                "Restaurar de um arquivo",
                onClick = { controller.dismiss(); openDoc.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                enabled = !controller.busy && !pending, icon = Icons.Outlined.Restore,
            )
            when (val st = state) {
                is BackupController.State.Checking -> {
                    Text("Conferindo o arquivo…", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Virgil.colors.primary, trackColor = Virgil.colors.divider)
                }
                is BackupController.State.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
                else -> Unit
            }
        }

        if (hasPrevious && !pending) {
            VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg))
            SectionLabel("Antes da última restauração")
            Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    "Os dados que você tinha antes da última restauração estão guardados neste aparelho (${PtFormat.bytes(previousBytes)}).",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    TonalButton("Voltar a esses dados", onClick = { confirmUndo = true }, enabled = !controller.busy, compact = true)
                    TextButton(onClick = { confirmDeletePrevious = true }, enabled = !controller.busy) { Text("Apagar") }
                }
            }
        }
    }

    (state as? BackupController.State.Ready)?.let { ready ->
        val m = ready.staged.manifest
        val made = m?.createdAt?.takeIf { it > 0 }?.let { DateFormat.getDateInstance(DateFormat.LONG, PtFormat.locale).format(Date(it)) }
        AlertDialog(
            onDismissRequest = { controller.cancelStaged() },
            title = { Text("Restaurar esta cópia?") },
            text = {
                Text(
                    buildString {
                        append("Cópia")
                        if (made != null) append(" de $made")
                        if (!m?.appVersion.isNullOrBlank()) append(" (Virgil ${m!!.appVersion})")
                        append(", ${PtFormat.bytes(ready.staged.bytes)}")
                        if (m?.includesDictionaries == true) append(", com dicionários")
                        append(". Os livros, o vocabulário, o progresso e as preferências deste aparelho serão substituídos; ")
                        append("os atuais ficam guardados para você voltar a eles. O Virgil vai reiniciar.")
                    },
                )
            },
            confirmButton = { TextButton(onClick = { if (controller.confirmStaged()) onRestart() }) { Text("Restaurar e reiniciar") } },
            dismissButton = { TextButton(onClick = { controller.cancelStaged() }) { Text("Cancelar") } },
        )
    }
    if (confirmUndo) {
        AlertDialog(
            onDismissRequest = { confirmUndo = false },
            title = { Text("Voltar aos dados anteriores?") },
            text = { Text("Os dados de agora trocam de lugar com os de antes da última restauração: nada é apagado. O Virgil vai reiniciar.") },
            confirmButton = { TextButton(onClick = { confirmUndo = false; if (backup.stageUndo()) onRestart() else revision++ }) { Text("Voltar e reiniciar") } },
            dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("Cancelar") } },
        )
    }
    if (confirmDeletePrevious) {
        AlertDialog(
            onDismissRequest = { confirmDeletePrevious = false },
            title = { Text("Apagar os dados anteriores?") },
            text = { Text("Libera ${PtFormat.bytes(previousBytes)}. Depois disso não dá mais para voltar aos dados de antes da última restauração.") },
            confirmButton = { TextButton(onClick = { backup.deletePrevious(); confirmDeletePrevious = false; revision++ }) { Text("Apagar") } },
            dismissButton = { TextButton(onClick = { confirmDeletePrevious = false }) { Text("Cancelar") } },
        )
    }
}
