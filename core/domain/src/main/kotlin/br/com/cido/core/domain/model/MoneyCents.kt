package br.com.cido.core.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Value helpers for exact integer financial arithmetic.
 *
 * Monetary values are always stored as [Long] cents (`amount_cents`) and OCR quantities as
 * [Long] milli-units (`1000 = 1 unit`, `450 = 450 g`). Floating-point types are forbidden.
 */
object ExactMoneyMath {
    const val MILLI_SCALE = 1_000L

    fun lineTotalCents(unitPriceCents: Long, quantityMilli: Long): Long {
        require(unitPriceCents >= 0L) { "unitPriceCents must be non-negative" }
        require(quantityMilli >= 0L) { "quantityMilli must be non-negative" }
        return BigDecimal.valueOf(unitPriceCents)
            .multiply(BigDecimal.valueOf(quantityMilli))
            .divide(BigDecimal.valueOf(MILLI_SCALE), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    fun unitPriceFromTotal(totalCents: Long, quantityMilli: Long): Long {
        require(totalCents >= 0L) { "totalCents must be non-negative" }
        require(quantityMilli > 0L) { "quantityMilli must be positive" }
        return BigDecimal.valueOf(totalCents)
            .multiply(BigDecimal.valueOf(MILLI_SCALE))
            .divide(BigDecimal.valueOf(quantityMilli), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }
}

enum class ThemePreset {
    SLATE_INDIGO,
    DEEP_EMERALD,
    PETROL_SAND,
    MONOCHROME,
    SOBER_PLUM,
}

enum class ThemeMode {
    LIGHT,
    DARK,
    SYSTEM,
}

enum class OcrPricePreference {
    ASK,
    REGULAR,
    LOWEST,
}

object SecurityDefaults {
    /** OPEN-06: background biometric grace period before requiring re-authentication. */
    const val DEFAULT_BIOMETRIC_GRACE_SECONDS: Int = 60
}
