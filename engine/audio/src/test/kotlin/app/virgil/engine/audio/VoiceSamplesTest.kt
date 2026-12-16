package app.virgil.engine.audio

import app.virgil.core.model.Language
import app.virgil.engine.tts.Pcm
import app.virgil.engine.tts.SentenceSynthesizer
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceSamplesTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Fake(val calls: IntArray, val silent: Boolean = false) : SentenceSynthesizer {
        var closed = false
        override suspend fun synthesize(text: String): Pcm {
            calls[0]++
            return Pcm(16_000, if (silent) ShortArray(0) else ShortArray(1600) { (it % 50).toShort() })
        }
        override fun close() { closed = true }
    }

    @Test fun `a amostra e gerada uma vez e depois vem do cache`() = runBlocking {
        val calls = IntArray(1)
        val fake = Fake(calls)
        val s = VoiceSamples(tmp.newFolder("c"), { true }) { fake }
        val a = s.neural(Language.FR, "Bonjour.")!!
        val b = s.neural(Language.FR, "Bonjour.")!!
        assertThat(calls[0]).isEqualTo(1)
        assertThat(b).isEqualTo(a)
        assertThat(a.length()).isGreaterThan(44)
        assertThat(fake.closed).isTrue()
        // outra frase gera outro arquivo; a primeira continua valendo
        val c = s.neural(Language.FR, "Autre phrase.")!!
        assertThat(c).isNotEqualTo(a)
        assertThat(calls[0]).isEqualTo(2)
    }

    @Test fun `sem voz instalada, sem voz neural no idioma ou sem audio nao devolve arquivo`() = runBlocking {
        val calls = IntArray(1)
        assertThat(VoiceSamples(tmp.newFolder("a"), { false }) { Fake(calls) }.neural(Language.FR, "x")).isNull()
        assertThat(VoiceSamples(tmp.newFolder("b"), { true }) { Fake(calls) }.neural(Language.IT, "x")).isNull()   // não existe voz neural livre
        assertThat(VoiceSamples(tmp.newFolder("c"), { true }) { Fake(calls, silent = true) }.neural(Language.FR, "x")).isNull()
        assertThat(calls[0]).isEqualTo(1)   // só o terceiro chegou a sintetizar
    }
}
