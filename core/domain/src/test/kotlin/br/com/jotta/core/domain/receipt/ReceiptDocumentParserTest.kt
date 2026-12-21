package br.com.jotta.core.domain.receipt

import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptDocumentParserTest {
    private fun loadFixture(fileName: String): String {
        val dir = listOf(File("fixtures/receipts"), File("../../fixtures/receipts")).firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures/receipts directory from ${File(".").absolutePath}")
        return File(dir, fileName).readText(Charsets.UTF_8)
    }

    @Test
    fun `pix_enviado fixture parses confirmed expense with date and counterparty`() {
        val result = ReceiptDocumentParser.parse(loadFixture("pix_enviado.txt"))
        assertNotNull(result)
        result!!
        assertEquals(14_990L, result.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertEquals("Padaria Pao Quente LTDA", result.counterpartyRaw)
        assertEquals("padaria pao quente", result.counterpartyNorm)
        assertNotNull(result.occurredAtEpochMs)
        assertEquals(TransactionStatus.CONFIRMED, result.status)
        assertTrue(result.confidenceMilli >= ReceiptDocumentParser.CONFIRM_CONFIDENCE_THRESHOLD_MILLI)
    }

    @Test
    fun `boleto_pago fixture parses confirmed expense`() {
        val result = ReceiptDocumentParser.parse(loadFixture("boleto_pago.txt"))
        assertNotNull(result)
        result!!
        assertEquals(32_550L, result.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertEquals("Energia Solar Sintetica", result.counterpartyRaw)
        assertNotNull(result.occurredAtEpochMs)
        assertEquals(TransactionStatus.CONFIRMED, result.status)
    }

    @Test
    fun `pix_recebido fixture parses confirmed income`() {
        val result = ReceiptDocumentParser.parse(loadFixture("pix_recebido.txt"))
        assertNotNull(result)
        result!!
        assertEquals(125_000L, result.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
        assertEquals("Cliente Sintetico ME", result.counterpartyRaw)
        assertNotNull(result.occurredAtEpochMs)
        assertEquals(TransactionStatus.CONFIRMED, result.status)
    }

    @Test
    fun `low_confidence_photo fixture routes to PENDING_REVIEW`() {
        val result = ReceiptDocumentParser.parse(loadFixture("low_confidence_photo.txt"))
        assertNotNull(result)
        result!!
        assertEquals(2_450L, result.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertNull(result.occurredAtEpochMs)
        assertEquals(TransactionStatus.PENDING_REVIEW, result.status)
        assertTrue(result.confidenceMilli < ReceiptDocumentParser.CONFIRM_CONFIDENCE_THRESHOLD_MILLI)
    }

    @Test
    fun `blank or moneyless text returns null`() {
        assertNull(ReceiptDocumentParser.parse("   \n  "))
        assertNull(ReceiptDocumentParser.parse("Comprovante sem valor reconhecivel"))
    }
}
