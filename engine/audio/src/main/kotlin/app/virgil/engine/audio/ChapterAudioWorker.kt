package app.virgil.engine.audio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.model.Language
import app.virgil.engine.books.BookFiles
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.tts.ChapterAudioGenerator
import app.virgil.engine.tts.SentenceSynthesizer
import app.virgil.engine.tts.SpeechBlock
import app.virgil.engine.tts.SpeechChunker
import app.virgil.engine.tts.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Gera o áudio de um capítulo inteiro em segundo plano (serviço em primeiro plano com notificação). Grava pontos de
 * retomada: se o sistema encerrar o processo, a geração continua da última frase gravada na próxima tentativa.
 * Não usa rede.
 */
class ChapterAudioWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val bookId = inputData.getLong(KEY_BOOK, -1)
        val chapterIndex = inputData.getInt(KEY_CHAPTER, -1)
        val engine = AudioEngine.byId(inputData.getString(KEY_ENGINE)) ?: return@withContext Result.failure()
        val ctx = applicationContext
        val db = VirgilDatabase.getInstance(ctx)
        val book = db.books().get(bookId) ?: return@withContext fail("O livro não está mais na biblioteca.")
        val chapter = db.books().chapters(bookId).firstOrNull { it.chapterIndex == chapterIndex } ?: return@withContext fail("O capítulo não existe.")
        val language = Language.fromTag(book.language) ?: return@withContext fail("O idioma deste livro não foi identificado.")
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val voices = VoiceStore.of(File(ctx.filesDir, "voices"))

        val doc = BookFiles(File(ctx.filesDir, "books")).readChapter(book.storageDir, chapter.contentPath)
        val blocks = SpokenBlocks.of(doc)
        val units = SpeechChunker(language).units(blocks)
        if (units.isEmpty()) return@withContext fail("Este capítulo não tem texto para narrar.")

        val title = chapter.title ?: "Capítulo ${chapterIndex + 1}"
        val synth: SentenceSynthesizer
        val voiceId: String
        val override = synthesizerOverride
        if (override != null) { synth = override(ctx, engine, language); voiceId = "teste-${engine.id}" } else when (engine) {
            AudioEngine.System -> {
                // a voz escolhida pelo leitor para o idioma (ou a automática); o nome real entra na chave de retomada
                val chosen = runCatching { app.virgil.core.datastore.PreferencesStore(ctx).preferences.first().speech.voices[language.iso639] }.getOrNull()
                val s = SystemSentenceSynthesizer(ctx, language, voiceId = chosen)
                synth = s; voiceId = runCatching { s.prepare() }.getOrElse { return@withContext fail(it.message ?: "A voz do sistema não iniciou.") }
            }
            AudioEngine.Neural -> {
                val m = VoiceCatalog.forLanguage(language) ?: return@withContext fail("Não existe voz neural para ${language.displayNamePt}. Use a voz do sistema.")
                synth = voices.synthesizer(language) ?: return@withContext fail("Baixe a voz neural de ${language.displayNamePt} antes de gerar o áudio.")
                voiceId = m.id
            }
        }
        val out = store.fileFor(bookId, chapterIndex, engine)
        runCatching { setForeground(foregroundInfo(book.title, title, 0, units.size)) }
        try {
            // o agrupamento de frases (neural) muda o áudio: faz parte da chave para nunca retomar um parcial feito de outro jeito
            val grouping = if (engine == AudioEngine.Neural) NEURAL_GROUP_CHARS else 0
            val key = "$bookId:$chapterIndex:${engine.id}:$voiceId:${chapter.charCount}:g$grouping"
            val result = synth.use {
                ChapterAudioGenerator(it, groupMaxChars = grouping).generate(units, out, key) { done, total ->
                    if (done % 4 == 0 || done == total) {
                        setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                        if (done % 8 == 0) runCatching { setForegroundAsync(foregroundInfo(book.title, title, done, total)) }
                    }
                }
            }
            val used = (synth as? SystemSentenceSynthesizer)?.usedVoice ?: voiceId
            store.register(bookId, chapterIndex, engine, used, language.tag, result.file, result.timeline.durationMs)
            Result.success(workDataOf(KEY_DROPPED to result.droppedChars))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e   // cancelado: o parcial e o ponto de retomada ficam
        } catch (e: Exception) {
            if (runAttemptCount < 3 && e is java.io.IOException) Result.retry()
            else fail(e.message ?: "Falha ao gerar o áudio.")
        }
    }

    private fun fail(message: String) = Result.failure(workDataOf(KEY_ERROR to message))

    private fun foregroundInfo(book: String, chapter: String, done: Int, total: Int): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Geração de áudio de capítulos", NotificationManager.IMPORTANCE_LOW))
        }
        val pct = if (total > 0) done * 100 / total else 0
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Gerando áudio · $chapter")
            .setContentText("$book · $pct%")
            .setProgress(100, pct, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).build()
        val id = NOTIFICATION_BASE + (inputData.getLong(KEY_BOOK, 0) * 31 + inputData.getInt(KEY_CHAPTER, 0)).toInt().mod(1000)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(id, n)
    }

    companion object {
        /**
         * Frases do mesmo parágrafo sintetizadas juntas, até este tamanho, no modelo neural. Medido no MMS francês (x86, modelo de
         * verificação de locutor): a frase isolada pode soar como outra voz; com as vizinhas, volta à voz das demais.
         * Não medido em aparelho, nem a taxa de erro de palavras com trechos desse tamanho.
         */
        const val NEURAL_GROUP_CHARS = 300
        private const val CHANNEL = "chapter_audio"
        private const val NOTIFICATION_BASE = 4200
        const val KEY_BOOK = "book"
        const val KEY_CHAPTER = "chapter"
        const val KEY_ENGINE = "engine"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val KEY_DROPPED = "dropped"

        fun uniqueName(bookId: Long, chapter: Int, engine: AudioEngine) = "virgil-audio-$bookId-$chapter-${engine.id}"

        fun start(context: Context, bookId: Long, chapter: Int, engine: AudioEngine) {
            val request = OneTimeWorkRequestBuilder<ChapterAudioWorker>()
                .setInputData(workDataOf(KEY_BOOK to bookId, KEY_CHAPTER to chapter, KEY_ENGINE to engine.id))
                .addTag(TAG)
                .addTag(uniqueName(bookId, chapter, engine))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(uniqueName(bookId, chapter, engine), ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context, bookId: Long, chapter: Int, engine: AudioEngine) =
            WorkManager.getInstance(context).cancelUniqueWork(uniqueName(bookId, chapter, engine))

        const val TAG = "virgil-chapter-audio"

        /** Gancho de teste: troca a voz por uma sintética, para exercitar o fluxo completo (livro → arquivo → registro) na JVM. */
        @Volatile var synthesizerOverride: ((Context, AudioEngine, Language) -> SentenceSynthesizer)? = null

        /** Tarefas de geração em andamento ou recentes, para a interface mostrar o progresso. */
        fun jobs(context: Context): Flow<List<AudioJob>> =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG).map { infos ->
                infos.mapNotNull { info -> (info.tags.firstOrNull { it.startsWith("virgil-audio-") } ?: return@mapNotNull null) to info }
                    .groupBy({ it.first }, { it.second })
                    // Uma geração antiga concluída não pode esconder uma em andamento: prefere a ativa.
                    .mapNotNull { (key, list) ->
                    val info = list.firstOrNull { it.state == WorkInfo.State.RUNNING } ?: list.firstOrNull { it.state == WorkInfo.State.ENQUEUED } ?: list.last()
                    val p = key.removePrefix("virgil-audio-").split('-')
                    AudioJob(
                        bookId = p[0].toLong(), chapter = p[1].toInt(), engine = AudioEngine.byId(p[2]) ?: return@mapNotNull null,
                        state = info.state, done = info.progress.getInt(KEY_DONE, 0), total = info.progress.getInt(KEY_TOTAL, 0),
                        error = info.outputData.getString(KEY_ERROR)?.takeIf { info.state == WorkInfo.State.FAILED },
                        droppedChars = info.outputData.getLong(KEY_DROPPED, 0),
                    )
                }
            }
    }
}

data class AudioJob(val bookId: Long, val chapter: Int, val engine: AudioEngine, val state: WorkInfo.State, val done: Int, val total: Int, val error: String?, val droppedChars: Long) {
    val running get() = state == WorkInfo.State.RUNNING || state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.BLOCKED
}
