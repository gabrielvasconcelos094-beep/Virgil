package app.virgil.core.data.backup

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Arquivo que não é uma cópia do Virgil, está incompleto ou é de uma versão mais nova. A mensagem vai direto para a tela. */
class BackupFormatException(message: String) : IOException(message)

/**
 * Cópia de segurança dos dados do leitor: livros, vocabulário, revisões, progresso, marcações, traduções guardadas e
 * preferências (o banco inteiro, os arquivos dos livros e as preferências), e, se o leitor quiser, os dicionários.
 * Modelos, vozes e áudios de capítulo têm a própria exportação e ficam de fora.
 *
 * A restauração acontece em três etapas. [stage] confere e descompacta o arquivo numa área à parte, sem tocar em nada.
 * [confirmStaged] marca a restauração como pedida (só depois de o leitor confirmar). [applyPending] roda na abertura do
 * app, antes de o banco e as preferências serem abertos: guarda os dados atuais em `restore/anterior` (para voltar atrás
 * com [stageUndo]) e põe os da cópia no lugar. Uma cópia conferida mas não confirmada é descartada na abertura.
 */
class UserDataBackup(
    private val filesDir: File,
    private val databaseFile: File,
    private val currentDbVersion: Int,
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val prefsFile = File(filesDir, "datastore/$PREFS_NAME")
    private val booksDir = File(filesDir, "books")
    private val dictionariesDir = File(filesDir, "dictionaries")
    private val restoreRoot = File(filesDir, "restore")
    private val staged = File(restoreRoot, "staged")
    private val stagedReady = File(restoreRoot, "staged.pronto")
    private val previous = File(restoreRoot, "anterior")
    private val resultFile = File(restoreRoot, "resultado")

    /** O que aconteceu na última aplicação de uma restauração (mostrado uma vez na tela). */
    enum class ApplyResult { NOTHING, APPLIED, FAILED }

    class Manifest(val appVersion: String, val dbVersion: Int, val createdAt: Long, val includesDictionaries: Boolean)
    class Staged(val manifest: Manifest?, val bytes: Long)

    // ------------------------------------------------------------------ exportação

    /** Tamanho aproximado (antes da compressão) do que [export] grava. */
    fun estimateBytes(includeDictionaries: Boolean): Long {
        var n = databaseFile.length() + File(databaseFile.path + "-wal").length() + prefsFile.length() + sizeOf(booksDir)
        if (includeDictionaries) n += dictionaryFiles().sumOf { it.length() }
        return n
    }

    fun dictionariesBytes(): Long = dictionaryFiles().sumOf { it.length() }

    /**
     * Grava a cópia em [out] (um .zip). [withDatabaseLocked] roda o bloco com o banco impedido de receber gravações
     * (o par banco + diário WAL copiado junto fica coerente). Devolve o número de bytes lidos dos arquivos.
     */
    fun export(out: OutputStream, includeDictionaries: Boolean, withDatabaseLocked: (() -> Unit) -> Unit, onProgress: (Long) -> Unit = {}): Long {
        var done = 0L
        ZipOutputStream(BufferedOutputStream(out, 1 shl 16)).use { zip ->
            fun put(name: String, file: File) {
                zip.putNextEntry(ZipEntry(name).apply { time = file.lastModified() })
                file.inputStream().use { input ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        zip.write(buf, 0, r); done += r; onProgress(done)
                    }
                }
                zip.closeEntry()
            }
            val manifest = Properties().apply {
                setProperty("app", "virgil"); setProperty("format", FORMAT.toString())
                setProperty("appVersion", appVersion); setProperty("dbVersion", currentDbVersion.toString())
                setProperty("createdAt", clock().toString()); setProperty("dictionaries", includeDictionaries.toString())
            }
            zip.putNextEntry(ZipEntry(MANIFEST)); manifest.store(zip, "Cópia de segurança do Virgil"); zip.closeEntry()
            if (prefsFile.isFile) put("datastore/$PREFS_NAME", prefsFile)
            withDatabaseLocked {
                if (databaseFile.isFile) put("database/$DB_NAME", databaseFile)
                val wal = File(databaseFile.path + "-wal")
                if (wal.isFile && wal.length() > 0) put("database/$DB_NAME-wal", wal)
            }
            booksDir.walkTopDown().filter { it.isFile }.forEach { put("books/" + it.relativeTo(booksDir).invariantSeparatorsPath, it) }
            if (includeDictionaries) dictionaryFiles().forEach { put("dictionaries/" + it.name, it) }
            // só uma exportação que chegou até aqui leva a marca de fim; um .zip fechado no meio de um erro não passa em stage()
            zip.putNextEntry(ZipEntry(END)); zip.write(clock().toString().toByteArray()); zip.closeEntry()
        }
        return done
    }

    private fun dictionaryFiles(): List<File> =
        dictionariesDir.listFiles { f -> f.isFile && !f.name.endsWith(".part") && !f.name.endsWith("-shm") }.orEmpty().sortedBy { it.name }

    // ------------------------------------------------------------------ restauração

    /** Confere e descompacta a cópia numa área à parte. Nada dos dados atuais muda aqui. */
    fun stage(input: InputStream): Staged {
        cancelStaged()
        val tmp = File(restoreRoot, "staged.tmp").apply { deleteRecursively(); mkdirs() }
        var bytes = 0L
        var manifest: Properties? = null
        var complete = false
        try {
            ZipInputStream(BufferedInputStream(input, 1 shl 16)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.replace('\\', '/').trimStart('/')
                    if (e.isDirectory) continue
                    if (name == END) { complete = true; continue }
                    if (name == MANIFEST) { manifest = Properties().apply { load(zip.reader(Charsets.ISO_8859_1)) }; continue }
                    if (name.split('/').any { it == ".." || it.isEmpty() }) throw BackupFormatException("O arquivo tem caminhos inválidos e não foi aberto.")
                    if (ALLOWED.none { name.startsWith(it) }) continue
                    val target = File(tmp, name)
                    if (!target.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) throw BackupFormatException("O arquivo tem caminhos inválidos e não foi aberto.")
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out -> bytes += zip.copyTo(out) }
                }
            }
            val m = manifest ?: throw BackupFormatException("Este arquivo não é uma cópia de segurança do Virgil.")
            if (m.getProperty("app") != "virgil") throw BackupFormatException("Este arquivo não é uma cópia de segurança do Virgil.")
            if ((m.getProperty("format")?.toIntOrNull() ?: 0) > FORMAT) throw BackupFormatException("Esta cópia foi feita por uma versão mais nova do Virgil. Atualize o app para restaurá-la.")
            val db = File(tmp, "database/$DB_NAME")
            if (!db.isFile || !isSqlite(db)) throw BackupFormatException("A cópia está incompleta: falta o banco de dados.")
            val version = sqliteUserVersion(db)
            if (version > currentDbVersion) throw BackupFormatException("Esta cópia foi feita por uma versão mais nova do Virgil. Atualize o app para restaurá-la.")
            if (!complete) throw BackupFormatException("A cópia está incompleta: a exportação não terminou. Exporte de novo.")
            // a marca vem antes da pasta: nunca existe uma área preparada sem dizer o que ela é
            stagedReady.writeText(CHECKED)
            if (!tmp.renameTo(staged)) { stagedReady.delete(); throw IOException("Não foi possível preparar a restauração.") }
            return Staged(manifestOf(m), bytes)
        } catch (e: Throwable) {
            tmp.deleteRecursively()
            if (e is java.util.zip.ZipException) throw BackupFormatException("O arquivo está corrompido ou não é um .zip.")
            throw e
        }
    }

    private fun marker(): String? = runCatching { stagedReady.readText() }.getOrNull()

    /** O leitor confirmou a restauração conferida por [stage]: ela será aplicada na próxima abertura do app. */
    fun confirmStaged(): Boolean {
        if (!staged.isDirectory || marker() != CHECKED) return false
        stagedReady.writeText(CONFIRMED)
        return true
    }

    /** Há uma restauração confirmada (ou a volta aos dados anteriores) esperando a próxima abertura do app? */
    fun hasPending(): Boolean = staged.isDirectory && marker().let { it == CONFIRMED || it == UNDO }

    /** Desiste da restauração preparada. Se era a volta aos dados anteriores, eles voltam a ficar guardados (nada se perde). */
    fun cancelStaged() {
        val m = marker()
        // sem marca não se sabe o que é: na dúvida, guarda como "anterior" em vez de apagar
        if ((m == UNDO || m == null) && staged.isDirectory && !previous.exists()) staged.renameTo(previous)
        stagedReady.delete(); staged.deleteRecursively(); File(restoreRoot, "staged.tmp").deleteRecursively()
    }

    /** A restauração preparada é a volta aos dados anteriores? */
    fun pendingIsUndo(): Boolean = hasPending() && marker() == UNDO

    /** Lê e apaga o resultado da última restauração aplicada (null se não houve nenhuma desde a última leitura). */
    fun takeLastResult(): ApplyResult? {
        val r = runCatching { ApplyResult.valueOf(resultFile.readText().trim()) }.getOrNull()
        resultFile.delete()
        return r
    }

    fun hasPrevious(): Boolean = previous.isDirectory && (previous.listFiles()?.isNotEmpty() == true)

    fun previousBytes(): Long = sizeOf(previous)

    fun deletePrevious() { previous.deleteRecursively() }

    /** Prepara a volta aos dados de antes da última restauração (aplicada na próxima abertura, como uma restauração). */
    fun stageUndo(): Boolean {
        if (!hasPrevious()) return false
        cancelStaged()
        // a marca vem antes de mover: se o app morrer no meio, a pasta volta a ser "anterior" (ver cancelStaged)
        restoreRoot.mkdirs(); stagedReady.writeText(UNDO)
        if (!previous.renameTo(staged)) { stagedReady.delete(); return false }
        return true
    }

    /**
     * Na abertura do app, antes do banco e das preferências: se há uma restauração pronta, guarda os dados atuais em
     * `restore/anterior` e põe os da cópia no lugar. Se algo falhar no meio, desfaz as trocas já feitas.
     * Uma cópia conferida mas não confirmada pelo leitor é descartada sem tocar em nada. O resultado também fica gravado
     * para a tela mostrar ([takeLastResult]).
     */
    fun applyPending(): ApplyResult {
        if (!staged.isDirectory) { stagedReady.delete(); return ApplyResult.NOTHING }
        if (!hasPending()) { cancelStaged(); return ApplyResult.NOTHING }
        val result = swap()
        runCatching { restoreRoot.mkdirs(); resultFile.writeText(result.name) }
        return result
    }

    private fun swap(): ApplyResult {
        val prevTmp = File(restoreRoot, "anterior.tmp")
        // sobra de uma troca interrompida (o app morreu no meio): pode ter dados originais, então é guardada, nunca apagada
        if (prevTmp.listFiles()?.isNotEmpty() == true) prevTmp.renameTo(File(restoreRoot, "interrompida-${clock()}"))
        prevTmp.apply { deleteRecursively(); mkdirs() }
        val moves = ArrayList<Pair<File, File>>()
        fun move(from: File, to: File) {
            if (!from.exists()) return
            to.parentFile?.mkdirs()
            if (to.exists()) to.deleteRecursively()
            if (!from.renameTo(to)) {
                if (from.isDirectory) { from.copyRecursively(to, overwrite = true); from.deleteRecursively() }
                else { from.copyTo(to, overwrite = true); from.delete() }
            }
            moves += from to to
        }
        try {
            // 1. os dados atuais vão para a cópia "anterior"
            move(databaseFile, File(prevTmp, "database/$DB_NAME"))
            move(File(databaseFile.path + "-wal"), File(prevTmp, "database/$DB_NAME-wal"))
            File(databaseFile.path + "-shm").delete()
            File(databaseFile.path + "-journal").delete()
            move(prefsFile, File(prevTmp, "datastore/$PREFS_NAME"))
            move(booksDir, File(prevTmp, "books"))
            val incomingDicts = File(staged, "dictionaries").listFiles().orEmpty()
            for (d in incomingDicts) move(File(dictionariesDir, d.name), File(prevTmp, "dictionaries/${d.name}"))
            // 2. os da cópia vêm para o lugar
            move(File(staged, "database/$DB_NAME"), databaseFile)
            move(File(staged, "database/$DB_NAME-wal"), File(databaseFile.path + "-wal"))
            move(File(staged, "datastore/$PREFS_NAME"), prefsFile)
            move(File(staged, "books"), booksDir)
            booksDir.mkdirs()
            for (d in incomingDicts) move(d, File(dictionariesDir, d.name))
        } catch (e: Throwable) {
            // desfaz na ordem inversa: o leitor continua com os dados que tinha
            for ((from, to) in moves.asReversed()) runCatching {
                if (from.exists()) from.deleteRecursively()
                from.parentFile?.mkdirs()
                if (!to.renameTo(from)) { if (to.isDirectory) to.copyRecursively(from, true) else to.copyTo(from, true) }
            }
            // se era a volta aos dados anteriores, a pasta continua guardada como "anterior"
            cancelStaged(); prevTmp.deleteRecursively()
            return ApplyResult.FAILED
        }
        previous.deleteRecursively()
        prevTmp.renameTo(previous)
        stagedReady.delete(); staged.deleteRecursively()
        return ApplyResult.APPLIED
    }

    // ------------------------------------------------------------------ utilidades

    private fun manifestOf(p: Properties) = Manifest(
        appVersion = p.getProperty("appVersion").orEmpty(),
        dbVersion = p.getProperty("dbVersion")?.toIntOrNull() ?: 0,
        createdAt = p.getProperty("createdAt")?.toLongOrNull() ?: 0L,
        includesDictionaries = p.getProperty("dictionaries") == "true",
    )

    private fun sizeOf(dir: File): Long = if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        const val FORMAT = 1
        const val DB_NAME = "virgil.db"
        const val PREFS_NAME = "virgil_prefs.preferences_pb"
        private const val MANIFEST = "manifest.properties"
        private const val END = "fim"
        private const val UNDO = "desfazer"
        private const val CHECKED = "conferido"
        private const val CONFIRMED = "confirmado"
        private val ALLOWED = listOf("database/", "datastore/", "books/", "dictionaries/")

        internal fun isSqlite(f: File): Boolean = f.inputStream().use { i ->
            val h = ByteArray(16); i.read(h) == 16 && String(h, 0, 15, Charsets.US_ASCII) == "SQLite format 3"
        }

        /** `PRAGMA user_version` lido do cabeçalho do arquivo (bytes 60–63), sem abrir o banco. É a versão do esquema do Room. */
        internal fun sqliteUserVersion(f: File): Int = f.inputStream().use { i ->
            val h = ByteArray(64)
            if (i.read(h) < 64) 0 else ((h[60].toInt() and 0xFF) shl 24) or ((h[61].toInt() and 0xFF) shl 16) or ((h[62].toInt() and 0xFF) shl 8) or (h[63].toInt() and 0xFF)
        }
    }
}
