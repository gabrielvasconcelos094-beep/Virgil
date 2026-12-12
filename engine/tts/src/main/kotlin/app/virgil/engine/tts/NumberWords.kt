package app.virgil.engine.tts

import app.virgil.core.model.Language

/**
 * Números por extenso, para vozes que só leem letras (MMS descarta dígitos). Cobre inteiros de 0 a 999 999 999;
 * acima disso (e em números com separadores atípicos) lê dígito a dígito. É cardinal: "1815" vira "mil oitocentos e quinze",
 * correto como ano em francês, espanhol e português; em inglês anos de quatro dígitos são lidos aos pares.
 */
object NumberWords {
    fun spell(n: Long, language: Language): String {
        if (n < 0) return spell(-n, language)
        if (n >= 1_000_000_000L) return n.toString().map { spell((it - '0').toLong(), language) }.joinToString(" ")
        return when (language) {
            Language.EN_GB -> en(n)
            Language.FR -> fr(n)
            Language.DE -> de(n)
            Language.ES -> es(n)
            Language.PT_BR -> pt(n)
            Language.IT -> en(n) // sem voz neural para italiano; nunca chamado
        }
    }

    /** "1815" → "eighteen fifteen" (ano, só inglês). */
    fun spellYear(n: Int): String? {
        if (n !in 1100..2099 || (n in 2000..2009)) return null
        val a = n / 100; val b = n % 100
        return when {
            b == 0 -> en(a.toLong()) + " hundred"
            b < 10 -> en(a.toLong()) + " oh " + en(b.toLong())
            else -> en(a.toLong()) + " " + en(b.toLong())
        }
    }

    // ---------------------------------------------------------------- inglês
    private val enU = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val enT = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private fun en(n: Long): String = when {
        n < 20 -> enU[n.toInt()]
        n < 100 -> enT[(n / 10).toInt()] + if (n % 10 > 0) "-" + enU[(n % 10).toInt()] else ""
        n < 1000 -> enU[(n / 100).toInt()] + " hundred" + if (n % 100 > 0) " and " + en(n % 100) else ""
        n < 1_000_000 -> en(n / 1000) + " thousand" + if (n % 1000 > 0) (if (n % 1000 < 100) " and " else " ") + en(n % 1000) else ""
        else -> en(n / 1_000_000) + " million" + if (n % 1_000_000 > 0) " " + en(n % 1_000_000) else ""
    }

    // ---------------------------------------------------------------- francês
    private val frU = listOf("zéro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize", "dix-sept", "dix-huit", "dix-neuf")
    private val frT = listOf("", "", "vingt", "trente", "quarante", "cinquante", "soixante")
    private fun fr(n: Long, plural: Boolean = true): String = when {
        n < 20 -> frU[n.toInt()]
        n < 70 -> {
            val t = frT[(n / 10).toInt()]; val u = (n % 10).toInt()
            when (u) { 0 -> t; 1 -> "$t et un"; else -> "$t-${frU[u]}" }
        }
        n < 80 -> if (n == 71L) "soixante et onze" else "soixante-" + frU[(n - 60).toInt()]
        n < 100 -> if (n == 80L) (if (plural) "quatre-vingts" else "quatre-vingt") else "quatre-vingt-" + frU[(n - 80).toInt()]
        n < 1000 -> {
            val h = (n / 100).toInt(); val r = n % 100
            val head = if (h == 1) "cent" else frU[h] + (if (r == 0L && plural) " cents" else " cent")
            if (r == 0L) head else head + " " + fr(r, plural)
        }
        n < 1_000_000 -> {
            val k = n / 1000; val r = n % 1000
            val head = if (k == 1L) "mille" else fr(k, plural = false) + " mille"
            if (r == 0L) head else head + " " + fr(r, plural)
        }
        else -> {
            val m = n / 1_000_000; val r = n % 1_000_000
            val head = fr(m, plural = false) + if (m == 1L) " million" else " millions"
            if (r == 0L) head else head + " " + fr(r, plural)
        }
    }

    // ---------------------------------------------------------------- alemão
    private val deU = listOf("null", "eins", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf", "dreizehn", "vierzehn", "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn")
    private val deT = listOf("", "", "zwanzig", "dreißig", "vierzig", "fünfzig", "sechzig", "siebzig", "achtzig", "neunzig")
    private fun de(n: Long, attach: Boolean = false): String = when {
        n < 20 -> if (n == 1L && attach) "ein" else deU[n.toInt()]
        n < 100 -> {
            val u = (n % 10).toInt(); val t = deT[(n / 10).toInt()]
            if (u == 0) t else (if (u == 1) "ein" else deU[u]) + "und" + t
        }
        n < 1000 -> { val r = n % 100; de(n / 100, true) + "hundert" + if (r > 0) de(r, attach) else "" }
        n < 1_000_000 -> { val r = n % 1000; de(n / 1000, true) + "tausend" + if (r > 0) de(r, attach) else "" }
        else -> {
            val m = n / 1_000_000; val r = n % 1_000_000
            (if (m == 1L) "eine Million" else de(m, true) + " Millionen") + if (r > 0) " " + de(r, attach) else ""
        }
    }

    // ---------------------------------------------------------------- espanhol
    private val esU = listOf("cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once", "doce", "trece", "catorce", "quince", "dieciséis", "diecisiete", "dieciocho", "diecinueve", "veinte", "veintiuno", "veintidós", "veintitrés", "veinticuatro", "veinticinco", "veintiséis", "veintisiete", "veintiocho", "veintinueve")
    private val esT = listOf("", "", "", "treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa")
    private val esH = listOf("", "ciento", "doscientos", "trescientos", "cuatrocientos", "quinientos", "seiscientos", "setecientos", "ochocientos", "novecientos")
    private fun es(n: Long, apocope: Boolean = false): String = when {
        n < 30 -> if (apocope && n == 1L) "un" else if (apocope && n == 21L) "veintiún" else esU[n.toInt()]
        n < 100 -> { val u = (n % 10).toInt(); esT[(n / 10).toInt()] + if (u > 0) " y " + (if (apocope && u == 1) "un" else esU[u]) else "" }
        n < 1000 -> if (n == 100L) "cien" else esH[(n / 100).toInt()] + if (n % 100 > 0) " " + es(n % 100, apocope) else ""
        n < 1_000_000 -> (if (n / 1000 == 1L) "mil" else es(n / 1000, true) + " mil") + if (n % 1000 > 0) " " + es(n % 1000) else ""
        else -> { val m = n / 1_000_000; (if (m == 1L) "un millón" else es(m, true) + " millones") + if (n % 1_000_000 > 0) " " + es(n % 1_000_000) else "" }
    }

    // ---------------------------------------------------------------- português
    private val ptU = listOf("zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze", "treze", "catorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove")
    private val ptT = listOf("", "", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa")
    private val ptH = listOf("", "cento", "duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos", "novecentos")
    private fun pt(n: Long): String = when {
        n < 20 -> ptU[n.toInt()]
        n < 100 -> ptT[(n / 10).toInt()] + if (n % 10 > 0) " e " + ptU[(n % 10).toInt()] else ""
        n < 1000 -> if (n == 100L) "cem" else ptH[(n / 100).toInt()] + if (n % 100 > 0) " e " + pt(n % 100) else ""
        n < 1_000_000 -> {
            val k = n / 1000; val r = n % 1000
            val head = if (k == 1L) "mil" else pt(k) + " mil"
            if (r == 0L) head else head + (if (r < 100 || r % 100 == 0L) " e " else " ") + pt(r)
        }
        else -> {
            val m = n / 1_000_000; val r = n % 1_000_000
            val head = if (m == 1L) "um milhão" else pt(m) + " milhões"
            if (r == 0L) head else head + (if (r < 100 || r % 100 == 0L) " e " else " ") + pt(r)
        }
    }
}
