package app.virgil

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.virgil.core.data.NotebookEntry
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.ReviewRepository
import app.virgil.core.data.VocabularyRepository
import app.virgil.core.database.VirgilDatabase
import app.virgil.core.datastore.PreferencesStore
import app.virgil.core.designsystem.theme.VirgilTheme
import app.virgil.core.model.HighlightColor
import app.virgil.core.model.Language
import app.virgil.core.model.Pronouncer
import app.virgil.core.model.ReviewMode
import app.virgil.core.model.SelectionKind
import app.virgil.core.model.ThemeMode
import app.virgil.feature.library.NotebookScreen
import app.virgil.feature.review.ReviewRoute
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Revisão (lacuna, som, desfazer), caderno e livros recebidos de outros apps. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class StudyFeaturesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: VirgilDatabase
    private val prefs get() = PreferencesRepository(PreferencesStore(ctx))
    private var dark by mutableStateOf(false)

    @Before fun setUp() = runBlocking {
        prefs.update { setReviewMode(ReviewMode.Word); setNewWordsPerDay(15) }
        db = Room.inMemoryDatabaseBuilder(ctx, VirgilDatabase::class.java).allowMainThreadQueries().build()
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        VirgilTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() } }
    }
    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(text: String) = compose.waitUntil(10_000) { has(text) }
    private fun shot(name: String) { compose.waitForIdle(); captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    private class FakePronouncer : Pronouncer {
        val said = ArrayList<String>()
        override fun available(language: Language) = language == Language.EN_GB
        override fun speak(text: String, language: Language) { said += text }
        override fun stop() {}
    }

    private fun word(term: String, translation: String, sentence: String) = runBlocking {
        VocabularyRepository(db).saveLookup(term, Language.EN_GB, SelectionKind.Word, translation, sentence, null, null, 0, 0)
    }

    @Test fun revisaoComLacunaSomEDesfazer() {
        word("art", "arte", "The party was a work of art.")
        word("hush", "silêncio", "A hush fell over the room.")
        val voice = FakePronouncer()
        show { ReviewRoute(ReviewRepository(db), prefs, voice) }
        waitText("Começar revisão")
        compose.onNodeWithText("Completar a frase").performClick()
        waitText("com uma lacuna")
        shot("revisao-inicio")
        compose.onNodeWithText("Começar revisão").performClick()
        waitText("Mostrar palavra")
        // a frente mostra a tradução e a frase com a lacuna no lugar certo; a palavra e o botão de ouvir não aparecem
        assertThat(has("arte")).isTrue()
        assertThat(has("The party was a work of \u2009________\u2009.")).isTrue()
        assertThat(compose.onAllNodesWithContentDescription("Ouvir art").fetchSemanticsNodes()).isEmpty()
        shot("revisao-lacuna")
        compose.onNodeWithText("Mostrar palavra").performClick()
        waitText("The party was a work of art.")
        compose.onNodeWithContentDescription("Ouvir art").performClick()
        assertThat(voice.said).containsExactly("art")
        shot("revisao-lacuna-resposta")
        assertThat(compose.onAllNodesWithContentDescription("Desfazer a última resposta").fetchSemanticsNodes()).isEmpty()
        compose.onNodeWithText("Fácil").performClick()
        waitText("2 de 2")
        assertThat(runBlocking { db.reviews().observeReviewCount().first() }).isEqualTo(1)
        compose.onNodeWithContentDescription("Desfazer a última resposta").performClick()
        waitText("1 de 2")
        waitText("The party was a work of art.")
        assertThat(runBlocking { db.reviews().observeReviewCount().first() }).isEqualTo(0)
    }

    @Test fun caderno() {
        val entries = listOf(
            NotebookEntry(1, 1, "The Lamplighter", "Test Author", 0, "The Harbour", 20, "He carried a lantern, a ladder and a slender hope of supper.", "slender hope: esperança magra", HighlightColor.Blue, 0),
            NotebookEntry(2, 1, "The Lamplighter", "Test Author", 1, "The Road", 90, "The evening came down over it slowly, as it always had.", null, HighlightColor.Rose, 0),
            NotebookEntry(3, 2, "La maison grise", "Autrice d’essai", 4, null, 12, "Il ne restait qu’une lampe, posée près de la fenêtre.", "restait que = só restava", HighlightColor.Lilac, 0),
        )
        var opened: Triple<Long, Int, Int>? = null
        var exported = 0
        show { NotebookScreen(entries, null, {}, { b, c, o -> opened = Triple(b, c, o) }, { exported = it.size }) }
        shot("caderno-claro"); dark = true; shot("caderno-escuro")
        compose.onNodeWithText("Il ne restait", substring = true).performClick()
        assertThat(opened).isEqualTo(Triple(2L, 4, 12))
        compose.onNodeWithText("Com nota").performClick()
        compose.waitForIdle()
        assertThat(has("The evening came down")).isFalse()
        compose.onNodeWithContentDescription("Salvar o caderno em um arquivo de texto").performClick()
        assertThat(exported).isEqualTo(2)
    }

    @Test fun soArquivosEntreguesPorOutroAppSaoAceitos() {
        val a = Uri.parse("content://a/1"); val b = Uri.parse("content://a/2")
        assertThat(SharedBooks.from(Intent(Intent.ACTION_VIEW, a))).containsExactly(a)
        assertThat(SharedBooks.from(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, a))).containsExactly(a)
        assertThat(SharedBooks.from(Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a, b, a)))).containsExactly(a, b)
        // um endereço file: poderia apontar para os arquivos privados do próprio Virgil
        assertThat(SharedBooks.from(Intent(Intent.ACTION_VIEW, Uri.parse("file:///data/data/app.virgil/databases/virgil.db")))).isEmpty()
        assertThat(SharedBooks.from(Intent(Intent.ACTION_MAIN))).isEmpty()
        assertThat(SharedBooks.from(null)).isEmpty()
    }

    @Test fun oSistemaOfereceOVirgilParaAbrirEPUB() {
        val pm = ctx.packageManager
        fun offered(i: Intent) = pm.queryIntentActivities(i, 0).any { it.activityInfo.name == MainActivity::class.java.name }
        assertThat(offered(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://a/1"), "application/epub+zip"))).isTrue()
        assertThat(offered(Intent(Intent.ACTION_SEND).setType("application/epub+zip"))).isTrue()
        assertThat(offered(Intent(Intent.ACTION_SEND).setType("text/plain"))).isFalse()
    }

    @Test fun nenhumClienteDeTelemetriaLigaComOApp() {
        // ONNX Runtime 1.29 registra um provedor que lê o identificador do aparelho e liga o envio de dados a cada abertura do app
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_PROVIDERS)
        val names = info.providers.orEmpty().map { it.name }
        assertThat(names).isNotEmpty()
        assertThat(names.filter { it.contains("telemetry", ignoreCase = true) || it.startsWith("ai.onnxruntime") }).isEmpty()
    }
}
