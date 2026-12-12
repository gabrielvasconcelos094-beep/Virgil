package app.virgil.feature.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.model.ReadingMode

/** Modos de leitura que a tela oferece (todos funcionam; um modo só entra aqui quando está implementado). */
internal val OfferedModes: List<ReadingMode> = listOf(ReadingMode.Page, ReadingMode.Sentence, ReadingMode.Paragraph, ReadingMode.Scroll)

internal val ReadingMode.hint: String
    get() = when (this) {
        ReadingMode.Scroll -> "Texto contínuo, rolando"
        ReadingMode.Page -> "Páginas, passando para o lado"
        ReadingMode.Sentence -> "Uma frase por vez, com a tradução"
        ReadingMode.Paragraph -> "Um parágrafo por vez, passando para o lado"
    }

internal fun StudyMode.asReadingMode(): ReadingMode = if (this == StudyMode.Sentence) ReadingMode.Sentence else ReadingMode.Paragraph

/** Menu "Modo página / frase / parágrafo / rolagem", o mesmo em todos os modos. */
@Composable
internal fun ReadingModeMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    current: ReadingMode,
    onSelect: (ReadingMode) -> Unit,
    modes: List<ReadingMode> = OfferedModes,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, containerColor = Virgil.colors.surfaceRaised) {
        modes.forEach { m ->
            DropdownMenuItem(
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(m.labelPt, style = MaterialTheme.typography.bodyLarge, color = Virgil.colors.textPrimary)
                            Text(m.hint, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                        }
                        Spacer(Modifier.width(16.dp))
                        if (m == current) Icon(Icons.Outlined.Check, "Modo atual", Modifier.size(18.dp), tint = Virgil.colors.primary)
                    }
                },
                onClick = { onDismiss(); if (m != current) onSelect(m) },
            )
        }
    }
}
