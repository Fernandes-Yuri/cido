package br.com.cido.core.domain.price

import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class MarketInsightsBenchmarkTest {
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
