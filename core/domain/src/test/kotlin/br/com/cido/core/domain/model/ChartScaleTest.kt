package br.com.cido.core.domain.model

import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartScaleTest {
    @Test fun zeroSingleAndExtremeSlices() {
        fun shares(vararg cents: Long) =
            ChartScale.slices(cents.map { CategoryTotal("A", it) }).map { it.basisPoints }
        assertEquals(emptyList<Int>(), shares(0, -1))
        assertEquals(listOf(10000), shares(1))
        assertEquals(listOf(3334, 3333, 3333), shares(1, 1, 1))
        assertEquals(listOf(5000, 5000), shares(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(10000, shares(Long.MAX_VALUE, 1, 0).sum())
    }

    @Test fun monthlyBarsUseOneScaleAndNeverOverflow() {
        val empty = MonthTotals(YearMonth.of(2026, 1), 0, 0)
        assertEquals(0, ChartScale.bars(listOf(empty)).single().incomeScale)
        val peak = empty.copy(income = Long.MAX_VALUE, expense = Long.MAX_VALUE / 2 + 1)
        val other = empty.copy(month = empty.month.plusMonths(1), expense = Long.MAX_VALUE)
        val bars = ChartScale.bars(listOf(peak, other))
        assertEquals(listOf(10000, 0), bars.map { it.incomeScale })
        assertEquals(listOf(5000, 10000), bars.map { it.expenseScale })
    }
}
