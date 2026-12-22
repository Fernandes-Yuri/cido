package br.com.jotta.core.designsystem.theme

import br.com.jotta.core.domain.model.ThemePreset

data class SemanticColorsSpec(
    val income: Long,
    val incomeContainer: Long,
    val expense: Long,
    val expenseContainer: Long,
    val warning: Long,
    val warningContainer: Long,
    val neutralInfo: Long,
    val neutralInfoContainer: Long,
)

data class NeutralColorsSpec(
    val bgCanvas: Long,
    val bgSurface: Long,
    val bgSurfaceMuted: Long,
    val borderHairline: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val textDisabled: Long,
)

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

/**
 * White-label Design System tokens ("Cofre Silencioso") with locked financial semantics.
 */
object JotaThemeTokens {
    val defaultPreset: ThemePreset = ThemePreset.SLATE_INDIGO

    val lightNeutrals = NeutralColorsSpec(
        bgCanvas = 0xFFF6F7F9,
        bgSurface = 0xFFFFFFFF,
        bgSurfaceMuted = 0xFFECEFF3,
        borderHairline = 0xFFD9DFE7,
        textPrimary = 0xFF11161D,
        textSecondary = 0xFF526071,
        textDisabled = 0xFF8A96A6,
    )

    val darkNeutrals = NeutralColorsSpec(
        bgCanvas = 0xFF0E1116,
        bgSurface = 0xFF161B22,
        bgSurfaceMuted = 0xFF1F2630,
        borderHairline = 0xFF2B3440,
        textPrimary = 0xFFE9EEF4,
        textSecondary = 0xFF9AA6B5,
        textDisabled = 0xFF626E7D,
    )

    val lightSemantics = SemanticColorsSpec(
        income = 0xFF1B7F4B,
        incomeContainer = 0xFFE4F5EC,
        expense = 0xFFB83B3B,
        expenseContainer = 0xFFFBEAEA,
        warning = 0xFFA45E0A,
        warningContainer = 0xFFFDF2E2,
        neutralInfo = 0xFF2D587F,
        neutralInfoContainer = 0xFFE6EFF7,
    )

    val darkSemantics = SemanticColorsSpec(
        income = 0xFF52D18E,
        incomeContainer = 0xFF123022,
        expense = 0xFFEE7A7A,
        expenseContainer = 0xFF36191A,
        warning = 0xFFF0B04C,
        warningContainer = 0xFF332510,
        neutralInfo = 0xFF7FB3E0,
        neutralInfoContainer = 0xFF172738,
    )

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

    fun accentFor(preset: ThemePreset): PresetAccentSpec =
        presets.first { it.preset == preset }
}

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
