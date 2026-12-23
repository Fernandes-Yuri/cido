package br.com.cido.core.designsystem.theme

import br.com.cido.core.domain.model.*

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

/**
 * White-label Design System tokens ("Cofre Silencioso") with locked financial semantics.
 */
object CidoThemeTokens {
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

    val presets = AccentColorGenerator.presets

    fun neutrals(atmosphere: SurfaceAtmosphere) = when (atmosphere) {
        SurfaceAtmosphere.EDITORIAL_LIGHT -> lightNeutrals
        SurfaceAtmosphere.WARM_PAPER -> lightNeutrals.copy(
            bgCanvas = 0xFFFAF5EB, bgSurface = 0xFFFFFDF7, bgSurfaceMuted = 0xFFF2EBDD,
            borderHairline = 0xFFE5DAC6, textPrimary = 0xFF292219, textSecondary = 0xFF625849,
        )
        SurfaceAtmosphere.SLATE_DARK -> darkNeutrals
        SurfaceAtmosphere.PURE_AMOLED -> darkNeutrals.copy(
            bgCanvas = 0xFF000000, bgSurface = 0xFF101010, bgSurfaceMuted = 0xFF1B1B1B,
            borderHairline = 0xFF343434,
        )
    }

    fun accentFor(preset: ThemePreset): PresetAccentSpec =
        presets.first { it.preset == preset }
}
