package app.virgil.engine.books.parse

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Lê no máximo [limit] bytes. O `readNBytes` do Java só existe no Android a partir da versão 13. */
internal fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 64 * 1024))
    val buffer = ByteArray(16 * 1024)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
