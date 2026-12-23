package br.com.jotta.core.domain.recurring

import br.com.jotta.core.domain.card.InstallmentEngine
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

enum class RecurrenceFrequency(val label: String) {
    WEEKLY("Semanal"),
    BIWEEKLY("Quinzenal"),
    MONTHLY("Mensal"),
    YEARLY("Anual"),
}

enum class RecurrenceSeriesStatus(val label: String) {
    ACTIVE("Ativa"),
    PAUSED("Pausada"),
    ENDED("Encerrada"),
}

enum class OccurrenceStatus(val label: String) {
    PENDING("Pendente"),
    PAID("Paga"),
    SKIPPED("Ignorada"),
    CANCELED("Cancelada"),
}

data class RecurringBillSpec(
    val id: String,
    val amountCents: Long,
    val frequency: RecurrenceFrequency,
    val dueDay: Int,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val status: RecurrenceSeriesStatus = RecurrenceSeriesStatus.ACTIVE,
    val reminderDaysBefore: Int? = null,
) {
    init {
        require(amountCents > 0L) { "amountCents must be positive" }
        require(dueDay in 1..31) { "dueDay must be in 1..31" }
    }
}

data class GeneratedOccurrence(
    val billId: String,
    val periodKey: String,
    val dueDate: LocalDate,
    val yearMonth: YearMonth,
    val expectedAmountCents: Long,
)

data class PendingObligation(
    val id: String,
    val yearMonth: YearMonth,
    val amountCents: Long,
    val isPending: Boolean,
    val reconciledTransactionId: String? = null,
)

data class FreeBalanceBreakdown(
    val currentBalanceCents: Long,
    val pendingRecurringCents: Long,
    val pendingInstallmentsCents: Long,
    val freeBalanceCents: Long,
    val pendingRecurringCount: Int,
    val pendingInstallmentsCount: Int,
) {
    val hasCommitments: Boolean
        get() = pendingRecurringCount > 0 || pendingInstallmentsCount > 0
}

/**
 * Pure JVM engine for offline recurring bills and real free-balance (`Saldo livre real`).
 * Every monetary calculation uses exact `Long` cents.
 */
object RecurringEngine {
    /**
     * Generates deterministic occurrences for [targetMonth] without duplicating periods.
     * - Monthly: 1 per month (`periodKey = "YYYY-MM"`, clamping day 31 to month length).
     * - Yearly: 1 per year when month matches `startDate.monthValue` (`periodKey = "YYYY"`).
     * - Weekly / Biweekly: steps of 7 / 14 days from `startDate` (`periodKey = "YYYY-MM-DD"`).
     */
    fun generateOccurrencesForMonth(
        bill: RecurringBillSpec,
        targetMonth: YearMonth,
    ): List<GeneratedOccurrence> {
        if (bill.status != RecurrenceSeriesStatus.ACTIVE) return emptyList()
        val monthStart = targetMonth.atDay(1)
        val monthEnd = targetMonth.atEndOfMonth()
        if (bill.startDate.isAfter(monthEnd)) return emptyList()
        if (bill.endDate != null && bill.endDate.isBefore(monthStart)) return emptyList()

        return when (bill.frequency) {
            RecurrenceFrequency.MONTHLY -> {
                val due = InstallmentEngine.clampDay(targetMonth, bill.dueDay)
                if (due.isBefore(bill.startDate) && YearMonth.from(bill.startDate) != targetMonth) {
                    return emptyList()
                }
                if (bill.endDate != null && due.isAfter(bill.endDate)) return emptyList()
                listOf(
                    GeneratedOccurrence(
                        billId = bill.id,
                        periodKey = targetMonth.toString(),
                        dueDate = due,
                        yearMonth = targetMonth,
                        expectedAmountCents = bill.amountCents,
                    ),
                )
            }
            RecurrenceFrequency.YEARLY -> {
                if (targetMonth.monthValue != bill.startDate.monthValue) return emptyList()
                val due = InstallmentEngine.clampDay(targetMonth, bill.dueDay)
                if (due.isBefore(bill.startDate) && targetMonth.year != bill.startDate.year) {
                    return emptyList()
                }
                if (bill.endDate != null && due.isAfter(bill.endDate)) return emptyList()
                listOf(
                    GeneratedOccurrence(
                        billId = bill.id,
                        periodKey = targetMonth.year.toString(),
                        dueDate = due,
                        yearMonth = targetMonth,
                        expectedAmountCents = bill.amountCents,
                    ),
                )
            }
            RecurrenceFrequency.WEEKLY,
            RecurrenceFrequency.BIWEEKLY -> {
                val stepDays = if (bill.frequency == RecurrenceFrequency.WEEKLY) 7L else 14L
                var cursor = bill.startDate
                if (cursor.isBefore(monthStart)) {
                    val daysDiff = ChronoUnit.DAYS.between(cursor, monthStart)
                    val steps = (daysDiff + stepDays - 1L) / stepDays
                    cursor = cursor.plusDays(steps * stepDays)
                }
                val result = mutableListOf<GeneratedOccurrence>()
                while (!cursor.isAfter(monthEnd)) {
                    if (bill.endDate != null && cursor.isAfter(bill.endDate)) break
                    if (!cursor.isBefore(monthStart)) {
                        result.add(
                            GeneratedOccurrence(
                                billId = bill.id,
                                periodKey = cursor.toString(),
                                dueDate = cursor,
                                yearMonth = targetMonth,
                                expectedAmountCents = bill.amountCents,
                            ),
                        )
                    }
                    cursor = cursor.plusDays(stepDays)
                }
                result
            }
        }
    }

    fun shouldTriggerReminder(
        dueDate: LocalDate,
        reminderDaysBefore: Int?,
        status: OccurrenceStatus,
        today: LocalDate,
    ): Boolean {
        if (reminderDaysBefore == null || reminderDaysBefore < 0) return false
        if (status != OccurrenceStatus.PENDING) return false
        val triggerDate = dueDate.minusDays(reminderDaysBefore.toLong())
        return !today.isBefore(triggerDate) && !today.isAfter(dueDate)
    }

    /**
     * Computes `Saldo livre real` for [targetMonth]:
     * `currentBalanceCents - pendingRecurringCents - pendingInstallmentsCents`.
     *
     * Only pending, unreconciled obligations inside [targetMonth] are subtracted, deduplicated
     * by `id` so the same obligation can never be counted twice. Negative results are allowed.
     */
    fun computeFreeBalance(
        targetMonth: YearMonth,
        currentBalanceCents: Long,
        recurringObligations: List<PendingObligation>,
        installmentObligations: List<PendingObligation>,
    ): FreeBalanceBreakdown {
        val pendingRecurring = recurringObligations
            .filter { it.yearMonth == targetMonth && it.isPending && it.reconciledTransactionId == null && it.amountCents > 0L }
            .distinctBy { it.id }
        val pendingInstallments = installmentObligations
            .filter { it.yearMonth == targetMonth && it.isPending && it.reconciledTransactionId == null && it.amountCents > 0L }
            .distinctBy { it.id }

        val recSum = pendingRecurring.sumOf { it.amountCents }
        val instSum = pendingInstallments.sumOf { it.amountCents }

        return FreeBalanceBreakdown(
            currentBalanceCents = currentBalanceCents,
            pendingRecurringCents = recSum,
            pendingInstallmentsCents = instSum,
            freeBalanceCents = currentBalanceCents - recSum - instSum,
            pendingRecurringCount = pendingRecurring.size,
            pendingInstallmentsCount = pendingInstallments.size,
        )
    }
}
