package app.virgil.engine.audio

import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.dao.ChapterAudioRow
import app.virgil.core.database.entity.ChapterAudioEntity
import app.virgil.core.modelpack.PackSink
import app.virgil.core.modelpack.PackSource
import app.virgil.core.modelpack.sha256Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Descrição gravada ao lado de um áudio exportado: diz de que livro, capítulo e voz ele é, e a integridade do WAV. */
@Serializable
data class AudioExportInfo(
    val schema: Int = 1,
    val bookContentHash: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String?,
    val engine: String,
    val voiceId: String,
    val language: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val sha256: String,
    val wavName: String,
)

sealed interface AudioImport {
    data class Imported(val count: Int, val skipped: List<String>) : AudioImport
    data class Rejected(val message: String) : AudioImport
}

/**
 * Áudios de capítulo no armazenamento privado (files/audio/<livro>/<capítulo>-<motor>.wav) e seus registros no Room.
 * Apagar um áudio remove só o arquivo, a linha do tempo e o registro: o texto do capítulo e o resto do livro não são tocados.
 */
class ChapterAudioStore(private val db: VirgilDatabase, val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.chapterAudio()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    val library: Flow<List<ChapterAudioRow>> get() = dao.observeLibrary()
    val totalBytes: Flow<Long> get() = dao.observeTotalBytes()
    fun forBook(bookId: Long): Flow<List<ChapterAudioEntity>> = dao.observeForBook(bookId)

    fun relativePath(bookId: Long, chapter: Int, engine: AudioEngine) = "$bookId/$chapter-${engine.id}.wav"
    fun fileFor(bookId: Long, chapter: Int, engine: AudioEngine) = File(root, relativePath(bookId, chapter, engine))
    fun file(row: ChapterAudioEntity) = File(root, row.filePath)
    fun file(row: ChapterAudioRow) = File(root, row.filePath)

    suspend fun register(bookId: Long, chapter: Int, engine: AudioEngine, voiceId: String, language: String, file: File, durationMs: Long): Long = withContext(Dispatchers.IO) {
        val prev = dao.find(bookId, chapter, engine.id)
        dao.upsert(
            ChapterAudioEntity(
                id = prev?.id ?: 0, bookId = bookId, chapterIndex = chapter, engine = engine.id, voiceId = voiceId, language = language,
                filePath = file.relativeTo(root).path.replace(File.separatorChar, '/'), sizeBytes = file.length(), durationMs = durationMs, createdAt = clock(),
            ),
        )
    }

    suspend fun find(bookId: Long, chapter: Int, engine: AudioEngine) = withContext(Dispatchers.IO) { dao.find(bookId, chapter, engine.id) }

    /** Apaga o áudio (arquivo, linha do tempo e registro). Devolve quantos bytes foram liberados. */
    suspend fun delete(id: Long): Long = withContext(Dispatchers.IO) {
        val row = dao.get(id) ?: return@withContext 0L
        val freed = deleteFiles(File(root, row.filePath))
        dao.delete(id)
        freed
    }

    /** Apaga os arquivos de todos os áudios de um livro (os registros caem em cascata junto com o livro). */
    /**
     * Remove as linhas cujo arquivo de áudio não existe mais (por exemplo, depois de reinstalar o app: o backup do Android
     * traz o banco, mas não os arquivos grandes). Devolve quantas linhas foram removidas.
     */
    suspend fun reconcile(): Int = withContext(Dispatchers.IO) {
        val missing = dao.all().filter { !File(root, it.filePath).isFile }
        missing.forEach { dao.delete(it.id) }
        missing.size
    }

    suspend fun deleteForBook(bookId: Long) = withContext(Dispatchers.IO) { File(root, bookId.toString()).deleteRecursively() }

    private fun deleteFiles(wav: File): Long {
        val size = wav.length()
        wav.delete()
        File(wav.path + ".timeline.json").delete(); File(wav.path + ".part").delete(); File(wav.path + ".state").delete()
        return size
    }

    // ------------------------------------------------------------------ exportar / importar

    /** Grava o WAV, a linha do tempo e um `.audio.json` (identificação e SHA-256) no destino escolhido. */
    suspend fun export(id: Long, sink: PackSink, bookContentHash: String, bookTitle: String, chapterTitle: String?): Result<String> = withContext(Dispatchers.IO) {
        val row = dao.get(id) ?: return@withContext Result.failure(IllegalStateException("Áudio não encontrado."))
        val wav = File(root, row.filePath)
        if (!wav.isFile) return@withContext Result.failure(IllegalStateException("O arquivo de áudio não está mais no aparelho."))
        runCatching {
            val base = "${bookTitle.filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(' ', '-').take(40)}-cap${row.chapterIndex + 1}-${row.engine}"
            val sha = sha256Hex(wav)
            wav.inputStream().use { i -> sink.create("$base.wav").use { o -> i.copyTo(o) } }
            File(wav.path + ".timeline.json").takeIf { it.isFile }?.let { t -> t.inputStream().use { i -> sink.create("$base.wav.timeline.json").use { o -> i.copyTo(o) } } }
            val info = AudioExportInfo(
                bookContentHash = bookContentHash, bookTitle = bookTitle, chapterIndex = row.chapterIndex, chapterTitle = chapterTitle, engine = row.engine,
                voiceId = row.voiceId, language = row.language, durationMs = row.durationMs, sizeBytes = row.sizeBytes, sha256 = sha, wavName = "$base.wav",
            )
            sink.create("$base.audio.json").use { it.write(json.encodeToString(info).toByteArray()) }
            base
        }
    }

    /**
     * Importa os áudios descritos por `*.audio.json` na pasta [source]. Um áudio só entra se o livro estiver na biblioteca
     * (mesmo hash de conteúdo), o capítulo existir e o SHA-256 do WAV conferir.
     */
    suspend fun import(source: PackSource, bookIdByHash: suspend (String) -> Long?, chapterCount: suspend (Long) -> Int, freeBytes: Long): AudioImport = withContext(Dispatchers.IO) {
        val manifests = source.list().filter { it.endsWith(".audio.json") }
        if (manifests.isEmpty()) return@withContext AudioImport.Rejected("Essa pasta não tem áudios exportados pelo Virgil (arquivos .audio.json).")
        var count = 0
        val skipped = ArrayList<String>()
        for (name in manifests) {
            val info = runCatching { json.decodeFromString<AudioExportInfo>(source.open(name)!!.use { it.readBytes().toString(Charsets.UTF_8) }) }.getOrNull()
            if (info == null) { skipped += "$name: manifesto ilegível"; continue }
            val engine = AudioEngine.byId(info.engine)
            val bookId = bookIdByHash(info.bookContentHash)
            when {
                engine == null -> skipped += "${info.wavName}: motor de voz desconhecido"
                bookId == null -> skipped += "${info.wavName}: o livro “${info.bookTitle}” não está na biblioteca"
                info.chapterIndex >= chapterCount(bookId) -> skipped += "${info.wavName}: o capítulo não existe nesta edição do livro"
                freeBytes < info.sizeBytes + 32L * 1024 * 1024 -> skipped += "${info.wavName}: sem espaço livre"
                else -> {
                    val dest = fileFor(bookId, info.chapterIndex, engine)
                    val tmp = File(dest.path + ".importando").also { it.parentFile?.mkdirs() }
                    val ok = runCatching {
                        val input = source.open(info.wavName) ?: error("arquivo ausente")
                        input.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        check(sha256Hex(tmp) == info.sha256) { "o SHA-256 não confere (arquivo corrompido)" }
                        dest.delete(); check(tmp.renameTo(dest))
                        source.open(info.wavName + ".timeline.json")?.use { i -> File(dest.path + ".timeline.json").outputStream().use { o -> i.copyTo(o) } }
                    }
                    tmp.delete()
                    if (ok.isSuccess) { register(bookId, info.chapterIndex, engine, info.voiceId, info.language, dest, info.durationMs); count++ }
                    else skipped += "${info.wavName}: ${ok.exceptionOrNull()?.message}"
                }
            }
        }
        AudioImport.Imported(count, skipped)
    }
}
