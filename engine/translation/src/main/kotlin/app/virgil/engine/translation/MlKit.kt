package app.virgil.engine.translation

import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.TranslationEngineKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * Acesso ao tradutor offline do Google ML Kit. O tradutor sempre vai do idioma do livro para o português (pt-BR);
 * cada idioma, o português inclusive, é um modelo (~30 MB) que o usuário baixa antes. Interface para que a lógica
 * de [MlKitTranslator] seja testada sem o Android.
 */
interface MlKitBackend {
    val downloaded: StateFlow<Set<Language>>
    suspend fun translate(from: Language, text: String): String
    suspend fun download(language: Language, wifiOnly: Boolean = true): Result<Unit>
    suspend fun delete(language: Language): Result<Unit>
    suspend fun refresh()
    fun close() {}
}

/**
 * Motor "Google ML Kit": tradução de frases por rede neural offline, rápida (dezenas de milissegundos). O ML Kit não
 * traduz "palavra no contexto" por si só; para palavras o motor traduz o começo da frase até a palavra e o começo
 * sem a palavra, e fica com a diferença ("They talked" → "Eles conversaram"; "They" → "Eles"; diferença: "conversaram").
 * Se a diferença não for limpa, traduz a palavra sozinha. Os resultados não passam pelo cache do motor de IA.
 */
class MlKitTranslator(private val backend: MlKitBackend, private val clock: () -> Long = System::currentTimeMillis) : Translator {
    private val _status = MutableStateFlow<EngineStatus>(EngineStatus.External("Google ML Kit"))
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()
    override val prefersBackgroundWork: Boolean get() = false

    override fun translate(request: TranslationRequest): Flow<TranslationEvent> = flow {
        emit(TranslationEvent.Started)
        val t0 = clock()
        try {
            fun missing() = listOf(request.language, Language.PT_BR).firstOrNull { it !in backend.downloaded.value }
            // O conjunto de idiomas baixados só é lido do ML Kit sob pedido: depois de reabrir o app ele começa vazio.
            if (request.language != Language.PT_BR && missing() != null) runCatching { backend.refresh() }
            val missing = missing()
            if (request.language != Language.PT_BR && missing != null) {
                emit(TranslationEvent.Failed("Baixe o idioma ${missing.displayNamePt} do Google ML Kit em Modelos e armazenamento."))
                return@flow
            }
            val text = when (request.kind) {
                SelectionKind.Word, SelectionKind.Expression -> term(request)
                else -> backend.translate(request.language, request.text)
            }
            if (text.isBlank()) emit(TranslationEvent.Failed("O Google ML Kit não devolveu tradução para este trecho."))
            else emit(TranslationEvent.Done(text.trim(), fromCache = false, millis = clock() - t0))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emit(TranslationEvent.Failed(e.message ?: "Falha no Google ML Kit."))
        }
    }

    private suspend fun term(r: TranslationRequest): String {
        val word = r.text
        suspend fun alone() = backend.translate(r.language, word)
        val context = r.context ?: return clean(alone(), word)
        val m = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])").find(context) ?: return clean(alone(), word)
        val before = context.substring(0, m.range.first).trim()
        if (before.isEmpty()) return clean(alone(), word)
        val withWord = context.substring(0, m.range.last + 1).trim()
        val t1 = norm(backend.translate(r.language, withWord))
        val t0 = norm(backend.translate(r.language, before))
        if (t0.isNotEmpty() && t1.startsWith(t0, ignoreCase = true)) {
            val diff = t1.substring(t0.length).trim().trim(',', ';', ':', '.', '!', '?', '"', '“', '”', '…').trim()
            if (diff.isNotEmpty() && diff.split(' ').size <= 3) return clean(diff, word)
        }
        return clean(alone(), word)
    }

    private fun norm(s: String) = s.trim().trimEnd('.', '!', '?', '…', ',', ';', ':').trim()

    /** Sem pontuação nas pontas e com a mesma caixa inicial da palavra original. */
    private fun clean(s: String, original: String): String {
        val t = s.trim().trim('.', ',', ';', ':', '!', '?', '…', '"', '“', '”').trim()
        return if (original.firstOrNull()?.isLowerCase() == true) t.replaceFirstChar { it.lowercase() } else t
    }

    override fun release() {}
}

/** Escolhe, a cada pedido, o motor de IA (llama.cpp) ou o Google ML Kit, conforme a preferência do usuário. */
class SwitchableTranslator(
    private val llm: Translator,
    private val mlkit: Translator,
    private val kind: Flow<TranslationEngineKind>,
    scope: CoroutineScope,
) : Translator {
    @Volatile private var current: TranslationEngineKind = TranslationEngineKind.Llm
    private val active: Translator get() = if (current == TranslationEngineKind.MlKit) mlkit else llm

    override val status: StateFlow<EngineStatus> = kind
        .flatMapLatest { k -> current = k; if (k == TranslationEngineKind.MlKit) mlkit.status else llm.status }
        .stateIn(scope, SharingStarted.Eagerly, llm.status.value)

    override val prefersBackgroundWork: Boolean get() = active.prefersBackgroundWork
    override fun translate(request: TranslationRequest): Flow<TranslationEvent> = active.translate(request)
    override fun release() { llm.release(); mlkit.release() }
    override fun warmUp(language: Language) { active.warmUp(language) }
}
