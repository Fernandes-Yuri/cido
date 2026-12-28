package br.com.cido.ui.consultor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.components.PriceVariationBanner
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.MarketIntelligenceEngine
import br.com.cido.core.domain.price.PersonalInflationReport
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.core.domain.price.ProductInflationItem
import br.com.cido.core.domain.price.ProductPriceHistoryMatcher
import br.com.cido.core.domain.price.ProductPriceSummary
import br.com.cido.core.domain.price.ProductStoreRanking
import br.com.cido.core.domain.price.StoreLeaderboardEntry
import br.com.cido.ui.state.CidoUiFormatters

enum class MarketSubTab(val label: String) {
    HISTORY("Histórico"),
    CHEAPEST("Onde foi mais barato?"),
    INFLATION("Inflação pessoal"),
}

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.marketIntelligenceItems(
    subTab: MarketSubTab,
    onSelectSubTab: (MarketSubTab) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedPriceWindow: PriceComparisonWindow,
    onSelectPriceWindow: (PriceComparisonWindow) -> Unit,
    inflationWindowDays: Long?,
    onSelectInflationWindow: (Long?) -> Unit,
    storeWindowDays: Long?,
    onSelectStoreWindow: (Long?) -> Unit,
    loading: Boolean,
    errorMessage: String?,
    priceSummaries: List<ProductPriceSummary>,
    storeRankings: List<ProductStoreRanking>,
    leaderboard: List<StoreLeaderboardEntry>,
    inflationReport: PersonalInflationReport,
    hideBalances: Boolean,
) {
    item {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
        ) {
            MarketSubTab.entries.forEach { tab ->
                FilterChip(
                    shape = CircleShape,
                    selected = subTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    label = { Text(tab.label) },
                )
            }
        }
    }

    item {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = { Text("Filtrar por produto ou loja") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (loading) {
        item { EmptyMarketCard("Calculando histórico no aparelho...") }
        return
    }
    if (errorMessage != null) {
        item { EmptyMarketCard(errorMessage) }
        return
    }

    when (subTab) {
        MarketSubTab.HISTORY -> {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    PriceComparisonWindow.entries.forEach { window ->
                        FilterChip(
                            shape = CircleShape,
                            selected = selectedPriceWindow == window,
                            onClick = { onSelectPriceWindow(window) },
                            label = { Text(window.labelPtBr) },
                        )
                    }
                }
            }
            val filtered = priceSummaries
            if (filtered.isEmpty()) {
                item {
                    EmptyMarketCard("Nenhum item de compra encontrado. Use o scanner de etiquetas para montar seu histórico local.")
                }
            } else {
                val groups = filtered.groupBy { it.canonicalProductKey }.values.toList()
                items(groups, key = { it.first().canonicalProductKey }) { offers ->
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                    ) {
                        offers.forEach { offer ->
                            Column(Modifier.widthIn(min = 150.dp).weight(1f)) {
                                PriceHistorySummaryCard(offer, hideBalances)
                            }
                        }
                    }
                }
            }
        }

        MarketSubTab.CHEAPEST -> {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                    listOf(30L to "30 dias", 90L to "90 dias", 180L to "6 meses", null to "Todo histórico").forEach { (days, label) ->
                        FilterChip(selected = storeWindowDays == days, onClick = { onSelectStoreWindow(days) }, label = { Text(label) })
                    }
                }
                Text(if (storeWindowDays == null) "Comparação histórica: inclui observações antigas."
                    else "Observações registradas nos últimos $storeWindowDays dias.", style = CidoTextStyles.label)
                Text("Preços observados no passado; confira preço atual, condições e disponibilidade na loja.", style = CidoTextStyles.label)
            }

            val filteredRankings = storeRankings
            if (filteredRankings.isEmpty()) {
                item {
                    EmptyMarketCard(
                        "Amostra insuficiente nesta janela. Registre o mesmo produto, medida e condição em 2 lojas ou amplie a janela.",
                    )
                }
            } else {
                if (leaderboard.isNotEmpty()) {
                    item { StoreLeaderboardCard(leaderboard, hideBalances) }
                }
                items(filteredRankings) { ranking ->
                    ProductStoreRankingCard(ranking, hideBalances)
                }
            }
        }

        MarketSubTab.INFLATION -> {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    listOf(
                        30L to "30 dias",
                        90L to "90 dias",
                        180L to "6 meses",
                        null to "Todo histórico",
                    ).forEach { (days, label) ->
                        FilterChip(
                            shape = CircleShape,
                            selected = inflationWindowDays == days,
                            onClick = { onSelectInflationWindow(days) },
                            label = { Text(label) },
                        )
                    }
                }
            }

            if (inflationReport.comparedProductsCount == 0) {
                item {
                    EmptyMarketCard(
                        "São necessárias ao menos 2 compras do mesmo produto (mesma marca e medida) na janela selecionada para calcular sua inflação pessoal.",
                    )
                }
            } else {
                item { PersonalInflationSummaryCard(inflationReport, hideBalances) }
                val risers = inflationReport.topRisers
                val drops = inflationReport.topDrops
                if (risers.isNotEmpty()) {
                    item { Text("Maiores altas", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary) }
                    items(risers) { item ->
                        InflationItemCard(item, hideBalances, isRise = true)
                    }
                }
                if (drops.isNotEmpty()) {
                    item { Text("Maiores quedas", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary) }
                    items(drops) { item ->
                        InflationItemCard(item, hideBalances, isRise = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyMarketCard(message: String) {
    CidoSurfaceCard {
        Text(
            text = message,
            style = CidoTextStyles.body,
            color = CidoTheme.neutrals.textSecondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PriceHistorySummaryCard(summary: ProductPriceSummary, hideBalances: Boolean) {
    val neutrals = CidoTheme.neutrals
    CidoSurfaceCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
        ) {
            Text(summary.displayLabel, style = CidoTextStyles.title, color = neutrals.textPrimary)
            Text(summary.modality + if (summary.purchased) " · Comprado" else " · Observado",
                style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(summary.latestPriceCents, hideBalances, style = CidoTextStyles.moneyRow, color = neutrals.textPrimary)
            val details = listOfNotNull(summary.brandRaw, summary.measureSummary, summary.storeName)
                .filter { it.isNotBlank() }
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), style = CidoTextStyles.label, color = neutrals.textSecondary)
            }
            val comparison = summary.comparison
            comparison.referencePriceCents?.let { reference ->
                val store = comparison.referenceStoreName ?: "Referência"
                val date = comparison.referenceDateEpochMs?.let { CidoUiFormatters.formatShortDatePtBr(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull(store, date).joinToString(" · "),
                        Modifier.weight(1f),
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    MoneyText(reference, hideBalances, style = CidoTextStyles.moneyRow)
                }
            }
            PriceVariationBanner(comparison = summary.comparison, masked = hideBalances)
        }
    }
}

@Composable
private fun StoreLeaderboardCard(leaderboard: List<StoreLeaderboardEntry>, hideBalances: Boolean) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    CidoSurfaceCard {
        Text("Ranking de lojas", style = CidoTextStyles.title, color = neutrals.textPrimary)
        Text(
            "Menores preços observados por item equivalente e condição. As vitórias podem ter amostras diferentes; somente a cesta comum compara os mesmos itens em todas as lojas.",
            style = CidoTextStyles.label,
            color = neutrals.textSecondary,
        )
        leaderboard.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(color = neutrals.borderHairline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${index + 1}º ${entry.storeDisplayName}",
                        style = CidoTextStyles.body,
                        color = neutrals.textPrimary,
                    )
                    Text(
                        "${entry.cheapestWinsCount} menor(es) preço(s) · ${entry.productsComparedCount} comparado(s)",
                        style = CidoTextStyles.label,
                        color = if (index == 0) semantics.income else neutrals.textSecondary,
                    )
                }
                entry.sharedBasketTotalCents?.let { basket ->
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Cesta comum", style = CidoTextStyles.label, color = neutrals.textSecondary)
                        MoneyText(basket, hideBalances, style = CidoTextStyles.moneyRow)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductStoreRankingCard(ranking: ProductStoreRanking, hideBalances: Boolean) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    CidoSurfaceCard {
        Text(ranking.displayLabel, style = CidoTextStyles.title, color = neutrals.textPrimary)
        val meta = listOfNotNull(ranking.brandRaw?.takeIf { it.isNotBlank() }, ranking.measureSummary.takeIf { it.isNotBlank() })
        if (meta.isNotEmpty()) {
            Text(meta.joinToString(" · "), style = CidoTextStyles.label, color = neutrals.textSecondary)
        }
        if (ranking.maxSavingsCents > 0L) {
            val pct = ProductPriceHistoryMatcher.formatDeltaPercentPtBr(ranking.maxSavingsBps)
            Text(
                text = if (hideBalances) {
                    "Menor preço observado em ${ranking.cheapestStoreName} (economia oculta)"
                } else {
                    "Menor preço observado em ${ranking.cheapestStoreName} · até ${PtBrNormalizer.formatMoneyCents(ranking.maxSavingsCents)} ($pct)"
                },
                style = CidoTextStyles.label,
                color = semantics.income,
            )
        }
        ranking.stores.forEachIndexed { index, sp ->
            if (index > 0) HorizontalDivider(color = neutrals.borderHairline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(sp.storeDisplayName, style = CidoTextStyles.body, color = neutrals.textPrimary)
                    Text(sp.conditionLabel + if (sp.wasPurchased) " · Comprado" else " · Observado", style = CidoTextStyles.label)
                    Text(
                        "Registrado em ${CidoUiFormatters.formatShortDatePtBr(sp.lastRecordedAtEpochMs)}",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
                MoneyText(
                    amountCents = sp.latestPriceCents,
                    masked = hideBalances,
                    style = CidoTextStyles.moneyRow,
                    color = if (sp.latestPriceCents == ranking.cheapestPriceCents) semantics.income else neutrals.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun PersonalInflationSummaryCard(report: PersonalInflationReport, hideBalances: Boolean) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val color = when {
        report.basketDeltaBps > MarketIntelligenceEngine.STABLE_THRESHOLD_BPS -> semantics.expense
        report.basketDeltaBps < -MarketIntelligenceEngine.STABLE_THRESHOLD_BPS -> semantics.income
        else -> neutrals.textPrimary
    }
    CidoSurfaceCard {
        Text("Radar de Inflação Pessoal", style = CidoTextStyles.title, color = neutrals.textPrimary)
        Text(
            text = if (hideBalances) {
                "Variação da cesta oculta"
            } else {
                "Cesta: ${ProductPriceHistoryMatcher.formatDeltaPercentPtBr(report.basketDeltaBps)}"
            },
            style = CidoTextStyles.moneyHero,
            color = color,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Início da janela", style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(report.basketBaselineCents, hideBalances, style = CidoTextStyles.moneyRow)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Preço mais recente", style = CidoTextStyles.label, color = neutrals.textSecondary)
            MoneyText(report.basketLatestCents, hideBalances, style = CidoTextStyles.moneyRow)
        }
        Text(
            "${report.comparedProductsCount} produto(s) · ${report.topRisers.size} em alta · ${report.topDrops.size} em queda · ${report.stableCount} estável(is)",
            style = CidoTextStyles.label,
            color = neutrals.textSecondary,
        )
    }
}

@Composable
private fun InflationItemCard(item: ProductInflationItem, hideBalances: Boolean, isRise: Boolean) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val accent = if (isRise) semantics.expense else semantics.income
    CidoSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.displayLabel, style = CidoTextStyles.body, color = neutrals.textPrimary)
                val meta = listOfNotNull(
                    item.brandRaw?.takeIf { it.isNotBlank() },
                    item.measureSummary.takeIf { it.isNotBlank() },
                    item.storeName?.takeIf { it.isNotBlank() },
                )
                if (meta.isNotEmpty()) {
                    Text(meta.joinToString(" · "), style = CidoTextStyles.label, color = neutrals.textSecondary)
                }
            }
            Text(
                text = if (hideBalances) "•••%" else ProductPriceHistoryMatcher.formatDeltaPercentPtBr(item.deltaBps),
                style = CidoTextStyles.moneyRow,
                color = accent,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (hideBalances) "R$ •••,•• → R$ •••,••"
                else "${PtBrNormalizer.formatMoneyCents(item.baselinePriceCents)} → ${PtBrNormalizer.formatMoneyCents(item.latestPriceCents)}",
                style = CidoTextStyles.label,
                color = neutrals.textSecondary,
            )
            Text(
                CidoUiFormatters.formatShortDatePtBr(item.latestRecordedAtEpochMs),
                style = CidoTextStyles.label,
                color = neutrals.textSecondary,
            )
        }
    }
}
