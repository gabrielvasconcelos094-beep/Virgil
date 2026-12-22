package app.virgil.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import app.virgil.core.database.dao.AnalysisDao
import app.virgil.core.database.dao.BookDao
import app.virgil.core.database.dao.ChapterAudioDao
import app.virgil.core.database.dao.HighlightDao
import app.virgil.core.database.dao.ModelDao
import app.virgil.core.database.dao.PretranslationDao
import app.virgil.core.database.dao.ProfileDao
import app.virgil.core.database.dao.ReviewDao
import app.virgil.core.database.dao.StatsDao
import app.virgil.core.database.dao.TranslationCacheDao
import app.virgil.core.database.dao.VocabularyDao
import app.virgil.core.database.entity.BookEntity
import app.virgil.core.database.entity.BookmarkEntity
import app.virgil.core.database.entity.ChapterAudioEntity
import app.virgil.core.database.entity.ChapterDifficultyEntity
import app.virgil.core.database.entity.ChapterEntity
import app.virgil.core.database.entity.DifficultyAnalysisEntity
import app.virgil.core.database.entity.HighlightEntity
import app.virgil.core.database.entity.InstalledModelEntity
import app.virgil.core.database.entity.LanguageProfileEntity
import app.virgil.core.database.entity.LookupHistoryEntity
import app.virgil.core.database.entity.PretranslationErrorEntity
import app.virgil.core.database.entity.PretranslationJobEntity
import app.virgil.core.database.entity.ReadingPositionEntity
import app.virgil.core.database.entity.ReadingSessionEntity
import app.virgil.core.database.entity.ReviewCardEntity
import app.virgil.core.database.entity.ReviewLogEntity
import app.virgil.core.database.entity.TocEntryEntity
import app.virgil.core.database.entity.TranslationCacheEntity
import app.virgil.core.database.entity.VocabularyEntity

@Database(
    version = VirgilDatabase.VERSION,
    exportSchema = true,
    entities = [
        BookEntity::class, ChapterEntity::class, TocEntryEntity::class, ReadingPositionEntity::class,
        BookmarkEntity::class, VocabularyEntity::class, LookupHistoryEntity::class, TranslationCacheEntity::class,
        ReviewCardEntity::class, ReviewLogEntity::class, ReadingSessionEntity::class, InstalledModelEntity::class,
        LanguageProfileEntity::class, DifficultyAnalysisEntity::class, ChapterDifficultyEntity::class, ChapterAudioEntity::class,
        PretranslationJobEntity::class, PretranslationErrorEntity::class,
        HighlightEntity::class,
    ],
    // v2: books.analysis_error (motivo de falha da análise de dificuldade).
    // v3: vocabulary.mark_kind (o que o leitor não sabe da palavra marcada: significado ou pronúncia).
    // v4: chapter_audio (áudios de capítulo gerados no aparelho).
    // v5: vocabulary.origin (palavra consultada x palavra passada na leitura) e translation_cache.book_id/pinned (capítulos fixados).
    // v7: pretranslation_jobs.to_block (tradução de um trecho do capítulo, não só "daqui até o fim").
    // v6: pretranslation_jobs e pretranslation_errors (estado e medições da tradução de capítulo; só tabelas novas).
    // v8: highlights (destaques e notas) e reading_sessions.pace_measured (sessões com o total de caracteres confiável).
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8)],
)
abstract class VirgilDatabase : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun vocabulary(): VocabularyDao
    abstract fun reviews(): ReviewDao
    abstract fun stats(): StatsDao
    abstract fun translationCache(): TranslationCacheDao
    abstract fun models(): ModelDao
    abstract fun profiles(): ProfileDao
    abstract fun analysis(): AnalysisDao
    abstract fun chapterAudio(): ChapterAudioDao
    abstract fun pretranslation(): PretranslationDao
    abstract fun highlights(): HighlightDao

    companion object {
        const val NAME = "virgil.db"
        /** Versão do esquema (também lida pela cópia de segurança, para recusar cópias de versões mais novas). */
        const val VERSION = 8

        @Volatile private var instance: VirgilDatabase? = null

        /** Instância única por processo (app, workers e widget compartilham o mesmo banco). */
        fun getInstance(context: Context): VirgilDatabase =
            instance ?: synchronized(this) { instance ?: build(context).also { instance = it } }

        private fun build(context: Context): VirgilDatabase =
            Room.databaseBuilder(context.applicationContext, VirgilDatabase::class.java, NAME)
                .addMigrations(*Migrations.ALL)
                // Nunca destruir dados do usuário silenciosamente: sem fallbackToDestructiveMigration.
                .build()
    }
}
