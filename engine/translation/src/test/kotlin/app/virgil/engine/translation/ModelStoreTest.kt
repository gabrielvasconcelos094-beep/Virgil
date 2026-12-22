package app.virgil.engine.translation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.modelpack.DirectorySink
import app.virgil.core.modelpack.DirectorySource
import app.virgil.core.modelpack.ImportResult
import app.virgil.core.modelpack.Reason
import app.virgil.core.modelpack.sha256Hex
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Vários modelos instalados, um ativo, exportação e importação verificadas — com modelos pequenos de teste no lugar dos 2,5 GB reais. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: VirgilDatabase
    private lateinit var store: ModelStore
    private lateinit var a: ModelSpec
    private lateinit var b: ModelSpec
    private val bytesA = ByteArray(300_000) { (it * 13).toByte() }
    private val bytesB = ByteArray(200_000) { (it * 17 + 3).toByte() }

    private fun spec(id: String, name: String, bytes: ByteArray, family: PromptFamily) = ModelSpec(
        id = id, displayName = name, summaryPt = "", fileName = "$id.gguf", url = "https://exemplo/resolve/abcdef0123456789/$id.gguf",
        sha256 = sha256Hex(bytes.inputStream()), sizeBytes = bytes.size.toLong(), licenseName = "Apache-2.0", licenseUrl = "", licenseNoticePt = null,
        family = family, recommendedRamBytes = 0,
    )

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        a = spec("modelo-a", "Modelo A", bytesA, PromptFamily.TranslateGemma)
        b = spec("modelo-b", "Modelo B", bytesB, PromptFamily.HyMT)
        store = ModelStore(ctx, db, catalog = listOf(a, b), freeSpace = { 10_000_000_000 })
        store.dir.listFiles()?.forEach { it.delete() }
        store.fileFor(a).writeBytes(bytesA); store.fileFor(b).writeBytes(bytesB)
    }

    @After fun tearDown() = db.close()

    private suspend fun ready(n: Int) = withTimeout(5_000) { store.readyModels.first { it.size == n } }

    @Test fun `dois modelos ficam instalados e a escolha do ativo vale`() = runBlocking {
        store.markReady(a); store.markReady(b)
        assertThat(ready(2).map { it.id }).containsExactly("modelo-b", "modelo-a")   // o recém-instalado vem primeiro
        assertThat(store.installed.first { it?.id == "modelo-b" }!!.id).isEqualTo("modelo-b")
        store.setActive(a)
        assertThat(withTimeout(5_000) { store.installed.first { it?.id == "modelo-a" } }!!.family).isEqualTo(PromptFamily.TranslateGemma)
        store.remove(a)                                                    // apagar o ativo passa para o outro; o arquivo do outro fica
        assertThat(withTimeout(5_000) { store.installed.first { it?.id == "modelo-b" } }).isNotNull()
        assertThat(store.fileFor(b).isFile).isTrue()
        assertThat(store.fileFor(a).exists()).isFalse()
    }

    @Test fun `arquivo truncado nao conta como instalado`() = runBlocking {
        store.markReady(a)
        ready(1)
        store.fileFor(a).writeBytes(bytesA.copyOf(1000))
        db.models().upsert(db.models().get(a.id)!!.copy(downloadedBytes = 1))     // força nova emissão do Room
        assertThat(withTimeout(5_000) { store.readyModels.first { it.isEmpty() } }).isEmpty()
        assertThat(withTimeout(5_000) { store.installed.first { it == null } }).isNull()
    }

    @Test fun `exportar, apagar tudo e importar recupera o modelo pronto e ativo`() = runBlocking {
        store.markReady(a); ready(1)
        val out = tmp.newFolder("backup")
        val r = store.exportTo(a, DirectorySink(out))
        assertThat(r).isInstanceOf(ImportResult.Imported::class.java)
        assertThat(File(out, "manifest.json").readText()).contains("\"id\": \"modelo-a\"")
        assertThat(File(out, "manifest.json").readText()).contains("llama.cpp")
        assertThat(File(out, "manifest.json").readText()).doesNotContain("https://")
        assertThat(sha256Hex(File(out, a.fileName))).isEqualTo(a.sha256)

        store.remove(a)                                                    // "desinstalar" / trocar de aparelho
        withTimeout(5_000) { store.installed.first { it == null } }
        assertThat(db.models().get(a.id)).isNull()

        val imported = store.importPack(DirectorySource(out))
        assertThat(imported).isInstanceOf(ImportResult.Imported::class.java)
        assertThat(withTimeout(5_000) { store.installed.first { it?.id == "modelo-a" } }).isNotNull()
        assertThat(store.fileFor(a).readBytes().contentEquals(bytesA)).isTrue()
        assertThat(db.models().get(a.id)!!.status).isEqualTo(ModelStore.STATUS_READY)
    }

    @Test fun `restaurar o modelo ativo logo apos importar funciona sem esperar o fluxo e recusa o que nao esta instalado`() = runBlocking {
        store.markReady(a); store.markReady(b); ready(2)
        val outA = tmp.newFolder("bk-a"); val outB = tmp.newFolder("bk-b")
        store.exportTo(a, DirectorySink(outA)); store.exportTo(b, DirectorySink(outB))
        store.remove(a); store.remove(b)
        withTimeout(5_000) { store.installed.first { it == null } }
        // restauração: importa A e depois B (B fica ativo por ser o último); o backup dizia que A estava em uso
        store.importPack(DirectorySource(outA)); store.importPack(DirectorySource(outB))
        assertThat(store.restoreActive("modelo-a")).isTrue()               // sem await de readyModels
        assertThat(withTimeout(5_000) { store.installed.first { it?.id == "modelo-a" } }).isNotNull()
        assertThat(store.restoreActive("nao-existe")).isFalse()
        store.fileFor(b).delete()
        assertThat(store.restoreActive("modelo-b")).isFalse()               // arquivo ausente
    }

    @Test fun `importar pacote adulterado ou de modelo desconhecido e recusado e nada e instalado`() = runBlocking {
        store.markReady(a); ready(1)
        val out = tmp.newFolder("backup")
        store.exportTo(a, DirectorySink(out))
        store.remove(a)
        File(out, a.fileName).also { f -> f.writeBytes(f.readBytes().also { it[5000] = (it[5000] + 1).toByte() }) }
        val bad = store.importPack(DirectorySource(out)) as ImportResult.Rejected
        assertThat(bad.reason).isEqualTo(Reason.Corrupt)
        assertThat(store.fileFor(a).exists()).isFalse()
        assertThat(db.models().get(a.id)).isNull()

        val other = ModelStore(ApplicationProvider.getApplicationContext(), db, catalog = listOf(b), freeSpace = { 10_000_000_000 })   // um app que não conhece o modelo A
        File(out, a.fileName).writeBytes(bytesA)
        assertThat((other.importPack(DirectorySource(out)) as ImportResult.Rejected).reason).isEqualTo(Reason.UnknownModel)
    }

    @Test fun `exportar arquivo corrompido localmente falha em vez de gerar backup invalido`() = runBlocking {
        store.markReady(a); ready(1)
        store.fileFor(a).also { f -> f.writeBytes(f.readBytes().also { it[10] = (it[10] + 1).toByte() }) }   // mesmo tamanho, byte alterado
        val r = store.exportTo(a, DirectorySink(tmp.newFolder("backup"))) as ImportResult.Rejected
        assertThat(r.reason).isEqualTo(Reason.Corrupt)
    }

    @Test fun `o catalogo real expoe manifestos com versao fixada, SHA e motor`() {
        for (spec in ModelCatalog.all) {
            val m = ModelCatalog.manifest(spec)
            assertThat(m.version).hasLength(12)
            assertThat(m.files.single().sha256).isEqualTo(spec.sha256)
            assertThat(m.engine).isEqualTo("llama.cpp")
            assertThat(m.languages).containsAtLeast("fr", "pt-BR")
        }
        assertThat(ModelCatalog.packs.find("translategemma-4b-q4km")).isNotNull()
    }

    @Test fun `modelo no aparelho sem registro no banco volta a valer so depois de conferido`() = runBlocking {
        store.fileFor(b).writeBytes(bytesB.copyOf().also { it[1000] = (it[1000] + 1).toByte() })    // mesmo tamanho, conteúdo diferente
        assertThat(store.reconcile().map { it.id }).containsExactly("modelo-a")
        assertThat(ready(1).single().id).isEqualTo("modelo-a")
        assertThat(db.models().get("modelo-b")!!.status).isEqualTo(ModelStore.STATUS_FAILED)
        assertThat(store.reconcile()).isEmpty()                             // nada a refazer na próxima abertura
    }
}
