package app.virgil.feature.settings

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import app.virgil.core.designsystem.component.PrimaryButton
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SettingsGroup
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
            "Importe dicionários do Kindle: arquivos MOBI/AZW ou EPUB com marcação de dicionário, sem proteção DRM. " +
                "As consultas ficam instantâneas, funcionam sem internet e mostram as imagens do verbete. " +
                "Os arquivos ficam só neste aparelho; importe apenas dicionários que você tem o direito de usar.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )

        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val running = importState as? ImportState.Running
            PrimaryButton("Importar dicionário", onClick = { library.clearImportResult(); picker.launch(arrayOf("*/*")) }, enabled = running == null, icon = Icons.Outlined.Add)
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
                is ImportState.Done -> Text("Importado: ${plural(st.meta.entryCount, "verbete", "verbetes")}${if (st.meta.imageCount > 0) " e ${plural(st.meta.imageCount, "imagem", "imagens")}" else ""}.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.primary)
                is ImportState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
                ImportState.Idle -> Unit
            }
        }

        Spacer(Modifier.height(Spacing.md))
        SectionLabel("Importados")
        if (dictionaries.isEmpty()) {
            Text(
                "Nenhum dicionário importado.",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary,
                modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
            )
        } else {
            SettingsGroup {
                dictionaries.forEachIndexed { i, d ->
                    if (i > 0) VirgilDivider()
                    DictionaryRow(d, onToggle = { library.setEnabled(d.id, it) }, onRemove = { confirmRemove = d })
                }
            }
        }

        Spacer(Modifier.height(Spacing.xl))
        SectionLabel("Como consultar")
        prefs?.dictionary?.let { dp ->
            SettingsGroup {
                SwitchRow(
                    "Dicionário antes da IA",
                    "Para palavras com verbete, mostra só o dicionário (instantâneo, sem carregar o modelo). A tradução por IA no contexto fica a um toque.",
                    dp.dictionaryFirst, horizontalPadding = Spacing.lg,
                ) { on -> scope.launch { prefsRepo.update { setDictionaryFirst(on) } } }
            }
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
    Row(Modifier.fillMaxWidth().padding(start = Spacing.lg, top = Spacing.md, bottom = Spacing.md, end = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(d.title.substringBefore(" / "), style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
            Text(
                "${KindleLanguages.name(d.sourceLanguageId)} → ${KindleLanguages.name(d.targetLanguageId)}",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.primary,
            )
            Text(
                buildString {
                    append(plural(d.entryCount, "verbete", "verbetes"))
                    if (d.formCount > 0) append(" · ${plural(d.formCount, "forma flexionada", "formas flexionadas")}")
                    if (d.imageCount > 0) append(" · ${plural(d.imageCount, "imagem", "imagens")}")
                    append(" · %.1f MB".format(d.sizeBytes / 1_048_576.0))
                },
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
            if (d.sourceLanguage == null) {
                Text(
                    "Idioma de origem não suportado pelo Virgil: este dicionário não será consultado.",
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error,
                )
            }
        }
        Switch(
            checked = d.enabled, onCheckedChange = onToggle, enabled = d.sourceLanguage != null,
            colors = SwitchDefaults.colors(checkedTrackColor = Virgil.colors.primary, checkedThumbColor = Virgil.colors.onPrimary),
        )
        IconButton(onClick = onRemove) { Icon(Icons.Outlined.Delete, "Remover ${d.title.substringBefore(" / ")}", tint = Virgil.colors.textSecondary) }
    }
}

private fun plural(n: Int, one: String, many: String) = "%,d %s".format(java.util.Locale("pt", "BR"), n, if (n == 1) one else many)
