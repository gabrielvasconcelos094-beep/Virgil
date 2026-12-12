package app.virgil.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.TranslationStyle

/** Balão verde com a tradução da palavra, que fica acima dela no texto. */
@Composable
fun TranslationBubble(text: String, fontSize: TextUnit = 14.sp, modifier: Modifier = Modifier) {
    val c = Virgil.colors
    Surface(color = c.primary, contentColor = c.onPrimary, shape = RoundedCornerShape(10.dp), shadowElevation = 2.dp, modifier = modifier) {
        Text(
            text, style = MaterialTheme.typography.labelLarge.copy(fontSize = fontSize, fontWeight = FontWeight.Medium), color = c.onPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Etiqueta pequena sob a palavra (estilos Destaque e Sublinhado). */
@Composable
fun TranslationTag(text: String, fontSize: TextUnit = 11.sp, modifier: Modifier = Modifier) {
    val c = Virgil.colors
    Text(
        text, style = MaterialTheme.typography.labelSmall.copy(fontSize = fontSize, fontWeight = FontWeight.Medium), color = c.primary,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(c.background.copy(alpha = 0.88f)).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** Cor de realce verde da palavra traduzida (destaque suave que mantém o texto legível nos dois temas). */
@Composable
fun translationWordTint() = Virgil.colors.primary.copy(alpha = if (Virgil.colors.isDark) 0.20f else 0.16f)

/**
 * Cartão de pré-visualização de um estilo de tradução (como na tela de configurações):
 * mostra a frase "He had covered it" com a palavra "covered" tratada pelo estilo e o nome embaixo.
 */
@Composable
fun TranslationStyleTile(style: TranslationStyle, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Virgil.colors
    val serif = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata, fontSize = 17.sp)
    Surface(
        onClick = onClick, modifier = modifier.semantics { this.selected = selected; contentDescription = "Estilo ${style.labelPt}" },
        shape = RoundedCornerShape(16.dp), color = c.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.primary else c.divider),
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                when (style) {
                    TranslationStyle.Popover -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        TranslationBubble("cobriu", 12.sp)
                        Text(
                            buildAnnotatedString {
                                append("He had ")
                                withStyle(SpanStyle(color = c.primary, fontWeight = FontWeight.SemiBold)) { append("covered") }
                                append(" it")
                            },
                            style = serif, color = c.textReading, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    TranslationStyle.Highlight -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            buildAnnotatedString {
                                append("He had ")
                                withStyle(SpanStyle(background = translationWordTint(), color = c.primary, fontWeight = FontWeight.SemiBold)) { append("covered") }
                                append(" it")
                            },
                            style = serif, color = c.textReading,
                        )
                        TranslationTag("cobriu", 11.sp)
                    }
                    TranslationStyle.Underline -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            buildAnnotatedString {
                                append("He had ")
                                withStyle(SpanStyle(textDecoration = TextDecoration.Underline, color = c.primary, fontWeight = FontWeight.SemiBold)) { append("covered") }
                                append(" it")
                            },
                            style = serif, color = c.textReading,
                        )
                        TranslationTag("cobriu", 11.sp)
                    }
                    TranslationStyle.Replace -> Text(
                        buildAnnotatedString {
                            append("He had ")
                            withStyle(SpanStyle(background = translationWordTint(), color = c.primary, fontWeight = FontWeight.SemiBold)) { append("cobriu") }
                            append(" it")
                        },
                        style = serif, color = c.textReading,
                    )
                }
            }
            Text(style.labelPt, style = MaterialTheme.typography.labelLarge, color = if (selected) c.primary else c.textSecondary, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}
