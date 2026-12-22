package app.virgil.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.virgil.core.database.entity.HighlightEntity
import kotlinx.coroutines.flow.Flow

/** Destaque com o nome do livro e do capítulo (caderno e exportação). */
data class HighlightRow(
    val id: Long,
    val book_id: Long,
    val book_title: String,
    val book_author: String?,
    val chapter_index: Int,
    val chapter_title: String?,
    val start_offset: Int,
    val end_offset: Int,
    val text: String,
    val note: String?,
    val color: String,
    val created_at: Long,
)

@Dao
interface HighlightDao {
    @Insert
    suspend fun insert(h: HighlightEntity): Long

    @Query("UPDATE highlights SET note = :note, color = :color, updated_at = :at WHERE id = :id")
    suspend fun update(id: Long, note: String?, color: String, at: Long)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM highlights WHERE book_id = :bookId ORDER BY chapter_index, start_offset")
    fun observeForBook(bookId: Long): Flow<List<HighlightEntity>>

    /** Todos os destaques (ou só os de [bookId]), dos livros abertos por último para os mais antigos e, em cada livro, na ordem do texto. */
    @Query(
        """
        SELECT h.id, h.book_id, b.title AS book_title, b.author AS book_author, h.chapter_index, c.title AS chapter_title,
               h.start_offset, h.end_offset, h.text, h.note, h.color, h.created_at
        FROM highlights h JOIN books b ON b.id = h.book_id
             LEFT JOIN chapters c ON c.book_id = h.book_id AND c.chapter_index = h.chapter_index
        WHERE (:bookId IS NULL OR h.book_id = :bookId)
        ORDER BY COALESCE(b.last_opened_at, b.added_at) DESC, h.book_id, h.chapter_index, h.start_offset
        """,
    )
    fun observeRows(bookId: Long?): Flow<List<HighlightRow>>
}
