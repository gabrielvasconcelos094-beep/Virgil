package app.virgil.engine.tts

import app.virgil.core.model.Language
import java.text.Normalizer

/**
 * Prepara o texto para vozes que só conhecem letras (MMS): converte números e abreviações comuns em palavras e troca
 * a pontuação que o modelo não tem por espaços. Tudo que ainda ficar fora do vocabulário é descartado pelo
 * tokenizador — e contado em [MmsTokenizer.dropped] para a interface poder avisar.
 */
object SpeechNormalizer {
    private val abbreviations: Map<Language, Map<String, String>> = mapOf(
        Language.FR to mapOf("M." to "monsieur", "Mme" to "madame", "Mlle" to "mademoiselle", "Dr" to "docteur", "St" to "saint", "Ste" to "sainte", "p." to "page", "etc." to "et cetera"),
        Language.EN_GB to mapOf("Mr." to "mister", "Mrs." to "missus", "Ms." to "miz", "Dr." to "doctor", "St." to "saint", "Mr" to "mister", "Mrs" to "missus", "Dr" to "doctor", "etc." to "et cetera", "vs." to "versus"),
        Language.DE to mapOf("Hr." to "Herr", "Fr." to "Frau", "Dr." to "Doktor", "Nr." to "Nummer", "z.B." to "zum Beispiel", "usw." to "und so weiter", "bzw." to "beziehungsweise"),
        Language.ES to mapOf("Sr." to "señor", "Sra." to "señora", "Srta." to "señorita", "Dr." to "doctor", "Dra." to "doctora", "etc." to "etcétera", "Ud." to "usted", "Uds." to "ustedes"),
        Language.PT_BR to mapOf("Sr." to "senhor", "Sra." to "senhora", "Srta." to "senhorita", "Dr." to "doutor", "Dra." to "doutora", "etc." to "et cetera", "Ex.ª" to "excelência"),
    )
    private val number = Regex("\\d+(?:[.\\u00A0\\u202F]\\d{3})*(?:[.,]\\d+)?")

    fun normalize(text: String, language: Language): String {
        var s = Normalizer.normalize(text, Normalizer.Form.NFC)
        s = s.replace('’', '\'').replace('‘', '\'').replace('`', '\'')
        abbreviations[language]?.forEach { (abbr, full) ->
            s = s.replace(Regex("(?<![\\p{L}])" + Regex.escape(abbr) + "(?![\\p{L}])"), full)
        }
        s = number.replace(s) { m -> spellNumber(m.value, language) }
        // "—", "–", "…", aspas, parênteses… não existem no vocabulário: viram espaço (a pausa vem do trecho, não do símbolo).
        s = s.replace('\u00A0', ' ').replace(Regex("[—–…«»“”\"()\\[\\]/_*#]"), " ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun spellNumber(raw: String, language: Language): String {
        val thousands = Regex("^\\d{1,3}([.\\u00A0\\u202F]\\d{3})+$").matches(raw)
        val sepAt = if (thousands) -1 else raw.indexOfLast { it == '.' || it == ',' }
        val intPart = (if (sepAt >= 0) raw.substring(0, sepAt) else raw).filter { it.isDigit() }
        val frac = if (sepAt >= 0) raw.substring(sepAt + 1) else ""
        val n = intPart.toLongOrNull() ?: return intPart.map { NumberWords.spell((it - '0').toLong(), language) }.joinToString(" ")
        val year = if (language == Language.EN_GB && sepAt < 0 && intPart.length == 4) NumberWords.spellYear(n.toInt()) else null
        val base = year ?: NumberWords.spell(n, language)
        if (frac.isEmpty()) return base
        val sep = when (language) { Language.EN_GB -> "point"; Language.FR -> "virgule"; Language.DE -> "Komma"; Language.ES -> "coma"; else -> "vírgula" }
        return "$base $sep " + frac.map { NumberWords.spell((it - '0').toLong(), language) }.joinToString(" ")
    }
}
