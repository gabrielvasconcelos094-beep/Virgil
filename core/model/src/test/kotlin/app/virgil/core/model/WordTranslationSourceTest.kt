package app.virgil.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WordTranslationSourceTest {
    @Test fun `o padrao e a IA do aparelho`() {
        assertThat(AppPreferences().wordSource).isEqualTo(WordTranslationSource.Ai)
    }

    @Test fun `IA roda com ou sem verbete quando ha modelo`() {
        assertThat(WordTranslationSource.Ai.plan(hasEntry = true, aiReady = true)).isEqualTo(WordPlan.RunAi)
        assertThat(WordTranslationSource.Ai.plan(hasEntry = false, aiReady = true)).isEqualTo(WordPlan.RunAi)
    }

    @Test fun `IA sem modelo usa o verbete se existir`() {
        assertThat(WordTranslationSource.Ai.plan(hasEntry = true, aiReady = false)).isEqualTo(WordPlan.UseDictionary)
        assertThat(WordTranslationSource.Ai.plan(hasEntry = false, aiReady = false)).isEqualTo(WordPlan.RunAi) // mostra "sem modelo"
    }

    @Test fun `dicionario nunca chama a IA sozinho`() {
        assertThat(WordTranslationSource.Dictionary.plan(true, true)).isEqualTo(WordPlan.UseDictionary)
        assertThat(WordTranslationSource.Dictionary.plan(false, true)).isEqualTo(WordPlan.Nothing)
    }

    @Test fun `desligada nao faz nada`() {
        for (hit in listOf(true, false)) for (ai in listOf(true, false))
            assertThat(WordTranslationSource.Off.plan(hit, ai)).isEqualTo(WordPlan.Nothing)
    }
}
