package app.virgil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.BookEntity
import app.virgil.core.database.entity.BookmarkEntity
import app.virgil.core.database.entity.ChapterEntity
import app.virgil.core.database.entity.ReadingPositionEntity
import app.virgil.core.database.entity.TranslationCacheEntity
import app.virgil.core.database.entity.VocabularyEntity
import app.virgil.core.model.Language
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.ModelCatalog
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import app.virgil.feature.reader.ChapterPretranslator
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Apagar traduções (trecho, capítulo, livro) só mexe no cache de traduções e no pedido de tradução do capítulo.
 * Vocabulário, marcas, marcadores, posição de leitura e o arquivo do livro ficam exatamente como estavam.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TranslationDeletionTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: VirgilDatabase

    /** Tradutor sobre o cache real (Room), com a mesma chave para cada pedido. */
    private inner class RoomTranslator : Translator {
        override val status = MutableStateFlow<EngineStatus>(EngineStatus.Idle(ModelCatalog.TranslateGemma4B))
        private fun key(r: TranslationRequest) = "${r.kind}|${r.text}|${r.context}"
        override fun translate(request: TranslationRequest) = flow {
            db.translationCache().put(TranslationCacheEntity(key(request), "m", request.kind.name, request.language.tag, request.text, "pt:" + request.text, null, 1, 1, bookId = request.bookId, pinned = request.pin))
            emit(TranslationEvent.Done("pt:" + request.text, false, 1))
        }
        override fun release() {}
        override suspend fun cached(requests: List<TranslationRequest>) = db.translationCache().existing(requests.map(::key)).toSet().let { f -> requests.map { key(it) in f } }
        override suspend fun forget(requests: List<TranslationRequest>) = db.translationCache().deleteKeys(requests.map(::key))
        override suspend fun forgetBook(bookId: Long) = db.translationCache().deleteForBook(bookId)
    }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), VirgilDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    @Test fun `apagar traducoes nao toca em livro, progresso, marcadores, notas nem vocabulario`() = runBlocking {
        val file = tmp.newFile("livro.epub").also { it.writeText("conteudo do livro") }
        val id = db.books().insertImported(
            BookEntity(title = "T", author = "A", language = "en-GB", languageVariant = null, format = "EPUB", storageDir = file.parent!!, coverPath = null, contentHash = "h", fileSize = 10, publisher = null, description = null, publishedDate = null, chapterCount = 1, totalChars = 100, addedAt = 1, lastOpenedAt = null, finishedAt = null),
            listOf(ChapterEntity(0, 0, "I", "c0", 0, 100, 10)), emptyList(),
        )
        db.books().savePosition(ReadingPositionEntity(id, 0, 42, 5))
        db.books().addBookmark(BookmarkEntity(bookId = id, chapterIndex = 0, charOffset = 12, excerpt = "They talked", note = "minha nota", createdAt = 3))
        val v = db.vocabulary().recordLookup(VocabularyEntity(term = "talked", termKey = "talked", lemma = null, language = "en-GB", kind = "Word", translation = "falou", contextSentence = "They talked.", contextTranslation = null, bookId = id, chapterIndex = 0, charOffset = 12, createdAt = 1, updatedAt = 1, note = "nota da palavra"))
        db.vocabulary().setMark(v, "Pronunciation", 2)
        val vocabBefore = db.vocabulary().get(v)!!

        val doc = ChapterDoc(0, "I", listOf(Block(BlockType.Paragraph, 0, "They talked for a while."), Block(BlockType.Paragraph, 30, "Nobody came.")))
        val p = ChapterPretranslator(RoomTranslator(), CoroutineScope(Dispatchers.Default), db = db)
        p.start(id, 0, Language.EN_GB, doc)
        val end = System.currentTimeMillis() + 10_000
        while (p.state.value.running) { check(System.currentTimeMillis() < end); Thread.sleep(10) }
        assertThat(db.translationCache().observeSize().kotlinx()).isGreaterThan(0)
        assertThat(db.pretranslation().job(id, 0)).isNotNull()

        suspend fun intact() {
            assertThat(file.readText()).isEqualTo("conteudo do livro")
            assertThat(db.books().get(id)).isNotNull()
            assertThat(db.books().position(id)).isEqualTo(ReadingPositionEntity(id, 0, 42, 5))
            assertThat(db.books().observeBookmarks(id).kotlinx().single().note).isEqualTo("minha nota")
            assertThat(db.vocabulary().get(v)).isEqualTo(vocabBefore)
        }
        p.forget(id, 0, Language.EN_GB, doc, fromBlock = 1, toBlock = 1)       // um trecho
        intact()
        assertThat(p.coverage.value!!.blocks.map { it.complete }).containsExactly(true, false).inOrder()
        p.forget(id, 0, Language.EN_GB, doc)                                    // o capítulo
        intact()
        assertThat(db.translationCache().observeSize().kotlinx()).isEqualTo(0)
        assertThat(db.pretranslation().job(id, 0)).isNull()                     // sem "concluído" falso
        p.start(id, 0, Language.EN_GB, doc)
        while (p.state.value.running) Thread.sleep(10)
        p.forgetBook(id)                                                        // o livro
        intact()
        assertThat(db.translationCache().observeSize().kotlinx()).isEqualTo(0)
        assertThat(db.pretranslation().job(id, 0)).isNull()
    }

    private suspend fun <T> kotlinx.coroutines.flow.Flow<T>.kotlinx(): T = this.first()
}
