package app.virgil.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.ReadWordTap
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.database.entity.BookmarkEntity
import app.virgil.core.model.AppPreferences
import app.virgil.core.model.Language
import app.virgil.core.model.MarkKind
import app.virgil.core.model.ReadingPreferences
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.ThemeMode
import app.virgil.core.model.WordPlan
import app.virgil.core.model.WordTranslationSource
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.OpenedBook
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.BookPlace
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.linkAt
import app.virgil.engine.books.model.readable
import app.virgil.engine.books.model.textWithoutNoteMarks
import app.virgil.core.model.HighlightColor
import app.virgil.core.database.entity.HighlightEntity
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import app.virgil.engine.speech.IpaSource
import app.virgil.engine.speech.SpeechEngine
import app.virgil.engine.speech.VoiceAvailability
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Seleção ativa: intervalo [start, end) no texto de um bloco. */
data class TextSelection(val blockIndex: Int, val start: Int, val end: Int, val kind: SelectionKind)

/** Estado da tradução no cartão de consulta. A Fase 3 liga o motor local aqui. */
sealed interface TranslationUi {
    data object NoModel : TranslationUi
    data object Working : TranslationUi
    /** O modelo ainda está sendo carregado (primeiro uso, ou aquecimento em andamento). */
    data object LoadingModel : TranslationUi
    data class Streaming(val text: String) : TranslationUi
    data class Ready(val text: String, val fromCache: Boolean) : TranslationUi
    data class Failed(val message: String) : TranslationUi
    /** Palavra respondida pelo dicionário importado; a tradução contextual por IA fica sob demanda. */
    data object Skipped : TranslationUi
}

/** Transcrição no cartão: ainda buscando, ausente no dicionário, ou encontrada. */
sealed interface IpaUi {
    data object Loading : IpaUi
    data object Missing : IpaUi
    data class Found(val ipa: String, val note: String?) : IpaUi
}

data class LookupUi(
    val selection: TextSelection,
    val text: String,
    val context: String?,
    val translation: TranslationUi,
    val saved: Boolean,
    val ipa: IpaUi = IpaUi.Missing,
    /** Id do pedido de fala desta seleção (para o botão mostrar "tocando"). */
    val speechId: String = "",
    /** Verbetes dos dicionários importados (vazio = nenhum dicionário ativo ou palavra ausente). */
    val dictionary: List<app.virgil.engine.dictionary.DictionaryHit> = emptyList(),
    /** As opções de marcar a palavra estão à mostra no cartão (modo "oferecer", ou dois toques rápidos no modo padrão). */
    val marking: Boolean = false,
)

/** Pedido de rolagem: ir ao bloco, com fração dentro dele (restaurar posição, sumário, marcador). */
data class ScrollTarget(val blockIndex: Int, val fraction: Float, /** Offset no capítulo (o modo Página navega por ele). */ val offset: Int = 0, val token: Long = System.nanoTime())

data class ReaderUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val title: String = "",
    val author: String? = null,
    val language: Language? = null,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val chapterTitle: String? = null,
    val doc: ChapterDoc? = null,
    val scrollTarget: ScrollTarget? = null,
    val progress: Float = 0f,
    val controlsVisible: Boolean = false,
    val lookup: LookupUi? = null,
    val toc: List<TocRow> = emptyList(),
    val isLastChapter: Boolean = false,
    val nextChapterTitle: String? = null,
    /** Nota de rodapé aberta (toque na chamada da nota). */
    val footnote: FootnoteUi? = null,
    /** De onde o leitor saltou (sumário, busca, link…); some depois de voltar, de dispensar ou de ler um bom trecho no lugar novo. */
    val returnTo: ReturnPoint? = null,
)

data class TocRow(val title: String, val depth: Int, val chapterIndex: Int, val charOffset: Int)

@OptIn(FlowPreview::class)
class ReaderViewModel(
    private val bookId: Long,
    private val store: BookStore,
    private val vocabulary: VocabularyRepository,
    private val prefsRepo: PreferencesRepository,
    private val translator: Translator? = null,
    private val speech: SpeechEngine? = null,
    private val ipa: IpaSource? = null,
    private val dictionary: app.virgil.engine.dictionary.DictionarySource? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private var translateJob: Job? = null
    private var ipaJob: Job? = null
    private var dictJob: Job? = null
    /** Entrada de vocabulário já gravada para a consulta aberta (seleção → id). */
    private var savedLookup: Pair<TextSelection, Long>? = null
    /** Palavras: marcadas no toque (ver [WordMarker]); expressões seguem por [savedLookup]. */
    private val marker = WordMarker(viewModelScope, vocabulary)
    /** Palavras das páginas passadas sem tocar em nada viram conhecidas (ver [ReadingProgressMarker]). */
    private val reading = ReadingProgressMarker(vocabulary, clock)
    private val languageFlow = MutableStateFlow<Language?>(null)

    /** Palavras marcadas do idioma do livro (chave normalizada → tipo), para realçar no texto. */
    val marks: StateFlow<Map<String, MarkKind>> = languageFlow
        .flatMapLatest { l -> if (l == null) flowOf(emptyMap()) else vocabulary.marks(l) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Id do que está sendo falado agora (null = silêncio). */
    val speaking: StateFlow<String?> = speech?.speaking ?: MutableStateFlow(null)
    val voiceReady: StateFlow<Boolean> = speech?.ready ?: MutableStateFlow(false)
    val hasSpeech: Boolean get() = speech != null
    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    val prefs: StateFlow<AppPreferences?> = prefsRepo.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var opened: OpenedBook? = null
    private var segmenter = TextSegmenter(Language.EN_GB)
    private val bookIdFlow = MutableStateFlow<Long?>(null)
    val bookmarks: StateFlow<List<BookmarkEntity>> = bookIdFlow.flatMapLatest { id -> if (id == null) emptyFlow() else store.bookmarks(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Arquivo de uma imagem do livro ([relative] é o caminho gravado no capítulo, dentro da pasta deste livro). */
    fun imagePath(relative: String): String = opened?.let { store.imageFile(it.book, relative).absolutePath } ?: relative

    // Posição visível atual (capítulo, offset no capítulo)
    private val visible = MutableStateFlow<Pair<Int, Int>?>(null)
    private var loadJob: Job? = null

    // Sessão de leitura
    private var sessionStart = 0L
    private var activeMs = 0L
    private var lastPing = 0L
    private val pace = PaceMeter()
    private var sessionLookups = 0

    init {
        viewModelScope.launch {
            val book = store.open(bookId)
            if (book == null) {
                _state.update { it.copy(loading = false, error = "Livro não encontrado.") }
                return@launch
            }
            opened = book
            segmenter = TextSegmenter(book.language ?: Language.EN_GB)
            // Modelo de tradução carregado antes do primeiro toque (e prefixo do prompt no KV cache).
            translator?.warmUp(book.language ?: Language.EN_GB)
            // Léxico IPA do idioma do livro já em memória antes do primeiro toque.
            (ipa as? app.virgil.engine.speech.LexiconIpaSource)?.let { src -> launch { src.preload(book.language ?: Language.EN_GB) } }
            bookIdFlow.value = book.book.id
            languageFlow.value = book.language ?: Language.EN_GB
            _state.update {
                it.copy(
                    title = book.book.title, author = book.book.author, language = book.language, chapterCount = book.chapters.size,
                    toc = book.toc.map { t -> TocRow(t.title, t.depth, t.chapterIndex, t.charOffset) },
                )
            }
            val pos = book.position
            loadChapter(pos?.chapterIndex ?: 0, pos?.charOffset ?: 0)
        }
        // Voltando do modo frase/parágrafo: continua de onde o estudo parou.
        viewModelScope.launch {
            StudyHandoff.position.filterNotNull().collect { p ->
                if (p.bookId != bookId) return@collect
                StudyHandoff.position.value = null
                awaitOpened()
                if (p.visit) visit(p.chapterIndex, p.offset) else { pace.jump(); goToChapter(p.chapterIndex, p.offset) }
            }
        }
        // Posição assentada (rolagem parada, página mostrada) ou, durante rolagem contínua, um ponto a cada 4 s.
        viewModelScope.launch {
            val settled = merge(visible.filterNotNull().debounce(READ_SETTLE_MS), visible.filterNotNull().sample(READ_CHECKPOINT_MS))
            settled.collect { (c, o) -> trackReading(c, o) }
        }
        // Salva a posição pouco depois de a rolagem parar (e não a cada quadro).
        viewModelScope.launch {
            visible.filterNotNull().debounce(1_200).collect { opened?.let { b -> readingPosition()?.let { (c, o) -> store.savePosition(b, c, o) } } }
        }
    }

    private var listening = false

    /** Áudio ou leitura em voz alta rolando o texto: é escuta, não leitura, então nada é marcado enquanto dura. */
    fun setListening(on: Boolean) {
        if (listening == on) return
        listening = on
        reading.reset()
    }

    private suspend fun trackReading(chapter: Int, offset: Int) {
        val s = _state.value
        val doc = s.doc
        val book = opened
        if (sessionStart == 0L || listening || doc == null || book == null || chapter != s.chapterIndex || prefs.value?.knownByReading != true) { reading.reset(); return }
        runCatching { reading.settle(doc, chapter, offset, book.language ?: Language.EN_GB, segmenter, book.book.id) }
    }

    private suspend fun awaitOpened() { while (opened == null && _state.value.error == null) kotlinx.coroutines.delay(20) }

    // ------------------------------------------------------------------ capítulos

    fun goToChapter(index: Int, offset: Int = 0) {
        val book = opened ?: return
        if (index !in book.chapters.indices) return
        clearSelection()
        loadChapter(index, offset)
    }

    // ------------------------------------------------------------------ saltos

    /** Onde o último salto pousou (enquanto o "voltar" está oferecido). */
    private var landing: BookPlace? = null
    /** O destino do salto já está na tela? Até lá, a posição informada ainda é a de antes e não diz se o leitor se afastou. */
    private var landed = false
    /** O leitor só veio ver uma passagem: enquanto a volta estiver oferecida, a posição de leitura salva não muda. */
    private var visiting = false

    /**
     * Vai para outro ponto do livro por escolha do leitor (sumário, marcador, busca, destaque, link). Se for longe do ponto atual,
     * guarda de onde ele saiu para oferecer a volta; saltos seguidos mantêm o primeiro ponto, que é onde ele estava lendo.
     */
    fun jumpTo(chapterIndex: Int, offset: Int, alwaysReturn: Boolean = false) {
        val book = opened ?: return
        val from = visible.value
        val far = from != null && (from.first != chapterIndex || kotlin.math.abs(from.second - offset) > JUMP_CHARS)
        if (from != null && (far || alwaysReturn) && _state.value.returnTo == null) {
            val (c, o) = from
            _state.update { it.copy(returnTo = ReturnPoint(BookPlace(c, o), book.globalProgress(c, o))) }
        }
        if (_state.value.returnTo != null) { landing = BookPlace(chapterIndex, offset); landed = false }
        pace.jump()
        goToChapter(chapterIndex, offset)
    }

    /** Abre numa passagem escolhida fora do leitor. A posição salva do livro é o ponto de volta, mesmo que ainda não tenha sido mostrada. */
    private fun visit(chapterIndex: Int, offset: Int) {
        val saved = opened?.position
        if (visible.value == null && saved != null) visible.value = saved.chapterIndex to saved.charOffset
        jumpTo(chapterIndex, offset, alwaysReturn = saved != null)
        visiting = _state.value.returnTo != null
    }

    /** Posição a salvar: a que está na tela ou, durante uma visita a uma passagem, o ponto em que o leitor estava lendo. */
    private fun readingPosition(): Pair<Int, Int>? =
        if (visiting) _state.value.returnTo?.place?.let { it.chapterIndex to it.offset } else visible.value

    fun returnFromJump() {
        val r = _state.value.returnTo ?: return
        dismissReturn()
        closeSearchHit()
        pace.jump()
        goToChapter(r.place.chapterIndex, r.place.offset)
    }

    fun dismissReturn() { landing = null; visiting = false; _state.update { it.copy(returnTo = null) } }

    /** Toque num link: a chamada de uma nota abre a nota sem sair da página; os outros links levam ao destino. Devolve false se não há link. */
    private fun followLink(blockIndex: Int, offset: Int): Boolean {
        val book = opened ?: return false
        val s = _state.value
        val block = s.doc?.blocks?.getOrNull(blockIndex) ?: return false
        val link = block.linkAt(offset) ?: return false
        viewModelScope.launch {
            val place = store.resolveLink(book, s.chapterIndex, link.href)
            if (place == null) {
                // link quebrado no arquivo do livro: o toque vale como em qualquer palavra
                if (!tapWord(blockIndex, offset)) onBackgroundTap()
                return@launch
            }
            if (!link.note) { jumpTo(place.chapterIndex, place.offset); return@launch }
            clearSelection()
            val note = FootnoteUi(block.text.substring(link.start, link.end).trim(), null, place)
            _state.update { it.copy(footnote = note, controlsVisible = false) }
            val text = store.noteText(book, place).orEmpty()
            _state.update { st -> st.copy(footnote = st.footnote?.takeIf { it.token == note.token }?.copy(text = text) ?: st.footnote) }
        }
        return true
    }

    fun closeFootnote() = _state.update { it.copy(footnote = null) }

    /** "Ir para a nota": abre a página das notas, com a volta garantida. */
    fun openFootnotePlace() {
        val p = _state.value.footnote?.place ?: return
        closeFootnote()
        jumpTo(p.chapterIndex, p.offset, alwaysReturn = true)
    }

    // ------------------------------------------------------------------ busca no livro

    private val _search = MutableStateFlow(SearchUi())
    val search: StateFlow<SearchUi> = _search.asStateFlow()
    private var searchJob: Job? = null

    /** Texto digitado: a busca começa sozinha pouco depois da última tecla. */
    fun setSearch(query: String) {
        searchJob?.cancel()
        _search.value = SearchUi(query = query, running = query.trim().length >= app.virgil.engine.books.BookSearch.MIN_QUERY)
        val book = opened ?: return
        if (!_search.value.running) return
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(250)
            store.search(book, query).collect { p ->
                _search.update { it.copy(hits = p.hits, running = !p.done, fraction = p.fraction, limited = p.limited) }
            }
        }
    }

    fun openHit(index: Int) {
        val hit = _search.value.hits.getOrNull(index) ?: return
        _search.update { it.copy(current = index) }
        jumpTo(hit.chapterIndex, hit.start)
    }

    /** Tira o realce do achado (a lista de resultados continua lá para a próxima vez que a busca abrir). */
    fun closeSearchHit() = _search.update { it.copy(current = null) }

    // ------------------------------------------------------------------ destaques e notas

    val highlights: StateFlow<List<HighlightEntity>> = bookIdFlow.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else store.highlights(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private var lastColor = HighlightColor.Rose

    /** Trecho selecionado, em offsets do capítulo. */
    private fun selectionRange(): Triple<Int, Int, Int>? {
        val s = _state.value
        val sel = s.lookup?.selection ?: return null
        val block = s.doc?.blocks?.getOrNull(sel.blockIndex) ?: return null
        return Triple(s.chapterIndex, block.start + sel.start, block.start + sel.end)
    }

    /** Destaque em que a seleção aberta está, se houver. */
    fun selectedHighlight(all: List<HighlightEntity>): HighlightEntity? = selectionRange()?.let { (c, a, b) -> highlightCovering(all, c, a, b) }

    /** Destaca a seleção aberta, na última cor usada. A nota é escrita depois, no mesmo cartão. */
    fun highlightSelection() {
        val l = _state.value.lookup ?: return
        val (chapter, start, end) = selectionRange() ?: return
        if (highlightCovering(highlights.value, chapter, start, end) != null) return
        viewModelScope.launch { store.addHighlight(bookId, chapter, start, end, l.text, lastColor) }
    }

    fun updateHighlight(id: Long, note: String?, color: HighlightColor) {
        lastColor = color
        viewModelScope.launch { store.updateHighlight(id, note, color) }
    }

    fun deleteHighlight(id: Long) = viewModelScope.launch { store.deleteHighlight(id) }

    // ------------------------------------------------------------------ palavras do capítulo

    private val _chapterWords = MutableStateFlow<ChapterWordsUi>(ChapterWordsUi.Loading)
    val chapterWords: StateFlow<ChapterWordsUi> = _chapterWords.asStateFlow()
    private var wordsJob: Job? = null

    /** Monta a lista do capítulo aberto. Só lê o texto, a lista de frequência e o dicionário importado; não usa o modelo de tradução. */
    fun loadChapterWords(rareOnly: Boolean = false) {
        val s = _state.value
        val doc = s.doc ?: return
        val language = opened?.language ?: return
        wordsJob?.cancel()
        _chapterWords.value = ChapterWordsUi.Loading
        wordsJob = viewModelScope.launch {
            val list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                ChapterVocabulary.candidates(doc, language, TextSegmenter(language), app.virgil.engine.analysis.FrequencyList.load(language), if (rareOnly) ChapterVocabulary.RARE else ChapterVocabulary.COMMON)
            }
            val known = vocabulary.knownKeys(language, list.map { it.key })
            val top = list.filter { it.key !in known }.take(ChapterVocabulary.LIMIT)
            val hasDictionary = dictionary?.hasDictionaryFor(language) == true
            val words = top.map { w ->
                val gloss = if (hasDictionary) runCatching { ChapterVocabulary.gloss(dictionary!!.lookup(language, w.term)) }.getOrNull() else null
                w.copy(gloss = gloss, saved = vocabulary.findByTerm(w.term, language) != null)
            }
            _chapterWords.value = ChapterWordsUi.Ready(s.chapterIndex, words, hasDictionary, rareOnly)
        }
    }

    private fun updateWords(f: (List<ChapterWord>) -> List<ChapterWord>) =
        _chapterWords.update { u -> if (u is ChapterWordsUi.Ready) u.copy(words = f(u.words)) else u }

    fun saveChapterWord(w: ChapterWord) {
        val book = opened ?: return
        val chapter = _state.value.chapterIndex
        viewModelScope.launch {
            vocabulary.saveLookup(w.term, book.language ?: Language.EN_GB, SelectionKind.Word, w.gloss, w.sentence, null, book.book.id, chapter, w.offset)
            updateWords { l -> l.map { if (it.key == w.key) it.copy(saved = true) else it } }
        }
    }

    fun knowChapterWord(w: ChapterWord) {
        val language = opened?.language ?: return
        val chapter = _state.value.chapterIndex
        viewModelScope.launch {
            val existing = vocabulary.findByTerm(w.term, language)
            if (existing != null) vocabulary.markKnown(existing.first) else vocabulary.markReadAsKnown(language, listOf(w.term), bookId, chapter)
            updateWords { l -> l.filterNot { it.key == w.key } }
        }
    }

    // ------------------------------------------------------------------ tempo restante

    private val charsPerMinute: StateFlow<Float?> = languageFlow.flatMapLatest { l -> if (l == null) flowOf(null) else store.charsPerMinute(l) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Minutos até o fim do capítulo no ritmo medido do leitor neste idioma; null enquanto não há leitura medida suficiente. */
    fun minutesLeftInChapter(): Int? {
        val cpm = charsPerMinute.value ?: return null
        val doc = _state.value.doc ?: return null
        val left = (doc.charCount - (visible.value?.second ?: 0)).coerceAtLeast(0)
        return kotlin.math.ceil(left / cpm).toInt()
    }

    /** Capítulo anterior, já no fim dele (passar a última página para trás). */
    fun previousChapterAtEnd() { pace.jump(); goToChapter(_state.value.chapterIndex - 1, Int.MAX_VALUE) }

    /** Próximo capítulo pela página/rodapé (não por sumário ou marcador): o que sobrou do capítulo atual conta como lido. */
    fun nextChapter() { finishChapter(); goToChapter(_state.value.chapterIndex + 1) }

    private fun finishChapter() {
        val s = _state.value
        val doc = s.doc ?: return
        viewModelScope.launch { trackReading(s.chapterIndex, doc.charCount) }
    }
    /** Voltar um capítulo é procurar algo atrás, não ler em sequência. */
    fun previousChapter() { pace.jump(); goToChapter(_state.value.chapterIndex - 1) }

    private fun loadChapter(index: Int, offset: Int) {
        val book = opened ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // posição salva além do último capítulo (livro reimportado com outra divisão, por exemplo): vai para o último que existe
            if (book.chapters.isEmpty()) {
                _state.update { it.copy(loading = false, error = "Este livro não tem capítulos com texto.") }
                return@launch
            }
            val index = index.coerceIn(0, book.chapters.lastIndex)
            val ch = book.chapters[index]
            val doc = runCatching { store.chapter(book.book, ch) }.getOrElse { e ->
                _state.update { it.copy(loading = false, error = "Não foi possível abrir o capítulo ${index + 1}.") }
                return@launch
            }
            // Posição além do fim (voltar ao capítulo anterior pelo fim, posição salva de uma versão antiga): última página.
            val offset = offset.coerceIn(0, (doc.charCount - 1).coerceAtLeast(0))
            val blockIndex = doc.blockIndexAt(offset)
            val block = doc.blocks.getOrNull(blockIndex)
            val fraction = if (block == null || block.text.isEmpty()) 0f else ((offset - block.start).toFloat() / block.text.length).coerceIn(0f, 1f)
            _state.update {
                it.copy(
                    loading = false, error = null, chapterIndex = index, doc = doc,
                    chapterTitle = ch.title ?: doc.title,
                    scrollTarget = ScrollTarget(blockIndex, fraction, offset),
                    progress = book.globalProgress(index, offset),
                    isLastChapter = index == book.chapters.lastIndex,
                    nextChapterTitle = book.chapters.getOrNull(index + 1)?.let { n -> n.title ?: "Capítulo ${n.chapterIndex + 1}" },
                )
            }
            reading.reset()
            visible.value = index to offset
            landed = true
            if (sessionStart > 0) pace.at(currentGlobalChars())
            // Pré-carrega o próximo capítulo no cache, para virar o capítulo sem espera.
            book.chapters.getOrNull(index + 1)?.let { runCatching { store.chapter(book.book, it) } }
        }
    }

    fun scrollConsumed() = _state.update { it.copy(scrollTarget = null) }

    /** Troca de renderizador (rolagem ↔ página): pede ao novo que mostre a posição atual. */
    fun relocate() {
        reading.reset()
        val (c, o) = visible.value ?: return
        val s = _state.value
        val doc = s.doc ?: return
        if (c != s.chapterIndex) return
        val blockIndex = doc.blockIndexAt(o)
        val block = doc.blocks.getOrNull(blockIndex) ?: return
        val fraction = if (block.text.isEmpty()) 0f else ((o - block.start).toFloat() / block.text.length).coerceIn(0f, 1f)
        _state.update { it.copy(scrollTarget = ScrollTarget(blockIndex, fraction, o)) }
    }

    fun setReadingMode(mode: app.virgil.core.model.ReadingMode) = viewModelScope.launch { prefsRepo.update { setReadingMode(mode) } }

    /** Chamado pela interface quando a rolagem muda: bloco visível no topo e fração percorrida dele. */
    fun onVisible(blockIndex: Int, fraction: Float) {
        val block = _state.value.doc?.blocks?.getOrNull(blockIndex) ?: return
        onVisibleAt(block.start + (block.text.length * fraction).toInt())
    }

    /** Idem, com o offset exato no capítulo (modo Página: o início da página mostrada). */
    fun onVisibleAt(offset: Int) {
        val s = _state.value
        if (s.doc == null) return
        visible.value = s.chapterIndex to offset
        opened?.let { b -> _state.update { it.copy(progress = b.globalProgress(s.chapterIndex, offset)) } }
        ping()
        pace.at(currentGlobalChars())
        if (landed && s.scrollTarget == null) landing?.let { l -> if (s.chapterIndex != l.chapterIndex || offset - l.offset > RETURN_EXPIRES_CHARS) dismissReturn() }
    }

    fun reachedEnd() {
        finishChapter()
        val s = _state.value
        if (s.isLastChapter) viewModelScope.launch { store.markFinished(bookId) }
    }

    // ------------------------------------------------------------------ controles

    fun onBackgroundTap() {
        if (_state.value.footnote != null) closeFootnote()
        else if (_state.value.lookup != null) clearSelection() else _state.update { it.copy(controlsVisible = !it.controlsVisible) }
        ping()
    }

    fun dismissReaderHint() = viewModelScope.launch { prefsRepo.update { setReaderHintSeen() } }
    fun hideControls() = _state.update { it.copy(controlsVisible = false) }

    fun setReading(r: ReadingPreferences) = viewModelScope.launch { prefsRepo.update { setReading(r) } }
    fun setTheme(t: ThemeMode) = viewModelScope.launch { prefsRepo.update { setTheme(t) } }
    fun setWordSource(v: app.virgil.core.model.WordTranslationSource) = viewModelScope.launch { prefsRepo.update { setWordSource(v) } }
    fun setTranslationStyle(v: app.virgil.core.model.TranslationStyle) = viewModelScope.launch { prefsRepo.update { setTranslationStyle(v) } }
    fun setTranslateAhead(v: Boolean) = viewModelScope.launch { prefsRepo.update { setTranslateAhead(v) } }
    fun setKnownByReading(v: Boolean) = viewModelScope.launch { prefsRepo.update { setKnownByReading(v) } }
    fun setBatchOnlyWhileCharging(v: Boolean) = viewModelScope.launch { prefsRepo.update { setBatchOnlyWhileCharging(v) } }
    fun setWordTapMode(v: app.virgil.core.model.WordTapMode) = viewModelScope.launch { prefsRepo.update { setWordTapMode(v) } }
    fun setAutoSave(v: Boolean) = viewModelScope.launch { prefsRepo.update { setAutoSave(v) } }

    // ------------------------------------------------------------------ seleção

    private var lastTapAt = 0L

    /**
     * Toque no texto. Devolve true se havia uma palavra no ponto (o toque é consumido).
     *
     * O toque abre o cartão da palavra, como sempre: tradução no contexto, transcrição fonética e verbetes dos dicionários
     * importados, com a nota de tradução sobre a palavra no texto, e fala a palavra. O que o modo de toque decide é só a marcação:
     * em "Falar; dois toques marcam" as opções de marcar aparecem quando a mesma palavra é tocada de novo em até [DOUBLE_TAP_MS]
     * (o primeiro toque age na hora, sem espera); em "Falar e oferecer a marcação" elas já vêm no primeiro toque.
     * Nada é marcado sem uma escolha do leitor. Tocar de novo, devagar, na mesma palavra fecha o cartão.
     */
    /** Leitor de tela (exploração por toque) ligado; a tela informa. */
    @Volatile var screenReader = false

    fun tapText(blockIndex: Int, offset: Int): Boolean {
        if (_state.value.footnote != null) { closeFootnote(); return true }
        return followLink(blockIndex, offset) || tapWord(blockIndex, offset)
    }

    private fun tapWord(blockIndex: Int, offset: Int): Boolean {
        val doc = _state.value.doc ?: return false
        val block = doc.blocks.getOrNull(blockIndex) ?: return false
        if (block.type == BlockType.Image || block.type == BlockType.Separator) return false
        val word = segmenter.wordAt(block.readable, offset) ?: return false
        val sel = TextSelection(blockIndex, word.first, word.last + 1, SelectionKind.Word)
        // Com leitor de tela ligado, o toque duplo é o gesto de ativar do próprio TalkBack: vale o modo "falar e oferecer".
        val mode = if (screenReader) app.virgil.core.model.WordTapMode.Offer else prefs.value?.wordTapMode ?: app.virgil.core.model.WordTapMode.Pronounce
        val now = clock()
        val current = _state.value.lookup
        val same = current != null && current.selection == sel
        val quick = now - lastTapAt <= DOUBLE_TAP_MS
        lastTapAt = now
        ping()
        when {
            same && !current!!.marking && mode == app.virgil.core.model.WordTapMode.Pronounce && quick -> _state.update { s -> s.copy(lookup = s.lookup?.copy(marking = true)) }
            same -> clearSelection()
            else -> select(sel, marking = mode == app.virgil.core.model.WordTapMode.Offer, autoMark = false)
        }
        return true
    }

    /** Mostra as opções de marcar no cartão aberto (botão "Marcar"). Não grava nada. */
    fun showMarking() = _state.update { s -> s.copy(lookup = s.lookup?.copy(marking = true)) }

    private var dragAnchor: Int? = null

    fun startExpression(blockIndex: Int, offset: Int): Boolean {
        val block = _state.value.doc?.blocks?.getOrNull(blockIndex) ?: return false
        val word = segmenter.wordAt(block.readable, offset) ?: return false
        dragAnchor = word.first
        select(TextSelection(blockIndex, word.first, word.last + 1, SelectionKind.Word), translate = false)
        return true
    }

    fun extendExpression(blockIndex: Int, offset: Int) {
        val anchor = dragAnchor ?: return
        val sel = _state.value.lookup?.selection ?: return
        if (sel.blockIndex != blockIndex) return
        val block = _state.value.doc?.blocks?.getOrNull(blockIndex) ?: return
        val word = segmenter.wordAt(block.readable, offset) ?: return
        val start = minOf(anchor, word.first)
        val anchorWord = segmenter.wordAt(block.readable, anchor) ?: return
        val end = maxOf(anchorWord.last + 1, word.last + 1)
        val kind = if (block.text.substring(start, end).contains(' ')) SelectionKind.Expression else SelectionKind.Word
        if (start != sel.start || end != sel.end) select(TextSelection(blockIndex, start, end, kind), translate = false)
    }

    fun finishExpression() {
        dragAnchor = null
        _state.value.lookup?.let { select(it.selection) }
    }

    /** Muda a granularidade da seleção atual: palavra/expressão → frase → parágrafo. */
    fun expand(kind: SelectionKind) {
        val l = _state.value.lookup ?: return
        val block = _state.value.doc?.blocks?.getOrNull(l.selection.blockIndex) ?: return
        val sel = l.selection
        val next = when (kind) {
            SelectionKind.Sentence -> segmenter.sentenceAround(block.readable, sel.start, sel.end).let { TextSelection(sel.blockIndex, it.first, it.last + 1, kind) }
            SelectionKind.Paragraph -> TextSelection(sel.blockIndex, 0, block.text.length, kind)
            else -> lastWordSelection?.takeIf { it.blockIndex == sel.blockIndex } ?: return
        }
        select(next)
    }

    private var lastWordSelection: TextSelection? = null

    private fun select(sel: TextSelection, translate: Boolean = true, marking: Boolean = false, autoMark: Boolean = true) {
        val block = _state.value.doc?.blocks?.getOrNull(sel.blockIndex) ?: return
        if (sel.kind == SelectionKind.Word || sel.kind == SelectionKind.Expression) lastWordSelection = sel
        val text = block.textWithoutNoteMarks(sel.start, sel.end)
        reading.touch(text, segmenter)
        val context = if (sel.kind == SelectionKind.Word || sel.kind == SelectionKind.Expression) {
            segmenter.sentenceAround(block.readable, sel.start, sel.end).let { block.textWithoutNoteMarks(it.first, it.last + 1) }
        } else null
        translateJob?.cancel()
        savedLookup = null
        marker.reset()
        val available = translator?.status?.value.let { it != null && it !is EngineStatus.NoModel && it !is EngineStatus.Unsupported }
        val initial = when {
            !translate -> TranslationUi.Working
            available -> TranslationUi.Working
            translator?.status?.value is EngineStatus.Unsupported -> TranslationUi.Failed((translator.status.value as EngineStatus.Unsupported).reason)
            else -> TranslationUi.NoModel
        }
        val isTerm = sel.kind == SelectionKind.Word || sel.kind == SelectionKind.Expression
        val speechId = "${sel.blockIndex}:${sel.start}:${sel.end}"
        val wantsIpa = translate && sel.kind == SelectionKind.Word && ipa != null && prefs.value?.speech?.showIpa != false
        _state.update {
            it.copy(
                lookup = LookupUi(sel, text, context, initial, saved = false, ipa = if (wantsIpa) IpaUi.Loading else IpaUi.Missing, speechId = speechId, marking = marking),
                controlsVisible = false,
            )
        }
        // A palavra tocada já fica marcada ("não sei o significado"); a tradução entra depois, quando chegar.
        if (translate && sel.kind == SelectionKind.Word) {
            marker.begin(
                sel, text, opened?.language ?: Language.EN_GB, autoMark && prefs.value?.autoSaveLookups == true,
                create = { createEntry(sel, text, context) },
                onSaved = { saved -> _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(saved = saved) ?: s.lookup) } },
                // Só tocar para ouvir não mexe em dado nenhum: a palavra "conhecida por leitura" só volta a ser nova quando você a marca.
                readWord = if (!autoMark) ({ ReadWordTap.NotRead }) else ({ vocabulary.onTapReadWord(text, opened?.language ?: Language.EN_GB, opened?.book?.id, _state.value.chapterIndex, keep = prefs.value?.autoSaveLookups == true) }),
            )
        }
        // 1) áudio imediatamente (independe do modelo de tradução); 2) IPA; 3) tradução quando pronta.
        if (translate && isTerm && prefs.value?.speech?.autoPlay != false) speak()
        ipaJob?.cancel()
        if (wantsIpa) {
            val before = wordsBefore(block.readable, sel.start)
            ipaJob = viewModelScope.launch {
                val p = runCatching { ipa?.lookup(opened?.language ?: Language.EN_GB, text, before) }.getOrNull()
                val ui = if (p == null) IpaUi.Missing else IpaUi.Found(p.ipa, p.note)
                _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(ipa = ui) ?: s.lookup) }
            }
        }
        dictJob?.cancel()
        val language = opened?.language ?: Language.EN_GB
        // A palavra tocada é sempre traduzida pela IA no contexto, sem outro toque (o texto do dicionário não vira tradução).
        val source = WordTranslationSource.Ai
        val isWord = translate && sel.kind == SelectionKind.Word
        val hasDictionary = isWord && dictionary?.hasDictionaryFor(language) == true
        // A fonte da nota só vale para palavras soltas; expressões, frases e parágrafos seguem para a IA como antes.
        if (isWord && source != WordTranslationSource.Ai) {
            _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(translation = TranslationUi.Skipped) ?: s.lookup) }
        }
        val aiAtOnce = !isWord || (source == WordTranslationSource.Ai && available)
        if (aiAtOnce) beginTranslation(sel, text, context, translate)
        if (hasDictionary) {
            dictJob = viewModelScope.launch {
                val hits = runCatching { dictionary!!.lookup(language, text) }.getOrDefault(emptyList())
                _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(dictionary = hits) ?: s.lookup) }
                if (_state.value.lookup?.selection != sel || aiAtOnce) return@launch
                when (source.plan(hits.isNotEmpty(), available)) {
                    WordPlan.UseDictionary -> {
                        _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(translation = TranslationUi.Skipped) ?: s.lookup) }
                        _state.value.lookup?.takeIf { it.selection == sel }?.let { savedTranslation(it) }?.let { marker.fill(sel, it) }
                    }
                    WordPlan.RunAi -> beginTranslation(sel, text, context, translate)
                    WordPlan.Nothing -> Unit
                }
            }
        } else if (!aiAtOnce && source.plan(false, available) == WordPlan.RunAi) {
            beginTranslation(sel, text, context, translate)
        }
    }

    /** Referência cruzada tocada num verbete: substitui os verbetes do cartão pelo verbete de destino. */
    fun openDictionaryEntry(dictionaryId: String, position: Long) {
        val sel = _state.value.lookup?.selection ?: return
        viewModelScope.launch {
            val hit = runCatching { dictionary?.entryAt(dictionaryId, position) }.getOrNull() ?: return@launch
            _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(dictionary = listOf(hit)) ?: s.lookup) }
        }
    }

    /** Botão "Traduzir no contexto" do cartão: roda o modelo para a palavra que o dicionário já respondeu. */
    fun translateInContext() {
        val l = _state.value.lookup ?: return
        _state.update { s -> s.copy(lookup = s.lookup?.copy(translation = TranslationUi.Working)) }
        beginTranslation(l.selection, l.text, l.context, true, force = true)
    }

    private fun beginTranslation(sel: TextSelection, text: String, context: String?, translate: Boolean, force: Boolean = false) {
        val available = translator?.status?.value.let { it != null && it !is EngineStatus.NoModel && it !is EngineStatus.Unsupported }
        if (!translate || translator == null) return
        if (!available) {
            val ui = if (translator.status.value is EngineStatus.Unsupported) TranslationUi.Failed((translator.status.value as EngineStatus.Unsupported).reason) else TranslationUi.NoModel
            _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(translation = ui) ?: s.lookup) }
            return
        }
        translateJob?.cancel()
        sessionLookups++
        val book = opened
        val request = TranslationRequest(
            kind = sel.kind, language = book?.language ?: Language.EN_GB, text = text, context = context,
            bookId = book?.book?.id, chapterIndex = _state.value.chapterIndex,
        )
        translateJob = viewModelScope.launch {
            translator.translate(request).collect { ev ->
                val ui = when (ev) {
                    TranslationEvent.Started -> if (translator.status.value is EngineStatus.Loading || translator.status.value is EngineStatus.Idle) TranslationUi.LoadingModel else TranslationUi.Working
                    is TranslationEvent.Partial -> TranslationUi.Streaming(ev.text)
                    is TranslationEvent.Done -> TranslationUi.Ready(ev.text, ev.fromCache)
                    is TranslationEvent.Failed -> TranslationUi.Failed(ev.message)
                }
                _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(translation = ui) ?: s.lookup) }
                // Salvamento automático no vocabulário (desativável nas Configurações).
                if (ev is TranslationEvent.Done && sel.kind == SelectionKind.Word) marker.fill(sel, ev.text)
                else if (ev is TranslationEvent.Done && sel.kind == SelectionKind.Expression) {
                    val saved = savedLookup
                    // Já salva com o resumo do dicionário: a tradução da IA a substitui (sem nova contagem de consulta).
                    if (saved != null && saved.first == sel) vocabulary.setTranslation(saved.second, ev.text)
                    else if (prefs.value?.autoSaveLookups == true) saveSelection()
                }
            }
        }
    }

    // ------------------------------------------------------------------ pronúncia

    /** Disponibilidade de voz para o idioma do livro (o cartão avisa se faltar). */
    fun voiceAvailability(): VoiceAvailability =
        speech?.availability(opened?.language ?: Language.EN_GB) ?: VoiceAvailability.Unavailable

    /** Nome real da voz do sistema que fala o idioma do livro agora (a escolhida ou a melhor automática). */
    fun systemVoiceName(): String? {
        val language = opened?.language ?: return null
        return speech?.resolvedVoice(language, prefs.value?.speech?.voices?.get(language.iso639))
    }

    /** Fala (ou repete) o texto selecionado no idioma do livro; tocar de novo enquanto fala interrompe. */
    fun speak() {
        val l = _state.value.lookup ?: return
        val engine = speech ?: return
        if (speaking.value == l.speechId) { engine.stop(); return }
        val language = opened?.language ?: Language.EN_GB
        val sp = prefs.value?.speech
        engine.speak(l.text, language, rate = sp?.rate ?: 0.9f, voiceId = sp?.voices?.get(language.iso639), id = l.speechId)
    }

    /**
     * Lê o capítulo em voz alta com a voz do sistema, do bloco que está na tela até o fim. Fala ao vivo, sem gerar arquivo;
     * [speaking] traz o id "ra:<bloco>:<início>" do trecho em fala, que a tela usa para acompanhar o texto.
     */
    fun readAloud() {
        val engine = speech ?: return
        val s = _state.value
        val doc = s.doc ?: return
        val language = opened?.language ?: Language.EN_GB
        val offset = visible.value?.second ?: 0
        val items = app.virgil.engine.tts.SpeechChunker(language).units(app.virgil.engine.audio.SpokenBlocks.of(doc, doc.blockIndexAt(offset)))
            .map { app.virgil.engine.speech.SpeechItem("$READ_ALOUD${it.blockIndex}:${it.start}", it.text) }
        if (items.isEmpty()) return
        val sp = prefs.value?.speech
        clearSelection()
        engine.speakQueue(items, language, rate = sp?.rate ?: 0.9f, voiceId = sp?.voices?.get(language.iso639))
    }

    fun stopReadAloud() { if (speaking.value?.startsWith(READ_ALOUD) == true) speech?.stop() }

    /** Até três palavras antes da seleção, na mesma frase (para escolher entre homógrafos). */
    private fun wordsBefore(text: String, start: Int): List<String> {
        val sentence = segmenter.sentenceAround(text, start, start + 1)
        val from = sentence.first.coerceAtMost(start)
        val chunk = text.substring(from, start)
        return segmenter.words(chunk).takeLast(3).map { chunk.substring(it.first, it.last + 1) }
    }

    fun clearSelection() {
        if (speaking.value?.startsWith(READ_ALOUD) != true) speech?.stop()   // fechar o cartão não interrompe a leitura do capítulo
        ipaJob?.cancel()
        dictJob?.cancel()
        translateJob?.cancel()
        lastWordSelection = null
        dragAnchor = null
        marker.reset()
        _state.update { it.copy(lookup = null) }
    }

    /** Grava a seleção atual (palavra ou expressão) no vocabulário, uma única vez por consulta. */
    private suspend fun createEntry(sel: TextSelection, text: String, context: String?, translation: String? = null): Long {
        val book = opened ?: error("livro não aberto")
        val block = _state.value.doc?.blocks?.getOrNull(sel.blockIndex)
        return vocabulary.saveLookup(
            term = text, language = book.language ?: Language.EN_GB, kind = sel.kind,
            translation = translation, sentence = context, sentenceTranslation = null,
            bookId = book.book.id, chapterIndex = _state.value.chapterIndex, charOffset = (block?.start ?: 0) + sel.start,
        )
    }

    fun saveSelection() {
        val l = _state.value.lookup ?: return
        if (opened == null) return
        if (l.selection.kind != SelectionKind.Word && l.selection.kind != SelectionKind.Expression) return
        if (_state.value.doc?.blocks?.getOrNull(l.selection.blockIndex) == null) return
        val sel = l.selection
        viewModelScope.launch {
            if (sel.kind == SelectionKind.Word) {
                marker.ensure(sel) { createEntry(sel, l.text, l.context, savedTranslation(l)) }
            } else {
                savedLookup = sel to createEntry(sel, l.text, l.context, savedTranslation(l))
            }
            _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == sel }?.copy(saved = true) ?: s.lookup) }
        }
    }

    /** Edita a marca da palavra aberta no cartão: "não sei o significado" ou "não sei a pronúncia". */
    fun markWord(kind: MarkKind) {
        val l = _state.value.lookup ?: return
        if (l.selection.kind != SelectionKind.Word) return
        marker.mark(l.selection, kind, create = { createEntry(l.selection, l.text, l.context, savedTranslation(l)) }) {
            _state.update { s -> s.copy(lookup = s.lookup?.takeIf { it.selection == l.selection }?.copy(saved = true) ?: s.lookup) }
        }
    }

    /** "Já sei": tira o realce; a palavra continua no vocabulário como conhecida. */
    fun markKnown() {
        val l = _state.value.lookup ?: return
        marker.known(l.selection, then = ::clearSelection)
    }

    // ------------------------------------------------------------------ marcadores

    fun toggleBookmarkHere() {
        val (chapter, offset) = visible.value ?: return
        val existing = bookmarkNear(chapter, offset)
        viewModelScope.launch {
            if (existing != null) store.deleteBookmark(existing.id)
            else {
                val doc = _state.value.doc ?: return@launch
                val excerpt = doc.blocks.drop(doc.blockIndexAt(offset)).firstOrNull { it.text.isNotBlank() }?.text ?: (_state.value.chapterTitle ?: "")
                store.addBookmark(bookId, chapter, offset, excerpt)
            }
        }
    }

    fun bookmarkNear(chapter: Int, offset: Int): BookmarkEntity? =
        bookmarks.value.firstOrNull { it.chapterIndex == chapter && kotlin.math.abs(it.charOffset - offset) < 400 }

    fun currentPosition(): Pair<Int, Int>? = visible.value

    fun deleteBookmark(id: Long) = viewModelScope.launch { store.deleteBookmark(id) }

    // ------------------------------------------------------------------ sessão

    fun onStartReading() {
        val now = clock()
        sessionStart = now; lastPing = now; activeMs = 0; sessionLookups = 0
        reading.reset()
        pace.reset()
        if (visible.value != null) pace.at(currentGlobalChars())
    }

    fun onStopReading() {
        reading.reset()
        ping()
        val start = sessionStart
        val active = activeMs
        val chars = pace.total
        val lookups = sessionLookups
        val pos = readingPosition()
        viewModelScope.launch {
            withContext(NonCancellable) {
                opened?.let { b -> pos?.let { (c, o) -> store.savePosition(b, c, o) } }
                if (start > 0) store.recordSession(bookId, start, active, chars, lookups)
            }
        }
        sessionStart = 0
    }

    /** Conta tempo ativo: intervalos sem interação acima de 2 minutos não contam como leitura. */
    private fun ping() {
        if (sessionStart == 0L) return
        val now = clock()
        activeMs += minOf(now - lastPing, 120_000L)
        lastPing = now
    }

    override fun onCleared() {
        speech?.stop()
        translator?.release()
    }

    private fun currentGlobalChars(): Long {
        val b = opened ?: return 0
        val (c, o) = visible.value ?: return 0
        return (b.chapters.getOrNull(c)?.startChar ?: 0) + o
    }
}

/** Prefixo do id dos trechos da leitura do capítulo em voz alta (ver [ReaderViewModel.readAloud]). */
const val READ_ALOUD = "ra:"

/** Tempo parado numa posição para ela contar como "lida" e intervalo entre pontos durante rolagem contínua. */
/** Intervalo máximo entre dois toques para valerem como "dois toques" na mesma palavra (o padrão do Android é 300 ms; 400 ms é mais folgado). */
internal const val DOUBLE_TAP_MS = 400L

internal const val READ_SETTLE_MS = 800L
internal const val READ_CHECKPOINT_MS = 4_000L
