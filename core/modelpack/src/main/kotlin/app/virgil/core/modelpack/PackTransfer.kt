package app.virgil.core.modelpack

import java.io.File

/** Catálogo dos pacotes que este app sabe executar. */
fun interface PackCatalog {
    fun find(id: String): PackManifest?
}

sealed interface ImportResult {
    data class Imported(val manifest: PackManifest) : ImportResult
    /** Motivo em português, pronto para a interface. */
    data class Rejected(val reason: Reason, val message: String) : ImportResult
}

enum class Reason { NoManifest, BadManifest, NewerSchema, UnknownModel, WrongVersion, WrongFiles, MissingFile, Corrupt, NoSpace, Io }

/** Resultado da inspeção de uma pasta antes de importar. */
sealed interface Inspection {
    data class Ok(val manifest: PackManifest, val known: PackManifest) : Inspection
    data class Bad(val rejected: ImportResult.Rejected) : Inspection
}

object PackTransfer {
    /** Pasta de exportação de um pacote: o nome diz o que é, o `manifest.json` é quem manda. */
    fun folderName(m: PackManifest) = "virgil-${m.id}-${m.version}"

    /**
     * Grava em [sink] o manifesto e os arquivos do pacote, lidos de [fileOf] (caminho do manifesto → arquivo local).
     * Verifica o SHA-256 de cada arquivo ENquanto copia: se o arquivo local estiver corrompido, a exportação falha em
     * vez de gerar um backup inútil.
     */
    fun export(manifest: PackManifest, fileOf: (PackFile) -> File, sink: PackSink, onBytes: (done: Long, total: Long) -> Unit = { _, _ -> }): ImportResult {
        val total = manifest.totalBytes
        var done = 0L
        for (f in manifest.files) {
            val src = fileOf(f)
            if (!src.isFile) return ImportResult.Rejected(Reason.MissingFile, "Falta o arquivo ${f.path} deste modelo no aparelho.")
            val base = done
            val hash = src.inputStream().use { i -> sink.create(f.path).use { o -> copyHashing(i, o) { b -> onBytes(base + b, total) } } }
            if (hash != f.sha256) return ImportResult.Rejected(Reason.Corrupt, "O arquivo ${f.path} está corrompido neste aparelho; baixe o modelo de novo antes de exportar.")
            done += f.sizeBytes
        }
        sink.create(PackManifest.FILE_NAME).use { it.write(manifest.toJson().toByteArray()) }
        return ImportResult.Imported(manifest)
    }

    /** Lê e confere o manifesto de uma pasta exportada (sem copiar nada). */
    fun inspect(source: PackSource, catalog: PackCatalog): Inspection {
        val text = source.open(PackManifest.FILE_NAME)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: return Inspection.Bad(ImportResult.Rejected(Reason.NoManifest, "Essa pasta não tem manifest.json: não é um modelo exportado pelo Virgil."))
        val m = runCatching { PackManifest.parse(text) }.getOrNull()
            ?: return Inspection.Bad(ImportResult.Rejected(Reason.BadManifest, "O manifest.json está ilegível."))
        if (m.schema > PackManifest.SCHEMA) return Inspection.Bad(ImportResult.Rejected(Reason.NewerSchema, "Esse modelo foi exportado por uma versão mais nova do Virgil. Atualize o app para importá-lo."))
        val known = catalog.find(m.id)
            ?: return Inspection.Bad(ImportResult.Rejected(Reason.UnknownModel, "“${m.title}” não é um modelo que esta versão do Virgil sabe usar."))
        if (m.version != known.version) return Inspection.Bad(ImportResult.Rejected(Reason.WrongVersion, "Versão ${m.version} de “${m.title}”; esta versão do Virgil usa a ${known.version}."))
        val a = m.files.map { "${it.path}|${it.sizeBytes}|${it.sha256}" }.sorted()
        val b = known.files.map { "${it.path}|${it.sizeBytes}|${it.sha256}" }.sorted()
        if (a != b) return Inspection.Bad(ImportResult.Rejected(Reason.WrongFiles, "Os arquivos de “${m.title}” não são os que o Virgil espera (modelo adulterado ou de outra edição)."))
        return Inspection.Ok(m, known)
    }

    /**
     * Importa para [destDir]: confere o espaço livre, copia cada arquivo para um temporário calculando o SHA-256 e só
     * então renomeia — um arquivo parcial ou corrompido nunca ocupa o nome definitivo. Em qualquer falha, os
     * temporários são apagados.
     */
    fun import(source: PackSource, catalog: PackCatalog, destDir: File, freeBytes: Long, onBytes: (done: Long, total: Long) -> Unit = { _, _ -> }): ImportResult {
        val ok = when (val i = inspect(source, catalog)) { is Inspection.Bad -> return i.rejected; is Inspection.Ok -> i }
        val m = ok.known
        val already = m.files.sumOf { f -> File(destDir, f.path).takeIf { it.isFile && it.length() == f.sizeBytes }?.length() ?: 0L }
        val need = m.totalBytes - already
        if (need > 0 && freeBytes < need + SAFETY_MARGIN) return ImportResult.Rejected(Reason.NoSpace, "Falta espaço: o modelo precisa de ${need / 1_000_000} MB livres e o aparelho tem ${freeBytes / 1_000_000} MB.")
        destDir.mkdirs()
        val temps = ArrayList<File>()
        var done = 0L
        try {
            for (f in m.files) {
                val target = File(destDir, f.path)
                if (target.isFile && target.length() == f.sizeBytes && sha256Hex(target) == f.sha256) { done += f.sizeBytes; continue }
                val input = source.open(f.path) ?: return ImportResult.Rejected(Reason.MissingFile, "Falta o arquivo ${f.path} na pasta escolhida.")
                target.parentFile?.mkdirs()
                val tmp = File(target.path + ".importando").also { temps += it }
                val base = done
                val hash = input.use { i -> tmp.outputStream().use { o -> copyHashing(i, o) { b -> onBytes(base + b, m.totalBytes) } } }
                if (hash != f.sha256 || tmp.length() != f.sizeBytes) return ImportResult.Rejected(Reason.Corrupt, "O arquivo ${f.path} está corrompido (o SHA-256 não confere). Nada foi instalado.")
                done += f.sizeBytes
            }
            for (f in m.files) {
                val tmp = File(File(destDir, f.path).path + ".importando")
                if (tmp.exists()) { val t = File(destDir, f.path); t.delete(); check(tmp.renameTo(t)) { "não foi possível gravar ${f.path}" } }
            }
            return ImportResult.Imported(m)
        } catch (e: java.io.IOException) {
            return ImportResult.Rejected(Reason.Io, "Erro de leitura ou gravação: ${e.message}")
        } finally {
            temps.forEach { it.delete() }
        }
    }

    const val SAFETY_MARGIN = 64L * 1024 * 1024
}
