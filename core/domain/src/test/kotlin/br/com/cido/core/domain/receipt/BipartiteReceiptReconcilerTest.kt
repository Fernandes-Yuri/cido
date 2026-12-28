package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.price.BarcodeClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BipartiteReceiptReconcilerTest {

    @Test
    fun `global bipartite matching finds optimal assignment regardless of receipt line order`() {
        // Shelf has both Piracanjuba 1L (549) and generic Leite Integral 1L (499).
        // Receipt line 1 ("LT UHT INT 1L" 499) could match either, while line 2 ("LT UHT INT PIRAC 1L" 549)
        // strongly prefers Piracanjuba. Global bipartite must match line 1 -> generic and line 2 -> Piracanjuba.
        val shelf = listOf(
            ShelfItem("s-pirac", "", "Leite Integral Piracanjuba 1L", 1_000L, false, 549L, 549L, brandRaw = "Piracanjuba"),
            ShelfItem("s-gen", "", "Leite Integral 1L", 1_000L, false, 499L, 499L),
        )
        val receipt = FullReceiptItemParser.parse(
            """
            MERCADO TESTE
            001 LT UHT INT 1L 1 UN X 4,99 4,99
            002 LT UHT INT PIRAC 1L 1 UN X 5,49 5,49
            Valor a pagar R$ 10,48
            """.trimIndent(),
        )
        val matches = ShoppingSessionReceiptReconciler.reconcile(shelf, receipt)
        assertEquals(2, matches.size)
        assertEquals("s-gen", matches[0].itemId)
        assertEquals("MATCHED", matches[0].state)
        assertEquals("s-pirac", matches[1].itemId)
        assertEquals("MATCHED", matches[1].state)
    }

    @Test
    fun `bulk produce weighing tolerance accepts +-20 percent or +-250g and flags real price increase`() {
        val shelf = listOf(
            ShelfItem("ban", "banana prata|kg=1", "Banana Prata", 1_000L, true, 990L, 990L),
        )
        val okReceipt = FullReceiptItemParser.parse(
            """
            HORTIFRUTI TESTE
            001 4011 BAN PRATA 1,140 KG X 9,90 11,29
            Valor a pagar R$ 11,29
            """.trimIndent(),
        )
        assertTrue(okReceipt.items.single().barcode is BarcodeClassification.StoreInternalCode)
        val okMatches = ShoppingSessionReceiptReconciler.reconcile(shelf, okReceipt)
        assertEquals("ban", okMatches.single().itemId)
        assertEquals("MATCHED", okMatches.single().state)

        // Same weight delta within tolerance, but checkout charged higher /kg price -> PRICE_DISCREPANCY.
        val higherPriceReceipt = FullReceiptItemParser.parse(
            """
            HORTIFRUTI TESTE
            001 4011 BAN PRATA 1,140 KG X 12,90 14,71
            Valor a pagar R$ 14,71
            """.trimIndent(),
        )
        val discMatches = ShoppingSessionReceiptReconciler.reconcile(shelf, higherPriceReceipt)
        assertEquals("ban", discMatches.single().itemId)
        assertEquals("PRICE_DISCREPANCY", discMatches.single().state)

        // +50% weight delta (1,500 kg vs 1,000 kg) exceeds ±20% and ±250g -> not auto-matched.
        val tooFarReceipt = FullReceiptItemParser.parse(
            """
            HORTIFRUTI TESTE
            001 4011 BAN PRATA 1,500 KG X 9,90 14,85
            Valor a pagar R$ 14,85
            """.trimIndent(),
        )
        val unmatched = ShoppingSessionReceiptReconciler.reconcile(shelf, tooFarReceipt)
        assertNull(unmatched.single().itemId)
        assertEquals("ADDED_FROM_RECEIPT", unmatched.single().state)
    }

    @Test
    fun `exact EAN-13 match overrides heavily truncated receipt description`() {
        val shelf = listOf(
            ShelfItem(
                id = "cafe",
                key = "cafe tradicional|m=250000",
                title = "Café Torrado e Moído Tradicional 250g",
                quantityMilli = 1_000L,
                perKg = false,
                totalCents = 1_850L,
                unitPriceCents = 1_850L,
                eanGtin = "7896005800027",
                brandRaw = "3 Corações",
            ),
        )
        val receipt = FullReceiptItemParser.parse(
            """
            MERCADO EAN
            001 7896005800027 CF TR 3C 1 UN X 18,50 18,50
            Valor a pagar R$ 18,50
            """.trimIndent(),
        )
        assertTrue(receipt.items.single().barcode is BarcodeClassification.GlobalGtin)
        assertTrue(receipt.items.single().hasExplicitIndex)
        assertEquals(1, receipt.items.single().index)

        val matches = ShoppingSessionReceiptReconciler.reconcile(shelf, receipt)
        assertEquals("cafe", matches.single().itemId)
        assertEquals("MATCHED", matches.single().state)
    }
}
