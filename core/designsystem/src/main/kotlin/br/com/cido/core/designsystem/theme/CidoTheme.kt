package br.com.cido.core.designsystem.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import br.com.cido.core.domain.model.*
import androidx.compose.runtime.remember

data class CidoSemanticPalette(
    val income: Color,
    val incomeContainer: Color,
    val expense: Color,
    val expenseContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val neutralInfo: Color,
    val neutralInfoContainer: Color,
)

data class CidoNeutralPalette(
    val bgCanvas: Color,
    val bgSurface: Color,
    val bgSurfaceMuted: Color,
    val borderHairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
)

private fun SemanticColorsSpec.toCompose(): CidoSemanticPalette = CidoSemanticPalette(
    income = Color(income),
    incomeContainer = Color(incomeContainer),
    expense = Color(expense),
    expenseContainer = Color(expenseContainer),
    warning = Color(warning),
    warningContainer = Color(warningContainer),
    neutralInfo = Color(neutralInfo),
    neutralInfoContainer = Color(neutralInfoContainer),
)

private fun NeutralColorsSpec.toCompose(): CidoNeutralPalette = CidoNeutralPalette(
    bgCanvas = Color(bgCanvas),
    bgSurface = Color(bgSurface),
    bgSurfaceMuted = Color(bgSurfaceMuted),
    borderHairline = Color(borderHairline),
    textPrimary = Color(textPrimary),
    textSecondary = Color(textSecondary),
    textDisabled = Color(textDisabled),
)

val LocalCidoSemantics = staticCompositionLocalOf {
    CidoThemeTokens.lightSemantics.toCompose()
}

val LocalCidoNeutrals = staticCompositionLocalOf {
    CidoThemeTokens.lightNeutrals.toCompose()
}

data class CidoVisualStyle(
    val atmosphere: SurfaceAtmosphere,
    val cardStyle: CardVisualStyle,
    val density: UiDensity,
    val heroColors: List<Color>,
    val heroOnContent: Color,
    val accentTint: Color,
)

val LocalCidoVisualStyle = staticCompositionLocalOf<CidoVisualStyle> { error("CidoTheme ausente") }

object CidoTheme {
    val semantics: CidoSemanticPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalCidoSemantics.current

    val neutrals: CidoNeutralPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalCidoNeutrals.current
}

@Composable
fun CidoTheme(
    preset: ThemePreset = CidoThemeTokens.defaultPreset,
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColorEnabled: Boolean = false,
    atmosphere: SurfaceAtmosphere? = null,
    cardStyle: CardVisualStyle = CardVisualStyle.SOFT_ELEVATED,
    density: UiDensity = UiDensity.COMFORTABLE,
    customArgb: Long? = null,
    updateSystemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    val isDark = atmosphere?.dark ?: when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val view = LocalView.current
    val scene = atmosphere ?: if (isDark) SurfaceAtmosphere.SLATE_DARK else SurfaceAtmosphere.EDITORIAL_LIGHT
    val seed = if (dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val scheme = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        scheme.primary.toArgb().toLong() and 0xffffffffL
    } else customArgb
    val accent = remember(preset, scene, seed) { AccentColorGenerator.generate(preset, scene, seed) }
    val neutrals = CidoThemeTokens.neutrals(scene)
    val semantics = if (isDark) CidoThemeTokens.darkSemantics else CidoThemeTokens.lightSemantics
    val visual = CidoVisualStyle(
        scene, cardStyle, density, listOf(Color(accent.heroGradientStart), Color(accent.heroGradientEnd)),
        Color(accent.heroOnContent), Color(accent.surfaceTint),
    )
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    val colorScheme = base.copy(
        primary = Color(accent.primary), onPrimary = Color(accent.onPrimary),
        primaryContainer = Color(accent.primaryContainer), onPrimaryContainer = Color(accent.onPrimaryContainer),
        secondary = Color(accent.primary), onSecondary = Color(accent.onPrimary),
        secondaryContainer = Color(accent.primaryContainer), onSecondaryContainer = Color(accent.onPrimaryContainer),
        tertiary = Color(semantics.neutralInfo), onTertiary = Color(accent.onPrimary),
        tertiaryContainer = Color(semantics.neutralInfoContainer), onTertiaryContainer = Color(neutrals.textPrimary),
        background = Color(neutrals.bgCanvas), onBackground = Color(neutrals.textPrimary),
        surface = Color(neutrals.bgSurface), surfaceVariant = Color(neutrals.bgSurfaceMuted),
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color(neutrals.bgSurface), surfaceContainerLow = Color(neutrals.bgCanvas),
        surfaceContainer = Color(neutrals.bgSurface), surfaceContainerHigh = Color(neutrals.bgSurfaceMuted),
        surfaceContainerHighest = Color(neutrals.bgSurfaceMuted),
        outline = Color(neutrals.textSecondary), outlineVariant = Color(neutrals.borderHairline),
        onSurface = Color(neutrals.textPrimary), onSurfaceVariant = Color(neutrals.textSecondary),
        error = Color(semantics.expense), errorContainer = Color(semantics.expenseContainer),
        onError = Color(accent.onPrimary), onErrorContainer = Color(neutrals.textPrimary),
    )

    if (updateSystemBars && !view.isInEditMode) {
        SideEffect {
            val activity = context.findActivity() ?: return@SideEffect
            val window = activity.window
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                @Suppress("DEPRECATION")
                window.statusBarColor = Color(neutrals.bgCanvas).toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = Color(neutrals.bgSurface).toArgb()
            }
        }
    }

    CompositionLocalProvider(
        LocalCidoVisualStyle provides visual,
        LocalCidoSemantics provides semantics.toCompose(),
        LocalCidoNeutrals provides neutrals.toCompose(),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CidoTypography,
            shapes = CidoShapes.materialShapes,
            content = content,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
