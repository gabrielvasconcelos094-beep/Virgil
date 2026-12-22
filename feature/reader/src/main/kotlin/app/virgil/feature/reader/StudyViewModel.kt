package app.virgil.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.model.AppPreferences
import app.virgil.core.model.Language
import app.virgil.core.model.MarkKind
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.WordPlan
import app.virgil.core.model.WordTranslationSource
import app.virgil.core.text.TextSegmenter
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.OpenedBook
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.books.model.readable
import app.virgil.engine.books.model.textWithoutNoteMarks
import app.virgil.engine.speech.IpaSource
import app.virgil.engine.speech.SpeechEngine
import app.virgil.engine.speech.VoiceAvailability
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.TranslationEvent
import app.virgil.engine.translation.TranslationRequest
import app.virgil.engine.translation.Translator
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Modo de estudo: uma frase por vez, com a tradução logo abaixo. */
enum class StudyMode { Sentence }

/** Unidade de estudo: trecho [start, end) do bloco [blockIndex] do capítulo. */
data class StudyUnit(val blockIndex: Int, val start: Int, val end: Int, val text: String, val heading: Boolean)

data class StudyUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val mode: StudyMode = StudyMode.Sentence,
    val language: Language? = null,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val chapterTitle: String? = null,
    val units: List<StudyUnit> = emptyList(),
    val index: Int = 0,
    val translation: TranslationUi = TranslationUi.NoModel,
    /** Tradução automática das unidades ligada (preferência): desligada, o modelo não é chamado para a unidade. */
    val translationVisible: Boolean = false,
    /** Progresso no livro (0..1) pela unidade atual. */
    val progress: Float = 0f,
    /** Consulta de palavra dentro da unidade (seleção relativa ao texto da unidade; blockIndex = índice da unidade). */
    val lookup: LookupUi? = null,
) {
    val unit: StudyUnit? get() = units.getOrNull(index)
    val hasPrevious: Boolean get() = index > 0 || chapterIndex > 0
    val hasNext: Boolean get() = index < units.lastIndex || chapterIndex < chapterCount - 1
}

/**
 * Modos "frase a frase" e "parágrafo a parágrafo". Reaproveita os mesmos serviços do leitor:
 * segmentação ([TextSegmenter]), o motor de tradução (com seu cache em Room e "a última consulta
 * vence"), a voz, o IPA e o vocabulário. Não substitui o leitor tradicional: abre a partir da
 * posição atual e, ao sair, devolve a posição alcançada.
 *
 * Tradução progressiva: só a unidade visível é traduzida; quando termina, a seguinte é pré-traduzida
 * (vai para o cache), nunca o livro inteiro. Uma consulta de palavra interrompe a pré-tradução;
 * a tradução da unidade é retomada quando o cartão fecha.
 */
@OptIn(FlowPreview::class)
class StudyViewModel(
    private val bookId: Long,
    private val mode: StudyMode,
    private val startChapter: Int?,
    private val startOffset: Int?,
    private val store: BookStore,
    private val vocabulary: VocabularyRepository,
    private val prefsRepo: PreferencesRepository,
    private val translator: Translator? = null,
    private val speech: SpeechEngine? = null,
    private val ipa: IpaSource? = null,
    private val dictionary: app.virgil.engine.dictionary.DictionarySource? = null,
    /** Áudio de capítulo gerado: se houver um com voz neural, é ele que toca a frase (ver [speakUnit]). */
    private val audio: ReaderAudio? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(StudyUiState(mode = mode))
    val state: StateFlow<StudyUiState> = _state.asStateFlow()
    val prefs: StateFlow<AppPreferences?> = prefsRepo.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val speaking: StateFlow<String?> = speech?.speaking ?: MutableStateFlow(null)
    val voiceReady: StateFlow<Boolean> = speech?.ready ?: MutableStateFlow(false)
    val hasSpeech: Boolean get() = speech != null || audio != null
    /** Uma frase do áudio neural está tocando. */
    val neuralPlaying: StateFlow<Boolean> = (audio?.player?.state ?: MutableStateFlow(app.virgil.engine.audio.PlaybackState()))
        .map { it.playing && it.segment }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var opened: OpenedBook? = null
    private var segmenter = TextSegmenter(Language.EN_GB)
    private var doc: ChapterDoc? = null
    private var unitJob: Job? = null
    private var prefetchJob: Job? = null
    private var lookupJob: Job? = null
    private var ipaJob: Job? = null
    private var dictJob: Job? = null
    private val marker = WordMarker(viewModelScope, vocabulary)
    private val reading = ReadingProgressMarker(vocabulary)
    private val languageFlow = MutableStateFlow<Language?>(null)

    /** Palavras marcadas do idioma do livro (chave normalizada → tipo), para realçar no texto. */
    val marks: StateFlow<Map<String, MarkKind>> = languageFlow
        .flatMapLatest { l -> if (l == null) flowOf(emptyMap()) else vocabulary.marks(l) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    /** Traduções já obtidas nesta sessão (o cache persistente fica no motor). */
    private val done = HashMap<String, String>()
    private val position = MutableStateFlow<Pair<Int, Int>?>(null)

    init {
        viewModelScope.launch {
            val book = store.open(bookId)
            if (book == null) { _state.update { it.copy(loading = false, error = "Livro não encontrado.") }; return@launch }
            opened = book
            val language = book.language ?: Language.EN_GB
            segmenter = TextSegmenter(language)
            languageFlow.value = language
            translator?.warmUp(language)
            (ipa as? app.virgil.engine.speech.LexiconIpaSource)?.let { launch { it.preload(language) } }
            _state.update { it.copy(language = book.language, chapterCount = book.chapters.size) }
            val chapter = startChapter ?: book.position?.chapterIndex ?: 0
            val offset = startOffset ?: book.position?.charOffset ?: 0
            loadChapter(chapter, atOffset = offset)
        }
        // Tradução automática das unidades: liga/desliga pela preferência (e retoma ou interrompe o modelo).
        viewModelScope.launch {
            prefsRepo.preferences.map { it.autoTranslateUnits }.distinctUntilChanged().collect { on ->
                _state.update { it.copy(translationVisible = on) }
                if (on) { if (_state.value.unit != null) translateCurrent() }
                else { unitJob?.cancel(); prefetchJob?.cancel() }
            }
        }
        viewModelScope.launch {
            position.filterNotNull().debounce(800).collect { (c, o) -> opened?.let { store.savePosition(it, c, o) } }
        }
    }

    // ------------------------------------------------------------------ unidades

    /** Divide o capítulo em unidades. Imagens e separadores ficam de fora. */
    internal fun units(doc: ChapterDoc): List<StudyUnit> = doc.blocks.flatMapIndexed { bi, b ->
        if (b.type == BlockType.Image || b.type == BlockType.Separator || b.text.isBlank()) return@flatMapIndexed emptyList()
        val heading = b.type == BlockType.Heading
        if (heading) {
            val t = b.text.trim()
            val s = b.text.indexOf(t)
            listOf(StudyUnit(bi, s, s + t.length, t, heading))
        } else {
            segmenter.sentences(b.readable).map { r -> StudyUnit(bi, r.first, r.last + 1, b.textWithoutNoteMarks(r.first, r.last + 1), false) }
        }
    }

    private fun loadChapter(index: Int, atOffset: Int? = null, atEnd: Boolean = false) {
        val book = opened ?: return
        val ch = book.chapters.getOrNull(index) ?: return
        viewModelScope.launch {
            val d = runCatching { store.chapter(book.book, ch) }.getOrElse {
                _state.update { it.copy(loading = false, error = "Não foi possível abrir o capítulo ${index + 1}.") }
                return@launch
            }
            doc = d
            reading.reset()
            val units = units(d)
            val i = when {
                atEnd -> units.lastIndex.coerceAtLeast(0)
                atOffset != null -> units.indexOfLast { d.blocks[it.blockIndex].start + it.start <= atOffset }.coerceAtLeast(0)
                else -> 0
            }
            _state.update {
                it.copy(loading = false, error = null, chapterIndex = index, chapterTitle = ch.title ?: d.title, units = units, index = 0, lookup = null)
            }
            if (units.isEmpty()) {
                _state.update { it.copy(translation = TranslationUi.Failed("Este capítulo não tem texto para estudar.")) }
            } else show(i)
        }
    }

    fun next() {
        val s = _state.value
        if (s.index < s.units.lastIndex) show(s.index + 1)
        else if (s.chapterIndex < s.chapterCount - 1) { doc?.let { trackReading(s, it.charCount) }; stopAll(); loadChapter(s.chapterIndex + 1) }
    }

    fun previous() {
        val s = _state.value
        if (s.index > 0) show(s.index - 1)
        else if (s.chapterIndex > 0) { stopAll(); loadChapter(s.chapterIndex - 1, atEnd = true) }
    }

    private fun show(i: Int) {
        val s = _state.value
        val unit = s.units.getOrNull(i) ?: return
        stopAll()
        doc?.let { d -> trackReading(s, d.blocks[unit.blockIndex].start + unit.start) }
        unitHadTranslation = s.translationVisible
        // A tradução da unidade anterior não pode ficar na tela: usa a do cache ou espera (a tradução pode estar desligada).
        val cached = done["${s.chapterIndex}:${unit.blockIndex}:${unit.start}"]?.let { TranslationUi.Ready(it, fromCache = true) }
        _state.update { it.copy(index = i, lookup = null, translation = cached ?: TranslationUi.Working, progress = progressOf(it.chapterIndex, i, it.units.size, it.chapterCount)) }
        doc?.let { d -> position.value = s.chapterIndex to d.blocks[unit.blockIndex].start + unit.start }
        translateCurrent()
        if (prefs.value?.speech?.autoPlay == true && studyAutoRead) speakUnit()
    }

    /**
     * Avançar de unidade conta como "passou sem tocar" para as palavras da unidade que ficou para trás, desde que o leitor
     * tenha ficado nela um tempo plausível de leitura e a tradução automática estivesse desligada (com a tradução na tela
     * não dá para saber o que ele entendeu sozinho). Voltar ou recomeçar um capítulo só reposiciona.
     */
    private fun trackReading(s: StudyUiState, offset: Int) {
        val d = doc; val book = opened
        if (d == null || book == null || prefs.value?.knownByReading != true) { reading.reset(); return }
        val count = !unitHadTranslation && !s.translationVisible
        viewModelScope.launch {
            runCatching { reading.settle(d, s.chapterIndex, offset, book.language ?: Language.EN_GB, segmenter, book.book.id, count = count) }
        }
    }

    /** A unidade atual teve a tradução na tela em algum momento (mesmo que depois desligada): o leitor não leu sozinho. */
    private var unitHadTranslation = false

    private fun progressOf(chapter: Int, index: Int, units: Int, chapters: Int): Float =
        if (chapters <= 0 || units <= 0) 0f else ((chapter + (index + 1f) / units) / chapters).coerceIn(0f, 1f)

    /** Vale o estado da tela (já reflete a preferência, e fica desligado até ela carregar). */
    private fun autoTranslate() = _state.value.translationVisible

    /** Lê em voz alta cada unidade ao avançar (desligado por padrão; alternado na tela). */
    var studyAutoRead: Boolean = false
        private set

    fun toggleAutoRead() { studyAutoRead = !studyAutoRead; if (studyAutoRead) speakUnit() }

    private fun stopAll() {
        if (neuralPlaying.value) audio?.player?.stop()
        unitJob?.cancel(); prefetchJob?.cancel(); lookupJob?.cancel(); ipaJob?.cancel()
        speech?.stop()
    }

    private fun key(u: StudyUnit) = "${_state.value.chapterIndex}:${u.blockIndex}:${u.start}"

    private fun requestFor(u: StudyUnit) = TranslationRequest(
        kind = SelectionKind.Sentence,
        language = opened?.language ?: Language.EN_GB, text = u.text,
        bookId = opened?.book?.id, chapterIndex = _state.value.chapterIndex,
    )

    private fun engineAvailable(): Boolean = translator?.status?.value.let { it != null && it !is EngineStatus.NoModel && it !is EngineStatus.Unsupported }

    /** Traduz a unidade atual (cache primeiro) e, ao terminar, pré-traduz a seguinte. */
    private fun translateCurrent() {
        if (!autoTranslate()) return
        val s = _state.value
        val u = s.unit ?: return
        done[key(u)]?.let { _state.update { st -> st.copy(translation = TranslationUi.Ready(it, fromCache = true)) }; prefetch(s.index + 1); return }
        val t = translator
        if (t == null || !engineAvailable()) {
            _state.update {
                it.copy(translation = (t?.status?.value as? EngineStatus.Unsupported)?.let { e -> TranslationUi.Failed(e.reason) } ?: TranslationUi.NoModel)
            }
            return
        }
        _state.update { it.copy(translation = TranslationUi.Working) }
        val k = key(u)
        unitJob?.cancel()
        unitJob = viewModelScope.launch {
            t.translate(requestFor(u)).collect { ev ->
                val ui = when (ev) {
                    TranslationEvent.Started -> if (t.status.value is EngineStatus.Loading || t.status.value is EngineStatus.Idle) TranslationUi.LoadingModel else TranslationUi.Working
                    is TranslationEvent.Partial -> TranslationUi.Streaming(ev.text)
                    is TranslationEvent.Done -> { done[k] = ev.text; TranslationUi.Ready(ev.text, ev.fromCache) }
                    is TranslationEvent.Failed -> TranslationUi.Failed(ev.message)
                }
                _state.update { st -> if (st.unit?.let(::key) == k) st.copy(translation = ui) else st }
                if (ev is TranslationEvent.Done) prefetch(_state.value.index + 1)
            }
        }
    }

    private fun prefetch(i: Int) {
        val u = _state.value.units.getOrNull(i) ?: return
        val t = translator ?: return
        if (!autoTranslate() || !engineAvailable() || done.containsKey(key(u)) || _state.value.lookup != null) return
        val k = key(u)
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            t.translate(requestFor(u)).collect { ev -> if (ev is TranslationEvent.Done) done[k] = ev.text }
        }
    }

    /** Botão de traduzir sob a frase: liga ou desliga a tradução automática (vale para as próximas unidades também). */
    fun toggleTranslation() {
        val on = !autoTranslate()
        if (on) unitHadTranslation = true
        _state.update { it.copy(translationVisible = on) }
        viewModelScope.launch { prefsRepo.update { setAutoTranslateUnits(on) } }
    }

    // ------------------------------------------------------------------ voz

    fun voiceAvailability(): VoiceAvailability = speech?.availability(opened?.language ?: Language.EN_GB) ?: VoiceAvailability.Unavailable

    private fun unitSpeechId() = "unit:" + (_state.value.unit?.let(::key) ?: "")

    fun isUnitSpeaking(id: String?) = id != null && id == unitSpeechId()

    /** Toca (ou repete) a unidade inteira; tocar enquanto fala interrompe. */
    fun speakUnit() {
        val u = _state.value.unit ?: return
        if (neuralPlaying.value) { audio?.player?.stop(); return }
        val id = unitSpeechId()
        if (speaking.value == id) { speech?.stop(); return }
        viewModelScope.launch {
            val seg = neuralSegment(u)
            if (seg != null) {
                speech?.stop()
                audio!!.player.play(seg.audioId, seg.file, startMs = seg.fromMs, speed = 1f, endMs = seg.toMs)
            } else if (speech != null) say(u.text, id)
        }
    }

    /** Trecho do áudio neural do capítulo que corresponde a esta frase, segundo a linha do tempo gravada na geração. */
    data class NeuralSegment(val audioId: Long, val file: java.io.File, val fromMs: Long, val toMs: Long)

    suspend fun neuralSegment(u: StudyUnit): NeuralSegment? {
        val a = audio ?: return null
        val row = a.store.find(bookId, _state.value.chapterIndex, app.virgil.engine.audio.AudioEngine.Neural) ?: return null
        val file = a.store.file(row)
        if (!file.isFile) return null
        val timeline = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.virgil.engine.tts.ChapterAudioGenerator.readTimeline(file) } ?: return null
        val cues = timeline.cues.filter { it.block == u.blockIndex && it.start < u.end && it.end > u.start }
        if (cues.isEmpty()) return null
        return NeuralSegment(row.id, file, cues.minOf { it.fromMs }, cues.maxOf { it.toMs })
    }

    private fun say(text: String, id: String) {
        val language = opened?.language ?: Language.EN_GB
        val sp = prefs.value?.speech
        speech?.speak(text, language, rate = sp?.rate ?: 0.9f, voiceId = sp?.voices?.get(language.iso639), id = id)
    }

    fun setRate(rate: Float) = viewModelScope.launch { prefsRepo.update { setSpeechRate(rate) } }

    // ------------------------------------------------------------------ palavra

    /** Toque numa palavra da unidade (offset no texto da unidade). Toque na mesma palavra fecha o cartão. */
    fun tapWord(offset: Int) {
        val s = _state.value
        val u = s.unit ?: return
        val w = segmenter.wordAt(u.text, offset) ?: run { closeLookup(); return }
        val sel = TextSelection(s.index, w.first, w.last + 1, SelectionKind.Word)
        if (s.lookup?.selection == sel) { closeLookup(); return }
        val term = u.text.substring(w.first, w.last + 1)
        reading.touch(term, segmenter)
        val context = u.text
        val speechId = "word:${s.index}:${w.first}"
        val showIpa = ipa != null && prefs.value?.speech?.showIpa != false
        prefetchJob?.cancel()
        lookupJob?.cancel(); ipaJob?.cancel(); dictJob?.cancel()
        marker.begin(
            sel, term, opened?.language ?: Language.EN_GB, prefs.value?.autoSaveLookups == true,
            create = { createEntry(sel, term, context, null) },
            onSaved = { saved -> _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(saved = saved) ?: st.lookup) } },
            readWord = { vocabulary.onTapReadWord(term, opened?.language ?: Language.EN_GB, opened?.book?.id, s.chapterIndex, keep = prefs.value?.autoSaveLookups == true) },
        )
        val initial = if (engineAvailable()) TranslationUi.Working else TranslationUi.NoModel
        _state.update { it.copy(lookup = LookupUi(sel, term, context, initial, saved = false, ipa = if (showIpa) IpaUi.Loading else IpaUi.Missing, speechId = speechId)) }
        if (prefs.value?.speech?.autoPlay != false) say(term, speechId)
        if (showIpa) {
            val before = segmenter.words(u.text.substring(0, w.first)).takeLast(3).map { r -> u.text.substring(r.first, r.last + 1) }
            ipaJob = viewModelScope.launch {
                val p = runCatching { ipa?.lookup(opened?.language ?: Language.EN_GB, term, before) }.getOrNull()
                _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(ipa = p?.let { IpaUi.Found(it.ipa, it.note) } ?: IpaUi.Missing) ?: st.lookup) }
            }
        }
        dictJob?.cancel()
        val language = opened?.language ?: Language.EN_GB
        val source = WordTranslationSource.Ai   // sempre a IA, sem outro toque
        val available = engineAvailable()
        if (source != WordTranslationSource.Ai) {
            _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(translation = TranslationUi.Skipped) ?: st.lookup) }
        }
        val aiAtOnce = source == WordTranslationSource.Ai && available
        if (aiAtOnce) beginWordTranslation(sel, term, context, s.chapterIndex)
        if (dictionary?.hasDictionaryFor(language) == true) {
            dictJob = viewModelScope.launch {
                val hits = runCatching { dictionary.lookup(language, term) }.getOrDefault(emptyList())
                _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(dictionary = hits) ?: st.lookup) }
                if (_state.value.lookup?.selection != sel || aiAtOnce) return@launch
                when (source.plan(hits.isNotEmpty(), available)) {
                    WordPlan.UseDictionary -> {
                        _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(translation = TranslationUi.Skipped) ?: st.lookup) }
                        _state.value.lookup?.takeIf { it.selection == sel }?.let { savedTranslation(it) }?.let { marker.fill(sel, it) }
                    }
                    WordPlan.RunAi -> beginWordTranslation(sel, term, context, s.chapterIndex)
                    WordPlan.Nothing -> Unit
                }
            }
        } else if (!aiAtOnce && source.plan(false, available) == WordPlan.RunAi) {
            beginWordTranslation(sel, term, context, s.chapterIndex)
        }
    }

    fun translateInContext() {
        val l = _state.value.lookup ?: return
        _state.update { st -> st.copy(lookup = st.lookup?.copy(translation = TranslationUi.Working)) }
        beginWordTranslation(l.selection, l.text, l.context, _state.value.chapterIndex)
    }

    fun openDictionaryEntry(dictionaryId: String, position: Long) {
        val sel = _state.value.lookup?.selection ?: return
        viewModelScope.launch {
            val hit = runCatching { dictionary?.entryAt(dictionaryId, position) }.getOrNull() ?: return@launch
            _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(dictionary = listOf(hit)) ?: st.lookup) }
        }
    }

    private fun beginWordTranslation(sel: TextSelection, term: String, context: String?, chapterIndex: Int) {
        val t = translator ?: return
        if (!engineAvailable()) {
            _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(translation = TranslationUi.NoModel) ?: st.lookup) }
            return
        }
        lookupJob?.cancel()
        lookupJob = viewModelScope.launch {
            t.translate(TranslationRequest(SelectionKind.Word, opened?.language ?: Language.EN_GB, term, context, opened?.book?.id, chapterIndex)).collect { ev ->
                val ui = when (ev) {
                    TranslationEvent.Started -> TranslationUi.Working
                    is TranslationEvent.Partial -> TranslationUi.Streaming(ev.text)
                    is TranslationEvent.Done -> TranslationUi.Ready(ev.text, ev.fromCache)
                    is TranslationEvent.Failed -> TranslationUi.Failed(ev.message)
                }
                _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(translation = ui) ?: st.lookup) }
                if (ev is TranslationEvent.Done) marker.fill(sel, ev.text)
            }
            // A consulta da palavra pode ter interrompido a tradução da unidade: retoma.
            if (_state.value.translation !is TranslationUi.Ready) translateCurrent()
        }
    }

    fun speakWord() {
        val l = _state.value.lookup ?: return
        if (speaking.value == l.speechId) { speech?.stop(); return }
        say(l.text, l.speechId)
    }

    fun closeLookup() {
        lookupJob?.cancel(); ipaJob?.cancel(); dictJob?.cancel()
        if (_state.value.lookup != null) speech?.stop()
        marker.reset()
        _state.update { it.copy(lookup = null) }
        if (_state.value.translation !is TranslationUi.Ready) translateCurrent()
    }

    /** Grava a palavra com a frase original e, quando já traduzida, a tradução da frase (modo frase). */
    private suspend fun createEntry(sel: TextSelection, term: String, context: String?, translation: String?): Long {
        val s = _state.value
        val u = s.unit
        val book = opened ?: error("livro não aberto")
        val block = u?.let { doc?.blocks?.getOrNull(it.blockIndex) }
        val sentenceTranslation = (s.translation as? TranslationUi.Ready)?.text
        return vocabulary.saveLookup(
            term = term, language = book.language ?: Language.EN_GB, kind = SelectionKind.Word,
            translation = translation, sentence = context, sentenceTranslation = sentenceTranslation,
            bookId = book.book.id, chapterIndex = s.chapterIndex, charOffset = (block?.start ?: 0) + (u?.start ?: 0) + sel.start,
        )
    }

    fun saveWord() {
        val l = _state.value.lookup ?: return
        val sel = l.selection
        viewModelScope.launch {
            marker.ensure(sel) { createEntry(sel, l.text, l.context, savedTranslation(l)) }
            _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == sel }?.copy(saved = true) ?: st.lookup) }
        }
    }

    /** Edita a marca da palavra aberta: "não sei o significado" ou "não sei a pronúncia". */
    fun markWord(kind: MarkKind) {
        val l = _state.value.lookup ?: return
        marker.mark(l.selection, kind, create = { createEntry(l.selection, l.text, l.context, savedTranslation(l)) }) {
            _state.update { st -> st.copy(lookup = st.lookup?.takeIf { it.selection == l.selection }?.copy(saved = true) ?: st.lookup) }
        }
    }

    /** "Já sei": tira o realce; a palavra continua no vocabulário como conhecida. */
    fun markKnown() {
        val l = _state.value.lookup ?: return
        marker.known(l.selection, then = ::closeLookup)
    }

    /** Posição alcançada (capítulo, offset), para o leitor tradicional continuar dali. */
    fun currentPosition(): Pair<Int, Int>? = position.value

    /** Saída do modo: entrega a posição ao leitor tradicional (que rola até ela) e a grava. */
    fun leave() {
        stopAll()
        val p = position.value ?: return
        StudyHandoff.position.value = StudyHandoff.Position(bookId, p.first, p.second)
        val b = opened ?: return
        viewModelScope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { store.savePosition(b, p.first, p.second) } }
    }

    override fun onCleared() { stopAll() }
}

/** Repasse da posição do modo de estudo para o leitor tradicional (mesmo processo, mesma tela de origem). */
object StudyHandoff {
    /** [visit] = o leitor foi ver uma passagem (caderno, vocabulário): o ponto em que ele estava lendo fica guardado para voltar. */
    data class Position(val bookId: Long, val chapterIndex: Int, val offset: Int, val visit: Boolean = false)
    val position = MutableStateFlow<Position?>(null)
}
