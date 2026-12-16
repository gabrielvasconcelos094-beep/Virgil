package app.virgil.feature.reader

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.data.termKey
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Passei a página sem tocar em nada": quando as palavras viram conhecidas e, principalmente, quando NÃO viram. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReadingProgressTest {
    private lateinit var db: VirgilDatabase
    private lateinit var vocab: VocabularyRepository
    private var now = 1_000_000L
    private val seg = TextSegmenter(Language.EN_GB)

    // página 1: bloco 0 (0..~60), página 2: bloco 1, página 3: bloco 2
    private val doc = ChapterDoc(
        0, "T", listOf(
            Block(BlockType.Paragraph, 0, "The old lighthouse stood quiet. She walked slowly home with Margaret."),
            Block(BlockType.Image, 70, ""),
            Block(BlockType.Paragraph, 100, "Nobody noticed the storm arriving. In 1999 it was different."),
            Block(BlockType.Paragraph, 200, "Fog covered everything, and silence followed."),
        ),
    )
    private val p2 = 100
    private val p3 = 200
    private val end = 300

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
        vocab = VocabularyRepository(db) { now }
    }

    @After fun tearDown() = db.close()

    private fun marker() = ReadingProgressMarker(vocab, { now })

    private suspend fun ReadingProgressMarker.at(offset: Int, afterMs: Long = 20_000, chapter: Int = 0, count: Boolean = true): Int {
        now += afterMs
        return settle(doc, chapter, offset, Language.EN_GB, seg, null, count)
    }

    private suspend fun known() = db.vocabulary().knownAmong("en-GB", listOf("the", "old", "lighthouse", "stood", "quiet", "she", "with", "margaret", "walked", "slowly", "home", "nobody", "noticed", "storm", "arriving", "in", "was", "different", "fog", "silence", "covered", "everything", "and", "followed", "it"))

    // ---- rastreador puro

    @Test fun avancoNormalGeraTrechoEPrimeiroPontoSoArmaABase() {
        val t = ReadingTracker()
        assertThat(t.settle(0, 0, 0)).isNull()                       // base
        assertThat(t.settle(0, 1200, 30_000)).isEqualTo(PassedSpan(0, 0, 1200))   // 40 caracteres/s
    }

    @Test fun voltarOuPararNaoMarcaMasMoveABase() {
        val t = ReadingTracker()
        t.settle(0, 2000, 0)
        assertThat(t.settle(0, 800, 30_000)).isNull()                // voltou
        assertThat(t.settle(0, 800, 40_000)).isNull()                // parado
        assertThat(t.settle(0, 2000, 70_000)).isEqualTo(PassedSpan(0, 800, 2000))   // só o que foi relido à frente, na nova base
    }

    @Test fun folhearRapidoPuloGrandeETrocaDeCapituloNaoContam() {
        val t = ReadingTracker()
        t.settle(0, 0, 0)
        assertThat(t.settle(0, 1200, 500)).isNull()                  // 2400 caracteres/s: folheando
        assertThat(t.settle(0, 9000, 400_000)).isNull()              // salto de 7800 caracteres (sumário, busca)
        assertThat(t.settle(1, 9100, 410_000)).isNull()              // outro capítulo: só rearma
        assertThat(t.settle(1, 9400, 420_000)).isEqualTo(PassedSpan(1, 9100, 9400))
    }

    @Test fun resetDepoisDeSaltoNaoMarcaOTrechoDoSalto() {
        val t = ReadingTracker()
        t.settle(0, 0, 0)
        t.reset()
        assertThat(t.settle(0, 3000, 30_000)).isNull()               // rearmou em 3000
        assertThat(t.settle(0, 3500, 60_000)).isEqualTo(PassedSpan(0, 3000, 3500))
    }

    // ---- extração

    @Test fun extraiPalavrasDoTrechoSemNomesProprios_numerosEExcluidas() {
        val words = PassedWords.extract(doc, PassedSpan(0, 0, end), Language.EN_GB, seg, setOf("storm"))
        assertThat(words.keys).containsAtLeast("old", "lighthouse", "walked", "nobody", "different", "fog")
        assertThat(words.keys).doesNotContain("margaret")            // nome próprio no meio da frase
        assertThat(words.keys).contains("the")                       // "The" no início da frase conta
        assertThat(words.keys).doesNotContain("1999")
        assertThat(words.keys).doesNotContain("storm")               // consultada nesta sessão
    }

    @Test fun soAsPalavrasQueComecamNoTrechoEntram() {
        val words = PassedWords.extract(doc, PassedSpan(0, p2, p3), Language.EN_GB, seg, emptySet())
        assertThat(words.keys).contains("nobody")
        assertThat(words.keys).doesNotContain("old")
        assertThat(words.keys).doesNotContain("fog")
    }

    @Test fun noAlemaoSubstantivosCapitalizadosEntram() {
        val de = ChapterDoc(0, "T", listOf(Block(BlockType.Paragraph, 0, "Der Mann liest ein Buch.")))
        val words = PassedWords.extract(de, PassedSpan(0, 0, 100), Language.DE, TextSegmenter(Language.DE), emptySet())
        assertThat(words.keys).containsAtLeast("mann", "buch")
    }

    // ---- marcador + banco

    @Test fun passarAPaginaSemTocarMarcaComoConhecidasSemCriarCartaoNemAparecerNasListas() = runBlocking<Unit> {
        val m = marker()
        assertThat(m.at(0)).isEqualTo(0)                              // base
        val n = m.at(p2)
        assertThat(n).isGreaterThan(5)
        assertThat(known()).containsAtLeast("old", "lighthouse", "walked")
        // origem Reading: não entra nas listas, na contagem nem no widget; não há cartão de revisão
        assertThat(db.vocabulary().observeCount().first()).isEqualTo(0)
        assertThat(vocab.readKnownCount().first()).isEqualTo(n)
        assertThat(db.reviews().newItems(50)).isEmpty()
    }

    @Test fun palavraTocadaNaSessaoNuncaViraConhecida_mesmoSemSalvamentoAutomatico() = runBlocking<Unit> {
        val m = marker()
        m.touch("lighthouse", seg)                                    // consulta sem linha no vocabulário (salvamento automático desligado)
        m.touch("She walked slowly home with Margaret.", seg)                  // frase consultada: todas as palavras ficam de fora
        m.at(0); m.at(p2)
        val k = known()
        assertThat(k).doesNotContain("lighthouse")
        assertThat(k).containsNoneOf("walked", "slowly", "home", "margaret")
        assertThat(k).containsAtLeast("old", "stood", "quiet")
    }

    /** A marca "ambos" é gravada como texto e volta igual (e vale como palavra marcada, não como conhecida). */
    @Test fun marcaAmbosGravaELe() = runBlocking<Unit> {
        val id = vocab.saveLookup("lighthouse", Language.EN_GB, SelectionKind.Word, "farol", "ctx", null, null, null, null)
        vocab.setMark(id, app.virgil.core.model.MarkKind.Both)
        assertThat(db.vocabulary().get(id)!!.markKind).isEqualTo("Both")
        assertThat(vocab.marks(Language.EN_GB).first()["lighthouse"]).isEqualTo(app.virgil.core.model.MarkKind.Both)
        assertThat(known()).doesNotContain("lighthouse")
    }

    @Test fun naoRebaixaPalavrasNovasEmAprendizadoNemMarcadas() = runBlocking<Unit> {
        val id = vocab.saveLookup("lighthouse", Language.EN_GB, SelectionKind.Word, "farol", "ctx", null, null, null, null)
        vocab.setMark(id, app.virgil.core.model.MarkKind.Pronunciation)
        val m = marker()
        m.at(0); m.at(p2)
        val row = db.vocabulary().get(id)!!
        assertThat(row.state).isEqualTo("New")
        assertThat(row.origin).isEqualTo("Tap")
        assertThat(row.translation).isEqualTo("farol")
        assertThat(known()).doesNotContain("lighthouse")
    }

    @Test fun voltarFolhearELugarNovoNaoMarcamNada() = runBlocking<Unit> {
        val m = marker()
        m.at(p2)                                                     // abre no meio
        assertThat(m.at(0)).isEqualTo(0)                             // voltou uma página
        assertThat(m.at(p3, afterMs = 100)).isEqualTo(0)             // dois blocos em 0,1 s: folheando
        m.reset()                                                    // salto (sumário/marcador/busca)
        assertThat(m.at(end - 1)).isEqualTo(0)
        assertThat(db.vocabulary().observeReadCount().first()).isEqualTo(0)
    }

    @Test fun comATraducaoNaTelaAProximaUnidadeNaoMarca() = runBlocking<Unit> {
        val m = marker()
        m.at(0, count = false)
        assertThat(m.at(p2, count = false)).isEqualTo(0)
        assertThat(m.at(p3, count = true)).isGreaterThan(0)           // a base avançou; este trecho foi lido sem tradução
    }

    @Test fun portuguesNaoEEstudado() = runBlocking<Unit> {
        val m = marker()
        now += 1; m.settle(doc, 0, 0, Language.PT_BR, seg, null)
        now += 20_000
        assertThat(m.settle(doc, 0, p2, Language.PT_BR, seg, null)).isEqualTo(0)
    }

    @Test fun tocarNumaPalavraConhecidaPorLeituraADevolveComoNovaComTraducao() = runBlocking<Unit> {
        val m = marker()
        m.at(0); m.at(p2)
        val before = db.vocabulary().find("en-GB", "lighthouse")!!
        assertThat(before.origin).isEqualTo("Reading"); assertThat(before.state).isEqualTo("Known")

        val wm = WordMarker(CoroutineScope(Dispatchers.Unconfined), vocab)
        var saved: Boolean? = null
        val sel = TextSelection(0, 8, 18, SelectionKind.Word)
        wm.begin(sel, "lighthouse", Language.EN_GB, autoSave = true,
            create = { error("não devia criar outra linha") }, onSaved = { saved = it },
            readWord = { vocab.onTapReadWord("lighthouse", Language.EN_GB, null, null, keep = true) })
        wm.ensure(sel) { error("não devia criar") }                  // aguarda o ciclo terminar
        assertThat(saved).isTrue()
        wm.fill(sel, "farol")
        val after = db.vocabulary().find("en-GB", "lighthouse")!!
        assertThat(after.id).isEqualTo(before.id)
        assertThat(after.origin).isEqualTo("Tap"); assertThat(after.state).isEqualTo("New")
        assertThat(after.translation).isEqualTo("farol")             // preenchida: o toque a trata como palavra nova
        assertThat(db.vocabulary().observeCount().first()).isEqualTo(1)
    }

    @Test fun comSalvamentoAutomaticoDesligadoTocarEmPalavraDeLeituraApagaALinhaEmVezDeCriarEntrada() = runBlocking<Unit> {
        val m = marker(); m.at(0); m.at(p2)
        val wm = WordMarker(CoroutineScope(Dispatchers.Unconfined), vocab)
        var saved: Boolean? = null
        val sel = TextSelection(0, 8, 18, SelectionKind.Word)
        wm.begin(sel, "lighthouse", Language.EN_GB, autoSave = false,
            create = { error("sem salvamento automático não cria") }, onSaved = { saved = it },
            readWord = { vocab.onTapReadWord("lighthouse", Language.EN_GB, null, null, keep = false) })
        wm.fill(sel, "farol")                                       // aguarda o ciclo
        assertThat(saved).isFalse()
        assertThat(db.vocabulary().find("en-GB", "lighthouse")).isNull()          // deixa de contar como conhecida
        assertThat(db.vocabulary().observeCount().first()).isEqualTo(0)          // e não virou entrada do vocabulário
    }

    @Test fun ultimaPaginaDoCapituloContaAoViraroCapitulo() = runBlocking<Unit> {
        val m = marker()
        m.at(0); m.at(p3)                                            // lê até o último "bloco"
        now += 20_000
        assertThat(m.settle(doc, 0, doc.charCount, Language.EN_GB, seg, null)).isGreaterThan(0)
        assertThat(db.vocabulary().knownAmong("en-GB", listOf("fog", "silence", "followed"))).containsExactly("fog", "silence", "followed")
    }

    @Test fun marcarOuSalvarUmaPalavraDeLeituraTambemAReativa() = runBlocking<Unit> {
        val m = marker(); m.at(0); m.at(p2)
        val id = vocab.saveLookup("quiet", Language.EN_GB, SelectionKind.Word, "quieto", "ctx", null, null, null, null)
        val row = db.vocabulary().get(id)!!
        assertThat(row.origin).isEqualTo("Tap"); assertThat(row.state).isEqualTo("New"); assertThat(row.translation).isEqualTo("quieto")
        val id2 = db.vocabulary().find("en-GB", "stood")!!.id
        vocab.setMark(id2, app.virgil.core.model.MarkKind.Meaning)
        assertThat(db.vocabulary().get(id2)!!.origin).isEqualTo("Tap")
    }

    @Test fun esquecerRemoveSoAsPalavrasDeLeitura() = runBlocking<Unit> {
        vocab.saveLookup("kept", Language.EN_GB, SelectionKind.Word, "mantida", "c", null, null, null, null)
        val m = marker(); m.at(0); m.at(p2)
        assertThat(vocab.forgetReadKnown()).isGreaterThan(0)
        assertThat(db.vocabulary().find("en-GB", "kept")).isNotNull()
        assertThat(db.vocabulary().find("en-GB", "lighthouse")).isNull()
    }

    @Test fun chaveDoTermoDeLeituraÉAMesmaDoToque() {
        // a palavra gravada por leitura e a consultada por toque têm de cair na mesma linha
        assertThat(termKey("Lighthouse")).isEqualTo(termKey("lighthouse,"))
    }
}
