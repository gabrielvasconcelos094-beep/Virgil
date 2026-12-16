package app.virgil.engine.tts

import app.virgil.core.model.Language
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.DelicateCoroutinesApi
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(DelicateCoroutinesApi::class)
class TtsCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Voz de teste: um tom de duração proporcional ao texto, para conferir tempos e concatenação. */
    private class ToneSynth(val rate: Int = 16_000, val failAt: Int = -1) : SentenceSynthesizer {
        var calls = 0
        val spoken = mutableListOf<String>()
        override suspend fun synthesize(text: String): Pcm {
            if (calls++ == failAt) error("falha simulada")
            spoken += text
            return Pcm(rate, ShortArray(rate / 10 * (1 + text.length / 10)) { (it % 100).toShort() })
        }
    }

    private val blocks = listOf(
        SpeechBlock(0, "Capítulo Um"),
        SpeechBlock(1, "Il était une fois un roi. Il avait trois fils, et chacun d'eux était brave. Mais le plus jeune l'était davantage."),
        SpeechBlock(2, "Fin."),
    )

    @Test fun `normalizador expande numeros e abreviacoes e remove simbolos`() {
        assertThat(SpeechNormalizer.normalize("En 1815, M. Dupont avait 21 ans — et 1\u00A0234 francs.", Language.FR))
            .isEqualTo("En mille huit cent quinze, monsieur Dupont avait vingt et un ans et mille deux cent trente-quatre francs.")
        assertThat(SpeechNormalizer.normalize("Mr. Darcy paid 3.5 pounds in 1815.", Language.EN_GB))
            .isEqualTo("mister Darcy paid three point five pounds in eighteen fifteen.")
        assertThat(SpeechNormalizer.normalize("O Sr. Silva pagou R\$ 1.250,00", Language.PT_BR)).contains("mil duzentos e cinquenta vírgula zero zero")
        assertThat(SpeechNormalizer.normalize("l’homme «bon»", Language.FR)).isEqualTo("l'homme bon")
    }

    @Test fun `tokenizador intercala o blank, descarta o que nao existe e conta`() {
        val tk = MmsTokenizer(mapOf("a" to 5, "b" to 6, " " to 19))
        assertThat(tk.encode("A b!").toList()).containsExactly(0L, 5L, 0L, 19L, 0L, 6L, 0L).inOrder()
        assertThat(tk.dropped).isEqualTo(0)                  // pontuação não conta como perda
        tk.encode("a ç")
        assertThat(tk.dropped).isEqualTo(1)
    }

    @Test fun `chunker divide por frase, quebra frases longas e marca fim de bloco`() {
        val units = SpeechChunker(Language.FR, maxChars = 60).units(blocks)
        assertThat(units.map { it.blockIndex }.distinct()).containsExactly(0, 1, 2).inOrder()
        assertThat(units.filter { it.endsBlock }.map { it.blockIndex }).containsExactly(0, 1, 2).inOrder()
        assertThat(units.all { it.text.length <= 60 }).isTrue()
        // os trechos reconstroem o texto original sem perder nenhuma palavra
        val b1 = units.filter { it.blockIndex == 1 }.joinToString(" ") { it.text }
        assertThat(b1.replace(Regex("\\s+"), " ")).isEqualTo(blocks[1].text)
        units.forEach { assertThat(blocks[it.blockIndex].text.substring(it.start, it.end).trim()).isEqualTo(it.text) }
    }

    @Test fun `WAV grava, le de volta e retoma truncando`() {
        val f = tmp.newFile("a.wav")
        WavWriter.create(f, 16_000).use { it.write(ShortArray(1600) { n -> n.toShort() }); it.writeSilence(100) }
        val info = Wav.info(f)
        assertThat(info.sampleRate).isEqualTo(16_000)
        assertThat(info.durationMs).isEqualTo(200)
        assertThat(f.length()).isEqualTo(44L + (1600 + 1600) * 2)   // 1600 amostras de tom + 100 ms (1600) de silêncio, 2 bytes cada
        val pcm = Wav.read(f)
        assertThat(pcm.samples.take(3)).containsExactly(0.toShort(), 1.toShort(), 2.toShort()).inOrder()
        assertThat(pcm.samples.takeLast(5).all { it == 0.toShort() }).isTrue()
        WavWriter.resume(f, 16_000, 3200).use { it.write(ShortArray(100) { 7 }) }   // mantém 1600 amostras e acrescenta 100
        assertThat(Wav.info(f).dataBytes).isEqualTo(3400)
    }

    @Test fun `gerador produz WAV unico com tempos coerentes e linha do tempo`() = runBlocking {
        val synth = ToneSynth()
        val units = SpeechChunker(Language.FR).units(blocks)
        val out = File(tmp.root, "cap.wav")
        val progress = mutableListOf<Int>()
        val r = ChapterAudioGenerator(synth).generate(units, out, "livro1:0:mms-fra") { d, _ -> progress += d }
        assertThat(synth.spoken).hasSize(units.size)
        assertThat(progress.last()).isEqualTo(units.size)
        val info = Wav.info(out)
        assertThat(info.durationMs).isEqualTo(r.timeline.durationMs)
        assertThat(r.timeline.cues).hasSize(units.size)
        r.timeline.cues.zipWithNext().forEach { (a, b) -> assertThat(a.toMs).isAtMost(b.fromMs) }
        assertThat(File(out.path + ".part").exists()).isFalse()
        assertThat(ChapterAudioGenerator.readTimeline(out)).isEqualTo(r.timeline)
        assertThat(r.timeline.startOf(1, 20)).isEqualTo(r.timeline.cues.first { it.block == 1 && 20 < it.end }.fromMs)
    }

    @Test fun `taxa de 24 kHz do sistema com cabecalho, pausas e linha do tempo seguem a taxa real`() = runBlocking {
        val units = SpeechChunker(Language.FR).units(blocks)
        val out = File(tmp.root, "sys.wav")
        val r = ChapterAudioGenerator(ToneSynth(rate = 24_000)).generate(units, out, "k24")
        val info = Wav.info(out)
        assertThat(info.sampleRate).isEqualTo(24_000)
        assertThat(r.timeline.sampleRate).isEqualTo(24_000)
        assertThat(info.durationMs).isEqualTo(r.timeline.durationMs)
        // a mesma geração a 16 kHz dura o mesmo (tom proporcional à taxa) e as pausas valem o mesmo tempo real
        val r16 = ChapterAudioGenerator(ToneSynth(rate = 16_000)).generate(units, File(tmp.root, "mms.wav"), "k16")
        assertThat(Math.abs(r.timeline.durationMs - r16.timeline.durationMs)).isAtMost(units.size * 2L)
        assertThat(r.timeline.cues.zipWithNext().all { (a, b) -> b.fromMs - a.toMs >= 380 - 2 }).isTrue()
    }

    @Test fun `mudar a voz de taxa no meio da geracao falha com mensagem clara em vez de misturar`() = runBlocking {
        val units = SpeechChunker(Language.FR, maxChars = 25).units(blocks)
        val mixed = object : SentenceSynthesizer {
            var n = 0
            override suspend fun synthesize(text: String) = Pcm(if (n++ < 3) 22_050 else 24_000, ShortArray(2000))
        }
        val e = runCatching { ChapterAudioGenerator(mixed).generate(units, File(tmp.root, "mix.wav"), "mix") }.exceptionOrNull()
        assertThat(e).isInstanceOf(IllegalStateException::class.java)
        assertThat(e!!.message).contains("taxa de amostragem")
        assertThat(File(tmp.root, "mix.wav").exists()).isFalse()      // nunca um arquivo final misturado
    }

    @Test fun `geracao interrompida continua do ponto gravado e o resultado e identico a uma geracao direta`() = runBlocking {
        val units = SpeechChunker(Language.FR, maxChars = 25).units(blocks)
        assertThat(units.size).isAtLeast(8)
        val out = File(tmp.root, "cap.wav")
        val gen = ChapterAudioGenerator(ToneSynth(failAt = 7), checkpointEvery = 3)
        runCatching { gen.generate(units, out, "k") }.also { assertThat(it.isFailure).isTrue() }
        assertThat(File(out.path + ".part").exists()).isTrue()
        val second = ToneSynth()
        val resumed = ChapterAudioGenerator(second, checkpointEvery = 3).generate(units, out, "k")
        assertThat(second.spoken.size).isEqualTo(units.size - 6)        // retomou do último ponto (6 frases), não do zero
        val direct = ChapterAudioGenerator(ToneSynth()).generate(units, File(tmp.root, "direto.wav"), "k2")
        assertThat(resumed.timeline).isEqualTo(direct.timeline)
        assertThat(resumed.file.readBytes().contentEquals(direct.file.readBytes())).isTrue()
    }

    @Test fun `ponto de retomada de outro capitulo e ignorado`() = runBlocking {
        val units = SpeechChunker(Language.FR, maxChars = 35).units(blocks)
        val out = File(tmp.root, "cap.wav")
        runCatching { ChapterAudioGenerator(ToneSynth(failAt = 7), checkpointEvery = 3).generate(units, out, "A") }
        val s = ToneSynth()
        ChapterAudioGenerator(s, checkpointEvery = 3).generate(units, out, "B")
        assertThat(s.spoken.size).isEqualTo(units.size)
    }

    @Test fun `cancelamento mantem o parcial`() = runBlocking {
        val units = SpeechChunker(Language.FR, maxChars = 60).units(blocks)
        val out = File(tmp.root, "c.wav")
        val job = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Default) { ChapterAudioGenerator(ToneSynth(), checkpointEvery = 1).generate(units, out, "k") }
        job.cancel(); job.join()
        // ou terminou antes do cancelamento, ou deixou o parcial legível: nunca um arquivo final corrompido
        if (!out.exists()) assertThat(File(out.path + ".part").let { !it.exists() || Wav.info(it).sampleRate == 16_000 }).isTrue()
    }

    @Test fun `agrupar frases sintetiza o paragrafo junto, respeita o limite e a fronteira de bloco, e mantem as marcas por frase`() = runBlocking {
        val units = SpeechChunker(Language.FR).units(blocks)
        val synth = ToneSynth()
        val r = ChapterAudioGenerator(synth, groupMaxChars = 200).generate(units, File(tmp.root, "g.wav"), "g")
        // o bloco 1 (3 frases, < 200 caracteres) vai numa só chamada; títulos de blocos diferentes nunca se misturam
        assertThat(synth.spoken).hasSize(3)
        assertThat(synth.spoken[1]).isEqualTo(units.filter { it.blockIndex == 1 }.joinToString(" ") { it.text })
        assertThat(r.timeline.cues).hasSize(units.size)                                   // uma marca por frase
        assertThat(r.timeline.cues.map { it.block }).containsExactlyElementsIn(units.map { it.blockIndex }).inOrder()
        r.timeline.cues.zipWithNext().forEach { (a, b) -> assertThat(b.fromMs).isAtLeast(a.toMs) }   // sem sobreposição
        assertThat(r.timeline.cues.last().toMs).isAtMost(r.timeline.durationMs)
        // limite de caracteres: com 60, o bloco 1 não cabe numa chamada só
        val small = ToneSynth()
        ChapterAudioGenerator(small, groupMaxChars = 60).generate(units, File(tmp.root, "g2.wav"), "g2")
        assertThat(small.spoken.all { it.length <= 60 }).isTrue()
        assertThat(small.spoken.size).isGreaterThan(3)
    }

    @Test fun `corte por frase procura o vale de energia perto da posicao proporcional`() {
        val rate = 16_000
        // 3 s de "fala" (amplitude alta), com um silêncio de 80 ms em 1,3 s; pesos 40/60 colocam o ponto ideal em 1,2 s
        val x = ShortArray(rate * 3) { 8000 }
        for (k in (rate * 13 / 10) until (rate * 13 / 10 + rate * 80 / 1000)) x[k] = 0
        val r = PcmSplit.boundaries(x, rate, listOf(40, 60))
        assertThat(r).hasSize(2)
        assertThat(r[0].last + 1).isAtLeast(rate * 13 / 10)
        assertThat(r[0].last + 1).isAtMost(rate * 13 / 10 + rate * 80 / 1000)           // caiu dentro do silêncio, não no ponto ideal
        assertThat(r[1].first).isEqualTo(r[0].last + 1)
        assertThat(r[1].last + 1).isEqualTo(x.size)
        // sem vale nenhum: usa a posição proporcional
        val flat = PcmSplit.boundaries(ShortArray(rate * 3) { 5000 }, rate, listOf(1, 1, 1))
        assertThat(flat.map { it.last - it.first + 1 }.sum()).isEqualTo(rate * 3)
    }
}

class VoiceCatalogTest {
    @org.junit.Test fun `catalogo cobre cinco idiomas, sem italiano, com arquivos fixados e licenca nao comercial declarada`() {
        assertThat(VoiceCatalog.all).hasSize(5)
        assertThat(VoiceCatalog.forLanguage(Language.IT)).isNull()
        VoiceCatalog.all.forEach { m ->
            assertThat(m.files.map { it.path }).containsExactly("onnx/model.onnx", "vocab.json", "config.json")
            assertThat(m.files.all { it.sha256.length == 64 && it.url!!.contains("/resolve/") && !it.url!!.contains("/main/") }).isTrue()
            assertThat(m.license).isEqualTo("CC-BY-NC-4.0")
            assertThat(m.licenseNotice).contains("não comercial")
        }
        assertThat(VoiceCatalog.all.map { it.id }.toSet()).hasSize(5)
    }

    /** Se os arquivos reais estiverem à mão (VIRGIL_TEST_TTS_DIR), o catálogo tem de bater byte a byte com eles. */
    @org.junit.Test fun `hashes do catalogo conferem com os arquivos baixados`() {
        val dir = System.getProperty("virgil.test.tts.dir")?.let(::File)
        org.junit.Assume.assumeTrue(dir != null)
        val codes = mapOf(Language.EN_GB to "eng", Language.FR to "fra", Language.DE to "deu", Language.ES to "spa", Language.PT_BR to "por")
        for ((lang, code) in codes) {
            VoiceCatalog.forLanguage(lang)!!.files.forEach { f ->
                val local = File(dir, "$code/${f.path}")
                assertThat(local.length()).isEqualTo(f.sizeBytes)
                assertThat(app.virgil.core.modelpack.sha256Hex(local)).isEqualTo(f.sha256)
            }
        }
    }
}
