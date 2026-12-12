package app.virgil.engine.tts

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** PCM de 16 bits, mono, já decodificado. */
class Pcm(val sampleRate: Int, val samples: ShortArray) {
    val durationMs: Long get() = samples.size * 1000L / sampleRate
}

/** Cabeçalho de um WAV PCM lido do disco. */
data class WavInfo(val sampleRate: Int, val channels: Int, val bitsPerSample: Int, val dataOffset: Long, val dataBytes: Long) {
    val durationMs: Long get() = dataBytes * 1000L / (sampleRate.toLong() * channels * (bitsPerSample / 8))
}

object Wav {
    const val HEADER_BYTES = 44L

    /** Lê o cabeçalho (aceita blocos extras como LIST antes de "data"). Só PCM inteiro de 16 bits. */
    fun info(file: File): WavInfo = RandomAccessFile(file, "r").use { f ->
        require(f.length() >= HEADER_BYTES) { "WAV curto demais: ${file.name}" }
        val head = ByteArray(12).also { f.readFully(it) }
        require(String(head, 0, 4) == "RIFF" && String(head, 8, 4) == "WAVE") { "não é WAV: ${file.name}" }
        var rate = 0; var channels = 0; var bits = 0; var format = 0
        while (f.filePointer + 8 <= f.length()) {
            val h = ByteArray(8).also { f.readFully(it) }
            val id = String(h, 0, 4)
            val size = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            when (id) {
                "fmt " -> {
                    val b = ByteArray(size.toInt()).also { f.readFully(it) }
                    val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
                    format = bb.short.toInt() and 0xFFFF; channels = bb.short.toInt(); rate = bb.int; bb.int; bb.short; bits = bb.short.toInt()
                    if (size % 2 == 1L) f.skipBytes(1)
                }
                "data" -> {
                    require(format == 1 && bits == 16) { "só PCM de 16 bits é suportado (formato $format, $bits bits)" }
                    val real = minOf(size, f.length() - f.filePointer)   // escritores em fluxo podem deixar o tamanho zerado
                    return WavInfo(rate, channels, bits, f.filePointer, real)
                }
                else -> f.seek(f.filePointer + size + (size and 1))
            }
        }
        error("WAV sem bloco data: ${file.name}")
    }

    /** Lê o PCM como mono (canais extras são misturados pela média). */
    fun read(file: File): Pcm {
        val i = info(file)
        val bytes = ByteArray(i.dataBytes.toInt())
        RandomAccessFile(file, "r").use { it.seek(i.dataOffset); it.readFully(bytes) }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val frames = bytes.size / (2 * i.channels)
        val out = ShortArray(frames)
        for (n in 0 until frames) {
            var sum = 0
            repeat(i.channels) { sum += bb.short.toInt() }
            out[n] = (sum / i.channels).toShort()
        }
        return Pcm(i.sampleRate, out)
    }

    fun floatToPcm16(x: FloatArray): ShortArray = ShortArray(x.size) { (x[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
}

/**
 * Escritor de WAV em fluxo: grava o PCM à medida que chega e corrige o cabeçalho ao fechar (ou a cada [sync], para
 * que um arquivo parcial seja legível). Pode ser reaberto para continuar uma geração interrompida.
 */
class WavWriter private constructor(private val raf: RandomAccessFile, val sampleRate: Int, private var dataBytes: Long) : AutoCloseable {
    val bytesWritten: Long get() = dataBytes
    val durationMs: Long get() = dataBytes * 1000L / (sampleRate * 2L)

    fun write(samples: ShortArray) {
        val bb = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { bb.putShort(it) }
        raf.seek(Wav.HEADER_BYTES + dataBytes)
        raf.write(bb.array())
        dataBytes += bb.capacity()
    }

    fun writeSilence(ms: Int) = write(ShortArray(sampleRate * ms / 1000))

    /** Atualiza o cabeçalho com o tamanho atual. */
    fun sync() {
        raf.seek(0)
        raf.write(header(sampleRate, dataBytes))
    }

    override fun close() { sync(); raf.close() }

    companion object {
        private fun header(rate: Int, dataBytes: Long): ByteArray {
            val bb = ByteBuffer.allocate(Wav.HEADER_BYTES.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray()).putInt((36 + dataBytes).toInt()).put("WAVE".toByteArray())
            bb.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            bb.put("data".toByteArray()).putInt(dataBytes.toInt())
            return bb.array()
        }

        fun create(file: File, sampleRate: Int): WavWriter {
            file.parentFile?.mkdirs()
            val raf = RandomAccessFile(file, "rw").also { it.setLength(0) }
            return WavWriter(raf, sampleRate, 0).also { it.sync() }
        }

        /** Continua um arquivo existente, descartando o que passar de [keepDataBytes] (par). */
        fun resume(file: File, sampleRate: Int, keepDataBytes: Long): WavWriter {
            val raf = RandomAccessFile(file, "rw")
            val keep = keepDataBytes - keepDataBytes % 2
            require(raf.length() >= Wav.HEADER_BYTES + keep) { "arquivo parcial menor que o ponto de retomada" }
            raf.setLength(Wav.HEADER_BYTES + keep)
            return WavWriter(raf, sampleRate, keep)
        }
    }
}
