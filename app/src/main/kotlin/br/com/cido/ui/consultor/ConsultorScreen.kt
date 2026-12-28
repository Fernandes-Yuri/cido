package br.com.cido.ui.consultor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.core.content.ContextCompat
import br.com.cido.assistant.ByokKeyStore
import br.com.cido.assistant.ByokOutcome
import br.com.cido.assistant.GeminiByokClient
import br.com.cido.assistant.LocalVoiceController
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
import br.com.cido.core.domain.assistant.AssistantMutationCommandParser
import br.com.cido.core.domain.assistant.AssistantMutationCoordinator
import br.com.cido.core.domain.assistant.AssistantReply
import br.com.cido.core.domain.assistant.AssistantTxRef
import br.com.cido.core.domain.assistant.LocalFinancialAssistant
import br.com.cido.core.domain.assistant.OutboundConsentState
import br.com.cido.core.domain.assistant.PendingAssistantMutation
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.core.domain.tax.IrpfTaxTable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import br.com.cido.ui.state.ConsultorViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConsultorScreen(
    viewModel: ConsultorViewModel,
    yearMonth: String,
    hideBalances: Boolean,
    defaultPriceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    assistantResetSignal: Int = 0,
    initialMarket: MarketSubTab? = null,
) {
    val transactions by remember(viewModel, yearMonth) {
        viewModel.observeSixMonthChartTransactions(yearMonth)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val accounts by viewModel.allAccounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val categories by viewModel.categories.collectAsStateWithLifecycle(initialValue = emptyList())
    val goals by viewModel.goals.collectAsStateWithLifecycle(initialValue = emptyList())
    val budgets by remember(viewModel, yearMonth) {
        viewModel.observeBudgets(yearMonth)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val recurringOccurrences by viewModel.recurringOccurrences.collectAsStateWithLifecycle(initialValue = emptyList())
    val installmentEntries by viewModel.installmentEntries.collectAsStateWithLifecycle(initialValue = emptyList())
    val openDuplicates by viewModel.openDuplicates.collectAsStateWithLifecycle(initialValue = emptyList())
    val pendingRecurringCents = remember(recurringOccurrences, yearMonth) {
        recurringOccurrences
            .filter { it.yearMonth == yearMonth && it.status == "PENDING" && it.reconciledTransactionId == null }
            .sumOf { it.expectedAmountCents }
    }
    val pendingInstallmentsCents = remember(installmentEntries, yearMonth) {
        installmentEntries
            .filter { it.invoiceYearMonth == yearMonth && it.status == "OPEN" && it.reconciledTransactionId == null }
            .sumOf { it.amountCents }
    }
    val openDuplicatesCount = openDuplicates.size
    val refreshKey = transactions.size + budgets.size
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val voiceController = remember(context) { LocalVoiceController(context) }
    val geminiClient = remember { GeminiByokClient() }
    val mutationCoordinator = remember { AssistantMutationCoordinator() }
    var isListeningVoice by remember { mutableStateOf(false) }
    val voiceLifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(voiceController, voiceLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                voiceController.release()
                isListeningVoice = false
            }
        }
        voiceLifecycle.addObserver(observer)
        onDispose {
            voiceLifecycle.removeObserver(observer)
            voiceController.release()
        }
    }
    LaunchedEffect(hideBalances) {
        if (hideBalances) voiceController.stopSpeaking()
    }
    var isAssistantBusy by remember { mutableStateOf(false) }
    var pendingMutation by remember { mutableStateOf<PendingAssistantMutation?>(null) }
    var snapshot by remember { mutableStateOf<FinancialSnapshot?>(null) }
    var insights by remember { mutableStateOf<List<InsightCard>>(emptyList()) }
    var selectedIntent by remember { mutableStateOf<LocalQueryIntent>(LocalQueryIntent.MonthBalance) }
    var showPriceHistory by rememberSaveable { mutableStateOf(initialMarket != null) }
    var showIrpf by rememberSaveable { mutableStateOf(false) }
    var showAssistantChat by rememberSaveable { mutableStateOf(false) }
    var assistantContext by remember { mutableStateOf(AssistantConversationContext()) }
    var assistantMessages by remember { mutableStateOf<List<AssistantChatMessage>>(emptyList()) }
    var assistantInput by remember { mutableStateOf("") }
    var selectedTaxYear by rememberSaveable(yearMonth) {
        mutableStateOf(
            java.time.YearMonth.parse(yearMonth).year.coerceIn(
                IrpfTaxTable.SUPPORTED_YEARS.first(),
                IrpfTaxTable.SUPPORTED_YEARS.last(),
            ),
        )
    }
    var showExportSheet by remember { mutableStateOf(false) }

    val startDictationNow: () -> Unit = {
        voiceController.startDictation(
            onResult = { spoken ->
                assistantInput = if (assistantInput.isBlank()) spoken else "${assistantInput.trim()} $spoken"
            },
            onError = { err -> viewModel.showMessage(err) },
            onListeningChanged = { listening -> isListeningVoice = listening },
        )
    }
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startDictationNow()
        } else {
            viewModel.showMessage("Permissão de microfone negada. Você pode continuar digitando normalmente.")
        }
    }

    LaunchedEffect(assistantResetSignal) {
        if (assistantResetSignal > 0) {
            voiceController.stopDictation()
            isListeningVoice = false
            mutationCoordinator.clear()
            pendingMutation = null
            assistantContext = assistantContext.cleared()
            assistantMessages = emptyList()
            assistantInput = ""
        }
    }
    var marketSubTab by remember { mutableStateOf(initialMarket ?: MarketSubTab.HISTORY) }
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
        val snap = viewModel.buildFinancialSnapshot(yearMonth, categories, openDuplicatesCount)
        snapshot = snap
        insights = viewModel.ruleEngine.evaluateInsights(snap)
        answer = viewModel.ruleEngine.answerQuery(selectedIntent, snap)
    }

    LaunchedEffect(showPriceHistory, selectedPriceWindow, inflationWindowDays, refreshKey) {
        if (showPriceHistory) {
            val ctx = viewModel.loadPriceHistoryContext()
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
            answer = viewModel.ruleEngine.answerQuery(selectedIntent, snap)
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
            .groupBy { FinancialReportBuilder.competenceYearMonth(it.occurredAtEpochMs, it.zoneOffsetMinutes) }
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

    val baseUniverse = remember(yearMonth, categories, snapshot?.budgets, goals, pendingRecurringCents, pendingInstallmentsCents) {
        AssistantDataUniverse(
            referenceMonth = java.time.YearMonth.parse(yearMonth),
            transactions = emptyList(),
            categories = categories.map { AssistantCategoryRef(it.id, it.name, it.parentId) },
            budgets = snapshot?.budgets.orEmpty(),
            goals = goals.map { AssistantGoalRef(it.id, it.name, it.currentCents, it.targetCents) },
            pendingRecurringCents = pendingRecurringCents,
            pendingInstallmentsCents = pendingInstallmentsCents,
        )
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
        if (showPriceHistory || showAssistantChat || showIrpf) item {
            TextButton({
                showPriceHistory = false
                showAssistantChat = false
                showIrpf = false
            }) { Text("Analisar o mês") }
        } else item {
            Text("Analisar o mês", style = CidoTextStyles.title)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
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
            }
        }

        if (!showPriceHistory && !showIrpf && !showAssistantChat) {
            item { CategoryDonutChart(top, hideBalances) }
            item { MonthlyEvolutionChart(months, hideBalances) }
        }
        if (showAssistantChat) {
            assistantChatItems(
                messages = assistantMessages,
                inputText = assistantInput,
                onInputTextChange = { assistantInput = it },
                onSend = { query ->
                    if (query.isBlank() || isAssistantBusy) return@assistantChatItems
                    assistantInput = ""
                    val userMsg = AssistantChatMessage(
                        id = "u-${System.nanoTime()}",
                        fromUser = true,
                        text = query,
                    )
                    val proposedMutation = AssistantMutationCommandParser.tryParse(query, baseUniverse)
                    if (proposedMutation != null) {
                        mutationCoordinator.stage(proposedMutation)
                        pendingMutation = proposedMutation
                        val botMsg = AssistantChatMessage(
                            id = "a-${System.nanoTime()}",
                            fromUser = false,
                            title = proposedMutation.previewTitle,
                            text = "Nada foi salvo ainda. Confira a prévia abaixo e toque em Confirmar para gravar uma única vez.",
                            footer = "Origem: ${proposedMutation.sourceLabel} · Confirmação obrigatória",
                        )
                        assistantMessages = assistantMessages + userMsg + botMsg
                        return@assistantChatItems
                    }

                    assistantMessages = assistantMessages + userMsg
                    isAssistantBusy = true
                    scope.launch {
                        val queryUniverse = viewModel.buildAssistantUniverseForQuery(
                            rawQuery = query,
                            referenceMonthIso = yearMonth,
                            context = assistantContext,
                            categories = categories,
                            budgets = snapshot?.budgets.orEmpty(),
                            goals = goals,
                            pendingRecurringCents = pendingRecurringCents,
                            pendingInstallmentsCents = pendingInstallmentsCents,
                        )
                        val byokEnabled = ByokKeyStore.isEnabled(context)
                        val byokConsented = ByokKeyStore.hasConsent(context)
                        val byokHasKey = ByokKeyStore.hasKey(context)
                        val botMsg = if (byokEnabled && byokConsented && byokHasKey) {
                            val apiKey = ByokKeyStore.readKey(context)
                            val outcome = geminiClient.askOrFallback(
                                userQuery = query,
                                universe = queryUniverse,
                                context = assistantContext,
                                consent = OutboundConsentState(
                                    integrationEnabled = true,
                                    userConsentedToSendSummaries = true,
                                ),
                                apiKey = apiKey,
                            )
                            when (outcome) {
                                is ByokOutcome.RemoteAnswer -> AssistantChatMessage(
                                    id = "a-${System.nanoTime()}",
                                    fromUser = false,
                                    title = "IA opcional (BYOK)",
                                    text = outcome.text,
                                    footer = "Enviado apenas resumo estruturado autorizado · Sua chave Gemini",
                                )
                                is ByokOutcome.FallbackToLocal -> {
                                    assistantContext = outcome.reply.updatedContext
                                    outcome.reply.toChatMessage(footerOverride = outcome.noticePtBr)
                                }
                            }
                        } else {
                            val reply = LocalFinancialAssistant.respond(query, queryUniverse, assistantContext)
                            assistantContext = reply.updatedContext
                            reply.toChatMessage()
                        }
                        assistantMessages = assistantMessages + botMsg
                        isAssistantBusy = false
                    }
                },
                onClearChat = {
                    voiceController.stopDictation()
                    isListeningVoice = false
                    mutationCoordinator.clear()
                    pendingMutation = null
                    assistantContext = assistantContext.cleared()
                    assistantMessages = emptyList()
                    assistantInput = ""
                },
                hideBalances = hideBalances,
                voiceControls = {
                    OutlinedButton(
                        onClick = {
                            if (isListeningVoice) {
                                voiceController.stopDictation()
                                isListeningVoice = false
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    startDictationNow()
                                } else {
                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        shape = CidoShapes.control,
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) { Text(if (isListeningVoice) "Parar voz" else "Falar") }
                },
                extraFooterCard = pendingMutation?.let { staged ->
                    {
                        CidoSurfaceCard {
                            Text(staged.previewTitle, style = CidoTextStyles.title, color = neutrals.textPrimary)
                            Text(
                                if (hideBalances) PtBrNormalizer.maskMonetaryAmountsInText(staged.previewSummary) else staged.previewSummary,
                                style = CidoTextStyles.body,
                                color = neutrals.textPrimary,
                            )
                            Text(
                                "Origem: ${staged.sourceLabel} · Confirmação única e idempotente",
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                            ) {
                                Button(
                                    onClick = {
                                        val confirmed = mutationCoordinator.confirmOnce(staged.confirmationToken)
                                            ?: return@Button
                                        pendingMutation = null
                                        scope.launch {
                                            when (confirmed) {
                                                is PendingAssistantMutation.CreateTransaction -> {
                                                    viewModel.recordManualTransaction(
                                                        amountCents = confirmed.amountCents,
                                                        direction = confirmed.direction,
                                                        counterpartyRaw = confirmed.counterpartyRaw,
                                                        categoryId = confirmed.categoryId,
                                                        subcategoryId = null,
                                                        notes = "Confirmado via Assistente",
                                                        occurredAtEpochMs = confirmed.occurredAtEpochMs,
                                                    )
                                                }
                                                is PendingAssistantMutation.SetBudget -> {
                                                    viewModel.saveBudget(
                                                        categoryId = confirmed.categoryId,
                                                        yearMonth = confirmed.yearMonth,
                                                        limitCents = confirmed.limitCents,
                                                    )
                                                }
                                                is PendingAssistantMutation.CreateGoal -> {
                                                    viewModel.createGoal(
                                                        name = confirmed.name,
                                                        targetCents = confirmed.targetCents,
                                                    )
                                                }
                                            }
                                            assistantMessages = assistantMessages + AssistantChatMessage(
                                                id = "a-${System.nanoTime()}",
                                                fromUser = false,
                                                title = "Registrado",
                                                text = "Alteração salva após sua confirmação: ${confirmed.previewSummary}",
                                            )
                                        }
                                    },
                                    shape = CidoShapes.control,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = CidoSpacing.minTouchTarget),
                                ) { Text("Confirmar") }
                                OutlinedButton(
                                    onClick = {
                                        mutationCoordinator.cancel(staged.confirmationToken)
                                        pendingMutation = null
                                        assistantMessages = assistantMessages + AssistantChatMessage(
                                            id = "a-${System.nanoTime()}",
                                            fromUser = false,
                                            text = "Ação cancelada. Nada foi salvo.",
                                        )
                                    },
                                    shape = CidoShapes.control,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = CidoSpacing.minTouchTarget),
                                ) { Text("Cancelar") }
                            }
                        }
                    }
                },
                onSpeakMessage = { raw ->
                    voiceController.speak(raw, hideBalances = hideBalances) { err ->
                        viewModel.showMessage(err)
                    }
                },
            )
        } else if (showIrpf) {
            irpfItems(
                taxYear = selectedTaxYear,
                onSelectTaxYear = { selectedTaxYear = it },
                appState = viewModel,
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
            buildReport = viewModel::buildFinancialReport,
            yearMonthIso = yearMonth,
            onMessage = viewModel::showMessage,
            onDismiss = { showExportSheet = false },
        )
    }
}

private fun AssistantReply.toChatMessage(footerOverride: String? = null): AssistantChatMessage = when (this) {
    is AssistantReply.Answer -> AssistantChatMessage(
        id = "a-${System.nanoTime()}",
        fromUser = false,
        title = title,
        headlineCents = headlineCents,
        text = message,
        suggestions = suggestions,
        footer = footerOverride ?: footer,
    )
    is AssistantReply.ClarificationNeeded -> AssistantChatMessage(
        id = "a-${System.nanoTime()}",
        fromUser = false,
        title = "Preciso confirmar",
        text = message,
        suggestions = options,
        footer = footerOverride,
    )
    is AssistantReply.MissingData -> AssistantChatMessage(
        id = "a-${System.nanoTime()}",
        fromUser = false,
        text = message,
        suggestions = suggestions,
        footer = footerOverride,
    )
    is AssistantReply.OutOfScope -> AssistantChatMessage(
        id = "a-${System.nanoTime()}",
        fromUser = false,
        text = message,
        suggestions = suggestions,
        footer = footerOverride,
    )
}
