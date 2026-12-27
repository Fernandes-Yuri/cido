package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.PricingTier
/**
 * User-configurable baseline window for comparing a product's current unit price against local
 * purchase history.
 */
enum class PriceComparisonWindow(
    val labelPtBr: String,
    val days: Long?,
) {
    LAST_PURCHASE("Última compra", null),
    DAYS_7("7 dias", 7L),
    DAYS_15("15 dias", 15L),
    DAYS_30("30 dias", 30L),
    DAYS_90("90 dias", 90L),
    LOWEST_EVER("Menor preço", null),
    ;

    companion object {
        fun fromStored(raw: String?): PriceComparisonWindow =
            entries.firstOrNull { it.name == raw } ?: LAST_PURCHASE
    }
}

enum class DosageUnit {
    MCG,
    UI,
}

enum class ProductAliasRelation {
    SAME_PRODUCT,
    NOT_SAME,
}

enum class PriceTrend {
    HIGHER,
    LOWER,
    SAME_PRICE,
}

enum class PriceComparisonStatus {
    COMPARED,
    OUTSIDE_WINDOW,
    NO_HISTORY,
}

enum class MatchConfidence {
    EXACT_CANONICAL,
    ALIAS_CONFIRMED,
    FUZZY_BRAND_CANDIDATE,
}

/**
 * Exact integer physical signature of a product's dosage, net weight, net volume, pack count, or
 * bulk (`/kg`) mode. Zero floating-point representation is used.
 */
data class ProductMeasureSignature(
    val dosageMcg: Long? = null,
    val dosageUnit: DosageUnit? = null,
    val massMg: Long? = null,
    val volumeMicroL: Long? = null,
    val packCount: Int? = null,
    val isPerKg: Boolean = false,
) {
    val hasExplicitMeasure: Boolean
        get() = dosageMcg != null || massMg != null || volumeMicroL != null || packCount != null

    /**
     * Strict gate: two products are comparable ONLY when their normalized physical dimensions match
     * identically (`1kg == 1000g`, `1L == 1000ml`, `1g == 1000mg`), or both are bulk `/kg`.
     * Items without any explicit measure are never cross-matched.
     */
    fun isStrictlyComparableWith(other: ProductMeasureSignature): Boolean {
        if (isPerKg != other.isPerKg) return false
        if (isPerKg && other.isPerKg) return true
        if (!hasExplicitMeasure || !other.hasExplicitMeasure) return false
        return dosageMcg == other.dosageMcg &&
            dosageUnit == other.dosageUnit &&
            massMg == other.massMg &&
            volumeMicroL == other.volumeMicroL &&
            packCount == other.packCount
    }

    fun encodeKeySuffix(): String {
        if (isPerKg) return "kg=1"
        val parts = mutableListOf<String>()
        if (dosageMcg != null && dosageUnit != null) {
            parts.add("d=${dosageMcg}${dosageUnit.name}")
        }
        if (massMg != null) {
            parts.add("m=$massMg")
        }
        if (volumeMicroL != null) {
            parts.add("v=$volumeMicroL")
        }
        if (packCount != null) {
            parts.add("n=$packCount")
        }
        return parts.joinToString(",")
    }

    fun formatCompactPtBr(): String {
        if (isPerKg) return "/kg"
        val parts = mutableListOf<String>()
        if (dosageMcg != null && dosageUnit != null) {
            parts.add(formatDosage(dosageMcg, dosageUnit))
        }
        if (massMg != null) {
            parts.add(formatMass(massMg))
        }
        if (volumeMicroL != null) {
            parts.add(formatVolume(volumeMicroL))
        }
        if (packCount != null) {
            parts.add("$packCount un")
        }
        return parts.joinToString(" · ")
    }

    private fun formatDosage(value: Long, unit: DosageUnit): String = when (unit) {
        DosageUnit.UI -> "$value UI"
        DosageUnit.MCG -> when {
            value >= 1_000_000L && value % 1_000_000L == 0L -> "${value / 1_000_000L}g"
            value >= 1_000L && value % 1_000L == 0L -> "${value / 1_000L}mg"
            value >= 1_000L -> formatScaled(value, 1_000L, "mg")
            else -> "${value}mcg"
        }
    }

    private fun formatMass(mg: Long): String = when {
        mg >= 1_000_000L && mg % 1_000_000L == 0L -> "${mg / 1_000_000L}kg"
        mg >= 1_000_000L -> formatScaled(mg, 1_000_000L, "kg")
        mg >= 1_000L && mg % 1_000L == 0L -> "${mg / 1_000L}g"
        else -> "${mg}mg"
    }

    private fun formatVolume(microL: Long): String = when {
        microL >= 1_000_000L && microL % 1_000_000L == 0L -> "${microL / 1_000_000L}L"
        microL >= 1_000_000L -> formatScaled(microL, 1_000_000L, "L")
        microL >= 1_000L && microL % 1_000L == 0L -> "${microL / 1_000L}ml"
        else -> "${microL}µL"
    }

    private fun formatScaled(value: Long, scale: Long, suffix: String): String {
        val whole = value / scale
        val rem = (value % scale).toString().padStart(scale.toString().length - 1, '0').trimEnd('0')
        return if (rem.isEmpty()) "$whole$suffix" else "$whole,$rem$suffix"
    }
}

data class ParsedProductIdentity(
    val displayName: String,
    val canonicalProductKey: String,
    val coreTokens: Set<String>,
    val leadingRootToken: String?,
    val criticalQualifiers: Set<String>,
    val brandRaw: String?,
    val brandNorm: String?,
    val measureSignature: ProductMeasureSignature,
)

data class HistoricalProductPrice(
    val itemId: String,
    val sessionId: String,
    val storeName: String?,
    val label: String,
    val brandRaw: String?,
    val brandNorm: String?,
    val canonicalProductKey: String,
    val measureSignature: ProductMeasureSignature,
    val unitPriceCents: Long,
    val recordedAtEpochMs: Long,
    val tier: PricingTier = PricingTier.RETAIL,
    val minQtyMilli: Long = 1000L,
    val wasPurchased: Boolean = true,
) {
    val tierLabel: String
        get() = when (tier) {
            PricingTier.RETAIL -> "Varejo"
            PricingTier.CLUB -> "Clube"
            PricingTier.STORE_CARD -> "Cartão da loja"
            PricingTier.WHOLESALE -> "Atacado ≥ " + java.math.BigDecimal.valueOf(minQtyMilli, 3)
                .stripTrailingZeros().toPlainString().replace('.', ',')
        }
}

data class ProductAliasRule(
    val sourceKey: String,
    val targetKey: String,
    val relation: ProductAliasRelation,
)

data class PriceComparisonResult(
    val status: PriceComparisonStatus,
    val trend: PriceTrend?,
    val currentPriceCents: Long,
    val referencePriceCents: Long?,
    val deltaCents: Long?,
    val deltaBps: Long?,
    val referenceDateEpochMs: Long?,
    val referenceStoreName: String?,
    val referenceBrandRaw: String?,
    val referenceCanonicalKey: String?,
    val brandChanged: Boolean,
    val matchConfidence: MatchConfidence?,
    val windowUsed: PriceComparisonWindow,
)

data class ShelfLabelDraft(
    val productName: String,
    val brand: String?,
    val identity: ParsedProductIdentity,
)

data class ProductPriceSummary(
    val canonicalProductKey: String,
    val displayLabel: String,
    val brandRaw: String?,
    val measureSummary: String,
    val storeName: String?,
    val latestPriceCents: Long,
    val latestRecordedAtEpochMs: Long,
    val comparison: PriceComparisonResult,
    val modality: String = "Varejo",
    val purchased: Boolean = true,
)
