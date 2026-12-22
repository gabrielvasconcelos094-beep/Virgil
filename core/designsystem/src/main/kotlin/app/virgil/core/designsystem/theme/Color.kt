package app.virgil.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Paletas do Virgil.
 *
 * Paper & Forest (claro) e Midnight Library (escuro) seguem as cores-base do projeto.
 * Refinamentos documentados em docs/design/identidade-visual.md:
 *  - Texto secundário claro escurecido de #77766D (4,0:1) para #6B6A61 (4,8:1) — atinge WCAG AA.
 *  - Sálvia e terracota atuam como preenchimento/acento; quando viram texto usam variantes "ink".
 *  - No escuro o corpo de leitura usa #DEDACF (12:1) em vez de #EAE7DE (13,7:1) para reduzir
 *    o halo (halation) do texto claro sobre fundo escuro em sessões longas.
 */
@Immutable
data class VirgilColors(
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val primary: Color,          // verde-floresta / verde principal
    val onPrimary: Color,
    val secondary: Color,        // sálvia / verde secundário
    val secondaryInk: Color,     // sálvia legível como texto
    val accent: Color,           // terracota
    val accentInk: Color,        // terracota legível como texto
    val textPrimary: Color,
    val textSecondary: Color,
    val textReading: Color,
    val divider: Color,
    val selection: Color,        // fundo da palavra selecionada no leitor
    val savedWordUnderline: Color,
    val markMeaning: Color,      // realce da palavra marcada "não sei o significado" (mel)
    val markPronunciation: Color, // realce da palavra marcada "não sei a pronúncia" (sálvia, com sublinhado)
    val error: Color,
    val isDark: Boolean,
    /** Destaques do leitor (rosa, azul, lilás): tons afastados do mel e da sálvia das palavras marcadas. */
    val highlightRose: Color,
    val highlightBlue: Color,
    val highlightLilac: Color,
) {
    fun highlight(c: app.virgil.core.model.HighlightColor): Color = when (c) {
        app.virgil.core.model.HighlightColor.Rose -> highlightRose
        app.virgil.core.model.HighlightColor.Blue -> highlightBlue
        app.virgil.core.model.HighlightColor.Lilac -> highlightLilac
    }
}

val PaperAndForest = VirgilColors(
    background = Color(0xFFF4F0E7),
    surface = Color(0xFFFBF8F1),
    surfaceRaised = Color(0xFFFFFDF8),
    surfaceSunken = Color(0xFFEDE8DC),
    primary = Color(0xFF30483C),
    onPrimary = Color(0xFFFBF8F1),
    secondary = Color(0xFF84917A),
    secondaryInk = Color(0xFF66735D),
    accent = Color(0xFFB77955),
    accentInk = Color(0xFF9A5F3E),
    textPrimary = Color(0xFF292D28),
    textSecondary = Color(0xFF6B6A61),
    textReading = Color(0xFF292D28),
    divider = Color(0xFFDDD6C9),
    selection = Color(0x33B77955),
    savedWordUnderline = Color(0x9984917A),
    markMeaning = Color(0x66E2B84C),
    markPronunciation = Color(0x4D84917A),
    error = Color(0xFFA4483A),
    isDark = false,
    highlightRose = Color(0x59D9899A), highlightBlue = Color(0x5982AECB), highlightLilac = Color(0x59AE9BD0),
)

val MidnightLibrary = VirgilColors(
    background = Color(0xFF181E1B),
    surface = Color(0xFF232B26),
    surfaceRaised = Color(0xFF2A332D),
    surfaceSunken = Color(0xFF141917),
    primary = Color(0xFF9BAF91),
    onPrimary = Color(0xFF181E1B),
    secondary = Color(0xFF71836D),
    secondaryInk = Color(0xFF8A9C85),
    accent = Color(0xFFCE956F),
    accentInk = Color(0xFFCE956F),
    textPrimary = Color(0xFFEAE7DE),
    textSecondary = Color(0xFFAAA99F),
    textReading = Color(0xFFDEDACF),
    divider = Color(0xFF39423B),
    selection = Color(0x40CE956F),
    savedWordUnderline = Color(0x8071836D),
    markMeaning = Color(0x59D8B24A),
    markPronunciation = Color(0x7371836D),
    error = Color(0xFFD98A7C),
    isDark = true,
    highlightRose = Color(0x66A85F72), highlightBlue = Color(0x66517F9E), highlightLilac = Color(0x667A67A3),
)

val LocalVirgilColors = staticCompositionLocalOf { PaperAndForest }

/** Papel de livro envelhecido: fundo creme-amarelado, tinta marrom-escura. Menos brilho azul que o claro. */
val SepiaPaper = PaperAndForest.copy(
    background = Color(0xFFF1E4C8), surface = Color(0xFFF7EBD2), surfaceRaised = Color(0xFFFBF2DE), surfaceSunken = Color(0xFFE8D8B5),
    primary = Color(0xFF4A3A22), onPrimary = Color(0xFFFBF2DE), secondary = Color(0xFF8C7B55), secondaryInk = Color(0xFF6E5F3C),
    accent = Color(0xFFA9602F), accentInk = Color(0xFF8C4A1F),
    textPrimary = Color(0xFF3B2F1E), textSecondary = Color(0xFF6B5A3E), textReading = Color(0xFF3B2F1E),
    divider = Color(0xFFD9C79E), selection = Color(0x33A9602F), savedWordUnderline = Color(0x998C7B55),
    markMeaning = Color(0x66D9A441), markPronunciation = Color(0x4D8C7B55),
)

/** Cinza-azulado frio e neutro, para quem acha o creme quente demais. */
val MistGray = PaperAndForest.copy(
    background = Color(0xFFE9ECEE), surface = Color(0xFFF1F3F4), surfaceRaised = Color(0xFFF8F9FA), surfaceSunken = Color(0xFFDDE1E4),
    primary = Color(0xFF2F4552), onPrimary = Color(0xFFF8F9FA), secondary = Color(0xFF7A8C96), secondaryInk = Color(0xFF52666F),
    accent = Color(0xFFB0694A), accentInk = Color(0xFF954F33),
    textPrimary = Color(0xFF22282C), textSecondary = Color(0xFF59646B), textReading = Color(0xFF22282C),
    divider = Color(0xFFCBD1D5), selection = Color(0x33B0694A), savedWordUnderline = Color(0x997A8C96),
    markMeaning = Color(0x66E2B84C), markPronunciation = Color(0x4D7A8C96),
)

/** Escuro de cinza neutro (menos verde que o Midnight), contraste moderado para ler à noite. */
val GraphiteNight = MidnightLibrary.copy(
    background = Color(0xFF1E1F22), surface = Color(0xFF28292D), surfaceRaised = Color(0xFF303136), surfaceSunken = Color(0xFF17181A),
    primary = Color(0xFFB4C4AA), onPrimary = Color(0xFF1E1F22), secondary = Color(0xFF7D8B78), secondaryInk = Color(0xFF9BA995),
    textPrimary = Color(0xFFE6E4DE), textSecondary = Color(0xFFA9A8A2), textReading = Color(0xFFD3D1CA),
    divider = Color(0xFF3F4046), savedWordUnderline = Color(0x807D8B78), markPronunciation = Color(0x737D8B78),
)

/** Preto puro: telas OLED gastam menos e o fundo some. Texto levemente suavizado para não ofuscar. */
val PureBlack = MidnightLibrary.copy(
    background = Color(0xFF000000), surface = Color(0xFF0D0D0D), surfaceRaised = Color(0xFF181818), surfaceSunken = Color(0xFF000000),
    primary = Color(0xFFA9BDA0), onPrimary = Color(0xFF000000),
    textPrimary = Color(0xFFDAD8D1), textSecondary = Color(0xFF9D9C95), textReading = Color(0xFFC4C2BB),
    divider = Color(0xFF2A2A2A),
)

fun paletteFor(mode: app.virgil.core.model.ThemeMode, systemDark: Boolean): VirgilColors = when (mode) {
    app.virgil.core.model.ThemeMode.System -> if (systemDark) MidnightLibrary else PaperAndForest
    app.virgil.core.model.ThemeMode.Light -> PaperAndForest
    app.virgil.core.model.ThemeMode.Sepia -> SepiaPaper
    app.virgil.core.model.ThemeMode.Mist -> MistGray
    app.virgil.core.model.ThemeMode.Dark -> MidnightLibrary
    app.virgil.core.model.ThemeMode.Graphite -> GraphiteNight
    app.virgil.core.model.ThemeMode.Black -> PureBlack
}
