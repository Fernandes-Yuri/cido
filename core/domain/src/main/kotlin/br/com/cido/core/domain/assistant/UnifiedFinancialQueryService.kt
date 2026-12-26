package br.com.cido.core.domain.assistant

import br.com.cido.core.domain.model.CategoryBudgetSnapshot
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.tax.TaxDeductibleKind
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

data class AssistantCategoryRef(
    val id: String,
    val name: String,
    val parentId: String? = null,
) {
    val normName: String get() = PtBrNormalizer.stripAccents(name).lowercase().trim()
}

data class AssistantGoalRef(
    val id: String,
    val name: String,
    val currentCents: Long,
    val targetCents: Long,
)

data class AssistantTxRef(
    val id: String,
    val amountCents: Long,
    val direction: TransactionDirection,
    val status: TransactionStatus,
    val occurredAtEpochMs: Long,
    val zoneOffsetMinutes: Int = -180,
    val categoryId: String,
    val subcategoryId: String? = null,
    val counterpartyRaw: String,
    val counterpartyNorm: String,
    val taxDeductibleKind: String? = null,
)

data class AssistantDataUniverse(
    val referenceMonth: YearMonth,
    val transactions: List<AssistantTxRef>,
    val categories: List<AssistantCategoryRef>,
    val budgets: List<CategoryBudgetSnapshot> = emptyList(),
    val goals: List<AssistantGoalRef> = emptyList(),
    val pendingRecurringCents: Long = 0L,
    val pendingInstallmentsCents: Long = 0L,
)

data class MonthBalanceSummary(
    val yearMonth: YearMonth,
    val incomeCents: Long,
    val expenseCents: Long,
    val netBalanceCents: Long,
    val freeBalanceCents: Long,
    val transactionCount: Int,
)

data class FilteredSpendResult(
    val yearMonth: YearMonth,
    val totalCents: Long,
    val transactionCount: Int,
    val matchedTransactions: List<AssistantTxRef>,
)

/**
 * Single source of truth for exact integer-cent financial queries shared between screens and the
 * local conversational assistant.
 */
object UnifiedFinancialQueryService {
    fun monthTransactions(universe: AssistantDataUniverse, month: YearMonth): List<AssistantTxRef> =
        universe.transactions.filter { tx ->
            tx.status == TransactionStatus.CONFIRMED && yearMonthOf(tx) == month
        }

    fun monthBalance(universe: AssistantDataUniverse, month: YearMonth): MonthBalanceSummary {
        val rows = monthTransactions(universe, month)
        val income = rows.filter { it.direction == TransactionDirection.INCOME }.sumOf { it.amountCents }
        val expense = rows.filter { it.direction == TransactionDirection.EXPENSE }.sumOf { it.amountCents }
        val net = income - expense
        val free = if (month == universe.referenceMonth) {
            net - universe.pendingRecurringCents - universe.pendingInstallmentsCents
        } else {
            net
        }
        return MonthBalanceSummary(
            yearMonth = month,
            incomeCents = income,
            expenseCents = expense,
            netBalanceCents = net,
            freeBalanceCents = free,
            transactionCount = rows.size,
        )
    }

    fun spendByCategoryOrSubcategory(
        universe: AssistantDataUniverse,
        month: YearMonth,
        categoryId: String,
    ): FilteredSpendResult {
        val matching = monthTransactions(universe, month).filter { tx ->
            tx.direction == TransactionDirection.EXPENSE &&
                (tx.categoryId == categoryId || tx.subcategoryId == categoryId)
        }
        return FilteredSpendResult(
            yearMonth = month,
            totalCents = matching.sumOf { it.amountCents },
            transactionCount = matching.size,
            matchedTransactions = matching,
        )
    }

    fun spendByMerchantTerm(
        universe: AssistantDataUniverse,
        month: YearMonth,
        normalizedTerm: String,
    ): FilteredSpendResult {
        val matching = monthTransactions(universe, month).filter { tx ->
            tx.direction == TransactionDirection.EXPENSE &&
                (
                    tx.counterpartyNorm.contains(normalizedTerm) ||
                        PtBrNormalizer.stripAccents(tx.counterpartyRaw).lowercase().contains(normalizedTerm)
                    )
        }
        return FilteredSpendResult(
            yearMonth = month,
            totalCents = matching.sumOf { it.amountCents },
            transactionCount = matching.size,
            matchedTransactions = matching,
        )
    }

    fun annualDeductibles(
        universe: AssistantDataUniverse,
        year: Int,
        kind: TaxDeductibleKind? = null,
    ): FilteredSpendResult {
        val matching = universe.transactions.filter { tx ->
            tx.status == TransactionStatus.CONFIRMED &&
                tx.direction == TransactionDirection.EXPENSE &&
                yearMonthOf(tx).year == year &&
                !tx.taxDeductibleKind.isNullOrBlank() &&
                (kind == null || tx.taxDeductibleKind == kind.name)
        }
        return FilteredSpendResult(
            yearMonth = YearMonth.of(year, 1),
            totalCents = matching.sumOf { it.amountCents },
            transactionCount = matching.size,
            matchedTransactions = matching,
        )
    }

    fun topExpenseCategories(
        universe: AssistantDataUniverse,
        month: YearMonth,
        limit: Int = 3,
    ): List<Pair<String, Long>> {
        val catMap = universe.categories.associateBy { it.id }
        return monthTransactions(universe, month)
            .filter { it.direction == TransactionDirection.EXPENSE && it.amountCents > 0L }
            .groupBy { it.categoryId }
            .map { (id, rows) -> (catMap[id]?.name ?: "Outros") to rows.sumOf { it.amountCents } }
            .sortedByDescending { it.second }
            .take(limit)
    }

    fun findDistinctMerchantsMatching(
        universe: AssistantDataUniverse,
        termNorm: String,
        excludedCategoryNameNorm: String,
    ): List<String> = universe.transactions
        .filter { it.status == TransactionStatus.CONFIRMED && it.direction == TransactionDirection.EXPENSE }
        .filter { tx ->
            val rawNorm = PtBrNormalizer.stripAccents(tx.counterpartyRaw).lowercase()
            (tx.counterpartyNorm.contains(termNorm) || rawNorm.contains(termNorm)) &&
                tx.counterpartyNorm != excludedCategoryNameNorm
        }
        .map { it.counterpartyRaw.trim() }
        .distinct()
        .take(3)

    private fun yearMonthOf(tx: AssistantTxRef): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(tx.occurredAtEpochMs).atOffset(ZoneOffset.ofTotalSeconds(tx.zoneOffsetMinutes * 60)))
}
