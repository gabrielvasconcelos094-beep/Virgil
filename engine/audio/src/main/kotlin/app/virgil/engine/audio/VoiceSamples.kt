package app.virgil.engine.audio

import app.virgil.core.model.Language
import app.virgil.engine.tts.SentenceSynthesizer
import app.virgil.engine.tts.VoiceCatalog
import app.virgil.engine.tts.WavWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Amostra da voz neural: a mesma frase de teste para todas as vozes, gerada uma vez e guardada em [dir] (cache do app).
 * Carregar o modelo (≈114 MB) leva alguns segundos na primeira vez; depois a amostra toca na hora.
 */
class VoiceSamples(
    private val dir: File,
    private val installed: (Language) -> Boolean,
    private val synthesizer: (Language) -> SentenceSynthesizer?,
) {
    suspend fun neural(language: Language, text: String): File? = withContext(Dispatchers.Default) {
        val m = VoiceCatalog.forLanguage(language) ?: return@withContext null
        if (!installed(language)) return@withContext null
        dir.mkdirs()
        val out = File(dir, "${m.version}-${text.hashCode().toUInt()}.wav")
        if (out.isFile && out.length() > 44) return@withContext out
        val synth = synthesizer(language) ?: return@withContext null
        val pcm = synth.use { it.synthesize(text) }
        if (pcm.samples.isEmpty()) return@withContext null
        val part = File(dir, out.name + ".part")
        WavWriter.create(part, pcm.sampleRate).use { it.write(pcm.samples) }
        if (!part.renameTo(out)) { part.copyTo(out, overwrite = true); part.delete() }
        out
    }
}
