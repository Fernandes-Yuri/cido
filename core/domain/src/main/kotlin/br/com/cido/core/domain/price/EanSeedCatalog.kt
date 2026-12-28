package br.com.cido.core.domain.price

/**
 * Read-only record stored inside the compact offline Brazilian EAN seed index (`br_ean_seed.bin`).
 */
data class EanSeedRecord(
    val gtin: String,
    val gtinLong: Long,
    val displayTitle: String,
    val brandDisplay: String?,
    val massMg: Long? = null,
    val volumeMicroL: Long? = null,
    val dosageMcg: Long? = null,
    val dosageUnit: DosageUnit? = null,
    val packCount: Int? = null,
) {
    val measureSignature: ProductMeasureSignature
        get() = ProductMeasureSignature(
            dosageMcg = dosageMcg,
            dosageUnit = dosageUnit,
            massMg = massMg,
            volumeMicroL = volumeMicroL,
            packCount = packCount,
        )
}

/**
 * Read-only offline catalog contract backed by `br_ean_seed.bin` (copy-on-use).
 */
interface EanSeedCatalog {
    fun lookupByGtin(gtinLong: Long): EanSeedRecord?

    fun lookupByCode(rawCode: String): EanSeedRecord? =
        when (val classified = BarcodeClassifier.classify(rawCode)) {
            is BarcodeClassification.GlobalGtin -> lookupByGtin(classified.gtinLong)
            is BarcodeClassification.ScaleVariableBarcode,
            is BarcodeClassification.StoreInternalCode,
            is BarcodeClassification.Invalid,
            -> null
        }

    companion object {
        val EMPTY: EanSeedCatalog = object : EanSeedCatalog {
            override fun lookupByGtin(gtinLong: Long): EanSeedRecord? = null
        }
    }
}

/**
 * Result of resolving an offline seed entry against an optional shelf-label or receipt observation.
 */
data class ResolvedSeedProduct(
    val eanGtin: String,
    val displayTitle: String,
    val brandDisplay: String?,
    val identity: ParsedProductIdentity,
    val measureOverriddenByObservation: Boolean,
)

/**
 * Anti-shrinkflation resolver: whenever an observed shelf label or receipt carries an explicit
 * physical measure that diverges from the seed (e.g., `80g` vs stale `90g`), the observed real
 * measure always wins and rewrites both the signature and display title measure token.
 */
object EanSeedResolver {
    private val MEASURE_TOKEN_REPLACE_REGEX = Regex(
        "(?<![a-z0-9.,])\\d+(?:[.,]\\d+)?\\s*(?:kg|quilos?|kilos?|g|gr|gramas?|mg|mcg|ml|l|lt|lts|litros?|ui)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun mergeWithObservation(
        seed: EanSeedRecord,
        observedLabel: String? = null,
        observedBrand: String? = null,
        knownUserBrands: Set<String> = emptySet(),
        isPerKgHint: Boolean = false,
    ): ResolvedSeedProduct {
        val baseParsed = ProductIdentityParser.parse(
            rawLabel = seed.displayTitle,
            explicitBrand = seed.brandDisplay,
            knownUserBrands = knownUserBrands,
            isPerKgHint = isPerKgHint,
        )
        val seedMeasure = ProductMeasureSignature(
            dosageMcg = seed.dosageMcg ?: baseParsed.measureSignature.dosageMcg,
            dosageUnit = seed.dosageUnit ?: baseParsed.measureSignature.dosageUnit,
            massMg = seed.massMg ?: baseParsed.measureSignature.massMg,
            volumeMicroL = seed.volumeMicroL ?: baseParsed.measureSignature.volumeMicroL,
            packCount = seed.packCount ?: baseParsed.measureSignature.packCount,
            isPerKg = isPerKgHint || baseParsed.measureSignature.isPerKg,
        )

        val effectiveBrand = observedBrand?.trim()?.takeIf { it.isNotEmpty() } ?: seed.brandDisplay
        val obsParsed = observedLabel?.trim()?.takeIf { it.isNotEmpty() }?.let {
            ProductIdentityParser.parse(
                rawLabel = it,
                explicitBrand = effectiveBrand,
                knownUserBrands = knownUserBrands,
                isPerKgHint = isPerKgHint,
            )
        }

        val obsHasExplicit = obsParsed?.measureSignature?.hasExplicitMeasure == true
        val measureDiverges = obsHasExplicit &&
            seedMeasure.hasExplicitMeasure &&
            !obsParsed!!.measureSignature.isStrictlyComparableWith(seedMeasure)
        val obsFillsMissing = obsHasExplicit && !seedMeasure.hasExplicitMeasure

        val finalMeasure = when {
            measureDiverges || obsFillsMissing -> obsParsed!!.measureSignature
            else -> seedMeasure
        }

        val finalTitle = when {
            measureDiverges -> rewriteMeasureInTitle(seed.displayTitle, finalMeasure)
            obsFillsMissing -> "${seed.displayTitle.trim()} ${formatMeasureToken(finalMeasure)}".trim()
            else -> seed.displayTitle.trim()
        }

        val finalIdentity = rebuildIdentityWithMeasure(baseParsed, effectiveBrand, finalTitle, finalMeasure)
        return ResolvedSeedProduct(
            eanGtin = seed.gtin,
            displayTitle = finalTitle,
            brandDisplay = effectiveBrand ?: finalIdentity.brandRaw,
            identity = finalIdentity,
            measureOverriddenByObservation = measureDiverges,
        )
    }

    private fun rewriteMeasureInTitle(title: String, newMeasure: ProductMeasureSignature): String {
        val compact = formatMeasureToken(newMeasure)
        if (compact.isBlank()) return title.trim()
        return if (MEASURE_TOKEN_REPLACE_REGEX.containsMatchIn(title)) {
            MEASURE_TOKEN_REPLACE_REGEX.replaceFirst(title, compact).replace(Regex("\\s+"), " ").trim()
        } else {
            "${title.trim()} $compact".trim()
        }
    }

    private fun formatMeasureToken(sig: ProductMeasureSignature): String =
        sig.formatCompactPtBr().replace(" · ", " ").trim()

    private fun rebuildIdentityWithMeasure(
        base: ParsedProductIdentity,
        brandDisplay: String?,
        finalTitle: String,
        measure: ProductMeasureSignature,
    ): ParsedProductIdentity {
        val sortedCore = base.coreTokens.sorted().joinToString(" ")
        val suffix = measure.encodeKeySuffix()
        val canonicalKey = when {
            sortedCore.isEmpty() -> ""
            suffix.isEmpty() -> sortedCore
            else -> "$sortedCore|$suffix"
        }
        return base.copy(
            displayName = finalTitle,
            canonicalProductKey = canonicalKey,
            brandRaw = brandDisplay ?: base.brandRaw,
            brandNorm = brandDisplay?.let(BrazilianBrandLexicon::normalizeBrand) ?: base.brandNorm,
            measureSignature = measure,
        )
    }
}
