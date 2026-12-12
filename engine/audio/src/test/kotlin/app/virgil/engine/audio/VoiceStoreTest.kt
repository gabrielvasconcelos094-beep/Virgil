package app.virgil.engine.audio

import app.virgil.core.modelpack.DirectorySink
import app.virgil.core.modelpack.DirectorySource
import app.virgil.core.modelpack.ImportResult
import app.virgil.core.modelpack.sha256Hex
import app.virgil.engine.tts.VoiceCatalog
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `uma voz instalada por outra instancia aparece para quem observa (download em segundo plano)`() {
        val root = tmp.newFolder("voices")
        val ui = VoiceStore.of(root)
        val worker = VoiceStore.of(File(root.path))           // o worker pede o mesmo caminho
        assertThat(worker).isSameInstanceAs(ui)
        val m = VoiceCatalog.forLanguage(app.virgil.core.model.Language.FR)!!
        assertThat(ui.installed.value).isEmpty()
        // simula o fim do download: arquivos no tamanho do catálogo + marcador
        m.files.forEach { f -> File(ui.dirOf(m.id), f.path).also { it.parentFile.mkdirs() }.outputStream().use { o -> o.channel.truncate(0); o.channel.position(f.sizeBytes - 1); o.write(0) } }
        worker.markInstalled(m)
        assertThat(ui.installed.value).containsExactly(m.id)
        assertThat(ui.isInstalled(app.virgil.core.model.Language.FR)).isTrue()
        worker.delete(m.id)
        assertThat(ui.installed.value).isEmpty()
    }
}
