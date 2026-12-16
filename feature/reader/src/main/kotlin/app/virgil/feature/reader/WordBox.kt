package app.virgil.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.theme.ForeignTermStyle
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.model.MarkKind

/**
 * Caixa pequena de marcação (dois toques na palavra, ou um toque no modo "oferecer"): a palavra, a tradução curta e as três
 * marcas. Escolher uma marca grava e fecha; nada é marcado sem essa escolha. "Mais detalhes" abre o cartão completo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordBox(
    l: LookupUi,
    mark: MarkKind?,
    onMark: (MarkKind) -> Unit,
    onKnown: () -> Unit,
    onDetails: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = Virgil.colors.surfaceRaised,
        shape = MaterialTheme.shapes.large.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0), bottomEnd = androidx.compose.foundation.shape.CornerSize(0)),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().clickable(enabled = false) {},
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = Spacing.xl, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.text, style = ForeignTermStyle, color = Virgil.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val short = when (val t = l.translation) {
                        is TranslationUi.Ready -> t.text
                        is TranslationUi.Streaming -> t.text
                        else -> null
                    }
                    if (short != null) Text(short, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Fechar", tint = Virgil.colors.textSecondary) }
            }
            Text("O que você quer marcar?", style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(top = Spacing.xs))
            FlowRow(Modifier.padding(top = Spacing.xs, end = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                MarkKind.entries.forEach { k -> QuietChip(k.labelPt, mark == k, compact = true) { onMark(k) } }
            }
            Row(Modifier.padding(end = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                if (mark != null || l.saved) TextButton(onClick = onKnown) { Text("Já sei") }
                Spacer_()
                TextButton(onClick = onDetails) { Text("Mais detalhes") }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Spacer_() {
    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
}
