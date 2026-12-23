package br.com.cido.core.domain.model

/**
 * Pure-Kotlin WCAG 2.1 contrast calculation for ARGB colors (never used for money/quantities).
 */
object WcagContrast {
    fun relativeLuminance(argb: Long): Double {
        val r = channelToLinear(((argb shr 16) and 0xFFL).toInt())
        val g = channelToLinear(((argb shr 8) and 0xFFL).toInt())
        val b = channelToLinear((argb and 0xFFL).toInt())
        return (0.2126 * r) + (0.7152 * g) + (0.0722 * b)
    }

    fun contrastRatio(foregroundArgb: Long, backgroundArgb: Long): Double {
        val l1 = relativeLuminance(foregroundArgb)
        val l2 = relativeLuminance(backgroundArgb)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun channelToLinear(channel: Int): Double {
        val normalized = channel / 255.0
        return if (normalized <= 0.03928) {
            normalized / 12.92
        } else {
            Math.pow((normalized + 0.055) / 1.055, 2.4)
        }
    }
}

data class PresetAccentSpec(
    val preset: ThemePreset,
    val labelPtBr: String,
    val primaryLight: Long,
    val primaryDark: Long,
    val secondaryContainerLight: Long,
    val onSecondaryContainerLight: Long,
    val secondaryContainerDark: Long,
    val onSecondaryContainerDark: Long,
)

data class AccentColors(
    val primary: Long, val onPrimary: Long,
    val primaryContainer: Long, val onPrimaryContainer: Long,
    val heroGradientStart: Long, val heroGradientEnd: Long, val heroOnContent: Long,
    val surfaceTint: Long,
)

object AccentColorGenerator {
    val presets: List<PresetAccentSpec> = listOf(
        PresetAccentSpec(
            preset = ThemePreset.SLATE_INDIGO,
            labelPtBr = "Índigo-Ardósia",
            primaryLight = 0xFF1E3A5F,
            primaryDark = 0xFF7AA8DE,
            secondaryContainerLight = 0xFFE1E9F4,
            onSecondaryContainerLight = 0xFF152944,
            secondaryContainerDark = 0xFF1E2E42,
            onSecondaryContainerDark = 0xFFC4DCF7,
        ),
        PresetAccentSpec(
            preset = ThemePreset.DEEP_EMERALD,
            labelPtBr = "Esmeralda Profunda",
            primaryLight = 0xFF0F6B5B,
            primaryDark = 0xFF4CC3A8,
            secondaryContainerLight = 0xFFDDF0EC,
            onSecondaryContainerLight = 0xFF0A473C,
            secondaryContainerDark = 0xFF14312B,
            onSecondaryContainerDark = 0xFFAEE6D8,
        ),
        PresetAccentSpec(
            preset = ThemePreset.PETROL_SAND,
            labelPtBr = "Petróleo & Grafite",
            primaryLight = 0xFF1F5666,
            primaryDark = 0xFF75BFD4,
            secondaryContainerLight = 0xFFDFEBF0,
            onSecondaryContainerLight = 0xFF123A46,
            secondaryContainerDark = 0xFF172C33,
            onSecondaryContainerDark = 0xFFB2DFEC,
        ),
        PresetAccentSpec(
            preset = ThemePreset.MONOCHROME,
            labelPtBr = "Grafite Neutro",
            primaryLight = 0xFF24292F,
            primaryDark = 0xFFD0D7DE,
            secondaryContainerLight = 0xFFE4E8ED,
            onSecondaryContainerLight = 0xFF1B2026,
            secondaryContainerDark = 0xFF282E37,
            onSecondaryContainerDark = 0xFFE2E7EE,
        ),
        PresetAccentSpec(
            preset = ThemePreset.SOBER_PLUM,
            labelPtBr = "Ameixa Sóbria",
            primaryLight = 0xFF5B3758,
            primaryDark = 0xFFCFA2CB,
            secondaryContainerLight = 0xFFEDE2EC,
            onSecondaryContainerLight = 0xFF3E223C,
            secondaryContainerDark = 0xFF332132,
            onSecondaryContainerDark = 0xFFEBCDE8,
        ),
    )

    private const val WHITE = 0xffffffffL
    private const val BLACK = 0xff000000L

    fun mix(base: Long, tint: Long, percent: Int): Long {
        var result = BLACK
        for (shift in 0..16 step 8) {
            val a = (base shr shift) and 255L
            val b = (tint shr shift) and 255L
            result = result or (((a * (100 - percent) + b * percent + 50) / 100) shl shift)
        }
        return result
    }

    fun generate(preset: ThemePreset, atmosphere: SurfaceAtmosphere, customArgb: Long? = null): AccentColors {
        val spec = presets.first { it.preset == preset }
        val dark = atmosphere.dark
        val seed = customArgb ?: if (dark) spec.primaryDark else spec.primaryLight
        val ink = if (dark) BLACK else WHITE
        val pole = if (dark) WHITE else BLACK
        // Bound the palette against the least contrasting neutral, including tinted cards.
        val surface = if (dark) 0xff30343bL else 0xffe4ded4L
        val primary = (0..100).firstNotNullOf { step ->
            mix(seed, pole, step).takeIf { WcagContrast.contrastRatio(it, surface) >= 4.5 }
        }
        val container = mix(ink, primary, if (dark) 22 else 13)
        // Both ends move monotonically toward the same pole, preserving contrast along the ramp.
        val end = mix(primary, pole, if (atmosphere == SurfaceAtmosphere.WARM_PAPER) 28 else 18)
        return AccentColors(primary, ink, container, pole, primary, end, ink, mix(ink, primary, 4))
    }
}
