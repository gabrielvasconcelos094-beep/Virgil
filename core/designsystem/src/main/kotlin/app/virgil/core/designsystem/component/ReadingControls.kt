package app.virgil.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.model.ReadingFont
import app.virgil.core.model.ReadingPreferences
import app.virgil.core.model.TextAlign
import app.virgil.core.model.ThemeMode

/** Chip discreto: preenchido em verde quando selecionado, contorno fino quando não. */
@Composable
fun QuietChip(label: String, selected: Boolean, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, modifier = modifier,
        label = { Text(label, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = Virgil.colors.primary, selectedLabelColor = Virgil.colors.onPrimary,
            labelColor = Virgil.colors.textSecondary, containerColor = androidx.compose.ui.graphics.Color.Transparent,
        ),
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = Virgil.colors.divider),
    )
}

@Composable
fun ChipRow(modifier: Modifier = Modifier, horizontalPadding: androidx.compose.ui.unit.Dp = Spacing.screen, content: @Composable () -> Unit) {
    // Quebra em linhas em vez de rolar de lado: todas as opções ficam à vista, nenhuma escondida além da borda da tela.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(
        modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) { content() }
}

/**
 * Slider com trilho fino (2 dp) e botão pequeno, mais próximo da linguagem editorial do Virgil
 * do que o trilho espesso padrão. O valor só é entregue ao soltar ([onCommit]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThinSlider(
    label: String,
    valueLabel: (Float) -> String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = remember(value, steps, range) { SliderState(value, steps, range) }
    val primary = Virgil.colors.primary
    val divider = Virgil.colors.divider
    Column(modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary, modifier = Modifier.weight(1f))
            Text(valueLabel(state.value), style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        }
        Slider(
            state = state,
            onValueChange = { state.value = it },
            onValueChangeFinished = { onCommit(state.value) },
            thumb = { Box(Modifier.size(16.dp).clip(CircleShape).background(primary)) },
            track = { st ->
                val fraction = ((st.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val y = size.height / 2
                    drawLine(divider, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(primary, Offset(0f, y), Offset(size.width * fraction, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                }
            },
        )
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, horizontalPadding: androidx.compose.ui.unit.Dp = Spacing.screen, onChange: (Boolean) -> Unit) {
    // a linha inteira é o alvo do toque (e um único item de acessibilidade), não só a chave
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(horizontal = horizontalPadding, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Virgil.colors.textPrimary)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        }
        Spacer(Modifier.width(Spacing.md))
        Switch(checked, null, colors = SwitchDefaults.colors(checkedTrackColor = Virgil.colors.primary, checkedThumbColor = Virgil.colors.onPrimary))
    }
}

/** Controles de tipografia de leitura (Configurações e painel "Aa" do leitor). */
@Composable
fun ReadingControls(
    reading: ReadingPreferences,
    onChange: (ReadingPreferences) -> Unit,
    theme: ThemeMode? = null,
    onTheme: ((ThemeMode) -> Unit)? = null,
) {
    val r = reading
    if (theme != null && onTheme != null) {
        ThemePicker(theme, onTheme)
    }
    ChipRow { ReadingFont.entries.forEach { f -> QuietChip(f.labelPt, r.font == f) { onChange(r.copy(font = f)) } } }
    ThinSlider("Tamanho da letra", { "${it.toInt()} pt" }, r.fontSizeSp, 14f..30f, 15, { onChange(r.copy(fontSizeSp = it)) })
    ThinSlider("Entrelinha", { app.virgil.core.model.PtFormat.decimal(it.toDouble(), 2) }, r.lineHeight, 1.2f..2.0f, 15, { onChange(r.copy(lineHeight = it)) })
    ThinSlider("Espaço entre parágrafos", { if (it < 0.05f) "recuo" else app.virgil.core.model.PtFormat.decimal(it.toDouble(), 1) }, r.paragraphSpacingEm, 0f..1.6f, 15, { onChange(r.copy(paragraphSpacingEm = it)) })
    ThinSlider("Margens", { "${it.toInt()} dp" }, r.horizontalMarginDp.toFloat(), 12f..48f, 8, { onChange(r.copy(horizontalMarginDp = it.toInt())) })
    ChipRow {
        QuietChip("Alinhado à esquerda", r.align == TextAlign.Start) { onChange(r.copy(align = TextAlign.Start)) }
        QuietChip("Justificado", r.align == TextAlign.Justify) { onChange(r.copy(align = TextAlign.Justify)) }
    }
    ThinSlider("Brilho no leitor", { if (it < 0.05f) "do sistema" else "${(it * 100).toInt()}%" }, r.brightness, 0f..1f, 19, { onChange(r.copy(brightness = it)) })
    SwitchRow("Manter a tela ligada", "A tela não apaga enquanto você lê", r.keepScreenOn) { onChange(r.copy(keepScreenOn = it)) }
    SwitchRow("Hifenização", "Quebra palavras longas no fim da linha", r.hyphenate) { onChange(r.copy(hyphenate = it)) }
}

/** Escolha do tema (todas as paletas do app, para o app inteiro e o leitor). */
@Composable
fun ThemePicker(theme: ThemeMode, onTheme: (ThemeMode) -> Unit) {
    ChipRow { ThemeMode.entries.forEach { m -> QuietChip(m.labelPt, theme == m) { onTheme(m) } } }
}
