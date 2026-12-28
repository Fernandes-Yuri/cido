package br.com.cido.ui.state

import br.com.cido.core.domain.price.ProductNameConfidence
import androidx.room.withTransaction
import br.com.cido.core.domain.model.PricingTier
import br.com.cido.core.data.local.entity.CatalogProductEntity
import br.com.cido.core.data.local.entity.ProductPriceObservationEntity
import android.net.Uri
import br.com.cido.BuildConfig
import br.com.cido.core.data.importing.CsvImportMapping
import br.com.cido.core.data.importing.CsvInspection
import br.com.cido.core.data.importing.CsvParser
import br.com.cido.core.data.importing.OfxParseResult
import br.com.cido.core.data.importing.OfxParser
import br.com.cido.core.domain.account.AccountIdentifierMasker
import br.com.cido.core.domain.account.AccountLinkProfile
import br.com.cido.core.domain.account.AccountMatchResult
import br.com.cido.core.domain.account.AccountMatcher
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.dao.ExtratoCountsRow
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BackupHistoryEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.InstallmentPlanEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.domain.recurring.RecurrenceFrequency
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.recurring.RecurringReminderScheduler
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.MerchantRuleEntity
import br.com.cido.core.data.local.entity.NotificationAllowlistEntity
import br.com.cido.core.data.local.entity.ProductAliasEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TaxYearProfileEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.local.entity.TransactionSourceEntity
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.assistant.AssistantCategoryRef
import br.com.cido.core.domain.assistant.AssistantConversationContext
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.AssistantGoalRef
import br.com.cido.core.domain.assistant.AssistantTxRef
import br.com.cido.core.domain.assistant.PtBrAssistantNlu
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.domain.model.CategoryBudgetSnapshot
import br.com.cido.core.domain.model.CategoryKind
import br.com.cido.core.domain.model.DuplicateStatus
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.model.FinancialSnapshot
import br.com.cido.core.domain.model.GoalStatus
import br.com.cido.core.domain.model.OcrPriceCandidate
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.model.PriceKind
import br.com.cido.core.domain.model.RuleExplanation
import br.com.cido.core.domain.model.RuleMatchType
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.model.ShoppingSessionStatus
import br.com.cido.core.domain.model.SourceType
import br.com.cido.ui.onboarding.Appearance
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.model.TransactionSummaryItem
import br.com.cido.core.domain.json.CidoJson
import br.com.cido.core.domain.json.RuleExplanationJson
import br.com.cido.core.domain.json.SeenTutorialsJson
import br.com.cido.core.domain.json.StoredOcrCandidateJson
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.time.ClockProvider
import br.com.cido.core.domain.time.SystemClockProvider
import kotlinx.serialization.encodeToString
import br.com.cido.core.domain.price.DosageUnit
import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.ParsedProductIdentity
import br.com.cido.core.domain.price.ProductAliasRelation
import br.com.cido.core.domain.price.ProductAliasRule
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductMeasureSignature
import br.com.cido.core.domain.receipt.ParsedReceiptLineItem
import br.com.cido.core.domain.receipt.ReceiptDocumentParser
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.report.ReportTransactionInput
import br.com.cido.core.domain.report.TaxDossierBuilder
import br.com.cido.core.domain.report.TaxDossierData
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.core.vault.manager.PreparedVaultRestore
import br.com.cido.core.vault.manager.VaultExportResult
import br.com.cido.core.vault.manager.VaultRestoreResult
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.core.vault.provider.DriveProviderException
import br.com.cido.core.vault.provider.GoogleDriveAppDataProvider
import br.com.cido.core.vault.provider.LocalSafBackupProvider
import br.com.cido.di.AppContainer
import br.com.cido.importing.OfflineReceiptExtractor
import br.com.cido.nls.NlsDiagnosticEvent
import br.com.cido.nls.NlsDiagnosticLogStore
import br.com.cido.widget.CidoBalanceWidgetProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class ImportSummary(
    val inserted: Int,
    val discardedExact: Int,
    val probableDuplicates: Int,
    val skippedInvalid: Int,
)

data class PendingOfxImport(
    val parsed: OfxParseResult,
    val matchResult: AccountMatchResult,
    val suggestedAccountId: String?,
)

data class PendingCsvImport(
    val rawContent: String,
    val inspection: CsvInspection,
)

data class PriceHistoryContext(
    val history: List<HistoricalProductPrice> = emptyList(),
    val aliases: List<ProductAliasRule> = emptyList(),
    val knownUserBrands: Set<String> = emptySet(),
)

/**
 * Single real-data state controller bound directly to [AppContainer]'s SQLCipher Room database.
 * Zero mock or hardcoded financial records exist here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CidoAppState(
    private val container: AppContainer,
) {
    val purchaseEditor get() = br.com.cido.core.data.repository.PurchaseEditor(container.database)
    var receiptTarget: br.com.cido.core.data.repository.Purchase? = null
    fun refreshPurchaseWidget() = CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)

    private val _selectedYearMonth = MutableStateFlow(currentYearMonthIso())
    val selectedYearMonth: StateFlow<String> = _selectedYearMonth.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    // In-memory only: OAuth token is never written to SQLCipher or SharedPreferences.
    private val _driveAccessToken = MutableStateFlow<String?>(null)
    private val _isGoogleDriveConnected = MutableStateFlow(false)
    val isGoogleDriveConnected: StateFlow<Boolean> = _isGoogleDriveConnected.asStateFlow()

    private val readyDatabaseGeneration: Flow<Int> = _isReady
        .filter { it }
        .flatMapLatest { container.databaseGeneration }

    val profile: Flow<LocalProfileEntity?> = readyDatabaseGeneration.flatMapLatest {
        container.database.localProfileDao().observe()
    }
    val accounts: Flow<List<AccountEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.accountDao().observeActive()
    }
    val allAccounts: Flow<List<AccountEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.accountDao().observeAll()
    }
    val installmentPlans: Flow<List<InstallmentPlanEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.installmentDao().observeAllPlans()
    }
    val installmentEntries: Flow<List<InstallmentEntryEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.installmentDao().observeAllEntries()
    }
    val recurringBills: Flow<List<RecurringBillEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.recurringDao().observeAllBills()
    }
    val recurringOccurrences: Flow<List<RecurringOccurrenceEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.recurringDao().observeAllOccurrences()
    }
    val categories: Flow<List<CategoryEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.categoryDao().observeActive()
    }
    val allCategories: Flow<List<CategoryEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.categoryDao().observeAll()
    }
    val merchantRules: Flow<List<MerchantRuleEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.merchantRuleDao().observeAll()
    }
    private val _recentFeedLimit = MutableStateFlow(DEFAULT_EXTRATO_PAGE_SIZE)
    val recentFeedLimit: StateFlow<Int> = _recentFeedLimit.asStateFlow()

    val transactions: Flow<List<TransactionEntity>> = readyDatabaseGeneration
        .flatMapLatest { _recentFeedLimit }
        .flatMapLatest { limit -> container.database.transactionDao().observeRecent(limit = limit) }

    val totalNonMergedTransactionsCount: Flow<Int> = readyDatabaseGeneration.flatMapLatest {
        container.database.transactionDao().observeNonMergedCount(accountId = null)
    }

    fun loadMoreExtratoTransactions(step: Int = DEFAULT_EXTRATO_PAGE_SIZE) {
        _recentFeedLimit.value = _recentFeedLimit.value + step.coerceAtLeast(50)
    }

    fun resetExtratoPagination() {
        _recentFeedLimit.value = DEFAULT_EXTRATO_PAGE_SIZE
    }

    fun observeMonthWindowTransactions(yearMonthIso: String): Flow<List<TransactionEntity>> =
        readyDatabaseGeneration.flatMapLatest {
            val ym = YearMonth.parse(yearMonthIso)
            val prev = ym.minusMonths(1)
            val (prevStart, _) = monthBoundsUtc(prev)
            val (_, currEnd) = monthBoundsUtc(ym)
            val padStart = prevStart - FinancialReportBuilder.MAX_TZ_PADDING_MS
            val padEnd = currEnd + FinancialReportBuilder.MAX_TZ_PADDING_MS
            container.database.transactionDao().observeNonMergedInPeriod(padStart, padEnd)
        }

    fun observeSixMonthChartTransactions(yearMonthIso: String): Flow<List<TransactionEntity>> =
        readyDatabaseGeneration.flatMapLatest {
            val endYm = YearMonth.parse(yearMonthIso)
            val startYm = endYm.minusMonths(5)
            val (startMs, _) = monthBoundsUtc(startYm)
            val (_, endMs) = monthBoundsUtc(endYm)
            val padStart = startMs - FinancialReportBuilder.MAX_TZ_PADDING_MS
            val padEnd = endMs + FinancialReportBuilder.MAX_TZ_PADDING_MS
            container.database.transactionDao().observeNonMergedInPeriod(padStart, padEnd)
        }

    fun observeYearTransactions(year: Int): Flow<List<TransactionEntity>> =
        readyDatabaseGeneration.flatMapLatest {
            val (padStart, padEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(ReportPeriod.Annual(year))
            container.database.transactionDao().observeNonMergedInPeriod(padStart, padEnd)
                .map { rows ->
                    rows.filter { tx ->
                        FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes).year == year
                    }
                }
        }

    fun observeYearDeductibleTotalCents(year: Int): Flow<Long> =
        observeYearTransactions(year).map { rows ->
            rows.filter { tx ->
                tx.status == TransactionStatus.CONFIRMED.name &&
                    tx.direction == TransactionDirection.EXPENSE.name &&
                    TaxDeductibleKind.fromStored(tx.taxDeductibleKind) != null
            }.sumOf { it.amountCents }
        }

    fun observeExtratoFeed(
        accountId: String?,
        statusFilter: String?,
        directionFilter: String?,
        rawQuery: String,
        matchingCategoryIds: List<String>,
        limit: Int,
    ): Flow<List<TransactionEntity>> = readyDatabaseGeneration.flatMapLatest {
        val likeQuery = buildSqlLikePattern(rawQuery)
        val hasCategoryMatch = if (matchingCategoryIds.isNotEmpty()) 1 else 0
        val safeCategoryIds = matchingCategoryIds.ifEmpty { listOf("__none__") }
        container.database.transactionDao().observeExtratoFeed(
            accountId = accountId,
            statusFilter = statusFilter,
            directionFilter = directionFilter,
            likeQuery = likeQuery,
            hasCategoryMatch = hasCategoryMatch,
            matchingCategoryIds = safeCategoryIds,
            limit = limit.coerceAtLeast(DEFAULT_EXTRATO_PAGE_SIZE),
        )
    }

    fun observeExtratoCounts(
        accountId: String?,
        rawQuery: String,
        matchingCategoryIds: List<String>,
    ): Flow<ExtratoCountsRow> = readyDatabaseGeneration.flatMapLatest {
        val likeQuery = buildSqlLikePattern(rawQuery)
        val hasCategoryMatch = if (matchingCategoryIds.isNotEmpty()) 1 else 0
        val safeCategoryIds = matchingCategoryIds.ifEmpty { listOf("__none__") }
        container.database.transactionDao().observeExtratoCounts(
            accountId = accountId,
            likeQuery = likeQuery,
            hasCategoryMatch = hasCategoryMatch,
            matchingCategoryIds = safeCategoryIds,
        )
    }

    suspend fun listTransactionsByIds(ids: List<String>): List<TransactionEntity> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        ids.distinct().chunked(500).flatMap { chunk ->
            container.database.transactionDao().listByIds(chunk)
        }
    }

    suspend fun buildFinancialReport(period: ReportPeriod): FinancialReportData = withContext(Dispatchers.IO) {
        val db = container.database
        val (padStart, padEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(period)
        val rows = db.transactionDao().listInPeriod(padStart, padEnd)
        val categories = db.categoryDao().listAll()
        val accounts = db.accountDao().listAll()
        val categoryMap = categories.associateBy { it.id }
        val accountMap = accounts.associateBy { it.id }
        val inputs = rows.map { tx ->
            ReportTransactionInput(
                id = tx.id,
                occurredAtEpochMs = tx.occurredAtEpochMs,
                zoneOffsetMinutes = tx.zoneOffsetMinutes,
                amountCents = tx.amountCents,
                direction = runCatching { TransactionDirection.valueOf(tx.direction) }.getOrDefault(TransactionDirection.EXPENSE),
                status = runCatching { TransactionStatus.valueOf(tx.status) }.getOrDefault(TransactionStatus.CONFIRMED),
                counterpartyRaw = tx.counterpartyRaw,
                categoryName = categoryMap[tx.categoryId]?.name ?: "Outros",
                subcategoryName = tx.subcategoryId?.let { categoryMap[it]?.name },
                accountName = accountMap[tx.accountId]?.name ?: "Conta Principal",
                notes = tx.notes,
                taxDeductibleKind = tx.taxDeductibleKind,
                providerTaxId = tx.providerTaxId,
                taxBeneficiaryName = tx.taxBeneficiaryName,
            )
        }
        return@withContext FinancialReportBuilder.build(period, inputs)
    }

    suspend fun buildTaxDossier(
        calendarYear: Int,
        taxableIncomeReferenceCents: Long? = null,
    ): TaxDossierData = withContext(Dispatchers.IO) {
        val report = buildFinancialReport(ReportPeriod.Annual(calendarYear))
        val effectiveIncome = taxableIncomeReferenceCents
            ?: container.database.taxYearProfileDao().get(calendarYear)?.taxableIncomeCents
            ?: 0L
        TaxDossierBuilder.build(
            calendarYear = calendarYear,
            allTransactions = report.transactions,
            taxableIncomeReferenceCents = effectiveIncome,
        )
    }

    suspend fun buildAssistantUniverseForQuery(
        rawQuery: String,
        referenceMonthIso: String,
        context: AssistantConversationContext,
        categories: List<CategoryEntity>,
        budgets: List<CategoryBudgetSnapshot>,
        goals: List<GoalEntity>,
        pendingRecurringCents: Long,
        pendingInstallmentsCents: Long,
    ): AssistantDataUniverse = withContext(Dispatchers.IO) {
        val refMonth = YearMonth.parse(referenceMonthIso)
        val (months, years) = PtBrAssistantNlu.relevantQueryYearsAndMonths(rawQuery, refMonth, context)
        val txById = linkedMapOf<String, TransactionEntity>()
        val dao = container.database.transactionDao()

        months.forEach { ym ->
            val (padStart, padEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(ReportPeriod.Monthly(ym))
            dao.listInPeriod(padStart, padEnd).forEach { tx ->
                if (FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes) == ym) {
                    txById[tx.id] = tx
                }
            }
        }
        years.forEach { year ->
            val (padStart, padEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(ReportPeriod.Annual(year))
            dao.listInPeriod(padStart, padEnd).forEach { tx ->
                if (FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes).year == year) {
                    txById[tx.id] = tx
                }
            }
        }

        AssistantDataUniverse(
            referenceMonth = refMonth,
            transactions = txById.values.map { tx ->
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
                    taxDeductibleKind = if (tx.direction == TransactionDirection.EXPENSE.name) tx.taxDeductibleKind else null,
                )
            },
            categories = categories.map { AssistantCategoryRef(it.id, it.name, it.parentId) },
            budgets = budgets,
            goals = goals.map { AssistantGoalRef(it.id, it.name, it.currentCents, it.targetCents) },
            pendingRecurringCents = pendingRecurringCents,
            pendingInstallmentsCents = pendingInstallmentsCents,
        )
    }
    val openDuplicates: Flow<List<DuplicateCandidateEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.duplicateCandidateDao().observeOpen()
    }
    val goals: Flow<List<GoalEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.goalDao().observeActive()
    }
    val budgets: Flow<List<BudgetEntity>> = readyDatabaseGeneration
        .flatMapLatest { _selectedYearMonth }
        .flatMapLatest { ym -> container.database.budgetDao().observeByMonth(ym) }
    val backupHistory: Flow<List<BackupHistoryEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.backupHistoryDao().observeRecent(limit = 10)
    }
    val notificationAllowlist: Flow<List<NotificationAllowlistEntity>> = readyDatabaseGeneration.flatMapLatest {
        container.database.notificationAllowlistDao().observeAll()
    }
    val cancelledShoppingSession = readyDatabaseGeneration.flatMapLatest {
        container.database.shoppingSessionDao().lastCancelled()
    }
    val openShoppingSession: Flow<ShoppingSessionEntity?> = readyDatabaseGeneration.flatMapLatest {
        container.database.shoppingSessionDao().observeCurrentOpen()
    }
    val openShoppingItems: Flow<List<ShoppingSessionItemEntity>> = openShoppingSession.flatMapLatest { session ->
        if (session == null) flowOf(emptyList()) else observeShoppingItems(session.id)
    }

    fun observeShoppingItems(sessionId: String): Flow<List<ShoppingSessionItemEntity>> =
        readyDatabaseGeneration.flatMapLatest {
            container.database.shoppingSessionDao().observeItems(sessionId)
        }

    fun observeTaxYearProfile(taxYear: Int): Flow<TaxYearProfileEntity?> =
        readyDatabaseGeneration.flatMapLatest {
            container.database.taxYearProfileDao().observe(taxYear)
        }

    suspend fun saveTaxYearProfile(
        taxYear: Int,
        taxableIncomeCents: Long,
        useRecordedIncome: Boolean,
        withheldTaxCents: Long,
        dependentsCount: Int,
        inssOfficialContributionCents: Long,
    ) = withContext(Dispatchers.IO) {
        container.database.taxYearProfileDao().upsert(
            TaxYearProfileEntity(
                taxYear = taxYear,
                taxableIncomeCents = taxableIncomeCents.coerceAtLeast(0L),
                useRecordedIncome = useRecordedIncome,
                withheldTaxCents = withheldTaxCents.coerceAtLeast(0L),
                dependentsCount = dependentsCount.coerceIn(0, 50),
                dependentsNamesJson = null,
                inssOfficialContributionCents = inssOfficialContributionCents.coerceAtLeast(0L),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        _statusMessage.value = "Perfil fiscal de $taxYear salvo."
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        CidoInitialSeeder.seedIfNeeded(container.database)
        _isReady.value = true
    }

    fun selectPreviousMonth() {
        _selectedYearMonth.value = YearMonth.parse(_selectedYearMonth.value).minusMonths(1).toString()
    }

    fun selectNextMonth() {
        _selectedYearMonth.value = YearMonth.parse(_selectedYearMonth.value).plusMonths(1).toString()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun showMessage(message: String) {
        _statusMessage.value = message
    }

    suspend fun completeOnboarding(
        choice: Appearance,
        biometricLockEnabled: Boolean,
    ) = withContext(Dispatchers.IO) {
        val db = container.database
        CidoInitialSeeder.seedIfNeeded(db)
        val current = db.localProfileDao().get() ?: return@withContext
        val now = System.currentTimeMillis()
        db.localProfileDao().upsert(
            choice.applyTo(current).copy(
                biometricLockEnabled = biometricLockEnabled,
                onboardingCompletedAt = now,
                updatedAt = now,
            ),
        )
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun updateProfile(transform: (LocalProfileEntity) -> LocalProfileEntity) = withContext(Dispatchers.IO) {
        val db = container.database
        db.withTransaction {
            val current = db.localProfileDao().get() ?: return@withTransaction
            db.localProfileDao().upsert(transform(current).copy(updatedAt = System.currentTimeMillis()))
        }
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun markTutorial(id: String?) = container.database.withTransaction {
        val dao = container.database.localProfileDao()
        val profile = dao.get() ?: return@withTransaction
        val nextJson = if (id == null) "[]" else SeenTutorialsJson.add(profile.seenTutorialsJson, id)
        dao.upsert(profile.copy(seenTutorialsJson = nextJson, updatedAt = container.clockProvider.nowEpochMs()))
    }

    suspend fun toggleHideBalances() = updateProfile { it.copy(hideBalancesDefault = !it.hideBalancesDefault) }

    suspend fun saveAccount(
        existingId: String? = null,
        name: String,
        accountType: AccountType,
        bankId: String? = null,
        bankCode: String? = null,
        externalAccountRef: String? = null,
        lastFour: String? = null,
        parentAccountId: String? = null,
        closingDay: Int? = null,
        dueDay: Int? = null,
        closingDayGoesToNextInvoice: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Informe um nome para a conta ou cartão." }
        val cleanLastFour = if (lastFour.isNullOrBlank()) {
            null
        } else {
            AccountIdentifierMasker.sanitizeLastFour(lastFour)
                ?: throw IllegalArgumentException("Informe apenas os 4 últimos dígitos do cartão.")
        }
        val cleanParent = if (accountType == AccountType.CREDIT) {
            parentAccountId?.trim()?.takeIf { it.isNotEmpty() && it != existingId }
        } else {
            null
        }
        val now = System.currentTimeMillis()
        val existing = existingId?.let { container.database.accountDao().getById(it) }
        val id = existing?.id ?: EntityId.newUuidV4()
        container.database.accountDao().upsert(
            AccountEntity(
                id = id,
                name = cleanName,
                accountType = accountType.name,
                currency = existing?.currency ?: "BRL",
                isArchived = existing?.isArchived ?: false,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
                bankId = bankId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
                bankCode = AccountIdentifierMasker.normalizeBankCode(bankCode),
                externalAccountRef = externalAccountRef?.trim()?.takeIf { it.isNotEmpty() },
                lastFour = cleanLastFour,
                parentAccountId = cleanParent,
                closingDay = if (accountType == AccountType.CREDIT) closingDay else null,
                dueDay = if (accountType == AccountType.CREDIT) dueDay else null,
                closingDayGoesToNextInvoice = closingDayGoesToNextInvoice,
            ),
        )
        _statusMessage.value = if (existing == null) "Conta/cartão salvo." else "Conta/cartão atualizado."
        id
    }

    suspend fun createInstallmentPlan(
        accountId: String,
        categoryId: String,
        description: String,
        totalAmountCents: Long,
        purchaseDate: LocalDate,
        totalInstallments: Int,
        startingInstallment: Int = 1,
        amountIsRemainingOnly: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val planId = container.repository.createInstallmentPlan(
            accountId = accountId,
            categoryId = categoryId,
            description = description,
            totalAmountCents = totalAmountCents,
            purchaseDate = purchaseDate,
            totalInstallments = totalInstallments,
            startingInstallment = startingInstallment,
            amountIsRemainingOnly = amountIsRemainingOnly,
        )
        _statusMessage.value = "Compra parcelada registrada."
        planId
    }

    suspend fun reconcileInstallment(entryId: String, transactionId: String) = withContext(Dispatchers.IO) {
        container.repository.reconcileInstallmentWithTransaction(entryId, transactionId)
        _statusMessage.value = "Parcela conciliada sem duplicação."
    }

    suspend fun markInvoicePaid(accountId: String, invoiceYearMonth: String, existingTransactionId: String?) =
        withContext(Dispatchers.IO) {
            val card = container.database.accountDao().getById(accountId)
            val paymentAccountId = card?.parentAccountId ?: CidoInitialSeeder.DEFAULT_ACCOUNT_ID
            val txId = container.repository.markInvoicePaid(
                accountId = accountId,
                invoiceYearMonth = invoiceYearMonth,
                existingTransactionId = existingTransactionId,
                paymentAccountId = paymentAccountId,
                categoryId = br.com.cido.core.domain.catalog.DefaultPfCategories.OUTROS.id,
            )
            _statusMessage.value = if (txId != null) {
                if (existingTransactionId != null) "Fatura conciliada." else "Fatura marcada como paga."
            } else {
                "Nenhuma parcela aberta nesta fatura."
            }
            if (txId != null) {
                CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
            }
        }

    suspend fun updateFutureInstallments(planId: String, newAmountCents: Long) = withContext(Dispatchers.IO) {
        container.repository.updateFutureInstallments(planId, newAmountCents)
        _statusMessage.value = "Parcelas futuras atualizadas."
    }

    suspend fun cancelFutureInstallments(planId: String) = withContext(Dispatchers.IO) {
        container.repository.cancelFutureInstallments(planId)
        _statusMessage.value = "Parcelas futuras canceladas (pagas preservadas)."
    }

    suspend fun ensureRecurringOccurrencesForMonth(yearMonthIso: String) = withContext(Dispatchers.IO) {
        val ym = YearMonth.parse(yearMonthIso)
        container.repository.ensureRecurringOccurrencesForMonth(ym)
        val db = container.database
        val billsById = db.recurringDao().listAllBills().associateBy { it.id }
        db.recurringDao().listPendingOccurrences().forEach { occ ->
            billsById[occ.billId]?.let { bill ->
                RecurringReminderScheduler.syncOccurrence(container.applicationContext, bill, occ)
            }
        }
    }

    suspend fun saveRecurringBill(
        existingId: String?,
        name: String,
        accountId: String,
        categoryId: String,
        amountCents: Long,
        frequency: RecurrenceFrequency,
        dueDay: Int,
        startDate: LocalDate,
        reminderDaysBefore: Int?,
        selectedYearMonthIso: String,
    ): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val dao = container.database.recurringDao()
        val existing = existingId?.let { dao.getBillById(it) }
        val id = existing?.id ?: EntityId.newUuidV4()
        val entity = RecurringBillEntity(
            id = id,
            name = name.trim(),
            accountId = accountId,
            categoryId = categoryId,
            amountCents = amountCents,
            frequency = frequency.name,
            dueDay = dueDay,
            startDateIso = startDate.toString(),
            endDateIso = existing?.endDateIso,
            status = existing?.status ?: RecurrenceSeriesStatus.ACTIVE.name,
            reminderDaysBefore = reminderDaysBefore,
            notes = existing?.notes,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertBill(entity)
        if (existing != null) {
            dao.updatePendingOccurrencesAmount(id, amountCents, now)
        }
        container.repository.ensureRecurringOccurrencesForMonth(YearMonth.parse(selectedYearMonthIso), now)
        dao.listOccurrencesForBill(id).forEach { occ ->
            RecurringReminderScheduler.syncOccurrence(container.applicationContext, entity, occ, now)
        }
        _statusMessage.value = if (existing == null) "Conta fixa cadastrada." else "Conta fixa atualizada."
        id
    }

    suspend fun setRecurringBillStatus(billId: String, status: RecurrenceSeriesStatus) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        container.repository.setRecurringBillStatus(billId, status, now)
        val dao = container.database.recurringDao()
        val bill = dao.getBillById(billId)
        dao.listOccurrencesForBill(billId).forEach { occ ->
            if (bill == null || status != RecurrenceSeriesStatus.ACTIVE) {
                RecurringReminderScheduler.cancelOccurrence(container.applicationContext, occ.id)
            } else {
                RecurringReminderScheduler.syncOccurrence(container.applicationContext, bill, occ, now)
            }
        }
        _statusMessage.value = when (status) {
            RecurrenceSeriesStatus.ACTIVE -> "Conta fixa retomada."
            RecurrenceSeriesStatus.PAUSED -> "Conta fixa pausada."
            RecurrenceSeriesStatus.ENDED -> "Série encerrada (pagamentos anteriores preservados)."
        }
    }

    suspend fun markRecurringOccurrencePaid(occurrenceId: String, existingTxId: String?) =
        withContext(Dispatchers.IO) {
            val txId = container.repository.markRecurringOccurrencePaid(occurrenceId, existingTxId)
            RecurringReminderScheduler.cancelOccurrence(container.applicationContext, occurrenceId)
            _statusMessage.value = if (txId != null) {
                if (existingTxId != null) "Conta fixa conciliada sem duplicação." else "Conta fixa marcada como paga."
            } else {
                "Não foi possível atualizar a ocorrência."
            }
            if (txId != null) {
                CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
            }
        }

    suspend fun setAccountArchived(accountId: String, archived: Boolean): Boolean = withContext(Dispatchers.IO) {
        val dao = container.database.accountDao()
        if (archived) {
            val active = dao.listActive()
            if (active.size <= 1 && active.any { it.id == accountId }) {
                _statusMessage.value = "Mantenha ao menos uma conta ativa."
                return@withContext false
            }
        }
        dao.setArchived(accountId, archived, System.currentTimeMillis())
        _statusMessage.value = if (archived) {
            "Conta arquivada. O histórico foi preservado."
        } else {
            "Conta reativada."
        }
        true
    }

    suspend fun recordManualTransaction(
        amountCents: Long,
        direction: TransactionDirection,
        counterpartyRaw: String,
        categoryId: String?,
        subcategoryId: String?,
        notes: String?,
        occurredAtEpochMs: Long? = null,
        accountId: String = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
        taxDeductibleKind: TaxDeductibleKind? = null,
        providerTaxId: String? = null,
        taxBeneficiaryName: String? = null,
    ): IngestResult = withContext(Dispatchers.IO) {
        val now = container.clockProvider.nowEpochMs()
        val effectiveTime = occurredAtEpochMs ?: now
        val effectiveTaxKind = if (direction == TransactionDirection.EXPENSE) taxDeductibleKind else null
        val effectiveBeneficiary = if (effectiveTaxKind != null) {
            taxBeneficiaryName?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val cleanTaxId = BrazilianTaxIdValidator.sanitizeIfValid(providerTaxId)
        val result = container.repository.ingestTransaction(
            IngestTransactionRequest(
                accountId = accountId,
                amountCents = amountCents,
                direction = direction,
                occurredAtEpochMs = effectiveTime,
                zoneOffsetMinutes = container.clockProvider.currentOffsetMinutes(effectiveTime),
                counterpartyRaw = counterpartyRaw,
                notes = notes?.takeIf { it.isNotBlank() },
                sourceType = SourceType.MANUAL,
                payloadHash = CidoRepository.sha256Hex("MANUAL|$effectiveTime|$now|$amountCents|$direction|$counterpartyRaw"),
                manualCategoryId = categoryId,
                manualSubcategoryId = subcategoryId,
                taxDeductibleKind = effectiveTaxKind?.name,
                providerTaxId = cleanTaxId,
                taxBeneficiaryName = effectiveBeneficiary,
            ),
            nowEpochMs = now,
        )
        _statusMessage.value = "Lançamento salvo."
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        result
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
    ) = withContext(Dispatchers.IO) {
        require(amountCents > 0L) { "amountCents must be positive" }
        val cleanCounterparty = counterpartyRaw.trim().ifEmpty { transaction.counterpartyRaw }
        val counterpartyNorm = PtBrNormalizer.normalizeCounterparty(cleanCounterparty)
        val now = System.currentTimeMillis()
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
        _statusMessage.value = when {
            removedDeductionByDirection && createLearnedRule ->
                "Lançamento atualizado, dedução removida (não é despesa) e regra salva."
            removedDeductionByDirection ->
                "Lançamento atualizado. Classificação dedutível removida por não ser despesa."
            createLearnedRule ->
                "Lançamento atualizado e regra salva."
            else ->
                "Lançamento atualizado."
        }
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun deleteTransaction(transactionId: String) = withContext(Dispatchers.IO) {
        container.database.transactionDao().deleteById(transactionId)
        _statusMessage.value = "Lançamento excluído."
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun reclassifyTransaction(
        transaction: TransactionEntity,
        newCategoryId: String,
        newSubcategoryId: String?,
        createLearnedRule: Boolean,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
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
        _statusMessage.value = if (createLearnedRule) "Categoria atualizada e regra salva." else "Categoria atualizada."
    }

    suspend fun listTransactionSources(transactionId: String): List<TransactionSourceEntity> =
        withContext(Dispatchers.IO) {
            container.database.transactionSourceDao().listForTransaction(transactionId)
        }

    suspend fun mergeDuplicate(candidateId: String, keepPrimary: Boolean = true) = withContext(Dispatchers.IO) {
        container.repository.mergeDuplicatePair(candidateId, keepPrimary)
        _statusMessage.value = "Lançamentos mesclados sem perda de origem."
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun resolveDuplicate(candidateId: String, resolution: DuplicateStatus) = withContext(Dispatchers.IO) {
        container.repository.resolveDuplicateStatus(candidateId, resolution)
        _statusMessage.value = when (resolution) {
            DuplicateStatus.KEPT_BOTH -> "Ambos os lançamentos foram mantidos."
            DuplicateStatus.IGNORED -> "Sugestão ignorada."
            else -> null
        }
    }

    suspend fun saveBudget(categoryId: String, yearMonth: String, limitCents: Long) = withContext(Dispatchers.IO) {
        val dao = container.database.budgetDao()
        val existing = dao.get(categoryId, yearMonth)
        dao.upsert(
            BudgetEntity(
                id = existing?.id ?: EntityId.newUuidV4(),
                categoryId = categoryId,
                yearMonth = yearMonth,
                limitCents = limitCents,
                warnPercent = existing?.warnPercent ?: 80,
                alertPercent = existing?.alertPercent ?: 100,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        _statusMessage.value = "Limite mensal salvo."
    }

    suspend fun deleteBudget(budgetId: String) = withContext(Dispatchers.IO) {
        container.database.budgetDao().deleteById(budgetId)
        _statusMessage.value = "Limite mensal removido."
    }

    suspend fun createGoal(name: String, targetCents: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        container.database.goalDao().upsert(
            GoalEntity(
                id = EntityId.newUuidV4(),
                name = name.trim(),
                targetCents = targetCents,
                currentCents = 0L,
                status = GoalStatus.ACTIVE.name,
                createdAt = now,
                updatedAt = now,
            ),
        )
        _statusMessage.value = "Meta criada."
    }

    suspend fun updateGoal(goal: GoalEntity, name: String, targetCents: Long) = withContext(Dispatchers.IO) {
        require(targetCents > 0L) { "targetCents must be positive" }
        val status = if (goal.currentCents >= targetCents) GoalStatus.COMPLETED.name else GoalStatus.ACTIVE.name
        container.database.goalDao().updateDetails(
            id = goal.id,
            name = name.trim(),
            targetCents = targetCents,
            status = status,
            updatedAt = System.currentTimeMillis(),
        )
        _statusMessage.value = "Meta atualizada."
    }

    suspend fun deleteGoal(goalId: String) = withContext(Dispatchers.IO) {
        container.database.goalDao().deleteById(goalId)
        _statusMessage.value = "Meta excluída."
    }

    suspend fun saveCategory(
        existingId: String?,
        name: String,
        kind: CategoryKind,
        parentId: String?,
        iconKey: String,
    ): String = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Informe um nome para a categoria." }
        val dao = container.database.categoryDao()
        val existing = existingId?.let { dao.getById(it) }
        val all = dao.listAll()
        val resolvedParentId = parentId?.trim()?.takeIf { it.isNotEmpty() && it != existingId }
        if (resolvedParentId != null) {
            val parent = all.firstOrNull { it.id == resolvedParentId }
                ?: throw IllegalArgumentException("Categoria principal não encontrada.")
            require(parent.parentId == null) { "O Cido permite no máximo 2 níveis de categorias." }
            require(parent.kind == kind.name) { "A subcategoria deve ter o mesmo tipo da categoria principal." }
            if (existing != null && all.any { it.parentId == existing.id }) {
                throw IllegalArgumentException("Categorias que já possuem subcategorias não podem virar subcategoria.")
            }
        }
        val nextSortOrder = existing?.sortOrder ?: ((all.maxOfOrNull { it.sortOrder } ?: 0) + 1)
        val id = existing?.id ?: EntityId.newUuidV4()
        dao.upsert(
            CategoryEntity(
                id = id,
                parentId = resolvedParentId,
                name = cleanName,
                kind = existing?.takeIf { it.isSystem }?.kind ?: kind.name,
                iconKey = iconKey.ifBlank { "dots" },
                sortOrder = nextSortOrder,
                isSystem = existing?.isSystem ?: false,
                isArchived = existing?.isArchived ?: false,
            ),
        )
        _statusMessage.value = if (existing == null) "Categoria criada." else "Categoria atualizada."
        id
    }

    suspend fun setCategoryArchived(categoryId: String, archived: Boolean): Boolean = withContext(Dispatchers.IO) {
        val dao = container.database.categoryDao()
        val target = dao.getById(categoryId) ?: return@withContext false
        if (archived && target.parentId == null) {
            val activeTopLevelSameKind = dao.listAll().filter {
                !it.isArchived && it.parentId == null && it.kind == target.kind
            }
            if (activeTopLevelSameKind.size <= 1) {
                _statusMessage.value = "Mantenha ao menos uma categoria ativa desse tipo."
                return@withContext false
            }
        }
        dao.setArchived(categoryId, archived)
        _statusMessage.value = if (archived) {
            "Categoria arquivada. Lançamentos antigos preservados."
        } else {
            "Categoria reativada."
        }
        true
    }

    suspend fun saveMerchantRule(
        existingId: String?,
        pattern: String,
        matchType: RuleMatchType,
        categoryId: String,
        subcategoryId: String?,
        priority: Int,
        isEnabled: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        val cleanPattern = if (matchType == RuleMatchType.REGEX) {
            val trimmed = pattern.trim()
            require(trimmed.isNotEmpty()) { "Informe a expressão regular." }
            runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }
                .onFailure { throw IllegalArgumentException("Expressão regular inválida.") }
            trimmed
        } else {
            val normalized = PtBrNormalizer.normalizeCounterparty(pattern)
            require(normalized.isNotEmpty()) { "Informe um texto para a regra." }
            normalized
        }
        val dao = container.database.merchantRuleDao()
        val existing = existingId?.let { dao.getById(it) }
        val id = existing?.id ?: EntityId.newUuidV4()
        dao.upsert(
            MerchantRuleEntity(
                id = id,
                pattern = cleanPattern,
                matchType = matchType.name,
                categoryId = categoryId,
                subcategoryId = subcategoryId,
                source = existing?.source ?: RuleSource.USER.name,
                priority = priority.coerceIn(0, 1_000),
                hitCount = existing?.hitCount ?: 0,
                isEnabled = isEnabled,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        _statusMessage.value = if (existing == null) "Regra salva." else "Regra atualizada."
        id
    }

    suspend fun toggleMerchantRule(ruleId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        container.database.merchantRuleDao().setEnabled(ruleId, enabled, System.currentTimeMillis())
    }

    suspend fun deleteMerchantRule(ruleId: String) = withContext(Dispatchers.IO) {
        container.database.merchantRuleDao().deleteById(ruleId)
        _statusMessage.value = "Regra excluída."
    }

    suspend fun contributeToGoal(goal: GoalEntity, addCents: Long) = withContext(Dispatchers.IO) {
        val next = (goal.currentCents + addCents).coerceAtLeast(0L)
        val status = if (next >= goal.targetCents) GoalStatus.COMPLETED.name else GoalStatus.ACTIVE.name
        container.database.goalDao().updateProgress(
            id = goal.id,
            newCurrentCents = next,
            status = status,
            updatedAt = System.currentTimeMillis(),
        )
        _statusMessage.value = "Aporte registrado na meta."
    }

    suspend fun getOrCreateOpenShoppingSession(storeName: String? = null): String = container.database.withTransaction {
        val dao = container.database.shoppingSessionDao()
        val now = System.currentTimeMillis()
        val existing = dao.current()
        if (existing != null) {
            if (!storeName.isNullOrBlank() && existing.storeName != storeName.trim()) {
                dao.updateStoreName(existing.id, storeName.trim())
            }
            return@withTransaction existing.id
        }
        val id = EntityId.newUuidV4()
        dao.upsertSession(
            ShoppingSessionEntity(
                id = id,
                storeName = storeName?.trim()?.takeIf { it.isNotEmpty() },
                status = ShoppingSessionStatus.OPEN.name,
                totalCents = 0L,
                startedAt = now,
            ),
        )
        id
    }

    suspend fun updateShoppingSessionStoreName(sessionId: String, storeName: String) = withContext(Dispatchers.IO) {
        val dao = container.database.shoppingSessionDao()
        dao.updateStoreName(sessionId, storeName.trim().takeIf { it.isNotEmpty() })
    }

    suspend fun learnedProduct(key: String) = container.repository.learnedProduct(key)

    suspend fun addShoppingSessionItem(
        sessionId: String,
        label: String,
        unitPriceCents: Long,
        quantityMilli: Long,
        priceKind: PriceKind,
        minQtyMilli: Long = ExactMoneyMath.MILLI_SCALE,
        candidates: List<OcrPriceCandidate> = emptyList(),
        identity: ParsedProductIdentity? = null,
        originalKey: String? = null,
        nameEdited: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        require(unitPriceCents > 0L) { "unitPriceCents must be positive" }
        require(quantityMilli > 0L) { "quantityMilli must be positive" }
        val dao = container.database.shoppingSessionDao()

        val lineTotalCents = ExactMoneyMath.lineTotalCents(unitPriceCents, quantityMilli)
        val cleanLabel = label.trim().ifEmpty { "Item" }
        val resolvedIdentity = identity ?: ProductIdentityParser.parse(
            rawLabel = cleanLabel,
            isPerKgHint = priceKind == PriceKind.PER_KG,
        )
        val measure = resolvedIdentity.measureSignature
        val item = ShoppingSessionItemEntity(
            id = EntityId.newUuidV4(),
            sessionId = sessionId,
            label = cleanLabel,
            unitPriceCents = unitPriceCents,
            quantityMilli = quantityMilli,
            lineTotalCents = lineTotalCents,
            priceKind = priceKind.name,
            minQtyMilli = minQtyMilli,
            ocrCandidatesJson = encodeOcrCandidatesJson(candidates),
            brandRaw = resolvedIdentity.brandRaw,
            brandNorm = resolvedIdentity.brandNorm,
            canonicalProductKey = resolvedIdentity.canonicalProductKey,
            dosageMcg = measure.dosageMcg,
            dosageUnit = measure.dosageUnit?.name,
            massMg = measure.massMg,
            volumeMicroL = measure.volumeMicroL,
            packCount = measure.packCount,
            isPerKg = measure.isPerKg,
            createdAt = System.currentTimeMillis(),
        )
        container.database.withTransaction {
            val session = requireNotNull(dao.current())
            check(session.id == sessionId)
            val key = item.canonicalProductKey.ifBlank { "manual:" + item.id }
            val product = container.repository.catalogProduct(key) ?: CatalogProductEntity(
                id = EntityId.newUuidV4(), canonicalKey = key, displayTitle = item.label,
                brandDisplay = item.brandRaw, brandNorm = item.brandNorm, massMg = item.massMg,
                volumeMicroL = item.volumeMicroL, packCount = item.packCount, dosageMcg = item.dosageMcg,
                dosageUnit = item.dosageUnit, isPerKg = item.isPerKg, needsNameReview = false,
                confirmedByUser = false, createdAt = item.createdAt, updatedAt = item.createdAt,
            )
            val confidence = ProductNameConfidence.evaluate(item.label, item.brandRaw, nameEdited || product.confirmedByUser)
            val updated = if (nameEdited) product.copy(
                displayTitle = item.label, brandDisplay = item.brandRaw, brandNorm = item.brandNorm,
                confirmedByUser = true, needsNameReview = false, updatedAt = item.createdAt,
            ) else product.copy(needsNameReview = confidence == ProductNameConfidence.LOW_CONFIDENCE)
            if (nameEdited) container.repository.confirmProduct(originalKey.orEmpty(), updated)
            val offers = candidates.filter { it.priceKind != PriceKind.STRIKETHROUGH_OLD }
            val selected = offers.firstOrNull {
                it.priceKind == priceKind && it.priceCents == unitPriceCents && it.minQuantityMilli == minQtyMilli
            } ?: OcrPriceCandidate(unitPriceCents, priceKind, "", minQtyMilli)
            dao.upsertItem(item.copy(
                productId = product.id, programName = selected.programName, nameConfidence = confidence.name,
                origin = if (candidates.isEmpty()) "MANUAL_DURING" else "SHELF_OCR",
            ))
            val prices = (listOf(selected) + offers).distinctBy {
                Triple(it.pricingTier, it.priceCents, it.minQuantityMilli)
            }.mapIndexed { index, offer ->
                ProductPriceObservationEntity(
                    id = item.id + if (index == 0) ":selected" else ":offer:$index",
                    productId = product.id, sessionId = sessionId, sessionItemId = item.id,
                    storeRaw = session.storeName,
                    storeNorm = session.storeName?.trim()?.lowercase()?.replace(Regex("\\s+"), " "),
                    pricingTier = offer.pricingTier.name, programName = offer.programName,
                    minQtyMilli = offer.minQuantityMilli, unitPriceCents = offer.priceCents,
                    isPerKg = item.isPerKg || offer.priceKind == PriceKind.PER_KG,
                    wasPurchased = false, source = if (offer in offers) "SHELF_OCR" else "MANUAL",
                    observedAt = item.createdAt,
                )
            }
            container.repository.saveCatalogPrices(updated, prices)
            dao.updateTotal(sessionId, dao.listItems(sessionId).fold(0L) { n, row -> Math.addExact(n, row.lineTotalCents) })
        }
        item.id
    }

    suspend fun loadPriceHistoryContext(sinceEpochMs: Long = 0L): PriceHistoryContext = withContext(Dispatchers.IO) {
        val db = container.database
        val rows = db.shoppingSessionDao().listCompletedHistoryItemsSince(sinceEpochMs = sinceEpochMs)
        val brands = db.shoppingSessionDao().getDistinctBrands().toSet()
        val aliases = db.productAliasDao().getAll().mapNotNull { entity ->
            runCatching {
                ProductAliasRule(
                    sourceKey = entity.sourceKey,
                    targetKey = entity.targetKey,
                    relation = ProductAliasRelation.valueOf(entity.relation),
                )
            }.getOrNull()
        }
        val history = rows.map { row ->
            val dosageUnit = row.dosageUnit?.let { raw -> runCatching { DosageUnit.valueOf(raw) }.getOrNull() }
            val sig = ProductMeasureSignature(
                dosageMcg = row.dosageMcg,
                dosageUnit = dosageUnit,
                massMg = row.massMg,
                volumeMicroL = row.volumeMicroL,
                packCount = row.packCount,
                isPerKg = row.isPerKg,
            )
            // Backfill legacy v2 rows dynamically if canonical key was empty.
            val effectiveKey = row.canonicalProductKey.ifBlank {
                ProductIdentityParser.parse(
                    rawLabel = row.label,
                    explicitBrand = row.brandRaw,
                    knownUserBrands = brands,
                    isPerKgHint = row.isPerKg,
                ).canonicalProductKey
            }
            val effectiveSig = if (row.canonicalProductKey.isNotBlank() || sig.hasExplicitMeasure || sig.isPerKg) {
                sig
            } else {
                ProductIdentityParser.parse(
                    rawLabel = row.label,
                    explicitBrand = row.brandRaw,
                    knownUserBrands = brands,
                    isPerKgHint = row.isPerKg,
                ).measureSignature
            }
            HistoricalProductPrice(
                itemId = row.itemId,
                sessionId = row.sessionId,
                storeName = row.storeName,
                label = row.label,
                brandRaw = row.brandRaw,
                brandNorm = row.brandNorm,
                canonicalProductKey = effectiveKey,
                measureSignature = effectiveSig,
                unitPriceCents = row.unitPriceCents,
                recordedAtEpochMs = row.createdAt,
                tier = PricingTier.valueOf(row.pricingTier),
                minQtyMilli = row.minQtyMilli,
                wasPurchased = row.wasPurchased,
            )
        }
        PriceHistoryContext(
            history = history,
            aliases = aliases,
            knownUserBrands = brands,
        )
    }

    suspend fun saveProductAlias(
        sourceKey: String,
        targetKey: String,
        relation: ProductAliasRelation,
        knownBrandNorm: String? = null,
    ) = withContext(Dispatchers.IO) {
        if (sourceKey.isBlank() || targetKey.isBlank() || sourceKey == targetKey) return@withContext
        val (orderedSource, orderedTarget) = if (sourceKey <= targetKey) {
            sourceKey to targetKey
        } else {
            targetKey to sourceKey
        }
        container.database.productAliasDao().upsert(
            ProductAliasEntity(
                id = EntityId.newUuidV4(),
                sourceKey = orderedSource,
                targetKey = orderedTarget,
                relation = relation.name,
                knownBrandNorm = knownBrandNorm?.takeIf { it.isNotBlank() },
                createdAt = System.currentTimeMillis(),
            ),
        )
        _statusMessage.value = when (relation) {
            ProductAliasRelation.SAME_PRODUCT -> "Produtos vinculados para comparação futura."
            ProductAliasRelation.NOT_SAME -> "Comparação bloqueada para este par."
        }
    }

    suspend fun cancelShoppingSession(sessionId: String) = container.database.withTransaction {
        val dao = container.database.shoppingSessionDao()
        val session = requireNotNull(dao.current())
        check(session.id == sessionId)
        dao.finalizeSession(session.id, session.totalCents, ShoppingSessionStatus.CANCELLED.name,
            null, System.currentTimeMillis())
    }

    suspend fun finalizeShoppingSession(
        sessionId: String,
        categoryId: String,
        subcategoryId: String?,
    ): String? = withContext(Dispatchers.IO) {
        val txId = container.repository.finalizeShoppingSession(
            sessionId = sessionId,
            accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
            categoryId = categoryId,
            subcategoryId = subcategoryId,
        )
        if (txId != null) {
            _statusMessage.value = "Compra registrada no extrato."
            CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        } else {
            _statusMessage.value = "Adicione ao menos um item antes de finalizar."
        }
        txId
    }

    private suspend fun activeAccountLinkProfiles(): List<AccountLinkProfile> =
        container.database.accountDao().listActive().map { acc ->
            AccountLinkProfile(
                id = acc.id,
                name = acc.name,
                accountType = runCatching { AccountType.valueOf(acc.accountType) }.getOrDefault(AccountType.CHECKING),
                bankId = acc.bankId,
                bankCode = acc.bankCode,
                externalAccountRef = acc.externalAccountRef,
                lastFour = acc.lastFour,
                parentAccountId = acc.parentAccountId,
                isArchived = acc.isArchived,
            )
        }

    suspend fun previewOfxFromUri(uri: Uri): PendingOfxImport? = withContext(Dispatchers.IO) {
        val bytes = container.applicationContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@withContext null
        val parsed = OfxParser.parse(OfxParser.decodeBytes(bytes))
        val match = AccountMatcher.matchFromOfx(
            accounts = activeAccountLinkProfiles(),
            bankCode = parsed.bankId,
            accountRef = parsed.accountId,
        )
        val suggested = (match as? AccountMatchResult.Matched)?.accountId
        PendingOfxImport(parsed = parsed, matchResult = match, suggestedAccountId = suggested)
    }

    suspend fun commitOfxImport(
        preview: PendingOfxImport,
        selectedAccountId: String,
    ): ImportSummary = withContext(Dispatchers.IO) {
        var inserted = 0
        var discarded = 0
        var probables = 0
        val now = container.clockProvider.nowEpochMs()
        val requests = preview.parsed.rows.map { row ->
            IngestTransactionRequest(
                accountId = selectedAccountId,
                amountCents = row.amountCents,
                direction = row.direction,
                occurredAtEpochMs = row.occurredAtEpochMs,
                zoneOffsetMinutes = row.zoneOffsetMinutes,
                counterpartyRaw = row.counterpartyRaw,
                sourceType = SourceType.OFX,
                externalId = row.externalId,
                payloadHash = row.payloadHash,
                rawMetadataJson = row.rawMetadata,
            )
        }
        val results = container.repository.ingestBatch(requests, nowEpochMs = now)
        for (result in results) {
            when (result) {
                is IngestResult.Inserted -> {
                    inserted++
                    probables += result.duplicateCandidatesCreated
                }
                is IngestResult.DiscardedExactDuplicate -> discarded++
            }
        }
        val summary = ImportSummary(inserted, discarded, probables, preview.parsed.skippedRows)
        _statusMessage.value = "OFX importado: $inserted novos, $discarded já existentes, $probables para revisar."
        if (inserted > 0) CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        summary
    }

    suspend fun previewCsvFromUri(uri: Uri): PendingCsvImport? = withContext(Dispatchers.IO) {
        val text = container.applicationContext.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: return@withContext null
        PendingCsvImport(rawContent = text, inspection = CsvParser.inspect(text))
    }

    suspend fun commitCsvImport(
        preview: PendingCsvImport,
        mapping: CsvImportMapping,
        fallbackAccountId: String,
    ): ImportSummary = withContext(Dispatchers.IO) {
        val parsed = CsvParser.parse(preview.rawContent, mapping)
        val profiles = activeAccountLinkProfiles()
        var inserted = 0
        var discarded = 0
        var probables = 0
        var pendingReviewCount = 0
        val now = container.clockProvider.nowEpochMs()

        val requests = parsed.rows.map { row ->
            val match = AccountMatcher.matchFromCsvIdentifier(profiles, row.accountIdentifier)
            val resolvedAccountId = (match as? AccountMatchResult.Matched)?.accountId ?: fallbackAccountId
            val needsAccountReview = row.accountIdentifier != null && match is AccountMatchResult.Ambiguous
            if (needsAccountReview) pendingReviewCount++
            IngestTransactionRequest(
                accountId = resolvedAccountId,
                amountCents = row.amountCents,
                direction = row.direction,
                occurredAtEpochMs = row.occurredAtEpochMs,
                zoneOffsetMinutes = row.zoneOffsetMinutes,
                counterpartyRaw = row.counterpartyRaw,
                notes = if (needsAccountReview) "Identificador de conta ambíguo no CSV — revise a conta." else null,
                sourceType = SourceType.CSV,
                externalId = row.externalId,
                payloadHash = row.payloadHash,
                initialStatus = if (needsAccountReview) TransactionStatus.PENDING_REVIEW else TransactionStatus.CONFIRMED,
            )
        }
        val results = container.repository.ingestBatch(requests, nowEpochMs = now)
        for (result in results) {
            when (result) {
                is IngestResult.Inserted -> {
                    inserted++
                    probables += result.duplicateCandidatesCreated
                }
                is IngestResult.DiscardedExactDuplicate -> discarded++
            }
        }
        val summary = ImportSummary(inserted, discarded, probables + pendingReviewCount, parsed.skippedRows)
        _statusMessage.value = "CSV importado: $inserted novos, $discarded já existentes, ${summary.probableDuplicates} para revisar."
        if (inserted > 0) CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        summary
    }

    suspend fun importOfxFromUri(uri: Uri): ImportSummary = withContext(Dispatchers.IO) {
        val preview = previewOfxFromUri(uri) ?: return@withContext ImportSummary(0, 0, 0, 1)
        commitOfxImport(preview, preview.suggestedAccountId ?: CidoInitialSeeder.DEFAULT_ACCOUNT_ID)
    }

    suspend fun importCsvFromUri(uri: Uri, mapping: CsvImportMapping): ImportSummary = withContext(Dispatchers.IO) {
        val preview = previewCsvFromUri(uri) ?: return@withContext ImportSummary(0, 0, 0, 1)
        commitCsvImport(preview, mapping, CidoInitialSeeder.DEFAULT_ACCOUNT_ID)
    }

    suspend fun importReceiptFromUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val extracted = runCatching { OfflineReceiptExtractor.extract(container.applicationContext, uri) }
            .getOrElse { err ->
                _statusMessage.value = err.message ?: "Não foi possível ler o comprovante."
                return@withContext false
            }

        val parsed = ReceiptDocumentParser.parse(extracted.text)
        if (parsed == null) {
            _statusMessage.value = "Nenhum valor encontrado no comprovante."
            return@withContext false
        }

        val now = System.currentTimeMillis()
        val result = container.repository.ingestTransaction(
            IngestTransactionRequest(
                accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                amountCents = parsed.amountCents,
                direction = parsed.direction,
                occurredAtEpochMs = parsed.occurredAtEpochMs ?: now,
                zoneOffsetMinutes = parsed.zoneOffsetMinutes,
                counterpartyRaw = parsed.counterpartyRaw,
                notes = "Comprovante importado (${extracted.pageCount} ${if (extracted.pageCount == 1) "pág." else "págs."})",
                sourceType = SourceType.RECEIPT_OCR,
                payloadHash = extracted.fileSha256Hex,
                confidenceMilli = parsed.confidenceMilli,
                initialStatus = parsed.status,
                providerTaxId = parsed.providerTaxId,
            ),
            nowEpochMs = now,
        )

        _statusMessage.value = when (result) {
            is IngestResult.DiscardedExactDuplicate ->
                "Este comprovante já foi importado anteriormente."
            is IngestResult.Inserted -> when {
                result.duplicateCandidatesCreated > 0 ->
                    "Comprovante salvo com ${result.duplicateCandidatesCreated} possível(is) duplicata(s) para revisar."
                parsed.status == TransactionStatus.PENDING_REVIEW ->
                    "Comprovante salvo para revisão (confiança baixa)."
                else ->
                    "Comprovante importado com sucesso."
            }
        }
        if (result is IngestResult.Inserted) {
            CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        }
        true
    }

    suspend fun importFullReceiptItems(
        storeName: String,
        items: List<ParsedReceiptLineItem>,
        totalCents: Long,
        categoryId: String,
        subcategoryId: String?,
        receipt: br.com.cido.core.domain.receipt.ParsedFullReceipt? = null,
        nfceAccessKey: String? = null,
        occurredAtEpochMs: Long? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        if (items.isEmpty() || totalCents <= 0L) {
            _statusMessage.value = "Nenhum item válido para importar."
            return@withContext false
        }
        val cleanKey = nfceAccessKey?.trim()?.takeIf { it.length == 44 }
        val cleanStore = storeName.trim().ifEmpty { "Cupom Fiscal" }
        val effectiveTime = occurredAtEpochMs ?: System.currentTimeMillis()
        val now = System.currentTimeMillis()
        val payloadHash = CidoRepository.sha256Hex(
            "NFCE|${cleanKey ?: ""}|$cleanStore|$totalCents|${items.joinToString(",") { "${it.rawDescription}:${it.lineTotalCents}" }}",
        )

        val imported = container.database.withTransaction {
            if (cleanKey != null) {
                val existingByKey = container.database.transactionSourceDao()
                    .findByExternalId(SourceType.RECEIPT_OCR.name, cleanKey)
                if (existingByKey != null || container.database.shoppingSessionDao().sessionForReceipt(cleanKey) != null) {
                    _statusMessage.value = "Este cupom NFC-e já foi importado."
                    return@withTransaction false
                }
            }

            val ingestResult = container.repository.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = totalCents,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = effectiveTime,
                    zoneOffsetMinutes = container.clockProvider.currentOffsetMinutes(effectiveTime),
                    counterpartyRaw = cleanStore,
                    notes = "${items.size} ${if (items.size == 1) "item" else "itens"} (NFC-e / Cupom)",
                    sourceType = SourceType.RECEIPT_OCR,
                    externalId = cleanKey,
                    payloadHash = payloadHash,
                    manualCategoryId = categoryId,
                    manualSubcategoryId = subcategoryId,
                ),
                nowEpochMs = now,
            )

            if (ingestResult is IngestResult.DiscardedExactDuplicate) {
                _statusMessage.value = "Este cupom já foi importado anteriormente."
                return@withTransaction false
            }

            val txId = (ingestResult as IngestResult.Inserted).transactionId
            val sessionId = EntityId.newUuidV4()
            val session = ShoppingSessionEntity(
                id = sessionId, transactionId = txId, storeName = cleanStore,
                status = ShoppingSessionStatus.COMPLETED.name, totalCents = totalCents,
                startedAt = effectiveTime, finishedAt = effectiveTime,
                subtotalCents = receipt?.subtotalCents ?: items.sumOf { it.lineTotalCents },
                paidTotalCents = totalCents, receiptAccessKey = cleanKey,
                totalDiscountCents = (receipt?.subtotalDiscountCents ?: 0L) + items.sumOf { it.discountCents },
                reconciliationStatus = if (receipt?.isTotalReconciled == false) "DISCREPANCY" else "MATCHED",
                reconciledAt = now,
            )
            container.database.shoppingSessionDao().upsertSession(session)
            val editor = purchaseEditor
            items.forEach { editor.importLine(session, it) }
            true
        }
        if (!imported) return@withContext false
        _statusMessage.value = "Cupom importado: ${items.size} itens adicionados ao histórico."
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        true
    }

    suspend fun saveNotificationPackage(packageName: String, appLabel: String, enabled: Boolean = true) =
        withContext(Dispatchers.IO) {
            container.database.notificationAllowlistDao().upsert(
                NotificationAllowlistEntity(
                    packageName = packageName.trim(),
                    appLabel = appLabel.trim(),
                    isEnabled = enabled,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            _statusMessage.value = "Permissão de leitura atualizada."
        }

    suspend fun saveNotificationPackages(packages: List<String>, appLabel: String, enabled: Boolean = true) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val dao = container.database.notificationAllowlistDao()
            val cleanPackages = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            cleanPackages.forEach { pkg ->
                dao.upsert(
                    NotificationAllowlistEntity(
                        packageName = pkg,
                        appLabel = appLabel.trim(),
                        isEnabled = enabled,
                        updatedAt = now,
                    ),
                )
            }
            _statusMessage.value = if (cleanPackages.size > 1) {
                "Leitura de notificações de $appLabel ativada."
            } else {
                "Permissão de leitura atualizada."
            }
        }

    suspend fun readNlsDiagnosticEvents(): List<NlsDiagnosticEvent> = withContext(Dispatchers.IO) {
        NlsDiagnosticLogStore(container.applicationContext).listRecent()
    }

    suspend fun clearNlsDiagnosticEvents() = withContext(Dispatchers.IO) {
        NlsDiagnosticLogStore(container.applicationContext).clear()
        _statusMessage.value = "Log local de notificações limpo."
    }

    suspend fun toggleNotificationPackage(entry: NotificationAllowlistEntity, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            container.database.notificationAllowlistDao().upsert(
                entry.copy(isEnabled = enabled, updatedAt = System.currentTimeMillis()),
            )
        }

    suspend fun exportVaultToUri(uri: Uri, password: CharArray): VaultExportResult = withContext(Dispatchers.IO) {
        val provider = LocalSafBackupProvider(
            context = container.applicationContext,
            targetDocumentUri = uri,
        )
        val result = container.maintenanceLock.withSharedAccess {
            container.vaultBackupManager.export(
                db = container.database,
                password = password,
                provider = provider,
                appVersion = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
            )
        }
        _statusMessage.value = "Backup .vault salvo localmente."
        result
    }

    suspend fun prepareVaultRestore(uri: Uri, password: CharArray): PreparedVaultRestore =
        withContext(Dispatchers.IO) {
            val stream = container.applicationContext.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Não foi possível abrir o arquivo selecionado.")
            stream.use { input ->
                container.vaultBackupManager.prepareRestore(
                    vaultStream = input,
                    password = password,
                )
            }
        }

    fun setDriveAccessToken(token: String?) {
        val clean = token?.trim()?.takeIf { it.isNotEmpty() }
        _driveAccessToken.value = clean
        _isGoogleDriveConnected.value = clean != null
        if (clean != null) {
            _statusMessage.value = "Google Drive conectado."
        }
    }

    fun disconnectGoogleDrive(message: String? = "Google Drive desconectado.") {
        _driveAccessToken.value?.let {
            br.com.cido.vault.GoogleDriveAuthHelper.clearCachedToken(container.applicationContext, it)
        }
        _driveAccessToken.value = null
        _isGoogleDriveConnected.value = false
        if (message != null) {
            _statusMessage.value = message
        }
    }

    private fun requireGoogleDriveProvider(): GoogleDriveAppDataProvider {
        val token = _driveAccessToken.value
            ?: throw DriveProviderException.AuthExpired("Conecte o Google Drive primeiro.")
        return GoogleDriveAppDataProvider(tokenProvider = { token })
    }

    suspend fun exportVaultToGoogleDrive(password: CharArray): VaultExportResult = withContext(Dispatchers.IO) {
        val provider = requireGoogleDriveProvider()
        try {
            val result = container.maintenanceLock.withSharedAccess {
                container.vaultBackupManager.export(
                    db = container.database,
                    password = password,
                    provider = provider,
                    appVersion = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                )
            }
            _statusMessage.value = "Backup .vault enviado para a pasta privada do Google Drive."
            result
        } catch (_: DriveProviderException.AuthExpired) {
            val message = "Sessão expirada. Toque em Conectar Google Drive para renovar o acesso."
            disconnectGoogleDrive(message)
            throw DriveProviderException.AuthExpired(message)
        }
    }

    suspend fun listGoogleDriveBackups(): List<BackupRemoteRef> = withContext(Dispatchers.IO) {
        val provider = requireGoogleDriveProvider()
        try {
            provider.listAvailable()
        } catch (_: DriveProviderException.AuthExpired) {
            val message = "Sessão expirada. Toque em Conectar Google Drive para renovar o acesso."
            disconnectGoogleDrive(message)
            throw DriveProviderException.AuthExpired(message)
        }
    }

    suspend fun prepareVaultRestoreFromGoogleDrive(
        ref: BackupRemoteRef,
        password: CharArray,
    ): PreparedVaultRestore = withContext(Dispatchers.IO) {
        val provider = requireGoogleDriveProvider()
        val stagingRoot = java.io.File(container.applicationContext.noBackupFilesDir, "vault_staging")
            .apply { if (!exists()) mkdirs() }
        val tempFile = java.io.File(stagingRoot, "gdrive_dl_${EntityId.newUuidV4()}.vault")
        try {
            try {
                tempFile.outputStream().buffered(65_536).use { out ->
                    provider.read(ref, out)
                }
            } catch (_: DriveProviderException.AuthExpired) {
                val message = "Sessão expirada. Toque em Conectar Google Drive para renovar o acesso."
                disconnectGoogleDrive(message)
                throw DriveProviderException.AuthExpired(message)
            }
            tempFile.inputStream().buffered(65_536).use { input ->
                container.vaultBackupManager.prepareRestore(
                    vaultStream = input,
                    password = password,
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    suspend fun commitVaultRestore(
        prepared: PreparedVaultRestore,
        fileName: String,
        destination: BackupDestination = BackupDestination.LOCAL_SAF,
    ): VaultRestoreResult =
        withContext(Dispatchers.IO) {
            val dek = container.keyManager.useDek { it.copyOf() }
            val result = try {
                container.maintenanceLock.withExclusiveMaintenance {
                    val restored = container.vaultBackupManager.commitRestore(
                        prepared = prepared,
                        localDek = dek,
                        activeDatabase = container.database,
                        closeActiveDatabase = { container.closeDatabase() },
                        appVersion = BuildConfig.VERSION_NAME,
                        destination = destination,
                        fileName = fileName,
                    )
                    container.reopenDatabase()
                    restored
                }
            } finally {
                dek.fill(0)
            }
            _statusMessage.value = "Cofre restaurado com sucesso."
            CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
            result
        }

    suspend fun buildFinancialSnapshot(
        yearMonthIso: String,
        allCategories: List<CategoryEntity>,
        openDupCount: Int,
    ): FinancialSnapshot = withContext(Dispatchers.IO) {
        val db = container.database
        val ym = YearMonth.parse(yearMonthIso)
        val prevYm = ym.minusMonths(1)
        val (currPadStart, currPadEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(ReportPeriod.Monthly(ym))
        val (prevPadStart, prevPadEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(ReportPeriod.Monthly(prevYm))

        val currWindow = db.transactionDao().listInPeriod(currPadStart, currPadEnd)
        val prevWindow = db.transactionDao().listInPeriod(prevPadStart, prevPadEnd)

        val periodTxs = currWindow.filter { tx ->
            FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes) == ym
        }
        val prevConfirmedExpenses = prevWindow.filter { tx ->
            tx.status == TransactionStatus.CONFIRMED.name &&
                tx.direction == TransactionDirection.EXPENSE.name &&
                FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes) == prevYm
        }
        val confirmedPeriodTxs = periodTxs.filter { it.status == TransactionStatus.CONFIRMED.name }

        val totalIncome = confirmedPeriodTxs.filter { it.direction == TransactionDirection.INCOME.name }.sumOf { it.amountCents }
        val totalExpense = confirmedPeriodTxs.filter { it.direction == TransactionDirection.EXPENSE.name }.sumOf { it.amountCents }
        val totalTransfer = confirmedPeriodTxs.filter { it.direction == TransactionDirection.TRANSFER.name }.sumOf { it.amountCents }

        val currentByCat = confirmedPeriodTxs
            .filter { it.direction == TransactionDirection.EXPENSE.name }
            .groupBy { it.categoryId }
            .mapValues { (_, list) -> list.sumOf { it.amountCents } }
        val prevByCat = prevConfirmedExpenses
            .groupBy { it.categoryId }
            .mapValues { (_, list) -> list.sumOf { it.amountCents } }

        val catMap = allCategories.associateBy { it.id }
        val budgets = db.budgetDao().listByMonth(yearMonthIso).map { b ->
            CategoryBudgetSnapshot(
                categoryId = b.categoryId,
                categoryName = catMap[b.categoryId]?.name ?: "Categoria",
                yearMonth = yearMonthIso,
                limitCents = b.limitCents,
                spentCents = currentByCat[b.categoryId] ?: 0L,
                warnPercent = b.warnPercent,
                alertPercent = b.alertPercent,
            )
        }

        val pendingCount = periodTxs.count { it.status == TransactionStatus.PENDING_REVIEW.name }
        val summaryItems = periodTxs.map { tx ->
            TransactionSummaryItem(
                id = tx.id,
                amountCents = tx.amountCents,
                direction = TransactionDirection.valueOf(tx.direction),
                categoryId = tx.categoryId,
                categoryName = catMap[tx.categoryId]?.name ?: "Outros",
                subcategoryId = tx.subcategoryId,
                occurredAtEpochMs = tx.occurredAtEpochMs,
                counterpartyRaw = tx.counterpartyRaw,
                counterpartyNorm = tx.counterpartyNorm,
                status = TransactionStatus.valueOf(tx.status),
                explanation = tx.explanationJson?.let { decodeReasonText(it) },
            )
        }

        val today = container.clockProvider.today()
        val daysElapsed = when {
            ym == YearMonth.from(today) -> today.dayOfMonth
            ym.isBefore(YearMonth.from(today)) -> ym.lengthOfMonth()
            else -> 1
        }

        FinancialSnapshot(
            yearMonth = yearMonthIso,
            totalIncomeCents = totalIncome,
            totalExpenseCents = totalExpense,
            totalTransferCents = totalTransfer,
            daysElapsedInMonth = daysElapsed,
            totalDaysInMonth = ym.lengthOfMonth(),
            budgets = budgets,
            previousMonthExpenseByCategory = prevByCat,
            openDuplicatesCount = openDupCount,
            pendingReviewCount = pendingCount,
            recentTransactions = summaryItems,
        )
    }

    val ruleEngine get() = container.ruleEngine
    val appContainer get() = container

    companion object {
        const val DEFAULT_EXTRATO_PAGE_SIZE = 200

        fun buildSqlLikePattern(rawQuery: String): String {
            val cleaned = PtBrNormalizer.stripAccents(rawQuery).lowercase().trim()
            if (cleaned.isEmpty()) return ""
            return "%$cleaned%"
        }

        fun currentYearMonthIso(clock: ClockProvider = SystemClockProvider): String =
            clock.currentYearMonth().toString()

        fun monthBoundsUtc(ym: YearMonth, clock: ClockProvider = SystemClockProvider): Pair<Long, Long> {
            val zone = clock.zoneId()
            val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = ym.atEndOfMonth().atTime(23, 59, 59, 999_000_000).atZone(zone).toInstant().toEpochMilli()
            return start to end
        }

        fun formatShortDatePtBr(epochMs: Long, clock: ClockProvider = SystemClockProvider): String {
            val date = Instant.ofEpochMilli(epochMs).atZone(clock.zoneId()).toLocalDate()
            return "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthValue.toString().padStart(2, '0')}/${date.year}"
        }

        fun decodeReasonText(json: String): RuleExplanation? =
            RuleExplanationJson.decode(json)

        private fun encodeOcrCandidatesJson(candidates: List<OcrPriceCandidate>): String? {
            if (candidates.isEmpty()) return null
            val dtos = candidates.map { c ->
                StoredOcrCandidateJson(
                    priceCents = c.priceCents,
                    priceKind = c.priceKind.name,
                    minQtyMilli = c.minQuantityMilli,
                    rawText = c.rawText,
                    programName = c.programName,
                )
            }
            return CidoJson.encodeToString(dtos)
        }
    }
}
