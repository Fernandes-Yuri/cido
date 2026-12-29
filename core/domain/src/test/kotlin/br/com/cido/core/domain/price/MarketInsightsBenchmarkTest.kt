package br.com.cido.core.domain.price

import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class MarketInsightsBenchmarkTest {
    @Test(timeout = 600_000)
    fun timeTheCompletePipelineWithOneBoundedIdentityCache() {
        assumeTrue(System.getenv("CIDO_RUN_PRICE_BENCHMARK") == "true")
        for (size in listOf(1_000, 10_000, 50_000)) {
            for (distinct in listOf(true, false)) {
                val rows = (0 until size).map { index ->
                    HistoricalProductPrice("item-$index", "session-$index", "Loja ${index % 2}",
                        "Produto ${if (distinct) index else index % 101} 1kg", null, null, "product-${if (distinct) index else index % 101}",
                        ProductMeasureSignature(massMg = 1_000_000L), 500L + index % 200, index.toLong())
                }
                var summaries = 0
                var rankings = 0
                var actual = emptyList<ProductPriceSummary>()
                val fullNanos = measureNanoTime {
                    val identities = ProductIdentityCache()
                    actual = ProductPriceHistoryMatcher.buildRecentSummaries(rows, PriceComparisonWindow.LAST_PURCHASE,
                        identities = identities)
                    summaries = actual.size
                    val stores = MarketIntelligenceEngine.compareStoresByProduct(rows, identities = identities)
                    rankings = stores.size
                    MarketIntelligenceEngine.buildStoreLeaderboard(stores)
                    MarketIntelligenceEngine.computePersonalInflationRadar(rows, identities = identities)
                }
                var expected = emptyList<ProductPriceSummary>()
                val referenceNanos = measureNanoTime {
                    expected = fullHistorySummariesForRegression(rows, PriceComparisonWindow.LAST_PURCHASE)
                }
                assertEquals(expected, actual)
                assertEquals(20, summaries)
                println("CIDO_MARKET_FULL_BENCH rows=$size distinct=$distinct previous_summary_ms=${referenceNanos / 1_000_000} full_pipeline_ms=${fullNanos / 1_000_000} summaries=$summaries rankings=$rankings")
            }
        }
    }

    @Test(timeout = 600_000)
    fun compareLegacyGroupingAndIndexedFullEngineAtIncreasingCardinality() {
        assumeTrue(System.getenv("CIDO_RUN_PRICE_BENCHMARK") == "true")
        for (size in listOf(1_000, 10_000, 50_000)) {
            for (distinct in listOf(true, false)) {
                val rows = (0 until size).map { index ->
                    HistoricalProductPrice("item-$index", "session-$index", "Loja ${index % 2}",
                        "Produto ${if (distinct) index else index % 101} 1kg", null, null, "product-${if (distinct) index else index % 101}",
                        ProductMeasureSignature(massMg = 1_000_000L), 500L + index % 200, index.toLong())
                }
                var baselineCount = 0
                val legacyNanos = measureNanoTime {
                    baselineCount = LegacyMarketClustering.clusterEquivalentItems(rows, emptyList(), emptySet(), false)
                        .count { group -> group.map { it.storeName }.distinct().size > 1 }
                }
                var actualCount = 0
                val indexedNanos = measureNanoTime { actualCount = MarketIntelligenceEngine.compareStoresByProduct(rows).size }
                assertEquals(baselineCount, actualCount)
                println("CIDO_MARKET_BENCH rows=$size distinct=$distinct legacy_grouping_ms=${legacyNanos / 1_000_000} indexed_full_engine_ms=${indexedNanos / 1_000_000} rankings=$actualCount")
            }
        }
    }
}
