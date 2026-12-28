package br.com.cido.ui.state

import androidx.room.withTransaction
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.json.SeenTutorialsJson
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.GoalStatus
import br.com.cido.core.domain.model.PricingTier
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.price.DosageUnit
import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.ProductAliasRelation
import br.com.cido.core.domain.price.ProductAliasRule
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductMeasureSignature
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.report.ReportTransactionInput
import br.com.cido.core.domain.report.TaxDossierBuilder
import br.com.cido.core.domain.report.TaxDossierData
import br.com.cido.core.domain.tax.BrazilianTaxIdValidator
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.widget.CidoBalanceWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Stateless helper for loading structured product price history and alias context.
 */
object PriceHistoryLoader {
    suspend fun load(
        db: CidoDatabase,
        sinceEpochMs: Long = 0L,
        computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): PriceHistoryContext = withContext(computationDispatcher) {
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
        val job = currentCoroutineContext()
        val history = rows.map { row ->
            job.ensureActive()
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
}

/**
 * Stateless service for building period reports, tax dossiers and annual transaction observations.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object FinancialReportService {
    fun observeYearTransactions(container: AppContainer, year: Int): Flow<List<TransactionEntity>> =
        container.databaseGeneration.flatMapDatabaseLatest(container) {
            val (padStart, padEnd) = FinancialReportBuilder.queryBoundsWithTzPadding(ReportPeriod.Annual(year))
            container.database.transactionDao().observeNonMergedInPeriod(padStart, padEnd)
                .map { rows ->
                    rows.filter { tx ->
                        FinancialReportBuilder.competenceYearMonth(tx.occurredAtEpochMs, tx.zoneOffsetMinutes).year == year
                    }
                }
        }

    fun observeYearDeductibleTotalCents(container: AppContainer, year: Int): Flow<Long> =
        observeYearTransactions(container, year).map { rows ->
            rows.filter { tx ->
                tx.status == TransactionStatus.CONFIRMED.name &&
                    tx.direction == TransactionDirection.EXPENSE.name &&
                    TaxDeductibleKind.fromStored(tx.taxDeductibleKind) != null
            }.sumOf { it.amountCents }
        }

    suspend fun buildFinancialReport(db: CidoDatabase, period: ReportPeriod): FinancialReportData =
        withContext(Dispatchers.IO) {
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
                    direction = runCatching { TransactionDirection.valueOf(tx.direction) }
                        .getOrDefault(TransactionDirection.EXPENSE),
                    status = runCatching { TransactionStatus.valueOf(tx.status) }
                        .getOrDefault(TransactionStatus.CONFIRMED),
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
            FinancialReportBuilder.build(period, inputs)
        }

    suspend fun buildTaxDossier(
        db: CidoDatabase,
        calendarYear: Int,
        taxableIncomeReferenceCents: Long? = null,
    ): TaxDossierData = withContext(Dispatchers.IO) {
        val report = buildFinancialReport(db, ReportPeriod.Annual(calendarYear))
        val effectiveIncome = taxableIncomeReferenceCents
            ?: db.taxYearProfileDao().get(calendarYear)?.taxableIncomeCents
            ?: 0L
        TaxDossierBuilder.build(
            calendarYear = calendarYear,
            allTransactions = report.transactions,
            taxableIncomeReferenceCents = effectiveIncome,
        )
    }
}

/**
 * Stateless helper for profile preferences and tutorial progress mutations.
 */
object ProfilePreferencesUpdater {
    suspend fun updateProfile(
        container: AppContainer,
        transform: (LocalProfileEntity) -> LocalProfileEntity,
    ) = withDatabaseAccess(container) {
        val db = container.database
        db.withTransaction {
            val current = db.localProfileDao().get() ?: return@withTransaction
            db.localProfileDao().upsert(transform(current).copy(updatedAt = container.clockProvider.nowEpochMs()))
        }
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun markTutorial(container: AppContainer, id: String?) = withDatabaseAccess(container) {
        container.database.withTransaction {
            val dao = container.database.localProfileDao()
            val profile = dao.get() ?: return@withTransaction
            val nextJson = if (id == null) "[]" else SeenTutorialsJson.add(profile.seenTutorialsJson, id)
            dao.upsert(profile.copy(seenTutorialsJson = nextJson, updatedAt = container.clockProvider.nowEpochMs()))
        }
    }

    suspend fun toggleHideBalances(container: AppContainer) =
        updateProfile(container) { it.copy(hideBalancesDefault = !it.hideBalancesDefault) }
}

/**
 * Stateless helper for transaction, budget and goal mutations shared across tabs/dialogs.
 */
object TransactionQuickActions {
    suspend fun recordManualTransaction(
        container: AppContainer,
        messageBus: UiMessageBus,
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
        operationId: String? = null,
    ): IngestResult = withDatabaseAccess(container) {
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
                payloadHash = CidoRepository.sha256Hex(operationId?.let { "MANUAL-DRAFT|$it" }
                    ?: "MANUAL|$effectiveTime|$now|$amountCents|$direction|$counterpartyRaw"),
                manualCategoryId = categoryId,
                manualSubcategoryId = subcategoryId,
                taxDeductibleKind = effectiveTaxKind?.name,
                providerTaxId = cleanTaxId,
                taxBeneficiaryName = effectiveBeneficiary,
            ),
            nowEpochMs = now,
        )
        messageBus.showMessage("Lançamento salvo.")
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        result
    }

    suspend fun saveBudget(
        container: AppContainer,
        messageBus: UiMessageBus,
        categoryId: String,
        yearMonth: String,
        limitCents: Long,
    ) = withDatabaseAccess(container) {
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
                updatedAt = container.clockProvider.nowEpochMs(),
            ),
        )
        messageBus.showMessage("Limite mensal salvo.")
    }

    suspend fun createGoal(
        container: AppContainer,
        messageBus: UiMessageBus,
        name: String,
        targetCents: Long,
    ) = withDatabaseAccess(container) {
        val now = container.clockProvider.nowEpochMs()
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
        messageBus.showMessage("Meta criada.")
    }
}
