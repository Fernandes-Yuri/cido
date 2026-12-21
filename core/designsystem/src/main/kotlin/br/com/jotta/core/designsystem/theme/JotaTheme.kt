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

val LocalJotaSemantics = staticCompositionLocalOf {
    JotaThemeTokens.lightSemantics.toCompose()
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
            background = Color(neutrals.bgCanvas),
            surface = Color(neutrals.bgSurface),
            surfaceVariant = Color(neutrals.bgSurfaceMuted),
            outlineVariant = Color(neutrals.borderHairline),
            onBackground = Color(neutrals.textPrimary),
            onSurface = Color(neutrals.textPrimary),
            onSurfaceVariant = Color(neutrals.textSecondary),
        )
    } else {
        lightColorScheme(
            primary = Color(accent.primaryLight),
            background = Color(neutrals.bgCanvas),
            surface = Color(neutrals.bgSurface),
            surfaceVariant = Color(neutrals.bgSurfaceMuted),
            outlineVariant = Color(neutrals.borderHairline),
            onBackground = Color(neutrals.textPrimary),
            onSurface = Color(neutrals.textPrimary),
            onSurfaceVariant = Color(neutrals.textSecondary),
        )
    }

    // Protected financial semantics are never overridden by presets or Dynamic Color.
    val semantics = if (isDark) JotaThemeTokens.darkSemantics else JotaThemeTokens.lightSemantics

    CompositionLocalProvider(LocalJotaSemantics provides semantics.toCompose()) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
