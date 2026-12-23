package br.com.jotta.ui.extrato

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import br.com.jotta.core.data.local.JotaInitialSeeder
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.DuplicateCandidateEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionItemEntity
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.data.local.entity.TransactionSourceEntity
import br.com.jotta.core.designsystem.components.DuplicateComparisonCard
import br.com.jotta.core.designsystem.components.MoneyText
import br.com.jotta.core.designsystem.components.RuleBadge
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.model.DuplicateStatus
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.ui.contas.formatAccountLabel
import br.com.jotta.ui.resumo.OpenShoppingListCard
import br.com.jotta.ui.state.JotaAppState

enum class ExtratoFilter(val label: String) {
    ALL("Todos"),
    REVIEW("Revisar"),
    DUPLICATES("Duplicatas"),
    INCOME("Entradas"),
    EXPENSE("Saídas"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtratoScreen(
    appState: JotaAppState,
    hideBalances: Boolean,
    accounts: List<AccountEntity> = emptyList(),
    categories: List<CategoryEntity>,
    transactions: List<TransactionEntity>,
    openDuplicates: List<DuplicateCandidateEntity>,
    openShoppingSession: ShoppingSessionEntity? = null,
    openShoppingItems: List<ShoppingSessionItemEntity> = emptyList(),
    onContinueShoppingList: () -> Unit = {},
    onReviewShoppingList: () -> Unit = {},
    selectedFilter: ExtratoFilter,
    onSelectFilter: (ExtratoFilter) -> Unit,
    onMergeDuplicate: (String) -> Unit,
    onResolveDuplicate: (String, DuplicateStatus) -> Unit,
    onUpdateTransaction: (TransactionEntity, Long, TransactionDirection, Long, String, String, String?, String?, Boolean, String) -> Unit,
    onDeleteTransaction: (String) -> Unit,
) {
    val neutrals = JotaTheme.neutrals
    val semantics = JotaTheme.semantics
    val accountMap = remember(accounts) { accounts.associateBy { it.id } }
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val txMap = remember(transactions) { transactions.associateBy { it.id } }
    var searchQuery by remember { mutableStateOf("") }
    var detailTarget by remember { mutableStateOf<TransactionEntity?>(null) }

    val filteredTxs = remember(transactions, selectedFilter, searchQuery, accountMap) {
        val normQuery = PtBrNormalizer.stripAccents(searchQuery).lowercase().trim()
        transactions.filter { tx ->
            if (tx.status == TransactionStatus.MERGED.name) return@filter false
            val matchesFilter = when (selectedFilter) {
                ExtratoFilter.ALL -> true
                ExtratoFilter.REVIEW -> tx.status == TransactionStatus.PENDING_REVIEW.name
                ExtratoFilter.INCOME -> tx.direction == TransactionDirection.INCOME.name
                ExtratoFilter.EXPENSE -> tx.direction == TransactionDirection.EXPENSE.name
                ExtratoFilter.DUPLICATES -> false
            }
            val accountNameMatch = accountMap[tx.accountId]?.name?.let {
                PtBrNormalizer.stripAccents(it).lowercase().contains(normQuery)
            } == true
            val matchesQuery = normQuery.isEmpty() ||
                tx.counterpartyNorm.contains(normQuery) ||
                PtBrNormalizer.stripAccents(tx.counterpartyRaw).lowercase().contains(normQuery) ||
                accountNameMatch ||
                (categoryMap[tx.categoryId]?.name?.let { PtBrNormalizer.stripAccents(it).lowercase().contains(normQuery) } == true)
            matchesFilter && matchesQuery
        }
    }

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
            Text("Extrato", style = JotaTextStyles.headline, color = neutrals.textPrimary)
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

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Buscar contraparte ou categoria") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
            ) {
                ExtratoFilter.entries.forEach { filter ->
                    val label = if (filter == ExtratoFilter.DUPLICATES && openDuplicates.isNotEmpty()) {
                        "Duplicatas (${openDuplicates.size})"
                    } else {
                        filter.label
                    }
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        label = { Text(label) },
                    )
                }
            }
        }

        if (selectedFilter == ExtratoFilter.DUPLICATES) {
            if (openDuplicates.isEmpty()) {
                item {
                    Text(
                        "Nenhuma duplicata aguardando revisão.",
                        style = JotaTextStyles.body,
                        color = neutrals.textSecondary,
                    )
                }
            } else {
                items(openDuplicates, key = { it.id }) { dup ->
                    val primary = txMap[dup.primaryTxId]
                    val candidate = txMap[dup.candidateTxId]
                    if (primary != null && candidate != null) {
                        DuplicateComparisonCard(
                            primaryTitle = primary.counterpartyRaw,
                            primarySubtitle = JotaAppState.formatShortDatePtBr(primary.occurredAtEpochMs),
                            candidateTitle = candidate.counterpartyRaw,
                            candidateSubtitle = JotaAppState.formatShortDatePtBr(candidate.occurredAtEpochMs),
                            amountCents = primary.amountCents,
                            scoreMilli = dup.scoreMilli,
                            masked = hideBalances,
                            onMergeKeepPrimary = { onMergeDuplicate(dup.id) },
                            onKeepBoth = { onResolveDuplicate(dup.id, DuplicateStatus.KEPT_BOTH) },
                            onIgnore = { onResolveDuplicate(dup.id, DuplicateStatus.IGNORED) },
                        )
                    }
                }
            }
        } else if (filteredTxs.isEmpty()) {
            item {
                Text(
                    "Nenhum lançamento encontrado para este filtro.",
                    style = JotaTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            items(filteredTxs, key = { it.id }) { tx ->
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
                val explanation = remember(tx.explanationJson) {
                    tx.explanationJson?.let(JotaAppState::decodeReasonText)
                }
                Surface(
                    shape = JotaShapes.card,
                    color = neutrals.bgSurface,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (tx.status == TransactionStatus.PENDING_REVIEW.name) semantics.warning else neutrals.borderHairline,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { detailTarget = tx },
                ) {
                    Row(
                        modifier = Modifier.padding(JotaSpacing.md),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(tx.counterpartyRaw, style = JotaTextStyles.body, color = neutrals.textPrimary)
                            val accountLabel = accountMap[tx.accountId]?.let(::formatAccountLabel)
                            Text(
                                listOfNotNull(
                                    categoryMap[tx.categoryId]?.name ?: "Outros",
                                    accountLabel,
                                    JotaAppState.formatShortDatePtBr(tx.occurredAtEpochMs),
                                ).joinToString(" • "),
                                style = JotaTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                            if (tx.status == TransactionStatus.PENDING_REVIEW.name) {
                                RuleBadge(source = RuleSource.FALLBACK, label = "Revisar")
                            } else if (explanation != null) {
                                val badgeLabel = when (explanation.source) {
                                    RuleSource.MANUAL_OVERRIDE -> "Manual"
                                    RuleSource.USER -> "Regra"
                                    RuleSource.LEARNED -> "Aprendida"
                                    RuleSource.SYSTEM -> "Sistema"
                                    RuleSource.FALLBACK -> "Padrão"
                                }
                                RuleBadge(source = explanation.source, label = badgeLabel)
                            }
                        }
                        MoneyText(tx.amountCents, hideBalances, signPrefix = sign, color = color)
                    }
                }
            }
        }
    }

    detailTarget?.let { tx ->
        TransactionDetailDialog(
            appState = appState,
            transaction = tx,
            accounts = accounts,
            categories = categories,
            hideBalances = hideBalances,
            onDismiss = { detailTarget = null },
            onSave = { amountCents, direction, occurredAtEpochMs, counterpartyRaw, catId, subId, notes, saveRule, accId ->
                onUpdateTransaction(tx, amountCents, direction, occurredAtEpochMs, counterpartyRaw, catId, subId, notes, saveRule, accId)
                detailTarget = null
            },
            onDelete = {
                onDeleteTransaction(tx.id)
                detailTarget = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TransactionDetailDialog(
    appState: JotaAppState,
    transaction: TransactionEntity,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    hideBalances: Boolean,
    onDismiss: () -> Unit,
    onSave: (Long, TransactionDirection, Long, String, String, String?, String?, Boolean, String) -> Unit,
    onDelete: () -> Unit,
) {
    val parentCategories = remember(categories) { categories.filter { it.parentId == null } }
    var sources by remember { mutableStateOf<List<TransactionSourceEntity>>(emptyList()) }
    var expanded by remember { mutableStateOf(false) }
    var accountExpanded by remember { mutableStateOf(false) }
    var selectedAccount by remember(transaction.id, accounts) {
        mutableStateOf(accounts.firstOrNull { it.id == transaction.accountId })
    }
    var amountText by remember(transaction.id) {
        mutableStateOf(PtBrNormalizer.formatMoneyCents(transaction.amountCents, includeSymbol = false))
    }
    var counterpartyText by remember(transaction.id) { mutableStateOf(transaction.counterpartyRaw) }
    var notesText by remember(transaction.id) { mutableStateOf(transaction.notes.orEmpty()) }
    var direction by remember(transaction.id) {
        mutableStateOf(runCatching { TransactionDirection.valueOf(transaction.direction) }.getOrDefault(TransactionDirection.EXPENSE))
    }
    var occurredAtMs by remember(transaction.id) { mutableLongStateOf(transaction.occurredAtEpochMs) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var selectedCategory by remember(transaction.id) {
        mutableStateOf(parentCategories.firstOrNull { it.id == transaction.categoryId } ?: parentCategories.firstOrNull())
    }
    var createRule by remember(transaction.id) { mutableStateOf(false) }
    val explanation = remember(transaction.explanationJson) {
        transaction.explanationJson?.let(JotaAppState::decodeReasonText)
    }

    LaunchedEffect(transaction.id) {
        sources = appState.listTransactionSources(transaction.id)
    }

    val parsedAmountCents = PtBrNormalizer.parsePositiveMoneyCents(amountText)
    val canSave = parsedAmountCents != null && counterpartyText.isNotBlank() && selectedCategory != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar lançamento") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                MoneyText(transaction.amountCents, hideBalances, style = JotaTextStyles.title)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    listOf(
                        TransactionDirection.EXPENSE to "Saída",
                        TransactionDirection.INCOME to "Entrada",
                        TransactionDirection.TRANSFER to "Transf.",
                    ).forEach { (dir, label) ->
                        FilterChip(selected = direction == dir, onClick = { direction = dir }, label = { Text(label) })
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Valor (ex.: 45,90)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = counterpartyText,
                    onValueChange = { counterpartyText = it },
                    label = { Text("Descrição / estabelecimento") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = JotaShapes.control,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Data: ${JotaAppState.formatShortDatePtBr(occurredAtMs)}")
                }
                if (accounts.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = accountExpanded,
                        onExpandedChange = { accountExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedAccount?.let(::formatAccountLabel) ?: "Conta Principal",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Conta / cartão") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = accountExpanded,
                            onDismissRequest = { accountExpanded = false },
                        ) {
                            accounts.filter { !it.isArchived || it.id == transaction.accountId }.forEach { acc ->
                                DropdownMenuItem(
                                    text = { Text(formatAccountLabel(acc)) },
                                    onClick = {
                                        selectedAccount = acc
                                        accountExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                if (selectedCategory != null) {
                    if (activeAccounts.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = accountExpanded,
                        onExpandedChange = { accountExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedAccount?.let(::formatAccountLabel) ?: "Conta Principal",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Conta / cartão") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = accountExpanded,
                            onDismissRequest = { accountExpanded = false },
                        ) {
                            activeAccounts.forEach { acc ->
                                DropdownMenuItem(
                                    text = { Text(formatAccountLabel(acc)) },
                                    onClick = {
                                        selectedAccount = acc
                                        accountExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                        OutlinedTextField(
                            value = selectedCategory!!.name,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Categoria") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            parentCategories.forEach { cat ->
                                DropdownMenuItem(
                                    text = { Text(cat.name) },
                                    onClick = {
                                        selectedCategory = cat
                                        expanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text("Nota opcional") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (explanation != null) {
                    Text(
                        "Por que? ${explanation.reasonText}",
                        style = JotaTextStyles.label,
                        color = JotaTheme.neutrals.textSecondary,
                    )
                }
                if (sources.isNotEmpty()) {
                    Text(
                        "Origens: ${sources.joinToString { it.sourceType }}",
                        style = JotaTextStyles.monoMeta,
                        color = JotaTheme.neutrals.textSecondary,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = createRule, onCheckedChange = { createRule = it })
                    Text("Lembrar para lançamentos iguais", style = JotaTextStyles.body)
                }
                TextButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text("Excluir lançamento", color = JotaTheme.semantics.expense)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val cents = parsedAmountCents ?: return@TextButton
                    val cat = selectedCategory ?: return@TextButton
                    onSave(
                        cents,
                        direction,
                        occurredAtMs,
                        counterpartyText.trim(),
                        cat.id,
                        null,
                        notesText.takeIf { it.isNotBlank() },
                        createRule,
                        selectedAccount?.id ?: transaction.accountId,
                    )
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )

    if (showDatePicker) {
        JotaDatePickerDialog(
            initialEpochMs = occurredAtMs,
            onDismiss = { showDatePicker = false },
            onConfirm = { pickedMs ->
                occurredAtMs = pickedMs
                showDatePicker = false
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Excluir lançamento?") },
            text = {
                Text("Esta ação remove \"${transaction.counterpartyRaw}\" e suas origens vinculadas do aparelho.")
            },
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManualTransactionDialog(
    accounts: List<AccountEntity> = emptyList(),
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (Long, TransactionDirection, String, String?, String?, Long, String) -> Unit,
) {
    val activeAccounts = remember(accounts) { accounts.filterNot { it.isArchived } }
    val parentCategories = remember(categories) { categories.filter { it.parentId == null } }
    var amountText by remember { mutableStateOf("") }
    var counterparty by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var direction by remember { mutableStateOf(TransactionDirection.EXPENSE) }
    var occurredAtMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var accountExpanded by remember { mutableStateOf(false) }
    var selectedAccount by remember(activeAccounts) { mutableStateOf(activeAccounts.firstOrNull()) }
    var selectedCategory by remember { mutableStateOf<CategoryEntity?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo lançamento") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    listOf(
                        TransactionDirection.EXPENSE to "Saída",
                        TransactionDirection.INCOME to "Entrada",
                        TransactionDirection.TRANSFER to "Transf.",
                    ).forEach { (dir, label) ->
                        FilterChip(selected = direction == dir, onClick = { direction = dir }, label = { Text(label) })
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Valor (ex.: 45,90)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = counterparty,
                    onValueChange = { counterparty = it },
                    label = { Text("Descrição / estabelecimento") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = JotaShapes.control,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Data: ${JotaAppState.formatShortDatePtBr(occurredAtMs)}")
                }
                if (activeAccounts.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = accountExpanded,
                        onExpandedChange = { accountExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedAccount?.let(::formatAccountLabel) ?: "Conta Principal",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Conta / cartão") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = accountExpanded,
                            onDismissRequest = { accountExpanded = false },
                        ) {
                            activeAccounts.forEach { acc ->
                                DropdownMenuItem(
                                    text = { Text(formatAccountLabel(acc)) },
                                    onClick = {
                                        selectedAccount = acc
                                        accountExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = selectedCategory?.name ?: "Automático (RuleEngine)",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Categoria") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Automático (RuleEngine)") },
                            onClick = {
                                selectedCategory = null
                                expanded = false
                            },
                        )
                        parentCategories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat.name) },
                                onClick = {
                                    selectedCategory = cat
                                    expanded = false
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Nota opcional") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cents = PtBrNormalizer.parsePositiveMoneyCents(amountText) ?: return@TextButton
                    if (counterparty.isBlank()) return@TextButton
                    onSave(
                        cents,
                        direction,
                        counterparty.trim(),
                        selectedCategory?.id,
                        notes.takeIf { it.isNotBlank() },
                        occurredAtMs,
                        selectedAccount?.id ?: JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                    )
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    if (showDatePicker) {
        JotaDatePickerDialog(
            initialEpochMs = occurredAtMs,
            onDismiss = { showDatePicker = false },
            onConfirm = { pickedMs ->
                occurredAtMs = pickedMs
                showDatePicker = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JotaDatePickerDialog(
    initialEpochMs: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val brOffset = ZoneOffset.ofHours(-3)
    val initialUtcMidnight = remember(initialEpochMs) {
        val localDate = Instant.ofEpochMilli(initialEpochMs).atOffset(brOffset).toLocalDate()
        localDate.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    }
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtcMidnight)

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val selectedUtc = pickerState.selectedDateMillis ?: initialUtcMidnight
                    val pickedDate: LocalDate = Instant.ofEpochMilli(selectedUtc).atZone(ZoneOffset.UTC).toLocalDate()
                    val anchoredNoonBr = pickedDate.atTime(12, 0).toInstant(brOffset).toEpochMilli()
                    onConfirm(anchoredNoonBr)
                },
            ) { Text("Confirmar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        },
    ) {
        DatePicker(state = pickerState)
    }
}
