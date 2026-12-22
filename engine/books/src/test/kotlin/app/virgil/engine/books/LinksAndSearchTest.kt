package app.virgil.engine.books

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.model.BookFormat
import app.virgil.core.model.HighlightColor
import app.virgil.core.model.Language
import app.virgil.engine.books.importer.BookImporter
import app.virgil.engine.books.importer.ImportOutcome
import app.virgil.engine.books.importer.StagedFile
import app.virgil.engine.books.model.BookPlace
import app.virgil.engine.books.model.internalLinks
import app.virgil.engine.books.model.linkAt
import app.virgil.engine.books.model.textWithoutNoteMarks
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinksAndSearchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), VirgilDatabase::class.java).allowMainThreadQueries().build()
    private var now = 1_000L

    @After fun close() = db.close()

    private suspend fun open(): Triple<BookStore, OpenedBook, BookFiles> {
        val files = BookFiles(tmp.newFolder("books"))
        val f = tmp.newFile(); EpubFixtures.epub3(f)
        val r = BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(f, "x.epub", "h", BookFormat.EPUB)) as ImportOutcome.Imported
        val store = BookStore(db, files) { now }
        return Triple(store, store.open(r.bookId)!!, files)
    }

    @Test fun `chamada de nota abre o texto da nota em outro arquivo do livro`() = runTest {
        val (store, book, _) = open()
        val doc = store.chapter(book.book, book.chapters[0])
        val block = doc.blocks[1]
        assertThat(block.text).endsWith("herself.1")
        val link = block.internalLinks().single()
        assertThat(link.note).isTrue()
        // toque no algarismo e ao lado dele, no ponto final; na palavra "herself" continua sendo consulta de palavra
        assertThat(block.linkAt(block.text.length - 1)).isEqualTo(link)
        assertThat(block.linkAt(block.text.length - 2)).isEqualTo(link)
        assertThat(block.linkAt(block.text.indexOf("herself") + 6)).isNull()
        val place = store.resolveLink(book, 0, link.href)!!
        assertThat(book.chapters[place.chapterIndex].chapterIndex).isEqualTo(2)   // notes.xhtml (linear="no") vai para o fim
        assertThat(store.noteText(book, place)).isEqualTo("A note.")
        assertThat(store.resolveLink(book, 0, "inexistente.xhtml#n1")).isNull()
        assertThat(store.resolveLink(book, 0, "#nao-existe")).isNull()
        assertThat(store.resolveLink(book, 0, "#scene2")).isEqualTo(BookPlace(0, doc.anchors.getValue("scene2")))
    }

    @Test fun `livro importado antes do mapa de links o refaz a partir do original`() = runTest {
        val (store, book, files) = open()
        val map = File(files.dir(book.book.storageDir), BookFiles.LINKS)
        val written = map.readText()
        assertThat(map.delete()).isTrue()
        val place = store.resolveLink(book, 0, "notes.xhtml#n1")!!
        assertThat(store.noteText(book, place)).isEqualTo("A note.")
        assertThat(map.readText()).isEqualTo(written)          // igual ao da importação: mesmas páginas puladas, mesma numeração
    }

    @Test fun `texto sem as chamadas de nota`() = runTest {
        val (store, book, _) = open()
        val block = store.chapter(book.book, book.chapters[0]).blocks[1]
        assertThat(block.textWithoutNoteMarks()).isEqualTo("Mrs. Dalloway said she would buy the flowers herself.")
        val at = block.text.indexOf("flowers")
        assertThat(block.textWithoutNoteMarks(at, at + 7)).isEqualTo("flowers")
    }

    @Test fun `busca ignora acento caixa aspas e ligaduras e devolve a posicao certa`() {
        val raw = "« Où est l’Œuvre du cœur ? » dit Élise — ça va, fu\u00ADgitif."
        val doc = app.virgil.engine.books.model.ChapterDoc(3, null, listOf(app.virgil.engine.books.model.Block(app.virgil.engine.books.model.BlockType.Paragraph, 100, raw)))
        fun find(q: String) = BookSearch.inChapter(doc, "T", BookSearch.fold(q)).map { raw.substring(it.start - 100, it.end - 100) }
        assertThat(find("ou est")).containsExactly("Où est")
        assertThat(find("L'OEUVRE")).containsExactly("l’Œuvre")
        assertThat(find("coeur")).containsExactly("cœur")
        assertThat(find("elise")).containsExactly("Élise")
        assertThat(find("Ça")).containsExactly("ça")
        assertThat(find("fugitif")).containsExactly("fu\u00ADgitif")
        assertThat(find("x")).isEmpty()
        val hit = BookSearch.inChapter(doc, "T", BookSearch.fold("cœur")).single()
        assertThat(hit.snippet.substring(hit.matchStart, hit.matchEnd)).isEqualTo("cœur")
    }

    @Test fun `trecho longo mostra o achado inteiro entre palavras`() {
        val raw = "palavra ".repeat(40) + "agulha " + "outra ".repeat(40)
        val doc = app.virgil.engine.books.model.ChapterDoc(0, null, listOf(app.virgil.engine.books.model.Block(app.virgil.engine.books.model.BlockType.Paragraph, 0, raw)))
        val hit = BookSearch.inChapter(doc, null, "agulha").single()
        assertThat(hit.snippet.substring(hit.matchStart, hit.matchEnd)).isEqualTo("agulha")
        assertThat(hit.snippet).startsWith("…palavra ")
        assertThat(hit.snippet).endsWith(" outra…")
    }

    @Test fun `busca percorre o livro inteiro e diz quando terminou`() = runTest {
        val (store, book, _) = open()
        val steps = store.search(book, "strikes").toList()
        assertThat(steps.last().done).isTrue()
        val hit = steps.last().hits.single()
        val text = store.chapter(book.book, book.chapters[hit.chapterIndex]).blocks.first { it.start <= hit.start && hit.start < it.start + it.text.length }.text
        assertThat(text).isEqualTo("Big Ben strikes.")
        assertThat(store.search(book, "a").toList().last().hits).isEmpty()        // uma letra só não busca
    }

    @Test fun `destaque guarda nota e cor e some com o livro`() = runTest {
        val (store, book, _) = open()
        val id = store.addHighlight(book.book.id, 0, 10, 20, "passagem", HighlightColor.Blue)
        store.updateHighlight(id, "  minha nota ", HighlightColor.Lilac)
        val h = store.highlights(book.book.id).first().single()
        assertThat(h.note).isEqualTo("minha nota")
        assertThat(h.color).isEqualTo("Lilac")
        val row = db.highlights().observeRows(null).first().single()
        assertThat(row.book_title).isEqualTo("Mrs Dalloway")
        store.updateHighlight(id, " ", HighlightColor.Rose)
        assertThat(store.highlights(book.book.id).first().single().note).isNull()
        store.delete(book.book.id)
        assertThat(db.highlights().observeRows(null).first()).isEmpty()
    }

    @Test fun `ritmo so aparece com texto medido suficiente e ignora sessoes antigas`() = runTest {
        val (store, book, _) = open()
        now = 10_000_000L
        db.books().setLanguage(book.book.id, "en-GB", null)
        // sessão antiga, com a posição do livro somada ao total: não conta
        db.stats().insertSession(app.virgil.core.database.entity.ReadingSessionEntity(bookId = book.book.id, startedAt = now, endedAt = now, activeMs = 600_000, charsAdvanced = 900_000, lookups = 0))
        assertThat(store.charsPerMinute(Language.EN_GB).first()).isNull()
        store.recordSession(book.book.id, now, 240_000, 4_000, 0)
        assertThat(store.charsPerMinute(Language.EN_GB).first()).isNull()
        store.recordSession(book.book.id, now, 360_000, 6_000, 0)
        assertThat(store.charsPerMinute(Language.EN_GB).first()).isWithin(0.1f).of(1_000f)
        assertThat(store.charsPerMinute(Language.FR).first()).isNull()
    }
}
