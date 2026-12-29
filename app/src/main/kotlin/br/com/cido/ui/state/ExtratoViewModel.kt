package br.com.cido.ui.state

import androidx.room.withTransaction
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import br.com.cido.core.data.local.dao.ExtratoCountsRow
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.Purchase
import br.com.cido.core.data.repository.PaymentLedger
import br.com.cido.core.data.repository.PurchaseEdit
import br.com.cido.core.data.repository.PurchaseEditor
import br.com.cido.core.domain.model.DuplicateStatus
import br.com.cido.core.domain.model.RuleExplanation
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.receipt.ParsedFullReceipt
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.widget.CidoBalanceWidgetProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalCoroutinesApi::class)
class ExtratoViewModel(
    private val container: AppContainer,
    private val savedStateHandle: SavedStateHandle,
    private val messageBus: UiMessageBus,
) : ViewModel() {
    private val dbGen = container.databaseGeneration
    val paymentReview by lazy { PaymentReviewController(container, viewModelScope) }

    fun reviewPurchasePayment(transactionId: String) {
        paymentReview.prepare {
            val tx = withDatabaseAccess(container) {
                requireNotNull(container.database.transactionDao().getById(transactionId)) { "Compra não encontrada." }
            }
            PaymentReviewRequest("Conciliar pagamento", tx.amountCents, TransactionDirection.valueOf(tx.direction),
                tx.occurredAtEpochMs, fixedAccountId = tx.accountId, excludeTransactionId = tx.id, requireLink = true) { _, linked ->
                val canonical = withDatabaseAccess(container) {
                    PaymentLedger(container.database, container.repository).reconcilePurchase(tx.id, requireNotNull(linked),
                        container.clockProvider.nowEpochMs())
                }
                setDetailTargetTxId(canonical)
                runCatching { CidoBalanceWidgetProvider.requestUpdate(container.applicationContext) }
                "Pagamento conciliado. Itens e origens preservados; apenas uma despesa permanece no saldo."
            }
        }
    }

    private var editorEntry: Pair<String, ManualEntryController>? = null
    fun transactionEditor(id: String): ManualEntryController {
        editorEntry?.takeIf { it.first == id && !it.second.state.value.completed }?.let { return it.second }
        editorEntry?.second?.close()
        return ManualEntryController(container, messageBus, viewModelScope, editingId = id,
            updateExisting = { current, draft ->
                updateTransaction(current, requireNotNull(PtBrNormalizer.parsePositiveMoneyCents(draft.amountText)),
                    TransactionDirection.valueOf(draft.direction), draft.occurredAtMs, draft.counterparty,
                    requireNotNull(draft.categoryId), draft.subcategoryId, draft.notes, draft.createRule,
                    requireNotNull(draft.accountId), TaxDeductibleKind.fromStored(draft.taxKind), draft.taxIdText, draft.beneficiaryText)
            }, deleteExisting = { deleteTransaction(it) }).also { editorEntry = id to it }

    }


    val selectedFilterName: StateFlow<String> = savedStateHandle.getStateFlow(
        KEY_SELECTED_FILTER,
        DEFAULT_FILTER_NAME,
    )
    val searchQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")
    val selectedAccountId: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_SELECTED_ACCOUNT_ID, null)
    val recentFeedLimit: StateFlow<Int> = savedStateHandle.getStateFlow(
        KEY_FEED_LIMIT,
        CidoUiFormatters.DEFAULT_EXTRATO_PAGE_SIZE,
    )
    val detailTargetTxId: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_DETAIL_TARGET_TX_ID, null)

    val allAccounts: Flow<List<AccountEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.accountDao().observeAll()
    }
    val categories: Flow<List<CategoryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.categoryDao().observeActive()
    }
    val openDuplicates: Flow<List<DuplicateCandidateEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.duplicateCandidateDao().observeOpen()
    }
    val openShoppingSession: Flow<ShoppingSessionEntity?> = dbGen.flatMapDatabaseLatest(container) {
        container.database.shoppingSessionDao().observeCurrentOpen()
    }
    val openShoppingItems: Flow<List<ShoppingSessionItemEntity>> = openShoppingSession.flatMapDatabaseLatest(container) { session ->
        if (session == null) flowOf(emptyList()) else container.database.shoppingSessionDao().observeItems(session.id)
    }
    val transactions: Flow<List<TransactionEntity>> = dbGen
        .flatMapDatabaseLatest(container) { recentFeedLimit }
        .flatMapDatabaseLatest(container) { limit -> container.database.transactionDao().observeRecent(limit = limit) }

    fun setSelectedFilter(filterName: String) {
        savedStateHandle[KEY_SELECTED_FILTER] = filterName
    }

    fun setSearchQuery(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
    }

    fun setSelectedAccountId(accountId: String?) {
        savedStateHandle[KEY_SELECTED_ACCOUNT_ID] = accountId
    }

    fun setDetailTargetTxId(txId: String?) {
        savedStateHandle[KEY_DETAIL_TARGET_TX_ID] = txId
    }

    fun loadMoreTransactions(step: Int = CidoUiFormatters.DEFAULT_EXTRATO_PAGE_SIZE) {
        savedStateHandle[KEY_FEED_LIMIT] = recentFeedLimit.value + step.coerceAtLeast(50)
    }

    fun resetPagination() {
        savedStateHandle[KEY_FEED_LIMIT] = CidoUiFormatters.DEFAULT_EXTRATO_PAGE_SIZE
    }

    fun showMessage(message: String) = messageBus.showMessage(message)

    fun observeExtratoFeed(
        accountId: String?,
        statusFilter: String?,
        directionFilter: String?,
        rawQuery: String,
        matchingCategoryIds: List<String>,
        limit: Int,
    ): Flow<List<TransactionEntity>> = dbGen.flatMapDatabaseLatest(container) {
        val likeQuery = CidoUiFormatters.buildSqlLikePattern(rawQuery)
        val hasCategoryMatch = if (matchingCategoryIds.isNotEmpty()) 1 else 0
        val safeCategoryIds = matchingCategoryIds.ifEmpty { listOf("__none__") }
        container.database.transactionDao().observeExtratoFeed(
            accountId = accountId,
            statusFilter = statusFilter,
            directionFilter = directionFilter,
            likeQuery = likeQuery,
            hasCategoryMatch = hasCategoryMatch,
            matchingCategoryIds = safeCategoryIds,
            limit = limit.coerceAtLeast(CidoUiFormatters.DEFAULT_EXTRATO_PAGE_SIZE),
        )
    }

    fun observeExtratoCounts(
        accountId: String?,
        rawQuery: String,
        matchingCategoryIds: List<String>,
    ): Flow<ExtratoCountsRow> = dbGen.flatMapDatabaseLatest(container) {
        val likeQuery = CidoUiFormatters.buildSqlLikePattern(rawQuery)
        val hasCategoryMatch = if (matchingCategoryIds.isNotEmpty()) 1 else 0
        val safeCategoryIds = matchingCategoryIds.ifEmpty { listOf("__none__") }
        container.database.transactionDao().observeExtratoCounts(
            accountId = accountId,
            likeQuery = likeQuery,
            hasCategoryMatch = hasCategoryMatch,
            matchingCategoryIds = safeCategoryIds,
        )
    }

    suspend fun listTransactionsByIds(ids: List<String>): List<TransactionEntity> = withDatabaseAccess(container) {
        if (ids.isEmpty()) return@withDatabaseAccess emptyList()
        ids.distinct().chunked(500).flatMap { chunk ->
            container.database.transactionDao().listByIds(chunk)
        }
    }

    suspend fun getTransactionById(id: String): TransactionEntity? = withDatabaseAccess(container) {
        container.database.transactionDao().listByIds(listOf(id)).firstOrNull()
    }

    suspend fun listTransactionSources(transactionId: String): List<TransactionSourceEntity> =
        withDatabaseAccess(container) {
            container.database.transactionSourceDao().listForTransaction(transactionId)
        }

    suspend fun updateTransaction(
        transaction: TransactionEntity,
        amountCents: Long,
        direction: TransactionDirection,
        occurredAtEpochMs: Long,
        counterpartyRaw: String,
        categoryId: String,
        subcategoryId: String?,
        notes: String?,
        createLearnedRule: Boolean,
        accountId: String = transaction.accountId,
        taxDeductibleKind: TaxDeductibleKind? = TaxDeductibleKind.fromStored(transaction.taxDeductibleKind),
        providerTaxId: String? = transaction.providerTaxId,
        taxBeneficiaryName: String? = transaction.taxBeneficiaryName,
    ) = withDatabaseAccess(container) {
        require(amountCents > 0L) { "amountCents must be positive" }
        val cleanCounterparty = counterpartyRaw.trim().ifEmpty { transaction.counterpartyRaw }
        val counterpartyNorm = PtBrNormalizer.normalizeCounterparty(cleanCounterparty)
        val now = container.clockProvider.nowEpochMs()
        val categoryChanged = categoryId != transaction.categoryId || subcategoryId != transaction.subcategoryId
        val explanationJson = if (categoryChanged) {
            CidoRepository.encodeExplanationJson(
                RuleExplanation(
                    ruleId = null,
                    source = RuleSource.MANUAL_OVERRIDE,
                    matchedToken = null,
                    reasonText = "Editado manualmente.",
                ),
            )
        } else {
            transaction.explanationJson
        }
        val effectiveTaxKind = if (direction == TransactionDirection.EXPENSE) taxDeductibleKind else null
        val effectiveBeneficiary = if (effectiveTaxKind != null) {
            taxBeneficiaryName?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val removedDeductionByDirection =
            transaction.taxDeductibleKind != null && direction != TransactionDirection.EXPENSE
        val cleanTaxId = BrazilianTaxIdValidator.sanitizeIfValid(providerTaxId)
        container.database.withTransaction {
            require(container.database.accountDao().getById(accountId)?.isArchived == false) { "Esta conta não está ativa. Escolha outra conta ou cartão." }
            container.database.transactionDao().updateDetails(
                id = transaction.id,
                accountId = accountId,
                amountCents = amountCents,
                direction = direction.name,
                occurredAtEpochMs = occurredAtEpochMs,
                counterpartyRaw = cleanCounterparty,
                counterpartyNorm = counterpartyNorm,
                categoryId = categoryId,
                subcategoryId = subcategoryId,
                notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                explanationJson = explanationJson,
                updatedAt = now,
                taxDeductibleKind = effectiveTaxKind?.name,
                providerTaxId = cleanTaxId,
                taxBeneficiaryName = effectiveBeneficiary,
            )
            if (createLearnedRule && counterpartyNorm.isNotBlank()) {
                container.repository.recordLearnedRule(
                    pattern = counterpartyNorm,
                    categoryId = categoryId,
                    subcategoryId = subcategoryId,
                    source = RuleSource.USER,
                    priority = 100,
                    nowEpochMs = now,
                )
            }
        }
        messageBus.showMessage(
            when {
                removedDeductionByDirection && createLearnedRule ->
                    "Lançamento atualizado, dedução removida (não é despesa) e regra salva."
                removedDeductionByDirection ->
                    "Lançamento atualizado. Classificação dedutível removida por não ser despesa."
                createLearnedRule ->
                    "Lançamento atualizado e regra salva."
                else ->
                    "Lançamento atualizado."
            },
        )
        runCatching { CidoBalanceWidgetProvider.requestUpdate(container.applicationContext) }
    }

    suspend fun deleteTransaction(transactionId: String) = withDatabaseAccess(container) {
        container.database.transactionDao().deleteById(transactionId)
        messageBus.showMessage("Lançamento excluído.")
        runCatching { CidoBalanceWidgetProvider.requestUpdate(container.applicationContext) }
    }

    suspend fun reclassifyTransaction(
        transaction: TransactionEntity,
        newCategoryId: String,
        newSubcategoryId: String?,
        createLearnedRule: Boolean,
    ) = withDatabaseAccess(container) {
        val now = container.clockProvider.nowEpochMs()
        val explanationJson = CidoRepository.encodeExplanationJson(
            RuleExplanation(
                ruleId = null,
                source = RuleSource.MANUAL_OVERRIDE,
                matchedToken = null,
                reasonText = "Categoria ajustada manualmente.",
            ),
        )
        container.database.transactionDao().updateCategory(
            id = transaction.id,
            categoryId = newCategoryId,
            subcategoryId = newSubcategoryId,
            explanationJson = explanationJson,
            updatedAt = now,
        )
        if (createLearnedRule && transaction.counterpartyNorm.isNotBlank()) {
            container.repository.recordLearnedRule(
                pattern = transaction.counterpartyNorm,
                categoryId = newCategoryId,
                subcategoryId = newSubcategoryId,
                source = RuleSource.USER,
                priority = 100,
                nowEpochMs = now,
            )
        }
        messageBus.showMessage(
            if (createLearnedRule) "Categoria atualizada e regra salva." else "Categoria atualizada.",
        )
    }

    suspend fun mergeDuplicate(candidateId: String, keepPrimary: Boolean = true) = withDatabaseAccess(container) {
        container.repository.mergeDuplicatePair(candidateId, keepPrimary)
        messageBus.showMessage("Lançamentos mesclados sem perda de origem.")
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun resolveDuplicate(candidateId: String, resolution: DuplicateStatus) = withDatabaseAccess(container) {
        container.repository.resolveDuplicateStatus(candidateId, resolution)
        when (resolution) {
            DuplicateStatus.KEPT_BOTH -> messageBus.showMessage("Ambos os lançamentos foram mantidos.")
            DuplicateStatus.IGNORED -> messageBus.showMessage("Sugestão ignorada.")
            else -> Unit
        }
    }

    private fun purchaseEditor(): PurchaseEditor = PurchaseEditor(container.database)

    suspend fun loadPurchase(txId: String): Purchase? = withDatabaseAccess(container) {
        purchaseEditor().load(txId)
    }

    suspend fun changePurchase(before: Purchase, itemId: String?, edit: PurchaseEdit?) =
        withDatabaseAccess(container) {
            purchaseEditor().change(before, itemId, edit)
            CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        }

    suspend fun applyReceiptToPurchase(
        before: Purchase,
        receipt: ParsedFullReceipt,
        accessKey: String?,
    ) = withDatabaseAccess(container) {
        purchaseEditor().applyReceipt(before, receipt, accessKey)
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun buildFinancialReport(period: ReportPeriod): FinancialReportData =
        withDatabaseAccess(container) { FinancialReportService.buildFinancialReport(container.database, period) }

    companion object {
        const val DEFAULT_FILTER_NAME = "ALL"
        const val KEY_SELECTED_FILTER = "extrato_filter"
        const val KEY_SEARCH_QUERY = "extrato_search_query"
        const val KEY_SELECTED_ACCOUNT_ID = "extrato_account_id"
        const val KEY_FEED_LIMIT = "extrato_feed_limit"
        const val KEY_DETAIL_TARGET_TX_ID = "extrato_detail_tx_id"
    }
}
