package app.virgil.engine.translation

import app.virgil.core.model.Language
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.TranslationEngineKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Test

class MlKitTranslatorTest {
    /** Tradutor de mentira com um dicionário de frases inteiras (não simula o ML Kit real, só a lógica ao redor dele). */
    private class FakeBackend(val table: Map<String, String>, have: Set<Language> = setOf(Language.EN_GB, Language.PT_BR)) : MlKitBackend {
        override val downloaded = MutableStateFlow(have)
        val calls = mutableListOf<String>()
        override suspend fun translate(from: Language, text: String): String { calls += text; return table[text] ?: error("sem tradução para: $text") }
        override suspend fun download(language: Language, wifiOnly: Boolean) = Result.success(Unit)
        override suspend fun delete(language: Language) = Result.success(Unit)
        override suspend fun refresh() {}
    }

    private fun run(t: Translator, r: TranslationRequest) = runBlocking { t.translate(r).toList() }
    private fun req(kind: SelectionKind, text: String, ctx: String? = null, lang: Language = Language.EN_GB) = TranslationRequest(kind, lang, text, ctx)

    @Test fun frasePassaDireto() {
        val t = MlKitTranslator(FakeBackend(mapOf("They talked for a while." to "Eles conversaram por um tempo.")))
        val done = run(t, req(SelectionKind.Sentence, "They talked for a while.")).last() as TranslationEvent.Done
        assertThat(done.text).isEqualTo("Eles conversaram por um tempo.")
    }

    @Test fun palavraNoContextoUsaADiferencaDoPrefixo() {
        val b = FakeBackend(mapOf("They talked" to "Eles conversaram", "They" to "Eles", "talked" to "falou"))
        val done = run(MlKitTranslator(b), req(SelectionKind.Word, "talked", "They talked for a while.")).last() as TranslationEvent.Done
        assertThat(done.text).isEqualTo("conversaram")        // flexionada, não a da palavra solta
    }

    @Test fun diferencaSujaCaiParaAPalavraSolta() {
        val b = FakeBackend(mapOf("The old man looked" to "O velho olhou para", "The old man" to "O homem velho", "looked" to "olhou"))
        val done = run(MlKitTranslator(b), req(SelectionKind.Word, "looked", "The old man looked at me.")).last() as TranslationEvent.Done
        assertThat(done.text).isEqualTo("olhou")
    }

    @Test fun primeiraPalavraDaFraseTraduzSozinha() {
        val b = FakeBackend(mapOf("Nobody" to "Ninguém"))
        val done = run(MlKitTranslator(b), req(SelectionKind.Word, "Nobody", "Nobody came.")).last() as TranslationEvent.Done
        assertThat(done.text).isEqualTo("Ninguém")
    }

    @Test fun idiomaNaoBaixadoAvisaEmVezDeFalharEmSilencio() {
        val t = MlKitTranslator(FakeBackend(emptyMap(), have = setOf(Language.PT_BR)))
        val ev = run(t, req(SelectionKind.Sentence, "Hello.")).last()
        assertThat((ev as TranslationEvent.Failed).message).contains("Inglês")
    }

    @Test fun idiomasBaixadosSaoReleitosDepoisDeReabrirOApp() {
        val b = object : MlKitBackend {
            override val downloaded = MutableStateFlow<Set<Language>>(emptySet())   // processo novo: nada lido ainda
            override suspend fun translate(from: Language, text: String) = "Oi."
            override suspend fun download(language: Language, wifiOnly: Boolean) = Result.success(Unit)
            override suspend fun delete(language: Language) = Result.success(Unit)
            override suspend fun refresh() { downloaded.value = setOf(Language.EN_GB, Language.PT_BR) }
        }
        assertThat(run(MlKitTranslator(b), req(SelectionKind.Sentence, "Hi.")).last()).isInstanceOf(TranslationEvent.Done::class.java)
    }

    @Test fun erroDoBackendViraFalhaSemDerrubarOApp() {
        val ev = run(MlKitTranslator(FakeBackend(emptyMap())), req(SelectionKind.Sentence, "x")).last()
        assertThat(ev).isInstanceOf(TranslationEvent.Failed::class.java)
    }

    @Test fun seletorUsaOMotorEscolhido() {
        val kind = MutableStateFlow(TranslationEngineKind.MlKit)
        val llm = object : Translator {
            override val status = MutableStateFlow<EngineStatus>(EngineStatus.NoModel)
            override fun translate(request: TranslationRequest) = kotlinx.coroutines.flow.flowOf<TranslationEvent>(TranslationEvent.Done("ia", false, 0))
            override fun release() {}
        }
        val ml = MlKitTranslator(FakeBackend(mapOf("Hi." to "Oi.")))
        val sw = SwitchableTranslator(llm, ml, kind, CoroutineScope(Dispatchers.Default))
        val end = System.currentTimeMillis() + 5_000
        while (sw.status.value !is EngineStatus.External) { check(System.currentTimeMillis() < end); Thread.sleep(10) }
        assertThat((run(sw, req(SelectionKind.Sentence, "Hi.")).last() as TranslationEvent.Done).text).isEqualTo("Oi.")
        assertThat(sw.prefersBackgroundWork).isFalse()
        kind.value = TranslationEngineKind.Llm
        while (sw.status.value !is EngineStatus.NoModel) { check(System.currentTimeMillis() < end); Thread.sleep(10) }
        assertThat((run(sw, req(SelectionKind.Sentence, "Hi.")).last() as TranslationEvent.Done).text).isEqualTo("ia")
        assertThat(sw.prefersBackgroundWork).isTrue()
    }
}
