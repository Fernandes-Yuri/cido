package br.com.jotta.core.domain.recurring

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringAndFreeBalanceEngineTest {
    @Test
    fun `paying a recurring bill drops current balance while keeping free balance unchanged`() {
        val month = YearMonth.of(2026, 12)
        val pendingBill = PendingObligation("rec_1", month, 80_000L, isPending = true)
        val pendingInstallment = PendingObligation("inst_1", month, 15_000L, isPending = true)
        val futureInstallment = PendingObligation("inst_future", month.plusMonths(1), 50_000L, isPending = true)

        val beforePay = RecurringEngine.computeFreeBalance(
            targetMonth = month,
            currentBalanceCents = 200_000L,
            recurringObligations = listOf(pendingBill, pendingBill), // duplicate id ignored
            installmentObligations = listOf(pendingInstallment, futureInstallment),
        )
        assertEquals(80_000L, beforePay.pendingRecurringCents)
        assertEquals(15_000L, beforePay.pendingInstallmentsCents)
        assertEquals(105_000L, beforePay.freeBalanceCents)
        assertTrue(beforePay.hasCommitments)

        val afterPay = RecurringEngine.computeFreeBalance(
            targetMonth = month,
            currentBalanceCents = 120_000L,
            recurringObligations = listOf(pendingBill.copy(isPending = false, reconciledTransactionId = "tx_1")),
            installmentObligations = listOf(pendingInstallment, futureInstallment),
        )
        assertEquals(0L, afterPay.pendingRecurringCents)
        assertEquals(15_000L, afterPay.pendingInstallmentsCents)
        assertEquals(105_000L, afterPay.freeBalanceCents)
    }

    @Test
    fun `allows negative free balance without clamping`() {
        val month = YearMonth.of(2026, 12)
        val result = RecurringEngine.computeFreeBalance(
            targetMonth = month,
            currentBalanceCents = 50_000L,
            recurringObligations = listOf(PendingObligation("rec_1", month, 80_000L, isPending = true)),
            installmentObligations = emptyList(),
        )
        assertEquals(-30_000L, result.freeBalanceCents)
    }

    @Test
    fun `monthly due day 31 clamps cleanly on february and april and respects paused status`() {
        val bill = RecurringBillSpec(
            id = "bill_rent",
            amountCents = 120_000L,
            frequency = RecurrenceFrequency.MONTHLY,
            dueDay = 31,
            startDate = LocalDate.of(2026, 1, 31),
        )
        val feb = RecurringEngine.generateOccurrencesForMonth(bill, YearMonth.of(2026, 2))
        assertEquals(1, feb.size)
        assertEquals(LocalDate.of(2026, 2, 28), feb.first().dueDate)
        assertEquals("2026-02", feb.first().periodKey)

        val leapFeb = RecurringEngine.generateOccurrencesForMonth(bill, YearMonth.of(2028, 2))
        assertEquals(LocalDate.of(2028, 2, 29), leapFeb.first().dueDate)

        val april = RecurringEngine.generateOccurrencesForMonth(bill, YearMonth.of(2026, 4))
        assertEquals(LocalDate.of(2026, 4, 30), april.first().dueDate)

        val paused = RecurringEngine.generateOccurrencesForMonth(
            bill.copy(status = RecurrenceSeriesStatus.PAUSED),
            YearMonth.of(2026, 5),
        )
        assertTrue(paused.isEmpty())
    }

    @Test
    fun `reminder fires only when pending and within configured window`() {
        val due = LocalDate.of(2026, 12, 10)
        assertFalse(RecurringEngine.shouldTriggerReminder(due, 2, OccurrenceStatus.PENDING, LocalDate.of(2026, 12, 7)))
        assertTrue(RecurringEngine.shouldTriggerReminder(due, 2, OccurrenceStatus.PENDING, LocalDate.of(2026, 12, 8)))
        assertTrue(RecurringEngine.shouldTriggerReminder(due, 2, OccurrenceStatus.PENDING, LocalDate.of(2026, 12, 10)))
        assertFalse(RecurringEngine.shouldTriggerReminder(due, 2, OccurrenceStatus.PAID, LocalDate.of(2026, 12, 9)))
        assertFalse(RecurringEngine.shouldTriggerReminder(due, null, OccurrenceStatus.PENDING, LocalDate.of(2026, 12, 9)))
    }
}
