package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFinancialAssistantTest {
    private fun ts(y: Int, m: Int, d: Int): Long =
        LocalDate.of(y, m, d).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()

    private val categories = listOf(
        AssistantCategoryRef("cat_alimentacao", "Alimentação"),
        AssistantCategoryRef("sub_mercado", "Mercado", parentId = "cat_alimentacao"),
        AssistantCategoryRef("cat_transporte", "Transporte"),
        AssistantCategoryRef("cat_saude", "Saúde"),
        AssistantCategoryRef("sub_farmacia", "Farmácia", parentId = "cat_saude"),
    )

    private val universe = AssistantDataUniverse(
        referenceMonth = YearMonth.of(2026, 12),
        categories = categories,
        transactions = listOf(
            AssistantTxRef("1", 500_000L, TransactionDirection.INCOME, TransactionStatus.CONFIRMED, ts(2026, 12, 5), categoryId = "cat_renda", counterpartyRaw = "Empresa", counterpartyNorm = "empresa"),
            AssistantTxRef("2", 120_000L, TransactionDirection.EXPENSE, TransactionStatus.CONFIRMED, ts(2026, 12, 10), categoryId = "cat_alimentacao", subcategoryId = "sub_mercado", counterpartyRaw = "Mercado Central", counterpartyNorm = "mercado central"),
            AssistantTxRef("3", 80_000L, TransactionDirection.EXPENSE, TransactionStatus.CONFIRMED, ts(2026, 11, 12), categoryId = "cat_alimentacao", subcategoryId = "sub_mercado", counterpartyRaw = "Mercado Central", counterpartyNorm = "mercado central"),
            AssistantTxRef("4", 35_000L, TransactionDirection.EXPENSE, TransactionStatus.CONFIRMED, ts(2026, 12, 15), categoryId = "cat_transporte", counterpartyRaw = "Uber", counterpartyNorm = "uber"),
            AssistantTxRef("5", 15_000L, TransactionDirection.EXPENSE, TransactionStatus.CONFIRMED, ts(2026, 12, 16), categoryId = "cat_saude", subcategoryId = "sub_farmacia", counterpartyRaw = "Drogasil", counterpartyNorm = "drogasil", taxDeductibleKind = "HEALTH"),
        ),
        pendingRecurringCents = 100_000L,
        pendingInstallmentsCents = 25_000L,
    )

    @Test
    fun `matches exact cents parity for balance and free balance`() {
        val bal = LocalFinancialAssistant.respond("Qual meu saldo do mês?", universe) as AssistantReply.Answer
        assertEquals(330_000L, bal.headlineCents) // 500k - (120k + 35k + 15k)

        val free = LocalFinancialAssistant.respond("Qual meu saldo livre?", universe) as AssistantReply.Answer
        assertEquals(205_000L, free.headlineCents) // 330k - 100k - 25k
    }

    @Test
    fun `requests clarification when term matches both category and distinct merchant`() {
        val first = LocalFinancialAssistant.respond("Quanto gastei no mercado este mês?", universe)
        assertTrue(first is AssistantReply.ClarificationNeeded)
        val clar = first as AssistantReply.ClarificationNeeded
        assertTrue(clar.options.any { it.contains("Categoria") })
        assertTrue(clar.options.any { it.contains("Estabelecimento") })

        val resolved = LocalFinancialAssistant.respond("Categoria Mercado", universe, clar.updatedContext)
        assertTrue(resolved is AssistantReply.Answer)
        assertEquals(120_000L, (resolved as AssistantReply.Answer).headlineCents)

        // Short follow-up context ("E no mês passado?") keeps category and shifts month
        val followUp = LocalFinancialAssistant.respond("E no mês passado?", universe, resolved.updatedContext)
        assertTrue(followUp is AssistantReply.Answer)
        assertEquals(80_000L, (followUp as AssistantReply.Answer).headlineCents)

        // Clearing context forgets prior slot
        val cleared = followUp.updatedContext.cleared()
        assertNull(cleared.lastIntent)
        assertNull(cleared.lastCategoryId)
    }

    @Test
    fun `handles correction, tax deductions and out of scope queries`() {
        val tx = LocalFinancialAssistant.respond("Quanto gastei em transporte?", universe) as AssistantReply.Answer
        assertEquals(35_000L, tx.headlineCents)

        val corrected = LocalFinancialAssistant.respond("Não, quis dizer farmácia", universe, tx.updatedContext) as AssistantReply.Answer
        assertEquals(15_000L, corrected.headlineCents)

        val tax = LocalFinancialAssistant.respond("Quanto tenho de deduções de saúde em 2026?", universe) as AssistantReply.Answer
        assertEquals(15_000L, tax.headlineCents)

        val oos = LocalFinancialAssistant.respond("Qual a previsão do tempo amanhã?", universe)
        assertTrue(oos is AssistantReply.OutOfScope)
    }
}
