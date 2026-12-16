package app.virgil.engine.translation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.TranslationCacheEntity
import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.core.modelpack.sha256Hex
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Cache de traduções: escrita em lote do trabalho de fundo, fixação de capítulos e o que o motor grava (ou não) ao acertar o cache. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TranslationCacheTest {
    private lateinit var db: VirgilDatabase

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun entry(i: Int, pinned: Boolean = false, book: Long? = null) =
        TranslationCacheEntity("k$i", "m", "Word", "en-GB", "w$i", "r$i", null, i.toLong(), i.toLong(), bookId = book, pinned = pinned)

    @Test fun `resultados de fundo esperam a fila encher, mas ja podem ser lidos`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 5)
        repeat(4) { assertThat(cache.store(entry(it), deferred = true)).isFalse() }
        assertThat(db.translationCache().observeSize().first()).isEqualTo(0)       // nada foi ao disco ainda
        assertThat(cache.find("k2")).isEqualTo("r2")                                 // mas ninguém traduz de novo
        assertThat(cache.store(entry(4), deferred = true)).isTrue()                  // a quinta enche a fila: uma transação com as cinco
        assertThat(db.translationCache().observeSize().first()).isEqualTo(5)
        assertThat(cache.pendingCount()).isEqualTo(0)
    }

    @Test fun `quem procura um resultado o acha mesmo com gravacoes e esvaziamentos acontecendo ao mesmo tempo`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 7)
        val misses = java.util.concurrent.atomic.AtomicInteger()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val writers = (0 until 300).map { i ->
                async {
                    cache.store(entry(i), deferred = i % 3 != 0)
                    if (cache.find("k$i") != "r$i") misses.incrementAndGet()     // acabou de ser guardado: nunca pode "sumir" no meio da gravação
                    if (i % 25 == 0) cache.flush()
                }
            }
            writers.forEach { it.await() }
        }
        cache.flush()
        assertThat(misses.get()).isEqualTo(0)
        assertThat(db.translationCache().observeSize().first()).isEqualTo(300)
    }

    @Test fun `resultado pedido pelo leitor vai ao disco na hora e leva a fila junto`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 50)
        cache.store(entry(1), deferred = true)
        cache.store(entry(2), deferred = true)
        assertThat(cache.store(entry(3), deferred = false)).isTrue()
        assertThat(db.translationCache().observeSize().first()).isEqualTo(3)
    }

    @Test fun `apagar por chave leva a fila junto, inclusive o que estava fixado, e poupa o resto`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 50)
        cache.store(entry(1, pinned = true, book = 4), deferred = false)
        cache.store(entry(2, book = 4), deferred = true)          // ainda na fila
        cache.store(entry(3, book = 5), deferred = true)
        assertThat(cache.forget(listOf("k1", "k2", "k9"))).isEqualTo(2)
        assertThat(cache.find("k1")).isNull()
        assertThat(cache.find("k2")).isNull()
        assertThat(cache.find("k3")).isEqualTo("r3")
        assertThat(cache.pendingCount()).isEqualTo(0)             // nada da fila é regravado depois
    }

    @Test fun `apagar o livro tira so as traducoes dele`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 50)
        cache.store(entry(1, pinned = true, book = 4), deferred = false)
        cache.store(entry(2, book = 4), deferred = true)
        cache.store(entry(3, book = 5), deferred = false)
        cache.store(entry(4, book = null), deferred = false)
        assertThat(cache.forgetBook(4)).isEqualTo(2)
        assertThat(db.translationCache().observeSize().first()).isEqualTo(2)
        assertThat(cache.find("k3")).isEqualTo("r3")
    }

    @Test fun `esvaziar a fila grava o que sobrou`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 50)
        cache.store(entry(1), deferred = true)
        cache.flush()
        assertThat(db.translationCache().get("k1")!!.result).isEqualTo("r1")
        cache.flush()                                                                // sem nada na fila: não faz nada
        assertThat(db.translationCache().observeSize().first()).isEqualTo(1)
    }

    @Test fun `a limpeza por uso roda a cada tantas gravacoes e poupa os fixados`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, keep = 3, flushEvery = 1, trimEvery = 6)
        repeat(3) { cache.store(entry(100 + it, pinned = true, book = 4), deferred = false) }   // 3 gravações
        repeat(3) { cache.store(entry(it), deferred = false) }                                  // 6ª: a limpeza roda, mas só há 3 não fixados
        repeat(2) { cache.store(entry(3 + it), deferred = false) }
        assertThat(db.translationCache().unpinnedCount()).isEqualTo(5)                           // passou do limite e ainda não limpou
        repeat(3) { cache.store(entry(5 + it), deferred = false) }
        assertThat(db.translationCache().unpinnedCount()).isEqualTo(8)
        cache.store(entry(8), deferred = false)                                                  // 6 gravações desde a última limpeza
        assertThat(db.translationCache().unpinnedCount()).isEqualTo(3)
        assertThat(db.translationCache().get("k8")).isNotNull()                                  // ficam os mais recentes
        assertThat(db.translationCache().get("k0")).isNull()
        assertThat(db.translationCache().observePinned().first()).isEqualTo(3)                   // os fixados nunca entram na conta
    }

    @Test fun `fixar um resultado que ainda esta na fila vale quando ele for gravado`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 50)
        cache.store(entry(1), deferred = true)
        cache.pin("k1", bookId = 8)
        cache.flush()
        val row = db.translationCache().get("k1")!!
        assertThat(row.pinned).isTrue(); assertThat(row.bookId).isEqualTo(8)
    }

    // ---- o motor: o que o acerto do cache grava

    private val modelBytes = ByteArray(10_000) { (it * 7).toByte() }
    private val spec = ModelSpec(
        id = "teste", displayName = "Teste", summaryPt = "", fileName = "teste.gguf", url = "https://exemplo/resolve/abcdef0123456789/teste.gguf",
        sha256 = sha256Hex(modelBytes.inputStream()), sizeBytes = modelBytes.size.toLong(), licenseName = "Apache-2.0", licenseUrl = "", licenseNoticePt = null,
        family = PromptFamily.TranslateGemma, recommendedRamBytes = 0,
    )

    private suspend fun engineWith(request: TranslationRequest, result: String): LocalTranslationEngine {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = ModelStore(ctx, db, catalog = listOf(spec), freeSpace = { 10_000_000_000 })
        store.dir.listFiles()?.forEach { it.delete() }
        store.fileFor(spec).writeBytes(modelBytes)
        store.markReady(spec)
        withTimeout(5_000) { store.installed.first { it != null } }
        db.translationCache().put(TranslationCacheEntity(LocalTranslationEngine.cacheKey(spec, request), spec.id, request.kind.name, request.language.tag, request.text, result, null, 1, 1))
        return LocalTranslationEngine(db, store, nativeLibDir = null, cpuSupported = true, threads = 1)
    }

    private fun word(background: Boolean, pin: Boolean = false, book: Long? = 3) =
        TranslationRequest(SelectionKind.Word, Language.EN_GB, "bright", "The bright moon rose.", bookId = book, chapterIndex = 1, background = background, pin = pin)

    @Test fun `o toque no cache conta como consulta e o trabalho de fundo nao`() = runBlocking {
        val fg = word(background = false, book = null)
        val engine = engineWith(fg, "brilhante")
        val hit = withTimeout(5_000) { engine.translate(fg).toList().filterIsInstance<TranslationEvent.Done>().single() }
        assertThat(hit.text).isEqualTo("brilhante"); assertThat(hit.fromCache).isTrue()
        // O uso e a consulta são gravados depois de a resposta sair (para o toque não esperar o disco): espera-se a gravação.
        withTimeout(5_000) { while (db.vocabulary().observeLookupCount().first() < 1 || db.translationCache().get(LocalTranslationEngine.cacheKey(spec, fg))!!.hitCount < 1) delay(20) }
        assertThat(db.vocabulary().observeLookupCount().first()).isEqualTo(1)
        assertThat(db.translationCache().get(LocalTranslationEngine.cacheKey(spec, fg))!!.hitCount).isEqualTo(1)

        repeat(3) { withTimeout(5_000) { engine.translate(word(background = true, book = null)).toList() } }
        assertThat(db.vocabulary().observeLookupCount().first()).isEqualTo(1)         // 3 leituras de fundo: nenhuma consulta nova
        assertThat(db.translationCache().get(LocalTranslationEngine.cacheKey(spec, fg))!!.hitCount).isEqualTo(1)   // nem "uso" gravado
    }

    @Test fun `o pedido de capitulo fixa o que ja estava no cache`() = runBlocking {
        val fg = word(background = false)
        val engine = engineWith(fg, "brilhante")
        val key = LocalTranslationEngine.cacheKey(spec, fg)
        assertThat(db.translationCache().get(key)!!.pinned).isFalse()
        withTimeout(5_000) { engine.translate(word(background = true, pin = true)).toList() }
        val row = db.translationCache().get(key)!!
        assertThat(row.pinned).isTrue(); assertThat(row.bookId).isEqualTo(3)
        assertThat(db.vocabulary().observeLookupCount().first()).isEqualTo(0)
    }

    @Test fun `cached diz o que ja esta pronto, so fixa quando o pedido e de capitulo e enxerga a fila de fundo`() = runBlocking {
        val fg = word(background = false)
        val engine = engineWith(fg, "brilhante")
        val other = fg.copy(text = "dim", context = "A dim lamp.")
        val key = LocalTranslationEngine.cacheKey(spec, fg)
        // consulta sem pin (como o "continuar" ao abrir o painel): nada é fixado
        assertThat(engine.cached(listOf(fg, other))).containsExactly(true, false).inOrder()
        assertThat(db.translationCache().get(key)!!.pinned).isFalse()
        // pedido de capítulo: fixa o que já existe
        assertThat(engine.cached(listOf(fg.copy(pin = true, background = true), other.copy(pin = true, background = true)))).containsExactly(true, false).inOrder()
        assertThat(db.translationCache().get(key)!!.pinned).isTrue()
    }

    @Test fun `cancelBackground sem trabalho de fundo em andamento nao faz nada`() {
        val engine = runBlocking { engineWith(word(background = false, book = null), "x") }
        engine.cancelBackground()          // não pode lançar nem afetar um pedido futuro
        val r = runBlocking { withTimeout(5_000) { engine.translate(word(background = false, book = null)).toList() } }
        assertThat(r.filterIsInstance<TranslationEvent.Done>().single().text).isEqualTo("x")
    }

    @Test fun `existing enxerga resultados de fundo que ainda estao na fila`() = runBlocking {
        val cache = TranslationCache(db, clock = { 1L }, flushEvery = 50)
        cache.store(entry(1, book = 3), deferred = true)
        assertThat(cache.pendingCount()).isEqualTo(1)
        assertThat(cache.existing(listOf("k1", "k2"), pinBook = 3)).containsExactly("k1")
        assertThat(db.translationCache().get("k1")!!.pinned).isTrue()
    }
}
