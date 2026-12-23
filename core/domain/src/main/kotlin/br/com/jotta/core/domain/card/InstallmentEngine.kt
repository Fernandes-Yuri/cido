package br.com.jotta.core.domain.card

import java.time.LocalDate
import java.time.YearMonth

data class CardBillingConfig(
    val closingDay: Int,
    val dueDay: Int,
    val closingDayGoesToNextInvoice: Boolean = true,
) {
    init {
        require(closingDay in 1..31) { "closingDay must be in 1..31" }
        require(dueDay in 1..31) { "dueDay must be in 1..31" }
    }
}

data class InvoiceCycle(
    val invoiceYearMonth: YearMonth,
    val closingDate: LocalDate,
    val dueDate: LocalDate,
)

data class PlannedInstallment(
    val installmentNumber: Int,
    val totalInstallments: Int,
    val amountCents: Long,
    val invoiceYearMonth: YearMonth,
    val closingDate: LocalDate,
    val dueDate: LocalDate,
)

enum class InstallmentEntryStatus {
    OPEN,
    PAID,
    CANCELED,
}

enum class InstallmentPlanStatus {
    ACTIVE,
    COMPLETED,
    CANCELED,
}

data class FutureChangeImpact(
    val preservedPaidCount: Int,
    val preservedPaidCents: Long,
    val affectedFutureCount: Int,
    val previousFutureCents: Long,
    val newFutureCents: Long,
)

data class InstallmentEntrySnapshot(
    val status: InstallmentEntryStatus,
    val amountCents: Long,
)

/**
 * Pure JVM installment and credit-card billing cycle calculator.
 * All monetary amounts are strictly exact `Long` cents.
 */
object InstallmentEngine {
    /**
     * Clamps [day] (`1..31`) to the valid length of [yearMonth] (handles Feb 28/29 and 30-day months).
     */
    fun clampDay(yearMonth: YearMonth, day: Int): LocalDate {
        require(day in 1..31) { "day must be in 1..31" }
        val clamped = day.coerceAtMost(yearMonth.lengthOfMonth())
        return yearMonth.atDay(clamped)
    }

    /**
     * Resolves the invoice cycle (`invoiceYearMonth`, `closingDate`, `dueDate`) for a purchase on
     * [purchaseDate] given [config].
     *
     * The `invoiceYearMonth` represents the month in which the invoice falls **due**.
     */
    fun resolveInvoiceCycle(purchaseDate: LocalDate, config: CardBillingConfig): InvoiceCycle {
        val purchaseYm = YearMonth.from(purchaseDate)
        val closingInPurchaseMonth = clampDay(purchaseYm, config.closingDay)

        val goesToNextClosing = when {
            purchaseDate.isAfter(closingInPurchaseMonth) -> true
            purchaseDate.isEqual(closingInPurchaseMonth) -> config.closingDayGoesToNextInvoice
            else -> false
        }
        val closingYm = if (goesToNextClosing) purchaseYm.plusMonths(1) else purchaseYm
        val closingDate = clampDay(closingYm, config.closingDay)

        val dueYm = if (config.dueDay > config.closingDay) closingYm else closingYm.plusMonths(1)
        val dueDate = clampDay(dueYm, config.dueDay)

        return InvoiceCycle(
            invoiceYearMonth = dueYm,
            closingDate = closingDate,
            dueDate = dueDate,
        )
    }

    /**
     * Resolves the cycle at [monthOffset] months after [baseCycle].
     */
    fun cycleAtOffset(baseCycle: InvoiceCycle, config: CardBillingConfig, monthOffset: Int): InvoiceCycle {
        val dueYm = baseCycle.invoiceYearMonth.plusMonths(monthOffset.toLong())
        val closingYm = if (config.dueDay > config.closingDay) dueYm else dueYm.minusMonths(1)
        return InvoiceCycle(
            invoiceYearMonth = dueYm,
            closingDate = clampDay(closingYm, config.closingDay),
            dueDate = clampDay(dueYm, config.dueDay),
        )
    }

    /**
     * Splits [totalCents] deterministically into [count] positive parts whose sum equals
     * [totalCents] exactly. Remaining cents are assigned to the earliest installments.
     */
    fun splitAmountCents(totalCents: Long, count: Int): List<Long> {
        require(totalCents > 0L) { "totalCents must be positive" }
        require(count >= 1) { "count must be >= 1" }
        val base = totalCents / count.toLong()
        val remainder = (totalCents % count.toLong()).toInt()
        return List(count) { idx ->
            if (idx < remainder) base + 1L else base
        }
    }

    /**
     * Generates the installment schedule for a new or ongoing purchase (e.g. `3/12`).
     *
     * When [startingInstallment] > 1, earlier installments (`1..startingInstallment-1`) are NOT
     * invented. If [amountIsRemainingOnly] is `false`, [totalAmountCents] is split across all
     * [totalInstallments] and only `startingInstallment..totalInstallments` are emitted.
     * If `true`, [totalAmountCents] is split across the remaining installments only.
     */
    fun generateSchedule(
        totalAmountCents: Long,
        purchaseDate: LocalDate,
        totalInstallments: Int,
        startingInstallment: Int = 1,
        config: CardBillingConfig,
        amountIsRemainingOnly: Boolean = false,
    ): List<PlannedInstallment> {
        require(totalAmountCents > 0L) { "totalAmountCents must be positive" }
        require(totalInstallments in 1..60) { "totalInstallments must be in 1..60" }
        require(startingInstallment in 1..totalInstallments) {
            "startingInstallment must be in 1..totalInstallments"
        }

        val firstCycle = resolveInvoiceCycle(purchaseDate, config)
        val remainingCount = totalInstallments - startingInstallment + 1
        val amounts = if (amountIsRemainingOnly) {
            splitAmountCents(totalAmountCents, remainingCount)
        } else {
            splitAmountCents(totalAmountCents, totalInstallments).drop(startingInstallment - 1)
        }

        return amounts.mapIndexed { offset, amount ->
            val cycle = cycleAtOffset(firstCycle, config, offset)
            PlannedInstallment(
                installmentNumber = startingInstallment + offset,
                totalInstallments = totalInstallments,
                amountCents = amount,
                invoiceYearMonth = cycle.invoiceYearMonth,
                closingDate = cycle.closingDate,
                dueDate = cycle.dueDate,
            )
        }
    }

    /**
     * Computes the exact impact of changing or canceling all future (`OPEN`) installments while
     * preserving already-settled (`PAID`) entries.
     */
    fun computeEditImpact(
        entries: List<InstallmentEntrySnapshot>,
        newPerOpenEntryCents: Long?,
    ): FutureChangeImpact {
        val paid = entries.filter { it.status == InstallmentEntryStatus.PAID }
        val open = entries.filter { it.status == InstallmentEntryStatus.OPEN }
        val previousFutureCents = open.sumOf { it.amountCents }
        val newFutureCents = if (newPerOpenEntryCents == null) {
            0L
        } else {
            require(newPerOpenEntryCents > 0L) { "newPerOpenEntryCents must be positive" }
            newPerOpenEntryCents * open.size.toLong()
        }
        return FutureChangeImpact(
            preservedPaidCount = paid.size,
            preservedPaidCents = paid.sumOf { it.amountCents },
            affectedFutureCount = open.size,
            previousFutureCents = previousFutureCents,
            newFutureCents = newFutureCents,
        )
    }
}
