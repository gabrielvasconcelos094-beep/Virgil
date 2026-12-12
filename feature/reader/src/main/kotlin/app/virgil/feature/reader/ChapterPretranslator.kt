package app.virgil.feature.reader

import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

data class PretranslationState(
    val bookId: Long = 0,
    val chapterIndex: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
    val running: Boolean = false,
    val finished: Boolean = false,
    val error: String? = null,
) {
    val fraction: Float get() = if (total == 0) 0f else done.toFloat() / total
}

/**
 * "Traduzir o capítulo agora": percorre o capítulo e pede ao motor a tradução de cada frase e de cada palavra no contexto
 * da sua frase, com os mesmos pedidos que o toque faz. Os resultados ficam no cache do motor; depois disso, tocar numa
 * palavra ou passar de frase só lê o cache (sem esperar o modelo). Enquanto roda, o motor atende um pedido por vez,
 * então um toque do leitor espera o item em andamento terminar (cerca de um segundo).
 * Vale enquanto o app está aberto: não há serviço em segundo plano. O que já foi traduzido não se perde ao parar.
 */
class ChapterPretranslator(private val translator: Translator, private val scope: CoroutineScope) {
    /** Só o motor lento (IA) se beneficia de traduzir à frente; com o ML Kit, a tradução é instantânea e nada é guardado. */
    val available: Boolean get() = translator.prefersBackgroundWork

    private val _state = MutableStateFlow(PretranslationState())
    val state: StateFlow<PretranslationState> = _state.asStateFlow()
    private var job: Job? = null

    /** Itens do capítulo na ordem de leitura, a partir de [fromBlock]: cada frase e depois suas palavras. */
    internal data class Item(val request: TranslationRequest, val blockIndex: Int = 0)

    internal fun plan(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int): List<Item> {
        val seg = TextSegmenter(language)
        val out = ArrayList<Item>()
        doc.blocks.forEachIndexed { bi, b ->
            if (bi < fromBlock || b.type == BlockType.Image || b.type == BlockType.Separator || b.text.isBlank()) return@forEachIndexed
            if (b.type == BlockType.Heading) {
                val t = b.text.trim()
                out += Item(TranslationRequest(SelectionKind.Sentence, language, t, null, bookId, chapterIndex, background = true), bi)
                return@forEachIndexed
            }
            for (r in seg.sentences(b.text)) {
                val sentence = b.text.substring(r.first, r.last + 1)
                out += Item(TranslationRequest(SelectionKind.Sentence, language, sentence, null, bookId, chapterIndex, background = true), bi)
                for (w in seg.words(sentence)) {
                    val word = sentence.substring(w.first, w.last + 1)
                    if (word.count { it.isLetter() } < 3) continue
                    out += Item(TranslationRequest(SelectionKind.Word, language, word, sentence, bookId, chapterIndex, background = true), bi)
                }
            }
        }
        // a mesma palavra na mesma frase só é pedida uma vez
        return out.distinctBy { it.request.kind to (it.request.text to it.request.context) }
    }

    fun start(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int = 0) {
        if (!translator.prefersBackgroundWork || _state.value.running) return
        val status = translator.status.value
        if (status is EngineStatus.NoModel || status is EngineStatus.Unsupported) {
            _state.value = PretranslationState(bookId, chapterIndex, error = "Instale um modelo de tradução para traduzir o capítulo.")
            return
        }
        val items = plan(bookId, chapterIndex, language, doc, fromBlock)
        _state.value = PretranslationState(bookId, chapterIndex, total = items.size, running = true)
        job = scope.launch {
            try {
                var done = 0
                for (item in items) {
                    var last: TranslationEvent? = null
                    var tries = 0
                    // Um toque do leitor interrompe o item em andamento (o fluxo fecha sem resultado): espera e tenta de novo.
                    while (last == null && tries++ < 20) {
                        last = translator.translate(item.request).firstOrNull { it is TranslationEvent.Done || it is TranslationEvent.Failed }
                        if (last == null) delay(400)
                    }
                    if (last == null) { _state.value = _state.value.copy(running = false, error = "A tradução foi interrompida várias vezes. Tente de novo."); return@launch }
                    if (last is TranslationEvent.Failed) {
                        _state.value = _state.value.copy(running = false, error = last.message)
                        return@launch
                    }
                    done++
                    if (done % 3 == 0 || done == items.size) _state.value = _state.value.copy(done = done)
                }
                _state.value = _state.value.copy(done = items.size, running = false, finished = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(running = false, error = e.message ?: "Falha ao traduzir o capítulo.")
            }
        }
    }

    private var windowJob: Job? = null
    private var windowKey: Triple<Long, Int, Int>? = null

    /**
     * Janela que acompanha a leitura: mantém traduzidos o bloco atual e os [ahead] seguintes (frases e palavras). Chamada
     * toda vez que a posição muda, é barata se nada mudou; o que já está no cache do motor volta na hora. O cache é em
     * disco (limitado pelo próprio motor), então não há o que "apagar" atrás da posição. [paused] (cartão de consulta
     * aberto) cancela o trabalho em andamento para o toque não esperar na fila.
     */
    fun follow(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, block: Int, paused: Boolean, ahead: Int = 3) {
        if (!translator.prefersBackgroundWork) return
        if (paused || _state.value.running) { if (paused) { windowJob?.cancel(); windowKey = null }; return }
        val status = translator.status.value
        if (status is EngineStatus.NoModel || status is EngineStatus.Unsupported) return
        val key = Triple(bookId, chapterIndex, block)
        if (key == windowKey) return
        windowJob?.cancel(); windowKey = key
        val last = (block + ahead).coerceAtMost(doc.blocks.lastIndex)
        val items = plan(bookId, chapterIndex, language, doc, block).filter { it.blockIndex <= last }
        windowJob = scope.launch {
            try {
                for (item in items) {
                    val r = translator.translate(item.request).firstOrNull { it is TranslationEvent.Done || it is TranslationEvent.Failed }
                    // interrompido por um toque (r nulo) ou erro: libera a chave para a próxima checagem recomeçar do cache
                    if (r == null || r is TranslationEvent.Failed) { windowKey = null; return@launch }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                windowKey = null
            }
        }
    }

    fun stopFollowing() { windowJob?.cancel(); windowKey = null }

    fun cancel() {
        job?.cancel()
        _state.value = _state.value.copy(running = false)
    }
}
