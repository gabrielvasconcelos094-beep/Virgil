package app.virgil.engine.speech

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import app.virgil.core.model.Language
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Mecanismo de voz do próprio Android (android.speech.tts.TextToSpeech).
 *
 * - Usa o mecanismo padrão do aparelho (normalmente "Serviços de fala do Google").
 * - Seleciona, por idioma, uma voz da variante certa (en-GB, es-ES, pt-BR…), preferindo vozes
 *   que não exigem rede e de maior qualidade; o Virgil nunca envia texto à internet por conta
 *   própria, mas uma voz "de rede" do sistema enviaria — por isso elas só são usadas se o usuário
 *   escolher explicitamente.
 * - Não fornece transcrição fonética (a API não expõe fonemas); o IPA vem de [app.virgil.engine.speech.IpaDictionary].
 */
class AndroidSpeechEngine(context: Context) : SpeechEngine {
    private val _ready = MutableStateFlow(false)
    override val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val _speaking = MutableStateFlow<String?>(null)
    override val speaking: StateFlow<String?> = _speaking.asStateFlow()
    private var initFailed = false
    private var pending: (() -> Unit)? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            _ready.value = true
            pending?.invoke(); pending = null
        } else {
            initFailed = true
        }
    }

    // Fila de leitura de capítulo: o sistema recebe poucos trechos de cada vez (uma fila de milhares pesa no serviço de voz).
    private val lock = Any()
    private val queue = ArrayDeque<SpeechItem>()
    /** Trechos já entregues ao sistema e ainda não concluídos. Um aviso de trecho que não está aqui (cancelado por um novo pedido) é ignorado. */
    private val inFlight = LinkedHashSet<String>()

    private fun finished(utteranceId: String?) {
        synchronized(lock) {
            if (utteranceId == null || !inFlight.remove(utteranceId)) return
            refill()
            if (queue.isEmpty() && inFlight.isEmpty()) _speaking.value = null
        }
    }

    private fun enqueue(item: SpeechItem, mode: Int) {
        inFlight += item.id
        tts.speak(item.text, mode, Bundle(), item.id)
    }

    private fun refill() {
        while (inFlight.size < QUEUE_WINDOW && queue.isNotEmpty()) enqueue(queue.removeFirst(), TextToSpeech.QUEUE_ADD)
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { _speaking.value = utteranceId }
            override fun onDone(utteranceId: String?) = finished(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })
    }

    override fun availability(language: Language): VoiceAvailability {
        if (initFailed) return VoiceAvailability.Unavailable
        if (!_ready.value) return VoiceAvailability.Unavailable
        return when (tts.isLanguageAvailable(locale(language))) {
            TextToSpeech.LANG_COUNTRY_AVAILABLE, TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE, TextToSpeech.LANG_AVAILABLE ->
                if (bestVoice(language, null) != null || tts.voices.isNullOrEmpty()) VoiceAvailability.Ready else VoiceAvailability.MissingData
            TextToSpeech.LANG_MISSING_DATA -> VoiceAvailability.MissingData
            else -> VoiceAvailability.NotSupported
        }
    }

    override fun voices(language: Language): List<VoiceOption> {
        if (!_ready.value) return emptyList()
        return candidates(language).map { v ->
            VoiceOption(v.name, label(v), language, offline = !v.isNetworkConnectionRequired && !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED), quality = v.quality)
        }
    }

    override fun speak(text: String, language: Language, rate: Float, voiceId: String?, id: String) {
        val action = {
            val voice = bestVoice(language, voiceId)
            if (voice != null) tts.voice = voice else tts.language = locale(language)
            tts.setSpeechRate(rate.coerceIn(0.3f, 2f))
            synchronized(lock) { queue.clear(); inFlight.clear(); enqueue(SpeechItem(id, text), TextToSpeech.QUEUE_FLUSH) }
            Unit
        }
        if (_ready.value) action() else pending = action // primeira fala antes da inicialização terminar
    }

    override fun speakQueue(items: List<SpeechItem>, language: Language, rate: Float, voiceId: String?) {
        if (items.isEmpty()) return
        val action = {
            val voice = bestVoice(language, voiceId)
            if (voice != null) tts.voice = voice else tts.language = locale(language)
            tts.setSpeechRate(rate.coerceIn(0.3f, 2f))
            synchronized(lock) {
                queue.clear(); inFlight.clear(); queue.addAll(items)
                enqueue(queue.removeFirst(), TextToSpeech.QUEUE_FLUSH)
                refill()
            }
            Unit
        }
        if (_ready.value) action() else pending = action
    }

    override fun resolvedVoice(language: Language, voiceId: String?): String? = if (_ready.value) bestVoice(language, voiceId)?.name else null

    override fun stop() { synchronized(lock) { queue.clear(); inFlight.clear() }; tts.stop(); _speaking.value = null }
    override fun shutdown() { tts.shutdown() }

    private fun candidates(language: Language): List<Voice> {
        val target = locale(language)
        return tts.voices.orEmpty().filter { v ->
            v.locale.language == target.language && (target.country.isEmpty() || v.locale.country == target.country)
        }
    }

    private fun bestVoice(language: Language, voiceId: String?): Voice? = pickVoice(tts.voices.orEmpty(), language, voiceId)

    private fun label(v: Voice): String {
        val q = when {
            v.quality >= Voice.QUALITY_VERY_HIGH -> "qualidade muito alta"
            v.quality >= Voice.QUALITY_HIGH -> "qualidade alta"
            else -> "qualidade normal"
        }
        val net = if (v.isNetworkConnectionRequired) " · requer internet" else ""
        return "${v.name.substringAfterLast('-').ifBlank { v.name }} · $q$net"
    }

    companion object {
        private const val QUEUE_WINDOW = 3

        /** Voz escolhida pelo usuário, ou a melhor voz offline da variante certa (compartilhado com a geração de áudio de capítulo). */
        fun pickVoice(all: Collection<Voice>, language: Language, voiceId: String?): Voice? {
            val target = locale(language)
            val list = all.filter { v -> v.locale.language == target.language && (target.country.isEmpty() || v.locale.country == target.country) }
            voiceId?.let { id -> list.firstOrNull { it.name == id }?.let { return it } }
            // Desempate por nome: a ordem do conjunto de vozes do sistema não é estável, e a "automática" não pode mudar de voz sozinha.
            return list.filter { !it.isNetworkConnectionRequired && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                .sortedWith(compareByDescending<Voice> { it.quality - it.latency / 100 }.thenBy { it.name })
                .firstOrNull()
        }

        /** Variante de cada idioma do Virgil (britânico para o inglês, Espanha para o espanhol). */
        fun locale(language: Language): Locale = when (language) {
            Language.EN_GB -> Locale.UK
            Language.FR -> Locale.FRANCE
            Language.DE -> Locale.GERMANY
            Language.IT -> Locale.ITALY
            Language.ES -> Locale.forLanguageTag("es-ES")
            Language.PT_BR -> Locale.forLanguageTag("pt-BR")
        }
    }
}
