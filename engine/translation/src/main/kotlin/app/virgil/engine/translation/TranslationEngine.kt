package app.virgil.engine.translation

import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.LookupHistoryEntity
import app.virgil.core.database.entity.TranslationCacheEntity
import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.engine.llama.GenerationStatus
import app.virgil.engine.llama.LlamaSession
import app.virgil.engine.llama.LoadOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class TranslationRequest(
    val kind: SelectionKind,
    val language: Language,
    /** Termo (palavra/expressão) ou texto (frase/parágrafo) a traduzir. */
    val text: String,
    /** Frase em que o termo aparece (só para palavra/expressão). */
    val context: String? = null,
    val bookId: Long? = null,
    val chapterIndex: Int? = null,
    /** Trabalho de fundo (tradução à frente): nunca cancela nem atrasa um toque do leitor; é interrompido se um toque chegar. */
    val background: Boolean = false,
    /** Pedido explícito de capítulo ("Traduzir este capítulo agora"): o resultado fica fixado no cache e não sai pela limpeza por uso. */
    val pin: Boolean = false,
)

sealed interface TranslationEvent {
    data object Started : TranslationEvent
    data class Partial(val text: String) : TranslationEvent
    data class Done(val text: String, val fromCache: Boolean, val millis: Long) : TranslationEvent
    data class Failed(val message: String) : TranslationEvent
}

sealed interface EngineStatus {
    data object NoModel : EngineStatus
    data class Unsupported(val reason: String) : EngineStatus
    data class Idle(val model: ModelSpec) : EngineStatus
    data class Loading(val model: ModelSpec) : EngineStatus
    data class Ready(val model: ModelSpec) : EngineStatus
    data class Failed(val model: ModelSpec, val message: String) : EngineStatus
}

/** Interface usada pela interface do leitor; permite trocar o motor (ou simulá-lo em testes de UI). */
interface Translator {
    val status: StateFlow<EngineStatus>
    fun translate(request: TranslationRequest): Flow<TranslationEvent>
    /** O leitor foi fechado: o modelo pode ser descarregado após um período de inatividade. */
    fun release()
    /** O leitor abriu um livro em [language]: carregar o modelo antes do primeiro toque. */
    fun warmUp(language: Language) {}
    /**
     * Interrompe só o trabalho de fundo em andamento (superaquecimento, bateria): um toque do leitor em curso nunca é cancelado.
     * O item interrompido não é gravado no cache e o fluxo dele fecha sem resultado.
     */
    fun cancelBackground() {}
    /**
     * Para cada pedido, se o resultado já está guardado (sem rodar o modelo). Pedidos com `pin` e livro têm o resultado
     * encontrado fixado. Motores sem cache respondem "não".
     */
    suspend fun cached(requests: List<TranslationRequest>): List<Boolean> = requests.map { false }
    /**
     * Como [cached], mas só espia: não fixa nada e não obriga a fila de gravação a ir ao disco (olha a fila em memória e o banco).
     * É a consulta da barra de tradução do leitor, que se repete enquanto ele lê.
     */
    suspend fun peek(requests: List<TranslationRequest>): List<Boolean> = cached(requests)
    /**
     * Apaga do cache os resultados destes pedidos (o leitor quer refazer ou liberar a tradução de um trecho/capítulo).
     * Só mexe no cache de traduções: nada do livro, do progresso, das marcas ou do vocabulário. Devolve quantos saíram.
     */
    suspend fun forget(requests: List<TranslationRequest>): Int = 0
    /** Apaga todas as traduções guardadas para [bookId]. */
    suspend fun forgetBook(bookId: Long): Int = 0
}

/**
 * Motor de tradução local (ADR-0001/0002).
 *
 *  - Um único modelo carregado sob demanda e mantido enquanto houver uso; descarregado após
 *    [idleUnloadMillis] sem consultas depois que o leitor libera o motor, ou imediatamente sob
 *    pressão de memória ([onTrimMemory]).
 *  - Inferência num executor dedicado (nunca na thread principal); uma consulta por vez.
 *  - "A última consulta vence": um novo pedido cancela o que estiver em andamento.
 *  - Cache local (Room) por modelo + operação + idioma + texto + contexto: consultas repetidas
 *    são instantâneas e não gastam bateria.
 */
class LocalTranslationEngine(
    private val db: VirgilDatabase,
    private val models: ModelStore,
    private val nativeLibDir: String?,
    /** Só para testes na JVM: caminho absoluto da biblioteca nativa de host. */
    private val hostLibraryPath: String? = null,
    private val cpuSupported: Boolean = CpuInfo.isSupported(),
    private val threads: Int = CpuInfo.performanceCores(),
    private val idleUnloadMillis: Long = 3 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) : Translator {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "virgil-inference").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val inference = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var session: LlamaSession? = null
    private var sessionModel: ModelSpec? = null
    private val generation = AtomicLong(0)
    private var unloadJob: Job? = null
    private val cache = TranslationCache(db, clock)
    private var flushJob: Job? = null
    /** A geração em curso é de trabalho de fundo (só então [cancelBackground] pode interrompê-la). */
    private val runningBackground = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Grava o que o trabalho de fundo deixou na fila depois de uma pausa (ou já, se o leitor saiu). */
    private fun scheduleFlush(afterMs: Long = 2_000L) {
        flushJob?.cancel()
        flushJob = scope.launch { delay(afterMs); withContext(Dispatchers.IO) { cache.flush() } }
    }

    override suspend fun cached(requests: List<TranslationRequest>): List<Boolean> {
        val spec = models.installed.value ?: return requests.map { false }
        val keys = requests.map { cacheKey(spec, it) }
        val pinBook = requests.firstOrNull { it.pin && it.bookId != null }?.bookId
        val found = withContext(Dispatchers.IO) { cache.existing(keys, pinBook) }
        return keys.map { it in found }
    }

    override suspend fun peek(requests: List<TranslationRequest>): List<Boolean> {
        val spec = models.installed.value ?: return requests.map { false }
        val keys = requests.map { cacheKey(spec, it) }
        val found = withContext(Dispatchers.IO) { cache.peek(keys) }
        return keys.map { it in found }
    }

    override suspend fun forget(requests: List<TranslationRequest>): Int {
        val spec = models.installed.value ?: return 0
        val keys = requests.map { cacheKey(spec, it) }.distinct()
        return withContext(Dispatchers.IO) { cache.forget(keys) }
    }

    override suspend fun forgetBook(bookId: Long): Int = withContext(Dispatchers.IO) { cache.forgetBook(bookId) }

    override fun cancelBackground() {
        // Não mexe em `generation`: quem espera na fila e é do leitor continua valendo.
        if (runningBackground.get()) session?.cancel()
    }

    private val _status = MutableStateFlow<EngineStatus>(EngineStatus.NoModel)
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    init {
        if (!cpuSupported) {
            _status.value = EngineStatus.Unsupported("Este aparelho não tem processador ARM de 64 bits, necessário para a tradução local.")
        } else {
            scope.launch { models.installed.collect { spec -> onInstalledChanged(spec) } }
        }
    }

    private suspend fun onInstalledChanged(spec: ModelSpec?) {
        lock.withLock {
            if (spec?.id != sessionModel?.id) unloadLocked()
            _status.value = if (spec == null) EngineStatus.NoModel else (if (session != null) EngineStatus.Ready(spec) else EngineStatus.Idle(spec))
        }
    }

    override fun translate(request: TranslationRequest): Flow<TranslationEvent> = callbackFlow {
        val bg = request.background
        if (!bg) unloadJob?.cancel()
        // Só vale cancelar a geração em curso (e fechar a que este pedido abriu) se ESTE pedido for ao modelo: quem acha o resultado
        // no cache não interrompe o trabalho de fundo nem espera nada.
        val ranModel = java.util.concurrent.atomic.AtomicBoolean(false)
        val myGen = java.util.concurrent.atomic.AtomicLong(generation.get())
        val job = launch {
            val spec = models.installed.value
            if (spec == null) { send(TranslationEvent.Failed("Nenhum modelo de tradução instalado.")); return@launch }
            val key = cacheKey(spec, request)
            withContext(Dispatchers.IO) { cache.find(key) }?.let { hit ->
                if (bg) {
                    // O trabalho de fundo relê o cache o tempo todo (a janela que acompanha a leitura): não grava "uso" nem histórico.
                    if (request.pin && request.bookId != null) withContext(Dispatchers.IO) { cache.pin(key, request.bookId) }
                    send(TranslationEvent.Done(hit, fromCache = true, millis = 0))
                } else {
                    // O toque do leitor recebe a tradução na hora. Marcar o uso e registrar a consulta são gravações em disco
                    // (cada uma é uma transação) e podiam atrasar a resposta, sobretudo com a tradução do capítulo gravando em paralelo.
                    send(TranslationEvent.Done(hit, fromCache = true, millis = 0))
                    scope.launch(Dispatchers.IO) {
                        runCatching { cache.touch(key) }
                        runCatching { history(request, hit, true, 0) }
                    }
                }
                return@launch
            }
            val gen = if (bg) generation.get() else generation.incrementAndGet()
            myGen.set(gen)
            ranModel.set(true)
            if (!bg) session?.cancel() // a última consulta vence (o trabalho de fundo cede a vez)
            send(TranslationEvent.Started)
            val started = clock()
            val outcome = lock.withLock {
                if (generation.get() != gen) return@withLock null // já foi substituída por outra consulta
                withContext(inference) { runLocked(spec, request, gen) { partial -> trySend(TranslationEvent.Partial(partial)) } }
            } ?: return@launch
            when (outcome) {
                is Outcome.Text -> {
                    val elapsed = clock() - started
                    val entry = TranslationCacheEntity(
                        key, spec.id, request.kind.name, request.language.tag, request.text, outcome.value, null, clock(), clock(),
                        bookId = request.bookId, pinned = request.pin && request.bookId != null,
                    )
                    // Itens do capítulo pedido de propósito são gravados na hora: o que a tela mostra como "pronto" tem de sobreviver a um fim de processo.
                    val wroteNow = withContext(Dispatchers.IO) { cache.store(entry, deferred = bg && !request.pin) }
                    if (!wroteNow) scheduleFlush()
                    send(TranslationEvent.Done(outcome.value, fromCache = false, millis = elapsed))
                    if (!bg) history(request, outcome.value, false, elapsed)
                }
                is Outcome.Error -> send(TranslationEvent.Failed(outcome.message))
                Outcome.Cancelled -> {}
            }
        }
        job.invokeOnCompletion { close() }
        awaitClose {
            // O coletor desistiu (outra palavra tocada, cartão fechado): interrompe a geração.
            if (!bg && ranModel.get() && generation.get() == myGen.get()) session?.cancel()
            job.cancel()
        }
    }

    private sealed interface Outcome {
        data class Text(val value: String) : Outcome
        data class Error(val message: String) : Outcome
        data object Cancelled : Outcome
    }

    /** Executa no thread de inferência, com [lock] obtido. */
    private fun runLocked(spec: ModelSpec, r: TranslationRequest, myGen: Long, onPartial: (String) -> Unit): Outcome {
        val s = try {
            ensureLoadedLocked(spec)
        } catch (e: Throwable) {
            val msg = if (e is OutOfMemoryError) "Memória insuficiente para carregar o modelo." else (e.message ?: "Falha ao carregar o modelo.")
            _status.value = EngineStatus.Failed(spec, msg)
            return Outcome.Error(msg)
        }
        if (generation.get() != myGen) return Outcome.Cancelled
        val isTerm = r.kind == SelectionKind.Word || r.kind == SelectionKind.Expression
        val context = if (isTerm) Prompts.contextWindow(r.context ?: r.text, r.text) else null
        val prompt = if (isTerm) Prompts.term(spec.family, r.language, context!!, r.text) else Prompts.text(spec.family, r.language, r.text)
        val maxTokens = if (isTerm) 14 else (s.countTokens(r.text) * 2 + 24).coerceIn(32, 900)
        var lastEmit = 0L
        runningBackground.set(r.background)
        val result = try {
            s.generate(prompt, maxTokens, Prompts.repeatPenalty(spec.family)) { text ->
                if (!isTerm) {
                    val now = System.nanoTime()
                    if (now - lastEmit > 80_000_000) { onPartial(PostProcess.text(text)); lastEmit = now }
                }
                // Para palavras basta a primeira linha.
                !(isTerm && text.contains('\n') && text.substringBefore('\n').isNotBlank())
            }
        } finally {
            runningBackground.set(false)
        }
        return when (result.status) {
            GenerationStatus.Cancelled -> Outcome.Cancelled
            GenerationStatus.PromptTooLong -> Outcome.Error("Trecho longo demais para traduzir de uma vez. Tente uma frase.")
            GenerationStatus.EvalError -> Outcome.Error("O modelo não conseguiu processar este trecho.")
            GenerationStatus.Ok, GenerationStatus.ContextFull -> {
                val text = if (isTerm) PostProcess.term(result.text, r.text, r.language) else PostProcess.text(result.text)
                if (text.isBlank()) Outcome.Error("O modelo não produziu uma tradução para este trecho.") else Outcome.Text(text)
            }
        }
    }

    private fun ensureLoadedLocked(spec: ModelSpec): LlamaSession {
        session?.let { if (sessionModel?.id == spec.id && !it.isClosed) return it }
        unloadLocked()
        _status.value = EngineStatus.Loading(spec)
        val file: File = models.fileFor(spec)
        LlamaSession.initialize(nativeLibDir, hostLibraryPath)
        val s = LlamaSession.load(file, LoadOptions(contextTokens = spec.contextTokens, threads = threads))
        session = s
        sessionModel = spec
        _status.value = EngineStatus.Ready(spec)
        return s
    }

    private fun unloadLocked() {
        session?.close()
        session = null
        sessionModel?.let { _status.value = EngineStatus.Idle(it) }
        sessionModel = null
    }

    /**
     * Carrega o modelo e avalia a parte fixa do prompt de palavra do idioma (fica no KV cache), para
     * que o primeiro toque não pague a carga — no diagnóstico, a carga a frio levou de segundos a
     * mais de um minuto, conforme o disco. Uma consulta real feita durante o aquecimento espera o
     * lock e encontra o modelo pronto; um toque cancela a avaliação do prefixo.
     */
    override fun warmUp(language: Language) {
        val spec = models.installed.value ?: return
        if (!cpuSupported) return
        unloadJob?.cancel()
        val myGen = generation.get()
        scope.launch {
            lock.withLock {
                if (generation.get() != myGen) return@withLock
                withContext(inference) {
                    runCatching {
                        val s = ensureLoadedLocked(spec)
                        if (generation.get() == myGen) s.generate(Prompts.term(spec.family, language, "", ""), 1)
                    }.onFailure { e -> _status.value = EngineStatus.Failed(spec, e.message ?: "Falha ao carregar o modelo.") }
                }
            }
        }
    }

    override fun release() {
        scheduleFlush(afterMs = 0)
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(idleUnloadMillis)
            lock.withLock { withContext(inference) { unloadLocked() } }
        }
    }

    /** Chamado pela Application em onTrimMemory: sob pressão, libera o modelo se estiver ocioso. */
    fun onTrimMemory(level: Int) {
        if (level == 20 /* UI_HIDDEN */) scheduleFlush(afterMs = 0)
        if (level >= 15 /* TRIM_MEMORY_RUNNING_CRITICAL */ || level == 20 /* UI_HIDDEN */) {
            scope.launch { if (lock.tryLock()) try { withContext(inference) { unloadLocked() } } finally { lock.unlock() } }
        }
    }

    private suspend fun history(r: TranslationRequest, result: String, fromCache: Boolean, ms: Long) = withContext(Dispatchers.IO) {
        db.vocabulary().insertHistory(
            LookupHistoryEntity(bookId = r.bookId, chapterIndex = r.chapterIndex, language = r.language.tag, kind = r.kind.name, sourceText = r.text.take(4_000), result = result.take(4_000), fromCache = fromCache, latencyMs = ms, createdAt = clock()),
        )
    }

    companion object {
        /**
         * Chave do cache: modelo + operação + idioma + texto + contexto, normalizados (espaços,
         * apóstrofos e aspas tipográficas) — a mesma frase vinda de um EPUB com "’" e de um TXT com
         * "'" usa a mesma tradução. Maiúsculas são mantidas (mudam o sentido: "Bank"/"bank").
         */
        fun cacheKey(spec: ModelSpec, r: TranslationRequest): String {
            val isTerm = r.kind == SelectionKind.Word || r.kind == SelectionKind.Expression
            val context = if (isTerm) Prompts.contextWindow(r.context ?: r.text, r.text) else ""
            val raw = listOf(spec.id, if (isTerm) Prompts.termVersion(spec.family) else "text", r.language.tag, normalize(r.text), normalize(context)).joinToString("\u0001")
            return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        }

        private val spaces = Regex("\\s+")
        internal fun normalize(t: String): String = t.trim()
            .replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"').replace('«', '"').replace('»', '"')
            .replace('\u00A0', ' ').replace(spaces, " ")
    }
}
