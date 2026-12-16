package app.virgil.engine.dictionary

import app.virgil.core.model.Language

/** Dicionário importado (metadados guardados no próprio arquivo do dicionário). */
data class DictionaryMeta(
    val id: String,
    val title: String,
    val entryCount: Int,
    val imageCount: Int = 0,
    val formCount: Int,
    /** Idioma de entrada (das palavras); null se o Kindle declarou um idioma que o Virgil não estuda. */
    val sourceLanguage: Language?,
    val sourceLanguageId: Int,
    val targetLanguageId: Int,
    val publisher: String?,
    val enabled: Boolean,
    val sizeBytes: Long,
    val importedAt: Long,
)

/** Resultado de uma consulta. [lemma] != null quando a palavra é uma forma flexionada de outro verbete; [approximate] quando a forma base foi apenas deduzida. */
data class DictionaryHit(
    val dictionaryId: String,
    val dictionaryTitle: String,
    val headword: String,
    val body: RichText,
    val lemma: String? = null,
    val approximate: Boolean = false,
    /** Dicionário bilíngue (idioma de saída diferente do de entrada): só nele há traduções para destacar. Os de definições ficam como vieram. */
    val translating: Boolean = false,
    /** O idioma de saída consta no arquivo. Sem ele (0), só se analisa o verbete cujas traduções vêm marcadas: não dá para presumir que o texto simples seja tradução. */
    val targetKnown: Boolean = true,
)

sealed interface ImportState {
    data object Idle : ImportState
    data class Running(val name: String, val stage: Stage, val progress: Float) : ImportState
    data class Done(val meta: DictionaryMeta) : ImportState
    data class Failed(val message: String) : ImportState
    enum class Stage { Copying, Reading, Saving }
}

/** Códigos de idioma do Kindle (byte baixo do campo de idioma do cabeçalho MOBI). */
object KindleLanguages {
    fun toLanguage(id: Int): Language? = when (id) {
        0x09 -> Language.EN_GB
        0x0C -> Language.FR
        0x07 -> Language.DE
        0x10 -> Language.IT
        0x0A -> Language.ES
        0x16 -> Language.PT_BR
        else -> null
    }

    /** Código de idioma BCP-47/ISO ("en", "pt-BR", "fr") → id Kindle; 0 quando desconhecido. */
    fun idOf(tag: String?): Int = when (tag?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_')) {
        "en", "eng" -> 0x09
        "fr", "fre", "fra" -> 0x0C
        "de", "ger", "deu" -> 0x07
        "it", "ita" -> 0x10
        "es", "spa" -> 0x0A
        "pt", "por" -> 0x16
        else -> 0
    }

    fun name(id: Int): String = toLanguage(id)?.displayNamePt ?: when (id) {
        0 -> "não informado"
        else -> "código Kindle $id"
    }
}

/** Fonte de consultas usada pelo leitor e pelos modos de estudo. */
interface DictionarySource {
    /** Há ao menos um dicionário ativo para [language]? (consulta barata, sem tocar no disco) */
    fun hasDictionaryFor(language: Language): Boolean
    suspend fun lookup(language: Language, term: String): List<DictionaryHit>
    /** Bytes de uma imagem do verbete (null se ausente). */
    suspend fun image(dictionaryId: String, imageId: Int): DictionaryImage?
    /** Abre o verbete que começa em [position] (referência cruzada dentro do mesmo dicionário). */
    suspend fun entryAt(dictionaryId: String, position: Long): DictionaryHit?
}

/** Imagem de um verbete, pronta para decodificar. */
class DictionaryImage(val mime: String, val width: Int, val height: Int, val data: ByteArray)
