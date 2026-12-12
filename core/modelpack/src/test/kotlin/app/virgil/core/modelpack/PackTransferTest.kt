package app.virgil.core.modelpack

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackTransferTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun pack(): Triple<PackManifest, File, PackCatalog> {
        val installed = tmp.newFolder("instalado")
        File(installed, "onnx").mkdirs()
        File(installed, "onnx/model.onnx").writeBytes(ByteArray(300_000) { (it * 7).toByte() })
        File(installed, "vocab.json").writeText("""{"a":1}""")
        val m = PackManifest(
            id = "voz-teste", kind = PackKind.Voice, version = "1", title = "Voz de teste", languages = listOf("fr"), engine = "onnxruntime", license = "CC-BY-NC-4.0",
            files = listOf("onnx/model.onnx", "vocab.json").map { PackFile(it, File(installed, it).length(), sha256Hex(File(installed, it)), url = "https://exemplo/$it") },
        )
        return Triple(m, installed, PackCatalog { if (it == m.id) m else null })
    }

    private fun exported(m: PackManifest, installed: File): File {
        val out = tmp.newFolder("export")
        val r = PackTransfer.export(m, { File(installed, it.path) }, DirectorySink(out))
        assertThat(r).isInstanceOf(ImportResult.Imported::class.java)
        return out
    }

    @Test fun `exportar, apagar tudo e importar devolve os mesmos bytes`() {
        val (m, installed, cat) = pack()
        val out = exported(m, installed)
        assertThat(File(out, "manifest.json").readText()).doesNotContain("https://")        // o backup não carrega URLs
        val original = installed.walkTopDown().filter { it.isFile }.associate { it.relativeTo(installed).path to sha256Hex(it) }
        installed.deleteRecursively()
        val dest = tmp.newFolder("novo")
        val progress = mutableListOf<Long>()
        val r = PackTransfer.import(DirectorySource(out), cat, dest, freeBytes = 10_000_000_000) { d, _ -> progress += d }
        assertThat(r).isInstanceOf(ImportResult.Imported::class.java)
        assertThat(dest.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dest).path to sha256Hex(it) }).isEqualTo(original)
        assertThat(progress.last()).isEqualTo(m.totalBytes)
        assertThat(dest.walkTopDown().none { it.name.endsWith(".importando") }).isTrue()
    }

    @Test fun `um byte alterado e rejeitado e nada fica instalado`() {
        val (m, installed, cat) = pack()
        val out = exported(m, installed)
        File(out, "onnx/model.onnx").also { f -> f.writeBytes(f.readBytes().also { it[1234] = (it[1234] + 1).toByte() }) }
        val dest = tmp.newFolder("novo")
        val r = PackTransfer.import(DirectorySource(out), cat, dest, 10_000_000_000)
        assertThat((r as ImportResult.Rejected).reason).isEqualTo(Reason.Corrupt)
        assertThat(dest.walkTopDown().filter { it.isFile }.toList()).isEmpty()
    }

    @Test fun `modelo desconhecido, versao diferente, esquema novo e arquivos trocados sao recusados`() {
        val (m, installed, cat) = pack()
        val out = exported(m, installed)
        fun reason(c: PackCatalog) = (PackTransfer.import(DirectorySource(out), c, tmp.newFolder(), 10_000_000_000) as ImportResult.Rejected).reason
        assertThat(reason { null }).isEqualTo(Reason.UnknownModel)
        assertThat(reason { cat.find(it)?.copy(version = "2") }).isEqualTo(Reason.WrongVersion)
        assertThat(reason { cat.find(it)?.let { k -> k.copy(files = k.files.map { f -> f.copy(sha256 = "0".repeat(64)) }) } }).isEqualTo(Reason.WrongFiles)
        File(out, "manifest.json").writeText(PackManifest.json.encodeToString(PackManifest.serializer(), m.copy(schema = 99)))
        assertThat(reason(cat)).isEqualTo(Reason.NewerSchema)
        File(out, "manifest.json").writeText("{ não é json")
        assertThat(reason(cat)).isEqualTo(Reason.BadManifest)
        File(out, "manifest.json").delete()
        assertThat(reason(cat)).isEqualTo(Reason.NoManifest)
    }

    @Test fun `sem espaco livre recusa antes de copiar`() {
        val (m, installed, cat) = pack()
        val out = exported(m, installed)
        val dest = tmp.newFolder("novo")
        val r = PackTransfer.import(DirectorySource(out), cat, dest, freeBytes = 1_000_000)
        assertThat((r as ImportResult.Rejected).reason).isEqualTo(Reason.NoSpace)
        assertThat(dest.listFiles()).isEmpty()
    }

    @Test fun `arquivo ausente na pasta e recusado e exportar de arquivo corrompido tambem`() {
        val (m, installed, cat) = pack()
        val out = exported(m, installed)
        File(out, "vocab.json").delete()
        val r = PackTransfer.import(DirectorySource(out), cat, tmp.newFolder(), 10_000_000_000) as ImportResult.Rejected
        assertThat(r.reason).isEqualTo(Reason.MissingFile)
        File(installed, "vocab.json").writeText("{}")
        val bad = PackTransfer.export(m, { File(installed, it.path) }, DirectorySink(tmp.newFolder())) as ImportResult.Rejected
        assertThat(bad.reason).isEqualTo(Reason.Corrupt)
    }

    @Test fun `importar sobre arquivos ja corretos nao copia de novo`() {
        val (m, installed, cat) = pack()
        val out = exported(m, installed)
        val dest = tmp.newFolder("novo")
        PackTransfer.import(DirectorySource(out), cat, dest, 10_000_000_000)
        val ts = File(dest, "onnx/model.onnx").lastModified()
        Thread.sleep(20)
        val r = PackTransfer.import(DirectorySource(out), cat, dest, freeBytes = 1_000)   // sem espaço, mas nada a copiar
        assertThat(r).isInstanceOf(ImportResult.Imported::class.java)
        assertThat(File(dest, "onnx/model.onnx").lastModified()).isEqualTo(ts)
    }
}
