package app.virgil.core.designsystem.component

import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilShapes

private val ButtonShape = VirgilShapes.medium
private val ButtonPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
private val CompactPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

@Composable
private fun ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
    Text(text, style = MaterialTheme.typography.labelLarge)
}

/** A ação principal da tela: verde cheio. Só um por tela, para o olho saber onde tocar. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, compact: Boolean = false) {
    Button(
        onClick, modifier.defaultMinSize(minHeight = if (compact) 40.dp else 44.dp), enabled = enabled, shape = ButtonShape, contentPadding = if (compact) CompactPadding else ButtonPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = Virgil.colors.primary, contentColor = Virgil.colors.onPrimary,
            disabledContainerColor = Virgil.colors.divider, disabledContentColor = Virgil.colors.textSecondary,
        ),
    ) { ButtonContent(text, icon) }
}

/** Ação secundária: fundo sutil e texto verde. Visível como botão, sem competir com a principal. */
@Composable
fun TonalButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, compact: Boolean = false) {
    Button(
        onClick, modifier.defaultMinSize(minHeight = if (compact) 40.dp else 44.dp), enabled = enabled, shape = ButtonShape, contentPadding = if (compact) CompactPadding else ButtonPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = Virgil.colors.surfaceSunken, contentColor = Virgil.colors.primary,
            disabledContainerColor = Virgil.colors.surfaceSunken, disabledContentColor = Virgil.colors.textSecondary.copy(alpha = 0.6f),
        ),
        border = BorderStroke(1.dp, Virgil.colors.divider),
    ) { ButtonContent(text, icon) }
}

/**
 * Grupo de linhas de configuração sobre uma superfície única, com cantos de 14 dp e filete fino:
 * dá à lista a aparência de algo em que se pode tocar, em vez de texto solto sobre o fundo.
 */
@Composable
fun SettingsGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.padding(horizontal = Spacing.screen).fillMaxWidth()
            .clip(VirgilShapes.large).border(1.dp, Virgil.colors.divider, VirgilShapes.large)
            .background(Virgil.colors.surfaceRaised),
        content = content,
    )
}

/** Divisória interna do grupo, recuada para alinhar com o texto (depois do ícone). */
@Composable
fun GroupDivider() = VirgilDivider(Modifier.padding(start = 56.dp))

/** Linha de navegação: ícone, título, resumo em até duas linhas e seta. */
@Composable
fun NavRow(icon: ImageVector, title: String, summary: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Icon(icon, null, tint = Virgil.colors.primary, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, maxLines = 3)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Virgil.colors.textSecondary, modifier = Modifier.size(20.dp))
    }
}

/** Botão de ouvir, ao lado de uma palavra. Só deve aparecer quando há voz para o idioma. */
@Composable
fun ListenButton(description: String, onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.VolumeUp, description, tint = Virgil.colors.primary)
    }
}
