package br.com.cido.core.domain.ocr

import br.com.cido.core.domain.model.NormalizedBounds
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.model.OcrTextBlock
import br.com.cido.core.domain.model.PriceKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrFixturesTest {
    private val blockLineRegex = Regex(
        """\{\s*"text"\s*:\s*"([^"]+)"\s*,\s*"left"\s*:\s*([0-9.]+)\s*,\s*"top"\s*:\s*([0-9.]+)\s*,\s*"right"\s*:\s*([0-9.]+)\s*,\s*"bottom"\s*:\s*([0-9.]+)\s*}""",
    )

    private fun loadFixtureBlocks(fileName: String): List<OcrTextBlock> {
        val dir = listOf(File("fixtures/ocr"), File("../../fixtures/ocr")).firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures/ocr directory from ${File(".").absolutePath}")
        val content = File(dir, fileName).readText(Charsets.UTF_8)
        return blockLineRegex.findAll(content).map { match ->
            OcrTextBlock(
                text = match.groupValues[1],
                bounds = NormalizedBounds(
                    left = match.groupValues[2].toDouble(),
                    top = match.groupValues[3].toDouble(),
                    right = match.groupValues[4].toDouble(),
                    bottom = match.groupValues[5].toDouble(),
                ),
            )
        }.toList()
    }

    @Test
    fun `regular_single fixture returns single regular candidate`() {
        val result = OcrPriceCandidateParser.parse(loadFixtureBlocks("regular_single.json"))
        assertEquals(1, result.candidates.size)
        assertEquals(2_690L, result.candidates.first().priceCents)
        assertEquals(PriceKind.REGULAR, result.candidates.first().priceKind)
        assertFalse(result.requiresUserSelection)
    }

    @Test
    fun `club_and_wholesale fixture flags ambiguity and extracts minQty`() {
        val blocks = loadFixtureBlocks("club_and_wholesale.json")
        val askResult = OcrPriceCandidateParser.parse(blocks, OcrPricePreference.ASK)
        assertTrue(askResult.requiresUserSelection)
        assertNull(askResult.suggestedCandidate)
        assertTrue(askResult.candidates.any { it.priceKind == PriceKind.REGULAR && it.priceCents == 649L })
        assertTrue(askResult.candidates.any { it.priceKind == PriceKind.CLUB && it.priceCents == 579L })
        assertTrue(askResult.candidates.any { it.priceKind == PriceKind.WHOLESALE && it.priceCents == 529L && it.minQuantityMilli == 12_000L })
    }

    @Test
    fun `per_kg fixture detects PER_KG price kind`() {
        val result = OcrPriceCandidateParser.parse(loadFixtureBlocks("per_kg.json"))
        assertEquals(1, result.candidates.size)
        assertEquals(4_990L, result.candidates.first().priceCents)
        assertEquals(PriceKind.PER_KG, result.candidates.first().priceKind)
    }

    @Test
    fun `de_por fixture marks old price STRIKETHROUGH_OLD`() {
        val result = OcrPriceCandidateParser.parse(loadFixtureBlocks("de_por.json"))
        assertTrue(result.candidates.any { it.priceKind == PriceKind.STRIKETHROUGH_OLD && it.priceCents == 4_490L })
        assertTrue(result.candidates.any { it.priceKind == PriceKind.REGULAR && it.priceCents == 3_790L })
        assertFalse(result.requiresUserSelection)
        assertEquals(3_790L, result.suggestedCandidate?.priceCents)
    }

    @Test
    fun fourTiersAndMultipleQuantityBreaks() {
        val prices = OcrPriceCandidateParser.parse(loadFixtureBlocks("four_tiers.json"))
            .candidates.associateBy { it.priceCents }
        assertEquals(PriceKind.STRIKETHROUGH_OLD, prices.getValue(990L).priceKind)
        assertEquals(PriceKind.REGULAR, prices.getValue(899L).priceKind)
        assertEquals(PriceKind.CLUB, prices.getValue(799L).priceKind)
        assertEquals("Meu Carrefour", prices.getValue(799L).programName)
        assertEquals(PriceKind.STORE_CARD, prices.getValue(699L).priceKind)
        assertEquals("Cartão Carrefour", prices.getValue(699L).programName)
        assertEquals(PriceKind.WHOLESALE, prices.getValue(650L).priceKind)
        assertEquals(3000L, prices.getValue(650L).minQuantityMilli)
        assertEquals(6000L, prices.getValue(599L).minQuantityMilli)
    }

    @Test
    fun recognizesProgramsWithoutTurningOpenDiscountsIntoClubs() {
        for (name in listOf("Pão de Açúcar Mais", "Amigo Giassi", "Guanaclube", "Cliente +", "Com CPF")) {
            assertEquals(PriceKind.CLUB, BrazilianStorePrograms.detect(name.uppercase())?.kind)
        }
        for (name in listOf("Passaí", "Vuon Card", "Tauste Pay", "Cartão Sam's")) {
            assertEquals(PriceKind.STORE_CARD, BrazilianStorePrograms.detect(name)?.kind)
        }
        for (text in listOf("Economize", "Desconto", "Oferta", "Meu produto", "Primeira compra")) {
            assertNull(BrazilianStorePrograms.detect(text))
        }
    }
}
