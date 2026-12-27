package br.com.cido.core.domain.receipt

import br.com.cido.core.domain.price.DosageUnit
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullReceiptItemParserTest {

    private fun loadFixture(name: String): String {
        val file = listOf(
            File("../fixtures/receipts/$name"),
            File("../../fixtures/receipts/$name"),
            File("fixtures/receipts/$name"),
        ).firstOrNull { it.exists() }
        assertNotNull("Fixture $name must exist", file)
        return file!!.readText(Charsets.UTF_8)
    }

    @Test
    fun `parses supermarket DANFE fixture with mixed single-line and kg multi-line items`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("supermarket_danfe_nfce.txt"))
        assertEquals("SUPERMERCADO EXEMPLO LTDA", receipt.storeName)
        assertEquals("12.345.678/0001-90", receipt.cnpj)
        assertEquals(4, receipt.items.size)
        assertEquals(9_130L, receipt.declaredTotalCents)
        assertEquals(9_130L, receipt.computedTotalCents)
        assertEquals(0L, receipt.totalDeltaCents)
        assertTrue(receipt.isTotalReconciled)
        assertNotNull(receipt.occurredAtEpochMs)
    }

    @Test
    fun `supermarket fixture extracts Arroz 5kg identity and brand`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("supermarket_danfe_nfce.txt"))
        val arroz = receipt.items.first()
        assertEquals(1_000L, arroz.quantityMilli)
        assertEquals(2_790L, arroz.unitPriceCents)
        assertEquals(2_790L, arroz.lineTotalCents)
        assertEquals(5_000_000L, arroz.identity.measureSignature.massMg)
        assertEquals("camil", arroz.identity.brandNorm)
    }

    @Test
    fun `supermarket fixture extracts Leite 1L volume and quantity`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("supermarket_danfe_nfce.txt"))
        val leite = receipt.items[1]
        assertEquals(2_000L, leite.quantityMilli)
        assertEquals(549L, leite.unitPriceCents)
        assertEquals(1_098L, leite.lineTotalCents)
        assertEquals(1_000_000L, leite.identity.measureSignature.volumeMicroL)
        assertEquals("piracanjuba", leite.identity.brandNorm)
    }

    @Test
    fun `supermarket fixture extracts multi-line kg item accurately`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("supermarket_danfe_nfce.txt"))
        val meat = receipt.items[2]
        assertTrue(meat.isPerKg)
        assertEquals(850L, meat.quantityMilli)
        assertEquals(3_990L, meat.unitPriceCents)
        assertEquals(3_392L, meat.lineTotalCents)
        assertTrue(meat.identity.measureSignature.isPerKg)
    }

    @Test
    fun `supermarket fixture extracts Cafe 500g`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("supermarket_danfe_nfce.txt"))
        val cafe = receipt.items[3]
        assertEquals(500_000L, cafe.identity.measureSignature.massMg)
        assertEquals(1_850L, cafe.unitPriceCents)
    }

    @Test
    fun `parses pharmacy DANFE fixture and reconciles totals`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("pharmacy_danfe_nfce.txt"))
        assertEquals("DROGARIA SAUDE POPULAR SA", receipt.storeName)
        assertEquals("98.765.432/0001-10", receipt.cnpj)
        assertEquals(3, receipt.items.size)
        assertEquals(8_780L, receipt.declaredTotalCents)
        assertEquals(8_780L, receipt.computedTotalCents)
        assertTrue(receipt.isTotalReconciled)
    }

    @Test
    fun `pharmacy fixture captures Dipirona 500mg dosage`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("pharmacy_danfe_nfce.txt"))
        val dipirona = receipt.items[0]
        assertEquals(500_000L, dipirona.identity.measureSignature.dosageMcg)
        assertEquals(DosageUnit.MCG, dipirona.identity.measureSignature.dosageUnit)
        assertEquals(890L, dipirona.unitPriceCents)
    }

    @Test
    fun `pharmacy fixture captures Ibuprofeno 600mg multi-line`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("pharmacy_danfe_nfce.txt"))
        val ibu = receipt.items[1]
        assertEquals(2_000L, ibu.quantityMilli)
        assertEquals(600_000L, ibu.identity.measureSignature.dosageMcg)
        assertEquals(2_900L, ibu.lineTotalCents)
    }

    @Test
    fun `pharmacy fixture captures Protetor Solar 120ml`() {
        val receipt = FullReceiptItemParser.parse(loadFixture("pharmacy_danfe_nfce.txt"))
        val sun = receipt.items[2]
        assertEquals(120_000L, sun.identity.measureSignature.volumeMicroL)
        assertEquals(4_990L, sun.lineTotalCents)
    }

    @Test
    fun `handles empty text safely`() {
        val receipt = FullReceiptItemParser.parse("")
        assertNull(receipt.storeName)
        assertTrue(receipt.items.isEmpty())
        assertEquals(0L, receipt.computedTotalCents)
        assertFalse(receipt.isTotalReconciled)
    }

    @Test
    fun `detects total delta when declared total differs from sum`() {
        val text = """
            MERCADO DELTA
            001 ACUCAR 1KG 1 UN X 5,00 5,00
            Valor a pagar R$ 7,00
        """.trimIndent()
        val receipt = FullReceiptItemParser.parse(text)
        assertEquals(1, receipt.items.size)
        assertEquals(500L, receipt.computedTotalCents)
        assertEquals(700L, receipt.declaredTotalCents)
        assertEquals(200L, receipt.totalDeltaCents)
        assertFalse(receipt.isTotalReconciled)
    }

    @Test
    fun `accepts 1 cent rounding tolerance in reconciliation`() {
        val text = """
            MERCADO ARREDONDA
            001 BANANA NANICA 0,333 KG X 9,99 3,33
            Valor total R$ 3,34
        """.trimIndent()
        val receipt = FullReceiptItemParser.parse(text)
        assertEquals(1L, receipt.totalDeltaCents)
        assertTrue(receipt.isTotalReconciled)
    }

    @Test
    fun `ignores subtotal lines when reading declared total`() {
        val text = """
            MERCADO TESTE
            001 PAO FRANCES 1 UN X 10,00 10,00
            Subtotal R$ 12,00
            Valor a pagar R$ 10,00
        """.trimIndent()
        val receipt = FullReceiptItemParser.parse(text)
        assertEquals(1_000L, receipt.declaredTotalCents)
        assertTrue(receipt.isTotalReconciled)
    }

    @Test
    fun `supports dot decimal unit prices and totals`() {
        val text = """
            MERCADO PONTO
            001 CAFE 500G 2 UN X 15.50 31.00
            Total R$ 31.00
        """.trimIndent()
        val receipt = FullReceiptItemParser.parse(text)
        assertEquals(1, receipt.items.size)
        assertEquals(1_550L, receipt.items.first().unitPriceCents)
        assertEquals(3_100L, receipt.items.first().lineTotalCents)
        assertTrue(receipt.isTotalReconciled)
    }

    @Test
    fun `supports verbose Qtde Vl Unit Vl Total multi-line DANFE layout`() {
        val text = """
            ATACADAO VERBOSO
            001 FEIJAO CARIOCA 1KG
            Qtde: 3 UN Vl Unit: 7,50 Vl Total 22,50
            Valor total R$ 22,50
        """.trimIndent()
        val receipt = FullReceiptItemParser.parse(text)
        assertEquals(1, receipt.items.size)
        assertEquals(3_000L, receipt.items.first().quantityMilli)
        assertEquals(750L, receipt.items.first().unitPriceCents)
        assertEquals(2_250L, receipt.items.first().lineTotalCents)
        assertEquals(1_000_000L, receipt.items.first().identity.measureSignature.massMg)
    }

    @Test
    fun closingDiscountIsConsumedOnlyOnceAndTaxesAreIgnored() {
        val receipt = FullReceiptItemParser.parse(loadFixture("club_discount.txt"))
        assertEquals(1240L, receipt.payableTotalCents)
        assertEquals(50L, receipt.itemDiscountsTotalCents)
        assertEquals(100L, receipt.subtotalDiscountCents)
        val shelf = listOf(ShelfItem("a", "", "ARROZ", 1000L, false, 990L))
        for ((fixture, state) in listOf("shelf_discrepancy.txt" to "PRICE_DISCREPANCY", "item_discount.txt" to "MATCHED")) {
            val parsed = FullReceiptItemParser.parse(loadFixture(fixture))
            assertEquals(state, ShoppingSessionReceiptReconciler.reconcile(shelf, parsed).single().state)
        }
        val matches = ShoppingSessionReceiptReconciler.reconcile(shelf, receipt)
        assertEquals(listOf("DISCOUNTED_AT_SUBTOTAL", "ADDED_FROM_RECEIPT"), matches.map { it.state })
        val both = shelf + ShelfItem("b", "", "BANANA", 500L, true, 250L)
        val without = ShoppingSessionReceiptReconciler.reconcile(both, receipt.copy(subtotalDiscountCents = 0L))
        assertEquals(listOf("PRICE_DISCREPANCY", "MATCHED"), without.map { it.state })
    }
}
