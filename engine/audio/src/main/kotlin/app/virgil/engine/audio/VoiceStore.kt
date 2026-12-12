package app.virgil.engine.audio

import app.virgil.core.model.Language
import app.virgil.core.modelpack.ImportResult
import app.virgil.core.modelpack.Inspection
import app.virgil.core.modelpack.PackKind
import app.virgil.core.modelpack.Reason
import app.virgil.core.modelpack.PackManifest
import app.virgil.core.modelpack.PackSink
import app.virgil.core.modelpack.PackSource
import app.virgil.core.modelpack.PackTransfer
import app.virgil.engine.tts.MmsSynthesizer
import app.virgil.engine.tts.VoiceCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Vozes neurais instaladas (files/voices/<id>/). Uma voz só conta como instalada com todos os arquivos no tamanho
 * do catálogo e o marcador `.instalado` (gravado depois de conferir o SHA-256 de cada arquivo, no download ou na importação).
 */
class VoiceStore(val root: File) {
    companion object {
        private val shared = java.util.concurrent.ConcurrentHashMap<String, VoiceStore>()

        /**
         * Instância única por pasta no processo: o app, o download em segundo plano e a geração de áudio precisam ver o mesmo
         * estado, senão uma voz recém-baixada não apareceria como instalada na interface até reiniciar.
         */
        fun of(root: File): VoiceStore = shared.getOrPut(root.absolutePath) { VoiceStore(root) }

        const val MARKER = ".instalado"
    }

    private val _installed = MutableStateFlow(scan())
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    fun dirOf(id: String) = File(root, id)

    private fun isInstalled(m: PackManifest): Boolean {
        val dir = dirOf(m.id)
        val marker = File(dir, MARKER)
        return marker.isFile && marker.readText() == m.version && m.files.all { File(dir, it.path).let { f -> f.isFile && f.length() == it.sizeBytes } }
    }

    private fun scan(): Set<String> = VoiceCatalog.all.filter(::isInstalled).map { it.id }.toSet()
    fun refresh() { _installed.value = scan() }

    fun isInstalled(language: Language): Boolean = VoiceCatalog.forLanguage(language)?.id in _installed.value

    fun markInstalled(m: PackManifest) { File(dirOf(m.id), MARKER).writeText(m.version); refresh() }

    fun delete(id: String): Long {
        val dir = dirOf(id)
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        dir.deleteRecursively()
        refresh()
        return size
    }

    fun sizeOnDisk(id: String): Long = dirOf(id).walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.sumOf { it.length() }

    fun synthesizer(language: Language): MmsSynthesizer? =
        VoiceCatalog.forLanguage(language)?.takeIf { isInstalled(it) }?.let { MmsSynthesizer(dirOf(it.id), language, threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)) }

    fun export(id: String, sink: PackSink, onBytes: (Long, Long) -> Unit = { _, _ -> }): ImportResult {
        val m = VoiceCatalog.find(id) ?: return ImportResult.Rejected(Reason.UnknownModel, "Voz desconhecida.")
        if (!isInstalled(m)) return ImportResult.Rejected(Reason.MissingFile, "A voz não está instalada.")
        return PackTransfer.export(m, { File(dirOf(id), it.path) }, sink, onBytes)
    }

    fun import(source: PackSource, freeBytes: Long, onBytes: (Long, Long) -> Unit = { _, _ -> }): ImportResult {
        val ok = when (val i = PackTransfer.inspect(source, VoiceCatalog)) {
            is Inspection.Bad -> return i.rejected
            is Inspection.Ok -> i
        }
        if (ok.known.kind != PackKind.Voice) return ImportResult.Rejected(Reason.UnknownModel, "Esse pacote não é uma voz.")
        val r = PackTransfer.import(source, VoiceCatalog, dirOf(ok.known.id), freeBytes, onBytes)
        if (r is ImportResult.Imported) markInstalled(r.manifest)
        return r
    }

}
