package app.virgil.engine.tts

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Uma frase no áudio: de onde vem no texto do capítulo e onde começa e termina no arquivo. */
@Serializable
data class AudioCue(val block: Int, val start: Int, val end: Int, val fromMs: Long, val toMs: Long)

/** Mapa texto↔tempo gravado ao lado do áudio; permite retomar a leitura do ponto certo e, no futuro, sincronizar o texto. */
@Serializable
data class AudioTimeline(val version: Int = 1, val sampleRate: Int, val durationMs: Long, val cues: List<AudioCue>) {
    fun cueAt(ms: Long): AudioCue? = cues.lastOrNull { it.fromMs <= ms }?.takeIf { ms < it.toMs + 800 }
    fun startOf(block: Int, offset: Int): Long? = cues.firstOrNull { it.block == block && offset < it.end }?.fromMs
}

data class GenerationResult(val file: File, val timeline: AudioTimeline, val bytes: Long, val droppedChars: Long)

/** Estado gravado para retomar uma geração interrompida (app fechado, bateria, cancelamento). */
@Serializable
private data class Checkpoint(val chapterKey: String, val unitsDone: Int, val dataBytes: Long, val sampleRate: Int, val cues: List<AudioCue>)

/**
 * Gera o áudio de um capítulo inteiro, frase a frase, num único WAV. Grava um ponto de retomada a cada [checkpointEvery]
 * frases: se o processo morrer, a próxima chamada com o mesmo [chapterKey] continua do último ponto em vez de recomeçar.
 */
class ChapterAudioGenerator(
    private val synthesizer: SentenceSynthesizer,
    private val sentencePauseMs: Int = 380,
    private val paragraphPauseMs: Int = 800,
    private val checkpointEvery: Int = 5,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun generate(
        units: List<SpeechUnit>,
        out: File,
        chapterKey: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): GenerationResult {
        require(units.isNotEmpty()) { "O capítulo não tem texto para narrar." }
        val part = File(out.path + ".part")
        val state = File(out.path + ".state")
        val saved = runCatching { json.decodeFromString<Checkpoint>(state.readText()) }.getOrNull()
            ?.takeIf { it.chapterKey == chapterKey && part.exists() && part.length() >= Wav.HEADER_BYTES + it.dataBytes && it.unitsDone <= units.size }
        val cues = ArrayList<AudioCue>(saved?.cues.orEmpty())
        var writer: WavWriter? = saved?.let { WavWriter.resume(part, it.sampleRate, it.dataBytes) }
        var done = saved?.unitsDone ?: 0
        try {
            onProgress(done, units.size)
            while (done < units.size) {
                currentCoroutineContext().ensureActive()
                val u = units[done]
                val pcm = synthesizer.synthesize(u.text)
                val w = writer ?: WavWriter.create(part, pcm.sampleRate).also { writer = it }
                check(pcm.sampleRate == w.sampleRate) { "A voz mudou de taxa de amostragem no meio do capítulo." }
                val from = w.durationMs
                w.write(pcm.samples)
                cues += AudioCue(u.blockIndex, u.start, u.end, from, w.durationMs)
                if (pcm.samples.isNotEmpty() || u.endsBlock) w.writeSilence(if (u.endsBlock) paragraphPauseMs else sentencePauseMs)
                done++
                onProgress(done, units.size)
                if (done % checkpointEvery == 0 && done < units.size) {
                    w.sync()
                    state.writeText(json.encodeToString(Checkpoint(chapterKey, done, w.bytesWritten, w.sampleRate, cues)))
                }
            }
            val w = checkNotNull(writer) { "Nenhum trecho gerou áudio." }
            w.close(); writer = null
            val bytes = part.length()
            if (!part.renameTo(out)) { part.copyTo(out, overwrite = true); part.delete() }
            state.delete()
            val timeline = AudioTimeline(sampleRate = w.sampleRate, durationMs = w.durationMs, cues = cues)
            File(out.path + ".timeline.json").writeText(json.encodeToString(timeline))
            val dropped = (synthesizer as? MmsSynthesizer)?.droppedChars ?: 0
            return GenerationResult(out, timeline, bytes, dropped)
        } catch (t: Throwable) {
            // Cancelamento ou falha: mantém o parcial e o ponto de retomada; o cabeçalho fica legível.
            runCatching { writer?.close() }
            throw t
        }
    }

    /** Apaga o parcial de uma geração abandonada. */
    fun discardPartial(out: File) {
        File(out.path + ".part").delete(); File(out.path + ".state").delete()
    }

    companion object {
        fun readTimeline(audio: File): AudioTimeline? =
            runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<AudioTimeline>(File(audio.path + ".timeline.json").readText()) }.getOrNull()
    }
}
