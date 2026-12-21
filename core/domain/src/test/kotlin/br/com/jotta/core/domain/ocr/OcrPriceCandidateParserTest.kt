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
}
