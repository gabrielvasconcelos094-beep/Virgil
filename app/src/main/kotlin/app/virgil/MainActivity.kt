package app.virgil

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.designsystem.theme.VirgilTheme
import app.virgil.core.model.ThemeMode
import app.virgil.ui.VirgilApp
import app.virgil.widget.VocabularyWidget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Palavra a abrir no vocabulário (toque no widget). */
    private val pendingEntry = MutableStateFlow<Long?>(null)

    /** Livro recebido de outro app, já importado e pronto para abrir. */
    private val pendingBook = MutableStateFlow<Long?>(null)

    /** Quantas vezes outro app mandou arquivos: a cada uma o app vai à biblioteca, onde aparecem o andamento e um eventual erro. */
    private val received = MutableStateFlow(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readEntry(intent)
        readBooks(intent)
    }

    /**
     * EPUB aberto ou compartilhado de outro app. A cópia é feita agora, enquanto a permissão de leitura vale. Um livro só é aberto
     * assim que termina de importar; vários ficam na biblioteca. Só endereços content:, que é como um app entrega um arquivo a outro.
     */
    private fun readBooks(intent: Intent?) {
        val uris = SharedBooks.from(intent)
        if (uris.isEmpty()) return
        received.value++
        val container = (application as VirgilApplication).container
        container.appScope.launch {
            if (uris.size == 1) container.imports.importAndWait(uris.single())?.let { pendingBook.value = it }
            else uris.forEach { container.imports.start(it) }
        }
    }

    private fun readEntry(intent: Intent?) {
        intent?.getLongExtra(VocabularyWidget.EXTRA_ENTRY, -1L)?.takeIf { it > 0 }?.let { pendingEntry.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) { readEntry(intent); readBooks(intent) }
        val container = (application as VirgilApplication).container
        setContent {
            val prefs by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
            val mode = prefs?.theme ?: ThemeMode.System
            val dark = mode.isDark(isSystemInDarkTheme())
            // Barras do sistema transparentes, com ícones claros/escuros conforme o tema do app (não o do sistema).
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                )
                onDispose {}
            }
            val entry by pendingEntry.collectAsStateWithLifecycle()
            val book by pendingBook.collectAsStateWithLifecycle()
            val arrivals by received.collectAsStateWithLifecycle()
            VirgilTheme(mode) {
                VirgilApp(container, openEntryId = entry, onEntryOpened = { pendingEntry.value = null }, arrivals = arrivals, openBookId = book, onBookOpened = { pendingBook.value = null })
            }
        }
    }
}
