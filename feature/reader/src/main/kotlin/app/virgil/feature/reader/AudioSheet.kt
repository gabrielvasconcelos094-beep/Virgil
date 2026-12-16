package app.virgil.feature.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.database.entity.ChapterAudioEntity
import app.virgil.core.designsystem.component.PrimaryButton
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.core.model.Language
import app.virgil.engine.audio.AudioEngine
import app.virgil.engine.audio.AudioJob
import app.virgil.engine.audio.ChapterAudioPlayer
import app.virgil.engine.audio.ChapterAudioStore
import app.virgil.engine.audio.ChapterAudioWorker
import app.virgil.engine.audio.VoiceStore
import app.virgil.engine.speech.VoiceAvailability
import app.virgil.engine.tts.VoiceCatalog
import kotlinx.coroutines.launch
import java.util.Locale

/** O que o leitor precisa do módulo de áudio; nulo quando a tela é aberta sem ele (testes de tela). */
class ReaderAudio(
    val store: ChapterAudioStore,
    val player: ChapterAudioPlayer,
    val voices: VoiceStore,
    val onOpenModels: () -> Unit,
    /** Abre a tela de voz por idioma (Configurações → Voz e transcrição fonética). */
    val onOpenVoices: () -> Unit = {},
)

/** Áudios do sistema gerados antes do 1.0 não guardaram o nome da voz: "system", vazio ou "padrão do sistema". */
internal fun voiceNameUnknown(voiceId: String) = voiceId.isBlank() || voiceId == "system" || voiceId == "padrão do sistema"

private fun voiceLabel(engine: AudioEngine, voiceId: String) = when {
    engine == AudioEngine.Neural -> "voz neural (IA)"
    voiceNameUnknown(voiceId) -> "voz do sistema (nome não registrado)"
    else -> voiceId
}

private fun size(bytes: Long) = String.format(Locale.forLanguageTag("pt-BR"), "%.1f MB", bytes / 1e6)
private fun clock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

/**
 * Painel "Áudio" do leitor, em duas partes que não se misturam:
 * 1. leitura em voz alta pela voz do sistema, ao vivo (não cria arquivo);
 * 2. áudio do capítulo gerado e guardado no aparelho (voz do sistema ou voz neural opcional), que toca offline.
 */
@Composable
internal fun AudioSheet(
    audio: ReaderAudio?,
    bookId: Long,
    chapterIndex: Int,
    chapterTitle: String?,
    language: Language?,
    readingAloud: Boolean,
    availability: VoiceAvailability,
    hasSystemSpeech: Boolean,
    paged: Boolean,
    follow: Boolean,
    onFollow: (Boolean) -> Unit,
    onReadAloud: () -> Unit,
    onStopReadAloud: () -> Unit,
    onInstallVoice: () -> Unit,
    /** Voz neural é a escolhida para este idioma (Configurações). */
    preferNeural: Boolean = false,
    /** Nome real da voz do sistema que seria usada agora; serve para detectar áudios gerados com outra voz. */
    systemVoice: String? = null,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
        Text("Áudio", style = MaterialTheme.typography.titleLarge, color = Virgil.colors.textPrimary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm))

        // ---------------------------------------------------------------- 1. voz do sistema, ao vivo
        SectionLabel("Ler em voz alta — voz do sistema")
        Text(
            "Fala o capítulo agora, a partir do trecho que está na tela, com a voz do Android escolhida em Voz e transcrição fonética. " +
                "Não cria arquivo e não usa espaço; funciona sem internet quando a voz está instalada no aparelho.",
            style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            when {
                !hasSystemSpeech -> Text("A voz do sistema não está disponível nesta tela.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                availability == VoiceAvailability.MissingData -> {
                    Text("O aparelho ainda não tem a voz deste idioma.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
                    TonalButton("Instalar a voz do idioma", onClick = onInstallVoice)
                }
                availability == VoiceAvailability.NotSupported -> Text("O mecanismo de voz do aparelho não sabe falar este idioma.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
                availability == VoiceAvailability.Unavailable -> Text("O mecanismo de voz do Android ainda está iniciando ou não existe neste aparelho.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
                readingAloud -> PrimaryButton("Parar a leitura", onClick = onStopReadAloud)
                else -> PrimaryButton("Ouvir a partir daqui", onClick = onReadAloud)
            }
        }

        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md))

        // ---------------------------------------------------------------- 2. áudio gerado
        SectionLabel("Áudio gerado do capítulo")
        if (audio == null || language == null) {
            Text("A geração de áudio não está disponível nesta tela.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))
            return@Column
        }
        Text(
            "Cria um arquivo de áudio do capítulo inteiro (“${chapterTitle ?: "Capítulo ${chapterIndex + 1}"}”), guardado no aparelho. Depois de pronto, toca sem internet " +
                "e pode ser apagado sem perder o texto. A geração roda em segundo plano, com uma notificação, e continua se você sair do leitor.",
            style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val files by remember(bookId) { audio.store.forBook(bookId) }.collectAsStateWithLifecycle(initialValue = emptyList())
        val jobs by remember { ChapterAudioWorker.jobs(context) }.collectAsStateWithLifecycle(initialValue = emptyList())
        val voicesInstalled by audio.voices.installed.collectAsStateWithLifecycle()
        val playback by audio.player.state.collectAsStateWithLifecycle()
        var confirmDelete by remember { mutableStateOf<ChapterAudioEntity?>(null) }
        var pendingStart by remember { mutableStateOf<(() -> Unit)?>(null) }
        val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pendingStart?.invoke(); pendingStart = null }
        fun generate(engine: AudioEngine) {
            val start = { ChapterAudioWorker.start(context, bookId, chapterIndex, engine) }
            val needs = android.os.Build.VERSION.SDK_INT >= 33 &&
                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            if (needs) { pendingStart = start; notification.launch(android.Manifest.permission.POST_NOTIFICATIONS) } else start()
        }

        val neuralVoice = VoiceCatalog.forLanguage(language)
        val chosen = if (preferNeural && neuralVoice != null) AudioEngine.Neural else AudioEngine.System
        Row(Modifier.fillMaxWidth().padding(start = Spacing.screen, end = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Voz escolhida para ${language.displayNamePt.substringBefore(" (")}: " + if (chosen == AudioEngine.Neural) "neural (IA)" else "voz do sistema",
                style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = audio.onOpenVoices) { Text("Trocar") }
        }
        val ordered = AudioEngine.entries.sortedBy { if (it == chosen) 0 else 1 }
        ordered.forEach { engine ->
            val file = files.firstOrNull { it.chapterIndex == chapterIndex && it.engine == engine.id }
            val job = jobs.firstOrNull { it.bookId == bookId && it.chapter == chapterIndex && it.engine == engine }
            // A voz que não é a escolhida só aparece se já tem arquivo ou tarefa: nada some, mas a escolha única fica clara.
            if (engine != chosen && file == null && job == null) return@forEach
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm).border(1.dp, Virgil.colors.divider, VirgilShapes.medium).padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(engine.labelPt, style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
                Text(engine.hintPt, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                when {
                    job != null && job.running -> JobProgress(job) { ChapterAudioWorker.cancel(context, bookId, chapterIndex, engine) }
                    file != null -> {
                        val playingThis = playback.audioId == file.id
                        val older = engine != chosen || (engine == AudioEngine.System && systemVoice != null && !voiceNameUnknown(file.voiceId) && file.voiceId != systemVoice)
                        Text("Pronto · ${clock(file.durationMs)} · ${size(file.sizeBytes)} · toca sem internet", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.primary)
                        Text(
                            "Gerado com: ${voiceLabel(engine, file.voiceId)}" + if (older) " — não é a voz escolhida agora. O arquivo não muda; gere de novo para usar a voz atual." else "",
                            style = MaterialTheme.typography.bodySmall, color = if (older) Virgil.colors.textPrimary else Virgil.colors.textSecondary,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { if (playingThis) audio.player.toggle() else { onStopReadAloud(); audio.player.play(file.id, audio.store.file(file)) } }) {
                                Icon(if (playingThis && playback.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playingThis && playback.playing) "Pausar" else "Tocar")
                            }
                            if (playingThis) {
                                Slider(value = playback.positionMs.toFloat(), onValueChange = { audio.player.seekTo(it.toLong()) }, valueRange = 0f..playback.durationMs.coerceAtLeast(1).toFloat(), modifier = Modifier.weight(1f))
                                Text(clock(playback.positionMs), style = MaterialTheme.typography.labelSmall, color = Virgil.colors.textSecondary)
                            } else Text("", Modifier.weight(1f))
                            TextButton(onClick = { confirmDelete = file }) { Text("Apagar", color = Virgil.colors.error) }
                        }
                        if (playingThis) {
                            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { audio.player.skip(-15_000) }) { Text("−15 s") }
                                TextButton(onClick = { audio.player.skip(15_000) }) { Text("+15 s") }
                                TextButton(onClick = { audio.player.setSpeed(nextSpeed(playback.speed)) }) { Text("${speedLabel(playback.speed)}×") }
                            }
                            playback.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
                        }
                    }
                    engine == AudioEngine.Neural && neuralVoice == null ->
                        Text("Não existe voz neural livre para ${language.displayNamePt.substringBefore(" (")}. Use a voz do sistema.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textPrimary)
                    engine == AudioEngine.Neural && neuralVoice!!.id !in voicesInstalled -> {
                        Text("A voz de ${language.displayNamePt.substringBefore(" (")} ainda não foi baixada (${size(neuralVoice.totalBytes)}, licença CC-BY-NC: uso não comercial).", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textPrimary)
                        TonalButton("Baixar a voz em Modelos e armazenamento", onClick = audio.onOpenModels)
                    }
                    else -> {
                        job?.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error) }
                        TonalButton(if (job?.error != null) "Tentar de novo" else "Gerar áudio do capítulo", onClick = { generate(engine) })
                    }
                }
            }
        }

        // ---------------------------------------------------------------- acompanhar no texto
        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md))
        SwitchRow(
            "Acompanhar o áudio no texto",
            if (paged) "No modo Página o texto não acompanha o áudio; use o modo Rolagem." else "A tela rola até o parágrafo que está sendo falado, na leitura em voz alta e no áudio gerado.",
            follow && !paged,
        ) { if (!paged) onFollow(it) }

        confirmDelete?.let { f ->
            AlertDialog(
                onDismissRequest = { confirmDelete = null },
                title = { Text("Apagar este áudio?") },
                text = { Text("Libera ${size(f.sizeBytes)}. O capítulo e o livro não são afetados; você pode gerar o áudio de novo quando quiser.") },
                confirmButton = { TextButton(onClick = {
                    confirmDelete = null
                    if (playback.audioId == f.id) audio.player.stop()
                    scope.launch { audio.store.delete(f.id) }
                }) { Text("Apagar", color = Virgil.colors.error) } },
                dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
            )
        }
    }
}

@Composable
private fun JobProgress(job: AudioJob, onCancel: () -> Unit) {
    val queued = job.state == androidx.work.WorkInfo.State.ENQUEUED
    Text(
        if (queued || job.total == 0) "Na fila…" else "Gerando: trecho ${job.done} de ${job.total}",
        style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textPrimary,
    )
    if (job.total > 0) LinearProgressIndicator(progress = { job.done.toFloat() / job.total }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Virgil.colors.primary, trackColor = Virgil.colors.divider, drawStopIndicator = {})
    else LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Virgil.colors.primary, trackColor = Virgil.colors.divider)
    TextButton(onClick = onCancel) { Text("Cancelar (o que já foi gerado é aproveitado depois)") }
}

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f)
private fun nextSpeed(cur: Float) = SPEEDS[(SPEEDS.indexOfFirst { it >= cur - 0.01f }.let { if (it < 0) 0 else it } + 1) % SPEEDS.size]
private fun speedLabel(s: Float) = if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString().replace('.', ',')
