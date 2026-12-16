package app.virgil.feature.reader

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.database.entity.BookEntity
import app.virgil.core.model.Language
import app.virgil.core.model.power.PauseReason
import app.virgil.core.model.power.Thermal
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sobreviver a reinício, falha e erro por parágrafo: o estado vem do banco e do cache, nunca da memória. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PretranslationPersistenceTest {
    private lateinit var db: VirgilDatabase
    private var bookId = 0L
    private val scopes = mutableListOf<CoroutineScope>()
    private val doc = ChapterDoc(
        0, "T", listOf(
            Block(BlockType.Paragraph, 0, "They talked for a while. It was late."),
            Block(BlockType.Paragraph, 40, "Nobody came tonight."),
            Block(BlockType.Paragraph, 70, "Silence followed everything."),
        ),
    )

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        bookId = runBlocking {
            db.books().insertImported(
                BookEntity(
                    title = "T", author = null, language = "en-GB", languageVariant = null, format = "EPUB", storageDir = "b1", coverPath = null,
                    contentHash = "h", fileSize = 1, publisher = null, description = null, publishedDate = null, chapterCount = 1, totalChars = 100,
                    addedAt = 1, lastOpenedAt = null, finishedAt = null,
                ),
                emptyList(), emptyList(),
            )
        }
    }

    @After fun tearDown() { scopes.forEach { it.cancel() }; db.close() }

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
    private fun runner(t: FakeTranslator, env: Env, scope: CoroutineScope = newScope()) =
        ChapterPretranslator(t, scope, batchGate = env.batch, followGate = env.follow, db = db, tapBackoffMs = 50, peakRssKb = { 77 })

    // 5 + 6 — o processo morre no meio; o novo processo oferece continuar e só refaz o que falta
    @Test fun reinicioContinuaDoProximoBlocoSemDuplicar() {
        val t = FakeTranslator()                         // seu "cache" faz o papel do translation_cache, que sobrevive ao processo
        val env = Env()
        val dead = newScope()
        val p1 = runner(t, env, dead)
        t.slow = setOf("Nobody came tonight.")
        p1.start(bookId, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        val doneBefore = t.inferences.get()
        assertThat(doneBefore).isGreaterThan(0)
        // "kill": o escopo morre sem cancel() nem finalização
        dead.cancel()
        Thread.sleep(100)
        runBlocking { assertThat(db.pretranslation().job(bookId, 0)!!.state).isEqualTo("Running") }

        t.slow = emptySet()
        val p2 = runner(t, Env())
        runBlocking { p2.inspect(bookId, 0, Language.EN_GB, doc) }
        val st = p2.state.value
        assertThat(st.phase).isEqualTo(JobPhase.Interrupted)
        assertThat(st.done).isEqualTo(doneBefore)                 // vindo do cache, não de memória
        assertThat(st.blocks[0]).isEqualTo(BlockState.Done)
        assertThat(st.blocks[1]).isEqualTo(BlockState.Pending)    // o parágrafo interrompido não consta como concluído
        assertThat(st.message()).contains("ficou pela metade")
        val startedAfterInspect = t.started.size

        p2.start(bookId, 0, Language.EN_GB, doc, st.fromBlock)
        waitFor { p2.state.value.finished }
        assertThat(t.inferences.get()).isEqualTo(p2.state.value.total)             // nenhum item rodou duas vezes
        assertThat(t.started.drop(startedAfterInspect).none { it.text == "Chapter One" }).isTrue()
        runBlocking { assertThat(db.pretranslation().job(bookId, 0)!!.state).isEqualTo("Finished") }
    }

    @Test fun pausaPorCalorFicaGravadaComOMotivo() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(bookId, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        env.device.set { it.copy(thermalStatus = Thermal.CRITICAL) }
        waitFor { p.state.value.pause == PauseReason.ThermalCritical }
        waitFor { runBlocking { db.pretranslation().job(bookId, 0)?.state } == "Paused" }
        val row = runBlocking { db.pretranslation().job(bookId, 0)!! }
        assertThat(row.pauseReason).isEqualTo("ThermalCritical")
        assertThat(row.manualPause).isFalse()
        assertThat(row.thermalPauses).isEqualTo(1)
        assertThat(row.peakThermal).isEqualTo(Thermal.CRITICAL)
        // reiniciar o app com a tarefa pausada por calor: continua oferecida, não rodando
        val p2 = runner(t, Env(), newScope())
        runBlocking { p2.inspect(bookId, 0, Language.EN_GB, doc) }
        assertThat(p2.state.value.phase).isEqualTo(JobPhase.Interrupted)
        assertThat(p2.state.value.running).isFalse()
    }

    @Test fun errosPorParagrafoFicamGravadosENaoViramConcluidos() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.failText = "Nobody came tonight."
        p.start(bookId, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        val errors = runBlocking { db.pretranslation().errors(db.pretranslation().job(bookId, 0)!!.id) }
        assertThat(errors.map { it.blockIndex }).containsExactly(1)
        // no próximo uso, o parágrafo com erro é tentado de novo (nova tarefa limpa os erros)
        t.failText = null
        val p2 = runner(t, Env())
        p2.start(bookId, 0, Language.EN_GB, doc)
        waitFor { p2.state.value.finished }
        assertThat(p2.state.value.blocks).containsExactly(BlockState.Done, BlockState.Done, BlockState.Done)
        assertThat(p2.state.value.errorItems).isEqualTo(0)
        assertThat(runBlocking { db.pretranslation().errors(db.pretranslation().job(bookId, 0)!!.id) }).isEmpty()
    }

    @Test fun medicoesGravadasSemTexto() {
        val t = FakeTranslator(); val p = runner(t, Env())
        p.start(bookId, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        val row = runBlocking { db.pretranslation().job(bookId, 0)!! }
        assertThat(row.inferredItems).isEqualTo(t.inferences.get())
        assertThat(row.inferenceMs).isEqualTo(5L * t.inferences.get())    // soma dos tempos que o motor informou
        assertThat(row.peakRssKb).isEqualTo(77)
        assertThat(row.batteryStart).isEqualTo(80)
        assertThat(row.doneItems).isEqualTo(row.totalItems)
    }

    /** Cancelar e pedir "continuar" logo em seguida: a linha gravada do novo pedido não pode ficar como "Cancelled". */
    @Test fun cancelarEContinuarNaMesmaHoraTerminaComoConcluido() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(bookId, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        p.cancel()
        t.slow = emptySet()
        p.start(bookId, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        Thread.sleep(200)                                           // dá tempo de qualquer gravação atrasada do cancelamento
        assertThat(runBlocking { db.pretranslation().job(bookId, 0)!!.state }).isEqualTo("Finished")
        assertThat(t.inferences.get()).isEqualTo(p.state.value.total)
        assertThat(t.maxConcurrent).isEqualTo(1)
    }
}
