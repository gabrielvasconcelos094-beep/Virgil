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

    @Test fun comecaDoBlocoPedidoEParaNoErro() {
        val t = Fake(fail = "late"); val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc, fromBlock = 1)
        waitDone(p)
        assertThat(t.seen.none { it.text == "Chapter One" }).isTrue()
        assertThat(p.state.value.error).isEqualTo("falhou")
        assertThat(p.state.value.finished).isFalse()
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

    @Test fun motorRapidoNaoTraduzAFrente() {
        val t = object : Translator by Fake() { override val prefersBackgroundWork get() = false }
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        assertThat(p.available).isFalse()
        p.start(1, 0, Language.EN_GB, doc)
        assertThat(p.state.value.running).isFalse()
    }
}
