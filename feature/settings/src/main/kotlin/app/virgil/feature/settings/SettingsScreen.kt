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
fun SettingsRoute(prefsRepo: PreferencesRepository, profileRepo: ProfileRepository, onBack: () -> Unit, onOpenLicenses: () -> Unit, onOpenTranslation: () -> Unit = {}, translationSummary: String? = null, onWidgetChanged: () -> Unit = {}, onOpenSpeech: () -> Unit = {}, onOpenDictionaries: () -> Unit = {}, dictionarySummary: String? = null, onOpenAudioLibrary: () -> Unit = {}, audioSummary: String? = null) {
    val prefs by prefsRepo.preferences.collectAsStateWithLifecycle(initialValue = null)
    val profiles by remember(profileRepo) { profileRepo.profiles() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val p = prefs ?: return
    SettingsScreen(
        prefs = p,
        profiles = profiles,
        onBack = onBack,
        onTheme = { scope.launch { prefsRepo.update { setTheme(it) } } },
        onReading = { scope.launch { prefsRepo.update { setReading(it) } } },
        onAutoSave = { scope.launch { prefsRepo.update { setAutoSave(it) } } },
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
    translationSummary: String? = null,
    onWidgetRefresh: (WidgetRefresh) -> Unit = {},
    onWidgetTheme: (WidgetTheme) -> Unit = {},
    onWidgetExample: (Boolean) -> Unit = {},
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xxl)) {
        Row(Modifier.padding(start = Spacing.xs, top = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text("Configurações", style = MaterialTheme.typography.headlineSmall, color = Virgil.colors.textPrimary)
        }

        SectionLabel("Aparência")
        ChipRow {
            listOf(ThemeMode.System to "Automático", ThemeMode.Light to "Claro", ThemeMode.Dark to "Escuro").forEach { (m, label) ->
                QuietChip(label, prefs.theme == m) { onTheme(m) }
            }
        }

        Divider()
        SectionLabel("Leitura")
        ReadingPreview(prefs.reading)
        Spacer(Modifier.height(Spacing.md))
        ReadingControls(prefs.reading, onReading)

        Divider()
        SectionLabel("Tradução ao tocar numa palavra")
        Text(
            "De onde vem a tradução curta da palavra. Os verbetes dos dicionários aparecem no cartão em qualquer opção.",
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        ChipRow {
            WordTranslationSource.entries.forEach { src -> QuietChip(src.labelPt, prefs.wordSource == src) { onWordSource(src) } }
        }
        Text(
            prefs.wordSource.hintPt,
            style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary,
            modifier = Modifier.padding(horizontal = Spacing.screen),
        )
        Spacer(Modifier.height(Spacing.md))
        Text(
            "Como a tradução da palavra aparece no texto, junto do cartão de consulta. Vale para a rolagem e as páginas. Nas páginas, \"Substituir\" aparece como balão.",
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
        SectionLabel("Vocabulário")
        SwitchRow("Marcar palavras tocadas como \"não sei\"", "Cada palavra tocada entra no vocabulário e fica realçada no texto até você tocar nela e escolher \"Já sei\"", prefs.autoSaveLookups) { onAutoSave(it) }

        Divider()
        SectionLabel("Widget da tela inicial")
        Text("Mostra uma palavra do seu vocabulário. Para adicioná-lo, toque e segure na tela inicial do Android e escolha Widgets → Virgil.", style = MaterialTheme.typography.bodySmall, color = Virgil.colors.textSecondary, modifier = Modifier.padding(horizontal = Spacing.screen))
        ChipRow { WidgetRefresh.entries.forEach { r -> QuietChip(r.labelPt, prefs.widgetRefresh == r) { onWidgetRefresh(r) } } }
        ChipRow { WidgetTheme.entries.forEach { t -> QuietChip(t.labelPt, prefs.widgetTheme == t) { onWidgetTheme(t) } } }
        SwitchRow("Mostrar a frase do livro", "Quando o widget tiver espaço", prefs.widgetShowExample) { onWidgetExample(it) }

        Divider()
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

