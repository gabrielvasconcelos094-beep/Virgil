package app.virgil.core.modelpack

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

enum class PackKind { TranslationModel, Voice }

/** Um arquivo do pacote: caminho relativo, tamanho e SHA-256 (hex minúsculo). [url] só existe no catálogo, não no manifesto exportado. */
@Serializable
data class PackFile(val path: String, val sizeBytes: Long, val sha256: String, val url: String? = null)

/**
 * Identidade de um modelo: o que ele é (id, tipo, versão, idiomas, motor, licença) e os arquivos exatos que o compõem.
 * O mesmo formato descreve o catálogo do app e o `manifest.json` gravado ao exportar.
 */
@Serializable
data class PackManifest(
    val schema: Int = SCHEMA,
    val id: String,
    val kind: PackKind,
    val version: String,
    val title: String,
    /** Idiomas de origem atendidos (tags BCP-47) — "fr", "en-GB"… */
    val languages: List<String>,
    /** Motor que executa o modelo ("llama.cpp", "onnxruntime"): decide a compatibilidade. */
    val engine: String,
    val license: String,
    val licenseNotice: String? = null,
    val files: List<PackFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }

    companion object {
        const val SCHEMA = 1
        const val FILE_NAME = "manifest.json"
        val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
        fun parse(text: String): PackManifest = json.decodeFromString(text)
    }

    fun toJson(withUrls: Boolean = false): String =
        json.encodeToString(if (withUrls) this else copy(files = files.map { it.copy(url = null) }))
}

/** Origem de leitura de um pacote exportado (pasta no disco, pasta do Storage Access Framework, zip…). */
interface PackSource {
    fun open(path: String): InputStream?

    /** Nomes dos arquivos da raiz (usado para achar manifestos de áudios numa pasta). */
    fun list(): List<String> = emptyList()
}

/** Destino de gravação de um pacote exportado. */
fun interface PackSink {
    fun create(path: String): OutputStream
}

class DirectorySource(private val root: File) : PackSource {
    override fun open(path: String): InputStream? = File(root, path).takeIf { it.isFile }?.inputStream()
    override fun list(): List<String> = root.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
}

class DirectorySink(private val root: File) : PackSink {
    override fun create(path: String): OutputStream = File(root, path).also { it.parentFile?.mkdirs() }.outputStream()
}

fun sha256Hex(file: File): String = file.inputStream().use { sha256Hex(it) }

fun sha256Hex(input: InputStream): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(1 shl 16)
    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** Copia [input] para [target] calculando o SHA-256 ao mesmo tempo (uma leitura só — os modelos têm GBs). */
internal fun copyHashing(input: InputStream, target: OutputStream, onBytes: (Long) -> Unit): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(1 shl 18)
    var total = 0L
    while (true) {
        val n = input.read(buf); if (n < 0) break
        md.update(buf, 0, n); target.write(buf, 0, n); total += n; onBytes(total)
    }
    target.flush()
    return md.digest().joinToString("") { "%02x".format(it) }
}
