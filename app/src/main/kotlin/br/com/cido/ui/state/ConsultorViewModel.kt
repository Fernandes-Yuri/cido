package br.com.cido.ui.state

import androidx.lifecycle.ViewModel
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.data.local.entity.TaxYearProfileEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.domain.assistant.AssistantCategoryRef
import br.com.cido.core.domain.assistant.AssistantConversationContext
import br.com.cido.core.domain.assistant.AssistantDataUniverse
import br.com.cido.core.domain.assistant.AssistantGoalRef
import br.com.cido.core.domain.assistant.AssistantTxRef
import br.com.cido.core.domain.assistant.PtBrAssistantNlu
import br.com.cido.core.domain.model.CategoryBudgetSnapshot
import br.com.cido.core.domain.model.FinancialSnapshot
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.model.TransactionSummaryItem
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.core.domain.report.FinancialReportData
import br.com.cido.core.domain.report.ReportPeriod
import br.com.cido.core.domain.report.TaxDossierData
import br.com.cido.core.domain.rules.RuleEngine
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import java.time.YearMonth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow

@OptIn(ExperimentalCoroutinesApi::class)
class ConsultorViewModel(
    private val container: AppContainer,
    private val messageBus: UiMessageBus,
) : ViewModel() {
    private val dbGen = container.databaseGeneration

    val ruleEngine: RuleEngine get() = container.ruleEngine

    val allAccounts: Flow<List<AccountEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.accountDao().observeAll()
    }
    val categories: Flow<List<CategoryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.categoryDao().observeActive()
    }
    val goals: Flow<List<GoalEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.goalDao().observeActive()
    }
    val openDuplicates: Flow<List<DuplicateCandidateEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.duplicateCandidateDao().observeOpen()
    }
    val installmentEntries: Flow<List<InstallmentEntryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.installmentDao().observeAllEntries()
    }
    val recurringOccurrences: Flow<List<RecurringOccurrenceEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.recurringDao().observeAllOccurrences()
    }

    fun observeSixMonthChartTransactions(yearMonthIso: String): Flow<List<TransactionEntity>> =
        dbGen.flatMapDatabaseLatest(container) {
            val endYm = YearMonth.parse(yearMonthIso)
            val startYm = endYm.minusMonths(5)
            val (startMs, _) = CidoUiFormatters.monthBoundsUtc(startYm, container.clockProvider)
            val (_, endMs) = CidoUiFormatters.monthBoundsUtc(endYm, container.clockProvider)
            val padStart = startMs - FinancialReportBuilder.MAX_TZ_PADDING_MS
            val padEnd = endMs + FinancialReportBuilder.MAX_TZ_PADDING_MS
            container.database.transactionDao().observeNonMergedInPeriod(padStart, padEnd)
        }

    fun observeBudgets(yearMonthIso: String): Flow<List<BudgetEntity>> =
        dbGen.flatMapDatabaseLatest(container) {
            container.database.budgetDao().observeByMonth(yearMonthIso)
        }

    fun observeTaxYearProfile(taxYear: Int): Flow<TaxYearProfileEntity?> =
        dbGen.flatMapDatabaseLatest(container) {
            container.database.taxYearProfileDao().observe(taxYear)
        }

    fun observeYearTransactions(year: Int): Flow<List<TransactionEntity>> =
        FinancialReportService.observeYearTransactions(container, year)

    fun observeYearDeductibleTotalCents(year: Int): Flow<Long> =
        FinancialReportService.observeYearDeductibleTotalCents(container, year)

    fun showMessage(message: String) = messageBus.showMessage(message)

    suspend fun loadPriceHistoryContext(sinceEpochMs: Long = 0L): PriceHistoryContext =
        withDatabaseAccess(container) { PriceHistoryLoader.load(container.database, sinceEpochMs) }

    suspend fun saveTaxYearProfile(
        taxYear: Int,
        taxableIncomeCents: Long,
        useRecordedIncome: Boolean,
        withheldTaxCents: Long,
        dependentsCount: Int,
        inssOfficialContributionCents: Long,
    ) = withDatabaseAccess(container) {
        container.database.taxYearProfileDao().upsert(
            TaxYearProfileEntity(
                taxYear = taxYear,
                taxableIncomeCents = taxableIncomeCents.coerceAtLeast(0L),
                useRecordedIncome = useRecordedIncome,
                withheldTaxCents = withheldTaxCents.coerceAtLeast(0L),
                dependentsCount = dependentsCount.coerceIn(0, 50),
                dependentsNamesJson = null,
                inssOfficialContributionCents = inssOfficialContributionCents.coerceAtLeast(0L),
                updatedAt = container.clockProvider.nowEpochMs(),
            ),
        )
        messageBus.showMessage("Perfil fiscal de $taxYear salvo.")
    }

    suspend fun buildFinancialReport(period: ReportPeriod): FinancialReportData =
        withDatabaseAccess(container) { FinancialReportService.buildFinancialReport(container.database, period) }

    suspend fun buildTaxDossier(
        calendarYear: Int,
        taxableIncomeReferenceCents: Long? = null,
    ): TaxDossierData =
        withDatabaseAccess(container) { FinancialReportService.buildTaxDossier(container.database, calendarYear, taxableIncomeReferenceCents) }

    suspend fun buildFinancialSnapshot(
        yearMonthIso: String,
        allCategories: List<CategoryEntity>,
        openDupCount: Int,
    ): FinancialSnapshot = withDatabaseAccess(container) {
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
                explanation = tx.explanationJson?.let { CidoUiFormatters.decodeReasonText(it) },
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

    suspend fun buildAssistantUniverseForQuery(
        rawQuery: String,
        referenceMonthIso: String,
        context: AssistantConversationContext,
        categories: List<CategoryEntity>,
        budgets: List<CategoryBudgetSnapshot>,
        goals: List<GoalEntity>,
        pendingRecurringCents: Long,
        pendingInstallmentsCents: Long,
    ): AssistantDataUniverse = withDatabaseAccess(container) {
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
                    direction = runCatching { TransactionDirection.valueOf(tx.direction) }
                        .getOrDefault(TransactionDirection.EXPENSE),
                    status = runCatching { TransactionStatus.valueOf(tx.status) }
                        .getOrDefault(TransactionStatus.CONFIRMED),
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

    suspend fun recordManualTransaction(
        amountCents: Long,
        direction: TransactionDirection,
        counterpartyRaw: String,
        categoryId: String?,
        subcategoryId: String?,
        notes: String?,
        occurredAtEpochMs: Long? = null,
        taxDeductibleKind: TaxDeductibleKind? = null,
        providerTaxId: String? = null,
        taxBeneficiaryName: String? = null,
    ) = TransactionQuickActions.recordManualTransaction(
        container = container,
        messageBus = messageBus,
        amountCents = amountCents,
        direction = direction,
        counterpartyRaw = counterpartyRaw,
        categoryId = categoryId,
        subcategoryId = subcategoryId,
        notes = notes,
        occurredAtEpochMs = occurredAtEpochMs,
        taxDeductibleKind = taxDeductibleKind,
        providerTaxId = providerTaxId,
        taxBeneficiaryName = taxBeneficiaryName,
    )

    suspend fun saveBudget(categoryId: String, yearMonth: String, limitCents: Long) =
        TransactionQuickActions.saveBudget(container, messageBus, categoryId, yearMonth, limitCents)

    suspend fun createGoal(name: String, targetCents: Long) =
        TransactionQuickActions.createGoal(container, messageBus, name, targetCents)
}
