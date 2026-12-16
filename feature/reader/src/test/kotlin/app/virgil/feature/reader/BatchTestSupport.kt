package app.virgil.feature.reader

import app.virgil.core.model.power.BatchSettings
import app.virgil.core.model.power.DeviceConditions
import app.virgil.engine.translation.BatchGate
import app.virgil.engine.translation.ConditionSource
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.ModelCatalog
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.selects.select
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Aparelho falso: os testes mexem nas condições e a tarefa reage. Nada disso mede um aparelho real. */
class FakeDevice(initial: DeviceConditions = DeviceConditions(batteryPercent = 80)) : ConditionSource {
    val cond = MutableStateFlow(initial)
    override fun current() = cond.value
    override val changes = cond.map { }
    fun set(f: (DeviceConditions) -> DeviceConditions) { cond.value = f(cond.value) }
}

class Env(
    val device: FakeDevice = FakeDevice(),
    val settings: MutableStateFlow<BatchSettings> = MutableStateFlow(BatchSettings()),
    val appActive: MutableStateFlow<Boolean> = MutableStateFlow(true),
    coolDownMs: Long = 150,
) {
    val batch = BatchGate(device, settings, appActive, sheddable = false, coolDownMs = coolDownMs)
    val follow = BatchGate(device, settings, appActive, sheddable = true, coolDownMs = coolDownMs)
}

/**
 * Motor falso com cache próprio. Conta quantas vezes o "modelo" rodou (para provar que não há trabalho duplicado) e permite
 * deixar um item lento até [unblock] ou uma interrupção, para testar a interrupção no meio dele.
 */
class FakeTranslator : Translator {
    override val status = MutableStateFlow<EngineStatus>(EngineStatus.Idle(ModelCatalog.TranslateGemma4B))
    val cache: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val inferences = AtomicInteger()
    val started = java.util.Collections.synchronizedList(mutableListOf<TranslationRequest>())
    val cancels = AtomicInteger()
    val concurrent = AtomicInteger()
    var maxConcurrent = 0
    @Volatile var failText: String? = null
    @Volatile var failEverything: String? = null
    /** Itens cujo texto está aqui ficam esperando [release] . */
    @Volatile var slow: Set<String> = emptySet()
    @Volatile private var interrupt = CompletableDeferred<Unit>()
    @Volatile private var releaseGate = CompletableDeferred<Unit>()

    fun key(r: TranslationRequest) = "${r.kind}|${r.text}|${r.context}"
    fun unblock() = releaseGate.complete(Unit)
    override fun release() {}

    override fun cancelBackground() { cancels.incrementAndGet(); interrupt.complete(Unit) }

    override suspend fun cached(requests: List<TranslationRequest>): List<Boolean> = requests.map { key(it) in cache }
    override suspend fun forget(requests: List<TranslationRequest>): Int = requests.count { cache.remove(key(it)) }
    override suspend fun forgetBook(bookId: Long): Int { val n = cache.size; cache.clear(); return n }

    override fun translate(request: TranslationRequest) = flow {
        val k = key(request)
        if (k in cache) { emit(TranslationEvent.Done("pt:" + request.text, true, 0)); return@flow }
        emit(TranslationEvent.Started)
        started += request
        maxConcurrent = maxOf(maxConcurrent, concurrent.incrementAndGet())
        try {
            failEverything?.let { emit(TranslationEvent.Failed(it)); return@flow }
            if (request.text in slow) {
                if (interrupt.isCompleted) interrupt = CompletableDeferred()
                val mine = interrupt; val gate = releaseGate
                val finished = select<Boolean> { mine.onAwait { false }; gate.onAwait { true } }
                if (!finished) return@flow            // interrompido: sem resultado, nada gravado
            }
            if (request.text == failText) { emit(TranslationEvent.Failed("falhou")); return@flow }
            inferences.incrementAndGet()
            cache += k                                  // o motor real só grava ao terminar
            emit(TranslationEvent.Done("pt:" + request.text, false, 5))
        } finally { concurrent.decrementAndGet() }
    }
}

fun waitFor(timeoutMs: Long = 10_000, c: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!c()) { check(System.currentTimeMillis() < end) { "tempo esgotado" }; Thread.sleep(10) }
}
