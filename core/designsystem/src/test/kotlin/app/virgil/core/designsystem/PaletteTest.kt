package app.virgil.core.designsystem

import app.virgil.core.designsystem.theme.paletteFor
import app.virgil.core.model.ThemeMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PaletteTest {
    private fun lin(v: Float) = if (v <= 0.03928f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    private fun lum(c: androidx.compose.ui.graphics.Color) = 0.2126f * lin(c.red) + 0.7152f * lin(c.green) + 0.0722f * lin(c.blue)
    private fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Float {
        val (hi, lo) = lum(a).coerceAtLeast(lum(b)) to lum(a).coerceAtMost(lum(b)); return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test fun todoTemaTemPaletaCoerenteComSeuModoEContrasteDeLeitura() {
        ThemeMode.entries.filter { it != ThemeMode.System }.forEach { m ->
            val p = paletteFor(m, systemDark = false)
            assertThat(p.isDark).isEqualTo(m.dark)
            assertThat(contrast(p.textReading, p.background)).isGreaterThan(7f)
            assertThat(contrast(p.textSecondary, p.background)).isGreaterThan(4.5f)
        }
        assertThat(paletteFor(ThemeMode.System, true).isDark).isTrue()
        assertThat(paletteFor(ThemeMode.System, false).isDark).isFalse()
        assertThat(ThemeMode.entries.map { paletteFor(it, false).background }.toSet().size).isAtLeast(6)
    }
}
