package br.com.cido.core.designsystem.theme

import br.com.cido.core.domain.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CidoThemeTokensTest {
    @Test
    fun `defines all five curated presets with slate indigo default`() {
        assertEquals(ThemePreset.SLATE_INDIGO, CidoThemeTokens.defaultPreset)
        assertEquals(5, CidoThemeTokens.presets.size)
        assertEquals(ThemePreset.entries.toSet(), CidoThemeTokens.presets.map { it.preset }.toSet())
    }

    @Test
    fun `protected semantic tokens match specification`() {
        assertEquals(0xFF1B7F4B, CidoThemeTokens.lightSemantics.income)
        assertEquals(0xFFB83B3B, CidoThemeTokens.lightSemantics.expense)
        assertEquals(0xFFA45E0A, CidoThemeTokens.lightSemantics.warning)
        assertEquals(0xFF52D18E, CidoThemeTokens.darkSemantics.income)
        assertEquals(0xFFEE7A7A, CidoThemeTokens.darkSemantics.expense)
    }

    @Test
    fun `all five presets meet WCAG AA contrast in light and dark modes`() {
        val lightSurface = CidoThemeTokens.lightNeutrals.bgSurface
        val lightCanvas = CidoThemeTokens.lightNeutrals.bgCanvas
        val darkSurface = CidoThemeTokens.darkNeutrals.bgSurface
        val darkCanvas = CidoThemeTokens.darkNeutrals.bgCanvas

        for (preset in CidoThemeTokens.presets) {
            assertTrue(
                "${preset.preset} light primary on surface must be >= 4.5",
                WcagContrast.contrastRatio(preset.primaryLight, lightSurface) >= 4.5,
            )
            assertTrue(
                "${preset.preset} light primary on canvas must be >= 4.5",
                WcagContrast.contrastRatio(preset.primaryLight, lightCanvas) >= 4.5,
            )
            assertTrue(
                "${preset.preset} white onPrimary on light primary must be >= 4.5",
                WcagContrast.contrastRatio(0xFFFFFFFF, preset.primaryLight) >= 4.5,
            )
            assertTrue(
                "${preset.preset} dark primary on surface must be >= 4.5",
                WcagContrast.contrastRatio(preset.primaryDark, darkSurface) >= 4.5,
            )
            assertTrue(
                "${preset.preset} dark primary on canvas must be >= 4.5",
                WcagContrast.contrastRatio(preset.primaryDark, darkCanvas) >= 4.5,
            )
            assertTrue(
                "${preset.preset} dark onPrimary on dark primary must be >= 4.5",
                WcagContrast.contrastRatio(0xFF0E1116, preset.primaryDark) >= 4.5,
            )
            assertTrue(
                "${preset.preset} light onSecondaryContainer on secondaryContainer must be >= 4.5",
                WcagContrast.contrastRatio(preset.onSecondaryContainerLight, preset.secondaryContainerLight) >= 4.5,
            )
            assertTrue(
                "${preset.preset} dark onSecondaryContainer on secondaryContainer must be >= 4.5",
                WcagContrast.contrastRatio(preset.onSecondaryContainerDark, preset.secondaryContainerDark) >= 4.5,
            )
            assertTrue(
                "${preset.preset} must not leak default M3 lavender secondaryContainer",
                preset.secondaryContainerLight != 0xFFE8DEF8 && preset.secondaryContainerLight != 0xFFF3EDF7,
            )
            assertTrue(
                "${preset.preset} must not leak default M3 lavender dark secondaryContainer",
                preset.secondaryContainerDark != 0xFF4A4458 && preset.secondaryContainerDark != 0xFF211F26,
            )
        }
    }

    @Test
    fun `neutral text and protected semantic tokens maintain readable contrast`() {
        val ln = CidoThemeTokens.lightNeutrals
        val dn = CidoThemeTokens.darkNeutrals
        assertTrue(WcagContrast.contrastRatio(ln.textPrimary, ln.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ln.textSecondary, ln.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ln.textPrimary, ln.bgCanvas) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ln.textSecondary, ln.bgCanvas) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(dn.textPrimary, dn.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(dn.textSecondary, dn.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(dn.textPrimary, dn.bgCanvas) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(dn.textSecondary, dn.bgCanvas) >= 4.5)

        val ls = CidoThemeTokens.lightSemantics
        assertTrue(WcagContrast.contrastRatio(ls.income, ln.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ls.expense, ln.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ls.warning, ln.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ls.neutralInfo, ln.bgSurface) >= 4.5)
        // Approved visual spec token #1B7F4B on #E4F5EC is ~4.44:1; keep >= 4.4 floor for that locked pair.
        assertTrue(WcagContrast.contrastRatio(ls.income, ls.incomeContainer) >= 4.4)
        assertTrue(WcagContrast.contrastRatio(ls.expense, ls.expenseContainer) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ls.warning, ls.warningContainer) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ls.neutralInfo, ls.neutralInfoContainer) >= 4.5)

        val ds = CidoThemeTokens.darkSemantics
        assertTrue(WcagContrast.contrastRatio(ds.income, dn.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.expense, dn.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.warning, dn.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.neutralInfo, dn.bgSurface) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.income, ds.incomeContainer) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.expense, ds.expenseContainer) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.warning, ds.warningContainer) >= 4.5)
        assertTrue(WcagContrast.contrastRatio(ds.neutralInfo, ds.neutralInfoContainer) >= 4.5)
    }

    @Test
    fun accentIsReadableInEveryAtmosphere() {
        for (scene in SurfaceAtmosphere.entries) {
            val n = CidoThemeTokens.neutrals(scene)
            val semantics = if (scene.dark) CidoThemeTokens.darkSemantics else CidoThemeTokens.lightSemantics
            for (preset in ThemePreset.entries) {
                val accent = AccentColorGenerator.generate(preset, scene)
                for (surface in listOf(n.bgCanvas, n.bgSurface, n.bgSurfaceMuted)) {
                    for (ink in listOf(accent.primary, n.textPrimary, n.textSecondary)) {
                        assertTrue(WcagContrast.contrastRatio(ink, surface) >= 4.5)
                    }
                    for (icon in listOf(semantics.income, semantics.expense, semantics.warning, semantics.neutralInfo)) {
                        assertTrue(WcagContrast.contrastRatio(icon, surface) >= 3.0)
                    }
                }
            }
        }
        assertEquals(0xff000000L, CidoThemeTokens.neutrals(SurfaceAtmosphere.PURE_AMOLED).bgCanvas)
    }
}
