package app.virgil.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.virgil.core.designsystem.component.FileImage
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.engine.books.BookSearch
import app.virgil.engine.books.SearchHit

/** Nota de rodapé, no lugar do cartão de consulta: lê-se a nota sem perder a página. */
@Composable
internal fun FootnoteCard(note: FootnoteUi, onOpen: () -> Unit, onClose: () -> Unit) {
    Surface(
        color = Virgil.colors.surfaceRaised,
        shape = MaterialTheme.shapes.large.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0), bottomEnd = androidx.compose.foundation.shape.CornerSize(0)),
        shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth().clickable(enabled = false) {},
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = Spacing.xl, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Nota ${note.mark.trim('[', ']', '(', ')')}", style = MaterialTheme.typography.titleSmall, color = Virgil.colors.secondaryInk, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Fechar nota", tint = Virgil.colors.textSecondary) }
            }
            Column(Modifier.padding(end = Spacing.lg).heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                when {
                    note.text == null -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 1.5.dp, color = Virgil.colors.secondary)
                    note.text.isBlank() -> Text("Esta nota está vazia no arquivo do livro.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary)
                    else -> Text(note.text, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textPrimary)
                }
            }
            TextButton(onClick = onOpen, contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = Spacing.sm)) { Text("Abrir a página da nota") }
        }
    }
}

/**
 * Faixa depois de um salto: volta ao ponto da leitura e, vindo da busca, passa de uma ocorrência a outra.
 * Some sozinha quando o leitor segue lendo no lugar novo.
 */
@Composable
internal fun JumpBar(returnTo: ReturnPoint?, search: SearchUi, onReturn: () -> Unit, onHit: (Int) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val hit = search.current
    Row(
        modifier.clip(VirgilShapes.medium).background(Virgil.colors.surfaceRaised).border(1.dp, Virgil.colors.divider, VirgilShapes.medium)
            .clickable(enabled = false) {}.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (returnTo != null) TextButton(onClick = onReturn, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp))
            Spacer(Modifier.size(Spacing.sm))
            val percent = (returnTo.progress * 100).toInt()
            Text(if (percent == 0) "Voltar ao começo" else "Voltar aos $percent%")
        }
        if (hit != null && search.hits.isNotEmpty()) {
            IconButton(onClick = { onHit(hit - 1) }, enabled = hit > 0) { Icon(Icons.Outlined.KeyboardArrowUp, "Ocorrência anterior") }
            Text("${hit + 1} de ${search.hits.size}", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textPrimary)
            IconButton(onClick = { onHit(hit + 1) }, enabled = hit < search.hits.lastIndex) { Icon(Icons.Outlined.KeyboardArrowDown, "Próxima ocorrência") }
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Ficar aqui", tint = Virgil.colors.textSecondary, modifier = Modifier.size(18.dp)) }
    }
}

/** Busca no livro inteiro. Os resultados ficam guardados enquanto o livro está aberto. */
@Composable
internal fun SearchSheet(search: SearchUi, onQuery: (String) -> Unit, onOpen: (Int) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    LaunchedEffect(Unit) { if (search.query.isEmpty()) runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxWidth().height(620.dp).navigationBarsPadding()) {
        OutlinedTextField(
            value = search.query, onValueChange = onQuery, singleLine = true, placeholder = { Text("Palavra ou trecho do livro") },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = Virgil.colors.textSecondary) },
            trailingIcon = if (search.query.isEmpty()) null else ({ IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "Limpar busca") } }),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard.clearFocus() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen).focusRequester(focus),
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Virgil.colors.divider),
        )
        Box(Modifier.fillMaxWidth().height(2.dp).padding(horizontal = Spacing.screen)) {
            if (search.running) LinearProgressIndicator({ search.fraction }, Modifier.fillMaxWidth(), color = Virgil.colors.primary, trackColor = Virgil.colors.divider, drawStopIndicator = {})
        }
        Text(
            when {
                search.query.trim().length < BookSearch.MIN_QUERY -> "Acentos e maiúsculas não fazem diferença."
                search.hits.isEmpty() && search.running -> "Procurando…"
                search.hits.isEmpty() -> "Nada encontrado neste livro."
                search.limited -> "Mostrando as primeiras ${search.hits.size} ocorrências. Escreva mais para afinar."
                search.hits.size == 1 -> "1 ocorrência"
                else -> "${search.hits.size} ocorrências"
            },
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            itemsIndexed(search.hits) { i, h ->
                // o nome do capítulo aparece uma vez, no primeiro achado dele
                if (i == 0 || search.hits[i - 1].chapterIndex != h.chapterIndex) {
                    Text(
                        h.chapterTitle ?: "Capítulo ${h.chapterIndex + 1}", style = MaterialTheme.typography.titleSmall, color = Virgil.colors.secondaryInk,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.lg, bottom = Spacing.xs),
                    )
                }
                Text(
                    hitText(h, Virgil.colors.textPrimary, Virgil.colors.accent.copy(alpha = 0.3f)),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable { keyboard.clearFocus(); onOpen(i) }.padding(horizontal = Spacing.screen, vertical = Spacing.md),
                )
            }
        }
    }
}

private fun hitText(h: SearchHit, ink: Color, paint: Color) = buildAnnotatedString {
    append(h.snippet)
    addStyle(SpanStyle(color = ink, fontWeight = FontWeight.SemiBold, background = paint), h.matchStart, h.matchEnd.coerceAtMost(h.snippet.length))
}

/** Imagem do livro em tela cheia: pinça e arraste para examinar; toque duplo amplia e volta; um toque fecha. */
@Composable
internal fun ImageViewer(path: String, description: String?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { zoom, move, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            pan = if (scale <= 1f) Offset.Zero else pan + move
        }
        Box(
            Modifier.fillMaxSize().background(Virgil.colors.background)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { if (scale > 1f) { scale = 1f; pan = Offset.Zero } else scale = 2.5f },
                        onTap = { onClose() },
                    )
                }
                .transformable(transform),
        ) {
            FileImage(
                path = path, contentDescription = description ?: "Imagem do livro", contentScale = ContentScale.Fit, targetWidthPx = 2400,
                modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = pan.x, translationY = pan.y),
            )
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(Spacing.sm).clip(VirgilShapes.medium).background(Virgil.colors.surfaceRaised)) {
                Icon(Icons.Outlined.Close, "Fechar imagem", tint = Virgil.colors.textPrimary)
            }
        }
    }
}
