package app.virgil.core.modelpack

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress

/** Servidor HTTP local com suporte a Range: o mesmo código de download do app, sem internet. */
class PackDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: HttpServer
    private val data = ByteArray(3_000_000) { (it * 31 % 251).toByte() }
    private var honorRange = true
    private var cutAfter = -1
    private val ranges = mutableListOf<String?>()

    @Before fun up() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/f") { ex ->
            val range = ex.requestHeaders.getFirst("Range"); ranges += range
            val from = if (honorRange && range != null) range.removePrefix("bytes=").removeSuffix("-").toInt() else 0
            val body = data.copyOfRange(from, data.size)
            ex.sendResponseHeaders(if (from > 0) 206 else 200, body.size.toLong())
            ex.responseBody.use { o ->
                if (cutAfter in 0 until body.size) { o.write(body, 0, cutAfter); o.flush(); ex.close(); return@createContext }
                o.write(body)
            }
        }
        server.start()
    }

    @After fun down() = server.stop(0)

    private fun spec(sha: String = sha256Hex(data.inputStream())) = PackFile("m.bin", data.size.toLong(), sha, "http://127.0.0.1:${server.address.port}/f")

    @Test fun `baixa, confere o hash e entrega o arquivo`() {
        val dest = File(tmp.root, "m.bin")
        assertThat(PackDownloader().download(spec(), dest)).isEqualTo(PackDownloader.Outcome.Done)
        assertThat(dest.readBytes().contentEquals(data)).isTrue()
        assertThat(File(dest.path + ".part").exists()).isFalse()
    }

    @Test fun `conexao cortada deixa o parcial e a proxima tentativa continua com Range`() {
        val dest = File(tmp.root, "m.bin")
        cutAfter = 1_200_000
        runCatching { PackDownloader().download(spec(), dest) }.also { assertThat(it.exceptionOrNull()).isInstanceOf(IOException::class.java) }
        assertThat(File(dest.path + ".part").length()).isEqualTo(1_200_000)
        cutAfter = -1; ranges.clear()
        assertThat(PackDownloader().download(spec(), dest)).isEqualTo(PackDownloader.Outcome.Done)
        assertThat(ranges.single()).isEqualTo("bytes=1200000-")
        assertThat(dest.readBytes().contentEquals(data)).isTrue()
    }

    @Test fun `servidor que ignora Range recomeca do zero sem corromper`() {
        val dest = File(tmp.root, "m.bin")
        cutAfter = 500_000
        runCatching { PackDownloader().download(spec(), dest) }
        cutAfter = -1; honorRange = false
        assertThat(PackDownloader().download(spec(), dest)).isEqualTo(PackDownloader.Outcome.Done)
        assertThat(dest.readBytes().contentEquals(data)).isTrue()
    }

    @Test fun `hash errado descarta o arquivo`() {
        val dest = File(tmp.root, "m.bin")
        assertThat(PackDownloader().download(spec(sha = "0".repeat(64)), dest)).isEqualTo(PackDownloader.Outcome.Corrupt)
        assertThat(dest.exists() || File(dest.path + ".part").exists()).isFalse()
    }

    @Test fun `cancelar mantem o parcial`() {
        val dest = File(tmp.root, "m.bin")
        var calls = 0
        val r = PackDownloader().download(spec(), dest, isCancelled = { calls++ > 0 })
        assertThat(r).isEqualTo(PackDownloader.Outcome.Cancelled)
        assertThat(dest.exists()).isFalse()
    }

    @Test fun `arquivo ja instalado e correto nao baixa de novo`() {
        val dest = File(tmp.root, "m.bin").also { it.writeBytes(data) }
        ranges.clear()
        assertThat(PackDownloader().download(spec(), dest)).isEqualTo(PackDownloader.Outcome.Done)
        assertThat(ranges).isEmpty()
    }
}
