package app.virgil.engine.tts

import app.virgil.core.model.Language
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Gera "capítulos" curtos com o modelo MMS real, no ONNX Runtime da JVM (x86-64) — o mesmo código Kotlin que roda no
 * Android. Só roda com `VIRGIL_TEST_TTS_DIR` apontando para uma pasta com `<iso>/vocab.json`, `<iso>/config.json` e
 * `<iso>/onnx/model.onnx` (eng, fra, deu, spa, por). Os WAV saem em `VIRGIL_TEST_TTS_OUT` para conferência
 * por reconhecimento de fala (tools/tts-eval). Os textos abaixo foram escritos para o teste.
 */
class MmsHostTest {
    private val dir: File? = System.getProperty("virgil.test.tts.dir")?.let(::File)
    private val out: File = System.getProperty("virgil.test.tts.out")?.let(::File) ?: File(System.getProperty("java.io.tmpdir"), "virgil-tts")

    private val chapters = mapOf(
        Language.FR to ("fra" to listOf("Chapitre premier", "En 1815, M. Dupont habitait une petite maison près de la rivière. Chaque matin, il marchait jusqu'au village.", "Le soir, il lisait trois pages, puis il éteignait la lampe.")),
        Language.EN_GB to ("eng" to listOf("Chapter one", "In 1815, Mr. Hale lived in a small house near the river. Every morning he walked to the village.", "In the evening he read three pages, and then he put out the lamp.")),
        Language.DE to ("deu" to listOf("Erstes Kapitel", "Im Jahr 1815 wohnte Herr Brandt in einem kleinen Haus am Fluss. Jeden Morgen ging er ins Dorf.", "Abends las er drei Seiten, dann löschte er die Lampe.")),
        Language.ES to ("spa" to listOf("Capítulo primero", "En 1815, el Sr. Vega vivía en una casa pequeña junto al río. Cada mañana caminaba hasta el pueblo.", "Por la noche leía tres páginas y luego apagaba la lámpara.")),
        Language.PT_BR to ("por" to listOf("Capítulo primeiro", "Em 1815, o Sr. Lima morava numa casa pequena perto do rio. Toda manhã ele caminhava até a vila.", "À noite lia três páginas e depois apagava a lamparina.")),
    )

    @Test fun `capitulo completo com o modelo real em cada idioma`() {
        assumeTrue("defina VIRGIL_TEST_TTS_DIR para rodar com os modelos reais", dir != null)
        out.mkdirs()
        var ran = 0
        for ((lang, spec) in chapters) {
            val (iso, paragraphs) = spec
            val voice = File(dir, iso)
            if (!File(voice, "onnx/model.onnx").exists()) continue
            val units = SpeechChunker(lang).units(paragraphs.mapIndexed { i, t -> SpeechBlock(i, t) })
            val file = File(out, "capitulo-$iso.wav")
            MmsSynthesizer(voice, lang).use { synth ->
                val t0 = System.nanoTime()
                val r = runBlocking { ChapterAudioGenerator(synth).generate(units, file, "teste:$iso") }
                val secs = (System.nanoTime() - t0) / 1e9
                println("MMS-HOST $iso unidades=${units.size} audio=${r.timeline.durationMs / 1000.0}s geracao=${"%.1f".format(secs)}s bytes=${r.bytes} descartados=${r.droppedChars} ${synth.droppedSample}")
                assertThat(r.timeline.durationMs).isGreaterThan(8_000)
                assertThat(r.timeline.cues).hasSize(units.size)
                assertThat(r.droppedChars).isEqualTo(0)           // números e abreviações foram expandidos; nada ficou sem voz
                val pcm = Wav.read(file).samples
                val rms = Math.sqrt(pcm.map { it.toDouble() * it }.average())
                assertThat(rms).isGreaterThan(300.0)                // há fala, não silêncio
                assertThat(pcm.count { Math.abs(it.toInt()) >= 32760 } / pcm.size.toDouble()).isLessThan(0.01)   // sem saturação
            }
            ran++
        }
        assertThat(ran).isGreaterThan(0)
    }
}
