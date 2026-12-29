package br.com.cido

import android.os.Build
import android.os.Debug
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.ProductMeasureSignature
import br.com.cido.ui.state.MarketInsightFilters
import br.com.cido.ui.state.MarketInsightsProcessor
import br.com.cido.ui.state.PriceHistoryContext
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit pre-release benchmark only. Never executes its large histories on ordinary PR runs. */
@RunWith(AndroidJUnit4::class)
class MarketInsightsDeviceBenchmarkTest {
    @Test(timeout = 300_000)
    fun completeHistoryCalculationHasAnObservableDeviceBudgetAndLeavesTheMainLooperAvailable() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cidoMarketBenchmark") == "true")
        withTimeout(240_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val directory = File(requireNotNull(context.getExternalFilesDir(null)), "market-benchmark").apply { mkdirs() }
            val report = File(directory, "results.jsonl").apply { writeText("") }
            val processor = MarketInsightsProcessor(Dispatchers.Default)
            val failures = mutableListOf<String>()
            for (size in listOf(1_000, 10_000, 50_000)) {
                for (distinct in listOf(true, false)) {
                    val rows = (0 until size).map { index ->
                        HistoricalProductPrice("item-$index", "session-$index", "Loja ${index % 2}",
                            "Produto ${if (distinct) index else index % 101} 1kg", null, null,
                            "product-${if (distinct) index else index % 101}",
                            ProductMeasureSignature(massMg = 1_000_000L), 500L + index % 200, index.toLong())
                    }
                    val budgetMs = when {
                        !distinct -> if (size == 50_000) 5_000L else 2_000L
                        size <= 10_000 -> 10_000L
                        else -> 60_000L
                    }
                    val started = CompletableDeferred<Unit>()
                    val begin = SystemClock.elapsedRealtimeNanos()
                    val calculation = async(Dispatchers.Default) {
                        started.complete(Unit)
                        processor.compute(PriceHistoryContext(history = rows),
                            MarketInsightFilters(enabled = true, storeWindowDays = null, inflationWindowDays = null), size.toLong())
                    }
                    started.await()
                    val probeStart = SystemClock.elapsedRealtimeNanos()
                    val mainResponsive = withTimeoutOrNull(1_000) {
                        withContext(Dispatchers.Main) { Looper.myLooper() == Looper.getMainLooper() }
                    } == true
                    val mainProbeMs = (SystemClock.elapsedRealtimeNanos() - probeStart) / 1_000_000
                    val result = calculation.await()
                    val elapsedMs = (SystemClock.elapsedRealtimeNanos() - begin) / 1_000_000
                    val runtime = Runtime.getRuntime()
                    val measurement = buildJsonObject {
                        put("rows", size); put("distinct", distinct); put("elapsedMs", elapsedMs); put("budgetMs", budgetMs)
                        put("mainResponsive", mainResponsive); put("mainProbeMs", mainProbeMs)
                        put("heapUsedBytesAfter", runtime.totalMemory() - runtime.freeMemory())
                        put("heapMaxBytes", runtime.maxMemory()); put("pssKbAfter", Debug.getPss())
                        put("model", Build.MODEL); put("sdk", Build.VERSION.SDK_INT)
                        put("summaries", result.priceSummaries.size); put("rankings", result.storeRankings.size)
                    }
                    report.appendText(measurement.toString() + "\n")
                    println("CIDO_MARKET_DEVICE_BENCH $measurement")
                    if (result.errorMessage != null) failures.add("Erro de cálculo: $measurement")
                    if (result.priceSummaries.size != 20) failures.add("Resumos incompletos: $measurement")
                    if (!mainResponsive) failures.add("Main Looper indisponível: $measurement")
                    if (elapsedMs > budgetMs) failures.add("Orçamento do cálculo excedido: $measurement")
                }
            }
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        }
    }
}
