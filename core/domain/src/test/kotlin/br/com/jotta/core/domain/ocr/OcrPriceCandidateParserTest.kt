package br.com.jotta.core.domain.ocr

import br.com.jotta.core.domain.model.NormalizedBounds
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.OcrTextBlock
import br.com.jotta.core.domain.model.PriceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPriceCandidateParserTest {
    @Test
    fun ignoresPackagingDecimalsAndLinks() {
        listOf("6,00 UN.", "6,00 unid", "3,00 cx", "C/ 9,99", "2,00 FD", "5,00 pct", "www.loja.br/4,99").forEach {
            assertTrue(it, OcrPriceCandidateParser.parse(listOf(block(it, 0.1, 0.2, 0.9, 0.4))).candidates.isEmpty())
        }
    }

    @Test
    fun packPriceDoesNotMultiplyTwice() {
        val prices = OcrPriceCandidateParser.parse(listOf(
            block("https://loja.com/1,99", 0.1, 0.1, 0.9, 0.2),
            block("FD C/ 6,00 UN.", 0.1, 0.3, 0.9, 0.4),
            block("R$ UN 9,99", 0.1, 0.5, 0.9, 0.6),
            block("R$ 59,94", 0.1, 0.7, 0.9, 0.8),
        )).candidates
        assertEquals(listOf(999L, 5994L), prices.map { it.priceCents })
        assertEquals(6000L, prices.first().minQuantityMilli)
        assertEquals(6L, prices.last().packUnits)
        assertEquals(1000L, prices.last().minQuantityMilli)
    }

    private fun block(text: String, left: Double, top: Double, right: Double, bottom: Double) =
        OcrTextBlock(text = text, bounds = NormalizedBounds(left, top, right, bottom))

    @Test
    fun `single regular price requires no user selection`() {
        val result = OcrPriceCandidateParser.parse(
            listOf(
                block("CAFE TORRADO 500G", 0.05, 0.10, 0.80, 0.18),
                block("R$ 18,90", 0.25, 0.35, 0.75, 0.55),
            ),
            preference = OcrPricePreference.ASK,
        )

        assertEquals(1, result.candidates.size)
        assertEquals(1_890L, result.candidates.first().priceCents)
        assertEquals(PriceKind.REGULAR, result.candidates.first().priceKind)
        assertFalse(result.requiresUserSelection)
        assertEquals(1_890L, result.suggestedCandidate?.priceCents)
    }

    @Test
    fun `multi-price label with CLUB and WHOLESALE detects all candidates and asks by default`() {
        val blocks = listOf(
            block("REGULAR", 0.05, 0.20, 0.30, 0.28),
            block("R$ 12,99", 0.35, 0.20, 0.70, 0.28),
            block("CLUBE APP", 0.05, 0.38, 0.32, 0.46),
            block("R$ 9,99", 0.35, 0.38, 0.70, 0.46),
            block("ATACADO A PARTIR DE 3 UN", 0.05, 0.56, 0.65, 0.64),
            block("R$ 8,50", 0.68, 0.56, 0.95, 0.64),
        )

        val askResult = OcrPriceCandidateParser.parse(blocks, preference = OcrPricePreference.ASK)
        assertTrue(askResult.requiresUserSelection)
        assertNull(askResult.suggestedCandidate)
        assertTrue(askResult.candidates.any { it.priceCents == 1_299L && it.priceKind == PriceKind.REGULAR })
        assertTrue(askResult.candidates.any { it.priceCents == 999L && it.priceKind == PriceKind.CLUB })
        val wholesale = askResult.candidates.firstOrNull { it.priceKind == PriceKind.WHOLESALE }
        assertNotNull(wholesale)
        assertEquals(850L, wholesale!!.priceCents)
        assertEquals(3_000L, wholesale.minQuantityMilli)

        val regularPref = OcrPriceCandidateParser.parse(blocks, preference = OcrPricePreference.REGULAR)
        assertEquals(1_299L, regularPref.suggestedCandidate?.priceCents)

        val lowestPref = OcrPriceCandidateParser.parse(blocks, preference = OcrPricePreference.LOWEST)
        assertEquals(850L, lowestPref.suggestedCandidate?.priceCents)
    }

    @Test
    fun `de por label marks old price as STRIKETHROUGH_OLD even with shared prefix digits`() {
        val result = OcrPriceCandidateParser.parse(
            listOf(block("DE R$ 12,99 POR R$ 12,50", 0.05, 0.30, 0.95, 0.42)),
            preference = OcrPricePreference.ASK,
        )

        val oldPrice = result.candidates.firstOrNull { it.priceCents == 1_299L }
        val newPrice = result.candidates.firstOrNull { it.priceCents == 1_250L }
        assertEquals(PriceKind.STRIKETHROUGH_OLD, oldPrice?.priceKind)
        assertEquals(PriceKind.REGULAR, newPrice?.priceKind)
        assertFalse(result.requiresUserSelection)
        assertEquals(1_250L, result.suggestedCandidate?.priceCents)
    }

    @Test
    fun `per kg label detects PER_KG price kind and handles bare decimal with context`() {
        val result = OcrPriceCandidateParser.parse(
            listOf(
                block("QUEIJO PRATO /kg", 0.05, 0.15, 0.70, 0.25),
                block("54,90", 0.20, 0.16, 0.45, 0.24),
            ),
        )

        assertEquals(1, result.candidates.size)
        assertEquals(5_490L, result.candidates.first().priceCents)
        assertEquals(PriceKind.PER_KG, result.candidates.first().priceKind)
    }

    @Test
    fun `roi ignores neighboring shelf tags and prevents horizontal modifier leakage`() {
        val roi = NormalizedBounds(left = 0.25, top = 0.25, right = 0.75, bottom = 0.70)
        val blocks = listOf(
            // Left neighbor tag with CLUBE modifier far from center price
            block("CLUBE APP R$ 5,00", 0.01, 0.42, 0.22, 0.50),
            // Centered target tag
            block("R$ 14,90", 0.36, 0.42, 0.64, 0.50),
            // Right neighbor tag with ATACADO modifier
            block("ATACADO LEVE 6 UN R$ 4,00", 0.78, 0.42, 0.99, 0.50),
        )

        val result = OcrPriceCandidateParser.parse(blocks, preference = OcrPricePreference.ASK, roi = roi)
        assertEquals(1, result.candidates.size)
        assertEquals(1_490L, result.candidates.first().priceCents)
        assertEquals(PriceKind.REGULAR, result.candidates.first().priceKind)
        assertNotNull(result.candidates.first().bounds)
    }

    @Test
    fun `same line context does not leak across wide horizontal gap without roi`() {
        val blocks = listOf(
            block("CLUBE APP", 0.02, 0.40, 0.20, 0.48),
            block("R$ 11,90", 0.45, 0.40, 0.68, 0.48),
        )
        val result = OcrPriceCandidateParser.parse(blocks, preference = OcrPricePreference.ASK)
        assertEquals(1, result.candidates.size)
        assertEquals(PriceKind.REGULAR, result.candidates.first().priceKind)
    }

    @Test
    fun `same line product and price before or after parses regular without false per-kg or promo`() {
        val cases = listOf(
            "Arroz Branco 5kg R$ 27,90" to 2_790L,
            "R$ 27,90 Arroz Branco 5kg" to 2_790L,
            "Arroz Branco 5kg R$ 27.90" to 2_790L,
            "R$ 27.90 Arroz Branco 5kg" to 2_790L,
            "Sabonete Dove 90g 4,99" to 499L,
            "4,99 Sabonete Dove 90g" to 499L,
            "Creme Leve 200g R$ 9,90" to 990L,
            "Cafe Pilao 500g R$ 19, 90" to 1_990L,
            "Agua 500ml R$ 3" to 300L,
            "Sabonete Mais Suave 90g RS 5,49" to 549L,
        )
        for ((text, expectedCents) in cases) {
            val result = OcrPriceCandidateParser.parse(
                listOf(block(text, 0.08, 0.40, 0.92, 0.48)),
                preference = OcrPricePreference.ASK,
            )
            assertEquals("Expected 1 price for '$text'", 1, result.candidates.size)
            assertEquals("Wrong price for '$text'", expectedCents, result.candidates.first().priceCents)
            assertEquals("Expected REGULAR for '$text'", PriceKind.REGULAR, result.candidates.first().priceKind)
        }
    }
}
