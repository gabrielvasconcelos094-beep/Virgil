package app.virgil.feature.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.engine.dictionary.DictionaryHit
import app.virgil.engine.dictionary.RichText

/** Verbetes dos dicionários importados, mostrados antes (ou sem) a tradução do modelo. */
@Composable
internal fun DictionaryBlock(hits: List<DictionaryHit>, onOpenEntry: (dictionaryId: String, position: Long) -> Unit) {
    if (hits.isEmpty()) return
    Column {
        hits.take(MAX_HITS).forEachIndexed { i, hit ->
            if (i > 0) Spacer(Modifier.height(Spacing.sm))
            val label = buildString {
                append(hit.dictionaryTitle.substringBefore(" / "))
                if (hit.lemma != null) append(" · forma de “${hit.lemma}”")
            }
            Text(label, style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
            if (hit.approximate) {
                Text(
                    "forma base provável (deduzida, não consta no dicionário)",
                    style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary, fontStyle = FontStyle.Italic,
                )
            }
            val linkColor = Virgil.colors.secondary
            val text = remember(hit, linkColor) { styled(hit, linkColor, onOpenEntry) }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary, modifier = Modifier.padding(top = 2.dp))
        }
        if (hits.size > MAX_HITS) {
            Text("+${hits.size - MAX_HITS} verbetes", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
        }
    }
}

private const val MAX_HITS = 3

private fun styled(hit: DictionaryHit, linkColor: androidx.compose.ui.graphics.Color, onOpen: (String, Long) -> Unit): AnnotatedString {
    val rt = hit.body
    // limites de início/fim de cada estilo; links usam LinkAnnotation (acessível e tocável)
    val links = rt.spans.filter { it.style == RichText.Style.Link && it.target != null }.sortedBy { it.start }
    return buildAnnotatedString {
        append(rt.text)
        for (sp in rt.spans) when (sp.style) {
            RichText.Style.Bold -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), sp.start, sp.end)
            RichText.Style.Italic -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), sp.start, sp.end)
            RichText.Style.Link, RichText.Style.Lang -> Unit
        }
        for (l in links) {
            addLink(
                LinkAnnotation.Clickable(
                    tag = "dict-${l.target}",
                    styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                ) { onOpen(hit.dictionaryId, l.target!!) },
                l.start, l.end,
            )
        }
    }
}

/** Tradução gravada no vocabulário: a da IA quando existe; senão, o resumo do verbete do dicionário importado (nunca inventada). */
internal fun savedTranslation(l: LookupUi): String? {
    (l.translation as? TranslationUi.Ready)?.let { return it.text }
    val hit = l.dictionary.firstOrNull { !it.approximate } ?: l.dictionary.firstOrNull() ?: return null
    // Dicionários que marcam as traduções (lang="pt") dão fichas mais limpas: só as traduções, sem pronúncia nem rótulos.
    val glosses = hit.body.spans.filter { it.style == RichText.Style.Lang }.map { hit.body.text.substring(it.start, it.end).trim() }.filter { it.isNotEmpty() }.distinct()
    if (glosses.isNotEmpty()) return glosses.take(6).joinToString("; ").take(240)
    val body = hit.body.text.removePrefix(hit.headword).trim().replace('\n', ' ')
    return body.take(240).takeIf { it.isNotBlank() }
}
