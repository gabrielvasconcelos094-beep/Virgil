package app.virgil.feature.reader

import app.virgil.core.data.termKey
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
    /** Palavras que o leitor já conhece e que, por isso, não foram traduzidas. */
    val skippedKnown: Int = 0,
    /** Motivo da pausa para poupar o aparelho (bateria baixa, economia de energia, aquecimento); null = andando. */
    val paused: String? = null,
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
class ChapterPretranslator(
    private val translator: Translator,
    private val scope: CoroutineScope,
    private val known: KnownWordsFilter? = null,
    private val power: PowerPolicy? = null,
    private val pausePollMillis: Long = 15_000,
) {
    private val _state = MutableStateFlow(PretranslationState())
    val state: StateFlow<PretranslationState> = _state.asStateFlow()
    private var job: Job? = null

    /** Itens do capítulo na ordem de leitura, a partir de [fromBlock]: cada frase e depois suas palavras. */
    internal data class Item(val request: TranslationRequest, val blockIndex: Int = 0)

    internal fun plan(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int, pin: Boolean = false): List<Item> {
        val seg = TextSegmenter(language)
        val out = ArrayList<Item>()
        doc.blocks.forEachIndexed { bi, b ->
            if (bi < fromBlock || b.type == BlockType.Image || b.type == BlockType.Separator || b.text.isBlank()) return@forEachIndexed
            if (b.type == BlockType.Heading) {
                val t = b.text.trim()
                out += Item(TranslationRequest(SelectionKind.Sentence, language, t, null, bookId, chapterIndex, background = true, pin = pin), bi)
                return@forEachIndexed
            }
            for (r in seg.sentences(b.text)) {
                val sentence = b.text.substring(r.first, r.last + 1)
                out += Item(TranslationRequest(SelectionKind.Sentence, language, sentence, null, bookId, chapterIndex, background = true, pin = pin), bi)
                for (w in seg.words(sentence)) {
                    val word = sentence.substring(w.first, w.last + 1)
                    if (word.count { it.isLetter() } < 3) continue
                    out += Item(TranslationRequest(SelectionKind.Word, language, word, sentence, bookId, chapterIndex, background = true, pin = pin), bi)
                }
            }
        }
        // a mesma palavra na mesma frase só é pedida uma vez
        return out.distinctBy { it.request.kind to (it.request.text to it.request.context) }
    }

    /** Tira do plano as palavras que o leitor já sabe (consulta em lote ao banco). Devolve o plano e quantas palavras saíram. */
    internal suspend fun withoutKnown(items: List<Item>, language: Language): Pair<List<Item>, Int> {
        val filter = known ?: return items to 0
        val words = items.filter { it.request.kind == SelectionKind.Word }
        if (words.isEmpty()) return items to 0
        val sabidas = filter.known(language, words.map { termKey(it.request.text) }.toSet())
        if (sabidas.isEmpty()) return items to 0
        val kept = items.filterNot { it.request.kind == SelectionKind.Word && termKey(it.request.text) in sabidas }
        return kept to (items.size - kept.size)
    }

    fun start(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int = 0) {
        if (_state.value.running) return
        val status = translator.status.value
        if (status is EngineStatus.NoModel || status is EngineStatus.Unsupported) {
            _state.value = PretranslationState(bookId, chapterIndex, error = "Instale um modelo de tradução para traduzir o capítulo.")
            return
        }
        _state.value = PretranslationState(bookId, chapterIndex, running = true)
        job = scope.launch {
            try {
                val (items, skipped) = withoutKnown(plan(bookId, chapterIndex, language, doc, fromBlock, pin = true), language)
                _state.value = _state.value.copy(total = items.size, skippedKnown = skipped)
                var done = 0
                for (item in items) {
                    // Bateria baixa, economia de energia ou aparelho quente: espera em vez de gastar mais (o que já foi feito fica salvo).
                    var reason = power?.pauseReason()
                    while (reason != null) {
                        _state.value = _state.value.copy(paused = reason)
                        delay(pausePollMillis)
                        reason = power?.pauseReason()
                    }
                    if (_state.value.paused != null) _state.value = _state.value.copy(paused = null)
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
                _state.value = _state.value.copy(done = items.size, running = false, finished = true, paused = null)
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
        if (paused || _state.value.running) { if (paused) { windowJob?.cancel(); windowKey = null }; return }
        val status = translator.status.value
        if (status is EngineStatus.NoModel || status is EngineStatus.Unsupported) return
        // A janela automática só trabalha com o aparelho em boas condições; volta sozinha quando melhora (a checagem se repete).
        if (power?.pauseReason() != null) { windowJob?.cancel(); windowKey = null; return }
        val key = Triple(bookId, chapterIndex, block)
        if (key == windowKey) return
        windowJob?.cancel(); windowKey = key
        val last = (block + ahead).coerceAtMost(doc.blocks.lastIndex)
        windowJob = scope.launch {
            try {
                val items = withoutKnown(plan(bookId, chapterIndex, language, doc, block).filter { it.blockIndex <= last }, language).first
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
