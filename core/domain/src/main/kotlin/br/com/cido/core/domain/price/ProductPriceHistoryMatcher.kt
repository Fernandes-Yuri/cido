package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.PricingTier
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/**
 * Deterministic local price-history matcher & comparator.
 *
 * Enforces strict equality of normalized physical measures (`1kg == 1000g`, `1L == 1000ml`,
 * `1g == 1000mg`), critical product qualifiers, user-learned alias rules (`SAME_PRODUCT` /
 * `NOT_SAME`), and a `±2%` (`200 bps`) neutral noise deadzone. Zero floating-point math is used.
 */
object ProductPriceHistoryMatcher {
    const val NOISE_THRESHOLD_BPS = 200L
    const val FUZZY_DICE_THRESHOLD_MILLI = 750L
    private const val DAY_MS = 86_400_000L

    fun compare(
        current: ParsedProductIdentity,
        currentPriceCents: Long,
        currentTimestampMs: Long,
        history: List<HistoricalProductPrice>,
        window: PriceComparisonWindow,
        aliases: List<ProductAliasRule> = emptyList(),
        knownUserBrands: Set<String> = emptySet(),
        tier: PricingTier = PricingTier.RETAIL,
        minQtyMilli: Long = 1000L,
        identities: ProductIdentityLookup = ProductIdentityCache(knownUserBrands),
        checkCancellation: () -> Unit = {},
    ): PriceComparisonResult {
        if (currentPriceCents <= 0L || history.isEmpty()) {
            return noHistory(currentPriceCents, window)
        }

        val candidates = mutableListOf<Pair<HistoricalProductPrice, MatchConfidence>>()
        for (entry in history) {
            checkCancellation()
            if (entry.tier != tier || (tier == PricingTier.WHOLESALE && entry.minQtyMilli != minQtyMilli)) continue
            if (entry.recordedAtEpochMs >= currentTimestampMs) continue
            if (entry.unitPriceCents <= 0L) continue

            // Hard Gate 1: explicit user rejection overrides everything.
            if (hasAliasRelation(current.canonicalProductKey, entry.canonicalProductKey, ProductAliasRelation.NOT_SAME, aliases)) {
                continue
            }

            // Hard Gate 2: strict physical-measure equality (`1kg == 1000g`, `1L == 1000ml`, `/kg == /kg`).
            if (!current.measureSignature.isStrictlyComparableWith(entry.measureSignature)) {
                continue
            }

            // Resolve by label/brand/weight so critical qualifiers and tokens remain strict, even for an equal canonical key.
            val historicalIdentity = identities.parse(entry)

            // Hard Gate 3: critical qualifiers must match exactly (e.g., integral != desnatado, zero_lactose != regular).
            if (current.criticalQualifiers != historicalIdentity.criticalQualifiers) {
                continue
            }

            val confidence = classifyMatch(current, entry, historicalIdentity, aliases) ?: continue
            candidates.add(entry to confidence)
        }

        if (candidates.isEmpty()) {
            return noHistory(currentPriceCents, window)
        }

        val (selectedEntry, selectedConfidence, status) = selectByWindow(
            candidates = candidates,
            window = window,
            currentTimestampMs = currentTimestampMs,
        )

        val refPrice = selectedEntry.unitPriceCents
        val deltaCents = currentPriceCents - refPrice
        val deltaBps = computeDeltaBps(deltaCents, refPrice)
        val trend = when {
            abs(deltaBps) <= NOISE_THRESHOLD_BPS -> PriceTrend.SAME_PRICE
            deltaCents > 0L -> PriceTrend.HIGHER
            else -> PriceTrend.LOWER
        }
        val brandChanged = isBrandChanged(current.brandNorm, selectedEntry.brandNorm)

        return PriceComparisonResult(
            status = status,
            trend = trend,
            currentPriceCents = currentPriceCents,
            referencePriceCents = refPrice,
            deltaCents = deltaCents,
            deltaBps = deltaBps,
            referenceDateEpochMs = selectedEntry.recordedAtEpochMs,
            referenceStoreName = selectedEntry.storeName,
            referenceBrandRaw = selectedEntry.brandRaw,
            referenceCanonicalKey = selectedEntry.canonicalProductKey,
            brandChanged = brandChanged,
            matchConfidence = selectedConfidence,
            windowUsed = window,
        )
    }

    /**
     * Groups completed purchase history by product identity and compares each product's latest
     * price against its earlier history for the requested [window].
     */
    fun buildRecentSummaries(
        history: List<HistoricalProductPrice>,
        window: PriceComparisonWindow,
        aliases: List<ProductAliasRule> = emptyList(),
        knownUserBrands: Set<String> = emptySet(),
        limit: Int = 20,
        identities: ProductIdentityLookup = ProductIdentityCache(knownUserBrands),
        checkCancellation: () -> Unit = {},
    ): List<ProductPriceSummary> {
        if (history.isEmpty() || limit <= 0) return emptyList()
        checkCancellation()
        val sortedDesc = history.sortedByDescending { it.recordedAtEpochMs }
        val grouped = sortedDesc
            .filter { it.canonicalProductKey.isNotBlank() }
            .groupBy { Triple(it.canonicalProductKey, it.tier, it.minQtyMilli) }
        val referenceGroups = summaryReferenceGroups(sortedDesc, identities, checkCancellation)

        // LinkedHashMap preserves the newest-first order. Build only the visible summaries;
        // calculating every distinct product and discarding all but 20 was quadratic.
        return grouped.entries.take(limit)
            .map { (key, items) ->
                checkCancellation()
                val canonicalKey = key.first
                val latest = items.first()
                val latestIdentity = identities.parse(latest)
                val references = summaryReferences(referenceGroups, latest, latestIdentity, window, aliases, checkCancellation)
                val comparison = compare(
                    current = latestIdentity,
                    tier = latest.tier,
                    minQtyMilli = latest.minQtyMilli,
                    currentPriceCents = latest.unitPriceCents,
                    currentTimestampMs = latest.recordedAtEpochMs,
                    history = references,
                    window = window,
                    aliases = aliases,
                    knownUserBrands = knownUserBrands,
                    identities = identities,
                    checkCancellation = checkCancellation,
                )
                ProductPriceSummary(
                    canonicalProductKey = canonicalKey,
                    displayLabel = latest.label,
                    modality = latest.tierLabel,
                    purchased = latest.wasPurchased,
                    brandRaw = latest.brandRaw,
                    measureSummary = latest.measureSignature.formatCompactPtBr(),
                    storeName = latest.storeName,
                    latestPriceCents = latest.unitPriceCents,
                    latestRecordedAtEpochMs = latest.recordedAtEpochMs,
                    comparison = comparison,
                )
            }
            .sortedByDescending { it.latestRecordedAtEpochMs }
            .take(limit)
    }

    private data class SummaryReferenceKey(
        val canonicalKey: String,
        val tier: PricingTier,
        val minimum: Long,
        val measure: ProductMeasureSignature,
        val identity: ParsedProductIdentity,
    )

    private data class SummaryReference(val row: HistoricalProductPrice, val order: Int)

    private fun summaryReferenceGroups(
        sorted: List<HistoricalProductPrice>,
        identities: ProductIdentityLookup,
        checkCancellation: () -> Unit,
    ): Map<SummaryReferenceKey, List<SummaryReference>> {
        val groups = linkedMapOf<SummaryReferenceKey, MutableList<SummaryReference>>()
        sorted.forEachIndexed { order, row ->
            checkCancellation()
            if (row.unitPriceCents <= 0L || (!row.measureSignature.isPerKg && !row.measureSignature.hasExplicitMeasure)) return@forEachIndexed
            val key = SummaryReferenceKey(row.canonicalProductKey, row.tier, row.minQtyMilli,
                row.measureSignature, identities.parse(row))
            groups.getOrPut(key) { mutableListOf() }.add(SummaryReference(row, order))
        }
        return groups
    }

    /** Match once per identity/condition, then retain its best reference for the selected window. */
    private fun summaryReferences(
        groups: Map<SummaryReferenceKey, List<SummaryReference>>,
        latest: HistoricalProductPrice,
        current: ParsedProductIdentity,
        window: PriceComparisonWindow,
        aliases: List<ProductAliasRule>,
        checkCancellation: () -> Unit,
    ): List<HistoricalProductPrice> {
        val references = mutableListOf<SummaryReference>()
        for ((key, rows) in groups) {
            checkCancellation()
            if (key.tier != latest.tier || (latest.tier == PricingTier.WHOLESALE && key.minimum != latest.minQtyMilli)) continue
            // The original summary excludes other quantities of its own stored canonical key.
            if (key.canonicalKey == latest.canonicalProductKey && key.minimum != latest.minQtyMilli) continue
            if (!current.measureSignature.isStrictlyComparableWith(key.measure) || current.criticalQualifiers != key.identity.criticalQualifiers) continue
            if (hasAliasRelation(current.canonicalProductKey, key.canonicalKey, ProductAliasRelation.NOT_SAME, aliases)) continue
            if (classifyMatch(current, rows.first().row, key.identity, aliases) == null) continue
            var best: SummaryReference? = null
            for (reference in rows) {
                checkCancellation()
                if (reference.row.recordedAtEpochMs >= latest.recordedAtEpochMs) continue
                val previous = best
                if (previous == null || reference.row.unitPriceCents < previous.row.unitPriceCents) best = reference
                // Rows are newest-first. Equal prices keep the most recent row and stable ties.
                if (window != PriceComparisonWindow.LOWEST_EVER) break
            }
            best?.let(references::add)
        }
        // Preserve the original own-key-first order for equal price/date references.
        references.sortWith(compareBy<SummaryReference> { it.row.canonicalProductKey != latest.canonicalProductKey }.thenBy { it.order })
        return references.map { it.row }
    }

    /**
     * Formats integer basis points into PT-BR percentage label (`1250 -> "+12,5%"`, `-800 -> "−8%"`).
     */
    fun formatDeltaPercentPtBr(deltaBps: Long): String {
        val sign = when {
            deltaBps > 0L -> "+"
            deltaBps < 0L -> "−"
            else -> ""
        }
        val absBps = abs(deltaBps)
        val whole = absBps / 100L
        val tenths = (absBps % 100L) / 10L
        return if (tenths == 0L) "$sign$whole%" else "$sign$whole,$tenths%"
    }

    private fun classifyMatch(
        current: ParsedProductIdentity,
        entry: HistoricalProductPrice,
        historicalIdentity: ParsedProductIdentity,
        aliases: List<ProductAliasRule>,
    ): MatchConfidence? {
        if (current.canonicalProductKey.isNotBlank() &&
            entry.canonicalProductKey.isNotBlank() &&
            current.canonicalProductKey == entry.canonicalProductKey
        ) {
            return MatchConfidence.EXACT_CANONICAL
        }

        if (hasAliasRelation(current.canonicalProductKey, entry.canonicalProductKey, ProductAliasRelation.SAME_PRODUCT, aliases)) {
            return MatchConfidence.ALIAS_CONFIRMED
        }

        val currentRoot = current.leadingRootToken
        val histRoot = historicalIdentity.leadingRootToken
        if (currentRoot != null && currentRoot == histRoot) {
            val diceMilli = diceCoefficientMilli(current.coreTokens, historicalIdentity.coreTokens)
            if (diceMilli >= FUZZY_DICE_THRESHOLD_MILLI) {
                return MatchConfidence.FUZZY_BRAND_CANDIDATE
            }
        }
        return null
    }

    private fun selectByWindow(
        candidates: List<Pair<HistoricalProductPrice, MatchConfidence>>,
        window: PriceComparisonWindow,
        currentTimestampMs: Long,
    ): Triple<HistoricalProductPrice, MatchConfidence, PriceComparisonStatus> {
        val sortedRecent = candidates.sortedByDescending { it.first.recordedAtEpochMs }
        return when (window) {
            PriceComparisonWindow.LAST_PURCHASE -> {
                val best = sortedRecent.first()
                Triple(best.first, best.second, PriceComparisonStatus.COMPARED)
            }
            PriceComparisonWindow.LOWEST_EVER -> {
                val best = candidates.minWith(
                    compareBy<Pair<HistoricalProductPrice, MatchConfidence>> { it.first.unitPriceCents }
                        .thenByDescending { it.first.recordedAtEpochMs },
                )
                Triple(best.first, best.second, PriceComparisonStatus.COMPARED)
            }
            PriceComparisonWindow.DAYS_7,
            PriceComparisonWindow.DAYS_15,
            PriceComparisonWindow.DAYS_30,
            PriceComparisonWindow.DAYS_90,
            -> {
                val cutoff = currentTimestampMs - (window.days!! * DAY_MS)
                val inWindow = sortedRecent.firstOrNull { it.first.recordedAtEpochMs >= cutoff }
                if (inWindow != null) {
                    Triple(inWindow.first, inWindow.second, PriceComparisonStatus.COMPARED)
                } else {
                    val fallback = sortedRecent.first()
                    Triple(fallback.first, fallback.second, PriceComparisonStatus.OUTSIDE_WINDOW)
                }
            }
        }
    }

    private fun hasAliasRelation(
        keyA: String,
        keyB: String,
        relation: ProductAliasRelation,
        aliases: List<ProductAliasRule>,
    ): Boolean {
        if (keyA.isBlank() || keyB.isBlank() || aliases.isEmpty()) return false
        return aliases.any { rule ->
            rule.relation == relation && (
                (rule.sourceKey == keyA && rule.targetKey == keyB) ||
                    (rule.sourceKey == keyB && rule.targetKey == keyA)
                )
        }
    }

    private fun diceCoefficientMilli(a: Set<String>, b: Set<String>): Long {
        if (a.isEmpty() || b.isEmpty()) return 0L
        val intersection = a.count { it in b }.toLong()
        return (2_000L * intersection) / (a.size.toLong() + b.size.toLong())
    }

    private fun computeDeltaBps(deltaCents: Long, referenceCents: Long): Long {
        return BigDecimal.valueOf(deltaCents)
            .multiply(BigDecimal.valueOf(10_000L))
            .divide(BigDecimal.valueOf(referenceCents), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    private fun isBrandChanged(currentBrandNorm: String?, refBrandNorm: String?): Boolean {
        val a = currentBrandNorm?.takeIf { it.isNotBlank() } ?: return false
        val b = refBrandNorm?.takeIf { it.isNotBlank() } ?: return false
        return a != b
    }

    private fun noHistory(currentPriceCents: Long, window: PriceComparisonWindow) = PriceComparisonResult(
        status = PriceComparisonStatus.NO_HISTORY,
        trend = null,
        currentPriceCents = currentPriceCents,
        referencePriceCents = null,
        deltaCents = null,
        deltaBps = null,
        referenceDateEpochMs = null,
        referenceStoreName = null,
        referenceBrandRaw = null,
        referenceCanonicalKey = null,
        brandChanged = false,
        matchConfidence = null,
        windowUsed = window,
    )
}
