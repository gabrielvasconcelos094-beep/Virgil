package app.virgil.feature.reader

import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ChapterPretranslatorTest {
    private val doc = ChapterDoc(
        0, "T", listOf(
            Block(BlockType.Heading, 0, "Chapter One"),
            Block(BlockType.Paragraph, 12, "They talked for a while. It was late."),
            Block(BlockType.Image, 50, ""),
            Block(BlockType.Paragraph, 51, "Nobody came."),
        ),
    )

    private class Fake(val fail: String? = null) : Translator {
        override val status = MutableStateFlow<EngineStatus>(EngineStatus.Idle(app.virgil.engine.translation.ModelCatalog.TranslateGemma4B))
        val seen = java.util.Collections.synchronizedList(mutableListOf<TranslationRequest>())
        override fun translate(request: TranslationRequest) = flow {
            seen += request
            emit(TranslationEvent.Started)
            if (request.text == fail) emit(TranslationEvent.Failed("falhou")) else emit(TranslationEvent.Done("pt:" + request.text, false, 1))
        }
        override fun release() {}
        override suspend fun cached(requests: List<TranslationRequest>) = requests.map { false }
    }

    private fun waitDone(p: ChapterPretranslator) {
        val end = System.currentTimeMillis() + 10_000
        while (p.state.value.running) { check(System.currentTimeMillis() < end); Thread.sleep(10) }
    }

    @Test fun traduzFrasesEPalavrasComOContextoDaFraseEMesmoPedidoDoToque() {
        val t = Fake(); val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc)
        waitDone(p)
        assertThat(p.state.value.finished).isTrue()
        assertThat(p.state.value.done).isEqualTo(p.state.value.total)
        val words = t.seen.filter { it.kind == SelectionKind.Word }
        // "talked" é pedido com a frase inteira como contexto: igual ao pedido feito ao tocar na palavra
        assertThat(words.single { it.text == "talked" }.context).isEqualTo("They talked for a while.")
        assertThat(words.single { it.text == "Nobody" }.context).isEqualTo("Nobody came.")
        assertThat(t.seen.filter { it.kind == SelectionKind.Sentence }.map { it.text })
            .containsExactly("Chapter One", "They talked for a while.", "It was late.", "Nobody came.").inOrder()
        assertThat(words.none { it.text.length < 3 }).isTrue()       // "a" fica de fora
    }

    /**
     * Toque no Leitor (contexto = sentenceAround), toque no Estudo (contexto = texto da unidade, vindo de sentences) e o plano do
     * capítulo precisam gerar a MESMA chave de cache; senão o que foi traduzido antes não seria encontrado ao tocar.
     */
    @Test fun planoToqueDoLeitorEToqueDoEstudoGeramAMesmaChaveDeCache() {
        val spec = app.virgil.engine.translation.ModelCatalog.TranslateGemma4B
        val amostras = mapOf(
            Language.EN_GB to "“Oh! Single again,” she said. Mr. Brown didn’t answer; he left at 5 p.m. It was late.",
            Language.FR to "« Qu’est-ce que c’est ? » dit-il. L’homme s’est levé. Il n’a rien répondu.",
            Language.DE to "Er sagte: „Das ist gut.“ Dann ging er nach Hause. Es war spät.",
            Language.ES to "—¿Dónde estás? —preguntó él. No lo sé. Quizá mañana.",
            Language.IT to "L’uomo disse: «Non lo so». Poi uscì. Era tardi.",
        )
        for ((lang, texto) in amostras) {
            val d = ChapterDoc(0, "T", listOf(Block(BlockType.Paragraph, 0, texto)))
            val plano = ChapterPretranslator(Fake(), CoroutineScope(Dispatchers.Default)).plan(1, 0, lang, d, 0)
                .map { it.request }.filter { it.kind == SelectionKind.Word }
            assertThat(plano).isNotEmpty()
            val seg = app.virgil.core.text.TextSegmenter(lang)
            val unidades = seg.sentences(texto).map { texto.substring(it.first, it.last + 1) }
            for (req in plano) {
                val pos = texto.indexOf(req.text, texto.indexOf(req.context!!))
                val toqueLeitor = seg.sentenceAround(texto, pos, pos + req.text.length).let { texto.substring(it.first, it.last + 1) }
                val toqueEstudo = unidades.single { it == req.context }
                val chave = app.virgil.engine.translation.LocalTranslationEngine.cacheKey(spec, req)
                for (ctx in listOf(toqueLeitor, toqueEstudo)) {
                    val outro = TranslationRequest(SelectionKind.Word, lang, req.text, ctx, 9L, 3)
                    assertThat(app.virgil.engine.translation.LocalTranslationEngine.cacheKey(spec, outro)).isEqualTo(chave)
                }
            }
        }
    }

    @Test fun comecaDoBlocoPedidoEUmErroNaoParaOCapitulo() {
        val t = Fake(fail = "late"); val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc, fromBlock = 1)
        waitDone(p)
        assertThat(t.seen.none { it.text == "Chapter One" }).isTrue()
        // um item que falha não derruba o capítulo: o erro fica registrado no parágrafo e a tarefa segue
        assertThat(p.state.value.finished).isTrue()
        assertThat(p.state.value.errorItems).isEqualTo(1)
    }

    @Test fun semModeloAvisaEmVezDeFingir() {
        val t = Fake(); t.status.value = EngineStatus.NoModel
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc)
        assertThat(p.state.value.running).isFalse()
        assertThat(p.state.value.error).contains("modelo")
        assertThat(t.seen).isEmpty()
    }

    private fun waitFor(c: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!c()) { check(System.currentTimeMillis() < end) { "tempo esgotado" }; Thread.sleep(10) } }

    @Test fun janelaTraduzSoOBlocoAtualEOsSeguintes() {
        val t = Fake(); val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.follow(1, 0, Language.EN_GB, doc, block = 1, paused = false, ahead = 0)      // só o bloco 1
        waitFor { t.seen.any { it.text == "It was late." } }
        Thread.sleep(100)
        assertThat(t.seen.none { it.text == "Nobody came." || it.text == "Chapter One" }).isTrue()
        val before = t.seen.size
        p.follow(1, 0, Language.EN_GB, doc, block = 1, paused = false, ahead = 0)      // mesma posição: nada novo é disparado
        Thread.sleep(100)
        assertThat(t.seen.size).isEqualTo(before)
        p.follow(1, 0, Language.EN_GB, doc, block = 3, paused = false, ahead = 3)      // leitor avançou
        waitFor { t.seen.any { it.text == "Nobody came." } }
    }

    @Test fun cartaoAbertoPausaAJanela() {
        val t = Fake(); val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.follow(1, 0, Language.EN_GB, doc, block = 0, paused = true)
        Thread.sleep(150)
        assertThat(t.seen).isEmpty()
    }

    /** Regressão do fechamento do app: um toque interrompe o item de fundo (o fluxo fecha sem resultado) e isso não pode derrubar nada. */
    @Test fun itemInterrompidoPorUmToqueNaoDerrubaEEhRefeito() {
        var calls = 0
        val t = object : Translator {
            override val status = MutableStateFlow<EngineStatus>(EngineStatus.Idle(app.virgil.engine.translation.ModelCatalog.TranslateGemma4B))
            override fun translate(request: TranslationRequest) = flow {
                if (calls++ == 0) return@flow                    // primeira tentativa: interrompida, sem Done
                emit(TranslationEvent.Done("pt", false, 1))
            }
            override fun release() {}
        }
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc)
        waitDone(p)
        assertThat(p.state.value.finished).isTrue()
        p.follow(1, 0, Language.EN_GB, doc, block = 1, paused = false)   // a janela também sobrevive a fluxos vazios
        Thread.sleep(100)
    }

    @Test fun pedidosDeFundoSaoMarcadosComoFundo() {
        val t = Fake(); val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc); waitDone(p)
        assertThat(t.seen.all { it.background }).isTrue()
    }
}
