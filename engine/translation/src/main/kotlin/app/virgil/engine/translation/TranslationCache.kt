package app.virgil.engine.translation

import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.TranslationCacheEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Cache de traduções em disco (Room), com escrita em lote para o trabalho de fundo.
 *
 * A pré-tradução produz milhares de resultados pequenos; gravar cada um numa transação própria (mais a limpeza do cache a cada
 * gravação) é o que mais escreve no armazenamento do aparelho. Aqui os resultados de fundo ficam numa fila curta
 * ([flushEvery] itens, lida junto com o banco, então nada é traduzido duas vezes) e vão ao disco numa transação só. Um resultado
 * pedido pelo leitor é gravado na hora, junto com o que estiver na fila. Perder a fila num fechamento brusco custa, no máximo,
 * refazer esses poucos itens.
 *
 * A limpeza por uso (LRU) roda a cada [trimEvery] gravações, não a cada uma, e nunca apaga resultados fixados (capítulos que o
 * leitor pediu para traduzir).
 */
internal class TranslationCache(
    private val db: VirgilDatabase,
    private val clock: () -> Long,
    private val keep: Int = 20_000,
    private val flushEvery: Int = 20,
    private val trimEvery: Int = 400,
) {
    private val mutex = Mutex()
    private val pending = LinkedHashMap<String, TranslationCacheEntity>()
    private var putsSinceTrim = 0

    /** Resultado guardado para [key] (da fila ainda não gravada ou do banco), ou nulo. */
    suspend fun find(key: String): String? {
        mutex.withLock { pending[key]?.let { return it.result } }
        return db.translationCache().get(key)?.result
    }

    /** O leitor reutilizou um resultado: marca o uso para a limpeza por uso poupar o que ele lê. */
    suspend fun touch(key: String) {
        db.translationCache().touch(key, clock())
    }

    /** Um pedido explícito de capítulo encontrou o resultado pronto: fixa-o (fila e banco). */
    suspend fun pin(key: String, bookId: Long) {
        mutex.withLock { pending[key]?.let { pending[key] = it.copy(pinned = true, bookId = bookId) } }
        db.translationCache().pin(key, bookId)
    }

    /**
     * Guarda um resultado novo. [deferred] = trabalho de fundo: entra na fila e só vai ao disco quando a fila enche (ou em [flush]).
     * Retorna true se esta chamada gravou no disco.
     */
    suspend fun store(entry: TranslationCacheEntity, deferred: Boolean): Boolean = mutex.withLock {
        pending[entry.cacheKey] = entry
        if (deferred && pending.size < flushEvery) return@withLock false
        write(drainLocked())
        true
    }

    /** Grava a fila inteira (o leitor saiu do livro, o app foi para segundo plano, o motor foi liberado). */
    suspend fun flush() {
        mutex.withLock { write(drainLocked()) }
    }

    /**
     * Dentre [keys], as que já têm resultado, em consulta única por lote (sem inferência). Com [pinBook], fixa as encontradas.
     * A fila de fundo vai ao disco antes, para a consulta ver tudo.
     */
    suspend fun existing(keys: List<String>, pinBook: Long?): Set<String> {
        flush()
        val dao = db.translationCache()
        val found = HashSet<String>()
        keys.chunked(500).forEach { chunk ->
            val hit = dao.existing(chunk)
            found += hit
            if (pinBook != null && hit.isNotEmpty()) dao.pinAll(hit, pinBook)
        }
        return found
    }

    /** Como [existing], sem fixar e sem gravar a fila: o que está na fila em memória conta como encontrado. */
    suspend fun peek(keys: List<String>): Set<String> {
        val found = HashSet<String>()
        val rest = ArrayList<String>()
        mutex.withLock { keys.forEach { if (it in pending) found += it else rest += it } }
        val dao = db.translationCache()
        rest.chunked(500).forEach { found += dao.existing(it) }
        return found
    }

    /** Apaga os resultados de [keys]. A fila vai ao disco antes, para nada ser regravado depois. Devolve quantos saíram. */
    suspend fun forget(keys: List<String>): Int {
        flush()
        val dao = db.translationCache()
        return keys.chunked(500).sumOf { dao.deleteKeys(it) }
    }

    /** Apaga tudo o que foi traduzido para [bookId] (fixado ou não). */
    suspend fun forgetBook(bookId: Long): Int {
        flush()
        return db.translationCache().deleteForBook(bookId)
    }

    /** Itens ainda na fila (para teste e diagnóstico). */
    suspend fun pendingCount(): Int = mutex.withLock { pending.size }

    private fun drainLocked(): List<TranslationCacheEntity> = pending.values.toList().also { pending.clear() }

    private suspend fun write(batch: List<TranslationCacheEntity>) {
        if (batch.isEmpty()) return
        val dao = db.translationCache()
        dao.putAll(batch)
        putsSinceTrim += batch.size
        if (putsSinceTrim >= trimEvery) { dao.trim(keep); putsSinceTrim = 0 }
    }
}
