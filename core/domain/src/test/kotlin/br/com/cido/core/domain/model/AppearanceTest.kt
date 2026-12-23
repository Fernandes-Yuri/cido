package br.com.cido.core.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test fun layoutRetainsOrderVisibilityAndAddsMissingBlocks() {
        val parsed = DashboardLayoutConfig.parse("""["GOALS","-KPIS","GOALS","FUTURE"]""")
        assertEquals(BlockSetting(DashboardBlock.GOALS), parsed.items.first())
        assertEquals(BlockSetting(DashboardBlock.KPIS, false), parsed.items[1])
        assertEquals(DashboardBlock.entries.size, parsed.items.size)
        assertEquals(parsed, DashboardLayoutConfig.parse(parsed.toJson()))
        listOf(null, "", "{}", "[42]", """["GOALS",]""", "x".repeat(1025)).forEach {
            assertEquals(DashboardLayoutConfig(), DashboardLayoutConfig.parse(it))
        }
    }

    @Test fun textContrastAcrossGradients() {
        val hues = listOf(0xffff0000L, 0xffffff00L, 0xff00ff00L, 0xff00ffffL, 0xff0000ffL, 0xffff00ffL)
        val samples = (0..23).map {
            AccentColorGenerator.mix(hues[it / 4], hues[(it / 4 + 1) % 6], 25 * (it % 4))
        } + listOf(0L, 0xffffffffL, 0xff777777L, null)
        fun readable(ink: Long, background: Long) {
            assertTrue(WcagContrast.contrastRatio(ink, background) >= 4.5)
        }
        for (scene in SurfaceAtmosphere.entries) for (preset in ThemePreset.entries) for (color in samples) {
            val result = AccentColorGenerator.generate(preset, scene, color)
            readable(result.onPrimary, result.primary)
            readable(result.onPrimaryContainer, result.primaryContainer)
            readable(result.primary, result.surfaceTint)
            for (point in 0..100 step 5) {
                readable(result.heroOnContent, AccentColorGenerator.mix(result.heroGradientStart, result.heroGradientEnd, point))
            }
        }
    }
}
