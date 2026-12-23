package br.com.jotta.ui.consultor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import br.com.jotta.core.designsystem.components.OfflineCharts
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.domain.model.AdaptiveMetrics
import br.com.jotta.core.domain.model.CategoryTotal
import br.com.jotta.core.domain.model.MonthTotals
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.designsystem.components.MoneyText
import br.com.jotta.core.designsystem.components.PriceVariationBanner
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.InsightCard
import br.com.jotta.core.domain.model.InsightSeverity
import br.com.jotta.core.domain.model.LocalQueryIntent
import br.com.jotta.core.domain.model.QueryAnswer
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.core.domain.price.PriceComparisonWindow
import br.com.jotta.core.domain.price.ProductPriceHistoryMatcher
import br.com.jotta.core.domain.price.ProductPriceSummary
import br.com.jotta.ui.state.JotaAppState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConsultorScreen(
    transactions: List<TransactionEntity>,
    appState: JotaAppState,
    yearMonth: String,
    hideBalances: Boolean,
    defaultPriceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    categories: List<CategoryEntity>,
    openDuplicatesCount: Int,
    refreshKey: Int,
) {
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    var snapshot by remember { mutableStateOf<FinancialSnapshot?>(null) }
    var insights by remember { mutableStateOf<List<InsightCard>>(emptyList()) }
    var selectedIntent by remember { mutableStateOf<LocalQueryIntent>(LocalQueryIntent.MonthBalance) }
    var showPriceHistory by remember { mutableStateOf(false) }
    var selectedPriceWindow by remember(defaultPriceWindow) { mutableStateOf(defaultPriceWindow) }
    var priceSummaries by remember { mutableStateOf<List<ProductPriceSummary>>(emptyList()) }
    var answer by remember { mutableStateOf<QueryAnswer?>(null) }

    LaunchedEffect(yearMonth, categories, openDuplicatesCount, refreshKey) {
        val snap = appState.buildFinancialSnapshot(yearMonth, categories, openDuplicatesCount)
        snapshot = snap
        insights = appState.ruleEngine.evaluateInsights(snap)
        answer = appState.ruleEngine.answerQuery(selectedIntent, snap)
    }

    LaunchedEffect(showPriceHistory, selectedPriceWindow, refreshKey) {
        if (showPriceHistory) {
            val ctx = appState.loadPriceHistoryContext()
            priceSummaries = ProductPriceHistoryMatcher.buildRecentSummaries(
                history = ctx.history,
                window = selectedPriceWindow,
                aliases = ctx.aliases,
                knownUserBrands = ctx.knownUserBrands,
            )
        }
    }

    LaunchedEffect(selectedIntent, snapshot) {
        snapshot?.let { snap ->
            answer = appState.ruleEngine.answerQuery(selectedIntent, snap)
        }
    }

    val quickQueries: List<Pair<String, LocalQueryIntent>> = remember {
        listOf(
            "Saldo do mês" to LocalQueryIntent.MonthBalance,
            "Maiores gastos" to LocalQueryIntent.TopExpenseCategories(limit = 3),
            "Limites" to LocalQueryIntent.BudgetStatus(),
            "vs. Mês anterior" to LocalQueryIntent.CompareWithPreviousMonth,
            "Duplicatas" to LocalQueryIntent.OpenDuplicatesSummary,
        )
    }

    val (top, months) = remember(yearMonth, transactions, categories) {
        val end = java.time.YearMonth.parse(yearMonth)
        val grouped = transactions.filter { it.status == TransactionStatus.CONFIRMED.name }
            .groupBy { AdaptiveMetrics.monthOf(it.occurredAtEpochMs) }
        val topCategories = grouped[end].orEmpty()
            .filter { it.direction == TransactionDirection.EXPENSE.name && it.amountCents > 0 }
            .groupBy { it.categoryId }
            .mapNotNull { (id, rows) ->
                val name = categories.find { it.id == id }?.name ?: return@mapNotNull null
                CategoryTotal(name, rows.sumOf { it.amountCents })
            }
        topCategories to (5L downTo 0L).map { offset ->
            val key = end.minusMonths(offset)
            val rows = grouped[key].orEmpty()
            MonthTotals(
                key,
                rows.filter { it.direction == TransactionDirection.INCOME.name }.sumOf { it.amountCents },
                rows.filter { it.direction == TransactionDirection.EXPENSE.name }.sumOf { it.amountCents },
            )
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(JotaSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs)) {
                Text("Consultor Local", style = JotaTextStyles.headline, color = neutrals.textPrimary)
                Text(
                    "Análises de ${PtBrNormalizer.formatYearMonthPtBr(yearMonth)} calculadas 100% offline no seu aparelho.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        }

        if (!hideBalances && (AdaptiveMetrics.hasCategories(top) || AdaptiveMetrics.hasEvolution(months))) {
            item { OfflineCharts(top, months, hideBalances) }
        }

        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
            ) {
                quickQueries.forEach { (label, intent) ->
                    FilterChip(
                        selected = !showPriceHistory && selectedIntent == intent,
                        onClick = {
                            showPriceHistory = false
                            selectedIntent = intent
                        },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                    selected = showPriceHistory,
                    onClick = { showPriceHistory = true },
                    label = { Text("Histórico de preços") },
                )
            }
        }

        if (showPriceHistory) {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    PriceComparisonWindow.entries.forEach { window ->
                        FilterChip(
                            selected = selectedPriceWindow == window,
                            onClick = { selectedPriceWindow = window },
                            label = { Text(window.labelPtBr) },
                        )
                    }
                }
            }
            if (priceSummaries.isEmpty()) {
                item {
                    Surface(
                        shape = JotaShapes.card,
                        color = neutrals.bgSurface,
                        border = BorderStroke(1.dp, neutrals.borderHairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Nenhum item de compra finalizado ainda. Use o scanner de etiquetas para montar seu histórico local.",
                            style = JotaTextStyles.body,
                            color = neutrals.textSecondary,
                            modifier = Modifier.padding(JotaSpacing.lg),
                        )
                    }
                }
            } else {
                items(priceSummaries, key = { it.canonicalProductKey + it.latestRecordedAtEpochMs }) { summary ->
                    Surface(
                        shape = JotaShapes.card,
                        color = neutrals.bgSurface,
                        border = BorderStroke(1.dp, neutrals.borderHairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(JotaSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(summary.displayLabel, style = JotaTextStyles.title, color = neutrals.textPrimary)
                                    val subParts = buildList {
                                        summary.brandRaw?.takeIf { it.isNotBlank() }?.let { add(it) }
                                        if (summary.measureSummary.isNotBlank()) add(summary.measureSummary)
                                        summary.storeName?.takeIf { it.isNotBlank() }?.let { add(it) }
                                    }
                                    if (subParts.isNotEmpty()) {
                                        Text(
                                            text = subParts.joinToString(" · "),
                                            style = JotaTextStyles.label,
                                            color = neutrals.textSecondary,
                                        )
                                    }
                                }
                                MoneyText(
                                    amountCents = summary.latestPriceCents,
                                    masked = hideBalances,
                                    style = JotaTextStyles.moneyRow,
                                    color = neutrals.textPrimary,
                                )
                            }
                            PriceVariationBanner(
                                comparison = summary.comparison,
                                masked = hideBalances,
                            )
                        }
                    }
                }
            }
        } else {
            answer?.let { current ->
                item {
                    Surface(
                        shape = JotaShapes.card,
                        color = neutrals.bgSurface,
                        border = BorderStroke(1.dp, neutrals.borderHairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(JotaSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        ) {
                            Text(current.title, style = JotaTextStyles.title, color = neutrals.textPrimary)
                            current.headlineValueCents?.let { value ->
                                MoneyText(
                                    amountCents = value,
                                    masked = hideBalances,
                                    style = JotaTextStyles.moneyHero,
                                    color = if (value >= 0L) neutrals.textPrimary else semantics.expense,
                                )
                            }
                            val renderedBody = if (hideBalances) {
                                PtBrNormalizer.maskMonetaryAmountsInText(current.bodyText)
                            } else {
                                current.bodyText
                            }
                            val renderedFooter = if (hideBalances) {
                                PtBrNormalizer.maskMonetaryAmountsInText(current.footerNote)
                            } else {
                                current.footerNote
                            }
                            Text(renderedBody, style = JotaTextStyles.body, color = neutrals.textPrimary)
                            Text(renderedFooter, style = JotaTextStyles.label, color = neutrals.textSecondary)
                        }
                    }
                }
            }
        }

        item {
            Text("Insights do período", style = JotaTextStyles.title, color = neutrals.textPrimary)
        }

        items(insights, key = { it.id }) { card ->
            val (container, accent) = when (card.severity) {
                InsightSeverity.ALERT -> semantics.expenseContainer to semantics.expense
                InsightSeverity.WARNING -> semantics.warningContainer to semantics.warning
                InsightSeverity.POSITIVE -> semantics.incomeContainer to semantics.income
                InsightSeverity.INFO -> semantics.neutralInfoContainer to semantics.neutralInfo
            }
            Surface(
                shape = JotaShapes.card,
                color = container,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(JotaSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    val renderedMessage = if (hideBalances) {
                        PtBrNormalizer.maskMonetaryAmountsInText(card.message)
                    } else {
                        card.message
                    }
                    Text(card.title, style = JotaTextStyles.title, color = accent)
                    Text(renderedMessage, style = JotaTextStyles.body, color = neutrals.textPrimary)
                }
            }
        }
    }
}
