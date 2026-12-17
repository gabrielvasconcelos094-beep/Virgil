package app.virgil.core.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Cópia de segurança dos dados do leitor: ida e volta, conferências do arquivo e volta aos dados anteriores. */
class UserDataBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Um "banco" com o cabeçalho do SQLite e a versão do esquema nos bytes 60–63 (o que a restauração confere). */
    private fun fakeDb(f: File, version: Int, body: String) {
        f.parentFile.mkdirs()
        val h = ByteArray(100)
        "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(h)
        h[60] = (version shr 24).toByte(); h[61] = (version shr 16).toByte(); h[62] = (version shr 8).toByte(); h[63] = version.toByte()
        f.writeBytes(h + body.toByteArray())
    }

    private class Device(val root: File) {
        val files = File(root, "files")
        val db = File(root, "databases/virgil.db")
        fun backup(version: Int = 7) = UserDataBackup(files, db, version, "1.4.0", clock = { 1_700_000_000_000 })
        fun put(rel: String, text: String) = File(files, rel).apply { parentFile.mkdirs(); writeText(text) }
        fun read(rel: String) = File(files, rel).takeIf { it.isFile }?.readText()
    }

    private fun device(name: String, words: String): Device {
        val d = Device(tmp.newFolder(name))
        fakeDb(d.db, 7, "vocabulário de $name: $words")
        File(d.db.path + "-wal").writeText("wal de $name")
        d.put("datastore/virgil_prefs.preferences_pb", "prefs de $name")
        d.put("books/1/chapters/0000.json", "livro de $name")
        d.put("dictionaries/en.db", "dicionário de $name")
        d.put("models/modelo.gguf", "modelo de $name")
        return d
    }

    private fun exportOf(d: Device, dicts: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        var locked = false
        d.backup().export(out, dicts, { block -> locked = true; block(); locked = false })
        assertFalse(locked)
        return out.toByteArray()
    }

    @Test fun idaEVoltaTrocaOsDadosEGuardaOsAnteriores() {
        val a = device("a", "casa, livro")
        val b = device("b", "porta")
        b.put("dictionaries/de.db", "alemão de b")
        val zip = exportOf(a, dicts = true)

        val staged = b.backup().stage(ByteArrayInputStream(zip))
        assertEquals("1.4.0", staged.manifest!!.appVersion)
        assertTrue(staged.manifest!!.includesDictionaries)
        // preparar não muda nada, e só a confirmação do leitor arma a restauração
        assertTrue(b.db.readText().contains("porta"))
        assertFalse(b.backup().hasPending())
        assertTrue(b.backup().confirmStaged())
        assertTrue(b.backup().hasPending())

        assertEquals(UserDataBackup.ApplyResult.APPLIED, b.backup().applyPending())
        assertEquals(UserDataBackup.ApplyResult.APPLIED, b.backup().takeLastResult())
        assertEquals(null, b.backup().takeLastResult())
        assertTrue(b.db.readText().contains("casa, livro"))
        assertEquals("wal de a", File(b.db.path + "-wal").readText())
        assertEquals("prefs de a", b.read("datastore/virgil_prefs.preferences_pb"))
        assertEquals("livro de a", b.read("books/1/chapters/0000.json"))
        assertEquals("dicionário de a", b.read("dictionaries/en.db"))
        // o que a cópia não traz continua: dicionário só deste aparelho e modelos
        assertEquals("alemão de b", b.read("dictionaries/de.db"))
        assertEquals("modelo de b", b.read("models/modelo.gguf"))
        assertFalse(b.backup().hasPending())
        // os dados de antes ficaram guardados
        assertTrue(b.backup().hasPrevious())
        assertTrue(File(b.files, "restore/anterior/database/virgil.db").readText().contains("porta"))

        // e dá para voltar a eles
        assertTrue(b.backup().stageUndo())
        assertTrue(b.backup().pendingIsUndo())
        assertEquals(UserDataBackup.ApplyResult.APPLIED, b.backup().applyPending())
        assertTrue(b.db.readText().contains("porta"))
        assertEquals("livro de b", b.read("books/1/chapters/0000.json"))
        assertEquals("dicionário de b", b.read("dictionaries/en.db"))
    }

    @Test fun semDicionariosNaoMexeNosDoAparelho() {
        val a = device("a", "casa")
        val b = device("b", "porta")
        b.backup().stage(ByteArrayInputStream(exportOf(a, dicts = false)))
        assertTrue(b.backup().confirmStaged())
        assertEquals(UserDataBackup.ApplyResult.APPLIED, b.backup().applyPending())
        assertEquals("dicionário de b", b.read("dictionaries/en.db"))
        assertTrue(b.db.readText().contains("casa"))
    }

    @Test fun desistirDaVoltaNaoApagaOsDadosAnteriores() {
        val a = device("a", "casa")
        val b = device("b", "porta")
        b.backup().stage(ByteArrayInputStream(exportOf(a, dicts = false)))
        b.backup().confirmStaged()
        b.backup().applyPending()
        assertTrue(b.backup().stageUndo())
        b.backup().cancelStaged()
        assertTrue(b.backup().hasPrevious())
        assertTrue(File(b.files, "restore/anterior/database/virgil.db").readText().contains("porta"))
    }

    @Test fun semRestauracaoPendenteNadaMuda() {
        val b = device("b", "porta")
        assertEquals(UserDataBackup.ApplyResult.NOTHING, b.backup().applyPending())
        assertTrue(b.db.readText().contains("porta"))
        assertEquals(null, b.backup().takeLastResult())
    }

    /** O leitor escolheu o arquivo, viu a confirmação e saiu do app sem confirmar: na abertura nada muda e a cópia é descartada. */
    @Test fun copiaConferidaSemConfirmacaoNaoEAplicada() {
        val a = device("a", "casa")
        val b = device("b", "porta")
        b.backup().stage(ByteArrayInputStream(exportOf(a, dicts = true)))
        assertEquals(UserDataBackup.ApplyResult.NOTHING, b.backup().applyPending())
        assertTrue(b.db.readText().contains("porta"))
        assertEquals("dicionário de b", b.read("dictionaries/en.db"))
        assertFalse(File(b.files, "restore/staged").exists())
        assertFalse("não vira cópia anterior", b.backup().hasPrevious())
        assertFalse(b.backup().confirmStaged())
    }

    /** O app morreu entre marcar a volta e mover a pasta, ou a troca falhou: os dados anteriores continuam guardados. */
    @Test fun voltaInterrompidaNaoPerdeOsDadosAnteriores() {
        val a = device("a", "casa")
        val b = device("b", "porta")
        b.backup().stage(ByteArrayInputStream(exportOf(a, dicts = false)))
        b.backup().confirmStaged(); b.backup().applyPending()
        // a pasta preparada sem marca (estado que não deveria existir) é guardada, não apagada
        assertTrue(b.backup().stageUndo())
        File(b.files, "restore/staged.pronto").delete()
        assertEquals(UserDataBackup.ApplyResult.NOTHING, b.backup().applyPending())
        assertTrue(b.backup().hasPrevious())
        assertTrue(File(b.files, "restore/anterior/database/virgil.db").readText().contains("porta"))
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bos ->
        ZipOutputStream(bos).use { z -> for ((n, d) in entries) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    }.toByteArray()

    private fun assertRefused(d: Device, bytes: ByteArray, contains: String) {
        try { d.backup().stage(ByteArrayInputStream(bytes)); fail("devia recusar") } catch (e: BackupFormatException) {
            assertTrue(e.message, e.message!!.contains(contains))
        }
        assertFalse(d.backup().hasPending())
        assertTrue("os dados atuais não mudam", d.db.readText().contains("porta"))
    }

    @Test fun recusaArquivosQueNaoSaoCopiaOuSaoDeVersaoMaisNova() {
        val b = device("b", "porta")
        assertRefused(b, zipOf("qualquer.txt" to "oi".toByteArray()), "não é uma cópia")
        assertRefused(b, "não é zip".toByteArray(), "não é uma cópia")
        val manifest = "app=virgil\nformat=1\n".toByteArray()
        assertRefused(b, zipOf("manifest.properties" to manifest), "falta o banco")
        val newer = tmp.newFile("novo.db").also { fakeDb(it, 99, "x") }.readBytes()
        assertRefused(b, zipOf("manifest.properties" to manifest, "database/virgil.db" to newer), "versão mais nova")
        val ok = tmp.newFile("ok.db").also { fakeDb(it, 7, "x") }.readBytes()
        assertRefused(b, zipOf("manifest.properties" to manifest, "database/virgil.db" to ok, "books/../../fora.txt" to "x".toByteArray()), "caminhos inválidos")
        assertFalse(File(b.root, "fora.txt").exists())
        // manifesto e banco válidos, mas sem a marca de fim: exportação que falhou no meio
        assertRefused(b, zipOf("manifest.properties" to manifest, "database/virgil.db" to ok, "books/1/a.json" to "x".toByteArray()), "incompleta")
        assertFalse(File(b.files, "restore/staged").exists())
    }

    @Test fun versaoDoEsquemaLidaDoCabecalho() {
        val f = tmp.newFile("v.db").also { fakeDb(it, 7, "") }
        assertTrue(UserDataBackup.isSqlite(f))
        assertEquals(7, UserDataBackup.sqliteUserVersion(f))
    }
}
