package app.virgil

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.work.Configuration

class VirgilApplication : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    /** WorkManager começa sob demanda, depois de [onCreate] (ver o manifesto). */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        // Antes de qualquer uso do ONNX Runtime: desliga a telemetria embutida na biblioteca nativa.
        runCatching { android.system.Os.setenv("ORT_DISABLE_TELEMETRY", "1", true) }
        // o processo de reinício só fecha e reabre o app: não abre banco nem agenda nada
        if (getProcessName().endsWith(RestartActivity.PROCESS_SUFFIX)) return
        // Restauração da cópia de segurança preparada pelo leitor: aplicada antes de qualquer coisa abrir o banco ou as preferências.
        runCatching { AppContainer.userDataBackup(this).applyPending() }
            .onFailure { android.util.Log.e("Virgil", "falha ao aplicar a restauração", it) }
        container = AppContainer(this)
        // Livros importados (ou analisados por versão antiga) recebem a estimativa de dificuldade em segundo plano.
        container.analysisScheduler.start()
        container.reconcileModels()
    }

    /** Sob pressão de memória, o modelo de tradução ocioso é liberado antes que o sistema mate o app. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::container.isInitialized) return
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            container.translatorIfCreated?.onTrimMemory(level)
        }
    }
}
