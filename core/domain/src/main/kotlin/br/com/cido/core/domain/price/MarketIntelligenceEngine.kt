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
    val conditionLabel: String = "Varejo",
    val wasPurchased: Boolean = true,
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
    private val STORE_WHITESPACE = Regex("\\s+")

    fun compareStoresByProduct(
        history: List<HistoricalProductPrice>,
        aliases: List<ProductAliasRule> = emptyList(),
        knownUserBrands: Set<String> = emptySet(),
        sinceEpochMs: Long = 0L,
        nowEpochMs: Long = Long.MAX_VALUE,
        identities: ProductIdentityLookup = ProductIdentityCache(knownUserBrands),
        checkCancellation: () -> Unit = {},
    ): List<ProductStoreRanking> {
        val eligible = history.filter {
            checkCancellation()
            it.recordedAtEpochMs in sinceEpochMs..nowEpochMs && it.unitPriceCents > 0L &&
                it.canonicalProductKey.isNotBlank() &&
                !it.storeName.isNullOrBlank()
        }
        if (eligible.isEmpty()) return emptyList()

        val groups = clusterEquivalentItems(
            items = eligible,
            aliases = aliases,
            identities = identities,
            requireSameBrand = false,
            checkCancellation = checkCancellation,
        )

        val storeNames = mutableMapOf<String, String>()
        return groups.mapNotNull { cluster ->
            checkCancellation()
            val byStore = cluster.groupBy { row ->
                val name = row.storeName!!
                storeNames.getOrPut(name) { normalizeStore(name) }
            }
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
                    conditionLabel = latest.tierLabel,
                    wasPurchased = latest.wasPurchased,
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

    fun buildStoreLeaderboard(rankings: List<ProductStoreRanking>, checkCancellation: () -> Unit = {}): List<StoreLeaderboardEntry> {
        if (rankings.isEmpty()) return emptyList()
        val displayNames = mutableMapOf<String, String>()
        val wins = mutableMapOf<String, Int>()
        val appearances = mutableMapOf<String, Int>()

        rankings.forEach { ranking ->
            checkCancellation()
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
        identities: ProductIdentityLookup = ProductIdentityCache(knownUserBrands),
        checkCancellation: () -> Unit = {},
    ): PersonalInflationReport {
        val valid = history.filter { checkCancellation(); it.wasPurchased && it.unitPriceCents > 0L && it.canonicalProductKey.isNotBlank() }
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
            identities = identities,
            requireSameBrand = true,
            checkCancellation = checkCancellation,
        )

        val comparedItems = clusters.mapNotNull { cluster ->
            checkCancellation()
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

    private data class ClusterBucket(
        val canonicalKey: String,
        val tier: br.com.cido.core.domain.model.PricingTier,
        val minimum: Long,
        val measure: ProductMeasureSignature,
        val qualifiers: Set<String>,
        val brand: String?,
    )

    private data class IndexedCluster(val order: Int, val rows: MutableList<HistoricalProductPrice>)

    /** Direct alias neighbors only. Transitive aliases must not merge groups the user never linked. */
    private fun clusterEquivalentItems(
        items: List<HistoricalProductPrice>,
        aliases: List<ProductAliasRule>,
        identities: ProductIdentityLookup,
        requireSameBrand: Boolean,
        checkCancellation: () -> Unit,
    ): List<List<HistoricalProductPrice>> {
        val same = mutableMapOf<String, MutableSet<String>>()
        val rejected = mutableSetOf<Pair<String, String>>()
        aliases.forEach { alias ->
            checkCancellation()
            if (alias.relation == ProductAliasRelation.SAME_PRODUCT) {
                same.getOrPut(alias.sourceKey) { linkedSetOf() }.add(alias.targetKey)
                same.getOrPut(alias.targetKey) { linkedSetOf() }.add(alias.sourceKey)
            } else {
                rejected.add(alias.sourceKey to alias.targetKey)
                rejected.add(alias.targetKey to alias.sourceKey)
            }
        }
        val clusters = mutableListOf<MutableList<HistoricalProductPrice>>()
        val index = mutableMapOf<ClusterBucket, IndexedCluster>()
        for (item in items) {
            checkCancellation()
            val identity = identities.parse(item)
            val measure = if (item.measureSignature.isPerKg) ProductMeasureSignature(isPerKg = true) else item.measureSignature
            val bucket = ClusterBucket(item.canonicalProductKey, item.tier, item.minQtyMilli, measure,
                identity.criticalQualifiers, if (requireSameBrand) item.brandNorm?.trim()?.lowercase().orEmpty() else null)
            // No explicit physical measure means no comparison, even for an identical canonical key.
            val comparable = measure.isPerKg || measure.hasExplicitMeasure
            val target = if (aliases.isEmpty()) {
                if (comparable) index[bucket] else null
            } else if (!comparable) null else {
                val keys = same[item.canonicalProductKey].orEmpty() + item.canonicalProductKey
                keys.mapNotNull { key ->
                    checkCancellation()
                    if ((item.canonicalProductKey to key) in rejected) null else index[bucket.copy(canonicalKey = key)]
                }.minByOrNull { it.order }
            }
            if (target != null) target.rows.add(item) else {
                val rows = mutableListOf(item)
                val cluster = IndexedCluster(clusters.size, rows)
                clusters.add(rows)
                index.putIfAbsent(bucket, cluster)
            }
        }
        return clusters
    }

    private fun normalizeStore(name: String): String =
        name.trim().lowercase().replace(STORE_WHITESPACE, " ")

    internal fun percentBps(deltaCents: Long, baselineCents: Long): Long {
        if (baselineCents <= 0L) return 0L
        return BigDecimal.valueOf(deltaCents)
            .multiply(BigDecimal.valueOf(10_000L))
            .divide(BigDecimal.valueOf(baselineCents), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }
}
