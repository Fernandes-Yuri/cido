package br.com.jotta.core.designsystem.theme

import br.com.jotta.core.domain.model.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Test

class JotaThemeTokensTest {
    @Test
    fun `defines all five curated presets with slate indigo default`() {
        assertEquals(ThemePreset.SLATE_INDIGO, JotaThemeTokens.defaultPreset)
        assertEquals(5, JotaThemeTokens.presets.size)
        assertEquals(ThemePreset.entries.toSet(), JotaThemeTokens.presets.map { it.preset }.toSet())
    }

    @Test
    fun `protected semantic tokens match specification`() {
        assertEquals(0xFF1B7F4B, JotaThemeTokens.lightSemantics.income)
        assertEquals(0xFFB83B3B, JotaThemeTokens.lightSemantics.expense)
        assertEquals(0xFFA45E0A, JotaThemeTokens.lightSemantics.warning)
        assertEquals(0xFF52D18E, JotaThemeTokens.darkSemantics.income)
        assertEquals(0xFFEE7A7A, JotaThemeTokens.darkSemantics.expense)
    }
}
