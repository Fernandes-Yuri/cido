package br.com.cido.core.domain.report

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FinancialReportTest {
    private fun epochMs(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(12, 0).toInstant(ZoneOffset.ofHours(-3)).toEpochMilli()

    @Test
    fun `monthly report aggregates confirmed transactions accurately in cents and bps`() {
        val txs = listOf(
            ReportTransactionInput("1", epochMs(2026, 12, 5), amountCents = 500_000L, direction = TransactionDirection.INCOME, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Empresa", categoryName = "Renda Principal", accountName = "Conta"),
            ReportTransactionInput("2", epochMs(2026, 12, 10), amountCents = 150_000L, direction = TransactionDirection.EXPENSE, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Mercado", categoryName = "Alimentação", accountName = "Conta"),
            ReportTransactionInput("3", epochMs(2026, 12, 12), amountCents = 50_000L, direction = TransactionDirection.EXPENSE, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Uber", categoryName = "Transporte", accountName = "Cartão"),
            ReportTransactionInput("4", epochMs(2026, 12, 15), amountCents = 80_000L, direction = TransactionDirection.TRANSFER, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Reserva", categoryName = "Transferências", accountName = "Conta"),
            // Pending & merged excluded
            ReportTransactionInput("5", epochMs(2026, 12, 16), amountCents = 99_999L, direction = TransactionDirection.EXPENSE, status = TransactionStatus.PENDING_REVIEW, counterpartyRaw = "Pendente", categoryName = "Outros", accountName = "Conta"),
            // Different month excluded
            ReportTransactionInput("6", epochMs(2026, 11, 10), amountCents = 10_000L, direction = TransactionDirection.EXPENSE, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Antigo", categoryName = "Outros", accountName = "Conta"),
        )

        val report = FinancialReportBuilder.build(ReportPeriod.Monthly(YearMonth.of(2026, 12)), txs)
        assertEquals(500_000L, report.totalIncomeCents)
        assertEquals(200_000L, report.totalExpenseCents)
        assertEquals(80_000L, report.totalTransferCents)
        assertEquals(300_000L, report.netBalanceCents)
        assertEquals(6_000L, report.savingsRateBps)
        assertEquals(4, report.transactions.size)
        assertEquals(2, report.categoryBreakdown.size)
        assertEquals("Alimentação", report.categoryBreakdown[0].categoryName)
        assertEquals(7_500L, report.categoryBreakdown[0].shareBps)
        assertEquals("Transporte", report.categoryBreakdown[1].categoryName)
        assertEquals(2_500L, report.categoryBreakdown[1].shareBps)
        assertEquals(1, report.monthlyBreakdown.size)
    }

    @Test
    fun `annual report produces 12 monthly rows`() {
        val txs = listOf(
            ReportTransactionInput("1", epochMs(2026, 1, 10), amountCents = 100_000L, direction = TransactionDirection.INCOME, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Salário Jan", categoryName = "Renda", accountName = "Conta"),
            ReportTransactionInput("2", epochMs(2026, 7, 15), amountCents = 30_000L, direction = TransactionDirection.EXPENSE, status = TransactionStatus.CONFIRMED, counterpartyRaw = "Curso", categoryName = "Educação", accountName = "Conta"),
        )
        val report = FinancialReportBuilder.build(ReportPeriod.Annual(2026), txs)
        assertEquals(12, report.monthlyBreakdown.size)
        assertEquals(100_000L, report.monthlyBreakdown[0].incomeCents)
        assertEquals(30_000L, report.monthlyBreakdown[6].expenseCents)
        assertEquals(70_000L, report.netBalanceCents)
    }

    @Test
    fun `csv formatter protects against formula injection and uses semicolon PT-BR formatting`() {
        val txs = listOf(
            ReportTransactionInput(
                "1",
                epochMs(2026, 12, 2),
                amountCents = 123_45L,
                direction = TransactionDirection.EXPENSE,
                status = TransactionStatus.CONFIRMED,
                counterpartyRaw = "=SUM(A1:A2);\"Teste\"",
                categoryName = "Alimentação",
                accountName = "Conta Principal",
                notes = "@malicioso",
            ),
        )
        val report = FinancialReportBuilder.build(ReportPeriod.Monthly(YearMonth.of(2026, 12)), txs)
        val csv = OfflineCsvReportFormatter.format(report, includeBom = true)
        assertTrue(csv.startsWith("\uFEFFData;Tipo;Valor_BRL;"))
        assertTrue(csv.contains("02/12/2026;Despesa;-123,45;\"'=SUM(A1:A2);\"\"Teste\"\"\";Alimentação;;Conta Principal;'@malicioso;;;"))
    }
}
