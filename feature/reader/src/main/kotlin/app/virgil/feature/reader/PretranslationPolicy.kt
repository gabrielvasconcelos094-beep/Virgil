package app.virgil.feature.reader

import app.virgil.core.model.Language

/** Dentre os termos pedidos, os que o leitor já conhece (não vale gastar o modelo com eles). */
fun interface KnownWordsFilter {
    suspend fun known(language: Language, keys: Collection<String>): Set<String>
}
