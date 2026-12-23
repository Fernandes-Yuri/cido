package br.com.jotta.ui.resumo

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.BudgetEntity
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.GoalEntity
import br.com.jotta.core.data.local.entity.InstallmentEntryEntity
import br.com.jotta.core.data.local.entity.InstallmentPlanEntity
import br.com.jotta.core.data.local.entity.RecurringBillEntity
import br.com.jotta.core.data.local.entity.RecurringOccurrenceEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionItemEntity
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.domain.card.InstallmentEntryStatus
import br.com.jotta.core.domain.recurring.OccurrenceStatus
import br.com.jotta.core.domain.recurring.PendingObligation
import br.com.jotta.core.domain.recurring.RecurringEngine
import br.com.jotta.ui.cartoes.InvoicesOverviewSection
import br.com.jotta.ui.recorrencias.FreeBalanceCard
import br.com.jotta.ui.recorrencias.RecurringBillsSection
import br.com.jotta.core.designsystem.components.BudgetProgressBar
import br.com.jotta.core.designsystem.components.MoneyText
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.model.CategoryKind
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.ui.state.JotaAppState
import java.time.YearMonth
import br.com.jotta.core.domain.model.AdaptiveMetrics
import br.com.jotta.core.domain.model.MonthTotals
import br.com.jotta.core.designsystem.components.MetricGrid

@Composable
fun ResumoScreen(
    appState: JotaAppState,
    yearMonth: String,
    hideBalances: Boolean,
    flagSecureEnabled: Boolean,
    categories: List<CategoryEntity>,
    transactions: List<TransactionEntity>,
    budgets: List<BudgetEntity>,
    goals: List<GoalEntity>,
    accounts: List<AccountEntity> = emptyList(),
    installmentPlans: List<InstallmentPlanEntity> = emptyList(),
    installmentEntries: List<InstallmentEntryEntity> = emptyList(),
    recurringBills: List<RecurringBillEntity> = emptyList(),
    recurringOccurrences: List<RecurringOccurrenceEntity> = emptyList(),
    onNewInstallment: () -> Unit = {},
    onMarkInvoicePaid: (String, String?) -> Unit = { _, _ -> },
    onReconcileInstallment: (String, String) -> Unit = { _, _ -> },
    onEditFutureInstallments: (String, Long) -> Unit = { _, _ -> },
    onCancelFutureInstallments: (String) -> Unit = {},
    onNewRecurringBill: () -> Unit = {},
    onEditRecurringBill: (RecurringBillEntity) -> Unit = {},
    onTogglePauseRecurringBill: (RecurringBillEntity) -> Unit = {},
    onEndRecurringBill: (RecurringBillEntity) -> Unit = {},
    onPayRecurringOccurrence: (String, String?) -> Unit = { _, _ -> },
    openDuplicatesCount: Int,
    openShoppingSession: ShoppingSessionEntity? = null,
    openShoppingItems: List<ShoppingSessionItemEntity> = emptyList(),
    onContinueShoppingList: () -> Unit = {},
    onReviewShoppingList: () -> Unit = {},
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToggleHideBalances: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onSaveBudget: (String, Long) -> Unit,
    onDeleteBudget: (String) -> Unit,
    onCreateGoal: (String, Long) -> Unit,
    onUpdateGoal: (GoalEntity, String, Long) -> Unit,
    onDeleteGoal: (String) -> Unit,
    onContributeGoal: (GoalEntity, Long) -> Unit,
) {
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    val (monthStart, monthEnd) = remember(yearMonth) { JotaAppState.monthBoundsUtc(YearMonth.parse(yearMonth)) }
    val monthTxs = remember(transactions, monthStart, monthEnd) {
        transactions.filter {
            it.status != TransactionStatus.MERGED.name &&
                it.status != TransactionStatus.IGNORED.name &&
                it.occurredAtEpochMs in monthStart..monthEnd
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
    val month = YearMonth.parse(yearMonth)
    val today = java.time.LocalDate.now(java.time.ZoneOffset.ofHours(-3))
    val elapsed = when {
        month == YearMonth.from(today) -> today.dayOfMonth
        month < YearMonth.from(today) -> month.lengthOfMonth()
        else -> 0
    }
    val previousExpense = remember(transactions, month) {
        val (start, end) = JotaAppState.monthBoundsUtc(month.minusMonths(1))
        transactions.filter {
            it.status == TransactionStatus.CONFIRMED.name && it.direction == TransactionDirection.EXPENSE.name &&
                it.occurredAtEpochMs in start..end
        }.sumOf { it.amountCents }
    }
    var basket by remember(month) { mutableStateOf<Long?>(null) }
    androidx.compose.runtime.LaunchedEffect(month, transactions, openShoppingSession) {
        basket = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            AdaptiveMetrics.basketChange(appState.loadPriceHistoryContext().history, month)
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
    val metrics = AdaptiveMetrics.select(
        MonthTotals(month, totalIncome, totalExpense), previousExpense, elapsed,
        spentByCategory.values.maxOrNull() ?: 0L,
        budgets.sumOf { spentByCategory[it.categoryId] ?: 0L }, budgets.sumOf { it.limitCents },
        goals.sumOf { it.currentCents }, goals.sumOf { it.targetCents }, basket,
        freeBalance = freeBalance,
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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(
            start = JotaSpacing.lg,
            end = JotaSpacing.lg,
            top = JotaSpacing.md,
            bottom = 96.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onPreviousMonth) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mês anterior")
                    }
                    Text(
                        text = PtBrNormalizer.formatYearMonthPtBr(yearMonth),
                        style = JotaTextStyles.title,
                        color = neutrals.textPrimary,
                    )
                    IconButton(onClick = onNextMonth) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Próximo mês")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onToggleHideBalances) {
                        Text(if (hideBalances) "Mostrar" else "Ocultar")
                    }
                    if (flagSecureEnabled) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "Proteção de tela ativa",
                            tint = semantics.neutralInfo,
                            modifier = Modifier.padding(end = JotaSpacing.xs),
                        )
                    }
                }
            }
        }

        item {
            Surface(
                shape = JotaShapes.card,
                color = neutrals.bgSurface,
                border = BorderStroke(1.dp, neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(JotaSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
                ) {
                    Text("Saldo mensal", style = JotaTextStyles.label, color = neutrals.textSecondary)
                    MoneyText(
                        amountCents = netBalance,
                        masked = hideBalances,
                        style = JotaTextStyles.moneyHero,
                        color = if (netBalance >= 0L) neutrals.textPrimary else semantics.expense,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("↑ Receitas", style = JotaTextStyles.label, color = semantics.income)
                            MoneyText(
                                amountCents = totalIncome,
                                masked = hideBalances,
                                style = JotaTextStyles.moneyRow,
                                color = semantics.income,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("↓ Despesas", style = JotaTextStyles.label, color = semantics.expense)
                            MoneyText(
                                amountCents = totalExpense,
                                masked = hideBalances,
                                style = JotaTextStyles.moneyRow,
                                color = semantics.expense,
                            )
                        }
                    }
                }
            }
        }

        if (openShoppingSession != null && openShoppingItems.isNotEmpty()) {
            item {
                OpenShoppingListCard(
                    session = openShoppingSession,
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
                    shape = JotaShapes.card,
                    color = semantics.warningContainer,
                    border = BorderStroke(1.dp, semantics.warning),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = JotaSpacing.minTouchTarget)
                        .clickable(onClick = onOpenDuplicates),
                ) {
                    Row(
                        modifier = Modifier.padding(JotaSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (openDuplicatesCount == 1) {
                                "1 par de lançamentos parece igual. Toque para revisar."
                            } else {
                                "$openDuplicatesCount lançamentos parecem iguais. Toque para revisar."
                            },
                            style = JotaTextStyles.body,
                            color = semantics.warning,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        if (freeBalance.hasCommitments) {
            item { FreeBalanceCard(breakdown = freeBalance, hideBalances = hideBalances) }
        }

        if (metrics.isNotEmpty()) item { MetricGrid(metrics, hideBalances) }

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

        if (accounts.any { it.accountType == "CREDIT" } || installmentEntries.isNotEmpty()) {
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

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Limites do mês", style = JotaTextStyles.title, color = neutrals.textPrimary)
                TextButton(onClick = { showBudgetDialog = true }) { Text("Definir limite") }
            }
        }

        if (budgets.isEmpty()) {
            item {
                Text(
                    "Nenhum limite mensal definido para ${PtBrNormalizer.formatYearMonthPtBr(yearMonth)}.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            items(budgets, key = { it.id }) { budget ->
                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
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
                        modifier = Modifier.padding(JotaSpacing.lg),
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Metas", style = JotaTextStyles.title, color = neutrals.textPrimary)
                TextButton(onClick = { showGoalDialog = true }) { Text("Nova meta") }
            }
        }

        if (goals.isEmpty()) {
            item {
                Text(
                    "Nenhuma meta ativa. Crie uma reserva ou objetivo pessoal.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            items(goals, key = { it.id }) { goal ->
                val pct = if (goal.targetCents <= 0L) 0f else (goal.currentCents.toFloat() / goal.targetCents.toFloat()).coerceIn(0f, 1f)
                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { contributeTarget = goal },
                ) {
                    Column(
                        modifier = Modifier.padding(JotaSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(goal.name, style = JotaTextStyles.body, color = neutrals.textPrimary)
                            Text("${(pct * 100).toInt()}%", style = JotaTextStyles.label.copy(fontFeatureSettings = "tnum"), color = semantics.income)
                        }
                        LinearProgressIndicator(
                            progress = { pct },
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
                            MoneyText(goal.currentCents, hideBalances, style = JotaTextStyles.label, color = neutrals.textSecondary)
                            MoneyText(goal.targetCents, hideBalances, style = JotaTextStyles.label, color = neutrals.textSecondary)
                        }
                    }
                }
            }
        }

        item {
            Text("Últimos lançamentos", style = JotaTextStyles.title, color = neutrals.textPrimary)
        }

        if (monthTxs.isEmpty()) {
            item {
                Text(
                    "Nenhum lançamento neste mês. Use o carrinho para escanear etiquetas ou o botão + para registrar e importar.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            items(monthTxs.take(8), key = { it.id }) { tx ->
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
                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(1.dp, neutrals.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(JotaSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tx.counterpartyRaw, style = JotaTextStyles.body, color = neutrals.textPrimary)
                            Text(
                                "${categoryMap[tx.categoryId]?.name ?: "Outros"} • ${JotaAppState.formatShortDatePtBr(tx.occurredAtEpochMs)}",
                                style = JotaTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                        MoneyText(tx.amountCents, hideBalances, signPrefix = sign, color = color)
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
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.md)) {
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
                        Text("Remover limite", color = JotaTheme.semantics.expense)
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
                ) { Text("Remover", color = JotaTheme.semantics.expense) }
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
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.md)) {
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
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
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
            Column(verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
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
                    Text("Excluir meta", color = JotaTheme.semantics.expense)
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
                ) { Text("Excluir", color = JotaTheme.semantics.expense) }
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
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    val subtotalCents = remember(items) { items.sumOf { it.lineTotalCents } }
    val storeLabel = session.storeName?.takeIf { it.isNotBlank() }

    Surface(
        shape = JotaShapes.card,
        color = semantics.neutralInfoContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(JotaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (storeLabel != null) {
                            "Lista em andamento · $storeLabel"
                        } else {
                            "Lista de compras em andamento"
                        },
                        style = JotaTextStyles.title,
                        color = neutrals.textPrimary,
                    )
                    Text(
                        text = "${items.size} ${if (items.size == 1) "item" else "itens"} · rascunho não contabilizado no saldo até finalizar",
                        style = JotaTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                }
                MoneyText(
                    amountCents = subtotalCents,
                    masked = hideBalances,
                    style = JotaTextStyles.moneyRow,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = onContinue,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Continuar", maxLines = 1) }
                Button(
                    onClick = onReview,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Finalizar", maxLines = 1) }
            }
        }
    }
}
