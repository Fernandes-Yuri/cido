package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.PricingTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketIntelligenceEngineTest {
    private val dayMs = 86_400_000L

    private fun entry(
        id: String,
        store: String?,
        label: String,
        key: String,
        priceCents: Long,
        tsMs: Long,
        brand: String? = null,
        massMg: Long? = null,
        volumeMicroL: Long? = null,
        isPerKg: Boolean = false,
    ) = HistoricalProductPrice(
        itemId = id,
        sessionId = "sess-$id",
        storeName = store,
        label = label,
        brandRaw = brand,
        brandNorm = brand?.lowercase(),
        canonicalProductKey = key,
        measureSignature = ProductMeasureSignature(
            massMg = massMg,
            volumeMicroL = volumeMicroL,
            isPerKg = isPerKg,
        ),
        unitPriceCents = priceCents,
        recordedAtEpochMs = tsMs,
    )

    @Test
    fun confirmedNamesTakePriorityOverTruncatedText() {
        for (title in listOf("LT UHT INT PIRAC", "BISC RECH", "???")) {
            assertEquals(ProductNameConfidence.LOW_CONFIDENCE, ProductNameConfidence.evaluate(title, null))
            assertEquals(ProductNameConfidence.USER_VERIFIED, ProductNameConfidence.evaluate(title, null, true))
        }
        assertEquals(ProductNameConfidence.HIGH, ProductNameConfidence.evaluate("Arroz integral", "Marca"))
        assertEquals(ProductNameConfidence.LOW_CONFIDENCE, ProductNameConfidence.evaluate("Leite integral", "Pira..."))
    }

    @Test
    fun tiersAndWholesaleThresholdsCannotBeComparedAcrossStores() {
        val retail = entry("a", "A", "Arroz 1kg", "arroz", 800L, 10L, massMg = 1000000L)
        val wholesale = retail.copy(itemId = "b", storeName = "B", unitPriceCents = 600L,
            tier = PricingTier.WHOLESALE, minQtyMilli = 3000L, wasPurchased = false)
        val other = wholesale.copy(itemId = "c", storeName = "C", minQtyMilli = 6000L)
        val history = listOf(retail, wholesale, other)
        assertTrue(MarketIntelligenceEngine.compareStoresByProduct(history).isEmpty())
        val cards = ProductPriceHistoryMatcher.buildRecentSummaries(history, PriceComparisonWindow.LAST_PURCHASE)
        assertEquals(3, cards.size)
        assertEquals(listOf("Varejo"), cards.filter { it.purchased }.map { it.modality })
        assertEquals(setOf("Atacado ≥ 3", "Atacado ≥ 6"), cards.filterNot { it.purchased }.map { it.modality }.toSet())
        assertNull(ProductPriceHistoryMatcher.compare(
            current = ProductIdentityParser.parse("Arroz 1kg"),
            currentPriceCents = 800L,
            currentTimestampMs = 20L,
            history = listOf(wholesale),
            window = PriceComparisonWindow.LAST_PURCHASE,
        ).referencePriceCents)
        assertEquals(1, MarketIntelligenceEngine.compareStoresByProduct(
            history + other.copy(itemId = "d", minQtyMilli = 3000L),
        ).size)
    }

    @Test
    fun `compareStoresByProduct ranks stores strictly by measure and respects aliases`() {
        val history = listOf(
            entry("1", "Assaí", "Arroz Tipo 1 5kg", "arroz tipo_1|m=5000000", 2_490L, 10 * dayMs, massMg = 5_000_000L),
            entry("2", "Carrefour", "Arroz Tipo 1 5kg", "arroz tipo_1|m=5000000", 2_990L, 11 * dayMs, massMg = 5_000_000L),
            // Different measure (1kg vs 5kg) must NOT be mixed
            entry("3", "Carrefour", "Arroz Tipo 1 1kg", "arroz tipo_1|m=1000000", 790L, 12 * dayMs, massMg = 1_000_000L),
            // Missing store name must be ignored
            entry("4", "   ", "Arroz Tipo 1 5kg", "arroz tipo_1|m=5000000", 1_990L, 13 * dayMs, massMg = 5_000_000L),
            // Aliased keys same measure and critical qualifier MUST merge
            entry("5", "Assaí", "Cafe Extra Forte 500g", "cafe extra_forte|m=500000", 1_800L, 10 * dayMs, massMg = 500_000L),
            entry("6", "Extra", "Cafe Torrado Extra Forte 500g", "cafe torrado_extra_forte|m=500000", 2_000L, 11 * dayMs, massMg = 500_000L),
        )
        val aliases = listOf(
            ProductAliasRule("cafe extra_forte|m=500000", "cafe torrado_extra_forte|m=500000", ProductAliasRelation.SAME_PRODUCT),
        )

        val rankings = MarketIntelligenceEngine.compareStoresByProduct(history, aliases)
        assertEquals(2, rankings.size)
        val arroz = rankings.first { it.displayLabel.contains("Arroz") }
        assertEquals("Assaí", arroz.cheapestStoreName)
        assertEquals(2_490L, arroz.cheapestPriceCents)
        assertEquals(2_990L, arroz.highestPriceCents)
        assertEquals(500L, arroz.maxSavingsCents)
        assertEquals(1_672L, arroz.maxSavingsBps)
        assertEquals(2, arroz.stores.size)
    }

    @Test
    fun `compareStoresByProduct respects NOT_SAME alias rule`() {
        val history = listOf(
            entry("1", "Loja A", "Leite 1L", "leite_a|v=1000000", 499L, 10 * dayMs, volumeMicroL = 1_000_000L),
            entry("2", "Loja B", "Leite 1L", "leite_b|v=1000000", 699L, 11 * dayMs, volumeMicroL = 1_000_000L),
        )
        val rankings = MarketIntelligenceEngine.compareStoresByProduct(
            history,
            listOf(ProductAliasRule("leite_a|v=1000000", "leite_b|v=1000000", ProductAliasRelation.NOT_SAME)),
        )
        assertTrue(rankings.isEmpty())
    }

    @Test
    fun `buildStoreLeaderboard counts wins and shared basket total`() {
        val history = listOf(
            entry("1", "Assaí", "Arroz 5kg", "arroz|m=5000000", 2_500L, 1 * dayMs, massMg = 5_000_000L),
            entry("2", "Extra", "Arroz 5kg", "arroz|m=5000000", 3_000L, 1 * dayMs, massMg = 5_000_000L),
            entry("3", "Assaí", "Feijão 1kg", "feijao|m=1000000", 800L, 1 * dayMs, massMg = 1_000_000L),
            entry("4", "Extra", "Feijão 1kg", "feijao|m=1000000", 750L, 1 * dayMs, massMg = 1_000_000L),
            entry("5", "Assaí", "Óleo 900ml", "oleo|v=900000", 650L, 1 * dayMs, volumeMicroL = 900_000L),
            entry("6", "Extra", "Óleo 900ml", "oleo|v=900000", 720L, 1 * dayMs, volumeMicroL = 900_000L),
        )
        val rankings = MarketIntelligenceEngine.compareStoresByProduct(history)
        val leaderboard = MarketIntelligenceEngine.buildStoreLeaderboard(rankings)

        assertEquals(2, leaderboard.size)
        assertEquals("Assaí", leaderboard[0].storeDisplayName)
        assertEquals(2, leaderboard[0].cheapestWinsCount)
        assertEquals(3_950L, leaderboard[0].sharedBasketTotalCents)
        assertEquals("Extra", leaderboard[1].storeDisplayName)
        assertEquals(1, leaderboard[1].cheapestWinsCount)
        assertEquals(4_470L, leaderboard[1].sharedBasketTotalCents)
    }

    @Test
    fun `computePersonalInflationRadar splits risers drops stable and honors window`() {
        val now = 60 * dayMs
        val history = listOf(
            // Cafe rose +20% within window
            entry("1", "Assaí", "Cafe 500g", "cafe|m=500000", 1_000L, 40 * dayMs, brand = "Pilao", massMg = 500_000L),
            entry("2", "Assaí", "Cafe 500g", "cafe|m=500000", 1_200L, 58 * dayMs, brand = "Pilao", massMg = 500_000L),
            // Leite dropped -10% within window
            entry("3", "Extra", "Leite 1L", "leite|v=1000000", 500L, 45 * dayMs, brand = "Parmalat", volumeMicroL = 1_000_000L),
            entry("4", "Extra", "Leite 1L", "leite|v=1000000", 450L, 59 * dayMs, brand = "Parmalat", volumeMicroL = 1_000_000L),
            // Arroz stable (+1%)
            entry("5", "Assaí", "Arroz 5kg", "arroz|m=5000000", 2_000L, 45 * dayMs, brand = "Camil", massMg = 5_000_000L),
            entry("6", "Assaí", "Arroz 5kg", "arroz|m=5000000", 2_020L, 59 * dayMs, brand = "Camil", massMg = 5_000_000L),
            // Old baseline outside 30-day window should be excluded
            entry("7", "Assaí", "Cafe 500g", "cafe|m=500000", 500L, 5 * dayMs, brand = "Pilao", massMg = 500_000L),
            // Different brand must NOT mix in personal inflation
            entry("8", "Assaí", "Cafe 500g", "cafe|m=500000", 3_000L, 57 * dayMs, brand = "Melitta", massMg = 500_000L),
        )

        val report = MarketIntelligenceEngine.computePersonalInflationRadar(
            history = history,
            windowDays = 30L,
            nowEpochMs = now,
        )
        assertEquals(3, report.comparedProductsCount)
        assertEquals(3_500L, report.basketBaselineCents)
        assertEquals(3_670L, report.basketLatestCents)
        assertEquals(170L, report.basketDeltaCents)
        assertEquals(486L, report.basketDeltaBps)
        assertEquals(1, report.topRisers.size)
        assertEquals(2_000L, report.topRisers.first().deltaBps)
        assertEquals(1, report.topDrops.size)
        assertEquals(-1_000L, report.topDrops.first().deltaBps)
        assertEquals(1, report.stableCount)
    }

    @Test
    fun `empty leaderboard shared basket is null when stores do not overlap on all items`() {
        val history = listOf(
            entry("1", "A", "Item 1", "i1|m=1000", 100L, 1 * dayMs, massMg = 1_000L),
            entry("2", "B", "Item 1", "i1|m=1000", 120L, 1 * dayMs, massMg = 1_000L),
            entry("3", "B", "Item 2", "i2|m=1000", 200L, 1 * dayMs, massMg = 1_000L),
            entry("4", "C", "Item 2", "i2|m=1000", 180L, 1 * dayMs, massMg = 1_000L),
        )
        val leaderboard = MarketIntelligenceEngine.buildStoreLeaderboard(
            MarketIntelligenceEngine.compareStoresByProduct(history),
        )
        assertEquals(3, leaderboard.size)
        assertNull(leaderboard.first().sharedBasketTotalCents)
    }
}
