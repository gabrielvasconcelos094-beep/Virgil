package app.virgil.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.data.termKey
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.model.Language
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.analysis.FrequencyList
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.readable
import app.virgil.engine.dictionary.DictionaryHit
import app.virgil.engine.dictionary.EntryAnalyzer

/** Palavra do capítulo que o leitor provavelmente não conhece. */
data class ChapterWord(
    val term: String,
    val key: String,
    /** Quantas vezes aparece no capítulo. */
    val count: Int,
    /** Posição na lista de frequência do idioma; null = fora das 50 mil formas mais comuns. */
    val rank: Int?,
    /** Primeira ocorrência (offset do capítulo) e a frase dela. */
    val offset: Int,
    val sentence: String,
    /** Tradução tirada do dicionário importado; null = sem verbete (nada é inventado). */
    val gloss: String? = null,
    val saved: Boolean = false,
)

sealed interface ChapterWordsUi {
    data object Loading : ChapterWordsUi
    data class Ready(val chapterIndex: Int, val words: List<ChapterWord>, val hasDictionary: Boolean, val rareOnly: Boolean = false) : ChapterWordsUi
}

internal object ChapterVocabulary {
    /** As formas mais comuns do idioma não entram na lista: quem lê um livro já as viu. */
    const val COMMON = 3_000
    /** Corte de "Só as raras", para quem já lê com folga no idioma. */
    const val RARE = 12_000
    const val LIMIT = 40

    /**
     * Candidatas do capítulo, das mais úteis para as menos: primeiro as que se repetem no capítulo, depois as mais frequentes no idioma.
     * Ficam de fora números, palavras curtas, as muito comuns e os nomes próprios.
     */
    fun candidates(doc: ChapterDoc, language: Language, seg: TextSegmenter, freq: FrequencyList, beyond: Int = COMMON): List<ChapterWord> {
        class Acc(val term: String, val offset: Int, val sentence: String, var count: Int, var lower: Boolean)
        val found = LinkedHashMap<String, Acc>()
        for (b in doc.blocks) {
            if (b.type == BlockType.Image || b.type == BlockType.Separator || b.type == BlockType.Heading || b.text.isBlank()) continue
            val text = b.readable
            for (s in seg.sentences(text)) {
                val sentence = text.substring(s.first, s.last + 1)
                for (w in seg.words(sentence)) {
                    val token = sentence.substring(w.first, w.last + 1)
                    if (token.any { it.isDigit() } || token.count { it.isLetter() } < 3) continue
                    val key = termKey(token)
                    if (key.isEmpty()) continue
                    val lower = token.first { it.isLetter() }.isLowerCase()
                    val acc = found.getOrPut(key) { Acc(token, b.start + s.first + w.first, sentence.trim(), 0, false) }
                    acc.count++
                    acc.lower = acc.lower || lower
                }
            }
        }
        return found.mapNotNull { (key, a) ->
            val rank = freq.rank(key)
            if (rank != null && rank <= beyond) return@mapNotNull null
            // só aparece com maiúscula: é nome próprio (no alemão todo substantivo tem maiúscula; ali vale estar na lista de frequência)
            if (!a.lower && (language != Language.DE || rank == null)) return@mapNotNull null
            ChapterWord(a.term, key, a.count, rank, a.offset, a.sentence)
        }.sortedWith(compareByDescending<ChapterWord> { it.count.coerceAtMost(5) }.thenBy { it.rank ?: Int.MAX_VALUE }.thenBy { it.offset })
    }

    /** Até três traduções do primeiro verbete, como estão no dicionário. */
    fun gloss(hits: List<DictionaryHit>): String? {
        for (h in hits) {
            val d = EntryAnalyzer.analyze(h.body, h.translating, h.targetKnown) ?: continue
            return d.full.glosses.map { it.text }.distinct().take(3).joinToString(", ").takeIf { it.isNotBlank() } ?: continue
        }
        return null
    }
}

/** Folha "Palavras do capítulo": para dar uma olhada antes de ler. Tocar leva à palavra no texto. */
@Composable
internal fun ChapterWordsSheet(vm: ReaderViewModel, state: ReaderUiState, onJump: (Int) -> Unit) {
    val ui by vm.chapterWords.collectAsStateWithLifecycle()
    LaunchedEffect(state.chapterIndex, state.doc) { vm.loadChapterWords() }
    Column(Modifier.fillMaxWidth().height(620.dp).navigationBarsPadding()) {
        Text("Palavras do capítulo", style = MaterialTheme.typography.titleLarge, color = Virgil.colors.textPrimary, modifier = Modifier.padding(horizontal = Spacing.screen))
        when (val u = ui) {
            is ChapterWordsUi.Loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Virgil.colors.secondary, strokeWidth = 2.dp)
            }
            is ChapterWordsUi.Ready -> {
                Text(
                    when {
                        u.words.isEmpty() -> if (u.rareOnly) "Nenhuma palavra rara que você ainda não conheça neste capítulo." else "Nenhuma palavra incomum que você ainda não conheça neste capítulo."
                        u.hasDictionary -> "As menos comuns que você ainda não marcou como conhecidas. Toque para ver no texto."
                        else -> "As menos comuns que você ainda não marcou como conhecidas. Importe um dicionário em Configurações para ver as traduções aqui."
                    },
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
                )
                app.virgil.core.designsystem.component.ChipRow {
                    app.virgil.core.designsystem.component.QuietChip("Menos comuns", !u.rareOnly) { vm.loadChapterWords(rareOnly = false) }
                    app.virgil.core.designsystem.component.QuietChip("Só as raras", u.rareOnly) { vm.loadChapterWords(rareOnly = true) }
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(u.words, key = { it.key }) { w ->
                        Row(
                            Modifier.fillMaxWidth().clickable(onClickLabel = "Ver no texto") { onJump(w.offset) }.padding(start = Spacing.screen, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(w.term, style = MaterialTheme.typography.titleMedium.copy(fontFamily = VirgilFonts.Literata), color = Virgil.colors.textPrimary)
                                    if (w.count > 1) Text("${w.count} vezes", style = MaterialTheme.typography.labelSmall, color = Virgil.colors.secondaryInk, modifier = Modifier.padding(start = Spacing.sm))
                                }
                                Text(
                                    w.gloss ?: w.sentence, style = if (w.gloss != null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall.copy(fontFamily = VirgilFonts.Literata),
                                    color = Virgil.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            // sem tradução não há o que guardar: abre-se a palavra no texto e guarda-se pelo cartão
                            if (w.saved) Icon(Icons.Outlined.BookmarkAdded, "${w.term} já está no vocabulário", tint = Virgil.colors.primary, modifier = Modifier.padding(12.dp))
                            else if (w.gloss != null) IconButton(onClick = { vm.saveChapterWord(w) }) { Icon(Icons.Outlined.BookmarkAdd, "Guardar ${w.term}", tint = Virgil.colors.textSecondary) }
                            IconButton(onClick = { vm.knowChapterWord(w) }) { Icon(Icons.Outlined.Check, "Já conheço ${w.term}", tint = Virgil.colors.textSecondary) }
                        }
                    }
                }
            }
        }
    }
}
