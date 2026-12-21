package br.com.jotta.core.domain.notification

import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericNotificationParserTest {
    @Test
    fun `parses high-confidence debit purchase notification as CONFIRMED`() {
        val result = GenericNotificationParser.parse(
            title = "Compra aprovada",
            text = "Compra aprovada de R$ 42,90 em PADARIA PÃO QUENTE no cartão final 1234",
        )

        assertNotNull(result)
        assertEquals(4_290L, result!!.amountCents)
        assertEquals(TransactionDirection.EXPENSE, result.direction)
        assertEquals("padaria pao quente", result.counterpartyNorm)
        assertTrue(result.confidenceMilli >= GenericNotificationParser.AUTO_CONFIRM_THRESHOLD_MILLI)
        assertEquals(TransactionStatus.CONFIRMED, result.status)
    }

    @Test
    fun `parses Pix recebido notification as INCOME`() {
        val result = GenericNotificationParser.parse(
            title = "Pix recebido",
            text = "Você recebeu R$ 250,00 de Maria Silva",
        )

        assertNotNull(result)
        assertEquals(25_000L, result!!.amountCents)
        assertEquals(TransactionDirection.INCOME, result.direction)
        assertEquals("maria silva", result.counterpartyNorm)
        assertEquals(TransactionStatus.CONFIRMED, result.status)
    }

    @Test
    fun `marks ambiguous notification without counterparty as PENDING_REVIEW`() {
        val result = GenericNotificationParser.parse(
            title = "Alerta de conta",
            text = "Movimentação de R$ 19,99 registrada.",
        )

        assertNotNull(result)
        assertEquals(1_999L, result!!.amountCents)
        assertTrue(result.confidenceMilli < GenericNotificationParser.AUTO_CONFIRM_THRESHOLD_MILLI)
        assertEquals(TransactionStatus.PENDING_REVIEW, result.status)
    }

    @Test
    fun `returns null when notification has no BRL monetary value`() {
        assertNull(GenericNotificationParser.parse("Promoção", "Aproveite descontos hoje!"))
    }
}
