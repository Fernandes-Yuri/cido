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
import br.com.cido.core.domain.assistant.AssistantCategoryRef
import br.com.cido.core.domain.assistant.AssistantConversationContext
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.AssistantGoalRef
import br.com.cido.core.domain.assistant.AssistantReply
import br.com.cido.core.domain.assistant.AssistantTxRef
import br.com.cido.core.domain.assistant.LocalFinancialAssistant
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
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.GoalEntity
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
import br.com.cido.core.domain.price.MarketIntelligenceEngine
import br.com.cido.core.domain.price.PersonalInflationReport
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.core.domain.price.ProductPriceHistoryMatcher
import br.com.cido.core.domain.price.ProductPriceSummary
import br.com.cido.core.domain.price.ProductStoreRanking
import br.com.cido.core.domain.price.StoreLeaderboardEntry
import br.com.cido.ui.state.CidoAppState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConsultorScreen(
    transactions: List<TransactionEntity>,
    appState: CidoAppState,
    yearMonth: String,
    hideBalances: Boolean,
    defaultPriceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    accounts: List<AccountEntity> = emptyList(),
    categories: List<CategoryEntity>,
    goals: List<GoalEntity> = emptyList(),
    pendingRecurringCents: Long = 0L,
    pendingInstallmentsCents: Long = 0L,
    openDuplicatesCount: Int,
    refreshKey: Int,
    assistantResetSignal: Int = 0,
) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    var snapshot by remember { mutableStateOf<FinancialSnapshot?>(null) }
    var insights by remember { mutableStateOf<List<InsightCard>>(emptyList()) }
    var selectedIntent by remember { mutableStateOf<LocalQueryIntent>(LocalQueryIntent.MonthBalance) }
    var showPriceHistory by remember { mutableStateOf(false) }
    var showIrpf by remember { mutableStateOf(false) }
    var showAssistantChat by remember { mutableStateOf(false) }
    var assistantContext by remember { mutableStateOf(AssistantConversationContext()) }
    var assistantMessages by remember { mutableStateOf<List<AssistantChatMessage>>(emptyList()) }
    var assistantInput by remember { mutableStateOf("") }
    var selectedTaxYear by remember(yearMonth) { mutableStateOf(java.time.YearMonth.parse(yearMonth).year) }
    var showExportSheet by remember { mutableStateOf(false) }

    LaunchedEffect(assistantResetSignal) {
        if (assistantResetSignal > 0) {
            assistantContext = assistantContext.cleared()
            assistantMessages = emptyList()
            assistantInput = ""
        }
    }
    var marketSubTab by remember { mutableStateOf(MarketSubTab.HISTORY) }
    var marketQuery by remember { mutableStateOf("") }
    var inflationWindowDays by remember { mutableStateOf<Long?>(90L) }
    var selectedPriceWindow by remember(defaultPriceWindow) { mutableStateOf(defaultPriceWindow) }
    var priceSummaries by remember { mutableStateOf<List<ProductPriceSummary>>(emptyList()) }
    var storeRankings by remember { mutableStateOf<List<ProductStoreRanking>>(emptyList()) }
    var leaderboard by remember { mutableStateOf<List<StoreLeaderboardEntry>>(emptyList()) }
    var inflationReport by remember {
        mutableStateOf(PersonalInflationReport(90L, 0, 0L, 0L, 0L, 0L, emptyList(), emptyList(), 0))
    }
    var answer by remember { mutableStateOf<QueryAnswer?>(null) }

    LaunchedEffect(yearMonth, categories, openDuplicatesCount, refreshKey, transactions) {
        val snap = appState.buildFinancialSnapshot(yearMonth, categories, openDuplicatesCount)
        snapshot = snap
        insights = appState.ruleEngine.evaluateInsights(snap)
        answer = appState.ruleEngine.answerQuery(selectedIntent, snap)
    }

    LaunchedEffect(showPriceHistory, selectedPriceWindow, inflationWindowDays, refreshKey) {
        if (showPriceHistory) {
            val ctx = appState.loadPriceHistoryContext()
            priceSummaries = ProductPriceHistoryMatcher.buildRecentSummaries(
                history = ctx.history,
                window = selectedPriceWindow,
                aliases = ctx.aliases,
                knownUserBrands = ctx.knownUserBrands,
            )
            val rankings = MarketIntelligenceEngine.compareStoresByProduct(
                history = ctx.history,
                aliases = ctx.aliases,
                knownUserBrands = ctx.knownUserBrands,
            )
            storeRankings = rankings
            leaderboard = MarketIntelligenceEngine.buildStoreLeaderboard(rankings)
            inflationReport = MarketIntelligenceEngine.computePersonalInflationRadar(
                history = ctx.history,
                aliases = ctx.aliases,
                windowDays = inflationWindowDays,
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
                        selected = !showPriceHistory && !showIrpf && !showAssistantChat && selectedIntent == intent,
                        onClick = {
                            showPriceHistory = false
                            showIrpf = false
                            showAssistantChat = false
                            selectedIntent = intent
                        },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                    shape = CircleShape,
                    selected = showAssistantChat,
                    onClick = {
                        showAssistantChat = true
                        showPriceHistory = false
                        showIrpf = false
                    },
                    label = { Text("Conversar") },
                )
                FilterChip(
                        shape = CircleShape,
                    selected = showPriceHistory,
                    onClick = {
                        showPriceHistory = true
                        showIrpf = false
                        showAssistantChat = false
                    },
                    label = { Text("Histórico de preços") },
                )
                FilterChip(
                    shape = CircleShape,
                    selected = showIrpf,
                    onClick = {
                        showIrpf = true
                        showPriceHistory = false
                        showAssistantChat = false
                    },
                    label = { Text("IRPF & Deduções") },
                )
                FilterChip(
                    shape = CircleShape,
                    selected = false,
                    onClick = { showExportSheet = true },
                    label = { Text("Relatórios PDF/CSV") },
                )
            }
        }

        if (!showPriceHistory && !showIrpf && !showAssistantChat) {
            item { CategoryDonutChart(top, hideBalances) }
            item { MonthlyEvolutionChart(months, hideBalances) }
        }
        if (showAssistantChat) {
            val universe = AssistantDataUniverse(
                referenceMonth = java.time.YearMonth.parse(yearMonth),
                transactions = transactions.map { tx ->
                    AssistantTxRef(
                        id = tx.id,
                        amountCents = tx.amountCents,
                        direction = runCatching { TransactionDirection.valueOf(tx.direction) }.getOrDefault(TransactionDirection.EXPENSE),
                        status = runCatching { TransactionStatus.valueOf(tx.status) }.getOrDefault(TransactionStatus.CONFIRMED),
                        occurredAtEpochMs = tx.occurredAtEpochMs,
                        zoneOffsetMinutes = tx.zoneOffsetMinutes,
                        categoryId = tx.categoryId,
                        subcategoryId = tx.subcategoryId,
                        counterpartyRaw = tx.counterpartyRaw,
                        counterpartyNorm = tx.counterpartyNorm,
                        taxDeductibleKind = tx.taxDeductibleKind,
                    )
                },
                categories = categories.map { AssistantCategoryRef(it.id, it.name, it.parentId) },
                budgets = snapshot?.budgets.orEmpty(),
                goals = goals.map { AssistantGoalRef(it.id, it.name, it.currentCents, it.targetCents) },
                pendingRecurringCents = pendingRecurringCents,
                pendingInstallmentsCents = pendingInstallmentsCents,
            )
            assistantChatItems(
                messages = assistantMessages,
                inputText = assistantInput,
                onInputTextChange = { assistantInput = it },
                onSend = { query ->
                    if (query.isBlank()) return@assistantChatItems
                    val reply = LocalFinancialAssistant.respond(query, universe, assistantContext)
                    assistantContext = reply.updatedContext
                    assistantInput = ""
                    val userMsg = AssistantChatMessage(
                        id = "u-${System.nanoTime()}",
                        fromUser = true,
                        text = query,
                    )
                    val botMsg = when (reply) {
                        is AssistantReply.Answer -> AssistantChatMessage(
                            id = "a-${System.nanoTime()}",
                            fromUser = false,
                            title = reply.title,
                            headlineCents = reply.headlineCents,
                            text = reply.message,
                            suggestions = reply.suggestions,
                            footer = reply.footer,
                        )
                        is AssistantReply.ClarificationNeeded -> AssistantChatMessage(
                            id = "a-${System.nanoTime()}",
                            fromUser = false,
                            title = "Preciso confirmar",
                            text = reply.message,
                            suggestions = reply.options,
                        )
                        is AssistantReply.MissingData -> AssistantChatMessage(
                            id = "a-${System.nanoTime()}",
                            fromUser = false,
                            text = reply.message,
                            suggestions = reply.suggestions,
                        )
                        is AssistantReply.OutOfScope -> AssistantChatMessage(
                            id = "a-${System.nanoTime()}",
                            fromUser = false,
                            text = reply.message,
                            suggestions = reply.suggestions,
                        )
                    }
                    assistantMessages = assistantMessages + userMsg + botMsg
                },
                onClearChat = {
                    assistantContext = assistantContext.cleared()
                    assistantMessages = emptyList()
                    assistantInput = ""
                },
                hideBalances = hideBalances,
            )
        } else if (showIrpf) {
            irpfItems(
                taxYear = selectedTaxYear,
                onSelectTaxYear = { selectedTaxYear = it },
                appState = appState,
                transactions = transactions,
                categories = categories,
                accounts = accounts,
                hideBalances = hideBalances,
            )
        } else if (showPriceHistory) {
            marketIntelligenceItems(
                subTab = marketSubTab,
                onSelectSubTab = { marketSubTab = it },
                searchQuery = marketQuery,
                onSearchQueryChange = { marketQuery = it },
                selectedPriceWindow = selectedPriceWindow,
                onSelectPriceWindow = { selectedPriceWindow = it },
                inflationWindowDays = inflationWindowDays,
                onSelectInflationWindow = { inflationWindowDays = it },
                priceSummaries = priceSummaries,
                storeRankings = storeRankings,
                leaderboard = leaderboard,
                inflationReport = inflationReport,
                hideBalances = hideBalances,
            )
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

    if (showExportSheet) {
        ExportReportSheet(
            yearMonthIso = yearMonth,
            transactions = transactions,
            categories = categories,
            accounts = accounts,
            onMessage = appState::showMessage,
            onDismiss = { showExportSheet = false },
        )
    }
}
