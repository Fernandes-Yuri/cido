package br.com.cido.core.domain.model

import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.ProductMeasureSignature
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveMetricsTest {
    private val month = YearMonth.of(2026, 12)
    private fun cards(income: Long, expense: Long, previous: Long = 0, largest: Long = 0) =
        AdaptiveMetrics.select(MonthTotals(month, income, expense), previous, 31, largest, 0, 0, 0, 0, null)

    @Test
    fun noDataOrSingleSignal() {
        assertEquals(0, cards(0, 0).size)
        assertEquals(1, cards(100, 0).size)
        assertEquals(1, cards(0, 100).size)
    }

    @Test
    fun preservesOddAndEvenCounts() {
        assertEquals(2, cards(10000, 5000).size)
        assertEquals(3, cards(10000, 5000, 10000).size)
        val metrics = cards(10000, 5000, 10000, 2000)
        assertEquals(4, metrics.size)
        assertEquals(listOf(50L, -50L, 40L, null), metrics.map { it.percent })
        assertEquals(161L, metrics.last().cents)
    }

    @Test
    fun prioritizesFourFromManySignals() {
        val metrics = AdaptiveMetrics.select(MonthTotals(month, 10000, 5000), 4000, 15, 1500, 500, 600, 200, 300, -4)
        assertEquals(listOf(50L, 25L, 83L, -4L), metrics.map { it.percent })
    }

    @Test
    fun chartsRequireTwoNonEmptyGroups() {
        val top = listOf(CategoryTotal("A", 200), CategoryTotal("B", 0))
        assertEquals(false, AdaptiveMetrics.hasCategories(top))
        assertEquals(true, AdaptiveMetrics.hasCategories(top + CategoryTotal("C", 300)))
        val months = listOf(MonthTotals(month, 200, 0), MonthTotals(month.minusMonths(1), 0, 0))
        assertEquals(false, AdaptiveMetrics.hasEvolution(months))
        assertEquals(true, AdaptiveMetrics.hasEvolution(months + MonthTotals(month.minusMonths(2), 0, 350)))
    }

    @Test
    fun basketUsesOnlyComparableItemsAcrossMonths() {
        fun row(key: String, price: Long, date: YearMonth) = HistoricalProductPrice(
            key, "session", null, key, null, null, key, ProductMeasureSignature(), price,
            date.atDay(2).atStartOfDay().toInstant(java.time.ZoneOffset.UTC).toEpochMilli(),
        )
        val history = listOf(row("A", 100, month.minusMonths(1)), row("B", 300, month))
        assertEquals(null, AdaptiveMetrics.basketChange(history, month))
        assertEquals(25L, AdaptiveMetrics.basketChange(history + row("A", 125, month), month))
    }
}
