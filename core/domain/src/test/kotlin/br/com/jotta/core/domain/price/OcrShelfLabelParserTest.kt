package br.com.jotta.core.domain.price

import br.com.jotta.core.domain.model.NormalizedBounds
import br.com.jotta.core.domain.model.OcrTextBlock
import br.com.jotta.core.domain.model.PriceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrShelfLabelParserTest {
    @Test
    fun separatesBrandAndPack() {
        val draft = OcrShelfLabelParser.parse(listOf(
            block("www.exemplo.com.br ARROZ SUPER OFERTA 5KG", 0.1),
            block("ARROZ TIPO1 CAMIL 5KG FD6", 0.3),
            block("FD C/ 6,00 UN.", 0.5),
        ))
        assertEquals("Arroz Tipo 1 5KG", draft?.productName)
        assertEquals("Camil", draft?.brand)
    }

    private fun block(text: String, top: Double, bottom: Double = top + 0.15) = OcrTextBlock(
        text = text,
        bounds = NormalizedBounds(0.05, top, 0.95, bottom),
    )

    @Test
    fun `extracts rice product brand and 5kg ignoring price and promo noise`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("OFERTA DA SEMANA", 0.05),
                block("ARROZ BRANCO TIPO 1 TIO JOAO 5KG", 0.20),
                block("R$ 26,90", 0.45),
                block("CLUBE ECONOMIZE R$ 24,90", 0.65),
                block("7896006700123", 0.85),
            ),
        )
        assertNotNull(draft)
        assertEquals("tio joao", draft!!.identity.brandNorm)
        assertEquals(5_000_000L, draft.identity.measureSignature.massMg)
    }

    @Test
    fun `combines companion line with net volume when top title omits size`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("LEITE INTEGRAL PIRACANJUBA", 0.10),
                block("1L", 0.28),
                block("R$ 4,99", 0.50),
            ),
        )
        assertNotNull(draft)
        assertEquals("piracanjuba", draft!!.identity.brandNorm)
        assertEquals(1_000_000L, draft.identity.measureSignature.volumeMicroL)
        assertTrue("integral" in draft.identity.criticalQualifiers)
    }

    @Test
    fun `extracts pharmacy dipirona dosage and tablet count`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("DIPIRONA SODICA 500MG 20 COMP MEDLEY", 0.12),
                block("DE R$ 15,90 POR R$ 9,90", 0.45),
                block("EAN 7891234567890", 0.78),
            ),
        )
        assertNotNull(draft)
        assertEquals("medley", draft!!.identity.brandNorm)
        assertEquals(500_000L, draft.identity.measureSignature.dosageMcg)
        assertEquals(20, draft.identity.measureSignature.packCount)
    }

    @Test
    fun `extracts decimal detergent powder 1,6kg`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("SABAO EM PO OMO LAVAGEM PERFEITA 1,6KG", 0.15),
                block("R$ 21,90", 0.55),
                block("ATACADO A PARTIR DE 3 UN R$ 19,90", 0.75),
            ),
        )
        assertNotNull(draft)
        assertEquals("omo", draft!!.identity.brandNorm)
        assertEquals(1_600_000L, draft.identity.measureSignature.massMg)
    }

    @Test
    fun `handles per-kg produce shelf label with PriceKind hint`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("BANANA PRATA", 0.15),
                block("R$ 7,99 /KG", 0.50),
            ),
            selectedPriceKind = PriceKind.PER_KG,
        )
        assertNotNull(draft)
        assertTrue(draft!!.identity.measureSignature.isPerKg)
    }

    @Test
    fun `extracts coffee brand and 500g filtering loyalty lines`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("MEU CLUBE", 0.05),
                block("CAFE EXTRA FORTE MELITTA 500G", 0.22),
                block("R$ 19,99", 0.55),
            ),
        )
        assertNotNull(draft)
        assertEquals("melitta", draft!!.identity.brandNorm)
        assertEquals(500_000L, draft.identity.measureSignature.massMg)
        assertTrue("extra_forte" in draft.identity.criticalQualifiers)
    }

    @Test
    fun `extracts multipack beer 6x350ml`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("CERVEJA HEINEKEN PACK 6X350ML", 0.15),
                block("R$ 34,90", 0.55),
            ),
        )
        assertNotNull(draft)
        assertEquals("heineken", draft!!.identity.brandNorm)
        assertEquals(6, draft.identity.measureSignature.packCount)
        assertEquals(350_000L, draft.identity.measureSignature.volumeMicroL)
    }

    @Test
    fun `uses user-learned brands during OCR extraction`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("ARROZ TIPO 1 SERRA DOURADA 5KG", 0.18),
                block("R$ 25,90", 0.52),
            ),
            knownUserBrands = setOf("Serra Dourada"),
        )
        assertNotNull(draft)
        assertEquals("serra dourada", draft!!.identity.brandNorm)
    }

    @Test
    fun `returns null when label contains only prices and barcode`() {
        val draft = OcrShelfLabelParser.parse(
            blocks = listOf(
                block("R$ 12,99", 0.20),
                block("7894900011517", 0.50),
                block("PROMOCAO", 0.75),
            ),
        )
        assertNull(draft)
    }

    @Test
    fun `returns null for empty OCR blocks`() {
        assertNull(OcrShelfLabelParser.parse(emptyList()))
    }

    @Test
    fun `roi and anchorBounds prefer centered product over partial top neighbor label`() {
        val roi = NormalizedBounds(left = 0.15, top = 0.25, right = 0.85, bottom = 0.70)
        val priceAnchor = NormalizedBounds(left = 0.35, top = 0.48, right = 0.65, bottom = 0.56)
        val blocks = listOf(
            OcrTextBlock("SHAMPOO ANTICASPA 400ML", NormalizedBounds(0.05, 0.02, 0.90, 0.08)),
            OcrTextBlock("ARROZ BRANCO CAMIL 5KG", NormalizedBounds(0.24, 0.34, 0.76, 0.42)),
            OcrTextBlock("R$ 27,90", priceAnchor),
            OcrTextBlock("BISCOITO RECHEADO 140G", NormalizedBounds(0.05, 0.82, 0.90, 0.90)),
        )
        val draft = OcrShelfLabelParser.parse(
            blocks = blocks,
            roi = roi,
            anchorBounds = priceAnchor,
        )
        assertNotNull(draft)
        assertEquals("camil", draft!!.identity.brandNorm)
        assertEquals(5_000_000L, draft.identity.measureSignature.massMg)
    }

    @Test
    fun `strips inline prices before or after product name without losing title or measure`() {
        val cases = listOf(
            "Arroz Branco 5kg R$ 27,90" to "Arroz Branco 5KG",
            "R$ 27,90 Arroz Branco 5kg" to "Arroz Branco 5KG",
            "Arroz Branco 5kg R$ 27.90" to "Arroz Branco 5KG",
            "R$ 27.90 Arroz Branco 5kg" to "Arroz Branco 5KG",
            "Sabonete Dove 90g 4,99" to "Sabonete 90G",
            "4,99 Sabonete Dove 90g" to "Sabonete 90G",
            "Cafe Pilao 500g R$ 19, 90" to "Cafe 500G",
            "Agua 500ml R$ 3" to "Agua 500ML",
        )
        for ((line, expectedTitle) in cases) {
            val draft = OcrShelfLabelParser.parse(listOf(block(line, 0.40)))
            assertNotNull("Expected draft for '$line'", draft)
            assertEquals("Wrong title for '$line'", expectedTitle, draft!!.productName)
        }
    }
}
