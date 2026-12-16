package app.virgil.core.modelpack

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Configuração gravada junto do backup: o que o usuário tinha escolhido, para reaparecer depois de reinstalar. */
@Serializable
data class BackupConfig(
    val schema: Int = 1,
    val activeTranslationModel: String? = null,
    /** Escolhas de voz e de toque em palavra (1.0). Backups antigos não têm; ao importar, o que falta não muda nada. */
    val speechVoices: Map<String, String> = emptyMap(),
    val speechNeural: List<String> = emptyList(),
    val wordTapMode: String? = null,
) {
    companion object {
        const val FILE_NAME = "virgil-config.json"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
        fun parse(text: String?): BackupConfig? = text?.let { runCatching { json.decodeFromString<BackupConfig>(it) }.getOrNull() }?.takeIf { it.schema <= 1 }
    }
    fun toJson() = json.encodeToString(this)
}

/** Pasta de backup (a escolhida no seletor do sistema, ou um diretório nos testes). */
interface BackupRoot {
    /** Destino de um pacote numa subpasta com este nome. */
    fun sinkFor(folder: String): PackSink
    /** Subpastas que têm um manifest.json, prontas para importar. */
    fun packs(): List<Pair<String, PackSource>>
    fun writeConfig(text: String)
    fun readConfig(): String?
}

/** Algo que o backup sabe exportar: um modelo de tradução ou uma voz instalada. */
class Exportable(val manifest: PackManifest, val export: suspend (PackSink) -> ImportResult)

data class BackupLine(val title: String, val ok: Boolean, val message: String)

/** Exporta todos os modelos instalados para uma pasta e os traz de volta, com a configuração. */
object ModelBackup {
    suspend fun export(items: List<Exportable>, config: BackupConfig, root: BackupRoot): List<BackupLine> {
        val lines = items.map { item ->
            val r = runCatching { item.export(root.sinkFor(PackTransfer.folderName(item.manifest))) }
                .getOrElse { ImportResult.Rejected(Reason.Io, it.message ?: "Falha ao gravar na pasta.") }
            when (r) {
                is ImportResult.Imported -> BackupLine(item.manifest.title, true, "exportado")
                is ImportResult.Rejected -> BackupLine(item.manifest.title, false, r.message)
            }
        }
        // A configuração só é gravada quando algo foi exportado: um backup vazio não deve sobrescrever outro bom.
        if (lines.any { it.ok }) runCatching { root.writeConfig(config.toJson()) }
        return lines
    }

    /** Importa cada pacote da pasta com [import] e devolve a configuração salva (se houver). */
    suspend fun restore(root: BackupRoot, import: suspend (PackSource) -> ImportResult): Pair<List<BackupLine>, BackupConfig?> {
        val lines = root.packs().map { (name, source) ->
            when (val r = runCatching { import(source) }.getOrElse { ImportResult.Rejected(Reason.Io, it.message ?: "Falha ao ler a pasta.") }) {
                is ImportResult.Imported -> BackupLine(r.manifest.title, true, "importado")
                is ImportResult.Rejected -> BackupLine(name, false, r.message)
            }
        }
        return lines to BackupConfig.parse(root.readConfig())
    }
}

class DirectoryBackupRoot(private val dir: File) : BackupRoot {
    override fun sinkFor(folder: String): PackSink = DirectorySink(File(dir, folder))
    override fun packs(): List<Pair<String, PackSource>> =
        dir.listFiles().orEmpty().filter { File(it, PackManifest.FILE_NAME).isFile }.sortedBy { it.name }.map { it.name to DirectorySource(it) }
    override fun writeConfig(text: String) { dir.mkdirs(); File(dir, BackupConfig.FILE_NAME).writeText(text) }
    override fun readConfig(): String? = File(dir, BackupConfig.FILE_NAME).takeIf { it.isFile }?.readText()
}
