package app.virgil.feature.library

import app.virgil.core.model.AnalysisState
import app.virgil.core.model.Book
import app.virgil.core.model.BookFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinueReadingTest {
    private fun book(id: Long, opened: Long?, finished: Long? = null) = Book(
        id = id, title = "L$id", author = null, language = null, languageVariant = null, format = BookFormat.EPUB, coverPath = null,
        chapterCount = 1, totalChars = 100, addedAt = 1, lastOpenedAt = opened, progress = 0.3f, finishedAt = finished,
        difficulty = null, analysisState = AnalysisState.values().first(),
    )

    @Test fun destacaOUltimoAbertoQueNaoFoiTerminado() {
        val books = listOf(book(1, opened = 10), book(2, opened = 30, finished = 31), book(3, opened = 20), book(4, opened = null))
        assertEquals(3L, continueReading(books)?.id)
    }

    @Test fun semLivroAbertoNaoHaDestaque() {
        assertNull(continueReading(listOf(book(1, opened = null), book(2, opened = null))))
        assertNull(continueReading(listOf(book(1, opened = 5, finished = 6))))
    }
}
