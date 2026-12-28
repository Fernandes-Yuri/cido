package br.com.cido.ui.resumo

import br.com.cido.core.domain.model.*
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.ui.contas.AccountsCardsSheet
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.InstallmentPlanEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.domain.card.InstallmentEntryStatus
import br.com.cido.core.domain.recurring.OccurrenceStatus
import br.com.cido.core.domain.recurring.PendingObligation
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.core.domain.recurring.RecurringEngine
import br.com.cido.ui.cartoes.InvoicesOverviewSection
import br.com.cido.ui.recorrencias.FreeBalanceCard
import br.com.cido.ui.recorrencias.RecurringBillsSection
import br.com.cido.core.designsystem.components.BudgetProgressBar
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.CategoryKind
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.ResumoViewModel
import java.time.YearMonth
import br.com.cido.core.domain.model.AdaptiveMetrics
import br.com.cido.core.domain.model.MonthTotals
import br.com.cido.core.designsystem.components.MetricGrid

@Composable
fun ResumoScreen(
    profile: LocalProfileEntity,
    onManual: () -> Unit,
    onScan: () -> Unit,
    onImport: () -> Unit,
    onReview: () -> Unit,
    viewModel: ResumoViewModel,
    yearMonth: String,
    hideBalances: Boolean,
    flagSecureEnabled: Boolean,
    onNewInstallment: () -> Unit = {},
    onNewRecurringBill: () -> Unit = {},
    onEditRecurringBill: (RecurringBillEntity) -> Unit = {},
    onContinueShoppingList: () -> Unit = {},
    onReviewShoppingList: () -> Unit = {},
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToggleHideBalances: () -> Unit,
    onOpenDuplicates: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val accounts by viewModel.allAccounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val categories by viewModel.categories.collectAsStateWithLifecycle(initialValue = emptyList())
    val transactions by remember(viewModel, yearMonth) {
        viewModel.observeMonthWindowTransactions(yearMonth)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val budgets by remember(viewModel, yearMonth) {
        viewModel.observeBudgets(yearMonth)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val goals by viewModel.goals.collectAsStateWithLifecycle(initialValue = emptyList())
    val installmentPlans by viewModel.installmentPlans.collectAsStateWithLifecycle(initialValue = emptyList())
    val installmentEntries by viewModel.installmentEntries.collectAsStateWithLifecycle(initialValue = emptyList())
    val recurringBills by viewModel.recurringBills.collectAsStateWithLifecycle(initialValue = emptyList())
    val recurringOccurrences by viewModel.recurringOccurrences.collectAsStateWithLifecycle(initialValue = emptyList())
    val openDuplicates by viewModel.openDuplicates.collectAsStateWithLifecycle(initialValue = emptyList())
    val openDuplicatesCount = openDuplicates.size
    val openShoppingSession by viewModel.openShoppingSession.collectAsStateWithLifecycle(initialValue = null)
    val openShoppingItems by viewModel.openShoppingItems.collectAsStateWithLifecycle(initialValue = emptyList())
    val onMarkInvoicePaid: (String, String?) -> Unit = { accId, txId ->
        scope.launch { viewModel.markInvoicePaid(accId, yearMonth, txId) }
    }
    val onReconcileInstallment: (String, String) -> Unit = { entryId, txId ->
        scope.launch { viewModel.reconcileInstallment(entryId, txId) }
    }
    val onEditFutureInstallments: (String, Long) -> Unit = { planId, cents ->
        scope.launch { viewModel.updateFutureInstallments(planId, cents) }
    }
    val onCancelFutureInstallments: (String) -> Unit = { planId ->
        scope.launch { viewModel.cancelFutureInstallments(planId) }
    }
    val onTogglePauseRecurringBill: (RecurringBillEntity) -> Unit = { bill ->
        val next = if (bill.status == RecurrenceSeriesStatus.PAUSED.name) {
            RecurrenceSeriesStatus.ACTIVE
        } else {
            RecurrenceSeriesStatus.PAUSED
        }
        scope.launch { viewModel.setRecurringBillStatus(bill.id, next) }
    }
    val onEndRecurringBill: (RecurringBillEntity) -> Unit = { bill ->
        scope.launch { viewModel.setRecurringBillStatus(bill.id, RecurrenceSeriesStatus.ENDED) }
    }
    val onPayRecurringOccurrence: (String, String?) -> Unit = { occId, txId ->
        scope.launch { viewModel.markRecurringOccurrencePaid(occId, txId) }
    }
    val onSaveBudget: (String, Long) -> Unit = { catId, limit ->
        scope.launch { viewModel.saveBudget(catId, yearMonth, limit) }
    }
    val onDeleteBudget: (String) -> Unit = { budgetId ->
        scope.launch { viewModel.deleteBudget(budgetId) }
    }
    val onCreateGoal: (String, Long) -> Unit = { name, target ->
        scope.launch { viewModel.createGoal(name, target) }
    }
    val onUpdateGoal: (GoalEntity, String, Long) -> Unit = { goal, name, target ->
        scope.launch { viewModel.updateGoal(goal, name, target) }
    }
    val onDeleteGoal: (String) -> Unit = { goalId ->
        scope.launch { viewModel.deleteGoal(goalId) }
    }
    val onContributeGoal: (GoalEntity, Long) -> Unit = { goal, add ->
        scope.launch { viewModel.contributeToGoal(goal, add) }
    }
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val month = remember(yearMonth) { YearMonth.parse(yearMonth) }
    val monthTxs = remember(transactions, month) {
        transactions.filter {
            it.status != TransactionStatus.MERGED.name &&
                it.status != TransactionStatus.IGNORED.name &&
                FinancialReportBuilder.competenceYearMonth(it.occurredAtEpochMs, it.zoneOffsetMinutes) == month
        }
    }
    val confirmedTxs = remember(monthTxs) { monthTxs.filter { it.status == TransactionStatus.CONFIRMED.name } }
    val totalIncome = remember(confirmedTxs) {
        confirmedTxs.filter { it.direction == TransactionDirection.INCOME.name }.sumOf { it.amountCents }
    }
    val totalExpense = remember(confirmedTxs) {
        confirmedTxs.filter { it.direction == TransactionDirection.EXPENSE.name }.sumOf { it.amountCents }
    }
    val netBalance = totalIncome - totalExpense
    val spentByCategory = remember(confirmedTxs) {
        confirmedTxs.filter { it.direction == TransactionDirection.EXPENSE.name }
            .groupBy { it.categoryId }
            .mapValues { (_, list) -> list.sumOf { it.amountCents } }
    }
    val today = br.com.cido.core.domain.time.SystemClockProvider.today()
    val elapsed = when {
        month == YearMonth.from(today) -> today.dayOfMonth
        month < YearMonth.from(today) -> month.lengthOfMonth()
        else -> 0
    }
    val previousExpense = remember(transactions, month) {
        val prevMonth = month.minusMonths(1)
        transactions.filter {
            it.status == TransactionStatus.CONFIRMED.name &&
                it.direction == TransactionDirection.EXPENSE.name &&
                FinancialReportBuilder.competenceYearMonth(it.occurredAtEpochMs, it.zoneOffsetMinutes) == prevMonth
        }.sumOf { it.amountCents }
    }
    var basket by remember(month) { mutableStateOf<Long?>(null) }
    androidx.compose.runtime.LaunchedEffect(month, transactions, openShoppingSession) {
        val sinceMs = CidoUiFormatters.monthBoundsUtc(month.minusMonths(1)).first - FinancialReportBuilder.MAX_TZ_PADDING_MS
        basket = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            AdaptiveMetrics.basketChange(viewModel.loadPriceHistoryContext(sinceEpochMs = sinceMs).history, month)
        }
    }
    val freeBalance = remember(month, netBalance, recurringOccurrences, installmentEntries) {
        RecurringEngine.computeFreeBalance(
            targetMonth = month,
            currentBalanceCents = netBalance,
            recurringObligations = recurringOccurrences.map { occ ->
                PendingObligation(
                    id = occ.id,
                    yearMonth = YearMonth.parse(occ.yearMonth),
                    amountCents = occ.expectedAmountCents,
                    isPending = occ.status == OccurrenceStatus.PENDING.name,
                    reconciledTransactionId = occ.reconciledTransactionId,
                )
            },
            installmentObligations = installmentEntries.map { entry ->
                PendingObligation(
                    id = entry.id,
                    yearMonth = YearMonth.parse(entry.invoiceYearMonth),
                    amountCents = entry.amountCents,
                    isPending = entry.status == InstallmentEntryStatus.OPEN.name,
                    reconciledTransactionId = entry.reconciledTransactionId,
                )
            },
        )
    }
    val deductibleYearCents by remember(viewModel, month.year) {
        viewModel.observeYearDeductibleTotalCents(month.year)
    }.collectAsStateWithLifecycle(initialValue = 0L)
    val metrics = AdaptiveMetrics.select(
        MonthTotals(month, totalIncome, totalExpense), previousExpense, elapsed,
        spentByCategory.values.maxOrNull() ?: 0L,
        budgets.sumOf { spentByCategory[it.categoryId] ?: 0L }, budgets.sumOf { it.limitCents },
        goals.sumOf { it.currentCents }, goals.sumOf { it.targetCents }, basket,
        freeBalance = null,
        deductibleYearCents = deductibleYearCents,
    )
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val expenseParents = remember(categories) {
        categories.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE.name }
    }

    var showBudgetDialog by remember { mutableStateOf(false) }
    var editingBudget by remember { mutableStateOf<BudgetEntity?>(null) }
    var showGoalDialog by remember { mutableStateOf(false) }
    var contributeTarget by remember { mutableStateOf<GoalEntity?>(null) }
    var editingGoal by remember { mutableStateOf<GoalEntity?>(null) }

    val layout = remember(profile.dashboardLayoutJson) { DashboardLayoutConfig.parse(profile.dashboardLayoutJson) }
    val complete = profile.experienceMode == ExperienceMode.COMPLETE.name
    var organizing by remember { mutableStateOf(false) }
    var managingAccounts by remember { mutableStateOf(false) }
    if (managingAccounts) AccountsCardsSheet(viewModel, accounts) { managingAccounts = false }
    if (organizing) OrganizeDashboard(layout, { organizing = false }) { updated ->
        scope.launch {
            viewModel.updateProfile { it.copy(dashboardLayoutJson = updated.toJson()) }
            organizing = false
        }
    }

    LazyColumn(
        modifier = Modifier.testTag("resumo-list")
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(
            start = CidoSpacing.lg,
            end = CidoSpacing.lg,
            top = CidoSpacing.md,
            bottom = 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item {
            ResumoHeading(profile.displayName, yearMonth, hideBalances, flagSecureEnabled,
                onPreviousMonth, onNextMonth, onToggleHideBalances, { organizing = true })
        }
        item { ResumoHeroCard(netBalance, totalIncome, totalExpense, freeBalance, hideBalances) }
        item { QuickActionsRow(onManual, onScan, onImport) { managingAccounts = true } }

        val activeShoppingSession = openShoppingSession
        if (activeShoppingSession != null && openShoppingItems.isNotEmpty()) {
            item {
                OpenShoppingListCard(
                    session = activeShoppingSession,
                    items = openShoppingItems,
                    hideBalances = hideBalances,
                    onContinue = onContinueShoppingList,
                    onReview = onReviewShoppingList,
                )
            }
        }

        if (openDuplicatesCount > 0) {
            item {
                Surface(
                    shape = CidoShapes.card,
                    color = semantics.warningContainer,
                    border = BorderStroke(1.dp, semantics.warning),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CidoSpacing.minTouchTarget)
                        .clickable(onClick = onOpenDuplicates),
                ) {
                    Row(
                        modifier = Modifier.padding(CidoSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (openDuplicatesCount == 1) {
                                "1 par de lançamentos parece igual. Toque para revisar."
                            } else {
                                "$openDuplicatesCount lançamentos parecem iguais. Toque para revisar."
                            },
                            style = CidoTextStyles.body,
                            color = semantics.warning,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        layout.items.filter { it.visible }.forEach { setting ->
            when (setting.block) {
                DashboardBlock.KPIS -> item {
                    if (confirmedTxs.isEmpty()) {
                        val review = monthTxs.any { it.status == TransactionStatus.PENDING_REVIEW.name }
                        CidoSurfaceCard {
                            Text(if (review) "Confirme seus lançamentos" else "Seu mês começa aqui", style = CidoTextStyles.title)
                            Text("Os indicadores aparecem após a primeira receita ou despesa confirmada.")
                            TextButton(onClick = if (review) onReview else onManual) {
                                Text(if (review) "Revisar pendentes" else "Lançar agora")
                            }
                        }
                    } else if (metrics.isNotEmpty()) MetricGrid(metrics, hideBalances)
                }
                DashboardBlock.RECURRING -> if (complete || recurringBills.isNotEmpty() || recurringOccurrences.isNotEmpty()) {
                    item {
                        RecurringBillsSection(
                            yearMonth = yearMonth,
                            hideBalances = hideBalances,
                            bills = recurringBills,
                            occurrences = recurringOccurrences,
                            transactions = transactions,
                            onNewBill = onNewRecurringBill,
                            onEditBill = onEditRecurringBill,
                            onTogglePauseBill = onTogglePauseRecurringBill,
                            onEndBill = onEndRecurringBill,
                            onPayOccurrence = onPayRecurringOccurrence,
                        )
                    }
                }
                DashboardBlock.INVOICES -> {
                    if (complete || accounts.any { it.accountType == "CREDIT" } || installmentEntries.isNotEmpty()) {
                        item {
                            InvoicesOverviewSection(
                                yearMonth = yearMonth,
                                hideBalances = hideBalances,
                                accounts = accounts,
                                plans = installmentPlans,
                                entries = installmentEntries,
                                transactions = transactions,
                                onNewInstallment = onNewInstallment,
                                onMarkInvoicePaid = onMarkInvoicePaid,
                                onReconcileEntry = onReconcileInstallment,
                                onEditFuture = onEditFutureInstallments,
                                onCancelFuture = onCancelFutureInstallments,
                            )
                        }
                    }
                }
                DashboardBlock.BUDGETS -> if (complete || budgets.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Limites do mês", style = CidoTextStyles.title, color = neutrals.textPrimary)
                            TextButton(onClick = { showBudgetDialog = true }) { Text("Definir limite") }
                        }
                    }

                    if (budgets.isEmpty()) {
                        item {
                            Text(
                                "Nenhum limite mensal definido para ${PtBrNormalizer.formatYearMonthPtBr(yearMonth)}.",
                                style = CidoTextStyles.body,
                                color = neutrals.textSecondary,
                            )
                        }
                    } else {
                        items(budgets, key = { it.id }) { budget ->
                            CidoSurfaceCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingBudget = budget },
                            ) {
                                BudgetProgressBar(
                                    categoryName = categoryMap[budget.categoryId]?.name ?: "Categoria",
                                    spentCents = spentByCategory[budget.categoryId] ?: 0L,
                                    limitCents = budget.limitCents,
                                    warnPercent = budget.warnPercent,
                                    alertPercent = budget.alertPercent,
                                    masked = hideBalances,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
                DashboardBlock.GOALS -> if (complete || goals.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Metas", style = CidoTextStyles.title, color = neutrals.textPrimary)
                            TextButton(onClick = { showGoalDialog = true }) { Text("Nova meta") }
                        }
                    }

                    if (goals.isEmpty()) {
                        item {
                            Text(
                                "Nenhuma meta ativa. Crie uma reserva ou objetivo pessoal.",
                                style = CidoTextStyles.body,
                                color = neutrals.textSecondary,
                            )
                        }
                    } else {
                        items(goals, key = { it.id }) { goal ->
                            val basisPoints = if (goal.targetCents <= 0L) 0 else (
                                (goal.currentCents.coerceIn(0L, goal.targetCents).toBigInteger() * 10000.toBigInteger()) /
                                    goal.targetCents.toBigInteger()
                            ).toInt()
                            CidoSurfaceCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { contributeTarget = goal },
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            goal.name,
                                            style = CidoTextStyles.body,
                                            color = neutrals.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f).padding(end = CidoSpacing.sm),
                                        )
                                        Text("${basisPoints / 100}%", style = CidoTextStyles.label.copy(fontFeatureSettings = "tnum"), color = semantics.income)
                                    }
                                    LinearProgressIndicator(
                                        progress = { basisPoints / 10000f },
                                        color = semantics.income,
                                        trackColor = neutrals.bgSurfaceMuted,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        MoneyText(goal.currentCents, hideBalances, style = CidoTextStyles.label, color = neutrals.textSecondary)
                                        MoneyText(goal.targetCents, hideBalances, style = CidoTextStyles.label, color = neutrals.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                if ((!complete && recurringBills.isEmpty()) || !layout.items.first { it.block == DashboardBlock.RECURRING }.visible) {
                    TextButton(onClick = onNewRecurringBill) { Text("Conta fixa") }
                }
                if (budgets.isEmpty() && !complete) TextButton(onClick = { showBudgetDialog = true }) { Text("Limite") }
                if (goals.isEmpty() && !complete) TextButton(onClick = { showGoalDialog = true }) { Text("Meta") }
                if (accounts.any { it.accountType == "CREDIT" } && !layout.items.first { it.block == DashboardBlock.INVOICES }.visible) TextButton(onClick = onNewInstallment) { Text("Parcelar") }
            }
        }

        item {
            Text("Últimos lançamentos", style = CidoTextStyles.title, color = neutrals.textPrimary)
        }

        if (monthTxs.isEmpty()) {
            item {
                Text(
                    "Os lançamentos deste mês aparecerão aqui.",
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            item {
                CidoSurfaceCard {
                    monthTxs.take(8).forEachIndexed { index, tx ->
                        if (index > 0) androidx.compose.material3.HorizontalDivider(color = neutrals.borderHairline)
                        val isIncome = tx.direction == TransactionDirection.INCOME.name
                        val isTransfer = tx.direction == TransactionDirection.TRANSFER.name
                        val color = when {
                            isIncome -> semantics.income
                            isTransfer -> semantics.neutralInfo
                            else -> semantics.expense
                        }
                        val sign = when {
                            isIncome -> "+"
                            isTransfer -> ""
                            else -> "−"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    tx.counterpartyRaw,
                                    style = CidoTextStyles.body,
                                    color = neutrals.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${categoryMap[tx.categoryId]?.name ?: "Outros"} • ${CidoUiFormatters.formatShortDatePtBr(tx.occurredAtEpochMs)}",
                                    style = CidoTextStyles.label,
                                    color = neutrals.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            MoneyText(tx.amountCents, hideBalances, signPrefix = sign, color = color)
                        }
                    }
                }
            }
        }
    }

    if (showBudgetDialog && expenseParents.isNotEmpty()) {
        BudgetDialog(
            categories = expenseParents,
            initialBudget = null,
            onDismiss = { showBudgetDialog = false },
            onSave = { catId, cents ->
                onSaveBudget(catId, cents)
                showBudgetDialog = false
            },
            onDelete = null,
        )
    }

    editingBudget?.let { targetBudget ->
        if (expenseParents.isNotEmpty()) {
            BudgetDialog(
                categories = expenseParents,
                initialBudget = targetBudget,
                onDismiss = { editingBudget = null },
                onSave = { catId, cents ->
                    onSaveBudget(catId, cents)
                    editingBudget = null
                },
                onDelete = {
                    onDeleteBudget(targetBudget.id)
                    editingBudget = null
                },
            )
        }
    }

    if (showGoalDialog) {
        NewGoalDialog(
            onDismiss = { showGoalDialog = false },
            onSave = { name, targetCents ->
                onCreateGoal(name, targetCents)
                showGoalDialog = false
            },
        )
    }

    contributeTarget?.let { target ->
        ContributeGoalDialog(
            goal = target,
            onDismiss = { contributeTarget = null },
            onEditGoal = {
                contributeTarget = null
                editingGoal = target
            },
            onContribute = { addCents ->
                onContributeGoal(target, addCents)
                contributeTarget = null
            },
        )
    }

    editingGoal?.let { target ->
        EditGoalDialog(
            goal = target,
            onDismiss = { editingGoal = null },
            onSave = { name, targetCents ->
                onUpdateGoal(target, name, targetCents)
                editingGoal = null
            },
            onDelete = {
                onDeleteGoal(target.id)
                editingGoal = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BudgetDialog(
    categories: List<CategoryEntity>,
    initialBudget: BudgetEntity?,
    onDismiss: () -> Unit,
    onSave: (String, Long) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember(initialBudget?.id) {
        mutableStateOf(categories.firstOrNull { it.id == initialBudget?.categoryId } ?: categories.first())
    }
    var amountText by remember(initialBudget?.id) {
        mutableStateOf(initialBudget?.let { PtBrNormalizer.formatMoneyCents(it.limitCents, includeSymbol = false) }.orEmpty())
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialBudget == null) "Definir limite mensal" else "Editar limite mensal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.md)) {
                ExposedDropdownMenuBox(
                    expanded = expanded && initialBudget == null,
                    onExpandedChange = { if (initialBudget == null) expanded = it },
                ) {
                    OutlinedTextField(
                        value = selected.name,
                        onValueChange = {},
                        readOnly = true,
                        enabled = initialBudget == null,
                        label = { Text("Categoria") },
                        trailingIcon = {
                            if (initialBudget == null) {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = expanded && initialBudget == null,
                        onDismissRequest = { expanded = false },
                    ) {
                        categories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat.name) },
                                onClick = {
                                    selected = cat
                                    expanded = false
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Limite (ex.: 800,00)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onDelete != null) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.align(Alignment.Start),
                    ) {
                        Text("Remover limite", color = CidoTheme.semantics.expense)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cents = PtBrNormalizer.parsePositiveMoneyCents(amountText) ?: return@TextButton
                    onSave(selected.id, cents)
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (showDeleteConfirm && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Remover limite?") },
            text = { Text("Deseja remover o limite mensal de ${selected.name}?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                ) { Text("Remover", color = CidoTheme.semantics.expense) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun NewGoalDialog(
    onDismiss: () -> Unit,
    onSave: (String, Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var targetText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nova meta") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.md)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nome da meta") }, singleLine = true)
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { targetText = it },
                    label = { Text("Valor-alvo (ex.: 5.000,00)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cents = PtBrNormalizer.parsePositiveMoneyCents(targetText) ?: return@TextButton
                    if (name.isBlank()) return@TextButton
                    onSave(name.trim(), cents)
                },
            ) { Text("Criar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ContributeGoalDialog(
    goal: GoalEntity,
    onDismiss: () -> Unit,
    onEditGoal: () -> Unit,
    onContribute: (Long) -> Unit,
) {
    var amountText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Aportar em ${goal.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Valor do aporte (ex.: 250,00)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = onEditGoal,
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text("Editar ou excluir meta")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cents = PtBrNormalizer.parsePositiveMoneyCents(amountText) ?: return@TextButton
                    onContribute(cents)
                },
            ) { Text("Registrar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun EditGoalDialog(
    goal: GoalEntity,
    onDismiss: () -> Unit,
    onSave: (String, Long) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(goal.id) { mutableStateOf(goal.name) }
    var targetText by remember(goal.id) {
        mutableStateOf(PtBrNormalizer.formatMoneyCents(goal.targetCents, includeSymbol = false))
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar meta") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome da meta") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { targetText = it },
                    label = { Text("Valor-alvo (ex.: 5.000,00)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text("Excluir meta", color = CidoTheme.semantics.expense)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cents = PtBrNormalizer.parsePositiveMoneyCents(targetText) ?: return@TextButton
                    if (name.isBlank()) return@TextButton
                    onSave(name.trim(), cents)
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Excluir meta?") },
            text = { Text("Deseja excluir a meta \"${goal.name}\"?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                ) { Text("Excluir", color = CidoTheme.semantics.expense) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
internal fun OpenShoppingListCard(
    session: ShoppingSessionEntity,
    items: List<ShoppingSessionItemEntity>,
    hideBalances: Boolean,
    onContinue: () -> Unit,
    onReview: () -> Unit,
) {
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val subtotalCents = remember(items) { items.sumOf { it.lineTotalCents } }
    val storeLabel = session.storeName?.takeIf { it.isNotBlank() }

    Surface(
        shape = CidoShapes.card,
        color = semantics.neutralInfoContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(CidoSpacing.md),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (storeLabel != null) {
                            "Compra · $storeLabel"
                        } else {
                            "Compra em andamento"
                        },
                        style = CidoTextStyles.title,
                        color = neutrals.textPrimary,
                    )
                    Text(
                        text = "O saldo só muda após finalizar.",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
                MoneyText(
                    amountCents = subtotalCents,
                    masked = hideBalances,
                    style = CidoTextStyles.moneyRow,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = onContinue,
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Continuar", maxLines = 1) }
                Button(
                    onClick = onReview,
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) { Text("Finalizar", maxLines = 1) }
            }
        }
    }
}
