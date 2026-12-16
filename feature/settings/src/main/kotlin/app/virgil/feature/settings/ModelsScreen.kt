package app.virgil.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.designsystem.component.PrimaryButton
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.TonalButton
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.core.model.Language
import app.virgil.core.modelpack.BackupConfig
import app.virgil.core.modelpack.Exportable
import app.virgil.core.modelpack.ImportResult
import app.virgil.core.modelpack.ModelBackup
import app.virgil.core.modelpack.PackManifest
import app.virgil.core.modelpack.PackTransfer
import app.virgil.core.modelpack.Reason
import app.virgil.engine.audio.SafBackupRoot
import app.virgil.engine.audio.SafFolder
import app.virgil.engine.audio.VoiceDownload
import app.virgil.engine.audio.VoiceDownloadWorker
import app.virgil.engine.audio.VoiceStore
import app.virgil.engine.audio.ChapterAudioStore
import app.virgil.engine.translation.DownloadProgress
import app.virgil.engine.translation.EngineStatus
import app.virgil.engine.translation.ModelCatalog
import app.virgil.engine.translation.ModelDownloadWorker
import app.virgil.engine.translation.ModelSpec
import app.virgil.engine.translation.ModelStore
import app.virgil.engine.translation.Translator
import app.virgil.engine.tts.VoiceCatalog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private fun mb(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.forLanguageTag("pt-BR"), "%.2f GB", bytes / 1_000_000_000.0)
    else -> String.format(Locale.forLanguageTag("pt-BR"), "%d MB", (bytes / 1_000_000.0).toLong().coerceAtLeast(if (bytes > 0) 1 else 0))
}

/** O que fazer com a pasta que o usuário escolher no seletor do sistema. */
private sealed interface FolderJob {
    data class ExportModel(val spec: ModelSpec) : FolderJob
    data class ExportVoice(val manifest: PackManifest) : FolderJob
    data object ExportAll : FolderJob
    data object Restore : FolderJob
}

/**
 * Modelos e armazenamento: tudo que o Virgil guarda no aparelho para funcionar sem internet — modelos de tradução e vozes
 * neurais — em três grupos: instalados, disponíveis para baixar e exportar/importar (backup fora do app).
 */
@Composable
fun ModelsRoute(
    store: ModelStore,
    translator: Translator,
    voices: VoiceStore,
    audio: ChapterAudioStore,
    onOpenAudioLibrary: () -> Unit,
    onBack: () -> Unit,
    /** Quando presente, o backup leva e traz a voz escolhida por idioma, as vozes neurais escolhidas e o modo de toque em palavra. */
    preferences: app.virgil.core.data.PreferencesRepository? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rows by store.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val ready by store.readyModels.collectAsStateWithLifecycle()
    val active by store.installed.collectAsStateWithLifecycle()
    val voicesInstalled by voices.installed.collectAsStateWithLifecycle()
    val audioBytes by audio.totalBytes.collectAsStateWithLifecycle(initialValue = 0L)
    val progress by remember { ModelDownloadWorker.progress(context) }.collectAsStateWithLifecycle(initialValue = null)
    val status by translator.status.collectAsStateWithLifecycle()
    val ram = remember { store.totalRamBytes() }
    val recommended = remember(ram) { ModelCatalog.recommendedFor(ram) }
    var allowMetered by remember { mutableStateOf(false) }
    var confirmModelLicense by remember { mutableStateOf<ModelSpec?>(null) }
    var confirmVoiceLicense by remember { mutableStateOf<PackManifest?>(null) }
    var confirmRemoveModel by remember { mutableStateOf<ModelSpec?>(null) }
    var confirmRemoveVoice by remember { mutableStateOf<PackManifest?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var folderJob by remember { mutableStateOf<FolderJob?>(null) }

    // --- arquivo .gguf avulso (instalação sem internet)
    val ggufPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            busy = "Verificando arquivo…"
            message = store.importFromUri(uri).fold({ "${it.displayName} instalado a partir do arquivo." }, { it.message })
            busy = null
        }
    }

    // --- pasta (exportar / restaurar)
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val job = folderJob; folderJob = null
        if (uri == null || job == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Preparando…"
            val onBytes: (Long, Long) -> Unit = { d, t -> busy = "${if (job is FolderJob.Restore) "Importando" else "Exportando"}… ${if (t > 0) (d * 100 / t) else 0}%" }
            message = runCatching {
                when (job) {
                    is FolderJob.ExportModel -> {
                        val m = ModelCatalog.manifest(job.spec)
                        val sink = withContext(Dispatchers.IO) { SafFolder(context, uri).child(PackTransfer.folderName(m)).sink() }
                        describe(store.exportTo(job.spec, sink, onBytes), "${job.spec.displayName} exportado")
                    }
                    is FolderJob.ExportVoice -> {
                        val r = withContext(Dispatchers.IO) { voices.export(job.manifest.id, SafFolder(context, uri).child(PackTransfer.folderName(job.manifest)).sink(), onBytes) }
                        describe(r, "${job.manifest.title} exportada")
                    }
                    FolderJob.ExportAll -> {
                        val items = ready.map { spec -> ModelCatalog.manifest(spec).let { m -> Exportable(m) { sink -> store.exportTo(spec, sink, onBytes) } } } +
                            VoiceCatalog.all.filter { it.id in voicesInstalled }.map { m -> Exportable(m) { sink -> withContext(Dispatchers.IO) { voices.export(m.id, sink, onBytes) } } }
                        if (items.isEmpty()) "Não há nada instalado para exportar."
                        else {
                            val p = preferences?.preferences?.first()
                            val config = BackupConfig(
                                activeTranslationModel = active?.id,
                                speechVoices = p?.speech?.voices.orEmpty(), speechNeural = p?.speech?.neural.orEmpty().sorted(), wordTapMode = p?.wordTapMode?.name,
                            )
                            val lines = withContext(Dispatchers.IO) { ModelBackup.export(items, config, SafBackupRoot(SafFolder(context, uri))) }
                            lines.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.title + ": " + it.message }
                        }
                    }
                    FolderJob.Restore -> {
                        val root = withContext(Dispatchers.IO) { SafBackupRoot(SafFolder(context, uri)) }
                        val (lines, config) = ModelBackup.restore(root) { src ->
                            val r = store.importPack(src, onBytes)
                            if (r is ImportResult.Rejected && r.reason == Reason.UnknownModel) withContext(Dispatchers.IO) { voices.import(src, store.freeBytes(), onBytes) } else r
                        }
                        config?.activeTranslationModel?.let { id -> store.restoreActive(id) }
                        if (config != null) preferences?.update { applyBackupChoices(config) }
                        if (lines.isEmpty()) "Essa pasta não tem modelos exportados pelo Virgil (nenhuma subpasta com manifest.json)."
                        else lines.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.title + ": " + it.message }
                    }
                }
            }.getOrElse { "Não foi possível usar essa pasta: ${it.message}" }
            busy = null
        }
    }
    fun pickFolder(job: FolderJob) { folderJob = job; folderPicker.launch(null) }

    // --- downloads (a notificação de progresso precisa de permissão no Android 13+; sem ela o download segue sem aviso)
    var pendingStart by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pendingStart?.invoke(); pendingStart = null }
    fun withNotifications(start: () -> Unit) {
        val needs = android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needs) { pendingStart = start; notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) } else start()
    }
    fun downloadModel(spec: ModelSpec) {
        val free = store.freeBytes()
        if (free < spec.sizeBytes + 200L * 1024 * 1024) { message = "Espaço insuficiente: ${spec.displayName} precisa de ${mb(spec.sizeBytes)} e há ${mb(free)} livres."; return }
        withNotifications { ModelDownloadWorker.start(context, spec, allowMetered) }
    }
    fun downloadVoice(m: PackManifest) {
        val free = store.freeBytes()
        if (free < m.totalBytes + 100L * 1024 * 1024) { message = "Espaço insuficiente: a voz precisa de ${mb(m.totalBytes)} e há ${mb(free)} livres."; return }
        withNotifications { VoiceDownloadWorker.start(context, m.id, allowMetered) }
    }

    val notInstalledModels = ModelCatalog.all.filter { spec -> ready.none { it.id == spec.id } }
    val notInstalledVoices = VoiceCatalog.all.filter { it.id !in voicesInstalled }
    val modelsBytes = ready.sumOf { it.sizeBytes }
    val voicesBytes = voicesInstalled.sumOf { id -> VoiceCatalog.find(id)?.totalBytes ?: 0L }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xxl)) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Modelos e armazenamento", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }
        Text(
            "Tudo o que o Virgil usa para funcionar sem internet fica neste aparelho. Baixar exige internet uma vez; depois, " +
                "traduzir e ouvir não envia nenhum trecho dos seus livros para fora.",
            style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )
        Text(
            "Modelos de tradução: ${mb(modelsBytes)} · Vozes neurais: ${mb(voicesBytes)} · Áudios gerados: ${mb(audioBytes)}\nEspaço livre: ${mb(store.freeBytes())} · Memória do aparelho: ${mb(ram)}",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        TextButton(onClick = onOpenAudioLibrary, modifier = Modifier.padding(horizontal = Spacing.sm)) { Text("Ver os áudios gerados (${mb(audioBytes)})") }
        statusLine(status)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.secondaryInk, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs)) }
        busy?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm))
            LinearProgressIndicator(Modifier.padding(horizontal = Spacing.screen).fillMaxWidth().height(2.dp), color = Virgil.colors.primary, trackColor = Virgil.colors.divider)
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.accentInk, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm)) }

        // ------------------------------------------------------------------ Instalados
        SectionLabel("Instalados", Modifier.padding(top = Spacing.md))
        if (ready.isEmpty() && voicesInstalled.isEmpty()) {
            Text("Nada instalado ainda. Sem um modelo de tradução, o Virgil lê e mostra os dicionários, mas não traduz.", style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm))
        }
        ready.forEach { spec ->
            val isActive = active?.id == spec.id
            Card(recommended = false) {
                Text(spec.displayName, style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
                Text("Modelo de tradução · ${mb(spec.sizeBytes)} · ${spec.licenseName} · funciona sem internet", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                Text("Versão ${ModelCatalog.manifest(spec).version} · idiomas: inglês, francês, alemão, italiano, espanhol e português", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isActive) Text("Em uso", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.primary, modifier = Modifier.weight(1f))
                    else TextButton(onClick = { store.setActive(spec); message = "${spec.displayName} passa a traduzir." }, modifier = Modifier.weight(1f)) { Text("Usar este") }
                    TextButton(onClick = { pickFolder(FolderJob.ExportModel(spec)) }, enabled = busy == null) { Text("Exportar") }
                    TextButton(onClick = { confirmRemoveModel = spec }) { Text("Remover", color = Virgil.colors.error) }
                }
            }
        }
        VoiceCatalog.all.filter { it.id in voicesInstalled }.forEach { m ->
            Card(recommended = false) {
                Text(m.title, style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
                Text("Voz neural opcional · ${mb(m.totalBytes)} · ${m.license} (uso não comercial) · funciona sem internet", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                Text("Versão ${m.version}", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Usada ao gerar áudio de capítulo", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.primary, modifier = Modifier.weight(1f))
                    TextButton(onClick = { pickFolder(FolderJob.ExportVoice(m)) }, enabled = busy == null) { Text("Exportar") }
                    TextButton(onClick = { confirmRemoveVoice = m }) { Text("Remover", color = Virgil.colors.error) }
                }
            }
        }

        // ------------------------------------------------------------------ Disponíveis para baixar
        SectionLabel("Disponíveis para baixar", Modifier.padding(top = Spacing.lg))
        notInstalledModels.forEach { spec ->
            val row = rows.firstOrNull { it.modelId == spec.id }
            ModelCard(
                spec = spec, recommended = spec.id == recommended.id, status = row?.status, downloadedBytes = row?.downloadedBytes ?: 0,
                progress = progress.takeIf { row?.status == ModelStore.STATUS_DOWNLOADING || row?.status == ModelStore.STATUS_VERIFYING },
                onDownload = { if (spec.licenseNoticePt != null) confirmModelLicense = spec else downloadModel(spec) },
                onCancel = { ModelDownloadWorker.cancel(context); scope.launch { store.remove(spec) } },
            )
        }
        notInstalledVoices.forEach { m ->
            VoiceCard(
                m, voices, onDownload = { confirmVoiceLicense = m },
                onCancel = { VoiceDownloadWorker.cancel(context, m.id); voices.delete(m.id) },
            )
        }
        Text(
            "Italiano: não existe voz neural livre para este idioma. Em livros em italiano o áudio de capítulo usa a voz do sistema.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
        )
        SwitchRow("Permitir download por dados móveis", "Por padrão o download só acontece em Wi-Fi.", allowMetered) { allowMetered = it }

        // ------------------------------------------------------------------ Exportar e importar
        VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg))
        SectionLabel("Exportar e importar")
        Text(
            "Desinstalar o Virgil apaga os modelos. Para não baixar tudo de novo (ou para trocar de aparelho), exporte para uma pasta " +
                "fora do app — por exemplo em Downloads, num cartão ou na nuvem — e importe depois. Cada modelo é gravado com um " +
                "manifest.json (versão, idiomas, tamanho e SHA-256) e só é aceito de volta se for idêntico ao oficial.",
            style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            TonalButton("Exportar tudo para uma pasta", onClick = { pickFolder(FolderJob.ExportAll) }, enabled = busy == null && (ready.isNotEmpty() || voicesInstalled.isNotEmpty()), icon = Icons.Outlined.Upload)
            TonalButton("Restaurar de uma pasta", onClick = { pickFolder(FolderJob.Restore) }, enabled = busy == null, icon = Icons.Outlined.FolderOpen)
            TonalButton("Instalar a partir de um arquivo .gguf", onClick = { ggufPicker.launch(arrayOf("*/*")) }, enabled = busy == null, icon = Icons.Outlined.FileOpen)
        }
        Text(
            "A restauração aceita a pasta do backup inteiro ou a pasta de um único modelo. Também recupera qual modelo de tradução estava em uso. " +
                "Os áudios gerados têm exportação própria, na tela de áudios.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
    }

    confirmModelLicense?.let { spec ->
        AlertDialog(
            onDismissRequest = { confirmModelLicense = null },
            title = { Text("Termos do ${spec.displayName}") },
            text = { Text(spec.licenseNoticePt.orEmpty() + "\n\nTamanho do download: ${mb(spec.sizeBytes)}.") },
            confirmButton = { TextButton(onClick = { confirmModelLicense = null; downloadModel(spec) }) { Text("Aceitar e baixar") } },
            dismissButton = { TextButton(onClick = { confirmModelLicense = null }) { Text("Cancelar") } },
        )
    }
    confirmVoiceLicense?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmVoiceLicense = null },
            title = { Text("Termos da ${m.title}") },
            text = { Text(m.licenseNotice.orEmpty() + "\n\nTamanho do download: ${mb(m.totalBytes)}.") },
            confirmButton = { TextButton(onClick = { confirmVoiceLicense = null; downloadVoice(m) }) { Text("Aceitar e baixar") } },
            dismissButton = { TextButton(onClick = { confirmVoiceLicense = null }) { Text("Cancelar") } },
        )
    }
    confirmRemoveModel?.let { spec ->
        AlertDialog(
            onDismissRequest = { confirmRemoveModel = null },
            title = { Text("Remover ${spec.displayName}?") },
            text = { Text("Libera ${mb(spec.sizeBytes)}. As traduções já feitas continuam guardadas no cache e no vocabulário. Se você exportou o modelo, pode importá-lo de novo.") },
            confirmButton = { TextButton(onClick = { confirmRemoveModel = null; scope.launch { store.remove(spec) } }) { Text("Remover", color = Virgil.colors.error) } },
            dismissButton = { TextButton(onClick = { confirmRemoveModel = null }) { Text("Cancelar") } },
        )
    }
    confirmRemoveVoice?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmRemoveVoice = null },
            title = { Text("Remover a ${m.title}?") },
            text = { Text("Libera ${mb(m.totalBytes)}. Os áudios já gerados com ela continuam na biblioteca de áudios.") },
            confirmButton = { TextButton(onClick = { confirmRemoveVoice = null; voices.delete(m.id) }) { Text("Remover", color = Virgil.colors.error) } },
            dismissButton = { TextButton(onClick = { confirmRemoveVoice = null }) { Text("Cancelar") } },
        )
    }
}

private fun describe(r: ImportResult, ok: String): String = when (r) {
    is ImportResult.Imported -> "$ok."
    is ImportResult.Rejected -> r.message
}

private fun statusLine(s: EngineStatus): String? = when (s) {
    is EngineStatus.Unsupported -> s.reason
    is EngineStatus.Loading -> "Carregando ${s.model.displayName} na memória…"
    is EngineStatus.Ready -> "${s.model.displayName} carregado e pronto."
    is EngineStatus.Failed -> "Erro: ${s.message}"
    else -> null
}

@Composable
private fun Card(recommended: Boolean, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm)
            .border(1.dp, if (recommended) Virgil.colors.secondary else Virgil.colors.divider, VirgilShapes.medium)
            .padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        content = content,
    )
}

@Composable
private fun ModelCard(
    spec: ModelSpec, recommended: Boolean, status: String?, downloadedBytes: Long, progress: DownloadProgress?,
    onDownload: () -> Unit, onCancel: () -> Unit,
) {
    Card(recommended) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(spec.displayName, style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary, modifier = Modifier.weight(1f))
            if (recommended) {
                Text(
                    "Recomendado", style = MaterialTheme.typography.labelMedium, color = Virgil.colors.accentInk,
                    modifier = Modifier.clip(VirgilShapes.extraSmall).background(Virgil.colors.accent.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        Text(spec.summaryPt, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        Text("Modelo de tradução · ${mb(spec.sizeBytes)} · ${spec.licenseName} · depois de baixado, funciona sem internet", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        when (status) {
            ModelStore.STATUS_DOWNLOADING, ModelStore.STATUS_VERIFYING -> {
                val done = progress?.downloaded?.takeIf { it >= 0 } ?: downloadedBytes
                val verifying = status == ModelStore.STATUS_VERIFYING || progress?.verifying == true
                Text(
                    when {
                        verifying -> "Verificando integridade…"
                        progress?.waitingForNetwork == true -> "Aguardando conexão (${mb(done)} de ${mb(spec.sizeBytes)})"
                        else -> "Baixando: ${mb(done)} de ${mb(spec.sizeBytes)}"
                    },
                    style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textPrimary,
                )
                if (verifying) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Virgil.colors.primary, trackColor = Virgil.colors.divider)
                else LinearProgressIndicator(progress = { (done.toFloat() / spec.sizeBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Virgil.colors.primary, trackColor = Virgil.colors.divider, drawStopIndicator = {})
                TextButton(onClick = onCancel) { Text("Cancelar") }
            }
            ModelStore.STATUS_FAILED -> {
                Text(progress?.error ?: "O download falhou.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
                PrimaryButton("Tentar novamente", onClick = onDownload)
            }
            else -> if (recommended) PrimaryButton("Baixar (${mb(spec.sizeBytes)})", onClick = onDownload, icon = Icons.Outlined.Download)
            else TonalButton("Baixar (${mb(spec.sizeBytes)})", onClick = onDownload, icon = Icons.Outlined.Download)
        }
    }
}

@Composable
private fun VoiceCard(m: PackManifest, voices: VoiceStore, onDownload: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val dl by remember(m.id) { VoiceDownloadWorker.progress(context, m.id) }.collectAsStateWithLifecycle(initialValue = null)
    val language = Language.fromTag(m.languages.first())?.displayNamePt ?: m.languages.first()
    Card(false) {
        Text("Voz neural — $language", style = MaterialTheme.typography.titleMedium, color = Virgil.colors.textPrimary)
        Text("Opcional. Gera áudio de capítulo com voz de IA (MMS-TTS). ${mb(m.totalBytes)} · ${m.license} (uso não comercial) · depois de baixada, funciona sem internet", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
        val d = dl
        when {
            d != null && d.running -> {
                Text(if (d.waitingForNetwork && d.downloaded == 0L) "Aguardando conexão…" else "Baixando: ${mb(d.downloaded)} de ${mb(m.totalBytes)}", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textPrimary)
                LinearProgressIndicator(progress = { (d.downloaded.toFloat() / m.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Virgil.colors.primary, trackColor = Virgil.colors.divider, drawStopIndicator = {})
                TextButton(onClick = onCancel) { Text("Cancelar") }
            }
            d?.error != null -> {
                Text(d.error!!, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.error)
                TonalButton("Tentar novamente", onClick = onDownload)
            }
            else -> TonalButton("Baixar (${mb(m.totalBytes)})", onClick = onDownload, icon = Icons.Outlined.Download)
        }
    }
}

/** Aplica as escolhas de voz e de toque guardadas no backup (só o que o backup traz; nada é apagado). */
internal suspend fun app.virgil.core.datastore.PreferencesStore.applyBackupChoices(config: BackupConfig) {
    config.speechVoices.forEach { (iso, id) -> setVoice(iso, id) }
    config.speechNeural.forEach { setNeuralVoice(it, true) }
    config.wordTapMode?.let { n -> app.virgil.core.model.WordTapMode.entries.firstOrNull { it.name == n }?.let { setWordTapMode(it) } }
}
