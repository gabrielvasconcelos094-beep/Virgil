package app.virgil.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.virgil.core.database.entity.HighlightEntity
import app.virgil.core.designsystem.component.PrimaryButton
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.core.model.HighlightColor

/** Linha do cartão para um trecho destacado: a fita na cor do destaque, a nota (ou o convite a escrevê-la) e o toque que edita. */
@Composable
internal fun HighlightLine(h: HighlightEntity, onEdit: () -> Unit) {
    Row(
        Modifier.padding(top = Spacing.md, end = Spacing.lg).fillMaxWidth().clip(VirgilShapes.small)
            .clickable(role = Role.Button, onClickLabel = "Editar destaque", onClick = onEdit)
            .background(Virgil.colors.surfaceSunken).height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(Virgil.colors.highlight(HighlightColor.of(h.color)).copy(alpha = 0.9f)))
        Column(Modifier.weight(1f).padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
            Text("Destacado", style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary)
            Text(
                h.note ?: "Escrever uma nota", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (h.note == null) Virgil.colors.primary else Virgil.colors.textPrimary,
            )
        }
        if (h.note != null) Text("Editar", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.primary, modifier = Modifier.padding(end = Spacing.md))
    }
}

/** Folha de edição: a passagem, a cor e a nota. Fechar sem salvar não muda nada. */
@Composable
internal fun HighlightEditor(h: HighlightEntity, onSave: (String?, HighlightColor) -> Unit, onDelete: () -> Unit) {
    var note by rememberSaveable(h.id) { mutableStateOf(h.note.orEmpty()) }
    var color by rememberSaveable(h.id) { mutableStateOf(HighlightColor.of(h.color)) }
    Column(
        Modifier.fillMaxWidth().imePadding().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.screen).padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Virgil.colors.highlight(color).copy(alpha = 0.9f)))
            Spacer(Modifier.width(Spacing.md))
            Text(h.text, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textPrimary, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            HighlightColor.entries.forEach { c ->
                val on = c == color
                Row(
                    Modifier.heightIn(min = 48.dp).clip(VirgilShapes.medium)
                        .border(1.dp, if (on) Virgil.colors.primary else Virgil.colors.divider, VirgilShapes.medium)
                        .selectable(selected = on, role = Role.RadioButton) { color = c }.padding(horizontal = Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(18.dp).clip(CircleShape).background(Virgil.colors.highlight(c).copy(alpha = 0.95f)))
                    Spacer(Modifier.width(Spacing.sm))
                    Text(c.labelPt, style = MaterialTheme.typography.labelLarge, color = if (on) Virgil.colors.primary else Virgil.colors.textPrimary)
                }
            }
        }
        OutlinedTextField(
            value = note, onValueChange = { note = it }, label = { Text("Nota (opcional)") }, minLines = 3, maxLines = 8,
            modifier = Modifier.fillMaxWidth(), colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Virgil.colors.divider),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDelete) { Text("Remover destaque", color = Virgil.colors.error) }
            Spacer(Modifier.weight(1f))
            PrimaryButton("Salvar", onClick = { onSave(note, color) })
        }
    }
}
