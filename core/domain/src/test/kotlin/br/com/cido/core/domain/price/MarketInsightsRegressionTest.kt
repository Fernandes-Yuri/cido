package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.PricingTier
import java.util.concurrent.CancellationException
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class MarketInsightsRegressionTest {
    private fun price(id: Int, key: String = "arroz", store: String = "Loja A", at: Long = id.toLong()) =
        HistoricalProductPrice("id-$id", "session-$id", store, "Arroz 1kg", "Marca", "marca", key,
            ProductMeasureSignature(massMg = 1_000_000L), 500L + id, at)

    @Test
    fun directAliasesNegativeRulesMeasuresQualifiersAndBrandsKeepLegacyGroupingAcrossOrders() {
        val aliases = listOf(ProductAliasRule("a", "b", ProductAliasRelation.SAME_PRODUCT),
            ProductAliasRule("b", "c", ProductAliasRelation.SAME_PRODUCT),
            ProductAliasRule("a", "c", ProductAliasRelation.NOT_SAME))
        val rows = (0 until 120).map { i ->
            price(i, listOf("a", "b", "c", "other")[i % 4], "Loja ${i % 3}")
                .copy(label = if (i % 7 == 0) "Leite zero lactose 1L" else "Arroz 1kg",
                    brandRaw = if (i % 5 == 0) "Outra marca" else "Marca",
                    brandNorm = if (i % 5 == 0) "outra marca" else "marca",
                    tier = if (i % 9 == 0) PricingTier.CLUB else PricingTier.RETAIL,
                    measureSignature = if (i % 11 == 0) ProductMeasureSignature() else ProductMeasureSignature(massMg = 1_000_000L))
        }
        repeat(8) { seed ->
            val history = rows.shuffled(Random(seed))
            val expected = LegacyMarketClustering.clusterEquivalentItems(history, aliases, emptySet(), false)
                .filter { group -> group.map { it.storeName }.distinct().size >= 2 }
                .map { group ->
                    group.maxBy { it.recordedAtEpochMs }.canonicalProductKey to group.groupBy { it.storeName!! }
                        .mapValues { (_, store) -> store.maxBy { it.recordedAtEpochMs }.unitPriceCents }
                }.groupingBy { it }.eachCount()
            val actual = MarketIntelligenceEngine.compareStoresByProduct(history, aliases)
                .map { it.canonicalProductKey to it.stores.associate { store -> store.storeDisplayName to store.latestPriceCents } }
                .groupingBy { it }.eachCount()
            assertEquals(expected, actual)
        }
    }

    @Test
    fun selectedWindowExcludesOldAndFutureObservationsWithoutMixingPriceConditions() {
        val day = 86_400_000L
        val now = 200 * day
        val rows = listOf(price(1, store = "Loja antiga", at = now - 100 * day),
            price(2, store = "Loja recente", at = now - day),
            price(3, store = "Loja recente B", at = now - 2 * day),
            price(4, store = "Loja futura", at = now + day),
            price(5, store = "Loja clube", at = now).copy(tier = PricingTier.CLUB))
        val recent = MarketIntelligenceEngine.compareStoresByProduct(rows, sinceEpochMs = now - 30 * day, nowEpochMs = now)
        assertEquals(setOf("Loja recente", "Loja recente B"), recent.single().stores.map { it.storeDisplayName }.toSet())
        assertTrue(recent.single().stores.all { it.conditionLabel == "Varejo" })
        val insufficient = MarketIntelligenceEngine.compareStoresByProduct(rows, sinceEpochMs = now - day, nowEpochMs = now)
        assertTrue(insufficient.isEmpty())
        val historical = MarketIntelligenceEngine.compareStoresByProduct(rows, nowEpochMs = now)
        assertEquals(3, historical.single().stores.size)
    }

    @Test
    fun calculationCooperativelyStopsBeforePublishingAnObsoleteResult() {
        var checks = 0
        try {
            MarketIntelligenceEngine.compareStoresByProduct((0 until 50_000).map { price(it) }, checkCancellation = {
                if (++checks == 100) throw CancellationException("Filter changed")
            })
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertEquals(100, checks)
    }

    @Test
    fun limitedSummariesMatchTheFirstResultsOfAnUnboundedCalculationIncludingFuzzyReferences() {
        val rows = (0 until 60).map { price(it, "key-${it % 25}").copy(label = "Arroz produto ${it % 25} 1kg") }
        for (window in PriceComparisonWindow.entries) {
            val all = ProductPriceHistoryMatcher.buildRecentSummaries(rows, window, limit = 1000)
            assertEquals(all.take(5), ProductPriceHistoryMatcher.buildRecentSummaries(rows, window, limit = 5))
            assertTrue(ProductPriceHistoryMatcher.buildRecentSummaries(rows, window, limit = 0).isEmpty())
        }
    }
}
