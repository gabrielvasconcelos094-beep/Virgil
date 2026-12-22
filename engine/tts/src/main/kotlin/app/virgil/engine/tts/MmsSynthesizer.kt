package app.virgil.engine.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.virgil.core.model.Language
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.LongBuffer
import java.text.Normalizer

/** Sintetizador de uma frase por vez. Implementações: voz MMS (ONNX) e voz do sistema (Android). */
interface SentenceSynthesizer : AutoCloseable {
    /** Texto já em ordem de leitura; devolve o áudio dessa frase. */
    suspend fun synthesize(text: String): Pcm
    override fun close() {}
}

/**
 * Tokenizador do MMS-TTS (VITS por grafemas, sem fonemizador): minúsculas, cada caractere do vocabulário vira seu id,
 * caracteres fora do vocabulário são descartados, e o id 0 ("blank") entra antes, entre e depois de todos os ids.
 */
class MmsTokenizer(private val vocab: Map<String, Int>) {
    /** Quantas letras/dígitos fora do vocabulário foram descartados (pontuação não conta: o modelo não a tem). */
    var dropped: Long = 0
        private set

    /** Os primeiros caracteres distintos descartados (diagnóstico). */
    val droppedSample: Set<String> get() = sample
    private val sample = LinkedHashSet<String>()

    fun encode(text: String): LongArray {
        val t = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
        val ids = ArrayList<Long>()
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i); val ch = String(Character.toChars(cp)); i += Character.charCount(cp)
            val id = vocab[ch]
            if (id != null) ids += id.toLong() else if (ch.any { it.isLetterOrDigit() }) { dropped++; if (sample.size < 12) sample += ch }
        }
        val out = LongArray(ids.size * 2 + 1)
        ids.forEachIndexed { k, id -> out[2 * k + 1] = id }
        return out
    }

    companion object {
        fun load(vocabJson: File): MmsTokenizer = MmsTokenizer(
            Json.parseToJsonElement(vocabJson.readText()).jsonObject.mapValues { it.value.jsonPrimitive.content.toInt() },
        )
    }
}

/**
 * Voz neural offline MMS-TTS (Meta, VITS) executada pelo ONNX Runtime. [dir] contém `vocab.json`, `config.json` e
 * `onnx/model.onnx` (fp32 — a variante int8 foi medida mais lenta e pior, ver ADR-0010). A inferência tem aleatoriedade
 * interna (duração e ruído do VITS): a mesma frase soa um pouco diferente a cada geração.
 */
class MmsSynthesizer(private val dir: File, val language: Language, private val threads: Int = 4) : SentenceSynthesizer {
    private val env = OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }   // o app não envia dados de uso
    private val tokenizer = MmsTokenizer.load(File(dir, "vocab.json"))
    private val sampleRate: Int = runCatching {
        Json.parseToJsonElement(File(dir, "config.json").readText()).jsonObject["sampling_rate"]?.jsonPrimitive?.intOrNull
    }.getOrNull() ?: 16_000
    private val session: OrtSession by lazy {
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }
        env.createSession(File(dir, "onnx/model.onnx").absolutePath, opts)
    }

    val droppedChars: Long get() = tokenizer.dropped
    val droppedSample: Set<String> get() = tokenizer.droppedSample

    override suspend fun synthesize(text: String): Pcm {
        val ids = tokenizer.encode(SpeechNormalizer.normalize(text, language))
        if (ids.size <= 1) return Pcm(sampleRate, ShortArray(0))
        val shape = longArrayOf(1, ids.size.toLong())
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { input ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape).use { mask ->
                session.run(mapOf("input_ids" to input, "attention_mask" to mask)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val wave = (result.get("waveform").get().value as Array<FloatArray>)[0]
                    return Pcm(sampleRate, Wav.floatToPcm16(wave))
                }
            }
        }
    }

    override fun close() { runCatching { session.close() } }
}
