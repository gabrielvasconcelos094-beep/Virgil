package app.virgil.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.component.PrimaryButton
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.ForeignTermStyle
import app.virgil.core.designsystem.theme.IpaStyle
import app.virgil.engine.speech.VoiceAvailability
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.MarkKind
import app.virgil.core.model.SelectionKind

/**
 * Cartão de consulta: pequeno, ancorado no rodapé, sem cobrir a passagem selecionada
 * (o leitor ganha espaço inferior extra enquanto o cartão está aberto).
 */
@Composable
internal fun LookupCard(
    l: LookupUi,
    onKind: (SelectionKind) -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    speech: SpeechControls? = null,
    /** Nos modos frase/parágrafo a unidade já está na tela: só a palavra é consultada. */
    showKinds: Boolean = true,
    onTranslateInContext: () -> Unit = {},
    onOpenDictionaryEntry: (dictionaryId: String, position: Long) -> Unit = { _, _ -> },
    dictionaryImages: app.virgil.engine.dictionary.DictionarySource? = null,
    /** Marca atual da palavra (null = sem realce). Só palavras têm marca. */
    mark: MarkKind? = null,
    onMark: (MarkKind) -> Unit = {},
    onKnown: () -> Unit = {},
    /** Mostra as opções de marcar (para quem não usa os dois toques rápidos). Nulo = sem o botão. */
    onShowMarking: (() -> Unit)? = null,
    /** Destaque em que o trecho está (null = não destacado). */
    highlight: app.virgil.core.database.entity.HighlightEntity? = null,
    /** Destaca o trecho. Nulo = o destaque não está disponível nesta tela. */
    onHighlight: (() -> Unit)? = null,
    onEditHighlight: () -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    val isTerm = l.selection.kind == SelectionKind.Word || l.selection.kind == SelectionKind.Expression
    Surface(
        color = Virgil.colors.surfaceRaised,
        shape = MaterialTheme.shapes.large.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0), bottomEnd = androidx.compose.foundation.shape.CornerSize(0)),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().clickable(enabled = false) {},
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = Spacing.xl, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    if (showKinds) {
                        QuietChip(if (l.selection.kind == SelectionKind.Expression) "Expressão" else "Palavra", isTerm) { onKind(SelectionKind.Word) }
                        QuietChip("Frase", l.selection.kind == SelectionKind.Sentence) { onKind(SelectionKind.Sentence) }
                        QuietChip("Parágrafo", l.selection.kind == SelectionKind.Paragraph) { onKind(SelectionKind.Paragraph) }
                    }
                }
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Fechar", tint = Virgil.colors.textSecondary) }
            }
            Column(Modifier.padding(end = Spacing.lg).heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                if (isTerm) {
                    // a fita terracota ao lado do termo: o ponto de apoio do cartão (como o marcador de página de um livro)
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Virgil.colors.accent))
                        Spacer(Modifier.width(Spacing.md))
                        Column {
                            Text(l.text, style = ForeignTermStyle, color = Virgil.colors.textPrimary)
                            // 1º a tradução daquela palavra neste contexto; 2º a pronúncia da forma exata do texto; 3º o dicionário
                            Spacer(Modifier.height(Spacing.xs))
                            TranslationArea(l.translation, isTerm, onOpenSettings, onTranslateInContext)
                            IpaLine(l.ipa)
                        }
                    }
                } else {
                    Text(l.text, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textPrimary)
                }
                Spacer(Modifier.height(Spacing.sm))
                if (isTerm && l.dictionary.isNotEmpty()) {
                    DictionaryBlock(l.dictionary, onOpenDictionaryEntry, dictionaryImages)
                    Spacer(Modifier.height(Spacing.sm))
                }
                if (!isTerm) TranslationArea(l.translation, isTerm, onOpenSettings, onTranslateInContext)
                if (isTerm && l.context != null && l.context != l.text) {
                    Spacer(Modifier.height(Spacing.md))
                    VirgilDivider()
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        l.context,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = VirgilFonts.Literata, fontStyle = FontStyle.Italic),
                        color = Virgil.colors.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (highlight != null) HighlightLine(highlight, onEditHighlight)
            if (l.selection.kind == SelectionKind.Word && (l.saved || l.marking)) {
                // o que a palavra tem de difícil para quem lê: só grava com a sua escolha
                Text("O que você quer marcar?", style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(top = Spacing.sm))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = Spacing.xs, end = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    MarkKind.entries.forEach { k -> QuietChip(k.labelPt, mark == k, compact = true) { onMark(k) } }
                }
            }
            // frase, parágrafo e expressão podem ser destacados; a palavra tem as suas próprias marcas (e o cartão dela fica como é)
            val offerHighlight = onHighlight != null && highlight == null && l.selection.kind != SelectionKind.Word
            if (offerHighlight && isTerm) {
                TonalButton("Destacar no texto", onClick = { onHighlight?.invoke() }, icon = Icons.Outlined.BorderColor, compact = true, modifier = Modifier.padding(top = Spacing.sm))
            }
            // quebra em duas linhas quando não cabe (tela estreita ou letra grande), em vez de espremer o último botão
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(top = Spacing.sm, end = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.sm), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (offerHighlight && !isTerm) PrimaryButton("Destacar", onClick = { onHighlight?.invoke() }, icon = Icons.Outlined.BorderColor, compact = true)
                if (isTerm) {
                    if (l.saved) {
                        Row(Modifier.padding(horizontal = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = Virgil.colors.primary)
                            Spacer(Modifier.size(6.dp))
                            Text("No vocabulário", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.primary)
                        }
                    } else {
                        PrimaryButton("Salvar no vocabulário", onClick = onSave, icon = Icons.Outlined.BookmarkAdd, compact = true)
                    }
                }
                if (onShowMarking != null && l.selection.kind == SelectionKind.Word && !l.saved && !l.marking) {
                    QuietChip("Marcar", false, compact = true, onClick = onShowMarking)
                }
                if (speech != null) {
                    TonalButton(if (speech.playing) "Parar" else "Ouvir", onClick = speech.onPlay, icon = if (speech.playing) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.VolumeUp, compact = true)
                }
                Spacer(Modifier.weight(1f))
                // "Já sei" fica na linha de baixo, junto das ações: a edição da marca ocupa uma linha só
                if (l.selection.kind == SelectionKind.Word && l.saved) QuietChip("Já sei", false, compact = true, onClick = onKnown)
                IconButton(onClick = { clipboard.setText(AnnotatedString(l.text)) }) { Icon(Icons.Outlined.ContentCopy, "Copiar texto", tint = Virgil.colors.textSecondary) }
            }
            speech?.let { VoiceNotice(it) }
        }
    }
}

/** Estado e ações de voz exibidos no cartão (a pronúncia não depende do modelo de tradução). */
internal data class SpeechControls(
    val playing: Boolean,
    val availability: VoiceAvailability,
    val languageName: String,
    val onPlay: () -> Unit,
    val onInstallVoice: () -> Unit,
)

@Composable
private fun IpaLine(ipa: IpaUi) {
    when (ipa) {
        is IpaUi.Found -> Row(verticalAlignment = Alignment.Bottom) {
            Text(ipa.ipa, style = IpaStyle, color = Virgil.colors.textSecondary)
            ipa.note?.let {
                Spacer(Modifier.size(Spacing.sm))
                Text(it, style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        // Sem entrada no dicionário: nada é exibido (o Virgil não inventa transcrições).
        IpaUi.Loading, IpaUi.Missing -> Unit
    }
}

@Composable
private fun VoiceNotice(s: SpeechControls) {
    val msg = when (s.availability) {
        VoiceAvailability.Ready -> return
        VoiceAvailability.MissingData -> "A voz em ${s.languageName} não está instalada neste aparelho."
        VoiceAvailability.NotSupported -> "O mecanismo de voz do aparelho não oferece ${s.languageName}."
        VoiceAvailability.Unavailable -> "Mecanismo de voz do Android indisponível ou ainda iniciando."
    }
    Row(Modifier.padding(start = Spacing.md, end = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
        Text(msg, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.weight(1f))
        if (s.availability != VoiceAvailability.Unavailable) TextButton(onClick = s.onInstallVoice) { Text("Instalar voz") }
    }
}

@Composable
private fun TranslationArea(t: TranslationUi, isTerm: Boolean, onOpenSettings: () -> Unit, onTranslateInContext: () -> Unit) {
    when (t) {
        TranslationUi.Skipped -> TonalButton("Traduzir no contexto (IA)", onClick = onTranslateInContext, icon = Icons.Outlined.Translate, compact = true)
        TranslationUi.NoModel -> Column {
            Text(
                "Tradução local ainda não disponível: nenhum modelo de tradução instalado.",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary,
            )
            TextButton(onClick = onOpenSettings, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Ver opções de tradução") }
        }
        TranslationUi.Working, TranslationUi.LoadingModel -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = Virgil.colors.secondary)
            Spacer(Modifier.size(Spacing.sm))
            Text(
                if (t == TranslationUi.LoadingModel) "preparando o modelo de tradução (só na primeira consulta)…" else "traduzindo neste aparelho…",
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
        }
        is TranslationUi.Streaming -> Text(t.text, style = MaterialTheme.typography.bodyLarge, color = Virgil.colors.primary.copy(alpha = 0.75f))
        is TranslationUi.Ready -> Text(
            t.text,
            style = if (isTerm) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            color = Virgil.colors.primary,
        )
        is TranslationUi.Failed -> Text(t.message, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
    }
}
