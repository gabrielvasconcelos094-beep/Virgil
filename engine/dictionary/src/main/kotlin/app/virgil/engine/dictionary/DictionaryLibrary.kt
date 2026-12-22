package app.virgil.engine.dictionary

import app.virgil.core.model.Language
import app.virgil.engine.dictionary.mobi.MobiDictionaryReader
import app.virgil.engine.dictionary.epub.EpubDictionaryReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Gerencia os dicionários importados (um arquivo SQLite por dicionário em [root]) e responde às consultas.
 * Nada aqui é simulado: sem dicionário importado, [lookup] devolve lista vazia.
 */
class DictionaryLibrary(private val root: File, private val cacheDir: File) : DictionarySource {
    private val _dictionaries = MutableStateFlow<List<DictionaryMeta>>(emptyList())
    val dictionaries: StateFlow<List<DictionaryMeta>> = _dictionaries.asStateFlow()
    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _import.asStateFlow()

    private val lock = Any()
    private val open = LinkedHashMap<String, DictionaryStore>()

    init {
        root.mkdirs()
        // Restos de uma importação interrompida (processo encerrado): só no início, nunca durante uma importação.
        // Vão junto os diários do SQLite que ficaram sem o seu dicionário (até a 1.4, remover um dicionário os deixava para trás).
        root.listFiles { f ->
            f.name.endsWith(".part") || f.name.endsWith(".part-journal") || (f.name.endsWith(".db-journal") && !File(root, f.name.removeSuffix("-journal")).exists())
        }?.forEach { it.delete() }
        File(cacheDir, "dictionary-import").listFiles()?.forEach { it.delete() }
        refresh()
    }

    /** Relê a pasta de dicionários. */
    fun refresh() {
        val list = root.listFiles { f -> f.name.endsWith(".db") }.orEmpty().mapNotNull { f ->
            runCatching { store(f.nameWithoutExtension).readMeta() }.getOrNull()
        }.sortedBy { it.importedAt }
        _dictionaries.value = list
    }

    private fun store(id: String): DictionaryStore = synchronized(lock) {
        open.getOrPut(id) { DictionaryStore.open(File(root, "$id.db")) }
    }

    fun clearImportResult() { if (_import.value !is ImportState.Running) _import.value = ImportState.Idle }

    // ------------------------------------------------------------------ importação

    /** Importa um dicionário Kindle. [open] abre o arquivo escolhido pelo usuário (leitura única). */
    suspend fun import(displayName: String, open: () -> InputStream?) {
        if (_import.value is ImportState.Running) return
        val name = displayName.substringBeforeLast('.').ifBlank { "dicionário" }
        _import.value = ImportState.Running(name, ImportState.Stage.Copying, 0f)
        val id = "d" + System.currentTimeMillis().toString(36)
        val tmpDir = File(cacheDir, "dictionary-import").apply { mkdirs() }
        val source = File(tmpDir, "$id.mobi")
        val part = File(root, "$id.part")
        var writer: DictionaryStore.Writer? = null
        try {
            withContext(Dispatchers.IO) {
                val input = open() ?: throw DictionaryFormatException("Não foi possível abrir o arquivo escolhido.")
                input.use { src -> source.outputStream().buffered(1 shl 16).use { src.copyTo(it) } }
                val epub = EpubDictionaryReader.looksLikeEpub(source)     // pelos primeiros bytes, não pela extensão
                val info = if (epub) EpubDictionaryReader.inspect(source) else MobiDictionaryReader.inspect(source)
                _import.value = ImportState.Running(name, ImportState.Stage.Reading, 0f)
                val w = DictionaryStore.create(part).also { writer = it }
                var lastReport = 0L
                val progress = { p: Float ->
                    val now = System.nanoTime()
                    if (now - lastReport > 100_000_000L) { lastReport = now; _import.value = ImportState.Running(name, ImportState.Stage.Reading, p) }
                }
                val total = if (epub) EpubDictionaryReader.read(source, progress, w) else MobiDictionaryReader.read(source, tmpDir, progress, w)
                if (total == 0) throw DictionaryFormatException("Nenhum verbete foi encontrado neste dicionário.")
                _import.value = ImportState.Running(name, ImportState.Stage.Saving, 1f)
                w.finish(info.title.take(120), info, System.currentTimeMillis())
                writer = null
                if (!part.renameTo(File(root, "$id.db"))) throw DictionaryFormatException("Não foi possível gravar o dicionário.")
            }
            refresh()
            _import.value = _dictionaries.value.firstOrNull { it.id == id }?.let { ImportState.Done(it) } ?: ImportState.Failed("Importação incompleta.")
        } catch (e: CancellationException) {
            writer?.abort(); part.delete(); _import.value = ImportState.Idle; throw e
        } catch (e: DictionaryFormatException) {
            writer?.abort(); part.delete(); _import.value = ImportState.Failed(e.message ?: "Arquivo inválido.")
        } catch (e: Exception) {
            writer?.abort(); part.delete()
            _import.value = ImportState.Failed("Falha ao importar: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            source.delete()
        }
    }

    fun remove(id: String) {
        synchronized(lock) { open.remove(id)?.close() }
        android.database.sqlite.SQLiteDatabase.deleteDatabase(File(root, "$id.db"))   // leva junto o diário (.db-journal) que o SQLite deixa ao lado
        refresh()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        runCatching { store(id).setEnabled(enabled) }
        refresh()
    }

    // ------------------------------------------------------------------ consulta

    override fun hasDictionaryFor(language: Language): Boolean = _dictionaries.value.any { it.enabled && appliesTo(it, language) }

    private fun appliesTo(m: DictionaryMeta, language: Language) = m.sourceLanguage?.iso639 == language.iso639

    override suspend fun lookup(language: Language, term: String): List<DictionaryHit> = withContext(Dispatchers.IO) {
        val key = dictKey(term.trim().trim('.', ',', ';', ':', '!', '?', '"', '“', '”', '(', ')'))
        if (key.isEmpty() || key.length > 64) return@withContext emptyList()
        val out = ArrayList<DictionaryHit>()
        for (meta in _dictionaries.value) {
            if (!meta.enabled || !appliesTo(meta, language)) continue
            val s = runCatching { store(meta.id) }.getOrNull() ?: continue
            out += lookupIn(s, meta, key, term.trim(), language)
        }
        out
    }

    /** Preenche largura e altura dos marcadores de imagem; os que não existem no dicionário somem. */
    private fun withImageSizes(s: DictionaryStore, rt: RichText): RichText {
        val imgs = rt.images
        if (imgs.isEmpty()) return rt
        val sizes = s.imageSizes(imgs.mapNotNull { it.target?.toInt() }.distinct())
        val dropped = BooleanArray(rt.text.length)
        val spans = ArrayList<RichText.Span>()
        for (sp in rt.spans) {
            if (sp.style != RichText.Style.Image) { spans += sp; continue }
            val size = sizes[sp.target?.toInt()]
            if (size != null) spans += sp.copy(width = size.first, height = size.second) else dropped[sp.start] = true
        }
        if (dropped.none { it }) return rt.copy(spans = spans)
        // imagem ausente do banco: tira o marcador do texto e reposiciona os trechos
        val shift = IntArray(rt.text.length + 1)
        val sb = StringBuilder()
        for (i in rt.text.indices) { shift[i] = sb.length; if (!dropped[i]) sb.append(rt.text[i]) }
        shift[rt.text.length] = sb.length
        return RichText(sb.toString(), spans.map { it.copy(start = shift[it.start], end = shift[it.end]) }.filter { it.end > it.start })
    }

    private fun lookupIn(s: DictionaryStore, meta: DictionaryMeta, key: String, original: String, language: Language): List<DictionaryHit> {
        fun hit(r: EntryRow, lemma: String? = null, approx: Boolean = false) =
            DictionaryHit(meta.id, meta.title, r.headword, withImageSizes(s, EntryHtml.parse(r.html)), lemma, approx, translating = meta.sourceLanguageId != meta.targetLanguageId, targetKnown = meta.targetLanguageId != 0)
        // 1) verbete com a própria palavra (o mesmo caso de maiúsculas primeiro: "Turkey" antes de "turkey")
        val direct = s.byKey(key).sortedByDescending { it.headword == original }
        if (direct.isNotEmpty()) return direct.map { hit(it) }
        // 2) forma flexionada registrada pelo próprio dicionário
        val viaForm = s.byForm(key)
        if (viaForm.isNotEmpty()) return viaForm.map { hit(it, lemma = it.headword) }
        // 3) dedução aproximada da forma base (só inglês) — sempre sinalizada como aproximada
        if (language.iso639 == "en") {
            for (cand in EnglishStems.candidates(key)) {
                val rows = s.byKey(cand)
                if (rows.isNotEmpty()) return rows.map { hit(it, lemma = it.headword, approx = true) }
            }
        }
        return emptyList()
    }

    override suspend fun image(dictionaryId: String, imageId: Int): DictionaryImage? = withContext(Dispatchers.IO) {
        val d = runCatching { store(dictionaryId).image(imageId) }.getOrNull() ?: return@withContext null
        DictionaryImage(d.mime, d.width, d.height, d.data)
    }

    override suspend fun entryAt(dictionaryId: String, position: Long): DictionaryHit? = withContext(Dispatchers.IO) {
        val meta = _dictionaries.value.firstOrNull { it.id == dictionaryId } ?: return@withContext null
        val r = runCatching { store(dictionaryId).atPosition(position) }.getOrNull() ?: return@withContext null
        DictionaryHit(meta.id, meta.title, r.headword, withImageSizes(store(dictionaryId), EntryHtml.parse(r.html)), translating = meta.sourceLanguageId != meta.targetLanguageId, targetKnown = meta.targetLanguageId != 0)
    }

    fun close() = synchronized(lock) { open.values.forEach { it.close() }; open.clear() }
}

/** Candidatas a forma base em inglês quando o dicionário não lista a flexão (heurística, por isso "aproximada"). */
internal object EnglishStems {
    fun candidates(w: String): List<String> {
        val c = LinkedHashSet<String>()
        fun add(s: String) { if (s.length >= 2 && s != w) c += s }
        if (w.endsWith("'s") || w.endsWith("’s")) add(w.dropLast(2))
        if (w.endsWith("ies")) add(w.dropLast(3) + "y")
        if (w.endsWith("ves")) { add(w.dropLast(3) + "f"); add(w.dropLast(3) + "fe") }
        if (w.endsWith("es")) add(w.dropLast(2))
        if (w.endsWith("s") && !w.endsWith("ss")) add(w.dropLast(1))
        if (w.endsWith("ied")) add(w.dropLast(3) + "y")
        if (w.endsWith("ed")) { add(w.dropLast(2)); add(w.dropLast(1)); dedouble(w.dropLast(2))?.let(::add) }
        if (w.endsWith("ing")) { add(w.dropLast(3)); add(w.dropLast(3) + "e"); dedouble(w.dropLast(3))?.let(::add) }
        if (w.endsWith("ier")) add(w.dropLast(3) + "y")
        if (w.endsWith("er")) { add(w.dropLast(2)); add(w.dropLast(1)); dedouble(w.dropLast(2))?.let(::add) }
        if (w.endsWith("iest")) add(w.dropLast(4) + "y")
        if (w.endsWith("est")) { add(w.dropLast(3)); add(w.dropLast(2)); dedouble(w.dropLast(3))?.let(::add) }
        if (w.endsWith("ly")) add(w.dropLast(2))
        return c.toList()
    }

    private fun dedouble(s: String): String? = if (s.length >= 3 && s[s.length - 1] == s[s.length - 2]) s.dropLast(1) else null
}
