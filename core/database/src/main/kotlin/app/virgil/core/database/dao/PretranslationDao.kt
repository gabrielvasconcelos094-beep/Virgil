package app.virgil.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import app.virgil.core.database.entity.PretranslationErrorEntity
import app.virgil.core.database.entity.PretranslationJobEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PretranslationDao {
    @Query("SELECT * FROM pretranslation_jobs WHERE book_id = :bookId AND chapter_index = :chapterIndex")
    suspend fun job(bookId: Long, chapterIndex: Int): PretranslationJobEntity?

    @Query("SELECT * FROM pretranslation_jobs WHERE id = :id")
    suspend fun get(id: Long): PretranslationJobEntity?

    /** Um registro por capítulo: pedir de novo substitui o anterior (e apaga os erros dele em cascata). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(job: PretranslationJobEntity): Long

    @Update
    suspend fun update(job: PretranslationJobEntity)

    /** Tarefas que ficaram em andamento ou pausadas (por exemplo, o app foi encerrado): o leitor decide se continua. */
    @Query("SELECT * FROM pretranslation_jobs WHERE state IN ('Running', 'Paused') ORDER BY updated_at DESC")
    fun observeUnfinished(): Flow<List<PretranslationJobEntity>>

    @Query("SELECT * FROM pretranslation_errors WHERE job_id = :jobId ORDER BY block_index")
    suspend fun errors(jobId: Long): List<PretranslationErrorEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putError(error: PretranslationErrorEntity)

    @Query("DELETE FROM pretranslation_errors WHERE job_id = :jobId")
    suspend fun clearErrors(jobId: Long)

    /** Esquece o pedido de um capítulo (os erros dele saem em cascata). Usado ao apagar traduções: a tela passa a mostrar só o que está no cache. */
    @Query("DELETE FROM pretranslation_jobs WHERE book_id = :bookId AND chapter_index = :chapterIndex")
    suspend fun deleteForChapter(bookId: Long, chapterIndex: Int)

    @Query("DELETE FROM pretranslation_jobs WHERE book_id = :bookId")
    suspend fun deleteForBook(bookId: Long)

    @Query("DELETE FROM pretranslation_jobs WHERE id = :id")
    suspend fun delete(id: Long)
}
