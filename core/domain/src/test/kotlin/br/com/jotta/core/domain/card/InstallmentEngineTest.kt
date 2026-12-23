package br.com.jotta.core.domain.card

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class InstallmentEngineTest {
    @Test
    fun `splitAmountCents distributes remainder deterministically and sums exactly`() {
        val split = InstallmentEngine.splitAmountCents(10_000L, 3)
        assertEquals(listOf(3_334L, 3_333L, 3_333L), split)
        assertEquals(10_000L, split.sum())

        val single = InstallmentEngine.splitAmountCents(5_499L, 1)
        assertEquals(listOf(5_499L), single)
    }

    @Test
    fun `resolveInvoiceCycle handles before on and after closing day`() {
        val nextOnClosing = CardBillingConfig(closingDay = 10, dueDay = 17, closingDayGoesToNextInvoice = true)
        val sameOnClosing = CardBillingConfig(closingDay = 10, dueDay = 17, closingDayGoesToNextInvoice = false)

        val before = InstallmentEngine.resolveInvoiceCycle(LocalDate.of(2026, 5, 9), nextOnClosing)
        assertEquals(YearMonth.of(2026, 5), before.invoiceYearMonth)
        assertEquals(LocalDate.of(2026, 5, 10), before.closingDate)
        assertEquals(LocalDate.of(2026, 5, 17), before.dueDate)

        val onClosingNext = InstallmentEngine.resolveInvoiceCycle(LocalDate.of(2026, 5, 10), nextOnClosing)
        assertEquals(YearMonth.of(2026, 6), onClosingNext.invoiceYearMonth)
        assertEquals(LocalDate.of(2026, 6, 10), onClosingNext.closingDate)

        val onClosingSame = InstallmentEngine.resolveInvoiceCycle(LocalDate.of(2026, 5, 10), sameOnClosing)
        assertEquals(YearMonth.of(2026, 5), onClosingSame.invoiceYearMonth)

        val after = InstallmentEngine.resolveInvoiceCycle(LocalDate.of(2026, 5, 11), nextOnClosing)
        assertEquals(YearMonth.of(2026, 6), after.invoiceYearMonth)
    }

    @Test
    fun `resolveInvoiceCycle handles due date in next month and year rollover`() {
        val config = CardBillingConfig(closingDay = 25, dueDay = 5, closingDayGoesToNextInvoice = true)

        val decBefore = InstallmentEngine.resolveInvoiceCycle(LocalDate.of(2026, 12, 20), config)
        assertEquals(YearMonth.of(2027, 1), decBefore.invoiceYearMonth)
        assertEquals(LocalDate.of(2026, 12, 25), decBefore.closingDate)
        assertEquals(LocalDate.of(2027, 1, 5), decBefore.dueDate)

        val decAfter = InstallmentEngine.resolveInvoiceCycle(LocalDate.of(2026, 12, 28), config)
        assertEquals(YearMonth.of(2027, 2), decAfter.invoiceYearMonth)
        assertEquals(LocalDate.of(2027, 1, 25), decAfter.closingDate)
        assertEquals(LocalDate.of(2027, 2, 5), decAfter.dueDate)
    }

    @Test
    fun `clampDay handles leap february non leap february and day 31`() {
        assertEquals(LocalDate.of(2028, 2, 29), InstallmentEngine.clampDay(YearMonth.of(2028, 2), 31))
        assertEquals(LocalDate.of(2026, 2, 28), InstallmentEngine.clampDay(YearMonth.of(2026, 2), 31))
        assertEquals(LocalDate.of(2026, 4, 30), InstallmentEngine.clampDay(YearMonth.of(2026, 4), 31))
    }

    @Test
    fun `ongoing purchase 3 of 12 never invents prior installments`() {
        val config = CardBillingConfig(closingDay = 15, dueDay = 22)
        val schedule = InstallmentEngine.generateSchedule(
            totalAmountCents = 120_000L,
            purchaseDate = LocalDate.of(2026, 3, 10),
            totalInstallments = 12,
            startingInstallment = 3,
            config = config,
            amountIsRemainingOnly = false,
        )
        assertEquals(10, schedule.size)
        assertEquals(3, schedule.first().installmentNumber)
        assertEquals(12, schedule.last().installmentNumber)
        assertEquals(10_000L, schedule.first().amountCents)
        assertEquals(100_000L, schedule.sumOf { it.amountCents })
        assertEquals(YearMonth.of(2026, 3), schedule.first().invoiceYearMonth)
        assertEquals(YearMonth.of(2026, 12), schedule.last().invoiceYearMonth)
    }

    @Test
    fun `computeEditImpact preserves paid entries`() {
        val entries = listOf(
            InstallmentEntrySnapshot(InstallmentEntryStatus.PAID, 10_000L),
            InstallmentEntrySnapshot(InstallmentEntryStatus.PAID, 10_000L),
            InstallmentEntrySnapshot(InstallmentEntryStatus.OPEN, 10_000L),
            InstallmentEntrySnapshot(InstallmentEntryStatus.OPEN, 10_000L),
        )
        val edit = InstallmentEngine.computeEditImpact(entries, newPerOpenEntryCents = 8_000L)
        assertEquals(2, edit.preservedPaidCount)
        assertEquals(20_000L, edit.preservedPaidCents)
        assertEquals(2, edit.affectedFutureCount)
        assertEquals(20_000L, edit.previousFutureCents)
        assertEquals(16_000L, edit.newFutureCents)

        val cancel = InstallmentEngine.computeEditImpact(entries, newPerOpenEntryCents = null)
        assertEquals(2, cancel.preservedPaidCount)
        assertEquals(0L, cancel.newFutureCents)
    }
}
