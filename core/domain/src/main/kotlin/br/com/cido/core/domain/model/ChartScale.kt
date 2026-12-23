package br.com.cido.core.domain.model

import java.math.BigInteger

data class CategorySlice(val category: CategoryTotal, val basisPoints: Int)
data class MonthBars(val totals: MonthTotals, val incomeScale: Int, val expenseScale: Int)

object ChartScale {
    const val FULL = 10_000
    private val units = FULL.toBigInteger()

    // Largest remainders keep the displayed shares at exactly 100.00%, including ties.
    fun slices(categories: List<CategoryTotal>): List<CategorySlice> {
        val rows = categories.filter { it.cents > 0 }.sortedByDescending { it.cents }
        if (rows.isEmpty()) return emptyList()
        val total = rows.sumOf { it.cents.toBigInteger() }
        val parts = rows.map { (it.cents.toBigInteger() * units).divideAndRemainder(total) }
        val remaining = FULL - parts.sumOf { it[0].toInt() }
        val roundUp = rows.indices.sortedByDescending { parts[it][1] }.take(remaining).toSet()
        return rows.mapIndexed { i, row ->
            CategorySlice(row, parts[i][0].toInt() + if (i in roundUp) 1 else 0)
        }
    }

    fun bars(months: List<MonthTotals>): List<MonthBars> {
        val peak = (months.maxOfOrNull { maxOf(it.income, it.expense, 0L) } ?: 0L).toBigInteger()
        fun scale(value: Long) = if (peak == BigInteger.ZERO || value <= 0) 0
            else (value.toBigInteger() * units / peak).toInt()
        return months.map { MonthBars(it, scale(it.income), scale(it.expense)) }
    }
}
