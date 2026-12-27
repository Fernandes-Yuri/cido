package br.com.cido.core.domain.price

import java.math.BigInteger
import java.math.RoundingMode
import java.math.BigDecimal
import kotlin.math.abs

data class StorePricePoint(
    val storeDisplayName: String,
    val storeNorm: String,
    val latestPriceCents: Long,
    val lowestEverPriceCents: Long,
    val lastRecordedAtEpochMs: Long,
    val sampleCount: Int,
)

data class ProductStoreRanking(
    val canonicalProductKey: String,
    val displayLabel: String,
    val brandRaw: String?,
    val measureSummary: String,
    val stores: List<StorePricePoint>,
    val cheapestStoreName: String,
    val cheapestPriceCents: Long,
    val highestPriceCents: Long,
    val maxSavingsCents: Long,
    val maxSavingsBps: Long,
)

data class StoreLeaderboardEntry(
    val storeDisplayName: String,
    val storeNorm: String,
    val cheapestWinsCount: Int,
    val productsComparedCount: Int,
    val sharedBasketTotalCents: Long?,
)

data class ProductInflationItem(
    val canonicalProductKey: String,
    val displayLabel: String,
    val brandRaw: String?,
    val measureSummary: String,
    val baselinePriceCents: Long,
    val latestPriceCents: Long,
    val deltaCents: Long,
    val deltaBps: Long,
    val baselineRecordedAtEpochMs: Long,
    val latestRecordedAtEpochMs: Long,
    val storeName: String?,
)

data class PersonalInflationReport(
    val windowDays: Long?,
    val comparedProductsCount: Int,
    val basketBaselineCents: Long,
    val basketLatestCents: Long,
    val basketDeltaCents: Long,
    val basketDeltaBps: Long,
    val topRisers: List<ProductInflationItem>,
    val topDrops: List<ProductInflationItem>,
    val stableCount: Int,
)

/**
 * Pure Kotlin market intelligence engine:
 * - "Onde foi mais barato?" store ranking per strictly comparable product and shared basket.
 * - "Radar de Inflação Pessoal" comparing earliest vs latest price within an optional day window.
 *
 * Uses exact integer cents (`Long`), basis points (`10_000L = 100,00%`), and `BigInteger` /
 * `BigDecimal` rounding for divisions. Zero floating-point arithmetic is used.
 */
object MarketIntelligenceEngine {
    const val STABLE_THRESHOLD_BPS: Long = 200L
    private const val DAY_MS: Long = 86_400_000L

    fun compareStoresByProduct(
        history: List<HistoricalProductPrice>,
        aliases: List<ProductAliasRule> = emptyList(),
        knownUserBrands: Set<String> = emptySet(),
    ): List<ProductStoreRanking> {
        val eligible = history.filter {
            it.unitPriceCents > 0L &&
                it.canonicalProductKey.isNotBlank() &&
                !it.storeName.isNullOrBlank()
        }
        if (eligible.isEmpty()) return emptyList()

        val groups = clusterEquivalentItems(
            items = eligible,
            aliases = aliases,
            knownUserBrands = knownUserBrands,
            requireSameBrand = false,
        )

        return groups.mapNotNull { cluster ->
            val byStore = cluster.groupBy { normalizeStore(it.storeName!!) }
            if (byStore.size < 2) return@mapNotNull null

            val storePoints = byStore.entries.map { (storeNorm, rows) ->
                val latest = rows.maxBy { it.recordedAtEpochMs }
                val lowestEver = rows.minOf { it.unitPriceCents }
                StorePricePoint(
                    storeDisplayName = latest.storeName!!.trim(),
                    storeNorm = storeNorm,
                    latestPriceCents = latest.unitPriceCents,
                    lowestEverPriceCents = lowestEver,
                    lastRecordedAtEpochMs = latest.recordedAtEpochMs,
                    sampleCount = rows.size,
                )
            }.sortedWith(compareBy<StorePricePoint> { it.latestPriceCents }.thenByDescending { it.lastRecordedAtEpochMs })

            val cheapest = storePoints.first()
            val highest = storePoints.last()
            val savingsCents = (highest.latestPriceCents - cheapest.latestPriceCents).coerceAtLeast(0L)
            val savingsBps = if (highest.latestPriceCents > 0L) {
                percentBps(savingsCents, highest.latestPriceCents)
            } else {
                0L
            }
            val rep = cluster.maxBy { it.recordedAtEpochMs }

            ProductStoreRanking(
                canonicalProductKey = rep.canonicalProductKey,
                displayLabel = "${rep.label} · ${rep.tierLabel}",
                brandRaw = rep.brandRaw,
                measureSummary = rep.measureSignature.formatCompactPtBr(),
                stores = storePoints,
                cheapestStoreName = cheapest.storeDisplayName,
                cheapestPriceCents = cheapest.latestPriceCents,
                highestPriceCents = highest.latestPriceCents,
                maxSavingsCents = savingsCents,
                maxSavingsBps = savingsBps,
            )
        }.sortedWith(
            compareByDescending<ProductStoreRanking> { it.maxSavingsCents }
                .thenBy { it.displayLabel.lowercase() },
        )
    }

    fun buildStoreLeaderboard(rankings: List<ProductStoreRanking>): List<StoreLeaderboardEntry> {
        if (rankings.isEmpty()) return emptyList()
        val displayNames = mutableMapOf<String, String>()
        val wins = mutableMapOf<String, Int>()
        val appearances = mutableMapOf<String, Int>()

        rankings.forEach { ranking ->
            val minPrice = ranking.cheapestPriceCents
            ranking.stores.forEach { sp ->
                displayNames.putIfAbsent(sp.storeNorm, sp.storeDisplayName)
                appearances[sp.storeNorm] = (appearances[sp.storeNorm] ?: 0) + 1
                if (sp.latestPriceCents == minPrice) {
                    wins[sp.storeNorm] = (wins[sp.storeNorm] ?: 0) + 1
                }
            }
        }

        val allStores = displayNames.keys
        val sharedBasketRankings = if (allStores.size >= 2) {
            rankings.filter { r ->
                val presentStores = r.stores.mapTo(mutableSetOf()) { it.storeNorm }
                allStores.all { it in presentStores }
            }
        } else {
            emptyList()
        }

        return allStores.map { storeNorm ->
            val sharedTotal = if (sharedBasketRankings.isNotEmpty()) {
                sharedBasketRankings.sumOf { r ->
                    r.stores.first { it.storeNorm == storeNorm }.latestPriceCents
                }
            } else {
                null
            }
            StoreLeaderboardEntry(
                storeDisplayName = displayNames.getValue(storeNorm),
                storeNorm = storeNorm,
                cheapestWinsCount = wins[storeNorm] ?: 0,
                productsComparedCount = appearances[storeNorm] ?: 0,
                sharedBasketTotalCents = sharedTotal,
            )
        }.sortedWith(
            compareByDescending<StoreLeaderboardEntry> { it.cheapestWinsCount }
                .thenBy { it.sharedBasketTotalCents ?: Long.MAX_VALUE }
                .thenBy { it.storeDisplayName.lowercase() },
        )
    }

    fun computePersonalInflationRadar(
        history: List<HistoricalProductPrice>,
        aliases: List<ProductAliasRule> = emptyList(),
        windowDays: Long? = null,
        nowEpochMs: Long? = null,
        knownUserBrands: Set<String> = emptySet(),
    ): PersonalInflationReport {
        val valid = history.filter { it.wasPurchased && it.unitPriceCents > 0L && it.canonicalProductKey.isNotBlank() }
        if (valid.isEmpty()) {
            return PersonalInflationReport(windowDays, 0, 0L, 0L, 0L, 0L, emptyList(), emptyList(), 0)
        }
        val referenceNow = nowEpochMs ?: valid.maxOf { it.recordedAtEpochMs }
        val filtered = if (windowDays != null && windowDays > 0L) {
            val cutoff = referenceNow - (windowDays * DAY_MS)
            valid.filter { it.recordedAtEpochMs >= cutoff }
        } else {
            valid
        }

        val clusters = clusterEquivalentItems(
            items = filtered,
            aliases = aliases,
            knownUserBrands = knownUserBrands,
            requireSameBrand = true,
        )

        val comparedItems = clusters.mapNotNull { cluster ->
            if (cluster.size < 2) return@mapNotNull null
            val sorted = cluster.sortedBy { it.recordedAtEpochMs }
            val baseline = sorted.first()
            val latest = sorted.last()
            if (baseline.itemId == latest.itemId) return@mapNotNull null
            val deltaCents = latest.unitPriceCents - baseline.unitPriceCents
            val deltaBps = percentBps(deltaCents, baseline.unitPriceCents)
            ProductInflationItem(
                canonicalProductKey = latest.canonicalProductKey,
                displayLabel = "${latest.label} · ${latest.tierLabel}",
                brandRaw = latest.brandRaw,
                measureSummary = latest.measureSignature.formatCompactPtBr(),
                baselinePriceCents = baseline.unitPriceCents,
                latestPriceCents = latest.unitPriceCents,
                deltaCents = deltaCents,
                deltaBps = deltaBps,
                baselineRecordedAtEpochMs = baseline.recordedAtEpochMs,
                latestRecordedAtEpochMs = latest.recordedAtEpochMs,
                storeName = latest.storeName,
            )
        }

        if (comparedItems.isEmpty()) {
            return PersonalInflationReport(windowDays, 0, 0L, 0L, 0L, 0L, emptyList(), emptyList(), 0)
        }

        val basketBaseline = comparedItems.fold(BigInteger.ZERO) { acc, item ->
            acc + BigInteger.valueOf(item.baselinePriceCents)
        }.coerceIn(Long.MIN_VALUE.toBigInteger(), Long.MAX_VALUE.toBigInteger()).toLong()
        val basketLatest = comparedItems.fold(BigInteger.ZERO) { acc, item ->
            acc + BigInteger.valueOf(item.latestPriceCents)
        }.coerceIn(Long.MIN_VALUE.toBigInteger(), Long.MAX_VALUE.toBigInteger()).toLong()
        val basketDelta = basketLatest - basketBaseline
        val basketDeltaBps = if (basketBaseline > 0L) percentBps(basketDelta, basketBaseline) else 0L

        val risers = comparedItems.filter { it.deltaBps > STABLE_THRESHOLD_BPS }
            .sortedByDescending { it.deltaBps }
        val drops = comparedItems.filter { it.deltaBps < -STABLE_THRESHOLD_BPS }
            .sortedBy { it.deltaBps }
        val stableCount = comparedItems.count { abs(it.deltaBps) <= STABLE_THRESHOLD_BPS }

        return PersonalInflationReport(
            windowDays = windowDays,
            comparedProductsCount = comparedItems.size,
            basketBaselineCents = basketBaseline,
            basketLatestCents = basketLatest,
            basketDeltaCents = basketDelta,
            basketDeltaBps = basketDeltaBps,
            topRisers = risers,
            topDrops = drops,
            stableCount = stableCount,
        )
    }

    private fun clusterEquivalentItems(
        items: List<HistoricalProductPrice>,
        aliases: List<ProductAliasRule>,
        knownUserBrands: Set<String>,
        requireSameBrand: Boolean,
    ): List<List<HistoricalProductPrice>> {
        val clusters = mutableListOf<MutableList<HistoricalProductPrice>>()
        val parsedCache = items.associate { item ->
            item.itemId to ProductIdentityParser.parse(
                rawLabel = item.label,
                explicitBrand = item.brandRaw,
                knownUserBrands = knownUserBrands,
                isPerKgHint = item.measureSignature.isPerKg,
            )
        }

        for (item in items) {
            val itemIdentity = parsedCache.getValue(item.itemId)
            val targetCluster = clusters.firstOrNull { cluster ->
                val rep = cluster.first()
                val repIdentity = parsedCache.getValue(rep.itemId)
                areCompatible(item, itemIdentity, rep, repIdentity, aliases, requireSameBrand)
            }
            if (targetCluster != null) {
                targetCluster.add(item)
            } else {
                clusters.add(mutableListOf(item))
            }
        }
        return clusters
    }

    private fun areCompatible(
        a: HistoricalProductPrice,
        aId: ParsedProductIdentity,
        b: HistoricalProductPrice,
        bId: ParsedProductIdentity,
        aliases: List<ProductAliasRule>,
        requireSameBrand: Boolean,
    ): Boolean {
        if (a.tier != b.tier || a.minQtyMilli != b.minQtyMilli) return false
        if (hasAlias(a.canonicalProductKey, b.canonicalProductKey, ProductAliasRelation.NOT_SAME, aliases)) {
            return false
        }
        if (!a.measureSignature.isStrictlyComparableWith(b.measureSignature)) {
            return false
        }
        if (aId.criticalQualifiers != bId.criticalQualifiers) {
            return false
        }
        if (requireSameBrand) {
            val brandA = a.brandNorm?.trim()?.lowercase().orEmpty()
            val brandB = b.brandNorm?.trim()?.lowercase().orEmpty()
            if (brandA != brandB) return false
        }
        if (a.canonicalProductKey == b.canonicalProductKey) return true
        return hasAlias(a.canonicalProductKey, b.canonicalProductKey, ProductAliasRelation.SAME_PRODUCT, aliases)
    }

    private fun hasAlias(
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

    private fun normalizeStore(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), " ")

    internal fun percentBps(deltaCents: Long, baselineCents: Long): Long {
        if (baselineCents <= 0L) return 0L
        return BigDecimal.valueOf(deltaCents)
            .multiply(BigDecimal.valueOf(10_000L))
            .divide(BigDecimal.valueOf(baselineCents), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }
}
