package app.virgil.engine.translation

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.InstalledModelEntity
import app.virgil.core.modelpack.ImportResult
import app.virgil.core.modelpack.PackCatalog
import app.virgil.core.modelpack.PackSink
import app.virgil.core.modelpack.PackSource
import app.virgil.core.modelpack.PackTransfer
import app.virgil.core.modelpack.Reason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Estado de instalação de um modelo do catálogo, como a interface o apresenta. */
sealed interface ModelState {
    data object NotInstalled : ModelState
    data class Downloading(val downloaded: Long, val total: Long) : ModelState
    data object Verifying : ModelState
    data object Ready : ModelState
    data class Failed(val message: String) : ModelState
}

/**
 * Arquivos de modelo no armazenamento privado (files/models), com estado persistido em Room.
 * Vários modelos podem ficar instalados; um deles é o ativo (o que traduz). Todo arquivo só passa a "pronto" depois do
 * SHA-256 conferido (download, importação de arquivo ou importação de pacote exportado).
 */
class ModelStore(
    private val context: Context,
    private val db: VirgilDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Modelos que este store conhece; o app usa o catálogo oficial, os testes passam modelos pequenos. */
    private val catalog: List<ModelSpec> = ModelCatalog.all,
    /** Espaço livre em bytes; os testes injetam um valor fixo (o StatFs do Robolectric não representa o disco). */
    private val freeSpace: (File) -> Long = { StatFs(it.absolutePath).availableBytes },
) {
    private val packs = PackCatalog { id -> catalog.firstOrNull { it.id == id }?.let(ModelCatalog::manifest) }

    val dir = File(context.filesDir, "models").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val activeFile = File(dir, "ativo.txt")
    private val activeId = MutableStateFlow(runCatching { activeFile.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() })

    /** Modelos prontos (verificados, com o arquivo no tamanho certo), do mais recente ao mais antigo. */
    val readyModels: StateFlow<List<ModelSpec>> = db.models().observeAll()
        .map { rows ->
            rows.filter { it.status == STATUS_READY }.sortedByDescending { it.installedAt ?: 0 }
                .mapNotNull { r -> catalog.firstOrNull { it.id == r.modelId } }.filter { isFileValid(it) }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Modelo que traduz: o escolhido pelo usuário, ou o mais recente se a escolha sumiu; null sem modelo instalado. */
    val installed: StateFlow<ModelSpec?> = combine(readyModels, activeId) { ready, id -> ready.firstOrNull { it.id == id } ?: ready.firstOrNull() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun setActive(spec: ModelSpec) {
        activeFile.writeText(spec.id)
        activeId.value = spec.id
    }

    /**
     * Reativa o modelo [id] (por exemplo, o que estava em uso num backup) se ele estiver instalado com o arquivo íntegro.
     * Não depende de [readyModels], que é atualizado de forma assíncrona depois de uma importação.
     */
    suspend fun restoreActive(id: String): Boolean = withContext(Dispatchers.IO) {
        val spec = catalog.firstOrNull { it.id == id } ?: return@withContext false
        if (!isFileValid(spec) || db.models().get(spec.id)?.status != STATUS_READY) return@withContext false
        setActive(spec)
        true
    }

    private fun isFileValid(spec: ModelSpec) = fileFor(spec).let { it.isFile && it.length() == spec.sizeBytes }

    val rows = db.models().observeAll()

    fun fileFor(spec: ModelSpec) = File(dir, spec.fileName)
    fun partFileFor(spec: ModelSpec) = File(dir, spec.fileName + ".part")

    fun totalRamBytes(): Long {
        val am = context.getSystemService(ActivityManager::class.java)
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }

    fun freeBytes(): Long = freeSpace(dir)

    suspend fun setState(spec: ModelSpec, status: String, downloaded: Long) = withContext(Dispatchers.IO) {
        val prev = db.models().get(spec.id)
        db.models().upsert(
            InstalledModelEntity(
                modelId = spec.id, fileName = spec.fileName, sizeBytes = spec.sizeBytes, sha256 = spec.sha256, status = status,
                downloadedBytes = downloaded, installedAt = if (status == STATUS_READY) clock() else prev?.installedAt, lastUsedAt = prev?.lastUsedAt,
            ),
        )
    }

    /** Marca como pronto. Os outros modelos continuam instalados; o recém-instalado passa a ser o ativo. */
    suspend fun markReady(spec: ModelSpec) = withContext(Dispatchers.IO) {
        setState(spec, STATUS_READY, spec.sizeBytes)
        setActive(spec)
    }

    /**
     * Recupera modelos que estão no aparelho mas não no banco (o banco foi trocado por uma cópia de segurança feita sem eles).
     * O arquivo só volta a valer depois de conferido por inteiro; sem isso o leitor teria de baixar de novo gigabytes que já tem.
     */
    suspend fun reconcile(): List<ModelSpec> = withContext(Dispatchers.IO) {
        catalog.filter { spec ->
            val status = db.models().get(spec.id)?.status
            if (status == STATUS_READY || status == STATUS_FAILED || !isFileValid(spec)) return@filter false
            val ok = sha256(fileFor(spec)).equals(spec.sha256, ignoreCase = true)
            setState(spec, if (ok) STATUS_READY else STATUS_FAILED, if (ok) spec.sizeBytes else 0)
            ok
        }
    }

    suspend fun remove(spec: ModelSpec) = withContext(Dispatchers.IO) {
        fileFor(spec).delete()
        partFileFor(spec).delete()
        db.models().delete(spec.id)
        if (activeId.value == spec.id) { activeFile.delete(); activeId.value = null }
    }

    /** Grava o modelo numa pasta escolhida (manifest.json + .gguf), verificando o SHA-256 enquanto copia. */
    suspend fun exportTo(spec: ModelSpec, sink: PackSink, onBytes: (Long, Long) -> Unit = { _, _ -> }): ImportResult = withContext(Dispatchers.IO) {
        if (!isFileValid(spec)) return@withContext ImportResult.Rejected(Reason.MissingFile, "O modelo não está instalado neste aparelho.")
        PackTransfer.export(ModelCatalog.manifest(spec), { fileFor(spec) }, sink, onBytes)
    }

    /** Importa um modelo de uma pasta exportada: confere manifesto, versão, espaço e SHA-256 antes de instalar. */
    suspend fun importPack(source: PackSource, onBytes: (Long, Long) -> Unit = { _, _ -> }): ImportResult = withContext(Dispatchers.IO) {
        val r = PackTransfer.import(source, packs, dir, freeBytes(), onBytes)
        if (r is ImportResult.Imported) catalog.firstOrNull { it.id == r.manifest.id }?.let { markReady(it) }
        r
    }

    /**
     * Instala um .gguf escolhido pelo usuário (instalação sem internet, a partir de um arquivo
     * copiado para o aparelho). Só aceita arquivos idênticos aos do catálogo (SHA-256).
     */
    suspend fun importFromUri(uri: Uri, onProgress: (Long) -> Unit = {}): Result<ModelSpec> = withContext(Dispatchers.IO) {
        val tmp = File(dir, "import.tmp")
        try {
            val sha = context.contentResolver.openInputStream(uri)?.use { copyHashing(it, tmp, onProgress) }
                ?: return@withContext Result.failure(IllegalArgumentException("Não foi possível abrir o arquivo."))
            val spec = catalog.firstOrNull { it.sha256.equals(sha, ignoreCase = true) } ?: run {
                tmp.delete()
                return@withContext Result.failure(IllegalArgumentException("Este arquivo não corresponde a nenhum modelo suportado (verificação SHA-256)."))
            }
            val target = fileFor(spec)
            target.delete()
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
            markReady(spec)
            Result.success(spec)
        } catch (e: Exception) {
            tmp.delete()
            Result.failure(e)
        }
    }

    companion object {
        const val STATUS_DOWNLOADING = "Downloading"
        const val STATUS_VERIFYING = "Verifying"
        const val STATUS_READY = "Ready"
        const val STATUS_FAILED = "Failed"

        fun copyHashing(input: InputStream, out: File, onProgress: (Long) -> Unit): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 20)
            var total = 0L
            out.outputStream().use { o ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n); o.write(buf, 0, n); total += n
                    onProgress(total)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun sha256(file: File, onProgress: (Long) -> Unit = {}): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 20)
            var total = 0L
            file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n); total += n; onProgress(total)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
