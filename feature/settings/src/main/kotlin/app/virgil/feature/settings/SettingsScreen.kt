package app.virgil.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.virgil.core.data.LanguageProfile
import app.virgil.core.data.PreferencesRepository
import app.virgil.core.data.ProfileRepository
import app.virgil.core.designsystem.component.ChipRow
import app.virgil.core.designsystem.component.QuietChip
import app.virgil.core.designsystem.component.ReadingControls
import app.virgil.core.designsystem.component.GroupDivider
import app.virgil.core.designsystem.component.NavRow
import app.virgil.core.designsystem.component.SectionLabel
import app.virgil.core.designsystem.component.SettingsGroup
import app.virgil.core.designsystem.component.SwitchRow
import app.virgil.core.designsystem.component.VirgilDivider
import app.virgil.core.designsystem.component.TranslationStyleTile
import app.virgil.core.designsystem.theme.Spacing
import app.virgil.core.designsystem.theme.Virgil
import app.virgil.core.designsystem.theme.VirgilFonts
import app.virgil.core.designsystem.theme.VirgilShapes
import app.virgil.core.model.AppPreferences
import app.virgil.core.model.CefrLevel
import app.virgil.core.model.Language
import app.virgil.core.model.ReadingFont
import app.virgil.core.model.ReadingPreferences
import app.virgil.core.model.TextAlign
import app.virgil.core.model.TranslationStyle
import app.virgil.core.model.WordTranslationSource
import app.virgil.core.model.ThemeMode
import app.virgil.core.model.WidgetRefresh
import app.virgil.core.model.WidgetTheme
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextAlign as ComposeTextAlign

@Composable
fun SettingsRoute(prefsRepo: PreferencesRepository, profileRepo: ProfileRepository, vocabulary: app.virgil.core.data.VocabularyRepository? = null, savedData: app.virgil.core.data.SavedDataRepository? = null, onBack: () -> Unit, onOpenLicenses: () -> Unit, onOpenTranslation: () -> Unit = {}, translationSummary: String? = null, onWidgetChanged: () -> Unit = {}, onOpenSpeech: () -> Unit = {}, onOpenDictionaries: () -> Unit = {}, dictionarySummary: String? = null, onOpenAudioLibrary: () -> Unit = {}, audioSummary: String? = null, onOpenBackup: () -> Unit = {}) {
    val prefs by prefsRepo.preferences.collectAsStateWithLifecycle(initialValue = null)
    val profiles by remember(profileRepo) { profileRepo.profiles() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val readKnown by remember(vocabulary) { vocabulary?.readKnownCount() ?: kotlinx.coroutines.flow.flowOf(0) }.collectAsStateWithLifecycle(initialValue = 0)
    val storage by remember(savedData) { savedData?.translations() ?: kotlinx.coroutines.flow.flowOf(app.virgil.core.data.TranslationStorage(0, 0, 0L)) }
        .collectAsStateWithLifecycle(initialValue = app.virgil.core.data.TranslationStorage(0, 0, 0L))
    val p = prefs ?: return
    SettingsScreen(
        prefs = p,
        readKnownCount = readKnown,
        onKnownByReading = { scope.launch { prefsRepo.update { setKnownByReading(it) } } },
        onBatchCharging = { scope.launch { prefsRepo.update { setBatchOnlyWhileCharging(it) } } },
        onBatchMinBattery = { v -> scope.launch { prefsRepo.update { setBatchMinBattery(v) } } },
        onForgetReadKnown = { scope.launch { vocabulary?.forgetReadKnown() } },
        storage = storage,
        onClearTranslations = { all -> scope.launch { savedData?.clearTranslations(all) } },
        profiles = profiles,
        onBack = onBack,
        onTheme = { scope.launch { prefsRepo.update { setTheme(it) } } },
        onReading = { scope.launch { prefsRepo.update { setReading(it) } } },
        onAutoSave = { scope.launch { prefsRepo.update { setAutoSave(it) } } },
        onWordTapMode = { scope.launch { prefsRepo.update { setWordTapMode(it) } } },
        onTapSpeak = { scope.launch { prefsRepo.update { setSpeechAutoPlay(it) } } },
        onTranslationStyle = { scope.launch { prefsRepo.update { setTranslationStyle(it) } } },
        onWordSource = { scope.launch { prefsRepo.update { setWordSource(it) } } },
        onAutoTranslateUnits = { scope.launch { prefsRepo.update { setAutoTranslateUnits(it) } } },
        onLevel = { l, c -> scope.launch { profileRepo.setLevel(l, c) } },
        onOpenLicenses = onOpenLicenses,
        onOpenTranslation = onOpenTranslation,
        onOpenSpeech = onOpenSpeech,
        onOpenDictionaries = onOpenDictionaries,
        dictionarySummary = dictionarySummary,
        onOpenAudioLibrary = onOpenAudioLibrary,
        audioSummary = audioSummary,
        onOpenBackup = onOpenBackup,
        translationSummary = translationSummary,
        onWidgetRefresh = { scope.launch { prefsRepo.update { setWidgetRefresh(it) }; onWidgetChanged() } },
        onWidgetTheme = { scope.launch { prefsRepo.update { setWidgetTheme(it) }; onWidgetChanged() } },
        onWidgetExample = { scope.launch { prefsRepo.update { setWidgetShowExample(it) }; onWidgetChanged() } },
    )
}

@Composable
fun SettingsScreen(
    prefs: AppPreferences,
    profiles: List<LanguageProfile>,
    onBack: () -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onReading: (ReadingPreferences) -> Unit,
    onAutoSave: (Boolean) -> Unit,
    onWordTapMode: (app.virgil.core.model.WordTapMode) -> Unit = {},
    onTapSpeak: (Boolean) -> Unit = {},
    onTranslationStyle: (TranslationStyle) -> Unit = {},
    onWordSource: (WordTranslationSource) -> Unit = {},
    onAutoTranslateUnits: (Boolean) -> Unit = {},
    onLevel: (Language, CefrLevel?) -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenTranslation: () -> Unit = {},
    onOpenSpeech: () -> Unit = {},
    onOpenDictionaries: () -> Unit = {},
    dictionarySummary: String? = null,
    onOpenAudioLibrary: () -> Unit = {},
    audioSummary: String? = null,
    onOpenBackup: () -> Unit = {},
    translationSummary: String? = null,
    onWidgetRefresh: (WidgetRefresh) -> Unit = {},
    onWidgetTheme: (WidgetTheme) -> Unit = {},
    onWidgetExample: (Boolean) -> Unit = {},
    readKnownCount: Int = 0,
    onKnownByReading: (Boolean) -> Unit = {},
    onBatchCharging: (Boolean) -> Unit = {},
    onBatchMinBattery: (Int) -> Unit = {},
    onForgetReadKnown: () -> Unit = {},
    storage: app.virgil.core.data.TranslationStorage = app.virgil.core.data.TranslationStorage(0, 0, 0L),
    onClearTranslations: (Boolean) -> Unit = {},
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xxl)) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Configurações", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }

        SectionLabel("Recursos no aparelho")
        SettingsGroup {
            NavRow(
                Icons.Outlined.Translate, "Modelos e armazenamento",
                translationSummary ?: "Nenhum modelo de tradução instalado. Baixe, exporte e importe modelos e vozes; tudo roda no aparelho.",
                onOpenTranslation,
            )
            GroupDivider()
            NavRow(
                Icons.AutoMirrored.Outlined.MenuBook, "Dicionários",
                dictionarySummary ?: "Importe um dicionário do Kindle (MOBI) ou em EPUB para consultas instantâneas e offline.",
                onOpenDictionaries,
            )
            GroupDivider()
            NavRow(
                Icons.AutoMirrored.Outlined.VolumeUp, "Voz e transcrição fonética",
                "Voz do Android no idioma do livro · velocidade ${SpeechRates.firstOrNull { kotlin.math.abs(it.first - prefs.speech.rate) < 0.01f }?.second?.lowercase() ?: "personalizada"}" +
                    (if (prefs.speech.autoPlay) " · toca ao consultar" else "") + (if (prefs.speech.showIpa) " · IPA" else ""),
                onOpenSpeech,
            )
            GroupDivider()
            NavRow(
                Icons.AutoMirrored.Outlined.VolumeUp, "Áudios gerados",
                audioSummary ?: "Áudios de capítulo criados no aparelho, para ouvir sem internet.",
                onOpenAudioLibrary,
            )
        }

        Divider()
        SectionLabel("Seus dados")
        SettingsGroup {
            NavRow(
                Icons.Outlined.SettingsBackupRestore, "Cópia de segurança",
                "Exporte livros, vocabulário, revisões, progresso e preferências num arquivo, e restaure em outro aparelho.",
                onOpenBackup,
            )
        }

        Divider()
        SectionLabel("Aparência")
        app.virgil.core.designsystem.component.ThemePicker(prefs.theme, onTheme)

        Divider()
        SectionLabel("Leitura")
        ReadingPreview(prefs.reading)
        Spacer(Modifier.height(Spacing.md))
        ReadingControls(prefs.reading, onReading)

        Divider()
        SectionLabel("Ao tocar numa palavra")
        Text("Vale na Rolagem e na Página. Nada é marcado sem você escolher: a marca só vem das opções de marcar do cartão.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))
        app.virgil.core.model.WordTapMode.entries.forEach { m ->
            Row(
                Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.RadioButton) { onWordTapMode(m) }.padding(start = Spacing.screen - 12.dp, end = Spacing.screen),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.RadioButton(selected = prefs.wordTapMode == m, onClick = null, modifier = Modifier.padding(12.dp), colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = Virgil.colors.primary))
                Column(Modifier.padding(vertical = Spacing.xs)) {
                    Text(m.labelPt, style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textPrimary)
                    Text(m.hintPt, style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                }
            }
        }
        SwitchRow("Falar a palavra ao tocar", "Usa a voz do sistema escolhida para o idioma em Voz e transcrição fonética", prefs.speech.autoPlay) { onTapSpeak(it) }
        Spacer(Modifier.height(Spacing.md))
        Text("Como a tradução aparece no texto", style = MaterialTheme.typography.labelLarge, color = Virgil.colors.textPrimary, modifier = Modifier.padding(horizontal = Spacing.screen))
        Text(
            "A IA do aparelho traduz a palavra pelo contexto da frase; o cartão mostra também a pronúncia e os dicionários importados. Nas páginas, \"Substituir\" aparece como balão.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            TranslationStyle.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    pair.forEach { st -> TranslationStyleTile(st, prefs.translationStyle == st, { onTranslationStyle(st) }, Modifier.weight(1f)) }
                }
            }
        }
        SwitchRow("Traduzir frases e parágrafos sozinho", "Nos modos frase e parágrafo. Desligado, o modelo só traduz quando você toca em Traduzir.", prefs.autoTranslateUnits) { onAutoTranslateUnits(it) }

        Divider()
        SectionLabel("Vocabulário")
        SwitchRow("Marcar como \"não sei\" ao consultar no cartão", "Vale para os modos Frase e Parágrafo e para expressões escolhidas com toque longo. Na Rolagem e na Página a marca é sempre escolhida por você.", prefs.autoSaveLookups) { onAutoSave(it) }
        SwitchRow(
            "Palavras que passo sem tocar ficam como conhecidas",
            "Ao virar a página sem tocar em nada, as palavras dela entram como conhecidas: não aparecem realçadas nem nas revisões e deixam de ser pré-traduzidas. Folhear rápido, voltar e pular capítulos não contam. Se você marcar uma delas depois, ela volta como palavra nova; só tocar para ouvir não muda nada.",
            prefs.knownByReading,
        ) { onKnownByReading(it) }
        if (readKnownCount > 0) {
            Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text("$readKnownCount palavras marcadas como conhecidas por leitura.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary)
                app.virgil.core.designsystem.component.TonalButton("Esquecer essas palavras", onClick = onForgetReadKnown, compact = true)
            }
        }

        Divider()
        SectionLabel("Seus níveis")
        Text(
            "Autoavaliação usada para comparar seu nível com a dificuldade estimada dos livros. Não é uma certificação.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        profiles.forEach { prof ->
            Column(Modifier.padding(top = Spacing.md)) {
                Text(prof.language.displayNamePt, style = MaterialTheme.typography.titleSmall, color = Virgil.colors.textPrimary, modifier = Modifier.padding(horizontal = Spacing.screen))
                ChipRow {
                    QuietChip("—", prof.level == null) { onLevel(prof.language, null) }
                    CefrLevel.entries.forEach { lvl -> QuietChip(lvl.label, prof.level == lvl) { onLevel(prof.language, lvl) } }
                }
            }
        }

        Divider()
        SectionLabel("Tradução em lote e bateria")
        Text(
            "Vale para \"Traduzir este capítulo agora\" e para traduzir à frente. Tocar numa palavra nunca é limitado por estas regras. " +
                "A tradução roda em velocidade normal mesmo com o aparelho morno. Ela pausa sozinha só quando a bateria passa do mínimo abaixo, quando a economia de bateria está ligada ou quando o Android declara o aparelho quente demais (estado crítico), e retoma quando isso passa.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        SwitchRow("Processar IA somente quando o dispositivo estiver carregando", "A tradução do capítulo fica aguardando o carregador. Só funciona com o app aberto.", prefs.batchOnlyWhileCharging) { onBatchCharging(it) }
        Text("Bateria mínima para continuar sem carregador", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs))
        ChipRow { app.virgil.core.model.power.BatchSettings.MIN_BATTERY_CHOICES.forEach { v -> QuietChip("$v%", prefs.batchMinBattery == v) { onBatchMinBattery(v) } } }
        Text(
            "Ao baixar do mínimo, a tradução pausa; volta quando a bateria sobe 3 pontos ou o carregador é ligado.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen),
        )

        Divider()
        SectionLabel("Traduções guardadas no aparelho")
        Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                "Cada tradução fica salva em arquivo no aparelho (não na memória) e é reaproveitada quando você toca na mesma palavra com a mesma frase. " +
                    when {
                        storage.total == 0 -> "Nenhuma guardada ainda."
                        storage.pinned == 0 -> "Guardadas: ${storage.total}, cerca de ${formatBytes(storage.approxBytes)}."
                        else -> "Guardadas: ${storage.total}, cerca de ${formatBytes(storage.approxBytes)}. Dessas, ${storage.pinned} são de capítulos que você mandou traduzir, e o app não as apaga sozinho."
                    },
                style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                app.virgil.core.designsystem.component.TonalButton("Apagar as automáticas", onClick = { onClearTranslations(false) }, enabled = storage.total > storage.pinned, compact = true)
                app.virgil.core.designsystem.component.TonalButton("Apagar todas", onClick = { onClearTranslations(true) }, enabled = storage.total > 0, compact = true)
            }
        }

        Divider()
        SectionLabel("Widget da tela inicial")
        Text("Mostra uma palavra do seu vocabulário. Para adicioná-lo, toque e segure na tela inicial do Android e escolha Widgets → Virgil.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))
        Text("Trocar a palavra", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.md, bottom = Spacing.xs))
        ChipRow { WidgetRefresh.entries.forEach { r -> QuietChip(r.labelPt, prefs.widgetRefresh == r) { onWidgetRefresh(r) } } }
        Text("Cores do widget", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.sm, bottom = Spacing.xs))
        ChipRow { WidgetTheme.entries.forEach { t -> QuietChip(t.labelPt, prefs.widgetTheme == t) { onWidgetTheme(t) } } }
        SwitchRow("Mostrar a frase do livro", "Quando o widget tiver espaço", prefs.widgetShowExample) { onWidgetExample(it) }

        Divider()
        SectionLabel("Sobre")
        Text(
            "Virgil guarda livros, palavras e estatísticas apenas neste aparelho. Não há conta, anúncios nem coleta de dados.",
            style = MaterialTheme.typography.bodyMedium, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Spacer(Modifier.height(Spacing.md))
        SettingsGroup { NavRow(Icons.Outlined.Info, "Licenças de código aberto", null, onOpenLicenses) }
    }
}

@Composable
private fun ReadingPreview(r: ReadingPreferences) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.screen).clip(VirgilShapes.medium).background(Virgil.colors.surface)
            .padding(horizontal = r.horizontalMarginDp.dp.coerceAtMost(32.dp), vertical = Spacing.lg),
    ) {
        val style = TextStyle(
            fontFamily = VirgilFonts.reading(r.font),
            fontSize = r.fontSizeSp.sp,
            lineHeight = (r.fontSizeSp * r.lineHeight).sp,
            color = Virgil.colors.textReading,
            textAlign = if (r.align == TextAlign.Justify) ComposeTextAlign.Justify else ComposeTextAlign.Start,
            hyphens = if (r.hyphenate) Hyphens.Auto else Hyphens.None,
            lineBreak = LineBreak.Paragraph,
        )
        Text("Mrs Dalloway said she would buy the flowers herself.", style = style)
        Spacer(Modifier.height((r.fontSizeSp * r.paragraphSpacingEm).dp))
        Text("For Lucy had her work cut out for her. The doors would be taken off their hinges.", style = style)
    }
}

@Composable
private fun Divider() = VirgilDivider(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.lg))


private fun formatBytes(b: Long): String = app.virgil.core.model.PtFormat.bytes(b)
