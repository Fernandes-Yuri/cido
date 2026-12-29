package br.com.cido.ui.extrato

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.designsystem.components.CidoSurfaceCard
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import br.com.cido.ui.state.TransactionDraft
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import br.com.cido.core.data.local.dao.ExtratoCountsRow
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.designsystem.components.DuplicateComparisonCard
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.components.RuleBadge
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.DuplicateStatus
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.ui.contas.formatAccountLabel
import br.com.cido.ui.consultor.ExportReportSheet
import br.com.cido.ui.resumo.OpenShoppingListCard
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.ExtratoViewModel

enum class ExtratoFilter(val label: String) {
    ALL("Todos"),
    REVIEW("Pendentes"),
    DUPLICATES("Duplicatas"),
    INCOME("Receitas"),
    EXPENSE("Despesas"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtratoScreen(
    onAdd: () -> Unit,
    onScan: () -> Unit,
    onSyncReceipt: (String) -> Unit,
    viewModel: ExtratoViewModel,
    yearMonth: String,
    hideBalances: Boolean,
    onContinueShoppingList: () -> Unit = {},
    onReviewShoppingList: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val semantics = CidoTheme.semantics
    val accounts by viewModel.allAccounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val categories by viewModel.categories.collectAsStateWithLifecycle(initialValue = emptyList())
    val openDuplicates by viewModel.openDuplicates.collectAsStateWithLifecycle(initialValue = emptyList())
    val openShoppingSession by viewModel.openShoppingSession.collectAsStateWithLifecycle(initialValue = null)
    val openShoppingItems by viewModel.openShoppingItems.collectAsStateWithLifecycle(initialValue = emptyList())
    val selectedFilterName by viewModel.selectedFilterName.collectAsStateWithLifecycle()
    val selectedFilter = remember(selectedFilterName) {
        runCatching { ExtratoFilter.valueOf(selectedFilterName) }.getOrDefault(ExtratoFilter.ALL)
    }
    val onSelectFilter: (ExtratoFilter) -> Unit = { viewModel.setSelectedFilter(it.name) }
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedAccountId by viewModel.selectedAccountId.collectAsStateWithLifecycle()
    val detailTargetTxId by viewModel.detailTargetTxId.collectAsStateWithLifecycle()
    val accountMap = remember(accounts) { accounts.associateBy { it.id } }
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    var showExportSheet by remember { mutableStateOf(false) }

    val onMergeDuplicate: (String) -> Unit = { id -> scope.launch { viewModel.mergeDuplicate(id) } }
    val onResolveDuplicate: (String, DuplicateStatus) -> Unit = { id, res ->
        scope.launch { viewModel.resolveDuplicate(id, res) }
    }

    val feedLimit by viewModel.recentFeedLimit.collectAsStateWithLifecycle()
    val matchingCategoryIds = remember(searchQuery, categories) {
        val normQuery = PtBrNormalizer.stripAccents(searchQuery).lowercase().trim()
        if (normQuery.isEmpty()) {
            emptyList()
        } else {
            categories.filter { cat ->
                PtBrNormalizer.stripAccents(cat.name).lowercase().contains(normQuery)
            }.map { it.id }
        }
    }
    val statusFilter = if (selectedFilter == ExtratoFilter.REVIEW) TransactionStatus.PENDING_REVIEW.name else null
    val directionFilter = when (selectedFilter) {
        ExtratoFilter.INCOME -> TransactionDirection.INCOME.name
        ExtratoFilter.EXPENSE -> TransactionDirection.EXPENSE.name
        else -> null
    }
    val filteredTxs by remember(viewModel, selectedAccountId, statusFilter, directionFilter, searchQuery, matchingCategoryIds, feedLimit) {
        if (selectedFilter == ExtratoFilter.DUPLICATES) {
            kotlinx.coroutines.flow.flowOf(emptyList())
        } else {
            viewModel.observeExtratoFeed(
                accountId = selectedAccountId,
                statusFilter = statusFilter,
                directionFilter = directionFilter,
                rawQuery = searchQuery,
                matchingCategoryIds = matchingCategoryIds,
                limit = feedLimit,
            )
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val counts by remember(viewModel, selectedAccountId, searchQuery, matchingCategoryIds) {
        viewModel.observeExtratoCounts(
            accountId = selectedAccountId,
            rawQuery = searchQuery,
            matchingCategoryIds = matchingCategoryIds,
        )
    }.collectAsStateWithLifecycle(initialValue = ExtratoCountsRow(0, 0, 0, 0))

    var duplicateTxMap by remember { mutableStateOf<Map<String, TransactionEntity>>(emptyMap()) }
    LaunchedEffect(openDuplicates) {
        val ids = openDuplicates.flatMap { listOf(it.primaryTxId, it.candidateTxId) }.distinct()
        duplicateTxMap = if (ids.isEmpty()) {
            emptyMap()
        } else {
            viewModel.listTransactionsByIds(ids).associateBy { it.id }
        }
    }
    val matchingDuplicates = remember(duplicateTxMap, openDuplicates, searchQuery, selectedAccountId, accountMap, categoryMap) {
        val query = PtBrNormalizer.stripAccents(searchQuery).lowercase().trim()
        openDuplicates.filter { dup ->
            val p = duplicateTxMap[dup.primaryTxId]
            val c = duplicateTxMap[dup.candidateTxId]
            val list = listOfNotNull(p, c)
            list.any { tx ->
                (selectedAccountId == null || tx.accountId == selectedAccountId) &&
                    (query.isEmpty() || listOfNotNull(
                        tx.counterpartyNorm,
                        tx.counterpartyRaw,
                        tx.notes,
                        accountMap[tx.accountId]?.name,
                        categoryMap[tx.categoryId]?.name,
                    ).any { PtBrNormalizer.stripAccents(it).lowercase().contains(query) })
            }
        }
    }
    val activeFilterTotal = when (selectedFilter) {
        ExtratoFilter.ALL -> counts.total_all
        ExtratoFilter.REVIEW -> counts.total_review
        ExtratoFilter.INCOME -> counts.total_income
        ExtratoFilter.EXPENSE -> counts.total_expense
        ExtratoFilter.DUPLICATES -> matchingDuplicates.size
    }
    val defaultOffset = remember { br.com.cido.core.domain.time.SystemClockProvider.currentOffset() }
    val today = remember { br.com.cido.core.domain.time.SystemClockProvider.today() }
    val days = remember(filteredTxs) {
        filteredTxs.sortedByDescending { it.occurredAtEpochMs }.groupBy { tx ->
            val txOffset = runCatching { ZoneOffset.ofTotalSeconds(tx.zoneOffsetMinutes * 60) }
                .getOrDefault(defaultOffset)
            Instant.ofEpochMilli(tx.occurredAtEpochMs).atOffset(txOffset).toLocalDate()
        }
    }

    LazyColumn(
        modifier = Modifier.testTag("extrato-list")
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Extrato", Modifier.weight(1f), style = CidoTextStyles.headline, color = neutrals.textPrimary)
                IconButton(onClick = { showExportSheet = true }) {
                    Icon(CidoIcons.Import, "Exportar relatório PDF/CSV", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onAdd) {
                    Icon(CidoIcons.Add, "Mais opções de lançamento", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onScan) {
                    Icon(CidoIcons.Scan, "Escanear etiqueta (OCR)", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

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

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = viewModel::setSearchQuery,
                placeholder = { Text("Buscar nome, descrição ou categoria") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExtratoFilter.entries.forEach { filter ->
                    val count = when (filter) {
                        ExtratoFilter.ALL -> counts.total_all
                        ExtratoFilter.REVIEW -> counts.total_review
                        ExtratoFilter.INCOME -> counts.total_income
                        ExtratoFilter.EXPENSE -> counts.total_expense
                        ExtratoFilter.DUPLICATES -> matchingDuplicates.size
                    }
                    FilterChip(selected = selectedFilter == filter, onClick = { onSelectFilter(filter) },
                        label = { Text("${filter.label} · $count") }, shape = CircleShape)
                }
            }
            if (accounts.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = selectedAccountId == null, onClick = { viewModel.setSelectedAccountId(null) },
                        label = { Text("Todas as contas") }, shape = CircleShape)
                    accounts.forEach { account ->
                        FilterChip(selected = selectedAccountId == account.id, onClick = {
                            viewModel.setSelectedAccountId(account.id.takeUnless { it == selectedAccountId })
                        }, label = { Text(formatAccountLabel(account)) }, shape = CircleShape)
                    }
                }
            }
        }

        if (selectedFilter == ExtratoFilter.DUPLICATES) {
            if (matchingDuplicates.isEmpty()) {
                item {
                    Text(
                        "Nenhuma duplicata aguardando revisão.",
                        style = CidoTextStyles.body,
                        color = neutrals.textSecondary,
                    )
                }
            } else {
                items(matchingDuplicates, key = { it.id }) { dup ->
                    val primary = duplicateTxMap[dup.primaryTxId]
                    val candidate = duplicateTxMap[dup.candidateTxId]
                    if (primary != null && candidate != null) {
                        DuplicateComparisonCard(
                            primaryTitle = primary.counterpartyRaw,
                            primarySubtitle = CidoUiFormatters.formatShortDatePtBr(primary.occurredAtEpochMs),
                            candidateTitle = candidate.counterpartyRaw,
                            candidateSubtitle = CidoUiFormatters.formatShortDatePtBr(candidate.occurredAtEpochMs),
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
                    style = CidoTextStyles.body,
                    color = neutrals.textSecondary,
                )
            }
        } else {
            days.forEach { (day, entries) ->
                item(key = "day-$day") {
                    val label = when (day) {
                        today -> "Hoje"
                        today.minusDays(1) -> "Ontem"
                        else -> day.format(java.time.format.DateTimeFormatter.ofPattern(
                            if (day.year == today.year) "d MMM" else "d MMM yyyy", java.util.Locale.forLanguageTag("pt-BR"),
                        ))
                    }
                    Text(label, style = CidoTextStyles.title, color = neutrals.textPrimary)
                }
                items(entries.chunked(12), key = { "group-${it.first().id}" }) { chunk ->
                    CidoSurfaceCard {
                        chunk.forEachIndexed { index, tx ->
                            if (index != 0) HorizontalDivider(color = neutrals.borderHairline)
                            val category = categoryMap[tx.categoryId]
                            val (sign, color) = when (tx.direction) {
                                TransactionDirection.INCOME.name -> "+" to semantics.income
                                TransactionDirection.TRANSFER.name -> "" to semantics.neutralInfo
                                else -> "−" to semantics.expense
                            }
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { viewModel.setDetailTargetTxId(tx.id) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(CidoIcons.category(category?.parentId ?: tx.categoryId), null,
                                    Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(8.dp).size(18.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                Column(Modifier.weight(1f)) {
                                    Text(tx.counterpartyRaw, style = CidoTextStyles.body, maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text(listOfNotNull(category?.name, accountMap[tx.accountId]?.let(::formatAccountLabel))
                                        .joinToString(" · "), style = CidoTextStyles.label, color = neutrals.textSecondary)
                                    if (tx.status == TransactionStatus.PENDING_REVIEW.name) {
                                        RuleBadge(source = RuleSource.FALLBACK, label = "Revisar")
                                    } else if (tx.status == TransactionStatus.IGNORED.name) {
                                        Text("Ignorado", style = CidoTextStyles.label, color = neutrals.textSecondary)
                                    }
                                }
                                MoneyText(tx.amountCents, hideBalances, signPrefix = sign, color = color)
                            }
                        }
                    }
                }
            }
            if (filteredTxs.size < activeFilterTotal) {
                item(key = "extrato-load-more") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        Text(
                            "Mostrando ${filteredTxs.size} de $activeFilterTotal lançamentos",
                            style = CidoTextStyles.label,
                            color = neutrals.textSecondary,
                        )
                        OutlinedButton(
                            onClick = { viewModel.loadMoreTransactions() },
                            shape = CidoShapes.control,
                            modifier = Modifier.fillMaxWidth().heightIn(min = CidoSpacing.minTouchTarget),
                        ) { Text("Carregar mais lançamentos") }
                    }
                }
            }
        }
    }

    br.com.cido.ui.contas.PaymentReviewDialog(viewModel.paymentReview, hideBalances)

    detailTargetTxId?.let { txId ->
        var loaded by remember(txId) { mutableStateOf(false) }
        var tx by remember(txId) { mutableStateOf<TransactionEntity?>(filteredTxs.firstOrNull { it.id == txId }) }
        var purchase by remember(txId) { mutableStateOf<br.com.cido.core.data.repository.Purchase?>(null) }
        LaunchedEffect(txId) {
            if (tx == null) tx = viewModel.getTransactionById(txId)
            purchase = viewModel.loadPurchase(txId)
            loaded = true
        }
        val linked = purchase
        val currentTx = tx
        if (linked != null) {
            PurchaseDialog(
                initial = linked,
                masked = hideBalances,
                onChangePurchase = viewModel::changePurchase,
                onReloadPurchase = viewModel::loadPurchase,
                close = { viewModel.setDetailTargetTxId(null) },
                onSyncReceipt = onSyncReceipt,
                onReconcilePayment = viewModel::reviewPurchasePayment,
            )
        } else if (loaded && currentTx != null) {
            TransactionDetailDialog(
                viewModel = viewModel,
                transaction = currentTx,
                accounts = accounts,
                categories = categories,
                hideBalances = hideBalances,
                onDismiss = { viewModel.setDetailTargetTxId(null) },
                onSave = { amountCents, direction, occurredAtEpochMs, counterpartyRaw, catId, subId, notes, saveRule, accId, taxKind, taxId, beneficiary ->
                    scope.launch {
                        viewModel.updateTransaction(
                            currentTx, amountCents, direction, occurredAtEpochMs, counterpartyRaw, catId, subId, notes, saveRule, accId,
                            taxKind, taxId, beneficiary,
                        )
                    }
                    viewModel.setDetailTargetTxId(null)
                },
                onDelete = {
                    scope.launch { viewModel.deleteTransaction(currentTx.id) }
                    viewModel.setDetailTargetTxId(null)
                },
            )
        } else if (loaded && currentTx == null) {
            LaunchedEffect(txId) { viewModel.setDetailTargetTxId(null) }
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TransactionDetailDialog(
    viewModel: ExtratoViewModel,
    transaction: TransactionEntity,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    hideBalances: Boolean,
    onDismiss: () -> Unit,
    onSave: (Long, TransactionDirection, Long, String, String, String?, String?, Boolean, String, TaxDeductibleKind?, String?, String?) -> Unit,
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
    var taxKind by remember(transaction.id) { mutableStateOf(TaxDeductibleKind.fromStored(transaction.taxDeductibleKind)) }
    var taxIdText by remember(transaction.id) { mutableStateOf(transaction.providerTaxId?.let(BrazilianTaxIdValidator::format).orEmpty()) }
    var beneficiaryText by remember(transaction.id) { mutableStateOf(transaction.taxBeneficiaryName.orEmpty()) }
    var showTaxSection by remember(transaction.id) { mutableStateOf(transaction.taxDeductibleKind != null || !transaction.providerTaxId.isNullOrBlank()) }
    val explanation = remember(transaction.explanationJson) {
        transaction.explanationJson?.let(CidoUiFormatters::decodeReasonText)
    }

    LaunchedEffect(transaction.id) {
        sources = viewModel.listTransactionSources(transaction.id)
    }

    val parsedAmountCents = PtBrNormalizer.parsePositiveMoneyCents(amountText)
    val canSave = parsedAmountCents != null && counterpartyText.isNotBlank() && selectedCategory != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar lançamento") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                MoneyText(transaction.amountCents, hideBalances, style = CidoTextStyles.title)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    listOf(
                        TransactionDirection.EXPENSE to "Saída",
                        TransactionDirection.INCOME to "Entrada",
                        TransactionDirection.TRANSFER to "Transf.",
                    ).forEach { (dir, label) ->
                        FilterChip(
                            selected = direction == dir,
                            onClick = {
                                direction = dir
                                if (dir != TransactionDirection.EXPENSE) {
                                    showTaxSection = false
                                    taxKind = null
                                    beneficiaryText = ""
                                }
                            },
                            label = { Text(label) },
                        )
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
                    shape = CidoShapes.control,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Data: ${CidoUiFormatters.formatShortDatePtBr(occurredAtMs)}")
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
                if (direction == TransactionDirection.EXPENSE) {
                    TextButton(onClick = { showTaxSection = !showTaxSection }) {
                        Text(if (showTaxSection) "Ocultar Imposto de Renda" else "Imposto de Renda (dedutível)")
                    }
                    if (showTaxSection) {
                        TaxDeductibleFields(
                            selectedKind = taxKind,
                            onSelectKind = { taxKind = it },
                            providerTaxId = taxIdText,
                            onProviderTaxIdChange = { taxIdText = it },
                            beneficiary = beneficiaryText,
                            onBeneficiaryChange = { beneficiaryText = it },
                        )
                    }
                } else if (transaction.taxDeductibleKind != null) {
                    Text(
                        "A classificação dedutível de IRPF será removida ao salvar, pois apenas despesas podem ser dedutíveis.",
                        style = CidoTextStyles.label,
                        color = CidoTheme.semantics.warning,
                    )
                }
                if (explanation != null) {
                    Text(
                        "Por que? ${explanation.reasonText}",
                        style = CidoTextStyles.label,
                        color = CidoTheme.neutrals.textSecondary,
                    )
                }
                if (sources.isNotEmpty()) {
                    Text(
                        "Origens: ${sources.joinToString { it.sourceType }}",
                        style = CidoTextStyles.monoMeta,
                        color = CidoTheme.neutrals.textSecondary,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = createRule, onCheckedChange = { createRule = it })
                    Text("Lembrar para lançamentos iguais", style = CidoTextStyles.body)
                }
                TextButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text("Excluir lançamento", color = CidoTheme.semantics.expense)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val cents = parsedAmountCents ?: return@TextButton
                    val cat = selectedCategory ?: return@TextButton
                    val effectiveTaxKind = if (direction == TransactionDirection.EXPENSE) taxKind else null
                    val effectiveBeneficiary = if (effectiveTaxKind != null) beneficiaryText.takeIf { it.isNotBlank() } else null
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
                        effectiveTaxKind,
                        taxIdText.takeIf { it.isNotBlank() },
                        effectiveBeneficiary,
                    )
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )

    if (showDatePicker) {
        CidoDatePickerDialog(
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
                ) { Text("Excluir", color = CidoTheme.semantics.expense) }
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
    draft: TransactionDraft,
    onDraftChange: (TransactionDraft) -> Unit,
    saving: Boolean,
    persisted: Boolean,
    errorMessage: String?,
    inaccessible: Boolean,
    onDiscard: () -> Unit,
    onSave: (Long, TransactionDirection, String, String?, String?, Long, String, TaxDeductibleKind?, String?, String?) -> Unit,
) {
    val activeAccounts = remember(accounts) { accounts.filterNot { it.isArchived } }
    val parentCategories = remember(categories) { categories.filter { it.parentId == null } }
    val amountText = draft.amountText
    val counterparty = draft.counterparty
    val notes = draft.notes
    val direction = TransactionDirection.valueOf(draft.direction)
    val occurredAtMs = draft.occurredAtMs
    val selectedAccount = if (draft.accountId == null) activeAccounts.firstOrNull()
        else activeAccounts.firstOrNull { it.id == draft.accountId }
    val selectedCategory = parentCategories.firstOrNull { it.id == draft.categoryId }
    val taxKind = TaxDeductibleKind.fromStored(draft.taxKind)
    val taxIdText = draft.taxIdText
    val beneficiaryText = draft.beneficiaryText
    val showTaxSection = draft.showTaxSection
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var accountExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Novo lançamento") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                Text(if (saving) "Salvando lançamento..."
                    else if (persisted) "Rascunho protegido neste aparelho por até 7 dias."
                    else "Rascunho em edição neste aparelho...", style = CidoTextStyles.label)
                errorMessage?.let { Text(it, color = CidoTheme.semantics.warning) }
                if (activeAccounts.isEmpty()) Text("Crie ou reative uma conta/cartão antes de salvar.")
                if (draft.accountId != null && selectedAccount == null) Text("A conta do rascunho não está ativa. Escolha outra conta ou cartão.")
                TextButton(onClick = onDiscard, enabled = !saving) { Text("Descartar rascunho") }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    listOf(
                        TransactionDirection.EXPENSE to "Saída",
                        TransactionDirection.INCOME to "Entrada",
                        TransactionDirection.TRANSFER to "Transf.",
                    ).forEach { (dir, label) ->
                        FilterChip(
                            selected = direction == dir,
                            onClick = {
                                onDraftChange(draft.copy(direction = dir.name,
                                    showTaxSection = if (dir == TransactionDirection.EXPENSE) showTaxSection else false,
                                    taxKind = if (dir == TransactionDirection.EXPENSE) draft.taxKind else null,
                                    beneficiaryText = if (dir == TransactionDirection.EXPENSE) beneficiaryText else ""))
                            },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { onDraftChange(draft.copy(amountText = it)) },
                    label = { Text("Valor (ex.: 45,90)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = counterparty,
                    onValueChange = { onDraftChange(draft.copy(counterparty = it)) },
                    label = { Text("Descrição / estabelecimento") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = CidoShapes.control,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Data: ${CidoUiFormatters.formatShortDatePtBr(occurredAtMs)}")
                }
                if (activeAccounts.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = accountExpanded,
                        onExpandedChange = { accountExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedAccount?.let(::formatAccountLabel) ?: "Escolha uma conta ativa",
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
                                        onDraftChange(draft.copy(accountId = acc.id))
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
                                onDraftChange(draft.copy(categoryId = null))
                                expanded = false
                            },
                        )
                        parentCategories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat.name) },
                                onClick = {
                                    onDraftChange(draft.copy(categoryId = cat.id))
                                    expanded = false
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { onDraftChange(draft.copy(notes = it)) },
                    label = { Text("Nota opcional") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (direction == TransactionDirection.EXPENSE) {
                    TextButton(onClick = { onDraftChange(draft.copy(showTaxSection = !showTaxSection)) }) {
                        Text(if (showTaxSection) "Ocultar Imposto de Renda" else "Imposto de Renda (dedutível)")
                    }
                    if (showTaxSection) {
                        TaxDeductibleFields(
                            selectedKind = taxKind,
                            onSelectKind = { onDraftChange(draft.copy(taxKind = it?.name)) },
                            providerTaxId = taxIdText,
                            onProviderTaxIdChange = { onDraftChange(draft.copy(taxIdText = it)) },
                            beneficiary = beneficiaryText,
                            onBeneficiaryChange = { onDraftChange(draft.copy(beneficiaryText = it)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && !inaccessible && selectedAccount != null,
                onClick = {
                    val cents = PtBrNormalizer.parsePositiveMoneyCents(amountText) ?: return@TextButton
                    if (counterparty.isBlank()) return@TextButton
                    val effectiveTaxKind = if (direction == TransactionDirection.EXPENSE) taxKind else null
                    val effectiveBeneficiary = if (effectiveTaxKind != null) beneficiaryText.takeIf { it.isNotBlank() } else null
                    onSave(
                        cents,
                        direction,
                        counterparty.trim(),
                        selectedCategory?.id,
                        notes.takeIf { it.isNotBlank() },
                        occurredAtMs,
                        selectedAccount?.id ?: CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                        effectiveTaxKind,
                        taxIdText.takeIf { it.isNotBlank() },
                        effectiveBeneficiary,
                    )
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Fechar e manter rascunho") } },
    )

    if (showDatePicker) {
        CidoDatePickerDialog(
            initialEpochMs = occurredAtMs,
            onDismiss = { showDatePicker = false },
            onConfirm = { pickedMs ->
                onDraftChange(draft.copy(occurredAtMs = pickedMs))
                showDatePicker = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CidoDatePickerDialog(
    initialEpochMs: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val localOffset = remember(initialEpochMs) {
        br.com.cido.core.domain.time.SystemClockProvider.currentOffset(initialEpochMs)
    }
    val initialUtcMidnight = remember(initialEpochMs, localOffset) {
        val localDate = Instant.ofEpochMilli(initialEpochMs).atOffset(localOffset).toLocalDate()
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
                    val anchoredNoon = pickedDate.atTime(12, 0).atZone(br.com.cido.core.domain.time.SystemClockProvider.zoneId()).toInstant().toEpochMilli()
                    onConfirm(anchoredNoon)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaxDeductibleFields(
    selectedKind: TaxDeductibleKind?,
    onSelectKind: (TaxDeductibleKind?) -> Unit,
    providerTaxId: String,
    onProviderTaxIdChange: (String) -> Unit,
    beneficiary: String,
    onBeneficiaryChange: (String) -> Unit,
) {
    val taxIdInvalid = providerTaxId.isNotBlank() && !BrazilianTaxIdValidator.isValid(providerTaxId)
    Column(verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
        ) {
            FilterChip(
                selected = selectedKind == null,
                onClick = { onSelectKind(null) },
                label = { Text("Não dedutível") },
            )
            TaxDeductibleKind.entries.forEach { kind ->
                FilterChip(
                    selected = selectedKind == kind,
                    onClick = { onSelectKind(kind) },
                    label = { Text(kind.labelPtBr) },
                )
            }
        }
        if (selectedKind != null) {
            OutlinedTextField(
                value = providerTaxId,
                onValueChange = onProviderTaxIdChange,
                label = { Text("CPF/CNPJ do prestador (opcional)") },
                isError = taxIdInvalid,
                supportingText = if (taxIdInvalid) {
                    { Text("Dígito verificador inválido (não será gravado).") }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = beneficiary,
                onValueChange = onBeneficiaryChange,
                label = { Text("Beneficiário (padrão: Titular)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
