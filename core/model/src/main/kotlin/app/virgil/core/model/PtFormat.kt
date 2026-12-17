package app.virgil.core.model

import java.text.NumberFormat
import java.util.Locale

/**
 * Números como o leitor brasileiro escreve (vírgula decimal, ponto de milhar), independentemente do idioma do aparelho:
 * a interface do Virgil é em pt-BR. Tamanhos em base 1000 (MB = 1 000 000 bytes), como o Android mostra no armazenamento.
 */
object PtFormat {
    val locale: Locale = Locale.forLanguageTag("pt-BR")

    /** "0 B", "512 KB", "4,3 MB", "1,13 GB". */
    fun bytes(b: Long): String = when {
        b >= 1_000_000_000 -> String.format(locale, "%.2f GB", b / 1e9)
        b >= 1_000_000 -> String.format(locale, "%.1f MB", b / 1e6)
        b >= 1_000 -> "${b / 1_000} KB"
        else -> "$b B"
    }

    /** Até [maxDigits] casas, sem zeros sobrando: 0,9 · 1,25 · 1. */
    fun decimal(x: Double, maxDigits: Int = 1): String =
        NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = 0; maximumFractionDigits = maxDigits }.format(x)

    /** 92.233 */
    fun thousands(n: Long): String = NumberFormat.getIntegerInstance(locale).format(n)
}
