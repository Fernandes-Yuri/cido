package br.com.jotta.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import br.com.jotta.core.designsystem.R

/**
 * Offline bundled font families (SIL OFL 1.1) — zero runtime network calls.
 */
val InterFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.inter_regular, weight = FontWeight.Normal),
    Font(resId = R.font.inter_medium, weight = FontWeight.Medium),
    Font(resId = R.font.inter_semibold, weight = FontWeight.SemiBold),
    Font(resId = R.font.inter_bold, weight = FontWeight.Bold),
)

val JetBrainsMonoFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.jetbrains_mono_regular, weight = FontWeight.Normal),
    Font(resId = R.font.jetbrains_mono_medium, weight = FontWeight.Medium),
)

/**
 * Canonical "Cofre Silencioso" text scale. Monetary and percentage styles enforce tabular numerals
 * (`tnum`) so columns never jitter when values change.
 */
object JotaTextStyles {
    val moneyHero = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        fontFeatureSettings = "tnum",
    )

    val moneyRow = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = "tnum",
    )

    val headline = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    )

    val title = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    )

    val body = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )

    val label = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )

    val monoMeta = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    )
}

val JotaTypography = Typography(
    headlineLarge = JotaTextStyles.moneyHero,
    headlineMedium = JotaTextStyles.headline,
    titleMedium = JotaTextStyles.title,
    titleSmall = JotaTextStyles.title.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = JotaTextStyles.body,
    bodyMedium = JotaTextStyles.body,
    bodySmall = JotaTextStyles.label.copy(fontWeight = FontWeight.Normal),
    labelLarge = JotaTextStyles.label.copy(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = JotaTextStyles.label,
    labelSmall = JotaTextStyles.label.copy(fontSize = 11.sp, lineHeight = 14.sp),
)
