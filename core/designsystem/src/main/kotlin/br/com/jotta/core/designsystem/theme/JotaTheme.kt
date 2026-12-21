package br.com.jotta.core.designsystem.theme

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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import br.com.jotta.core.domain.model.ThemeMode
import br.com.jotta.core.domain.model.ThemePreset

data class JotaSemanticPalette(
    val income: Color,
    val incomeContainer: Color,
    val expense: Color,
    val expenseContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val neutralInfo: Color,
    val neutralInfoContainer: Color,
)

data class JotaNeutralPalette(
    val bgCanvas: Color,
    val bgSurface: Color,
    val bgSurfaceMuted: Color,
    val borderHairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
)

private fun SemanticColorsSpec.toCompose(): JotaSemanticPalette = JotaSemanticPalette(
    income = Color(income),
    incomeContainer = Color(incomeContainer),
    expense = Color(expense),
    expenseContainer = Color(expenseContainer),
    warning = Color(warning),
    warningContainer = Color(warningContainer),
    neutralInfo = Color(neutralInfo),
    neutralInfoContainer = Color(neutralInfoContainer),
)

private fun NeutralColorsSpec.toCompose(): JotaNeutralPalette = JotaNeutralPalette(
    bgCanvas = Color(bgCanvas),
    bgSurface = Color(bgSurface),
    bgSurfaceMuted = Color(bgSurfaceMuted),
    borderHairline = Color(borderHairline),
    textPrimary = Color(textPrimary),
    textSecondary = Color(textSecondary),
    textDisabled = Color(textDisabled),
)

val LocalJotaSemantics = staticCompositionLocalOf {
    JotaThemeTokens.lightSemantics.toCompose()
}

val LocalJotaNeutrals = staticCompositionLocalOf {
    JotaThemeTokens.lightNeutrals.toCompose()
}

object JotaTheme {
    val semantics: JotaSemanticPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalJotaSemantics.current

    val neutrals: JotaNeutralPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalJotaNeutrals.current
}

@Composable
fun JotaTheme(
    preset: ThemePreset = JotaThemeTokens.defaultPreset,
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColorEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isDark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val accent = JotaThemeTokens.accentFor(preset)
    val neutrals = if (isDark) JotaThemeTokens.darkNeutrals else JotaThemeTokens.lightNeutrals

    val colorScheme = if (dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (isDark) {
        darkColorScheme(
            primary = Color(accent.primaryDark),
            onPrimary = Color(0xFF0E1116),
            primaryContainer = Color(neutrals.bgSurfaceMuted),
            onPrimaryContainer = Color(neutrals.textPrimary),
            background = Color(neutrals.bgCanvas),
            surface = Color(neutrals.bgSurface),
            surfaceVariant = Color(neutrals.bgSurfaceMuted),
            outline = Color(neutrals.borderHairline),
            outlineVariant = Color(neutrals.borderHairline),
            onBackground = Color(neutrals.textPrimary),
            onSurface = Color(neutrals.textPrimary),
            onSurfaceVariant = Color(neutrals.textSecondary),
            error = Color(JotaThemeTokens.darkSemantics.expense),
            errorContainer = Color(JotaThemeTokens.darkSemantics.expenseContainer),
        )
    } else {
        lightColorScheme(
            primary = Color(accent.primaryLight),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(neutrals.bgSurfaceMuted),
            onPrimaryContainer = Color(neutrals.textPrimary),
            background = Color(neutrals.bgCanvas),
            surface = Color(neutrals.bgSurface),
            surfaceVariant = Color(neutrals.bgSurfaceMuted),
            outline = Color(neutrals.borderHairline),
            outlineVariant = Color(neutrals.borderHairline),
            onBackground = Color(neutrals.textPrimary),
            onSurface = Color(neutrals.textPrimary),
            onSurfaceVariant = Color(neutrals.textSecondary),
            error = Color(JotaThemeTokens.lightSemantics.expense),
            errorContainer = Color(JotaThemeTokens.lightSemantics.expenseContainer),
        )
    }

    // Protected financial semantics are never overridden by presets or Dynamic Color.
    val semantics = if (isDark) JotaThemeTokens.darkSemantics else JotaThemeTokens.lightSemantics

    CompositionLocalProvider(
        LocalJotaSemantics provides semantics.toCompose(),
        LocalJotaNeutrals provides neutrals.toCompose(),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JotaTypography,
            shapes = JotaShapes.materialShapes,
            content = content,
        )
    }
}
