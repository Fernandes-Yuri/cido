package br.com.cido.core.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PtBrMorphologicalAlignerTest {

    @Test
    fun `aligns abbreviated PDV receipt line with full cart product name`() {
        val receipt = ProductIdentityParser.parse("LT UHT INT PIRAC 1L")
        val cart = ProductIdentityParser.parse("Leite Integral Piracanjuba 1L")
        val res = PtBrMorphologicalAligner.align(receipt, cart)

        assertTrue("Expected cart match for $res", res.canMatchCartToReceipt)
        assertTrue("Expected catalog auto-merge allowed for $res", res.canAutoMergeCatalog)
        assertTrue("Expected score >= 880, got ${res.scoreMilli}", res.scoreMilli >= 880)
        assertTrue(res.unmatchedDistinctiveLeft.isEmpty())
        assertTrue(res.unmatchedDistinctiveRight.isEmpty())
    }

    @Test
    fun `blocks variant and flavor collisions with leftover 3+ letter distinctive tokens`() {
        // MOR vs MAR (morango vs maracuja)
        val mor = ProductIdentityParser.parse("IOG DANONE MOR 170G")
        val mar = ProductIdentityParser.parse("IOG DANONE MAR 170G")
        val resMorMar = PtBrMorphologicalAligner.align(mor, mar)
        assertEquals(0, resMorMar.scoreMilli)
        assertFalse(resMorMar.canMatchCartToReceipt)
        assertFalse(resMorMar.canAutoMergeCatalog)

        // Short CV prefix must match vowel too (mor must not match maracuja)
        val morango = ProductIdentityParser.parse("Iogurte Morango Danone 170g")
        val marShort = ProductIdentityParser.parse("IOG MAR DANONE 170G")
        val resVowel = PtBrMorphologicalAligner.align(morango, marShort)
        assertEquals(0, resVowel.scoreMilli)
        assertFalse(resVowel.canAutoMergeCatalog)

        // COCO vs NEUTRO
        val coco = ProductIdentityParser.parse("DET YPE COCO 500ML")
        val neutro = ProductIdentityParser.parse("DET YPE NEUTRO 500ML")
        val resCocoNeutro = PtBrMorphologicalAligner.align(coco, neutro)
        assertEquals(0, resCocoNeutro.scoreMilli)
        assertFalse(resCocoNeutro.canAutoMergeCatalog)
    }

    @Test
    fun `blocks opposite qualifiers and mismatched physical measures`() {
        val integral = ProductIdentityParser.parse("LT UHT INT PIRAC 1L")
        val desnat = ProductIdentityParser.parse("LT UHT DESNAT PIRAC 1L")
        assertEquals(0, PtBrMorphologicalAligner.align(integral, desnat).scoreMilli)

        val oneLiter = ProductIdentityParser.parse("LT UHT INT PIRAC 1L")
        val halfLiter = ProductIdentityParser.parse("Leite Integral Piracanjuba 500ml")
        assertEquals(0, PtBrMorphologicalAligner.align(oneLiter, halfLiter).scoreMilli)

        // Explicit conflicting brands cannot match
        val camil = ProductIdentityParser.parse("Arroz Branco Camil 5kg")
        val tioJoao = ProductIdentityParser.parse("Arroz Branco Tio Joao 5kg")
        assertEquals(0, PtBrMorphologicalAligner.align(camil, tioJoao).scoreMilli)
    }

    @Test
    fun `consonantal skeleton matches Brazilian staples and rejects equal-length differences`() {
        assertTrue(PtBrMorphologicalAligner.tokenSimilarityMilli("lt", "leite") >= 850)
        assertTrue(PtBrMorphologicalAligner.tokenSimilarityMilli("qjo", "queijo") >= 850)
        assertTrue(PtBrMorphologicalAligner.tokenSimilarityMilli("frg", "frango") >= 850)
        assertTrue(PtBrMorphologicalAligner.tokenSimilarityMilli("pirac", "piracanjuba") >= 880)
        assertEquals(0, PtBrMorphologicalAligner.tokenSimilarityMilli("mor", "mar"))
        assertEquals(0, PtBrMorphologicalAligner.tokenSimilarityMilli("mor", "maracuja"))
        assertEquals(0, PtBrMorphologicalAligner.tokenSimilarityMilli("lim", "laranja"))
    }
}
