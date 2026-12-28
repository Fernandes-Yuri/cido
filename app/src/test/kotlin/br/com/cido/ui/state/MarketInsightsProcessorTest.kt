package br.com.cido.ui.state

import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.ProductMeasureSignature
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class MarketInsightsProcessorTest {
    @Test
    fun injectedDispatcherRunsCpuWorkAndOnlyTheCurrentWindowIsPublished() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "cido-market-test-cpu") }
        val dispatches = AtomicInteger()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { dispatches.incrementAndGet(); executor.execute(block) }
        }
        val now = 200 * 86_400_000L
        fun row(id: String, store: String, at: Long) = HistoricalProductPrice(id, id, store, "Arroz 1kg", null, null,
            "arroz", ProductMeasureSignature(massMg = 1_000_000L), 500L, at)
        val history = MutableStateFlow(PriceHistoryContext(history = listOf(row("a", "Loja A", now - 100 * 86_400_000L),
            row("b", "Loja B", now - 86_400_000L))))
        val filters = MutableStateFlow(MarketInsightFilters(enabled = true, storeWindowDays = null))
        try {
            val output = marketInsightStates(history, filters, MarketInsightsProcessor(dispatcher)) { now }
            val initial = withTimeout(10_000) { output.first { !it.loading && it.filters.enabled } }
            assertEquals(1, initial.storeRankings.size)
            filters.value = filters.value.copy(storeWindowDays = ObservationWindowDays(30))
            val recent = withTimeout(10_000) { output.first { !it.loading && it.filters.storeWindowDays?.value == 30L } }
            assertTrue(recent.storeRankings.isEmpty())
            assertTrue(dispatches.get() >= 2)
            filters.value = filters.value.copy(enabled = false)
            assertFalse(output.first().loading)
        } finally { executor.shutdownNow() }
    }
}
