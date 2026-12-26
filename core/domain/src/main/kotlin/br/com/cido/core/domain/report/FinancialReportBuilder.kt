package br.com.cido.core.domain.report

import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

sealed interface ReportPeriod {
    val labelPtBr: String
    val fileSlug: String

    data class Monthly(val yearMonth: YearMonth) : ReportPeriod {
        override val labelPtBr: String
            get() = PtBrNormalizer.formatYearMonthPtBr(yearMonth.toString())
        override val fileSlug: String
            get() = yearMonth.toString()
    }

    data class Annual(val year: Int) : ReportPeriod {
        override val labelPtBr: String get() = "Ano $year"
        override val fileSlug: String get() = year.toString()
    }
}

data class ReportTransactionInput(
    val id: String,
    val occurredAtEpochMs: Long,
    val zoneOffsetMinutes: Int = -180,
    val amountCents: Long,
    val direction: TransactionDirection,
    val status: TransactionStatus,
    val counterpartyRaw: String,
    val categoryName: String,
    val subcategoryName: String? = null,
    val accountName: String,
    val notes: String? = null,
    val taxDeductibleKind: String? = null,
    val providerTaxId: String? = null,
    val taxBeneficiaryName: String? = null,
)

data class ReportCategoryRow(
    val categoryName: String,
    val totalCents: Long,
    val shareBps: Long,
    val transactionCount: Int,
)

data class ReportMonthRow(
    val yearMonth: YearMonth,
    val incomeCents: Long,
    val expenseCents: Long,
    val netCents: Long,
)

data class ReportAccountRow(
    val accountName: String,
    val incomeCents: Long,
    val expenseCents: Long,
    val netCents: Long,
    val transactionCount: Int,
)

data class FinancialReportData(
    val period: ReportPeriod,
    val generatedAtEpochMs: Long,
    val totalIncomeCents: Long,
    val totalExpenseCents: Long,
    val totalTransferCents: Long,
    val netBalanceCents: Long,
    val savingsRateBps: Long,
    val categoryBreakdown: List<ReportCategoryRow>,
    val monthlyBreakdown: List<ReportMonthRow>,
    val accountBreakdown: List<ReportAccountRow>,
    val transactions: List<ReportTransactionInput>,
)

/**
 * Pure Kotlin aggregator for offline monthly and annual financial reports.
 * Uses exact integer cents (`Long`) and basis points (`10_000L = 100,00%`).
 */
object FinancialReportBuilder {
    const val MAX_TZ_PADDING_MS: Long = 14L * 3_600_000L

    fun competenceYearMonth(occurredAtEpochMs: Long, zoneOffsetMinutes: Int = -180): YearMonth {
        val safeOffsetMinutes = zoneOffsetMinutes.coerceIn(-1080, 1080)
        return YearMonth.from(
            Instant.ofEpochMilli(occurredAtEpochMs)
                .atOffset(ZoneOffset.ofTotalSeconds(safeOffsetMinutes * 60)),
        )
    }

    fun matchesPeriod(period: ReportPeriod, occurredAtEpochMs: Long, zoneOffsetMinutes: Int = -180): Boolean {
        val ym = competenceYearMonth(occurredAtEpochMs, zoneOffsetMinutes)
        return when (period) {
            is ReportPeriod.Monthly -> ym == period.yearMonth
            is ReportPeriod.Annual -> ym.year == period.year
        }
    }

    fun queryBoundsWithTzPadding(period: ReportPeriod): Pair<Long, Long> {
        val (start, end) = periodBoundsUtc(period)
        return (start - MAX_TZ_PADDING_MS) to (end + MAX_TZ_PADDING_MS)
    }

    fun build(
        period: ReportPeriod,
        allTransactions: List<ReportTransactionInput>,
        generatedAtEpochMs: Long = System.currentTimeMillis(),
    ): FinancialReportData {
        val filtered = allTransactions
            .filter {
                it.status == TransactionStatus.CONFIRMED &&
                    matchesPeriod(period, it.occurredAtEpochMs, it.zoneOffsetMinutes)
            }
            .map { tx ->
                if (tx.direction == TransactionDirection.EXPENSE) {
                    tx
                } else {
                    tx.copy(taxDeductibleKind = null, taxBeneficiaryName = null)
                }
            }
            .sortedBy { it.occurredAtEpochMs }

        val income = filtered.filter { it.direction == TransactionDirection.INCOME }.sumOf { it.amountCents }
        val expense = filtered.filter { it.direction == TransactionDirection.EXPENSE }.sumOf { it.amountCents }
        val transfer = filtered.filter { it.direction == TransactionDirection.TRANSFER }.sumOf { it.amountCents }
        val net = income - expense
        val savingsBps = if (income > 0L) percentBps(net, income) else 0L

        val categories = filtered
            .filter { it.direction == TransactionDirection.EXPENSE && it.amountCents > 0L }
            .groupBy { it.categoryName }
            .map { (name, rows) ->
                val total = rows.sumOf { it.amountCents }
                ReportCategoryRow(
                    categoryName = name,
                    totalCents = total,
                    shareBps = if (expense > 0L) percentBps(total, expense) else 0L,
                    transactionCount = rows.size,
                )
            }
            .sortedByDescending { it.totalCents }

        val months = when (period) {
            is ReportPeriod.Monthly -> listOf(period.yearMonth)
            is ReportPeriod.Annual -> (1..12).map { YearMonth.of(period.year, it) }
        }
        val byMonth = filtered.groupBy { tx ->
            YearMonth.from(
                Instant.ofEpochMilli(tx.occurredAtEpochMs).atOffset(ZoneOffset.ofTotalSeconds(tx.zoneOffsetMinutes * 60)),
            )
        }
        val monthlyRows = months.map { ym ->
            val rows = byMonth[ym].orEmpty()
            val mIncome = rows.filter { it.direction == TransactionDirection.INCOME }.sumOf { it.amountCents }
            val mExpense = rows.filter { it.direction == TransactionDirection.EXPENSE }.sumOf { it.amountCents }
            ReportMonthRow(
                yearMonth = ym,
                incomeCents = mIncome,
                expenseCents = mExpense,
                netCents = mIncome - mExpense,
            )
        }

        val accountRows = filtered
            .groupBy { it.accountName }
            .map { (name, rows) ->
                val aIncome = rows.filter { it.direction == TransactionDirection.INCOME }.sumOf { it.amountCents }
                val aExpense = rows.filter { it.direction == TransactionDirection.EXPENSE }.sumOf { it.amountCents }
                ReportAccountRow(
                    accountName = name,
                    incomeCents = aIncome,
                    expenseCents = aExpense,
                    netCents = aIncome - aExpense,
                    transactionCount = rows.size,
                )
            }
            .sortedBy { it.accountName.lowercase() }

        return FinancialReportData(
            period = period,
            generatedAtEpochMs = generatedAtEpochMs,
            totalIncomeCents = income,
            totalExpenseCents = expense,
            totalTransferCents = transfer,
            netBalanceCents = net,
            savingsRateBps = savingsBps,
            categoryBreakdown = categories,
            monthlyBreakdown = monthlyRows,
            accountBreakdown = accountRows,
            transactions = filtered,
        )
    }

    fun periodBoundsUtc(period: ReportPeriod): Pair<Long, Long> {
        val offset = ZoneOffset.ofHours(-3)
        return when (period) {
            is ReportPeriod.Monthly -> {
                val start = period.yearMonth.atDay(1).atStartOfDay().toInstant(offset).toEpochMilli()
                val end = period.yearMonth.atEndOfMonth().atTime(23, 59, 59).toInstant(offset).toEpochMilli() + 999L
                start to end
            }
            is ReportPeriod.Annual -> {
                val start = YearMonth.of(period.year, 1).atDay(1).atStartOfDay().toInstant(offset).toEpochMilli()
                val end = YearMonth.of(period.year, 12).atEndOfMonth().atTime(23, 59, 59).toInstant(offset).toEpochMilli() + 999L
                start to end
            }
        }
    }

    internal fun percentBps(numerator: Long, denominator: Long): Long {
        if (denominator <= 0L) return 0L
        return BigDecimal.valueOf(numerator)
            .multiply(BigDecimal.valueOf(10_000L))
            .divide(BigDecimal.valueOf(denominator), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }
}
