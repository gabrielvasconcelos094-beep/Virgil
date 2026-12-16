package app.virgil.feature.reader

import app.virgil.core.data.termKey
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.PretranslationErrorEntity
import app.virgil.core.database.entity.PretranslationJobEntity
import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.power.BatchDecision
import app.virgil.core.model.power.PauseReason
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.translation.BatchGate
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Em que ponto está o pedido de tradução do capítulo. */
enum class JobPhase {
    Idle,
    /** Montando o plano e vendo o que já está pronto. */
    Preparing,
    Running,
    /** Parado (por escolha, calor, bateria...), com o progresso guardado; ver [PretranslationState.pause]. */
    Paused,
    /** Ficou pela metade quando o app foi encerrado: o leitor escolhe se continua. */
    Interrupted,
    Finished,
    Cancelled,
}

/** Estado de um parágrafo do capítulo: pendente, sendo traduzido, concluído ou com erro (a tarefa seguiu adiante). */
enum class BlockState { Pending, Running, Done, Error }

/** Quanto de um parágrafo já está traduzido (frases e palavras no cache). */
data class BlockCoverage(val blockIndex: Int, val weight: Int, val done: Int, val total: Int) {
    val complete: Boolean get() = done >= total
    val started: Boolean get() = done > 0
}

/**
 * O que está traduzido no capítulo inteiro, lido do cache (a fonte única): independe de quem traduziu (tarefa do capítulo,
 * janela que acompanha a leitura ou toque) e de o app ter sido encerrado. [weight] é o tamanho do parágrafo em caracteres.
 */
data class ChapterCoverage(val bookId: Long, val chapterIndex: Int, val blocks: List<BlockCoverage>) {
    val doneBlocks: Int get() = blocks.count { it.complete }
    val anyDone: Boolean get() = blocks.any { it.started }
    val complete: Boolean get() = blocks.isNotEmpty() && blocks.all { it.complete }
}

/** Medições técnicas da tarefa (locais, sem texto). */
data class PretranslationStats(
    val inferenceMs: Long = 0,
    val inferredItems: Int = 0,
    val thermalPauses: Int = 0,
    val batteryPauses: Int = 0,
    val peakThermal: Int = 0,
    val batteryStart: Int = -1,
    val batteryEnd: Int = -1,
    val peakRssKb: Long = 0,
) {
    val avgItemMs: Long get() = if (inferredItems == 0) 0 else inferenceMs / inferredItems
}

data class PretranslationState(
    val bookId: Long = 0,
    val chapterIndex: Int = 0,
    val phase: JobPhase = JobPhase.Idle,
    /** Itens (frases e palavras) prontos e total do pedido. */
    val done: Int = 0,
    val total: Int = 0,
    /** Parágrafos com itens, na ordem do capítulo, e o estado de cada um. */
    val blocks: List<BlockState> = emptyList(),
    /** Posição, em [blocks], do parágrafo em tradução (-1 = nenhum). */
    val currentBlock: Int = -1,
    val fromBlock: Int = 0,
    /** Último parágrafo do pedido; nulo = até o fim do capítulo. */
    val toBlock: Int? = null,
    /** Parágrafo do documento em tradução agora (-1 = nenhum). */
    val currentDocBlock: Int = -1,
    val pause: PauseReason? = null,
    /** Em ritmo reduzido por aquecimento moderado. */
    val throttled: Boolean = false,
    val errorItems: Int = 0,
    /** Falha que impede de continuar (sem modelo, modelo não carregou). */
    val error: String? = null,
    /** Palavras que o leitor já conhece e que, por isso, não foram traduzidas. */
    val skippedKnown: Int = 0,
    val stats: PretranslationStats? = null,
) {
    val running: Boolean get() = phase == JobPhase.Preparing || phase == JobPhase.Running || phase == JobPhase.Paused
    val finished: Boolean get() = phase == JobPhase.Finished
    val fraction: Float get() = if (total == 0) 0f else done.toFloat() / total
    val blocksDone: Int get() = blocks.count { it == BlockState.Done }
    val blocksError: Int get() = blocks.count { it == BlockState.Error }
    val blocksPending: Int get() = blocks.count { it == BlockState.Pending || it == BlockState.Running }
}

/**
 * "Traduzir o capítulo agora": percorre o capítulo e pede ao motor a tradução de cada frase e de cada palavra no contexto
 * da sua frase, com os mesmos pedidos que o toque faz. O que está pronto é o que está no cache de traduções (fonte única):
 * retomar depois de pausa, de erro ou de o app ser encerrado só refaz o plano e pula o que o cache já tem. Nada é
 * traduzido duas vezes, e um item interrompido no meio nunca é gravado.
 *
 * Um item por vez, sempre de fundo: o toque do leitor tem prioridade (cancela o item em andamento e a tarefa espera
 * alguns segundos antes de voltar). Antes de cada item a tarefa consulta o [batchGate]; se o aparelho esquentar, a bateria
 * baixar ou o leitor pausar, o item em andamento é interrompido e a tarefa fica parada, sem consultar nada em intervalos,
 * até as condições voltarem. Não há serviço em primeiro plano nem wakelock: a tarefa vive com o app aberto.
 */
class ChapterPretranslator(
    private val translator: Translator,
    private val scope: CoroutineScope,
    private val known: KnownWordsFilter? = null,
    /** Condições para a tarefa pedida (lote). */
    private val batchGate: BatchGate? = null,
    /** Condições para a janela que acompanha a leitura (a primeira a ser desligada). */
    private val followGate: BatchGate? = null,
    /** Persistência do estado e das medições; sem ela a tarefa funciona igual, só não sobrevive ao fim do processo. */
    private val db: VirgilDatabase? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Espera depois de um toque do leitor interromper um item, para o próximo toque não ficar atrás de uma avaliação de prompt. */
    private val tapBackoffMs: Long = 3_000,
    private val peakRssKb: () -> Long = ::readPeakRssKb,
) {
    private val _state = MutableStateFlow(PretranslationState())
    val state: StateFlow<PretranslationState> = _state.asStateFlow()
    private var job: Job? = null
    private val manual = MutableStateFlow(false)
    private var manualReason = PauseReason.Manual
    private val inFlight = MutableStateFlow(false)

    /** Itens do capítulo na ordem de leitura, a partir de [fromBlock]: cada frase e depois suas palavras. */
    internal data class Item(val request: TranslationRequest, val blockIndex: Int = 0)

    internal fun plan(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int, pin: Boolean = false, toBlock: Int = Int.MAX_VALUE): List<Item> {
        val seg = TextSegmenter(language)
        val out = ArrayList<Item>()
        doc.blocks.forEachIndexed { bi, b ->
            if (bi < fromBlock || bi > toBlock || b.type == BlockType.Image || b.type == BlockType.Separator || b.text.isBlank()) return@forEachIndexed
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


    // ------------------------------------------------------------------ tarefa do capítulo

    /** Pede a tradução do capítulo a partir do parágrafo [fromBlock]. Pedir de novo depois de erro ou pausa continua de onde parou. */
    fun start(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int = 0, toBlock: Int? = null) {
        if (_state.value.running) return
        val status = translator.status.value
        if (status is EngineStatus.NoModel || status is EngineStatus.Unsupported) {
            _state.value = PretranslationState(bookId, chapterIndex, error = "Instale um modelo de tradução para traduzir o capítulo.")
            return
        }
        manual.value = false; manualReason = PauseReason.Manual
        _state.value = PretranslationState(bookId, chapterIndex, phase = JobPhase.Preparing, fromBlock = fromBlock, toBlock = toBlock)
        windowJob?.cancel(); windowKey = null   // a janela de leitura cede: o capítulo todo já cobre o que ela faria
        val previous = job   // cancelado há pouco: o novo pedido só começa quando o anterior largou o motor (um item por vez)
        job = scope.launch {
            try {
                previous?.join()
                run(bookId, chapterIndex, language, doc, fromBlock, toBlock)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(phase = JobPhase.Paused, pause = PauseReason.Manual, error = e.message ?: "Falha ao traduzir o capítulo.") }
                manual.value = true
                persist(JobState.Paused)
            }
        }
    }

    private enum class JobState { Running, Paused, Finished, Cancelled }

    private class Counters {
        var inferenceMs = 0L; var inferred = 0; var thermalPauses = 0; var batteryPauses = 0
        var peakThermal = 0; var batteryStart = -1; var batteryEnd = -1; var peakRss = 0L
    }

    private var counters = Counters()
    private var jobRow: PretranslationJobEntity? = null

    private suspend fun run(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int, toBlock: Int?) {
        counters = Counters()
        val (items, skipped) = withoutKnown(plan(bookId, chapterIndex, language, doc, fromBlock, pin = true, toBlock = toBlock ?: Int.MAX_VALUE), language)
        // O cache é a verdade sobre o que está pronto (e já fixa o que foi traduzido antes pela janela de leitura).
        val cached = translator.cached(items.map { it.request })
        val order = items.map { it.blockIndex }.distinct()
        val remaining = HashMap<Int, Int>()
        items.forEachIndexed { i, it -> if (!cached.getOrElse(i) { false }) remaining.merge(it.blockIndex, 1, Int::plus) }
        val blockStates = order.map { if ((remaining[it] ?: 0) == 0) BlockState.Done else BlockState.Pending }.toMutableList()
        val errorBlocks = HashSet<Int>()
        val pendingItems = items.filterIndexed { i, _ -> !cached.getOrElse(i) { false } }
        var done = items.size - pendingItems.size
        counters.batteryStart = batchGate?.conditions()?.batteryPercent ?: -1
        openRow(bookId, chapterIndex, language, fromBlock, toBlock, items.size, done)
        fun publish(current: Int = -1) = _state.update {
            it.copy(done = done, total = items.size, blocks = blockStates.toList(), currentBlock = current, currentDocBlock = order.getOrElse(current) { -1 }, skippedKnown = skipped, errorItems = errorCount)
        }
        errorCount = 0
        _state.update { it.copy(phase = JobPhase.Running) }
        publish()

        val watcher = scope.launch { watchForStop() }
        try {
            var interruptions = 0
            for (item in pendingItems) {
                val bi = order.indexOf(item.blockIndex)
                var finishedItem = false
                while (!finishedItem) {
                    awaitRunnable()
                    blockStates[bi] = BlockState.Running
                    publish(bi)
                    inFlight.value = true
                    val ev = try {
                        translator.translate(item.request).firstOrNull { it is TranslationEvent.Done || it is TranslationEvent.Failed }
                    } finally {
                        inFlight.value = false
                    }
                    when (ev) {
                        is TranslationEvent.Done -> {
                            interruptions = 0
                            if (!ev.fromCache) { counters.inferenceMs += ev.millis; counters.inferred++ }
                            done++
                            val left = (remaining[item.blockIndex] ?: 1) - 1
                            remaining[item.blockIndex] = left
                            blockStates[bi] = if (left <= 0) (if (item.blockIndex in errorBlocks) BlockState.Error else BlockState.Done) else BlockState.Pending
                            sampleConditions()
                            if (done % 10 == 0) { persist(JobState.Running, done); counters.peakRss = maxOf(counters.peakRss, peakRssKb()) }
                            publish(bi)
                            finishedItem = true
                            rest(ev.millis, ev.fromCache)
                        }
                        is TranslationEvent.Failed -> {
                            blockStates[bi] = BlockState.Pending
                            if (modelUnusable()) {
                                // sem modelo ou modelo que não carrega: guarda o progresso e espera o leitor (não há o que insistir)
                                manualReason = PauseReason.ModelUnavailable
                                _state.update { it.copy(error = ev.message) }
                                manual.value = true
                            } else {
                                // um trecho que o modelo não consegue (frase longa demais, por exemplo) não derruba o capítulo
                                errorBlocks += item.blockIndex
                                errorCount++
                                runCatching { db?.pretranslation()?.putError(PretranslationErrorEntity(jobRow?.id ?: 0, item.blockIndex, ev.message.take(200))) }
                                val left = (remaining[item.blockIndex] ?: 1) - 1
                                remaining[item.blockIndex] = left
                                blockStates[bi] = if (left <= 0) BlockState.Error else BlockState.Pending
                                publish(bi)
                                finishedItem = true
                            }
                        }
                        else -> {
                            // Fluxo fechado sem resultado: pausa/condições, ou um toque do leitor tomou a vez.
                            blockStates[bi] = BlockState.Pending
                            publish()
                            if (!manual.value && batchGate?.evaluate().let { it == null || it.canWork }) {
                                if (++interruptions >= MAX_TAP_INTERRUPTIONS) {
                                    manualReason = PauseReason.Manual
                                    _state.update { it.copy(error = "A tradução foi interrompida várias vezes. Tente de novo.") }
                                    manual.value = true
                                } else delay(tapBackoffMs)
                            }
                        }
                    }
                }
            }
            counters.peakRss = maxOf(counters.peakRss, peakRssKb())
            counters.batteryEnd = batchGate?.conditions()?.batteryPercent ?: -1
            _state.update { it.copy(phase = JobPhase.Finished, pause = null, throttled = false, currentBlock = -1, stats = counters.toStats()) }
            persist(JobState.Finished, done)
        } finally {
            watcher.cancel()
        }
    }

    private var errorCount = 0

    private fun Counters.toStats() = PretranslationStats(inferenceMs, inferred, thermalPauses, batteryPauses, peakThermal, batteryStart, batteryEnd, peakRss)

    private fun modelUnusable(): Boolean = translator.status.value.let { it is EngineStatus.NoModel || it is EngineStatus.Failed || it is EngineStatus.Unsupported }

    private fun sampleConditions() {
        val c = batchGate?.conditions() ?: return
        counters.peakThermal = maxOf(counters.peakThermal, c.effectiveThermal)
    }

    /** Descanso entre itens em "moderado": a mesma duração do item que acabou de rodar. O toque de pausa interrompe o descanso. */
    private suspend fun rest(itemMs: Long, fromCache: Boolean) {
        if (fromCache) return
        val d = batchGate?.evaluate() as? BatchDecision.Throttle ?: run { if (_state.value.throttled) _state.update { it.copy(throttled = false) }; return }
        _state.update { it.copy(throttled = true) }
        withTimeoutOrNull((itemMs * d.restFactor).toLong().coerceIn(200L, 30_000L)) { manual.first { it } }
        _state.update { it.copy(throttled = false) }
    }

    /**
     * Espera, sem sondagem, até a tarefa poder trabalhar: leitor não pausou e o [batchGate] liberou. Enquanto espera, mostra o motivo.
     * Conta as pausas por calor e por bateria para as medições.
     */
    private suspend fun awaitRunnable() {
        val gate = batchGate
        sampleConditions()
        if (!manual.value && (gate == null || gate.evaluate().canWork)) { if (_state.value.pause != null) clearPause(); return }
        val decisions: Flow<BatchDecision> = gate?.decisions ?: flowOf(BatchDecision.Run)
        var last: PauseReason? = _state.value.pause
        combine(manual, decisions) { m, d -> m to d }
            .onEach { (m, d) ->
                sampleConditions()
                val reason = if (m) manualReason else (d as? BatchDecision.Pause)?.reason
                if (reason != last) { onPauseChanged(last, reason); last = reason }
            }
            .first { (m, d) -> !m && d.canWork }
    }

    private suspend fun onPauseChanged(prev: PauseReason?, now: PauseReason?) {
        sampleConditions()          // o pico que causou a pausa precisa constar: nenhum item termina enquanto está parado
        if (now == null) { clearPause(); return }
        if (prev == null) when (now) {
            PauseReason.Thermal, PauseReason.ThermalCritical -> counters.thermalPauses++
            PauseReason.LowBattery, PauseReason.PowerSave, PauseReason.WaitingForCharger -> counters.batteryPauses++
            else -> {}
        }
        _state.update { it.copy(phase = JobPhase.Paused, pause = now, throttled = false) }
        persist(JobState.Paused)
    }

    private suspend fun clearPause() {
        _state.update { it.copy(phase = JobPhase.Running, pause = null) }
        persist(JobState.Running)
    }

    /** Quando o aparelho (ou o leitor) manda parar, interrompe o item em andamento já, sem esperar o fim da inferência. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun watchForStop() {
        val decisions: Flow<BatchDecision> = batchGate?.decisions ?: flowOf(BatchDecision.Run)
        combine(manual, decisions) { m, d -> m || (d is BatchDecision.Pause && d.stopNow) }
            .distinctUntilChanged()
            .collectLatest { stop ->
                if (!stop) return@collectLatest
                // Só age enquanto houver item em andamento; parado, não gasta nada. O item interrompido não é gravado.
                inFlight.collectLatest { flying ->
                    if (flying) repeat(20) { translator.cancelBackground(); delay(250) }
                }
            }
    }

    fun pause() {
        if (!_state.value.running) return
        manualReason = PauseReason.Manual
        manual.value = true
    }

    /** Retoma uma tarefa pausada pelo leitor (ou parada por falta de modelo). Não passa por cima de calor ou bateria. */
    fun resume() {
        if (!_state.value.running) return
        manualReason = PauseReason.Manual
        _state.update { it.copy(error = null) }
        manual.value = false
    }

    /** Cancela o pedido. O que já foi traduzido continua guardado. */
    fun cancel() {
        job?.cancel()
        manual.value = false; manualReason = PauseReason.Manual
        inFlight.value = false
        translator.cancelBackground()
        _state.update { it.copy(phase = JobPhase.Cancelled, pause = null, throttled = false, currentBlock = -1) }
        // a linha é montada agora, com os dados deste pedido: se o leitor pedir "continuar" em seguida, o novo pedido não é afetado
        val row = rowFor(JobState.Cancelled, null)
        val dao = db?.pretranslation()
        if (row != null && dao != null) scope.launch { withContext(NonCancellable) { runCatching { dao.update(row) } } }
    }

    // ------------------------------------------------------------------ persistência

    private suspend fun openRow(bookId: Long, chapterIndex: Int, language: Language, fromBlock: Int, toBlock: Int?, total: Int, done: Int) {
        val dao = db?.pretranslation() ?: return
        val now = clock()
        jobRow = runCatching {
            val row = PretranslationJobEntity(
                bookId = bookId, chapterIndex = chapterIndex, language = language.tag, fromBlock = fromBlock, toBlock = toBlock, state = "Running",
                totalItems = total, doneItems = done, createdAt = now, updatedAt = now, batteryStart = counters.batteryStart,
            )
            row.copy(id = dao.insert(row))
        }.getOrNull()
    }

    private fun rowFor(state: JobState, done: Int?): PretranslationJobEntity? {
        val row = jobRow ?: return null
        val st = _state.value
        return row.copy(
            state = state.name,
            pauseReason = if (state == JobState.Paused) st.pause?.name else null,
            manualPause = manual.value,
            doneItems = done ?: st.done, errorItems = errorCount,
            updatedAt = clock(), finishedAt = if (state == JobState.Finished) clock() else row.finishedAt,
            inferenceMs = counters.inferenceMs, inferredItems = counters.inferred, thermalPauses = counters.thermalPauses,
            batteryPauses = counters.batteryPauses, peakThermal = counters.peakThermal,
            batteryEnd = if (state == JobState.Finished) counters.batteryEnd else row.batteryEnd, peakRssKb = counters.peakRss,
        )
    }

    private suspend fun persist(state: JobState, done: Int? = null) {
        val dao = db?.pretranslation() ?: return
        val updated = rowFor(state, done) ?: return
        jobRow = updated
        runCatching { dao.update(updated) }
    }

    /**
     * Ao abrir o painel: se uma tarefa deste capítulo ficou pela metade (app encerrado), mostra quanto já está pronto, sem
     * rodar nada. O leitor escolhe continuar.
     */
    suspend fun inspect(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc) {
        if (_state.value.running) return
        val row = db?.pretranslation()?.job(bookId, chapterIndex)
        if (row == null) {
            if (_state.value.bookId != bookId || _state.value.chapterIndex != chapterIndex) _state.value = PretranslationState(bookId, chapterIndex)
            return
        }
        val stats = PretranslationStats(row.inferenceMs, row.inferredItems, row.thermalPauses, row.batteryPauses, row.peakThermal, row.batteryStart, row.batteryEnd, row.peakRssKb)
        when (row.state) {
            "Running", "Paused" -> {
                val (items, skipped) = withoutKnown(plan(bookId, chapterIndex, language, doc, row.fromBlock, pin = false, toBlock = row.toBlock ?: Int.MAX_VALUE), language)
                val cached = translator.cached(items.map { it.request })
                val order = items.map { it.blockIndex }.distinct()
                val left = HashMap<Int, Int>()
                items.forEachIndexed { i, it -> if (!cached.getOrElse(i) { false }) left.merge(it.blockIndex, 1, Int::plus) }
                val errs = db?.pretranslation()?.errors(row.id)?.map { it.blockIndex }?.toSet().orEmpty()
                _state.value = PretranslationState(
                    bookId, chapterIndex, phase = JobPhase.Interrupted, done = cached.count { it }, total = items.size,
                    blocks = order.map { if (it in errs) BlockState.Error else if ((left[it] ?: 0) == 0) BlockState.Done else BlockState.Pending },
                    fromBlock = row.fromBlock, toBlock = row.toBlock, skippedKnown = skipped, errorItems = row.errorItems, stats = stats,
                )
            }
            "Finished" -> _state.value = PretranslationState(bookId, chapterIndex, phase = JobPhase.Finished, done = row.doneItems, total = row.totalItems, fromBlock = row.fromBlock, toBlock = row.toBlock, errorItems = row.errorItems, stats = stats)
            else -> if (_state.value.bookId != bookId || _state.value.chapterIndex != chapterIndex) _state.value = PretranslationState(bookId, chapterIndex)
        }
    }

    // ------------------------------------------------------------------ janela que acompanha a leitura

    private var windowJob: Job? = null
    private var windowKey: Triple<Long, Int, Int>? = null

    /**
     * Janela que acompanha a leitura: mantém traduzidos o bloco atual e os [ahead] seguintes (frases e palavras). É trabalho
     * especulativo (a maior parte nunca será tocada), então é o primeiro a parar: com o aparelho em "moderado" ou pior, bateria
     * baixa, economia de energia ou app em segundo plano ela não roda e interrompe o item em andamento; volta sozinha quando
     * a tela repete a checagem (a leitura do aparelho é refeita a cada 3 s, no máximo). O que já está no cache volta na hora.
     * [paused] (cartão de consulta aberto) cancela o trabalho em andamento para o toque não esperar na fila.
     */
    fun follow(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, block: Int, paused: Boolean, ahead: Int = 3) {
        if (paused || _state.value.running) { if (paused) { windowJob?.cancel(); windowKey = null }; return }
        val status = translator.status.value
        if (status is EngineStatus.NoModel || status is EngineStatus.Unsupported) return
        if (!followAllowed()) {
            if (windowJob?.isActive == true) { windowJob?.cancel(); translator.cancelBackground() }
            windowKey = null
            return
        }
        val key = Triple(bookId, chapterIndex, block)
        lastFollow = key
        if (key == windowKey || key == suppressedFollow) return
        suppressedFollow = null
        windowJob?.cancel(); windowKey = key
        val last = (block + ahead).coerceAtMost(doc.blocks.lastIndex)
        windowJob = scope.launch {
            val self = coroutineContext[Job]
            // Se o aparelho pedir parada no meio da janela, interrompe o item em andamento e encerra.
            val guard = followGate?.let { g ->
                launch { g.decisions.first { !it.canWork }; windowKey = null; translator.cancelBackground(); self?.cancel() }
            }
            try {
                val items = withoutKnown(plan(bookId, chapterIndex, language, doc, block).filter { it.blockIndex <= last }, language).first
                for ((i, item) in items.withIndex()) {
                    val r = translator.translate(item.request).firstOrNull { it is TranslationEvent.Done || it is TranslationEvent.Failed }
                    // interrompido por um toque (r nulo) ou erro: libera a chave para a próxima checagem recomeçar do cache
                    if (r == null || r is TranslationEvent.Failed) { windowKey = null; return@launch }
                    // terminou um parágrafo: a barra relê a cobertura (por evento, sem relógio)
                    if (i == items.lastIndex || items[i + 1].blockIndex != item.blockIndex) _coverageTick.update { it + 1 }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                windowKey = null
            } finally {
                guard?.cancel()
            }
        }
    }

    private var lastFollow: Triple<Long, Int, Int>? = null
    /** Depois de apagar traduções, a janela não volta a traduzir o mesmo ponto sozinha; só quando a leitura andar. */
    private var suppressedFollow: Triple<Long, Int, Int>? = null

    // ------------------------------------------------------------------ o que está traduzido (capítulo inteiro) e exclusão

    private val _coverage = MutableStateFlow<ChapterCoverage?>(null)
    val coverage: StateFlow<ChapterCoverage?> = _coverage.asStateFlow()
    private val coverageTicket = java.util.concurrent.atomic.AtomicLong(0)

    /** Sobe a cada parágrafo que a janela de leitura termina: a tela relê a cobertura por evento, sem relógio. */
    private val _coverageTick = MutableStateFlow(0)
    val coverageTick: StateFlow<Int> = _coverageTick.asStateFlow()

    /** Plano do capítulo já montado (frases, palavras e hashes são caros): só o que ainda falta é consultado de novo. */
    private class CoveragePlan(val doc: ChapterDoc, val bookId: Long, val chapterIndex: Int, val language: Language, val status: EngineStatus, val items: List<Item>) {
        val done = BooleanArray(items.size)
    }
    private var coveragePlan: CoveragePlan? = null
    private val coverageLock = kotlinx.coroutines.sync.Mutex()

    /** Descarta o plano guardado (palavras sabidas mudaram, tradução apagada, modelo trocado). */
    fun invalidateCoverage() { coveragePlan = null }

    /** Lê do cache o que o capítulo inteiro já tem traduzido (sem fixar nada, sem rodar o modelo) e publica em [coverage]. */
    suspend fun refreshCoverage(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc) {
        val ticket = coverageTicket.incrementAndGet()
        val c = computeCoverage(bookId, chapterIndex, language, doc)
        if (ticket == coverageTicket.get()) _coverage.value = c
    }

    internal suspend fun computeCoverage(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc): ChapterCoverage = withContext(Dispatchers.Default) {
        coverageLock.withLock {
            val status = translator.status.value
            var cp = coveragePlan
            if (cp == null || cp.doc !== doc || cp.bookId != bookId || cp.chapterIndex != chapterIndex || cp.language != language || cp.status != status) {
                cp = CoveragePlan(doc, bookId, chapterIndex, language, status, withoutKnown(plan(bookId, chapterIndex, language, doc, 0, pin = false), language).first)
                coveragePlan = cp
            }
            val pending = cp.items.indices.filter { !cp.done[it] }
            if (pending.isNotEmpty()) {
                val hit = translator.peek(pending.map { cp.items[it].request })
                pending.forEachIndexed { k, i -> if (hit.getOrElse(k) { false }) cp.done[i] = true }
            }
            val total = HashMap<Int, Int>(); val done = HashMap<Int, Int>()
            cp.items.forEachIndexed { i, it ->
                total.merge(it.blockIndex, 1, Int::plus)
                if (cp.done[i]) done.merge(it.blockIndex, 1, Int::plus)
            }
            ChapterCoverage(bookId, chapterIndex, total.keys.sorted().map { bi -> BlockCoverage(bi, doc.blocks[bi].text.length.coerceAtLeast(1), done[bi] ?: 0, total.getValue(bi)) })
        }
    }

    /** Para a tarefa e a janela deste capítulo (se forem dele) antes de apagar, para nada ser gravado de novo depois. */
    private suspend fun halt(bookId: Long, chapterIndex: Int?) {
        val st = _state.value
        if (st.running && st.bookId == bookId && (chapterIndex == null || st.chapterIndex == chapterIndex)) {
            job?.cancelAndJoin()
            manual.value = false; manualReason = PauseReason.Manual
            inFlight.value = false
            _state.value = PretranslationState(st.bookId, st.chapterIndex)
        }
        windowJob?.cancelAndJoin(); windowKey = null
        translator.cancelBackground()
    }

    /**
     * Apaga as traduções guardadas dos parágrafos [fromBlock]..[toBlock] do capítulo (frases e palavras no contexto delas).
     * Só o cache de traduções é tocado: o livro, o progresso, os marcadores, as anotações e o vocabulário ficam como estão.
     * Devolve quantos resultados saíram do cache.
     */
    suspend fun forget(bookId: Long, chapterIndex: Int, language: Language, doc: ChapterDoc, fromBlock: Int = 0, toBlock: Int = Int.MAX_VALUE): Int = withContext(NonCancellable) {
        // Sem cancelamento: fechar a folha no meio não pode deixar a tarefa parada e o cache só pela metade.
        halt(bookId, chapterIndex)
        invalidateCoverage()
        val n = translator.forget(plan(bookId, chapterIndex, language, doc, fromBlock, pin = false, toBlock = toBlock).map { it.request })
        db?.pretranslation()?.deleteForChapter(bookId, chapterIndex)
        if (_state.value.bookId == bookId && _state.value.chapterIndex == chapterIndex) _state.value = PretranslationState(bookId, chapterIndex)
        suppressedFollow = lastFollow
        refreshCoverage(bookId, chapterIndex, language, doc)
        n
    }

    /** Apaga todas as traduções guardadas do livro (de qualquer capítulo). Mesmas garantias de [forget]. */
    suspend fun forgetBook(bookId: Long): Int = withContext(NonCancellable) {
        halt(bookId, null)
        invalidateCoverage()
        val n = translator.forgetBook(bookId)
        db?.pretranslation()?.deleteForBook(bookId)
        if (_state.value.bookId == bookId) _state.value = PretranslationState(bookId, _state.value.chapterIndex)
        suppressedFollow = lastFollow
        _coverage.value = null
        n
    }

    fun stopFollowing() { windowJob?.cancel(); windowKey = null }

    private var followCheckedAt = 0L
    private var followOk = true

    /** A tela repete [follow] a cada 1,5 s; a leitura do aparelho (serviços de energia e bateria) é refeita no máximo a cada 3 s. */
    private fun followAllowed(): Boolean {
        val gate = followGate ?: return true
        val now = clock()
        if (now - followCheckedAt >= FOLLOW_CHECK_MS) { followCheckedAt = now; followOk = gate.evaluate().canWork }
        return followOk
    }

    private fun <T> MutableStateFlow<T>.update(block: (T) -> T) { while (true) { val v = value; if (compareAndSet(v, block(v))) return } }
    private fun MutableStateFlow<PretranslationState>.setPhase(p: JobPhase) = update { it.copy(phase = p) }

    companion object {
        private const val MAX_TAP_INTERRUPTIONS = 40
        private const val FOLLOW_CHECK_MS = 3_000L
    }
}

/** Maior RSS do processo até agora (VmHWM de /proc/self/status), em KB; 0 se não puder ler. */
internal fun readPeakRssKb(): Long = runCatching {
    File("/proc/self/status").useLines { lines -> lines.firstOrNull { it.startsWith("VmHWM:") }?.filter { it.isDigit() }?.toLong() ?: 0L }
}.getOrDefault(0L)
