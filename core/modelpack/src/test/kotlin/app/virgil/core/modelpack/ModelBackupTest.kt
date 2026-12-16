package app.virgil.core.modelpack

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModelBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun item(id: String, kind: PackKind): Triple<Exportable, File, PackManifest> {
        val dir = tmp.newFolder("inst-$id")
        File(dir, "a.bin").writeBytes(ByteArray(50_000) { (it + id.length).toByte() })
        val m = PackManifest(id = id, kind = kind, version = "v1", title = "Pacote $id", languages = listOf("fr"), engine = "x", license = "MIT",
            files = listOf(PackFile("a.bin", 50_000, sha256Hex(File(dir, "a.bin")))))
        return Triple(Exportable(m) { sink -> PackTransfer.export(m, { File(dir, it.path) }, sink) }, dir, m)
    }

    @Test fun `exporta tudo com a configuracao e restaura numa pasta vazia`() = runBlocking {
        val (e1, _, m1) = item("modelo-a", PackKind.TranslationModel)
        val (e2, _, m2) = item("voz-b", PackKind.Voice)
        val backup = tmp.newFolder("backup")
        val root = DirectoryBackupRoot(backup)
        val lines = ModelBackup.export(listOf(e1, e2), BackupConfig(activeTranslationModel = "modelo-a"), root)
        assertThat(lines.map { it.ok }).containsExactly(true, true)
        assertThat(File(backup, "virgil-modelo-a-v1/manifest.json").isFile).isTrue()

        // "Aparelho novo": nada instalado; o catálogo conhece os dois pacotes.
        val catalog = PackCatalog { id -> listOf(m1, m2).firstOrNull { it.id == id } }
        val dest = tmp.newFolder("novo")
        val (restored, config) = ModelBackup.restore(DirectoryBackupRoot(backup)) { src ->
            val m = (PackTransfer.inspect(src, catalog) as? Inspection.Ok)?.known ?: return@restore ImportResult.Rejected(Reason.UnknownModel, "desconhecido")
            PackTransfer.import(src, catalog, File(dest, m.id), freeBytes = 1L shl 40)
        }
        assertThat(restored.map { it.ok }).containsExactly(true, true)
        assertThat(config?.activeTranslationModel).isEqualTo("modelo-a")
        assertThat(sha256Hex(File(dest, "voz-b/a.bin"))).isEqualTo(m2.files[0].sha256)
    }

    @Test fun `falha de um item nao impede os outros e relata o motivo`() = runBlocking {
        val (e1, dir1, _) = item("modelo-a", PackKind.TranslationModel)
        val (e2, _, _) = item("voz-b", PackKind.Voice)
        File(dir1, "a.bin").delete()   // arquivo sumiu do aparelho
        val backup = tmp.newFolder("backup")
        val lines = ModelBackup.export(listOf(e1, e2), BackupConfig(), DirectoryBackupRoot(backup))
        assertThat(lines.map { it.ok }).containsExactly(false, true).inOrder()
        assertThat(lines[0].message).contains("Falta o arquivo")
    }

    @Test fun `backup vazio nao grava configuracao e pasta sem pacotes nao importa nada`() = runBlocking {
        val backup = tmp.newFolder("backup")
        ModelBackup.export(emptyList(), BackupConfig(activeTranslationModel = "x"), DirectoryBackupRoot(backup))
        assertThat(File(backup, BackupConfig.FILE_NAME).exists()).isFalse()
        val (lines, config) = ModelBackup.restore(DirectoryBackupRoot(backup)) { error("não deveria importar") }
        assertThat(lines).isEmpty(); assertThat(config).isNull()
    }

    @Test fun `configuracao de versao futura e ignorada`() {
        assertThat(BackupConfig.parse("""{"schema":9,"activeTranslationModel":"x"}""")).isNull()
        assertThat(BackupConfig.parse("lixo")).isNull()
    }

    @Test fun `escolhas de voz e de toque em palavra vao e voltam no backup`() {
        val c = BackupConfig(
            activeTranslationModel = "m", speechVoices = mapOf("fr" to "fr-fr-x-vlf-local"), speechNeural = listOf("fr", "de"), wordTapMode = "Offer",
        )
        val back = BackupConfig.parse(c.toJson())
        assertThat(back).isEqualTo(c)
    }

    @Test fun `backup antigo sem as escolhas novas ainda e lido e nao muda nada`() {
        val old = BackupConfig.parse("""{"schema":1,"activeTranslationModel":"x"}""")!!
        assertThat(old.activeTranslationModel).isEqualTo("x")
        assertThat(old.speechVoices).isEmpty(); assertThat(old.speechNeural).isEmpty(); assertThat(old.wordTapMode).isNull()
    }
}
