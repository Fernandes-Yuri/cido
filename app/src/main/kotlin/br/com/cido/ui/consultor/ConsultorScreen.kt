package br.com.cido.ui.consultor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TextButton
import br.com.cido.core.designsystem.components.CidoSurfaceCard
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
import br.com.cido.core.designsystem.components.CategoryDonutChart
import br.com.cido.core.designsystem.components.MonthlyEvolutionChart
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.domain.model.AdaptiveMetrics
import br.com.cido.core.domain.model.CategoryTotal
import br.com.cido.core.domain.model.MonthTotals
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.components.PriceVariationBanner
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.FinancialSnapshot
import br.com.cido.core.domain.model.InsightCard
import br.com.cido.core.domain.model.InsightSeverity
import br.com.cido.core.domain.model.LocalQueryIntent
import br.com.cido.core.domain.model.QueryAnswer
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.core.domain.price.ProductPriceHistoryMatcher
import br.com.cido.core.domain.price.ProductPriceSummary
import br.com.cido.ui.state.CidoAppState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConsultorScreen(
    transactions: List<TransactionEntity>,
    appState: CidoAppState,
    yearMonth: String,
    hideBalances: Boolean,
    defaultPriceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    categories: List<CategoryEntity>,
    openDuplicatesCount: Int,
    refreshKey: Int,
) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    var snapshot by remember { mutableStateOf<FinancialSnapshot?>(null) }
    var insights by remember { mutableStateOf<List<InsightCard>>(emptyList()) }
    var selectedIntent by remember { mutableStateOf<LocalQueryIntent>(LocalQueryIntent.MonthBalance) }
    var showPriceHistory by remember { mutableStateOf(false) }
    var selectedPriceWindow by remember(defaultPriceWindow) { mutableStateOf(defaultPriceWindow) }
    var priceSummaries by remember { mutableStateOf<List<ProductPriceSummary>>(emptyList()) }
    var answer by remember { mutableStateOf<QueryAnswer?>(null) }

    LaunchedEffect(yearMonth, categories, openDuplicatesCount, refreshKey, transactions) {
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
        modifier = Modifier.testTag("consultor-list")
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                Text("Consultor Local", style = CidoTextStyles.headline, color = neutrals.textPrimary)
                Text(
                    "Análises de ${PtBrNormalizer.formatYearMonthPtBr(yearMonth)} calculadas 100% offline no seu aparelho.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        }


        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            ) {
                quickQueries.forEach { (label, intent) ->
                    FilterChip(
                        shape = CircleShape,
                        selected = !showPriceHistory && selectedIntent == intent,
                        onClick = {
                            showPriceHistory = false
                            selectedIntent = intent
                        },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                        shape = CircleShape,
                    selected = showPriceHistory,
                    onClick = { showPriceHistory = true },
                    label = { Text("Histórico de preços") },
                )
            }
        }

        if (!showPriceHistory) {
            item { CategoryDonutChart(top, hideBalances) }
            item { MonthlyEvolutionChart(months, hideBalances) }
        }
        if (showPriceHistory) {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    PriceComparisonWindow.entries.forEach { window ->
                        FilterChip(
                        shape = CircleShape,
                            selected = selectedPriceWindow == window,
                            onClick = { selectedPriceWindow = window },
                            label = { Text(window.labelPtBr) },
                        )
                    }
                }
            }
            if (priceSummaries.isEmpty()) {
                item {
                    CidoSurfaceCard {
                        Text(
                            text = "Nenhum item de compra finalizado ainda. Use o scanner de etiquetas para montar seu histórico local.",
                            style = CidoTextStyles.body,
                            color = neutrals.textSecondary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                items(priceSummaries, key = { it.canonicalProductKey + it.latestRecordedAtEpochMs }) { summary ->
                    CidoSurfaceCard {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(summary.displayLabel, style = CidoTextStyles.title, color = neutrals.textPrimary)
                                    val subParts = buildList {
                                        summary.brandRaw?.takeIf { it.isNotBlank() }?.let { add(it) }
                                        if (summary.measureSummary.isNotBlank()) add(summary.measureSummary)
                                        summary.storeName?.takeIf { it.isNotBlank() }?.let { add(it) }
                                    }
                                    if (subParts.isNotEmpty()) {
                                        Text(
                                            text = subParts.joinToString(" · "),
                                            style = CidoTextStyles.label,
                                            color = neutrals.textSecondary,
                                        )
                                    }
                                }
                                MoneyText(
                                    amountCents = summary.latestPriceCents,
                                    masked = hideBalances,
                                    style = CidoTextStyles.moneyRow,
                                    color = neutrals.textPrimary,
                                )
                            }
                            val comparison = summary.comparison
                            comparison.referencePriceCents?.let { reference ->
                                val store = comparison.referenceStoreName ?: "Referência"
                                val date = comparison.referenceDateEpochMs?.let { CidoAppState.formatShortDatePtBr(it) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(listOfNotNull(store, date).joinToString(" · "), Modifier.weight(1f),
                                        style = CidoTextStyles.label, color = neutrals.textSecondary)
                                    MoneyText(reference, hideBalances, style = CidoTextStyles.moneyRow)
                                }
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
                    CidoSurfaceCard {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        ) {
                            Text(current.title, style = CidoTextStyles.title, color = neutrals.textPrimary)
                            current.headlineValueCents?.let { value ->
                                MoneyText(
                                    amountCents = value,
                                    masked = hideBalances,
                                    style = CidoTextStyles.moneyHero,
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
                            Text(renderedBody, style = CidoTextStyles.body, color = neutrals.textPrimary)
                            Text(renderedFooter, style = CidoTextStyles.label, color = neutrals.textSecondary)
                        }
                    }
                }
            }
        }

        item {
            Text("Insights do período", style = CidoTextStyles.title, color = neutrals.textPrimary)
        }

        items(insights, key = { it.id }) { card ->
            val (container, accent) = when (card.severity) {
                InsightSeverity.ALERT -> semantics.expenseContainer to semantics.expense
                InsightSeverity.WARNING -> semantics.warningContainer to semantics.warning
                InsightSeverity.POSITIVE -> semantics.incomeContainer to semantics.income
                InsightSeverity.INFO -> semantics.neutralInfoContainer to semantics.neutralInfo
            }
            var expanded by remember(card.id) { mutableStateOf(false) }
            CidoSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.width(4.dp).height(28.dp).background(accent, CircleShape))
                    Text(card.title, style = CidoTextStyles.title)
                }
                Text(if (hideBalances) PtBrNormalizer.maskMonetaryAmountsInText(card.message) else card.message,
                    style = CidoTextStyles.body)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Ocultar explicação" else "Por quê?")
                }
                if (expanded) {
                    val reason = when {
                        card.id.startsWith("insight_duplicates") -> "Há pares de lançamentos semelhantes ainda sem decisão."
                        card.id.startsWith("insight_review") -> "Os lançamentos pendentes precisam da sua confirmação."
                        card.id.startsWith("insight_budget") -> "O cálculo compara o gasto confirmado da categoria com o limite definido no mês."
                        card.id.startsWith("insight_projection") -> "A projeção usa a média diária das despesas e a duração do mês."
                        card.id.startsWith("insight_surge") -> "O gasto da categoria foi comparado com o mês anterior."
                        else -> "O cálculo usa os lançamentos confirmados do período selecionado."
                    }
                    Surface(shape = CidoShapes.card, color = container) {
                        Text(reason, Modifier.padding(12.dp), style = CidoTextStyles.body, color = neutrals.textPrimary)
                    }
                }
            }
        }
    }
}
