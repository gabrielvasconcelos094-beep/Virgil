package app.virgil.engine.dictionary

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.virgil.core.model.Language
import app.virgil.engine.dictionary.mobi.MobiEntry
import java.io.File
import java.text.Normalizer
import java.util.Locale

/** Normalização usada nas chaves de busca: NFC + minúsculas (sem remover acentos: "pôr" ≠ "por"). */
internal fun dictKey(s: String): String = Normalizer.normalize(s.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

internal class EntryRow(val id: Long, val headword: String, val start: Long, val html: String)

/** Um dicionário = um arquivo SQLite (remover o dicionário é apagar o arquivo). */
internal class DictionaryStore private constructor(val file: File, private val db: SQLiteDatabase) {
    val id: String get() = file.nameWithoutExtension

    fun close() = db.close()

    private fun meta(key: String): String? =
        db.rawQuery("SELECT value FROM meta WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun readMeta(): DictionaryMeta {
        val src = meta("sourceLanguageId")?.toIntOrNull() ?: 0
        return DictionaryMeta(
            id = id, title = meta("title") ?: id,
            entryCount = meta("entryCount")?.toIntOrNull() ?: 0, formCount = meta("formCount")?.toIntOrNull() ?: 0,
            sourceLanguage = KindleLanguages.toLanguage(src), sourceLanguageId = src,
            targetLanguageId = meta("targetLanguageId")?.toIntOrNull() ?: 0,
            publisher = meta("publisher"), enabled = meta("enabled") != "0",
            sizeBytes = file.length(), importedAt = meta("importedAt")?.toLongOrNull() ?: file.lastModified(),
        )
    }

    fun setEnabled(on: Boolean) = putMeta("enabled", if (on) "1" else "0")
    private fun putMeta(k: String, v: String) {
        db.execSQL("INSERT OR REPLACE INTO meta(key,value) VALUES(?,?)", arrayOf(k, v))
    }

    // ------------------------------------------------------------------ consulta

    fun byKey(key: String): List<EntryRow> =
        db.rawQuery("SELECT id,headword,start,html FROM entries WHERE key=? ORDER BY id LIMIT 12", arrayOf(key)).use(::rows)

    /** Verbetes cujas formas flexionadas incluem [key]. */
    fun byForm(key: String): List<EntryRow> = db.rawQuery(
        "SELECT e.id,e.headword,e.start,e.html FROM forms f JOIN entries e ON e.id=f.entry WHERE f.form=? ORDER BY e.id LIMIT 12",
        arrayOf(key),
    ).use(::rows)

    /** Verbete que contém a posição [position] do texto original (referências cruzadas do Kindle). */
    fun atPosition(position: Long): EntryRow? = db.rawQuery(
        "SELECT id,headword,start,html FROM entries WHERE start<=? ORDER BY start DESC LIMIT 1", arrayOf(position.toString()),
    ).use { rows(it).firstOrNull() }

    private fun rows(c: android.database.Cursor): List<EntryRow> {
        val out = ArrayList<EntryRow>()
        while (c.moveToNext()) out += EntryRow(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3))
        return out
    }

    companion object {
        fun open(file: File): DictionaryStore =
            DictionaryStore(file, SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS))

        /** Cria o arquivo e devolve o escritor. Chame [Writer.finish] ao final; em caso de falha, apague o arquivo. */
        fun create(file: File): Writer {
            file.delete()
            val db = SQLiteDatabase.openOrCreateDatabase(file, null)
            db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, headword TEXT NOT NULL, key TEXT NOT NULL, start INTEGER NOT NULL, html TEXT NOT NULL)")
            db.execSQL("CREATE TABLE forms(form TEXT NOT NULL, entry INTEGER NOT NULL)")
            return Writer(file, db)
        }
    }

    class Writer(private val file: File, private val db: SQLiteDatabase) {
        private var entries = 0
        private var forms = 0
        private val insertEntry = db.compileStatement("INSERT INTO entries(headword,key,start,html) VALUES(?,?,?,?)")
        private val insertForm = db.compileStatement("INSERT INTO forms(form,entry) VALUES(?,?)")

        init { db.beginTransaction() }

        fun add(e: MobiEntry) {
            insertEntry.clearBindings()
            insertEntry.bindString(1, e.headword); insertEntry.bindString(2, dictKey(e.headword))
            insertEntry.bindLong(3, e.start); insertEntry.bindString(4, e.html)
            val id = insertEntry.executeInsert()
            entries++
            val seen = HashSet<String>()
            for (f in e.forms) {
                val k = dictKey(f)
                if (k.isEmpty() || !seen.add(k)) continue
                insertForm.clearBindings(); insertForm.bindString(1, k); insertForm.bindLong(2, id)
                insertForm.executeInsert(); forms++
            }
        }

        val count get() = entries

        fun finish(title: String, info: app.virgil.engine.dictionary.mobi.MobiDictionaryInfo, now: Long) {
            fun m(k: String, v: String?) { if (v != null) db.execSQL("INSERT OR REPLACE INTO meta(key,value) VALUES(?,?)", arrayOf(k, v)) }
            m("title", title); m("sourceLanguageId", info.inputLanguageId.toString()); m("targetLanguageId", info.outputLanguageId.toString())
            m("publisher", info.publisher ?: info.author); m("enabled", "1"); m("importedAt", now.toString())
            m("entryCount", entries.toString()); m("formCount", forms.toString())
            insertEntry.close(); insertForm.close()
            db.setTransactionSuccessful(); db.endTransaction()
            // índices só no fim: inserir com eles ligados é muito mais lento
            db.execSQL("CREATE INDEX idx_entries_key ON entries(key)")
            db.execSQL("CREATE INDEX idx_entries_start ON entries(start)")
            db.execSQL("CREATE INDEX idx_forms_form ON forms(form)")
            db.close()
        }

        fun abort() {
            runCatching { insertEntry.close(); insertForm.close() }
            runCatching { if (db.inTransaction()) db.endTransaction() }
            runCatching { db.close() }
            file.delete()
        }
    }
}
