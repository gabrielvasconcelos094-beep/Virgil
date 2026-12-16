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
    /** Protege só as duas filas em memória (operações curtas): quem lê um resultado nunca espera uma gravação em disco. */
    private val mutex = Mutex()
    /** Serializa as gravações no disco (uma transação por vez). */
    private val writeLock = Mutex()
    private val pending = LinkedHashMap<String, TranslationCacheEntity>()
    /** Lote já retirado da fila e em gravação: continua visível para quem procura até chegar ao disco. */
    private val writing = LinkedHashMap<String, TranslationCacheEntity>()
    private var putsSinceTrim = 0

    /** Resultado guardado para [key] (da fila ainda não gravada, do lote em gravação ou do banco), ou nulo. */
    suspend fun find(key: String): String? {
        mutex.withLock { (pending[key] ?: writing[key])?.let { return it.result } }
        return db.translationCache().get(key)?.result
    }

    /** O leitor reutilizou um resultado: marca o uso para a limpeza por uso poupar o que ele lê. */
    suspend fun touch(key: String) {
        db.translationCache().touch(key, clock())
    }

    /** Um pedido explícito de capítulo encontrou o resultado pronto: fixa-o (fila e banco). */
    suspend fun pin(key: String, bookId: Long) {
        // Espera a gravação em curso: fixar antes de a linha existir no banco não faria nada.
        writeLock.withLock {
            mutex.withLock { pending[key]?.let { pending[key] = it.copy(pinned = true, bookId = bookId) } }
            db.translationCache().pin(key, bookId)
        }
    }

    /**
     * Guarda um resultado novo. [deferred] = trabalho de fundo: entra na fila e só vai ao disco quando a fila enche (ou em [flush]).
     * Retorna true se esta chamada gravou no disco.
     */
    suspend fun store(entry: TranslationCacheEntity, deferred: Boolean): Boolean {
        val batch = mutex.withLock {
            pending[entry.cacheKey] = entry
            if (deferred && pending.size < flushEvery) return false
            drainLocked()
        }
        write(batch)
        return true
    }

    /** Grava a fila inteira (o leitor saiu do livro, o app foi para segundo plano, o motor foi liberado). */
    suspend fun flush() {
        write(mutex.withLock { drainLocked() })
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
        mutex.withLock { keys.forEach { if (it in pending || it in writing) found += it else rest += it } }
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

    /** Passa a fila para o lote em gravação (chamar com [mutex]). */
    private fun drainLocked(): List<TranslationCacheEntity> {
        val batch = pending.values.toList()
        pending.clear()
        batch.forEach { writing[it.cacheKey] = it }
        return batch
    }

    /** Grava o lote (uma gravação por vez) e só então o tira da lista de "em gravação". Sempre espera a gravação em curso. */
    private suspend fun write(batch: List<TranslationCacheEntity>) = writeLock.withLock {
        if (batch.isEmpty()) return@withLock
        try {
            val dao = db.translationCache()
            dao.putAll(batch)
            putsSinceTrim += batch.size
            if (putsSinceTrim >= trimEvery) { dao.trim(keep); putsSinceTrim = 0 }
        } finally {
            // Mesmo com erro o lote sai de "em gravação": no pior caso o resultado se refaz, nunca fica preso na memória.
            mutex.withLock { batch.forEach { if (writing[it.cacheKey] === it) writing.remove(it.cacheKey) } }
        }
    }
}
