package app.virgil.feature.reader

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.engine.dictionary.DictionaryHit
import app.virgil.engine.dictionary.DictionarySource
import app.virgil.engine.dictionary.RichText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Verbetes dos dicionários importados, mostrados antes (ou sem) a tradução do modelo. */
@Composable
internal fun DictionaryBlock(
    hits: List<DictionaryHit>,
    onOpenEntry: (dictionaryId: String, position: Long) -> Unit,
    images: DictionarySource? = null,
) {
    if (hits.isEmpty()) return
    Column {
        hits.take(MAX_HITS).forEachIndexed { i, hit ->
            if (i > 0) Spacer(Modifier.height(Spacing.md))
            val label = buildString {
                append(hit.dictionaryTitle.substringBefore(" / "))
                if (hit.lemma != null) append(" · forma de “${hit.lemma}”")
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = Virgil.colors.textSecondary)
            if (hit.approximate) {
                Text(
                    "forma base provável (deduzida, não consta no dicionário)",
                    style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary, fontStyle = FontStyle.Italic,
                )
            }
            val linkColor = Virgil.colors.accentInk
            val gloss = Virgil.colors.primary
            val density = LocalDensity.current
            val built = remember(hit, linkColor, gloss, density) { styled(hit, linkColor, gloss, density, onOpenEntry) }
            val inline = remember(built, images) {
                built.images.mapValues { (_, spec) ->
                    InlineTextContent(Placeholder(spec.width, spec.height, PlaceholderVerticalAlign.TextCenter)) {
                        DictionaryImageView(images, hit.dictionaryId, spec.imageId, Modifier.fillMaxSize())
                    }
                }
            }
            // as figuras grandes ficam entre trechos de texto (a altura de linha fixa não deixaria o texto abrir espaço para elas)
            var from = 0
            val parts = built.blocks.map { b -> (from to b.at).also { from = b.at } } + (from to built.text.length)
            parts.forEachIndexed { k, (a, z) ->
                var s0 = a; var e0 = z
                while (s0 < e0 && built.text.text[s0] == '\n') s0++
                while (e0 > s0 && built.text.text[e0 - 1] == '\n') e0--
                if (e0 > s0) {
                    Text(
                        built.text.subSequence(s0, e0), style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary, inlineContent = inline,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                built.blocks.getOrNull(k)?.let { b ->
                    DictionaryImageView(
                        images, hit.dictionaryId, b.imageId,
                        Modifier.padding(vertical = Spacing.xs).size(b.width.dp, b.height.dp),
                    )
                }
            }
        }
        if (hits.size > MAX_HITS) {
            Text("+${hits.size - MAX_HITS} verbetes", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
        }
    }
}

private const val MAX_HITS = 3

/** Imagens até esta altura (px) são glifos de linha (ex.: símbolos de pronúncia); acima disso são figuras em bloco. */
internal const val INLINE_IMAGE_MAX_PX = 48

internal class ImagePlaceholder(val imageId: Int, val width: TextUnit, val height: TextUnit)

/** Figura em bloco: [at] é a posição no texto onde ela entra; [width]/[height] em dp. */
internal class BlockImage(val at: Int, val imageId: Int, val width: Float, val height: Float)

internal class StyledEntry(val text: AnnotatedString, val images: Map<String, ImagePlaceholder>, val blocks: List<BlockImage>)

/** Altura que o glifo ocupa na linha, em múltiplos do corpo do texto. */
private const val INLINE_HEIGHT_EM = 1.25f
private const val BLOCK_MAX_WIDTH_DP = 280f
private const val BLOCK_MAX_HEIGHT_DP = 180f

internal fun styled(hit: DictionaryHit, linkColor: Color, glossColor: Color, density: Density, onOpen: (String, Long) -> Unit): StyledEntry {
    val rt = hit.body
    val links = rt.spans.filter { it.style == RichText.Style.Link && it.target != null }.sortedBy { it.start }
    val imageAt = rt.images.associateBy { it.start }
    val placeholders = LinkedHashMap<String, ImagePlaceholder>()
    val blocks = ArrayList<BlockImage>()
    val mapped = IntArray(rt.text.length + 1)
    val text = buildAnnotatedString {
        for (i in rt.text.indices) {
            mapped[i] = length
            val img = imageAt[i]?.takeIf { it.width > 0 && it.height > 0 }
            if (img == null) {
                // imagem sem dimensões conhecidas: o marcador não entra no texto
                if (rt.text[i] != RichText.IMAGE_CHAR) append(rt.text[i])
                continue
            }
            val id = "img-${img.target}-$i"
            val block = img.height > INLINE_IMAGE_MAX_PX
            if (block) {
                // figura: escala para caber no cartão; entra como elemento próprio, entre dois trechos de texto
                val k = minOf(1f, BLOCK_MAX_WIDTH_DP / img.width, BLOCK_MAX_HEIGHT_DP / img.height)
                blocks += BlockImage(length, img.target!!.toInt(), img.width * k, img.height * k)
            } else {
                // glifo: acompanha a linha de texto (largura proporcional à altura)
                val w = INLINE_HEIGHT_EM * img.width / img.height
                placeholders[id] = ImagePlaceholder(img.target!!.toInt(), TextUnit(w, TextUnitType.Em), TextUnit(INLINE_HEIGHT_EM, TextUnitType.Em))
                appendInlineContent(id, "símbolo do verbete")
            }
        }
        mapped[rt.text.length] = length
        for (sp in rt.spans) {
            val s = mapped[sp.start]; val e = mapped[sp.end]
            if (e <= s) continue
            when (sp.style) {
                RichText.Style.Bold -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), s, e)
                RichText.Style.Italic -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), s, e)
                // as traduções que o dicionário marca (lang="…") ganham a cor principal: é o que o olho procura
                RichText.Style.Lang -> addStyle(SpanStyle(color = glossColor, fontWeight = FontWeight.Medium), s, e)
                RichText.Style.Link, RichText.Style.Image -> Unit
            }
        }
        for (l in links) {
            addLink(
                LinkAnnotation.Clickable(
                    tag = "dict-${l.target}",
                    styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                ) { onOpen(hit.dictionaryId, l.target!!) },
                mapped[l.start], mapped[l.end],
            )
        }
    }
    return StyledEntry(text, placeholders, blocks)
}

/** Cache de bitmaps já decodificados; as figuras são pequenas, 6 MB bastam para o cartão e a navegação entre verbetes. */
private object DictionaryBitmaps : LruCache<String, ImageBitmap>(6 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** Cor do papel: as imagens dos dicionários são feitas para fundo branco; sobre o modo escuro ficam num suporte claro. */
private val PaperBacking = Color(0xFFFBF8F1)

/** Imagem de um verbete. Decodifica fora da thread principal, com amostragem reduzida, e guarda no cache. */
@Composable
internal fun DictionaryImageView(source: DictionarySource?, dictionaryId: String, imageId: Int, modifier: Modifier = Modifier) {
    val key = "$dictionaryId/$imageId"
    val bitmap by produceState(DictionaryBitmaps.get(key), key, source) {
        if (value == null && source != null) {
            value = withContext(Dispatchers.Default) {
                val img = source.image(dictionaryId, imageId) ?: return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(img.data, 0, img.data.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 640 && bounds.outHeight / (sample * 2) >= 360) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(img.data, 0, img.data.size, opts)?.asImageBitmap()?.also { DictionaryBitmaps.put(key, it) }
            }
        }
    }
    val b = bitmap
    if (b != null) {
        Image(b, contentDescription = null, modifier = modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).background(PaperBacking), contentScale = ContentScale.Fit)
    } else {
        Spacer(modifier.background(Virgil.colors.divider.copy(alpha = 0.4f)))
    }
}

/** Tradução gravada no vocabulário: a da IA quando existe; senão, o resumo do verbete do dicionário importado (nunca inventada). */
internal fun savedTranslation(l: LookupUi): String? {
    (l.translation as? TranslationUi.Ready)?.let { return it.text }
    val hit = l.dictionary.firstOrNull { !it.approximate } ?: l.dictionary.firstOrNull() ?: return null
    // Dicionários que marcam as traduções (lang="pt") dão fichas mais limpas: só as traduções, sem pronúncia nem rótulos.
    val glosses = hit.body.spans.filter { it.style == RichText.Style.Lang }.map { hit.body.plain(it.start, it.end) }.filter { it.isNotEmpty() }.distinct()
    if (glosses.isNotEmpty()) return glosses.take(6).joinToString("; ").take(240)
    val body = hit.body.plain().removePrefix(hit.headword).trim().replace('\n', ' ')
    return body.take(240).takeIf { it.isNotBlank() }
}
