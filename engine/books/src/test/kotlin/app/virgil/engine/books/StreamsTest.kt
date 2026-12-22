package app.virgil.engine.books

import app.virgil.engine.books.parse.readUpTo
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class StreamsTest {
    @Test fun `le ate o limite mesmo quando a origem entrega aos poucos`() {
        val data = ByteArray(50_000) { it.toByte() }
        fun slow() = object : InputStream() {
            private val inner = ByteArrayInputStream(data)
            override fun read() = inner.read()
            override fun read(b: ByteArray, off: Int, len: Int) = inner.read(b, off, minOf(len, 7))
        }
        assertThat(slow().readUpTo(20_001)).isEqualTo(data.copyOf(20_001))
        assertThat(slow().readUpTo(90_000)).isEqualTo(data)
        assertThat(ByteArrayInputStream(ByteArray(0)).readUpTo(10)).isEmpty()
    }
}
