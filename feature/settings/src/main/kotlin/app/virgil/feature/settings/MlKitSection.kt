package app.virgil.feature.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.designsystem.component.ChipRow
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.core.model.Language
import app.virgil.core.model.TranslationEngineKind
import app.virgil.engine.translation.MlKitBackend
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Escolha do motor de tradução e, para o Google ML Kit, os idiomas baixados (cada um é um modelo de ~30 MB). */
@Composable
internal fun TranslationEngineSection(mlkit: MlKitBackend, kind: TranslationEngineKind, onKind: (TranslationEngineKind) -> Unit) {
    val scope = rememberCoroutineScope()
    val downloaded by mlkit.downloaded.collectAsStateWithLifecycle()
    var working by remember { mutableStateOf<Language?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var wifiOnly by remember { mutableStateOf(true) }
    LaunchedEffect(mlkit) { runCatching { mlkit.refresh() } }

    SectionLabel("Motor de tradução", Modifier.padding(top = Spacing.md))
    ChipRow { TranslationEngineKind.entries.forEach { k -> QuietChip(k.labelPt, kind == k) { onKind(k) } } }
    Text(kind.hintPt, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))

    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm).border(1.dp, Virgil.colors.divider, VirgilShapes.medium).padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text("Idiomas do Google ML Kit", style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
        Text(
            "Cada idioma é um modelo de algumas dezenas de MB (cerca de 30 MB), baixado dos servidores do Google; depois a tradução roda no aparelho, sem internet. " +
                "Para traduzir um livro, baixe o idioma dele e o português. O ML Kit é um serviço do Google, com termos e política de privacidade próprios; o Virgil não envia os seus livros, mas não controla o que o SDK do Google coleta.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Baixar só no Wi-Fi", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary, modifier = Modifier.weight(1f))
            androidx.compose.material3.Switch(wifiOnly, { wifiOnly = it })
        }
        Language.entries.forEach { lang ->
            val have = lang in downloaded
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (lang == Language.PT_BR) "Português (necessário para traduzir)" else lang.displayNamePt, style = MaterialTheme.typography.bodyLarge, color = Virgil.colors.textPrimary)
                    Text(if (have) "Baixado" else "Não baixado", style = MaterialTheme.typography.labelMedium, color = if (have) Virgil.colors.primary else Virgil.colors.textSecondary)
                }
                when {
                    working == lang -> Text("Aguarde…", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textSecondary)
                    have -> TextButton(onClick = { scope.launch { working = lang; error = mlkit.delete(lang).exceptionOrNull()?.message; working = null } }) { Text("Remover", color = Virgil.colors.error) }
                    else -> TextButton(onClick = { scope.launch { working = lang; error = mlkit.download(lang, wifiOnly).exceptionOrNull()?.let { it.message ?: "Falha ao baixar." }; working = null } }, enabled = working == null) { Text("Baixar") }
                }
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
    }
}
