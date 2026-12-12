package app.virgil.engine.translation

import app.virgil.core.model.Language
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Implementação real sobre o ML Kit (com.google.mlkit:translate). Só roda no aparelho: os modelos são baixados dos
 * servidores do Google quando o usuário pede, e a tradução em si é local.
 */
class GoogleMlKitBackend : MlKitBackend {
    private val manager by lazy { RemoteModelManager.getInstance() }   // preguiçoso: só mexe no ML Kit quando o usuário o usa
    private val clients = ConcurrentHashMap<Language, com.google.mlkit.nl.translate.Translator>()
    private val _downloaded = MutableStateFlow<Set<Language>>(emptySet())
    override val downloaded: StateFlow<Set<Language>> = _downloaded.asStateFlow()

    private fun code(l: Language) = when (l) {
        Language.EN_GB -> TranslateLanguage.ENGLISH
        Language.FR -> TranslateLanguage.FRENCH
        Language.DE -> TranslateLanguage.GERMAN
        Language.IT -> TranslateLanguage.ITALIAN
        Language.ES -> TranslateLanguage.SPANISH
        Language.PT_BR -> TranslateLanguage.PORTUGUESE
    }

    private fun model(l: Language) = TranslateRemoteModel.Builder(code(l)).build()

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }

    override suspend fun refresh() {
        val codes = manager.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet()
        _downloaded.value = Language.entries.filter { code(it) in codes }.toSet()
    }

    override suspend fun translate(from: Language, text: String): String {
        if (from == Language.PT_BR) return text
        val client = clients.getOrPut(from) {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(code(from)).setTargetLanguage(TranslateLanguage.PORTUGUESE).build())
        }
        return client.translate(text).await()
    }

    override suspend fun download(language: Language, wifiOnly: Boolean): Result<Unit> = runCatching {
        val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        manager.download(model(language), cond).await()
        refresh()
    }

    override suspend fun delete(language: Language): Result<Unit> = runCatching {
        clients.remove(language)?.close()
        manager.deleteDownloadedModel(model(language)).await()
        refresh()
    }

    override fun close() { clients.values.forEach { it.close() }; clients.clear() }
}
