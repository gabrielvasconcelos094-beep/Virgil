package app.virgil.core.modelpack

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/** Baixa um arquivo de um pacote com retomada (HTTP Range) e confere o SHA-256 antes de entregar. */
class PackDownloader(private val userAgent: String = "Virgil-Android") {
    sealed interface Outcome {
        data object Done : Outcome
        data object Cancelled : Outcome
        /** O arquivo baixado não bate com o SHA-256 do catálogo; foi apagado. */
        data object Corrupt : Outcome
    }

    /**
     * Grava em [dest]. Se existir `dest.part` de uma tentativa anterior, continua dele. Erros de rede viram [IOException]
     * (o chamador decide tentar de novo; o parcial é mantido).
     */
    fun download(file: PackFile, dest: File, isCancelled: () -> Boolean = { false }, onProgress: (Long) -> Unit = {}): Outcome {
        val url = file.url ?: throw IOException("sem URL para ${file.path}")
        if (dest.isFile && dest.length() == file.sizeBytes && sha256Hex(dest) == file.sha256) { onProgress(file.sizeBytes); return Outcome.Done }
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        var offset = part.length().coerceAtMost(file.sizeBytes)
        if (offset < file.sizeBytes) {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 30_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_OK && offset > 0) offset = 0   // o servidor ignorou o Range: recomeça
                else if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) throw IOException("HTTP $code")
                RandomAccessFile(part, "rw").use { raf ->
                    raf.setLength(offset); raf.seek(offset)
                    conn.inputStream.use { input ->
                        val buf = ByteArray(256 * 1024)
                        var last = 0L
                        while (!isCancelled()) {
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n); offset += n
                            if (offset - last >= 1L shl 20) { last = offset; onProgress(offset) }
                        }
                    }
                }
            } finally { conn.disconnect() }
            if (isCancelled()) return Outcome.Cancelled
            if (offset < file.sizeBytes) throw IOException("conexão interrompida")
        }
        onProgress(file.sizeBytes)
        if (sha256Hex(part) != file.sha256) { part.delete(); return Outcome.Corrupt }
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("não foi possível gravar ${dest.name}")
        return Outcome.Done
    }
}
