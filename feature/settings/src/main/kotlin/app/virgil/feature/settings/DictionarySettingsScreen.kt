package app.virgil.feature.settings

import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.engine.dictionary.DictionaryLibrary
import app.virgil.engine.dictionary.DictionaryMeta
import app.virgil.engine.dictionary.ImportState
import app.virgil.engine.dictionary.KindleLanguages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun DictionarySettingsRoute(
    library: DictionaryLibrary,
    prefsRepo: PreferencesRepository,
    /** Escopo do app: a importação continua mesmo se você sair desta tela. */
    appScope: CoroutineScope,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dictionaries by library.dictionaries.collectAsStateWithLifecycle()
    val importState by library.importState.collectAsStateWithLifecycle()
    val prefs by prefsRepo.preferences.collectAsStateWithLifecycle(initialValue = null)
    var confirmRemove by remember { mutableStateOf<DictionaryMeta?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: "dicionario.mobi"
        appScope.launch { library.import(name) { resolver.openInputStream(uri) } }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xxl)) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Dicionários", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }
        Text(
            "Importe um dicionário no formato do Kindle (MOBI/AZW sem proteção DRM, como os que você instala no seu Kindle). " +
                "As consultas ficam instantâneas e funcionam sem internet. Os arquivos ficam só neste aparelho; " +
                "importe apenas dicionários que você tem o direito de usar.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )

        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val running = importState as? ImportState.Running
            Button(onClick = { library.clearImportResult(); picker.launch(arrayOf("*/*")) }, enabled = running == null) { Text("Importar dicionário…") }
            when (val st = importState) {
                is ImportState.Running -> {
                    Text(
                        when (st.stage) {
                            ImportState.Stage.Copying -> "Copiando “${st.name}”…"
                            ImportState.Stage.Reading -> "Lendo verbetes de “${st.name}”… ${(st.progress * 100).toInt()}%"
                            ImportState.Stage.Saving -> "Criando índices…"
                        },
                        style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                    )
                    if (st.stage == ImportState.Stage.Reading) LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is ImportState.Done -> Text("Importado: ${st.meta.entryCount} verbetes.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.primary)
                is ImportState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
                ImportState.Idle -> Unit
            }
        }

        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md))
        SectionLabel("Importados")
        if (dictionaries.isEmpty()) {
            Text(
                "Nenhum dicionário importado.",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary,
                modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
            )
        }
        dictionaries.forEach { d -> DictionaryRow(d, onToggle = { library.setEnabled(d.id, it) }, onRemove = { confirmRemove = d }) }

        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md))
        prefs?.dictionary?.let { dp ->
            SwitchRow(
                "Dicionário antes da IA",
                "Para palavras com verbete, mostra só o dicionário (instantâneo, sem carregar o modelo). A tradução por IA no contexto fica a um toque.",
                dp.dictionaryFirst,
            ) { on -> scope.launch { prefsRepo.update { setDictionaryFirst(on) } } }
        }
    }

    confirmRemove?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remover dicionário?") },
            text = { Text("“${d.title.substringBefore(" / ")}” será apagado deste aparelho. Seu arquivo original não é afetado.") },
            confirmButton = { TextButton(onClick = { library.remove(d.id); confirmRemove = null }) { Text("Remover") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun DictionaryRow(d: DictionaryMeta, onToggle: (Boolean) -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(d.title.substringBefore(" / "), style = MaterialTheme.typography.titleSmall, color = Virgil.colors.textPrimary)
            Text(
                "${KindleLanguages.name(d.sourceLanguageId)} → ${KindleLanguages.name(d.targetLanguageId)}",
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
            Text(
                "%,d verbetes · %,d formas flexionadas · %.1f MB".format(d.entryCount, d.formCount, d.sizeBytes / 1_048_576.0),
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
            if (d.sourceLanguage == null) {
                Text(
                    "Idioma de origem não suportado pelo Virgil: este dicionário não será consultado.",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error,
                )
            }
        }
        Switch(checked = d.enabled, onCheckedChange = onToggle, enabled = d.sourceLanguage != null)
        TextButton(onClick = onRemove) { Text("Remover") }
    }
}
