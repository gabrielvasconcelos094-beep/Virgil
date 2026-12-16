package app.virgil.feature.settings

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.designsystem.component.ChipRow
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.model.Language
import app.virgil.core.model.SpeechPreferences
import app.virgil.engine.speech.SpeechEngine
import app.virgil.engine.speech.VoiceAvailability
import kotlinx.coroutines.launch

/** Frases de teste curtas, na variante de cada idioma. */
private val Samples = mapOf(
    Language.EN_GB to "The rain had stopped, and the street was quiet again.",
    Language.FR to "La pluie avait cessé, et la rue était de nouveau calme.",
    Language.DE to "Der Regen hatte aufgehört, und die Straße war wieder still.",
    Language.IT to "La pioggia era cessata e la strada era di nuovo tranquilla.",
    Language.ES to "La lluvia había cesado y la calle volvía a estar tranquila.",
    Language.PT_BR to "A chuva tinha parado, e a rua estava quieta outra vez.",
)

internal val SpeechRates = listOf(0.6f to "Bem lenta", 0.75f to "Lenta", 0.9f to "Natural", 1.0f to "Normal", 1.2f to "Rápida")

@Composable
fun SpeechSettingsRoute(
    prefsRepo: PreferencesRepository, speech: SpeechEngine, onBack: () -> Unit,
    voices: app.virgil.engine.audio.VoiceStore? = null,
    samples: app.virgil.engine.audio.VoiceSamples? = null,
    player: app.virgil.engine.audio.ChapterAudioPlayer? = null,
    onOpenModels: () -> Unit = {},
) {
    val prefs by prefsRepo.preferences.collectAsStateWithLifecycle(initialValue = null)
    val ready by speech.ready.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val installed by (voices?.installed ?: kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>())).collectAsStateWithLifecycle()
    var generating by remember { mutableStateOf<Language?>(null) }
    var sampleError by remember { mutableStateOf<String?>(null) }
    val p = prefs?.speech ?: return
    SpeechSettingsScreen(
        prefs = p, ready = ready, speech = speech, onBack = onBack,
        onAutoPlay = { scope.launch { prefsRepo.update { setSpeechAutoPlay(it) } } },
        onShowIpa = { scope.launch { prefsRepo.update { setShowIpa(it) } } },
        onRate = { scope.launch { prefsRepo.update { setSpeechRate(it) } } },
        onVoice = { l, v -> scope.launch { prefsRepo.update { setVoice(l.iso639, v); setNeuralVoice(l.iso639, false) } } },
        neuralInstalled = installed,
        onNeural = { l -> scope.launch { prefsRepo.update { setNeuralVoice(l.iso639, true) } } },
        onNeuralSample = { l ->
            if (samples != null && player != null && generating == null) {
                speech.stop(); sampleError = null
                generating = l
                scope.launch {
                    val f = runCatching { samples.neural(l, Samples.getValue(l)) }.onFailure { sampleError = it.message ?: "Não foi possível gerar a amostra." }.getOrNull()
                    generating = null
                    if (f != null) player.play(Long.MIN_VALUE + l.ordinal, f) else if (sampleError == null) sampleError = "Não foi possível gerar a amostra."
                }
            }
        },
        neuralBusy = generating, neuralError = sampleError, onOpenModels = onOpenModels,
        onSample = { l, id -> player?.stop(); speech.speak(Samples.getValue(l), l, p.rate, id, id = "sample-${l.iso639}") },
        onInstall = {
            runCatching { context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .recoverCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
    )
}

@Composable
internal fun SpeechSettingsScreen(
    prefs: SpeechPreferences,
    ready: Boolean,
    speech: SpeechEngine,
    onBack: () -> Unit,
    onAutoPlay: (Boolean) -> Unit,
    onShowIpa: (Boolean) -> Unit,
    onRate: (Float) -> Unit,
    onVoice: (Language, String?) -> Unit,
    onInstall: () -> Unit,
    neuralInstalled: Set<String> = emptySet(),
    onNeural: (Language) -> Unit = {},
    onNeuralSample: (Language) -> Unit = {},
    neuralBusy: Language? = null,
    neuralError: String? = null,
    onOpenModels: () -> Unit = {},
    onSample: (Language, String?) -> Unit = { l, id -> speech.speak(Samples.getValue(l), l, prefs.rate, id, id = "sample-${l.iso639}") },
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xxl)) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Pronúncia", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }
        Text(
            "O Virgil usa o mecanismo de voz do Android, no idioma e na variante do livro (inglês britânico, espanhol da Espanha…). " +
                "As vozes que exigem internet só são usadas se você escolhê-las aqui.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )
        SwitchRow("Mostrar transcrição fonética (IPA)", "Do Wiktionary; palavras sem transcrição não mostram nenhuma", prefs.showIpa) { onShowIpa(it) }

        SectionLabel("Velocidade")
        ChipRow { SpeechRates.forEach { (r, label) -> QuietChip(label, kotlin.math.abs(prefs.rate - r) < 0.01f) { onRate(r) } } }

        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg))
        SectionLabel("Uma voz por idioma")
        Text(
            "A voz escolhida vale para a pronúncia das palavras, a leitura em voz alta e o áudio gerado do capítulo. " +
                "A voz neural (IA) vale para o áudio gerado; a pronúncia de palavras e a leitura ao vivo continuam na voz do sistema. " +
                "Trocar de voz não altera áudios já gerados.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        if (!ready) {
            Text(
                "O mecanismo de voz do aparelho ainda está iniciando ou não está instalado.",
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
                modifier = Modifier.padding(horizontal = Spacing.screen),
            )
        }
        neuralError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs)) }
        Language.entries.forEach { lang -> LanguageVoices(lang, prefs, ready, speech, onVoice, onInstall, neuralInstalled, onNeural, onNeuralSample, neuralBusy, onOpenModels, onSample) }
    }
}

@Composable
private fun LanguageVoices(
    lang: Language, prefs: SpeechPreferences, ready: Boolean, speech: SpeechEngine,
    onVoice: (Language, String?) -> Unit, onInstall: () -> Unit,
    neuralInstalled: Set<String>, onNeural: (Language) -> Unit, onNeuralSample: (Language) -> Unit, neuralBusy: Language?, onOpenModels: () -> Unit,
    onSample: (Language, String?) -> Unit,
) {
    val availability = remember(ready, lang) { speech.availability(lang) }
    val voices = remember(ready, lang) { speech.voices(lang).sortedWith(compareBy({ !it.offline }, { -it.quality }, { it.id })).take(6) }
    val chosen = prefs.voices[lang.iso639]
    val neuralVoice = app.virgil.engine.tts.VoiceCatalog.forLanguage(lang)
    val neuralOn = neuralVoice != null && lang.iso639 in prefs.neural
    Column(Modifier.padding(top = Spacing.md)) {
        Column(Modifier.padding(horizontal = Spacing.screen)) {
            Text(lang.displayNamePt, style = MaterialTheme.typography.titleSmall, color = Virgil.colors.textPrimary)
            if (availability != VoiceAvailability.Ready) Text(
                when (availability) {
                    VoiceAvailability.MissingData -> "Voz do sistema não instalada"
                    VoiceAvailability.NotSupported -> "Não oferecido pelo mecanismo de voz"
                    else -> "—"
                },
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error,
            )
        }
        if (availability == VoiceAvailability.MissingData || availability == VoiceAvailability.NotSupported) {
            TextButton(onClick = onInstall, modifier = Modifier.padding(horizontal = Spacing.xs)) { Text("Instalar voz do sistema") }
        }
        if (availability == VoiceAvailability.Ready) {
            VoiceRow("Automática", "A melhor voz do aparelho; sempre a mesma", !neuralOn && chosen == null, onSelect = { onVoice(lang, null) }, onListen = { onSample(lang, null) })
            voices.forEachIndexed { i, v ->
                VoiceRow(
                    "Voz ${i + 1}", v.label.substringAfter(" · ", "") + if (v.offline) "" else " · usa internet",
                    !neuralOn && chosen == v.id, onSelect = { onVoice(lang, v.id) }, onListen = { onSample(lang, v.id) },
                )
            }
        }
        if (neuralVoice != null) {
            val installed = neuralVoice.id in neuralInstalled
            if (installed) VoiceRow(
                "Voz neural (IA)", "Só para o áudio gerado do capítulo · funciona offline",
                neuralOn, onSelect = { onNeural(lang) }, onListen = { onNeuralSample(lang) }, listenLabel = if (neuralBusy == lang) "Gerando…" else "Ouvir", listenEnabled = neuralBusy == null,
            ) else Row(Modifier.padding(start = Spacing.screen, end = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("Voz neural (IA): não baixada", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenModels) { Text("Baixar") }
            }
        } else if (lang == Language.IT) {
            Text("Não existe voz neural livre para italiano; vale a voz do sistema.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs))
        }
    }
}

/** Uma voz candidata: marcador de escolha, nome, detalhe curto e "Ouvir" (a mesma frase para todas). */
@Composable
private fun VoiceRow(
    title: String, detail: String, selected: Boolean, onSelect: () -> Unit, onListen: () -> Unit,
    listenLabel: String = "Ouvir", listenEnabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onSelect).padding(start = Spacing.screen - 12.dp, end = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp), colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = Virgil.colors.primary))
        Column(Modifier.weight(1f).padding(vertical = Spacing.xs)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        }
        TextButton(onClick = onListen, enabled = listenEnabled) { Text(listenLabel) }
    }
}
