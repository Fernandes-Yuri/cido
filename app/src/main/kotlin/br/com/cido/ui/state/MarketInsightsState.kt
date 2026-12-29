package br.com.cido.ui.state

import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.MarketIntelligenceEngine
import br.com.cido.core.domain.price.PersonalInflationReport
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.core.domain.price.ProductIdentityCache
import br.com.cido.core.domain.price.ProductPriceHistoryMatcher
import br.com.cido.core.domain.price.ProductPriceSummary
import br.com.cido.core.domain.price.ProductStoreRanking
import br.com.cido.core.domain.price.StoreLeaderboardEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Bounded duration keeps invalid filter values out of timestamp arithmetic. */
@JvmInline value class ObservationWindowDays(val value: Long) {
    init { require(value > 0L && value <= 36_500L) }
    fun cutoff(nowEpochMs: Long): Long = (nowEpochMs - value * 86_400_000L).coerceAtLeast(0L)
}

data class MarketInsightFilters(
    val enabled: Boolean = false,
    val priceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    val inflationWindowDays: Long? = 90L,
    val storeWindowDays: ObservationWindowDays? = ObservationWindowDays(90L),
)

data class MarketInsightsState(
    val loading: Boolean = false,
    val errorMessage: String? = null,
    val filters: MarketInsightFilters = MarketInsightFilters(),
    val priceSummaries: List<ProductPriceSummary> = emptyList(),
    val storeRankings: List<ProductStoreRanking> = emptyList(),
    val leaderboard: List<StoreLeaderboardEntry> = emptyList(),
    val inflation: PersonalInflationReport = PersonalInflationReport(90L, 0, 0L, 0L, 0L, 0L, emptyList(), emptyList(), 0),
)

class MarketInsightsProcessor(private val dispatcher: CoroutineDispatcher) {
    suspend fun filter(state: MarketInsightsState, query: String): MarketInsightsState = withContext(dispatcher) {
        val normalized = PtBrNormalizer.stripAccents(query).lowercase().trim()
        if (normalized.isEmpty() || state.loading || state.errorMessage != null) return@withContext state
        val job = currentCoroutineContext()
        fun matches(text: String): Boolean {
            job.ensureActive()
            return PtBrNormalizer.stripAccents(text).lowercase().contains(normalized)
        }
        state.copy(
            priceSummaries = state.priceSummaries.filter { matches("${it.displayLabel} ${it.brandRaw.orEmpty()} ${it.storeName.orEmpty()}") },
            storeRankings = state.storeRankings.filter { matches(it.displayLabel) || it.stores.any { sp -> matches(sp.storeDisplayName) } },
            inflation = state.inflation.copy(
                topRisers = state.inflation.topRisers.filter { matches("${it.displayLabel} ${it.brandRaw.orEmpty()} ${it.storeName.orEmpty()}") },
                topDrops = state.inflation.topDrops.filter { matches("${it.displayLabel} ${it.brandRaw.orEmpty()} ${it.storeName.orEmpty()}") },
            ),
        )
    }

    suspend fun compute(history: PriceHistoryContext, filters: MarketInsightFilters, nowEpochMs: Long): MarketInsightsState =
        withContext(dispatcher) {
            val job = currentCoroutineContext()
            val check = { job.ensureActive() }
            val identities = ProductIdentityCache(history.knownUserBrands)
            val summaries = ProductPriceHistoryMatcher.buildRecentSummaries(history.history, filters.priceWindow,
                history.aliases, history.knownUserBrands, identities = identities, checkCancellation = check)
            val rankings = MarketIntelligenceEngine.compareStoresByProduct(history.history, history.aliases,
                history.knownUserBrands, sinceEpochMs = filters.storeWindowDays?.cutoff(nowEpochMs) ?: 0L,
                nowEpochMs = nowEpochMs, identities = identities, checkCancellation = check)
            val leaderboard = MarketIntelligenceEngine.buildStoreLeaderboard(rankings, check)
            val inflation = MarketIntelligenceEngine.computePersonalInflationRadar(history.history, history.aliases,
                windowDays = filters.inflationWindowDays, nowEpochMs = nowEpochMs,
                knownUserBrands = history.knownUserBrands, identities = identities, checkCancellation = check)
            check()
            MarketInsightsState(filters = filters, priceSummaries = summaries, storeRankings = rankings,
                leaderboard = leaderboard, inflation = inflation)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
fun marketInsightStates(
    history: Flow<PriceHistoryContext>,
    filters: StateFlow<MarketInsightFilters>,
    processor: MarketInsightsProcessor,
    nowEpochMs: () -> Long,
): Flow<MarketInsightsState> = filters.map { it.enabled }.distinctUntilChanged().flatMapLatest { enabled ->
    if (!enabled) flowOf(MarketInsightsState()) else {
        combine(history, filters) { context, selected -> context to selected }.transformLatest { (context, selected) ->
            emit(MarketInsightsState(loading = true, filters = selected))
            emit(processor.compute(context, selected, nowEpochMs()))
        }.catch { error ->
            if (error is CancellationException) throw error
            emit(MarketInsightsState(filters = filters.value,
                errorMessage = "Não foi possível calcular o histórico. Tente abrir esta seção novamente."))
        }
    }
}
