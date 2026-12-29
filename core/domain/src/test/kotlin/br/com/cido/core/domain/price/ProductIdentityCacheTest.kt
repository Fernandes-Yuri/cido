package br.com.cido.core.domain.price

import br.com.cido.core.domain.model.PricingTier
import org.junit.Assert.*
import org.junit.Test

class ProductIdentityCacheTest {
    private fun row(i: Int) = HistoricalProductPrice("item-$i", "session-$i", "Loja ${i % 3}",
        if (i % 7 == 0) "Leite zero lactose 1L" else "Arroz integral ${i % 13} 1kg",
        if (i % 5 == 0) "Marca A" else "Marca B", if (i % 5 == 0) "marca a" else "marca b",
        "product-${i % 17}", when { i % 11 == 0 -> ProductMeasureSignature()
            i % 9 == 0 -> ProductMeasureSignature(isPerKg = true)
            else -> ProductMeasureSignature(massMg = 1_000_000L) },
        500L + i, i.toLong() * 86_400_000L,
        tier = if (i % 6 == 0) PricingTier.WHOLESALE else PricingTier.RETAIL,
        minQtyMilli = if (i % 6 == 0) 2000 else 1000)

    @Test fun cachedAndUncachedFullResultsMatchWithAliasesBrandsQualifiersMeasuresAndEvictions() {
        val history = (0 until 120).map(::row)
        val brands = setOf("Marca A", "Marca B")
        val aliases = listOf(ProductAliasRule("product-1", "product-2", ProductAliasRelation.SAME_PRODUCT),
            ProductAliasRule("product-2", "product-3", ProductAliasRelation.SAME_PRODUCT),
            ProductAliasRule("product-1", "product-3", ProductAliasRelation.NOT_SAME))
        val reference = ProductIdentityLookup { entry -> ProductIdentityParser.parse(entry.label, entry.brandRaw,
            knownUserBrands = brands, isPerKgHint = entry.measureSignature.isPerKg) }
        for (limit in listOf(3, 50_000)) {
            val shared = ProductIdentityCache(brands, maximumEntries = limit)
            for (window in PriceComparisonWindow.entries) {
                assertEquals(ProductPriceHistoryMatcher.buildRecentSummaries(history, window, aliases, brands, identities = reference),
                    ProductPriceHistoryMatcher.buildRecentSummaries(history, window, aliases, brands, identities = shared))
            }
            val rankings = MarketIntelligenceEngine.compareStoresByProduct(history, aliases, brands, identities = shared)
            assertEquals(MarketIntelligenceEngine.compareStoresByProduct(history, aliases, brands, identities = reference), rankings)
            assertEquals(MarketIntelligenceEngine.computePersonalInflationRadar(history, aliases, knownUserBrands = brands, identities = reference),
                MarketIntelligenceEngine.computePersonalInflationRadar(history, aliases, knownUserBrands = brands, identities = shared))
            assertEquals(MarketIntelligenceEngine.buildStoreLeaderboard(rankings),
                MarketIntelligenceEngine.buildStoreLeaderboard(MarketIntelligenceEngine.compareStoresByProduct(history, aliases, brands, identities = reference)))
        }
    }

    @Test fun preparedBrandDictionaryKeepsLongestMatchStableTiePriorityAndAmbiguousContext() {
        val learned = linkedSetOf("abcde", "MÁRCA Z")
        val prepared = BrazilianBrandLexicon.prepareBrands(learned)
        val cases = mapOf(
            "arroz abcde camil 1kg" to "camil",
            "arroz marca z camil 1kg" to "marca z",
            "azeite extra virgem 1l" to null,
            "pao do dia" to null,
            "cerveja original 600ml" to "original",
            "arroz marca extra 1kg" to "extra",
            "refrigerante coca cola 1l" to "coca cola",
        )
        for ((text, expected) in cases) {
            assertEquals(expected, BrazilianBrandLexicon.findBrandInNormalizedText(text, prepared)?.normalizedBrand)
            assertEquals(BrazilianBrandLexicon.findBrandInNormalizedText(text, learned),
                BrazilianBrandLexicon.findBrandInNormalizedText(text, prepared))
        }
        learned.add("arroz marca")
        assertEquals("marca z", BrazilianBrandLexicon.findBrandInNormalizedText("arroz marca z 1kg", prepared)?.normalizedBrand)
    }

    @Test fun boundedCacheDoesNotConfuseLabelsBrandOrWeightAndSnapshotsTheBrandDictionary() {
        val brands = mutableSetOf("Marca A")
        val cache = ProductIdentityCache(brands, maximumEntries = 2)
        val first = row(1)
        val parsed = cache.parse(first)
        assertSame(parsed, cache.parse(first.copy(itemId = "another-row")))
        val otherBrand = first.copy(brandRaw = "Marca A")
        assertEquals(ProductIdentityParser.parse(otherBrand.label, "Marca A", knownUserBrands = setOf("Marca A")), cache.parse(otherBrand))
        val perKg = first.copy(measureSignature = ProductMeasureSignature(isPerKg = true))
        assertEquals(ProductIdentityParser.parse(perKg.label, perKg.brandRaw, knownUserBrands = setOf("Marca A"),
            isPerKgHint = true), cache.parse(perKg))
        assertNotSame(parsed, cache.parse(first)) // Oldest entry was evicted without changing its meaning.
        brands.add("Arroz integral")
        val next = first.copy(label = "Arroz integral 1kg", brandRaw = null)
        assertEquals(ProductIdentityParser.parse(next.label, knownUserBrands = setOf("Marca A")), cache.parse(next))
    }
}
