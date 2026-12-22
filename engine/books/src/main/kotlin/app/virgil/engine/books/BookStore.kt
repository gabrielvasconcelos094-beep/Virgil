package app.virgil.engine.books

import android.util.LruCache
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.BookEntity
import app.virgil.core.database.entity.BookmarkEntity
import app.virgil.core.database.entity.ChapterEntity
import app.virgil.core.database.entity.HighlightEntity
import app.virgil.core.database.entity.ReadingPositionEntity
import app.virgil.core.database.entity.ReadingSessionEntity
import app.virgil.core.database.entity.TocEntryEntity
import app.virgil.core.model.HighlightColor
import app.virgil.core.model.Language
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.BookPlace
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.internalLinks
import app.virgil.engine.books.parse.EpubParser
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Livro aberto no leitor: metadados, capítulos, sumário e última posição. */
data class OpenedBook(
    val book: BookEntity,
    val language: Language?,
    val chapters: List<ChapterEntity>,
    val toc: List<TocEntryEntity>,
    val position: ReadingPositionEntity?,
) {
    val totalChars: Long get() = book.totalChars.coerceAtLeast(1)

    fun globalProgress(chapterIndex: Int, offset: Int): Float {
        val ch = chapters.getOrNull(chapterIndex) ?: return 0f
        return ((ch.startChar + offset).toFloat() / totalChars).coerceIn(0f, 1f)
    }
}

/**
 * Acesso aos livros para o leitor e a biblioteca. Capítulos são lidos do disco sob demanda,
 * com um cache pequeno (o atual e os vizinhos) para que trocar de capítulo seja imediato.
 */
class BookStore(private val db: VirgilDatabase, private val files: BookFiles, private val clock: () -> Long = System::currentTimeMillis) {
    private val cache = LruCache<String, ChapterDoc>(4)

    suspend fun open(bookId: Long): OpenedBook? = withContext(Dispatchers.IO) {
        val book = db.books().get(bookId) ?: return@withContext null
        db.books().markOpened(bookId, clock())
        OpenedBook(book, Language.fromTag(book.language), db.books().chapters(bookId), db.books().toc(bookId), db.books().position(bookId))
    }

    suspend fun chapter(book: BookEntity, chapter: ChapterEntity): ChapterDoc = withContext(Dispatchers.IO) {
        val key = "${book.id}:${chapter.chapterIndex}"
        cache.get(key) ?: files.readChapter(book.storageDir, chapter.contentPath).also { cache.put(key, it) }
    }

    fun imageFile(book: BookEntity, relative: String) = files.resolve(book.storageDir, relative)

    suspend fun savePosition(opened: OpenedBook, chapterIndex: Int, offset: Int) = withContext(Dispatchers.IO) {
        val now = clock()
        db.books().savePosition(ReadingPositionEntity(opened.book.id, chapterIndex, offset, now))
        db.books().updateProgress(opened.book.id, opened.globalProgress(chapterIndex, offset), now)
    }

    suspend fun markFinished(bookId: Long) = withContext(Dispatchers.IO) { db.books().updateProgress(bookId, 1f, clock()) }

    fun bookmarks(bookId: Long): Flow<List<BookmarkEntity>> = db.books().observeBookmarks(bookId)

    suspend fun addBookmark(bookId: Long, chapterIndex: Int, offset: Int, excerpt: String) = withContext(Dispatchers.IO) {
        db.books().addBookmark(BookmarkEntity(bookId = bookId, chapterIndex = chapterIndex, charOffset = offset, excerpt = excerpt.take(160), note = null, createdAt = clock()))
    }

    suspend fun deleteBookmark(id: Long) = withContext(Dispatchers.IO) { db.books().deleteBookmark(id) }

    // ------------------------------------------------------------------ destaques e notas

    fun highlights(bookId: Long): Flow<List<HighlightEntity>> = db.highlights().observeForBook(bookId)

    suspend fun addHighlight(bookId: Long, chapterIndex: Int, start: Int, end: Int, text: String, color: HighlightColor): Long = withContext(Dispatchers.IO) {
        val now = clock()
        db.highlights().insert(HighlightEntity(bookId = bookId, chapterIndex = chapterIndex, startOffset = start, endOffset = end, text = text, note = null, color = color.name, createdAt = now, updatedAt = now))
    }

    suspend fun updateHighlight(id: Long, note: String?, color: HighlightColor) = withContext(Dispatchers.IO) {
        db.highlights().update(id, note?.trim()?.takeIf { it.isNotEmpty() }, color.name, clock())
    }

    suspend fun deleteHighlight(id: Long) = withContext(Dispatchers.IO) { db.highlights().delete(id) }

    // ------------------------------------------------------------------ busca e links

    /** Ocorrências de [query] no livro, capítulo a capítulo (a lista cresce enquanto a busca avança). */
    fun search(opened: OpenedBook, query: String): Flow<SearchProgress> = flow {
        val folded = BookSearch.fold(query)
        val hits = ArrayList<SearchHit>()
        if (folded.length >= BookSearch.MIN_QUERY) for ((i, ch) in opened.chapters.withIndex()) {
            // lê do disco sem passar pelo cache pequeno: a busca não expulsa os capítulos que o leitor está usando
            val doc = cache.get("${opened.book.id}:${ch.chapterIndex}") ?: runCatching { files.readChapter(opened.book.storageDir, ch.contentPath) }.getOrNull() ?: continue
            hits += BookSearch.inChapter(doc, ch.title, folded, BookSearch.MAX_HITS - hits.size)
            if (hits.size >= BookSearch.MAX_HITS) break
            emit(SearchProgress(hits.toList(), (i + 1f) / opened.chapters.size, done = false))
        }
        emit(SearchProgress(hits.toList(), 1f, done = true, limited = hits.size >= BookSearch.MAX_HITS))
    }.flowOn(Dispatchers.IO)

    /** Para onde leva um link interno tocado no capítulo [chapterIndex]; null se o destino não existe no livro. */
    suspend fun resolveLink(opened: OpenedBook, chapterIndex: Int, href: String): BookPlace? = withContext(Dispatchers.IO) {
        val dir = opened.book.storageDir
        val fragment = href.substringAfter('#', "")
        val file = href.substringBefore('#')
        val target = if (file.isEmpty()) chapterIndex else {
            val links = files.readLinks(dir) ?: run {
                val original = files.resolve(dir, "original.epub").takeIf { it.isFile } ?: return@withContext null
                runCatching { EpubParser().links(original) }.getOrNull()?.also { l -> runCatching { files.writeLinks(files.dir(dir), l) } } ?: return@withContext null
            }
            val source = links.chapterFiles.getOrNull(chapterIndex) ?: return@withContext null
            links.files[EpubParser.resolve(source.substringBeforeLast('/', ""), file)] ?: return@withContext null
        }
        val ch = opened.chapters.getOrNull(target.coerceAtMost(opened.chapters.lastIndex)) ?: return@withContext null
        val offset = if (fragment.isEmpty()) 0 else {
            val anchors = runCatching { chapter(opened.book, ch) }.getOrNull()?.anchors.orEmpty()
            anchors[fragment] ?: anchors[EpubParser.decode(fragment)] ?: if (file.isEmpty()) return@withContext null else 0
        }
        BookPlace(ch.chapterIndex, offset)
    }

    /** Texto da nota em [place]: o parágrafo da âncora e os que o seguem até a próxima âncora, um título ou um limite razoável. */
    suspend fun noteText(opened: OpenedBook, place: BookPlace): String? = withContext(Dispatchers.IO) {
        val ch = opened.chapters.getOrNull(place.chapterIndex) ?: return@withContext null
        val doc = runCatching { chapter(opened.book, ch) }.getOrNull() ?: return@withContext null
        val anchored = doc.anchors.values.toHashSet()
        val sb = StringBuilder()
        for ((n, b) in doc.blocks.drop(doc.blockIndexAt(place.offset)).withIndex()) {
            if (n > 0 && (b.start in anchored || b.type == BlockType.Heading || b.type == BlockType.Separator)) break
            if (b.text.isBlank()) continue
            if (sb.isNotEmpty()) sb.append("\n\n")
            // o número no começo da nota é o link de volta para o texto
            val back = b.internalLinks().firstOrNull { n == 0 && it.start == 0 && it.end - it.start <= 6 && it.end < b.text.length }
            sb.append(b.text.substring(back?.end ?: 0).trimStart(' ', '.', '\n', '\u00A0'))
            if (sb.length > NOTE_MAX) break
        }
        sb.toString().trim().takeIf { it.isNotEmpty() }?.let { if (it.length > NOTE_MAX) it.take(NOTE_MAX).trimEnd() + "…" else it }
    }

    /** Ritmo de leitura no idioma (caracteres por minuto) nas sessões medidas dos últimos 60 dias; null enquanto há pouco texto medido. */
    fun charsPerMinute(language: Language): Flow<Float?> = db.stats().observePace(language.tag, clock() - 60L * 86_400_000).map { p ->
        if (p.ms < PACE_MIN_MS || p.chars < PACE_MIN_CHARS) null else p.chars * 60_000f / p.ms
    }

    suspend fun recordSession(bookId: Long, startedAt: Long, activeMs: Long, charsAdvanced: Long, lookups: Int) = withContext(Dispatchers.IO) {
        if (activeMs < 10_000) return@withContext // toques acidentais não contam como leitura
        db.stats().insertSession(ReadingSessionEntity(bookId = bookId, startedAt = startedAt, endedAt = clock(), activeMs = activeMs, charsAdvanced = charsAdvanced, lookups = lookups, paceMeasured = true))
    }

    /** Remove o livro do banco (capítulos, posição, marcadores em cascata) e seus arquivos. */
    suspend fun delete(bookId: Long) = withContext(Dispatchers.IO) {
        val book = db.books().get(bookId) ?: return@withContext
        db.books().delete(bookId)
        // traduções fixadas do livro: sem o livro não servem mais (o cache geral continua sob o limite normal)
        db.translationCache().deleteForBook(bookId)
        files.delete(book.storageDir)
        // Os áudios gerados (files/audio/<livro>) ficam ao lado de files/books; as linhas do banco já caíram em cascata.
        files.root.parentFile?.let { File(it, "audio/$bookId").deleteRecursively() }
        cache.evictAll()
    }

    private companion object {
        const val NOTE_MAX = 2_000
        /** Mínimo medido para falar em ritmo: 5 minutos e umas três páginas. */
        const val PACE_MIN_MS = 5 * 60_000L
        const val PACE_MIN_CHARS = 5_000L
    }
}

/** Andamento da busca no livro: o que já se achou e quanto do livro foi percorrido. */
data class SearchProgress(val hits: List<SearchHit>, val fraction: Float, val done: Boolean, val limited: Boolean = false)
