package app.virgil.engine.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.virgil.core.model.Language
import app.virgil.engine.speech.AndroidSpeechEngine
import app.virgil.engine.tts.Pcm
import app.virgil.engine.tts.SentenceSynthesizer
import app.virgil.engine.tts.Wav
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Gera o áudio com o mecanismo de voz do Android (TextToSpeech.synthesizeToFile), frase a frase, usando a mesma escolha
 * de voz da pronúncia (a melhor voz offline da variante certa, ou a que o usuário escolheu). Usa uma instância própria de
 * TextToSpeech, para não interromper a pronúncia de palavras. Cada trecho tem até ~220 caracteres, bem abaixo do limite
 * `getMaxSpeechInputLength()`.
 */
class SystemSentenceSynthesizer(
    context: Context,
    private val language: Language,
    private val voiceId: String? = null,
    private val rate: Float = 1f,
) : SentenceSynthesizer {
    private val cache = File(context.cacheDir, "tts-chapter").apply { mkdirs() }
    private val ready = CompletableDeferred<Boolean>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    private var configured = false

    /** Nome da voz efetivamente usada (gravado no registro do áudio). Só vale depois da primeira síntese. */
    var usedVoice: String = voiceId ?: "padrão do sistema"
        private set

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { pending[utteranceId]?.complete(true) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { pending[utteranceId]?.complete(false) }
            override fun onError(utteranceId: String?, errorCode: Int) { pending[utteranceId]?.complete(false) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { pending[utteranceId]?.complete(false) }
        })
    }

    /**
     * Espera o mecanismo iniciar, fixa a voz (a escolhida ou a automática, com desempate estável) e devolve o nome dela.
     * Chamada antes de montar a chave de retomada: um capítulo retomado com outra voz teria duas vozes no mesmo arquivo.
     */
    suspend fun prepare(): String {
        check(ready.await()) { "O mecanismo de voz do Android não iniciou neste aparelho." }
        if (!configured) {
            val voice = AndroidSpeechEngine.pickVoice(tts.voices.orEmpty(), language, voiceId)
            if (voice != null) { tts.voice = voice; usedVoice = voice.name } else tts.language = AndroidSpeechEngine.locale(language)
            tts.setSpeechRate(rate.coerceIn(0.5f, 2f))
            configured = true
        }
        return usedVoice
    }

    override suspend fun synthesize(text: String): Pcm {
        prepare()
        val id = UUID.randomUUID().toString()
        val out = File(cache, "$id.wav")
        val done = CompletableDeferred<Boolean>().also { pending[id] = it }
        try {
            check(tts.synthesizeToFile(text, Bundle(), out, id) == TextToSpeech.SUCCESS) { "O mecanismo de voz recusou o texto." }
            val ok = withTimeout(120_000) { done.await() }
            check(ok && out.length() > Wav.HEADER_BYTES) { "O mecanismo de voz não conseguiu gerar este trecho." }
            return Wav.read(out)
        } finally {
            pending.remove(id); out.delete()
        }
    }

    override fun close() { runCatching { tts.stop(); tts.shutdown() } }
}
