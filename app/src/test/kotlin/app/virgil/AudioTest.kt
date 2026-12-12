package app.virgil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.model.BookFormat
import app.virgil.core.model.Language
import app.virgil.core.modelpack.DirectorySink
import app.virgil.core.modelpack.DirectorySource
import app.virgil.engine.audio.AudioEngine
import app.virgil.engine.audio.AudioImport
import app.virgil.engine.audio.ChapterAudioStore
import app.virgil.engine.audio.ChapterAudioWorker
import app.virgil.engine.books.BookFiles
import app.virgil.engine.books.BookStore
import app.virgil.engine.books.importer.BookImporter
import app.virgil.engine.books.importer.ImportOutcome
import app.virgil.engine.books.importer.StagedFile
import app.virgil.engine.tts.ChapterAudioGenerator
import app.virgil.engine.tts.Pcm
import app.virgil.engine.tts.SentenceSynthesizer
import app.virgil.engine.tts.Wav
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Fluxo completo do áudio de capítulo na JVM, com voz sintética no lugar do motor (o motor real, o MediaPlayer e o
 * TextToSpeech só existem no aparelho): livro importado → worker gera o WAV → registro no banco → apagar o áudio não
 * mexe no texto → exportar/importar → apagar o livro limpa os arquivos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private lateinit var db: VirgilDatabase
    private lateinit var ctx: Context
    private lateinit var files: BookFiles
    private var bookId = 0L

    private class Tone(val rate: Int = 16_000) : SentenceSynthesizer {
        val spoken = mutableListOf<String>()
        override suspend fun synthesize(text: String): Pcm { spoken += text; return Pcm(rate, ShortArray(rate / 10 + text.length * rate / 200) { (it % 200 - 100).toShort() }) }
    }

    @Before fun setUp(): Unit = runBlocking {
        ctx = ApplicationProvider.getApplicationContext()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        db = VirgilDatabase.getInstance(ctx)
        files = BookFiles(File(ctx.filesDir, "books"))
        val epub = tmp.newFile("livre.epub").also(::writeEpub)
        val r = BookImporter(db, files, tmp.newFolder("stage")).import(StagedFile(epub, "livre.epub", "h-audio", BookFormat.EPUB))
        bookId = (r as ImportOutcome.Imported).bookId
        File(ctx.filesDir, "audio").deleteRecursively()
    }

    @After fun tearDown() { ChapterAudioWorker.synthesizerOverride = null; runBlocking { db.books().delete(bookId) } }

    private fun run(chapter: Int, engine: AudioEngine = AudioEngine.System): ListenableWorker.Result {
        val w = TestListenableWorkerBuilder<ChapterAudioWorker>(ctx, inputData = workDataOf(ChapterAudioWorker.KEY_BOOK to bookId, ChapterAudioWorker.KEY_CHAPTER to chapter, ChapterAudioWorker.KEY_ENGINE to engine.id)).build()
        return runBlocking { w.doWork() }
    }

    /** A frase do modo Frase é ouvida na voz neural já gerada: o app localiza o trecho do WAV pela linha do tempo. */
    @Test fun `modo frase localiza no audio neural o trecho exato da frase`() {
        ChapterAudioWorker.synthesizerOverride = { _, _, _ -> Tone() }
        run(0)
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val sys = runBlocking { store.find(bookId, 0, AudioEngine.System) }!!
        // sem áudio neural: nada a localizar (o modo Frase cai na voz do sistema)
        val bookStore = BookStore(db, files)
        val doc = runBlocking { bookStore.chapter(db.books().get(bookId)!!, db.books().chapters(bookId)[0]) }
        val block = doc.blocks.first { it.text.startsWith("Il était une fois") }
        val blockIdx = doc.blocks.indexOf(block)
        val tr = object : app.virgil.engine.translation.Translator {
            override val status = kotlinx.coroutines.flow.MutableStateFlow<app.virgil.engine.translation.EngineStatus>(app.virgil.engine.translation.EngineStatus.NoModel)
            override fun translate(request: app.virgil.engine.translation.TranslationRequest) = kotlinx.coroutines.flow.emptyFlow<app.virgil.engine.translation.TranslationEvent>()
            override fun release() {}
        }
        val audio = app.virgil.feature.reader.ReaderAudio(store, app.virgil.engine.audio.ChapterAudioPlayer(), app.virgil.engine.audio.VoiceStore(tmp.newFolder("v")), onOpenModels = {})
        val second = block.start + "Il était une fois un roi. ".length
        val vm = app.virgil.feature.reader.StudyViewModel(
            bookId, app.virgil.feature.reader.StudyMode.Sentence, 0, second, bookStore, app.virgil.core.data.VocabularyRepository(db),
            app.virgil.core.data.PreferencesRepository(app.virgil.core.datastore.PreferencesStore(ctx)), tr, null, null, null, audio,
        )
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.state.value.unit?.text != "Il avait trois fils.") {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            check(System.currentTimeMillis() < deadline) { "unidade não carregou: ${vm.state.value.unit?.text}" }
            Thread.sleep(10)
        }
        val unit = vm.state.value.unit!!
        assertThat(runBlocking { vm.neuralSegment(unit) }).isNull()

        // gera "neural": mesmo WAV e linha do tempo, registrados como motor neural
        val nf = store.fileFor(bookId, 0, AudioEngine.Neural).also { it.parentFile!!.mkdirs() }
        store.file(sys).copyTo(nf, overwrite = true)
        File(store.file(sys).path + ".timeline.json").copyTo(File(nf.path + ".timeline.json"), overwrite = true)
        runBlocking { store.register(bookId, 0, AudioEngine.Neural, "teste", "fr", nf, sys.durationMs) }

        val seg = runBlocking { vm.neuralSegment(unit) }!!
        val timeline = ChapterAudioGenerator.readTimeline(nf)!!
        val expected = timeline.cues.single { it.block == blockIdx && it.start >= unit.start && it.end <= unit.end }
        assertThat(seg.fromMs).isEqualTo(expected.fromMs)
        assertThat(seg.toMs).isEqualTo(expected.toMs)
        // e é um recorte próprio: não é o capítulo inteiro nem a primeira frase
        assertThat(seg.fromMs).isGreaterThan(0)
        assertThat(seg.toMs).isLessThan(sys.durationMs)
        assertThat(seg.file.path).isEqualTo(nf.path)
        vm.javaClass  // mantém o ViewModel vivo até aqui
    }

    @Test fun `gera o audio do capitulo inteiro, registra e apagar nao toca no texto`() {
        val tone = Tone()
        ChapterAudioWorker.synthesizerOverride = { _, _, lang -> assertThat(lang).isEqualTo(Language.FR); tone }
        val result = run(0)
        assertThat(result).isInstanceOf(ListenableWorker.Result.Success::class.java)
        // titulo + 3 frases do corpo, nessa ordem; imagem/separador não entram
        assertThat(tone.spoken).containsExactly("Chapitre premier", "Il était une fois un roi.", "Il avait trois fils.", "Le plus jeune était le plus brave.").inOrder()

        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val row = runBlocking { store.find(bookId, 0, AudioEngine.System) }!!
        val wav = store.file(row)
        assertThat(wav.isFile).isTrue()
        assertThat(Wav.info(wav).durationMs).isEqualTo(row.durationMs)
        assertThat(row.sizeBytes).isEqualTo(wav.length())
        assertThat(ChapterAudioGenerator.readTimeline(wav)!!.cues).hasSize(4)
        assertThat(File(wav.path + ".part").exists()).isFalse()
        // a biblioteca mostra o livro e o título do capítulo
        val lib = runBlocking { store.library.first() }
        assertThat(lib.single().chapterTitle).isEqualTo("Chapitre premier")
        assertThat(runBlocking { store.totalBytes.first() }).isEqualTo(wav.length())

        val before = runBlocking { BookStore(db, files).let { s -> val b = db.books().get(bookId)!!; s.chapter(b, db.books().chapters(bookId)[0]).blocks.map { it.text } } }
        val freed = runBlocking { store.delete(row.id) }
        assertThat(freed).isGreaterThan(0)
        assertThat(wav.exists()).isFalse()
        assertThat(File(wav.path + ".timeline.json").exists()).isFalse()
        assertThat(runBlocking { store.library.first() }).isEmpty()
        // texto, capítulos e livro intactos
        val after = runBlocking { BookStore(db, files).let { s -> val b = db.books().get(bookId)!!; s.chapter(b, db.books().chapters(bookId)[0]).blocks.map { it.text } } }
        assertThat(after).isEqualTo(before)
        assertThat(runBlocking { db.books().chapters(bookId) }).hasSize(2)
    }

    @Test fun `voz do sistema a 24 kHz gera WAV com a taxa real e registra a duracao certa`() {
        ChapterAudioWorker.synthesizerOverride = { _, _, _ -> Tone(rate = 24_000) }
        assertThat(run(0)).isInstanceOf(ListenableWorker.Result.Success::class.java)
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val row = runBlocking { store.find(bookId, 0, AudioEngine.System) }!!
        val info = Wav.info(store.file(row))
        assertThat(info.sampleRate).isEqualTo(24_000)
        assertThat(row.durationMs).isEqualTo(info.durationMs)
        assertThat(ChapterAudioGenerator.readTimeline(store.file(row))!!.sampleRate).isEqualTo(24_000)
    }

    @Test fun `depois de reinstalar com o banco restaurado e sem os arquivos, as linhas orfas somem e o texto fica`() {
        ChapterAudioWorker.synthesizerOverride = { _, _, _ -> Tone() }
        run(0); run(1)
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        assertThat(runBlocking { store.library.first() }).hasSize(2)
        File(ctx.filesDir, "audio").deleteRecursively()               // o backup do Android não traz os arquivos
        val removed = runBlocking { store.reconcile() }
        assertThat(removed).isEqualTo(2)
        assertThat(runBlocking { store.library.first() }).isEmpty()
        assertThat(runBlocking { store.totalBytes.first() }).isEqualTo(0)
        assertThat(runBlocking { db.books().chapters(bookId) }).hasSize(2)
        assertThat(runBlocking { store.reconcile() }).isEqualTo(0)     // idempotente
    }

    @Test fun `tela de audios lista o audio e apagar pela interface preserva o capitulo`() {
        ChapterAudioWorker.synthesizerOverride = { _, _, _ -> Tone() }
        run(0)
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val row = runBlocking { store.find(bookId, 0, AudioEngine.System) }!!
        val player = app.virgil.engine.audio.ChapterAudioPlayer()
        compose.setContent {
            app.virgil.core.designsystem.theme.VirgilTheme(app.virgil.core.model.ThemeMode.Light) {
                app.virgil.feature.settings.AudioLibraryRoute(store, player, db, onBack = {})
            }
        }
        compose.onNodeWithText("Chapitre premier").assertExists()
        compose.onNodeWithText("Conte de test").assertExists()
        compose.onNodeWithText("1 áudio", substring = true).assertExists()
        compose.onNodeWithText("Apagar áudio").performClick()
        compose.onNodeWithText("Apagar este áudio?").assertExists()
        compose.onNodeWithText("Apagar").performClick()
        compose.waitUntil(5_000) { runBlocking { store.library.first() }.isEmpty() }
        assertThat(store.file(row).exists()).isFalse()
        compose.onNodeWithText("Nenhum áudio gerado ainda", substring = true).assertExists()
        // o capítulo continua lá
        assertThat(runBlocking { db.books().chapters(bookId) }).hasSize(2)
    }

    @Test fun `tela de modelos separa instalados, disponiveis e exportar com vozes e aviso do italiano`() {
        val store = app.virgil.engine.translation.ModelStore(ctx, db)
        val voices = app.virgil.engine.audio.VoiceStore(tmp.newFolder("voz"))
        val audio = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val translator = object : app.virgil.engine.translation.Translator {
            override val status = kotlinx.coroutines.flow.MutableStateFlow<app.virgil.engine.translation.EngineStatus>(app.virgil.engine.translation.EngineStatus.NoModel)
            override fun translate(request: app.virgil.engine.translation.TranslationRequest) = kotlinx.coroutines.flow.emptyFlow<app.virgil.engine.translation.TranslationEvent>()
            override fun release() {}
        }
        compose.setContent {
            app.virgil.core.designsystem.theme.VirgilTheme(app.virgil.core.model.ThemeMode.Light) {
                app.virgil.feature.settings.ModelsRoute(store, translator, voices, audio, onOpenAudioLibrary = {}, onBack = {})
            }
        }
        compose.onNodeWithText("Modelos e armazenamento").assertExists()
        compose.onNodeWithText("Nada instalado ainda", substring = true).assertExists()
        compose.onNodeWithText("Disponíveis para baixar").assertExists()
        app.virgil.engine.translation.ModelCatalog.all.forEach { compose.onNodeWithText(it.displayName).performScrollTo().assertExists() }
        compose.onNodeWithText("Voz neural — Francês", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Italiano: não existe voz neural", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Exportar tudo para uma pasta").performScrollTo().assertIsNotEnabled()   // nada instalado
        compose.onNodeWithText("Restaurar de uma pasta").performScrollTo().assertIsEnabled()
        // baixar uma voz exige aceitar a licença (CC-BY-NC) antes: o botão abre o aviso e nada é baixado até aceitar
        compose.onAllNodesWithText("Baixar", substring = true).filter(androidx.compose.ui.test.hasText("MB", substring = true)).onFirst().performScrollTo()
        compose.onAllNodesWithText("Voz neural — Inglês", substring = true).onFirst().performScrollTo()
        compose.onAllNodesWithText("Baixar (", substring = true).filter(androidx.compose.ui.test.hasText("MB", substring = true)).onFirst().performClick()
        compose.onNodeWithText("Termos da", substring = true).assertExists()
        compose.onNodeWithText("Creative Commons CC-BY-NC 4.0", substring = true).assertExists()
        compose.onNodeWithText("Aceitar e baixar").assertExists()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Aceitar e baixar").assertDoesNotExist()
    }

    @Test fun `sem a voz neural instalada a geracao falha com orientacao clara`() {
        val r = run(0, AudioEngine.Neural)
        assertThat(r).isInstanceOf(ListenableWorker.Result.Failure::class.java)
        val msg = (r as ListenableWorker.Result.Failure).outputData.getString(ChapterAudioWorker.KEY_ERROR)
        assertThat(msg).contains("Baixe a voz neural")
    }

    @Test fun `exportar e importar o audio preserva os bytes e recusa arquivo corrompido ou livro ausente`() {
        ChapterAudioWorker.synthesizerOverride = { _, _, _ -> Tone() }
        run(1)
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val row = runBlocking { store.find(bookId, 1, AudioEngine.System) }!!
        val book = runBlocking { db.books().get(bookId)!! }
        val out = tmp.newFolder("export")
        val name = runBlocking { store.export(row.id, DirectorySink(out), book.contentHash, book.title, "Chapitre II") }.getOrThrow()
        assertThat(File(out, "$name.wav").length()).isEqualTo(row.sizeBytes)
        val original = store.file(row).readBytes()

        runBlocking { store.delete(row.id) }
        val imported = runBlocking { store.import(DirectorySource(out), { h -> db.books().findByHash(h)?.id }, { db.books().chapters(it).size }, freeBytes = 10_000_000_000) }
        assertThat((imported as AudioImport.Imported).count).isEqualTo(1)
        val back = runBlocking { store.find(bookId, 1, AudioEngine.System) }!!
        assertThat(store.file(back).readBytes().contentEquals(original)).isTrue()
        assertThat(back.durationMs).isEqualTo(row.durationMs)

        // corrompe um byte do WAV exportado: a importação recusa e não registra nada
        runBlocking { store.delete(back.id) }
        File(out, "$name.wav").also { f -> f.writeBytes(f.readBytes().also { it[500] = (it[500] + 1).toByte() }) }
        val bad = runBlocking { store.import(DirectorySource(out), { bookId }, { 2 }, 10_000_000_000) } as AudioImport.Imported
        assertThat(bad.count).isEqualTo(0)
        assertThat(bad.skipped.single()).contains("SHA-256")
        assertThat(runBlocking { store.find(bookId, 1, AudioEngine.System) }).isNull()

        // livro que não está na biblioteca
        val none = runBlocking { store.import(DirectorySource(out), { null }, { 0 }, 10_000_000_000) } as AudioImport.Imported
        assertThat(none.skipped.single()).contains("não está na biblioteca")
        assertThat(runBlocking { store.import(DirectorySource(tmp.newFolder("vazia")), { null }, { 0 }, 1) }).isInstanceOf(AudioImport.Rejected::class.java)
    }

    @Test fun `apagar o livro apaga os arquivos de audio`() {
        ChapterAudioWorker.synthesizerOverride = { _, _, _ -> Tone() }
        run(0)
        val store = ChapterAudioStore(db, File(ctx.filesDir, "audio"))
        val dir = File(ctx.filesDir, "audio/$bookId")
        assertThat(dir.listFiles()!!.isNotEmpty()).isTrue()
        runBlocking { BookStore(db, files).delete(bookId) }   // o mesmo caminho da biblioteca ao remover um livro
        assertThat(dir.exists()).isFalse()
        assertThat(runBlocking { store.library.first() }).isEmpty()
    }

    private fun writeEpub(file: File) {
        val entries = linkedMapOf(
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Conte de test</dc:title><dc:creator>Auteur</dc:creator><dc:language>fr</dc:language></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            "OEBPS/nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="c1.xhtml">Chapitre premier</a></li><li><a href="c2.xhtml">Chapitre II</a></li></ol></nav></body></html>""",
            "OEBPS/c1.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Chapitre premier</h2><p>Il était une fois un roi. Il avait trois fils.</p><hr/><p>Le plus jeune était le plus brave.</p></body></html>""",
            "OEBPS/c2.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Chapitre II</h2><p>Le lendemain, le roi appela son fils aîné. Il lui parla longtemps.</p></body></html>""",
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mime.size.toLong(); compressedSize = size; crc = CRC32().apply { update(mime) }.value })
            zip.write(mime); zip.closeEntry()
            entries.forEach { (n, c) -> zip.putNextEntry(ZipEntry(n)); zip.write(c.toByteArray()); zip.closeEntry() }
        }
    }
}
