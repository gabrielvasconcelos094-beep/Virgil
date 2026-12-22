package app.virgil.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import app.virgil.core.database.entity.ChapterAudioEntity
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Cria um banco exatamente como a versão 1 (a partir do esquema exportado) e abre com a versão atual. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MigrationTest {
    @Test fun `v1 para v2 preserva os dados e adiciona analysis_error`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/1.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL(
                "INSERT INTO books (title, author, language, language_variant, format, storage_dir, cover_path, content_hash, file_size, publisher, description, published_date, chapter_count, total_chars, added_at, last_opened_at, finished_at, progress, analysis_state) " +
                    "VALUES ('Mrs Dalloway', 'Virginia Woolf', 'en-GB', NULL, 'EPUB', 'x', NULL, 'h', 1, NULL, NULL, NULL, 1, 10, 0, NULL, NULL, 0.4, 'Failed')",
            )
            db.version = 1
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        val book = room.books().get(1)!!
        assertThat(book.title).isEqualTo("Mrs Dalloway")
        assertThat(book.progress).isEqualTo(0.4f)
        assertThat(book.analysisError).isNull()
        // Livros que falharam na versão antiga (sem motivo registrado) voltam para a fila de análise.
        assertThat(room.books().observeNeedingAnalysis(2).first()).containsExactly(1L)
        room.close()
    }

    /** Cria o banco exatamente como a versão 2 (esquema exportado) e abre com a versão atual. */
    @Test fun `v2 para v3 mantem o vocabulario e marca as palavras existentes como significado`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test-v2.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/2.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL(
                "INSERT INTO vocabulary (term, term_key, lemma, language, kind, translation, context_sentence, context_translation, book_id, chapter_index, char_offset, created_at, updated_at, lookup_count, state, note, manual) " +
                    "VALUES ('scarcely', 'scarcely', NULL, 'en-GB', 'Word', 'mal', NULL, NULL, NULL, NULL, NULL, 1, 1, 2, 'Learning', NULL, 0)",
            )
            db.version = 2
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        val row = room.vocabulary().find("en-GB", "scarcely")!!
        assertThat(row.translation).isEqualTo("mal")
        assertThat(row.lookupCount).isEqualTo(2)
        assertThat(row.markKind).isEqualTo("Meaning")                       // valor padrão da coluna nova
        assertThat(room.vocabulary().observeMarks("en-GB").first().map { it.term_key to it.mark_kind }).containsExactly("scarcely" to "Meaning")
        // marcar a pronúncia, depois "já sei": o realce some, a palavra e a história ficam
        room.vocabulary().setMark(row.id, "Pronunciation", 5)
        assertThat(room.vocabulary().observeMarks("en-GB").first().single().mark_kind).isEqualTo("Pronunciation")
        room.vocabulary().setState(row.id, "Known", 6)
        assertThat(room.vocabulary().observeMarks("en-GB").first()).isEmpty()
        assertThat(room.vocabulary().get(row.id)!!.lookupCount).isEqualTo(2)
        // marcar de novo uma palavra conhecida a traz de volta
        room.vocabulary().setMark(row.id, "Meaning", 7)
        assertThat(room.vocabulary().observeMarks("en-GB").first()).hasSize(1)
        room.close()
    }

    /** Banco v3 (esquema exportado) → v4: livros e posição intactos; a tabela de áudios nasce vazia e respeita as regras de exclusão. */
    @Test fun `v3 para v4 cria chapter_audio, apagar audio preserva o capitulo e apagar o livro leva os audios`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test-v3.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/3.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL(
                "INSERT INTO books (title, author, language, language_variant, format, storage_dir, cover_path, content_hash, file_size, publisher, description, published_date, chapter_count, total_chars, added_at, last_opened_at, finished_at, progress, analysis_state, analysis_error) " +
                    "VALUES ('Candide', 'Voltaire', 'fr', NULL, 'EPUB', 'x', NULL, 'h', 1, NULL, NULL, NULL, 2, 10, 0, NULL, NULL, 0.1, 'Done', NULL)",
            )
            db.execSQL("INSERT INTO chapters (book_id, chapter_index, title, content_path, start_char, char_count, word_count) VALUES (1, 0, 'Chapitre premier', 'c0', 0, 5, 1)")
            db.version = 3
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        assertThat(room.books().get(1)!!.title).isEqualTo("Candide")
        assertThat(room.chapterAudio().observeLibrary().first()).isEmpty()
        val a = ChapterAudioEntity(bookId = 1, chapterIndex = 0, engine = "mms", voiceId = "voz-mms-fr", language = "fr", filePath = "1/0-mms.wav", sizeBytes = 1000, durationMs = 5000, createdAt = 1)
        val id = room.chapterAudio().upsert(a)
        room.chapterAudio().upsert(a.copy(id = 0, engine = "system", voiceId = "x-fr", filePath = "1/0-system.wav", sizeBytes = 500))
        val lib = room.chapterAudio().observeLibrary().first()
        assertThat(lib.map { it.engine }).containsExactly("mms", "system")
        assertThat(lib.first().chapterTitle).isEqualTo("Chapitre premier")
        assertThat(room.chapterAudio().observeTotalBytes().first()).isEqualTo(1500)
        room.chapterAudio().delete(id)
        assertThat(room.chapterAudio().find(1, 0, "mms")).isNull()
        assertThat(room.books().chapters(1)).hasSize(1)                       // o capítulo (texto) continua
        room.books().delete(1)
        assertThat(room.chapterAudio().observeLibrary().first()).isEmpty()    // o livro leva os áudios em cascata
        room.close()
    }
    @Test fun `v4 para v5 mantem vocabulario e cache e acrescenta origem, livro e fixado`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test-v4.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/4.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL(
                "INSERT INTO vocabulary (term, term_key, lemma, language, kind, translation, context_sentence, context_translation, book_id, chapter_index, char_offset, created_at, updated_at, lookup_count, state, note, manual, mark_kind) " +
                    "VALUES ('bright', 'bright', NULL, 'en-GB', 'Word', 'brilhante', NULL, NULL, NULL, NULL, NULL, 1, 1, 2, 'Learning', NULL, 0, 'Meaning')",
            )
            db.execSQL("INSERT INTO vocabulary (term, term_key, lemma, language, kind, translation, context_sentence, context_translation, book_id, chapter_index, char_offset, created_at, updated_at, lookup_count, state, note, manual, mark_kind) VALUES ('house', 'house', NULL, 'en-GB', 'Word', 'casa', NULL, NULL, NULL, NULL, NULL, 1, 1, 1, 'Known', NULL, 0, 'Meaning')")
            db.execSQL("INSERT INTO translation_cache (cache_key, model_id, kind, language, source_text, result, secondary_result, created_at, last_used_at, hit_count) VALUES ('k1', 'm', 'Word', 'en-GB', 'bright', 'brilhante', NULL, 1, 1, 3)")
            db.version = 4
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        // o que já existia continua igual e ganha os valores padrão
        val v = room.vocabulary().find("en-GB", "bright")!!
        assertThat(v.translation).isEqualTo("brilhante")
        assertThat(v.state).isEqualTo("Learning")
        assertThat(v.origin).isEqualTo("Tap")
        assertThat(room.vocabulary().find("en-GB", "house")!!.origin).isEqualTo("Tap")
        val c = room.translationCache().get("k1")!!
        assertThat(c.result).isEqualTo("brilhante")
        assertThat(c.hitCount).isEqualTo(3)
        assertThat(c.pinned).isFalse()
        assertThat(c.bookId).isNull()
        assertThat(room.vocabulary().observeCount().first()).isEqualTo(2)
        room.close()
    }
    @Test fun `v5 para v6 mantem tudo e acrescenta tarefas de traducao de capitulo`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test-v5.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/5.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO vocabulary (term, term_key, lemma, language, kind, translation, context_sentence, context_translation, book_id, chapter_index, char_offset, created_at, updated_at, lookup_count, state, note, manual, mark_kind, origin) VALUES ('bright', 'bright', NULL, 'en-GB', 'Word', 'brilhante', NULL, NULL, NULL, NULL, NULL, 1, 1, 2, 'Learning', NULL, 0, 'Meaning', 'Tap')")
            db.execSQL("INSERT INTO translation_cache (cache_key, model_id, kind, language, source_text, result, secondary_result, created_at, last_used_at, hit_count, book_id, pinned) VALUES ('k1', 'm', 'Word', 'en-GB', 'bright', 'brilhante', NULL, 1, 1, 3, NULL, 1)")
            db.version = 5
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        assertThat(room.vocabulary().find("en-GB", "bright")!!.translation).isEqualTo("brilhante")
        assertThat(room.translationCache().get("k1")!!.pinned).isTrue()
        // as tabelas novas existem e funcionam, com valores padrão nas medições
        assertThat(room.pretranslation().job(1, 0)).isNull()
        room.close()
    }

    @Test fun `v6 para v7 mantem as tarefas e acrescenta to_block (nulo = ate o fim do capitulo)`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test-v6.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/6.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO pretranslation_jobs (book_id, chapter_index, language, from_block, state, manual_pause, total_items, done_items, error_items, created_at, updated_at, inference_ms, inferred_items, thermal_pauses, battery_pauses, peak_thermal, battery_start, battery_end, peak_rss_kb) VALUES (7, 3, 'en-GB', 2, 'Finished', 0, 40, 40, 0, 1, 1, 100, 10, 0, 0, 0, -1, -1, 0)")
            db.version = 6
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        val j = room.pretranslation().job(7, 3)!!
        assertThat(j.fromBlock).isEqualTo(2)
        assertThat(j.state).isEqualTo("Finished")
        assertThat(j.doneItems).isEqualTo(40)
        assertThat(j.toBlock).isNull()
        room.close()
    }

    /** Banco exatamente como o da 1.4.0 (versão 7), com livro, sessão e marcador: nada se perde e a tabela de destaques funciona. */
    @Test fun `v7 para v8 preserva os dados e cria os destaques`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test-v7.db"
        ctx.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/app.virgil.core.database.VirgilDatabase/7.json").readText()).jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            schema["entities"]!!.jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                db.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> db.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL(
                "INSERT INTO books (title, author, language, language_variant, format, storage_dir, cover_path, content_hash, file_size, publisher, description, published_date, chapter_count, total_chars, added_at, last_opened_at, finished_at, progress, analysis_state) " +
                    "VALUES ('Niebla', 'Unamuno', 'es-ES', NULL, 'EPUB', 'x', NULL, 'h', 1, NULL, NULL, NULL, 1, 10, 0, NULL, NULL, 0.4, 'Done')",
            )
            db.execSQL("INSERT INTO reading_sessions (book_id, started_at, ended_at, active_ms, chars_advanced, lookups) VALUES (1, 5, 9, 600000, 777, 3)")
            db.execSQL("INSERT INTO bookmarks (book_id, chapter_index, char_offset, excerpt, note, created_at) VALUES (1, 0, 4, 'trecho', NULL, 5)")
            db.version = 7
        }
        val room = Room.databaseBuilder(ctx, VirgilDatabase::class.java, name).allowMainThreadQueries().build()
        assertThat(room.books().get(1)!!.title).isEqualTo("Niebla")
        assertThat(room.books().observeBookmarks(1).first().single().excerpt).isEqualTo("trecho")
        assertThat(room.stats().observeTotalReadingMs().first()).isEqualTo(600_000)            // o tempo lido continua contando
        assertThat(room.stats().observePace("es-ES", 0).first().chars).isEqualTo(0)             // mas não entra no ritmo
        val id = room.highlights().insert(app.virgil.core.database.entity.HighlightEntity(bookId = 1, chapterIndex = 0, startOffset = 0, endOffset = 5, text = "abcde", note = null, color = "Blue", createdAt = 1, updatedAt = 1))
        room.highlights().update(id, "nota", "Rose", 2)
        assertThat(room.highlights().observeForBook(1).first().single().note).isEqualTo("nota")
        room.close()
    }
}
