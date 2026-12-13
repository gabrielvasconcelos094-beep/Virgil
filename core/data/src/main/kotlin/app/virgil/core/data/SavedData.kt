package app.virgil.core.data

import app.virgil.core.database.VirgilDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** O que o app guardou no aparelho para não traduzir de novo (cache em disco, no banco; nada disso fica na memória RAM). */
data class TranslationStorage(val total: Int, val pinned: Int, val approxBytes: Long)

class SavedDataRepository(private val db: VirgilDatabase) {
    fun translations(): Flow<TranslationStorage> =
        combine(db.translationCache().observeSize(), db.translationCache().observePinned(), db.translationCache().observeApproxBytes(), ::TranslationStorage)

    /** Apaga as traduções guardadas. Com [includePinned] false, mantém as dos capítulos traduzidos de propósito. */
    suspend fun clearTranslations(includePinned: Boolean) {
        if (includePinned) db.translationCache().clear() else db.translationCache().clearUnpinned()
    }
}
