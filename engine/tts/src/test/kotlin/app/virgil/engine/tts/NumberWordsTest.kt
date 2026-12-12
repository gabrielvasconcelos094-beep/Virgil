package app.virgil.engine.tts

import app.virgil.core.model.Language
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NumberWordsTest {
    private fun s(n: Long, l: Language) = NumberWords.spell(n, l)

    @Test fun frances() {
        assertThat(s(0, Language.FR)).isEqualTo("zéro")
        assertThat(s(21, Language.FR)).isEqualTo("vingt et un")
        assertThat(s(71, Language.FR)).isEqualTo("soixante et onze")
        assertThat(s(80, Language.FR)).isEqualTo("quatre-vingts")
        assertThat(s(91, Language.FR)).isEqualTo("quatre-vingt-onze")
        assertThat(s(200, Language.FR)).isEqualTo("deux cents")
        assertThat(s(1815, Language.FR)).isEqualTo("mille huit cent quinze")
        assertThat(s(80_000, Language.FR)).isEqualTo("quatre-vingt mille")
        assertThat(s(2_000_000, Language.FR)).isEqualTo("deux millions")
    }

    @Test fun ingles() {
        assertThat(s(42, Language.EN_GB)).isEqualTo("forty-two")
        assertThat(s(105, Language.EN_GB)).isEqualTo("one hundred and five")
        assertThat(s(1815, Language.EN_GB)).isEqualTo("one thousand eight hundred and fifteen")
        assertThat(NumberWords.spellYear(1815)).isEqualTo("eighteen fifteen")
        assertThat(NumberWords.spellYear(1900)).isEqualTo("nineteen hundred")
        assertThat(NumberWords.spellYear(1905)).isEqualTo("nineteen oh five")
        assertThat(NumberWords.spellYear(2005)).isNull()
    }

    @Test fun alemao() {
        assertThat(s(21, Language.DE)).isEqualTo("einundzwanzig")
        assertThat(s(100, Language.DE)).isEqualTo("einhundert")
        assertThat(s(1815, Language.DE)).isEqualTo("eintausendachthundertfünfzehn")
        assertThat(s(1, Language.DE)).isEqualTo("eins")
    }

    @Test fun espanhol() {
        assertThat(s(21, Language.ES)).isEqualTo("veintiuno")
        assertThat(s(35, Language.ES)).isEqualTo("treinta y cinco")
        assertThat(s(100, Language.ES)).isEqualTo("cien")
        assertThat(s(1815, Language.ES)).isEqualTo("mil ochocientos quince")
        assertThat(s(21_000, Language.ES)).isEqualTo("veintiún mil")
    }

    @Test fun portugues() {
        assertThat(s(100, Language.PT_BR)).isEqualTo("cem")
        assertThat(s(101, Language.PT_BR)).isEqualTo("cento e um")
        assertThat(s(1815, Language.PT_BR)).isEqualTo("mil oitocentos e quinze")
        assertThat(s(1100, Language.PT_BR)).isEqualTo("mil e cem")
        assertThat(s(2_500_000, Language.PT_BR)).isEqualTo("dois milhões e quinhentos mil")
    }

    @Test fun numeroGrandeVaiDigitoADigito() {
        assertThat(s(1_000_000_000L, Language.PT_BR)).startsWith("um zero")
    }
}
