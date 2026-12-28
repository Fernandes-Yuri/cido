package br.com.cido.core.domain.model

import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.recurring.FreeBalanceBreakdown
import java.math.BigInteger
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

data class MonthTotals(val month: YearMonth, val income: Long, val expense: Long)
data class Metric(val title: String, val percent: Long? = null, val cents: Long? = null, val trend: Boolean = false)
data class CategoryTotal(val name: String, val cents: Long)

object AdaptiveMetrics {
    private fun BigInteger.boundedLong() =
        coerceIn(Long.MIN_VALUE.toBigInteger(), Long.MAX_VALUE.toBigInteger()).toLong()

    fun hasCategories(categories: List<CategoryTotal>) = categories.count { it.cents > 0 } >= 2

    fun hasEvolution(months: List<MonthTotals>) = months.count { it.income > 0 || it.expense > 0 } >= 2

    private fun ratio(value: Long, total: Long) =
        (value.toBigInteger() * BigInteger.valueOf(100) / total.toBigInteger()).boundedLong()

    fun monthOf(time: Long, zoneId: ZoneId = ZoneOffset.ofHours(-3)): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(time).atZone(zoneId))

    fun basketChange(
        history: List<HistoricalProductPrice>,
        month: YearMonth,
        zoneId: ZoneId = ZoneOffset.ofHours(-3),
    ): Long? {
        val prices = history.filter { it.canonicalProductKey.isNotBlank() && it.unitPriceCents > 0 }
            .groupBy { monthOf(it.recordedAtEpochMs, zoneId) }
        fun basket(key: YearMonth) = prices[key].orEmpty()
            .groupBy { Triple(it.canonicalProductKey, it.brandNorm, it.measureSignature) }
            .mapValues { (_, rows) -> rows.maxBy { it.recordedAtEpochMs }.unitPriceCents }
        val now = basket(month)
        val before = basket(month.minusMonths(1))
        val shared = now.keys intersect before.keys
        if (shared.isEmpty()) return null
        val baseline = shared.sumOf { before.getValue(it) }
        return ratio(shared.sumOf { now.getValue(it) } - baseline, baseline)
    }

    fun select(
        current: MonthTotals,
        previousExpense: Long,
        elapsedDays: Int,
        largest: Long,
        budgetSpent: Long,
        limit: Long,
        saved: Long,
        target: Long,
        basket: Long?,
        freeBalance: FreeBalanceBreakdown? = null,
        deductibleYearCents: Long = 0L,
    ): List<Metric> {
        val income = current.income
        val expense = current.expense
        val metrics = buildList {
            if (freeBalance != null && freeBalance.hasCommitments) {
                add(Metric("Saldo livre real", cents = freeBalance.freeBalanceCents))
            }
            if (income > 0) add(Metric("Taxa de poupança", ratio(income - expense, income)))
            if (expense > 0 && previousExpense > 0) {
                add(Metric("Gastos vs. mês anterior", ratio(expense - previousExpense, previousExpense), trend = true))
            }
            if (limit > 0 && budgetSpent > 0) add(Metric("Uso dos limites", ratio(budgetSpent, limit)))
            if (deductibleYearCents > 0L) add(Metric("Deduções no ano", cents = deductibleYearCents))
            if (basket != null) add(Metric("Cesta vs. mês anterior", basket, trend = true))
            if (target > 0 && saved > 0) add(Metric("Metas atuais", ratio(saved, target)))
            if (largest > 0 && expense > 0) add(Metric("Maior categoria", ratio(largest, expense)))
            if (expense > 0 && elapsedDays > 0) {
                add(Metric("Média diária", cents = expense / elapsedDays))
                if (elapsedDays < current.month.lengthOfMonth()) {
                    val estimate = expense.toBigInteger() * current.month.lengthOfMonth().toBigInteger() / elapsedDays.toBigInteger()
                    add(Metric("Projeção do mês", cents = estimate.boundedLong()))
                }
            }
        }
        return metrics.take(4)
    }
}
