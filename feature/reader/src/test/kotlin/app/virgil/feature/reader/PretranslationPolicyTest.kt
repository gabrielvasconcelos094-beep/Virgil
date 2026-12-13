package app.virgil.feature.reader

import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.ModelCatalog
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class PretranslationPolicyTest {
    private val doc = ChapterDoc(0, "T", listOf(Block(BlockType.Paragraph, 0, "They talked for a while. It was late.")))

    private class Fake : Translator {
        override val status = MutableStateFlow<EngineStatus>(EngineStatus.Idle(ModelCatalog.TranslateGemma4B))
        val seen = java.util.Collections.synchronizedList(mutableListOf<TranslationRequest>())
        override fun translate(request: TranslationRequest) = flow {
            seen += request
            emit(TranslationEvent.Started)
            emit(TranslationEvent.Done("pt:" + request.text, false, 1))
        }
        override fun release() {}
    }

    private fun waitFor(c: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!c()) { check(System.currentTimeMillis() < end) { "tempo esgotado" }; Thread.sleep(10) } }

    @Test fun palavrasJaConhecidasNaoSaoTraduzidasMasFrasesSim() {
        val t = Fake()
        val asked = AtomicReference<Collection<String>>()
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default), known = KnownWordsFilter { _, keys -> asked.set(keys); setOf("talked", "late") })
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        val palavras = t.seen.filter { it.kind == SelectionKind.Word }.map { it.text }
        assertThat(palavras).containsExactly("They", "for", "while", "was")
        assertThat(t.seen.filter { it.kind == SelectionKind.Sentence }).hasSize(2)
        assertThat(p.state.value.skippedKnown).isEqualTo(2)
        assertThat(p.state.value.done).isEqualTo(p.state.value.total)
        // o filtro recebeu chaves normalizadas, em uma única consulta
        assertThat(asked.get()).containsAtLeast("talked", "they", "while", "late")
    }

    @Test fun pedidosDoCapituloVaoFixadosEOsDaJanelaNao() {
        val t = Fake()
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default))
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        assertThat(t.seen.all { it.pin && it.background }).isTrue()
        val t2 = Fake(); val q = ChapterPretranslator(t2, CoroutineScope(Dispatchers.Default))
        q.follow(1, 0, Language.EN_GB, doc, 0, paused = false)
        waitFor { t2.seen.isNotEmpty() }
        Thread.sleep(200)
        assertThat(t2.seen.none { it.pin }).isTrue()
        assertThat(t2.seen.all { it.background }).isTrue()
        q.stopFollowing()
    }

    @Test fun janelaAutomaticaNaoTraduzComBateriaBaixaMasRetomaQuandoMelhora() {
        val t = Fake(); var motivo: String? = "a bateria está baixa"
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default), power = PowerPolicy { motivo })
        p.follow(1, 0, Language.EN_GB, doc, 0, paused = false)
        Thread.sleep(300)
        assertThat(t.seen).isEmpty()
        motivo = null
        p.follow(1, 0, Language.EN_GB, doc, 0, paused = false)   // a tela repete a checagem a cada 1,5 s
        waitFor { t.seen.isNotEmpty() }
        p.stopFollowing()
    }

    @Test fun capituloEmPausaMostraOMotivoERetomaSozinho() {
        val t = Fake(); val motivo = AtomicReference<String?>("o aparelho está aquecido")
        val p = ChapterPretranslator(t, CoroutineScope(Dispatchers.Default), power = PowerPolicy { motivo.get() }, pausePollMillis = 20)
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.paused != null }
        assertThat(p.state.value.paused).contains("aquecido")
        assertThat(p.state.value.running).isTrue()
        assertThat(t.seen).isEmpty()
        motivo.set(null)
        waitFor { p.state.value.finished }
        assertThat(p.state.value.paused).isNull()
        assertThat(t.seen).isNotEmpty()
    }

    @Test fun regrasDeEnergia() {
        fun r(save: Boolean = false, pct: Int = 80, ch: Boolean = false, th: Int = 0) = PowerRules.reason(PowerSnapshot(save, pct, ch, th))
        assertThat(r()).isNull()
        assertThat(r(th = 2)).contains("aquecido")
        assertThat(r(th = 1)).isNull()                      // THERMAL_STATUS_LIGHT ainda é tranquilo
        assertThat(r(save = true)).contains("economia")
        assertThat(r(save = true, ch = true)).isNull()      // na tomada a economia não impede
        assertThat(r(pct = 15)).contains("bateria")
        assertThat(r(pct = 15, ch = true)).isNull()
        assertThat(r(pct = -1)).isNull()                    // sem leitura da bateria não bloqueia
        assertThat(r(pct = 20)).isNull()
    }
}
