package br.com.jotta.core.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductPriceHistoryMatcherTest {
    private val dayMs = 86_400_000L
    private val nowMs = 1_766_335_000_000L

    private fun hist(
        id: String,
        label: String,
        priceCents: Long,
        daysAgo: Long,
        store: String? = "Mercado A",
        explicitBrand: String? = null,
        isPerKg: Boolean = false,
        knownBrands: Set<String> = emptySet(),
    ): HistoricalProductPrice {
        val parsed = ProductIdentityParser.parse(
            rawLabel = label,
            explicitBrand = explicitBrand,
            knownUserBrands = knownBrands,
            isPerKgHint = isPerKg,
        )
        return HistoricalProductPrice(
            itemId = id,
            sessionId = "sess-$id",
            storeName = store,
            label = label,
            brandRaw = parsed.brandRaw,
            brandNorm = parsed.brandNorm,
            canonicalProductKey = parsed.canonicalProductKey,
            measureSignature = parsed.measureSignature,
            unitPriceCents = priceCents,
            recordedAtEpochMs = nowMs - (daysAgo * dayMs),
        )
    }

    @Test
    fun `empty history returns NO_HISTORY`() {
        val current = ProductIdentityParser.parse("Arroz Camil 5kg")
        val res = ProductPriceHistoryMatcher.compare(current, 2_990L, nowMs, emptyList(), PriceComparisonWindow.LAST_PURCHASE)
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
        assertNull(res.trend)
    }

    @Test
    fun `same brand higher price reports HIGHER with exact delta cents and bps`() {
        val current = ProductIdentityParser.parse("Arroz Branco Tipo 1 Camil 5kg")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 2_800L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Arroz Branco Tipo 1 Camil 5kg", 2_500L, daysAgo = 10, store = "Assaí")),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(PriceTrend.HIGHER, res.trend)
        assertEquals(300L, res.deltaCents)
        assertEquals(1_200L, res.deltaBps)
        assertFalse(res.brandChanged)
        assertEquals("Assaí", res.referenceStoreName)
        assertEquals(MatchConfidence.EXACT_CANONICAL, res.matchConfidence)
    }

    @Test
    fun `same brand lower price reports LOWER`() {
        val current = ProductIdentityParser.parse("Café Tradicional Melitta 500g")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 1_840L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Café Tradicional Melitta 500g", 2_000L, daysAgo = 7)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceTrend.LOWER, res.trend)
        assertEquals(-160L, res.deltaCents)
        assertEquals(-800L, res.deltaBps)
    }

    @Test
    fun `cross-brand match with identical size flags brandChanged true`() {
        val current = ProductIdentityParser.parse("Arroz Branco Tipo 1 Camil 5kg")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 2_690L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Arroz Branco Tipo 1 Tio João 5kg", 2_990L, daysAgo = 14, store = "Carrefour")),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(PriceTrend.LOWER, res.trend)
        assertTrue(res.brandChanged)
        assertEquals("Tio Joao", res.referenceBrandRaw)
        assertEquals(MatchConfidence.EXACT_CANONICAL, res.matchConfidence)
    }

    @Test
    fun `cross-brand milk matches 1L against 1000ml`() {
        val current = ProductIdentityParser.parse("Leite Integral Italac 1000ml")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 549L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Leite Integral Piracanjuba 1L", 499L, daysAgo = 5)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(PriceTrend.HIGHER, res.trend)
        assertTrue(res.brandChanged)
    }

    @Test
    fun `cross-brand dipirona matches 500mg against 0,5g`() {
        val current = ProductIdentityParser.parse("Dipirona 500mg 20 cp Medley")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 990L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Dipirona 0,5g c/ 20 comp EMS", 1_190L, daysAgo = 20)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(PriceTrend.LOWER, res.trend)
        assertTrue(res.brandChanged)
    }

    @Test
    fun `strictly rejects different dosage 500mg vs 1g`() {
        val current = ProductIdentityParser.parse("Dipirona 1g 20 cp Medley")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 1_590L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Dipirona 500mg 20 cp Medley", 890L, daysAgo = 5)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects different pack count 10cp vs 20cp`() {
        val current = ProductIdentityParser.parse("Dipirona 500mg 20 cp EMS")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 1_200L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Dipirona 500mg 10 cp EMS", 650L, daysAgo = 5)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects different volume 1L vs 3L`() {
        val current = ProductIdentityParser.parse("Sabão líquido Omo 3L")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 3_990L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Sabão líquido Omo 1L", 1_590L, daysAgo = 5)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects shrinkflation 140g vs 120g`() {
        val current = ProductIdentityParser.parse("Biscoito Bauducco 120g")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 599L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Biscoito Bauducco 140g", 599L, daysAgo = 10)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects mass vs volume mismatch 1kg vs 1L`() {
        val current = ProductIdentityParser.parse("Sabão em pó Omo 1kg")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 1_790L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Sabão líquido Omo 1L", 1_790L, daysAgo = 5)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects different critical qualifier integral vs desnatado`() {
        val current = ProductIdentityParser.parse("Leite Desnatado Piracanjuba 1L")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 499L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Leite Integral Piracanjuba 1L", 499L, daysAgo = 5)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects integral vs zero lactose`() {
        val current = ProductIdentityParser.parse("Leite Zero Lactose Piracanjuba 1L")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 649L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Leite Integral Piracanjuba 1L", 499L, daysAgo = 3)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `strictly rejects bulk per-kg vs packaged weight`() {
        val current = ProductIdentityParser.parse("Batata Monalisa /kg", isPerKgHint = true)
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 699L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Batata Monalisa 1kg", 599L, daysAgo = 3)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `compares bulk per-kg against bulk per-kg`() {
        val current = ProductIdentityParser.parse("Batata Monalisa /kg", isPerKgHint = true)
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 699L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Batata Monalisa", 599L, daysAgo = 7, isPerKg = true)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(PriceTrend.HIGHER, res.trend)
        assertEquals(100L, res.deltaCents)
    }

    @Test
    fun `rejects missing measure against explicit measure`() {
        val current = ProductIdentityParser.parse("Café Melitta")
        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 1_890L,
            currentTimestampMs = nowMs,
            history = listOf(hist("1", "Café Melitta 500g", 1_790L, daysAgo = 4)),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `noise deadzone treats within plus-minus 2 percent as SAME_PRICE`() {
        val current = ProductIdentityParser.parse("Azeite Extra Virgem Gallo 500ml")
        val histEntry = listOf(hist("1", "Azeite Extra Virgem Gallo 500ml", 3_000L, daysAgo = 10))

        val exactUp = ProductPriceHistoryMatcher.compare(current, 3_060L, nowMs, histEntry, PriceComparisonWindow.LAST_PURCHASE)
        val exactDown = ProductPriceHistoryMatcher.compare(current, 2_940L, nowMs, histEntry, PriceComparisonWindow.LAST_PURCHASE)
        val above = ProductPriceHistoryMatcher.compare(current, 3_061L, nowMs, histEntry, PriceComparisonWindow.LAST_PURCHASE)
        val below = ProductPriceHistoryMatcher.compare(current, 2_939L, nowMs, histEntry, PriceComparisonWindow.LAST_PURCHASE)

        assertEquals(PriceTrend.SAME_PRICE, exactUp.trend)
        assertEquals(PriceTrend.SAME_PRICE, exactDown.trend)
        assertEquals(PriceTrend.HIGHER, above.trend)
        assertEquals(PriceTrend.LOWER, below.trend)
    }

    @Test
    fun `window DAYS_7 uses purchase inside 7 days`() {
        val current = ProductIdentityParser.parse("Leite Integral Piracanjuba 1L")
        val history = listOf(
            hist("1", "Leite Integral Piracanjuba 1L", 510L, daysAgo = 3, store = "Dia"),
            hist("2", "Leite Integral Piracanjuba 1L", 450L, daysAgo = 20, store = "Extra"),
        )
        val res = ProductPriceHistoryMatcher.compare(current, 550L, nowMs, history, PriceComparisonWindow.DAYS_7)
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals("Dia", res.referenceStoreName)
        assertEquals(510L, res.referencePriceCents)
    }

    @Test
    fun `window DAYS_7 returns OUTSIDE_WINDOW with latest prior record when none inside window`() {
        val current = ProductIdentityParser.parse("Leite Integral Piracanjuba 1L")
        val history = listOf(
            hist("1", "Leite Integral Piracanjuba 1L", 480L, daysAgo = 12, store = "Extra"),
            hist("2", "Leite Integral Piracanjuba 1L", 450L, daysAgo = 40, store = "Assaí"),
        )
        val res = ProductPriceHistoryMatcher.compare(current, 520L, nowMs, history, PriceComparisonWindow.DAYS_7)
        assertEquals(PriceComparisonStatus.OUTSIDE_WINDOW, res.status)
        assertEquals("Extra", res.referenceStoreName)
        assertEquals(480L, res.referencePriceCents)
    }

    @Test
    fun `window DAYS_15 DAYS_30 DAYS_90 behave accurately`() {
        val current = ProductIdentityParser.parse("Leite Integral Piracanjuba 1L")
        val history = listOf(
            hist("1", "Leite Integral Piracanjuba 1L", 500L, daysAgo = 10, store = "S10"),
            hist("2", "Leite Integral Piracanjuba 1L", 490L, daysAgo = 25, store = "S25"),
            hist("3", "Leite Integral Piracanjuba 1L", 470L, daysAgo = 80, store = "S80"),
        )
        assertEquals(PriceComparisonStatus.COMPARED, ProductPriceHistoryMatcher.compare(current, 520L, nowMs, history, PriceComparisonWindow.DAYS_15).status)
        assertEquals("S10", ProductPriceHistoryMatcher.compare(current, 520L, nowMs, history, PriceComparisonWindow.DAYS_15).referenceStoreName)
        assertEquals("S10", ProductPriceHistoryMatcher.compare(current, 520L, nowMs, history, PriceComparisonWindow.DAYS_30).referenceStoreName)
        assertEquals("S10", ProductPriceHistoryMatcher.compare(current, 520L, nowMs, history, PriceComparisonWindow.DAYS_90).referenceStoreName)

        val onlyOld = listOf(hist("3", "Leite Integral Piracanjuba 1L", 470L, daysAgo = 80, store = "S80"))
        assertEquals(PriceComparisonStatus.OUTSIDE_WINDOW, ProductPriceHistoryMatcher.compare(current, 520L, nowMs, onlyOld, PriceComparisonWindow.DAYS_30).status)
        assertEquals(PriceComparisonStatus.COMPARED, ProductPriceHistoryMatcher.compare(current, 520L, nowMs, onlyOld, PriceComparisonWindow.DAYS_90).status)
    }

    @Test
    fun `window LOWEST_EVER selects cheapest historical price regardless of recency`() {
        val current = ProductIdentityParser.parse("Café Tradicional Pilão 500g")
        val history = listOf(
            hist("1", "Café Tradicional Pilão 500g", 2_190L, daysAgo = 5, store = "Recente"),
            hist("2", "Café Tradicional Melitta 500g", 1_690L, daysAgo = 60, store = "Promo"),
            hist("3", "Café Tradicional Pilão 500g", 1_990L, daysAgo = 30, store = "Medio"),
        )
        val res = ProductPriceHistoryMatcher.compare(current, 1_950L, nowMs, history, PriceComparisonWindow.LOWEST_EVER)
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals("Promo", res.referenceStoreName)
        assertEquals(1_690L, res.referencePriceCents)
        assertEquals(PriceTrend.HIGHER, res.trend)
        assertTrue(res.brandChanged)
    }

    @Test
    fun `ignores historical records at or after current timestamp`() {
        val current = ProductIdentityParser.parse("Arroz Camil 5kg")
        val future = HistoricalProductPrice(
            itemId = "f",
            sessionId = "sf",
            storeName = "Futuro",
            label = "Arroz Camil 5kg",
            brandRaw = "Camil",
            brandNorm = "camil",
            canonicalProductKey = current.canonicalProductKey,
            measureSignature = current.measureSignature,
            unitPriceCents = 1_990L,
            recordedAtEpochMs = nowMs,
        )
        val res = ProductPriceHistoryMatcher.compare(current, 2_500L, nowMs, listOf(future), PriceComparisonWindow.LAST_PURCHASE)
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `alias NOT_SAME blocks even exact canonical match`() {
        val current = ProductIdentityParser.parse("Arroz Branco Tipo 1 Camil 5kg")
        val prev = hist("1", "Arroz Branco Tipo 1 Tio João 5kg", 2_400L, daysAgo = 10)
        val blocked = listOf(ProductAliasRule(current.canonicalProductKey, prev.canonicalProductKey, ProductAliasRelation.NOT_SAME))

        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 2_800L,
            currentTimestampMs = nowMs,
            history = listOf(prev),
            window = PriceComparisonWindow.LAST_PURCHASE,
            aliases = blocked,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `alias SAME_PRODUCT links different canonical tokens with matching measure and qualifiers`() {
        val current = ProductIdentityParser.parse("Creme Dental Menta Refrescante Colgate 90g")
        val prev = hist("1", "Creme Dental Total Clean Sorriso 90g", 599L, daysAgo = 14)
        val allowed = listOf(ProductAliasRule(current.canonicalProductKey, prev.canonicalProductKey, ProductAliasRelation.SAME_PRODUCT))

        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 699L,
            currentTimestampMs = nowMs,
            history = listOf(prev),
            window = PriceComparisonWindow.LAST_PURCHASE,
            aliases = allowed,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(MatchConfidence.ALIAS_CONFIRMED, res.matchConfidence)
    }

    @Test
    fun `alias SAME_PRODUCT still cannot bypass strict measure gate`() {
        val current = ProductIdentityParser.parse("Sabão em pó Omo 1,6kg")
        val prev = hist("1", "Sabão em pó Omo 800g", 1_190L, daysAgo = 10)
        val badAlias = listOf(ProductAliasRule(current.canonicalProductKey, prev.canonicalProductKey, ProductAliasRelation.SAME_PRODUCT))

        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 2_290L,
            currentTimestampMs = nowMs,
            history = listOf(prev),
            window = PriceComparisonWindow.LAST_PURCHASE,
            aliases = badAlias,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `fuzzy brand candidate triggers when leading root matches and dice at least 0_75`() {
        val current = ProductIdentityParser.parse("Molho Tomate Tradicional RegionalAlfa 340g")
        val prev = hist("1", "Molho Tomate Tradicional RegionalBeta 340g", 299L, daysAgo = 10)

        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 349L,
            currentTimestampMs = nowMs,
            history = listOf(prev),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.COMPARED, res.status)
        assertEquals(MatchConfidence.FUZZY_BRAND_CANDIDATE, res.matchConfidence)
    }

    @Test
    fun `fuzzy match rejects when leading root differs`() {
        val current = ProductIdentityParser.parse("Feijão Carioca Tipo 1 RegionalAlfa 1kg")
        val prev = hist("1", "Arroz Carioca Tipo 1 RegionalBeta 1kg", 799L, daysAgo = 10)

        val res = ProductPriceHistoryMatcher.compare(
            current = current,
            currentPriceCents = 899L,
            currentTimestampMs = nowMs,
            history = listOf(prev),
            window = PriceComparisonWindow.LAST_PURCHASE,
        )
        assertEquals(PriceComparisonStatus.NO_HISTORY, res.status)
    }

    @Test
    fun `formatDeltaPercentPtBr formats positive negative and tenths cleanly`() {
        assertEquals("+12%", ProductPriceHistoryMatcher.formatDeltaPercentPtBr(1_200L))
        assertEquals("+12,5%", ProductPriceHistoryMatcher.formatDeltaPercentPtBr(1_250L))
        assertEquals("−8%", ProductPriceHistoryMatcher.formatDeltaPercentPtBr(-800L))
        assertEquals("−3,4%", ProductPriceHistoryMatcher.formatDeltaPercentPtBr(-340L))
        assertEquals("0%", ProductPriceHistoryMatcher.formatDeltaPercentPtBr(0L))
    }

    @Test
    fun `buildRecentSummaries groups by canonical key and computes latest delta`() {
        val history = listOf(
            hist("1", "Arroz Branco Tipo 1 Camil 5kg", 2_890L, daysAgo = 2, store = "Assaí"),
            hist("2", "Arroz Branco Tipo 1 Tio João 5kg", 2_590L, daysAgo = 16, store = "Carrefour"),
            hist("3", "Leite Integral Piracanjuba 1L", 499L, daysAgo = 3, store = "Dia"),
        )
        val summaries = ProductPriceHistoryMatcher.buildRecentSummaries(history, PriceComparisonWindow.LAST_PURCHASE)
        assertEquals(2, summaries.size)
        val arroz = summaries.first { it.canonicalProductKey.contains("arroz") }
        assertEquals(2_890L, arroz.latestPriceCents)
        assertEquals(PriceComparisonStatus.COMPARED, arroz.comparison.status)
        assertEquals(PriceTrend.HIGHER, arroz.comparison.trend)
        assertTrue(arroz.comparison.brandChanged)

        val leite = summaries.first { it.canonicalProductKey.contains("leite") }
        assertEquals(PriceComparisonStatus.NO_HISTORY, leite.comparison.status)
    }
}
