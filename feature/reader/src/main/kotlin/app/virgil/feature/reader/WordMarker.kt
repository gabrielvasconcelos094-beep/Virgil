package app.virgil.feature.reader

import app.virgil.core.data.ReadWordTap
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.model.Language
import app.virgil.core.model.MarkKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Marca a palavra tocada como "não sei" no instante do toque e cuida da edição posterior da marca.
 *
 * - Primeiro toque: grava a palavra na hora (tradução vazia, preenchida depois por [fill]).
 * - Toque numa palavra que já está no vocabulário: nada é regravado e o contador de consultas não sobe.
 * - [mark] troca o tipo da marca; [known] tira o realce sem apagar a história da palavra.
 */
internal class WordMarker(
    private val scope: CoroutineScope,
    private val vocabulary: VocabularyRepository,
) {
    private var job: Job? = null
    private var selection: TextSelection? = null
    private var id: Long? = null
    /** true quando a entrada foi criada por este toque (a tradução da IA pode substituir o resumo do dicionário). */
    private var fresh = false

    /** Esquece a seleção atual; gravações em andamento terminam normalmente. */
    fun reset() { job = null; selection = null; id = null; fresh = false }

    /**
     * Começa o ciclo de uma palavra tocada. [create] grava uma entrada nova (e devolve o id);
     * [onSaved] avisa se a palavra ficou marcada no vocabulário.
     */
    fun begin(
        sel: TextSelection,
        term: String,
        language: Language,
        autoSave: Boolean,
        create: suspend () -> Long,
        onSaved: (Boolean) -> Unit,
        /** O que fazer se a palavra estava guardada só como "conhecida por leitura" (ver [ReadWordTap]). */
        readWord: suspend () -> ReadWordTap = { ReadWordTap.NotRead },
    ) {
        reset()
        selection = sel
        job = scope.launch {
            val found0 = vocabulary.findByTerm(term, language)
            val tap = if (found0 != null) readWord() else ReadWordTap.NotRead
            // Salvamento automático desligado: a palavra de leitura é esquecida (volta a ser traduzida), não vira entrada do vocabulário.
            val existing = if (tap == ReadWordTap.Forgotten) null else found0
            val found: Long?
            val isNew: Boolean
            val saved: Boolean
            when {
                existing != null -> { found = existing.first; isNew = tap == ReadWordTap.Revived; saved = true }
                autoSave -> { found = create(); isNew = true; saved = true }
                else -> { found = null; isNew = false; saved = false }
            }
            if (selection == sel) { id = found; fresh = isNew; onSaved(saved) }
        }
    }

    /** Grava a tradução quando ela chega (dicionário ou IA). Em palavras antigas só preenche se estava vazia. */
    suspend fun fill(sel: TextSelection, translation: String) {
        job?.join()
        if (selection != sel) return
        val i = id ?: return
        if (fresh) vocabulary.setTranslation(i, translation) else vocabulary.setTranslationIfEmpty(i, translation)
    }

    /** Há entrada gravada para a seleção (aguarda a gravação em curso). */
    suspend fun ensure(sel: TextSelection, create: suspend () -> Long): Long? {
        job?.join()
        if (selection != sel) return null
        id?.let { return it }
        return create().also { id = it; fresh = true }
    }

    /** Define o tipo da marca. Cria a entrada se a palavra ainda não existe (consulta sem salvamento automático). */
    fun mark(sel: TextSelection, kind: MarkKind, create: suspend () -> Long, onSaved: (Boolean) -> Unit) {
        scope.launch {
            val i = ensure(sel, create) ?: return@launch
            vocabulary.setMark(i, kind)
            onSaved(true)
        }
    }

    /** "Já sei": o realce some; a palavra continua no vocabulário como conhecida. */
    fun known(sel: TextSelection, then: () -> Unit = {}) {
        scope.launch {
            job?.join()
            if (selection == sel) id?.let { vocabulary.markKnown(it) }
            then()
        }
    }
}
