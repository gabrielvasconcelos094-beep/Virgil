package app.virgil.engine.audio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.virgil.core.modelpack.PackDownloader
import app.virgil.engine.tts.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Baixa uma voz neural (3 arquivos, SHA-256 de cada um conferido). Retoma de onde parou; usa a internet só para isso. */
class VoiceDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val m = VoiceCatalog.find(inputData.getString(KEY_VOICE) ?: "") ?: return@withContext Result.failure()
        val store = VoiceStore.of(File(applicationContext.filesDir, "voices"))
        val dir = store.dirOf(m.id).apply { mkdirs() }
        val have = m.files.sumOf { f -> File(dir, f.path).takeIf { it.isFile }?.length() ?: File(dir, f.path + ".part").takeIf { it.isFile }?.length() ?: 0L }
        val need = m.totalBytes - have + 64L * 1024 * 1024
        if (StatFs(dir.absolutePath).availableBytes < need) {
            return@withContext Result.failure(workDataOf(KEY_ERROR to "Espaço insuficiente: são necessários ${need / (1024 * 1024)} MB livres."))
        }
        runCatching { setForeground(info(m.title, 0, m.totalBytes)) }
        var base = 0L
        try {
            val dl = PackDownloader()
            for (f in m.files) {
                val outcome = dl.download(f, File(dir, f.path), isCancelled = { isStopped }) { done ->
                    setProgressAsync(workDataOf(KEY_DOWNLOADED to base + done, KEY_TOTAL to m.totalBytes))
                }
                when (outcome) {
                    PackDownloader.Outcome.Cancelled -> return@withContext Result.retry()
                    PackDownloader.Outcome.Corrupt -> return@withContext Result.failure(workDataOf(KEY_ERROR to "O arquivo ${f.path} não passou na verificação de integridade e foi descartado. Tente de novo."))
                    PackDownloader.Outcome.Done -> base += f.sizeBytes
                }
                runCatching { setForeground(info(m.title, base, m.totalBytes)) }
            }
            store.markInstalled(m)
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount < 8) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to "Não foi possível concluir o download (${e.message ?: "erro de rede"})."))
        }
    }

    private fun info(title: String, done: Long, total: Long): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Download de vozes", NotificationManager.IMPORTANCE_LOW))
        }
        val pct = if (total > 0) (done * 100 / total).toInt() else 0
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Baixando · $title")
            .setContentText("$pct% · ${done / (1024 * 1024)} de ${total / (1024 * 1024)} MB").setProgress(100, pct, false).setOngoing(true).setOnlyAlertOnce(true).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFICATION_ID, n)
    }

    companion object {
        private const val CHANNEL = "voice_download"
        private const val NOTIFICATION_ID = 4102
        const val KEY_VOICE = "voice"
        const val KEY_DOWNLOADED = "downloaded"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"

        fun uniqueName(id: String) = "virgil-voice-$id"

        fun start(context: Context, voiceId: String, allowMetered: Boolean) {
            val request = OneTimeWorkRequestBuilder<VoiceDownloadWorker>()
                .setInputData(workDataOf(KEY_VOICE to voiceId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED).setRequiresStorageNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(uniqueName(voiceId), ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context, voiceId: String) = WorkManager.getInstance(context).cancelUniqueWork(uniqueName(voiceId))

        fun progress(context: Context, voiceId: String): Flow<VoiceDownload?> =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(uniqueName(voiceId)).map { infos ->
                val info = infos.lastOrNull() ?: return@map null
                VoiceDownload(
                    running = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED,
                    waitingForNetwork = info.state == WorkInfo.State.ENQUEUED,
                    downloaded = info.progress.getLong(KEY_DOWNLOADED, 0), total = info.progress.getLong(KEY_TOTAL, 0),
                    error = info.outputData.getString(KEY_ERROR)?.takeIf { info.state == WorkInfo.State.FAILED },
                )
            }
    }
}

data class VoiceDownload(val running: Boolean, val waitingForNetwork: Boolean, val downloaded: Long, val total: Long, val error: String?)
