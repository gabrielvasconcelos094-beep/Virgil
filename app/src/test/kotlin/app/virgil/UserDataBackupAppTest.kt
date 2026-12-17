package app.virgil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.BookEntity
import app.virgil.core.data.backup.UserDataBackup
import app.virgil.feature.settings.BackupController
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Ida e volta da cópia de segurança com o grafo real do app: o banco Room, as preferências (DataStore) e os arquivos
 * dos livros são exportados pelo mesmo caminho da tela, alterados, restaurados e, por fim, a restauração é desfeita.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserDataBackupAppTest {
    private val app = ApplicationProvider.getApplicationContext<VirgilApplication>()
    private val ctx: Context get() = app

    @Before fun setUp() { WorkManagerTestInitHelper.initializeTestWorkManager(ctx) }

    private fun book(title: String, hash: String) = BookEntity(
        title = title, author = null, language = "en", languageVariant = null, format = "txt", storageDir = hash,
        coverPath = null, contentHash = hash, fileSize = 1, publisher = null, description = null, publishedDate = null,
        chapterCount = 0, totalChars = 0, addedAt = 0, lastOpenedAt = null, finishedAt = null,
    )

    private fun titlesOnDisk(): List<String> {
        val db = Room.databaseBuilder(ctx, VirgilDatabase::class.java, VirgilDatabase.NAME).allowMainThreadQueries().build()
        try {
            return db.openHelper.readableDatabase.query("SELECT title FROM books ORDER BY title").use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
        } finally { db.close() }
    }

    @Test fun exportaRestauraEDesfazComBancoEPreferenciasReais() = runBlocking {
        // instâncias próprias (o banco do app é um singleton por JVM nos testes); a exportação é a mesma função do app
        val backup = AppContainer.userDataBackup(ctx)
        val booksRoot = File(ctx.filesDir, "books")
        val database = Room.databaseBuilder(ctx, VirgilDatabase::class.java, VirgilDatabase.NAME).build()
        val controller = BackupController(backup, this) { out, dicts, progress -> AppContainer.exportUserData(database, backup, out, dicts, progress) }
        val bookFile = File(booksRoot, "h1/texto.txt").apply { parentFile!!.mkdirs(); writeText("Capítulo sintético.") }
        database.books().insert(book("Antes", "h1"))
        // O DataStore também é um por JVM nos testes; para a cópia, o arquivo de preferências é só um arquivo.
        backup.prefsFile.apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4)) }

        // exportação pelo mesmo caminho da tela (checkpoint do WAL + banco travado durante a cópia)
        val zip = ByteArrayOutputStream()
        controller.exportTo({ zip }, includeDictionaries = false)
        withTimeout(20_000) { while (controller.state.value !is BackupController.State.Exported) { kotlinx.coroutines.delay(20) } }
        val prefsAtExport = backup.prefsFile.readBytes()

        // depois da cópia o leitor muda tudo
        database.books().insert(book("Depois", "h2"))
        backup.prefsFile.writeBytes(byteArrayOf(9, 9))
        bookFile.delete()

        // restauração: conferir, fechar o banco (como num reinício) e aplicar
        val staged = backup.stage(ByteArrayInputStream(zip.toByteArray()))
        assertEquals(VirgilDatabase.VERSION, staged.manifest!!.dbVersion)
        assertTrue(backup.confirmStaged())
        database.close()
        assertEquals(UserDataBackup.ApplyResult.APPLIED, backup.applyPending())

        assertEquals(listOf("Antes"), titlesOnDisk())
        assertArrayEquals(prefsAtExport, backup.prefsFile.readBytes())
        assertEquals("Capítulo sintético.", bookFile.readText())
        assertTrue(backup.hasPrevious())

        // desfazer devolve os dados de antes da restauração
        assertTrue(backup.stageUndo())
        assertEquals(UserDataBackup.ApplyResult.APPLIED, backup.applyPending())
        assertEquals(listOf("Antes", "Depois"), titlesOnDisk())
        assertTrue(!bookFile.exists())
    }
}
