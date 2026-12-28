package br.com.cido.ui.state

import androidx.lifecycle.ViewModel
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.DuplicateCandidateEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.InstallmentEntryEntity
import br.com.cido.core.data.local.entity.InstallmentPlanEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.RecurringOccurrenceEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.domain.account.AccountIdentifierMasker
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.GoalStatus
import br.com.cido.core.domain.recurring.RecurrenceFrequency
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.core.domain.report.FinancialReportBuilder
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.recurring.RecurringReminderScheduler
import br.com.cido.widget.CidoBalanceWidgetProvider
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalCoroutinesApi::class)
class ResumoViewModel(
    private val container: AppContainer,
    private val messageBus: UiMessageBus,
) : ViewModel() {
    private val dbGen = container.databaseGeneration

    val allAccounts: Flow<List<AccountEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.accountDao().observeAll()
    }
    val categories: Flow<List<CategoryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.categoryDao().observeActive()
    }
    val installmentPlans: Flow<List<InstallmentPlanEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.installmentDao().observeAllPlans()
    }
    val installmentEntries: Flow<List<InstallmentEntryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.installmentDao().observeAllEntries()
    }
    val recurringBills: Flow<List<RecurringBillEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.recurringDao().observeAllBills()
    }
    val recurringOccurrences: Flow<List<RecurringOccurrenceEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.recurringDao().observeAllOccurrences()
    }
    val goals: Flow<List<GoalEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.goalDao().observeActive()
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

    fun observeMonthWindowTransactions(yearMonthIso: String): Flow<List<TransactionEntity>> =
        dbGen.flatMapDatabaseLatest(container) {
            val ym = YearMonth.parse(yearMonthIso)
            val prev = ym.minusMonths(1)
            val (prevStart, _) = CidoUiFormatters.monthBoundsUtc(prev, container.clockProvider)
            val (_, currEnd) = CidoUiFormatters.monthBoundsUtc(ym, container.clockProvider)
            val padStart = prevStart - FinancialReportBuilder.MAX_TZ_PADDING_MS
            val padEnd = currEnd + FinancialReportBuilder.MAX_TZ_PADDING_MS
            container.database.transactionDao().observeNonMergedInPeriod(padStart, padEnd)
        }

    fun observeBudgets(yearMonthIso: String): Flow<List<BudgetEntity>> =
        dbGen.flatMapDatabaseLatest(container) {
            container.database.budgetDao().observeByMonth(yearMonthIso)
        }

    fun observeYearDeductibleTotalCents(year: Int): Flow<Long> =
        FinancialReportService.observeYearDeductibleTotalCents(container, year)

    suspend fun loadPriceHistoryContext(sinceEpochMs: Long = 0L): PriceHistoryContext =
        withDatabaseAccess(container) { PriceHistoryLoader.load(container.database, sinceEpochMs) }

    fun showMessage(message: String) = messageBus.showMessage(message)

    suspend fun updateProfile(transform: (LocalProfileEntity) -> LocalProfileEntity) =
        ProfilePreferencesUpdater.updateProfile(container, transform)

    suspend fun toggleHideBalances() = ProfilePreferencesUpdater.toggleHideBalances(container)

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
    ): String = withDatabaseAccess(container) {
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
        val now = container.clockProvider.nowEpochMs()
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
        messageBus.showMessage(if (existing == null) "Conta/cartão salvo." else "Conta/cartão atualizado.")
        id
    }

    suspend fun setAccountArchived(accountId: String, archived: Boolean): Boolean = withDatabaseAccess(container) {
        val dao = container.database.accountDao()
        if (archived) {
            val active = dao.listActive()
            if (active.size <= 1 && active.any { it.id == accountId }) {
                messageBus.showMessage("Mantenha ao menos uma conta ativa.")
                return@withDatabaseAccess false
            }
        }
        dao.setArchived(accountId, archived, container.clockProvider.nowEpochMs())
        messageBus.showMessage(
            if (archived) {
                "Conta arquivada. O histórico foi preservado."
            } else {
                "Conta reativada."
            },
        )
        true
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
    ): String = withDatabaseAccess(container) {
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
        messageBus.showMessage("Compra parcelada registrada.")
        planId
    }

    suspend fun reconcileInstallment(entryId: String, transactionId: String) = withDatabaseAccess(container) {
        container.repository.reconcileInstallmentWithTransaction(entryId, transactionId)
        messageBus.showMessage("Parcela conciliada sem duplicação.")
    }

    suspend fun markInvoicePaid(accountId: String, invoiceYearMonth: String, existingTransactionId: String?) =
        withDatabaseAccess(container) {
            val card = container.database.accountDao().getById(accountId)
            val paymentAccountId = card?.parentAccountId ?: CidoInitialSeeder.DEFAULT_ACCOUNT_ID
            val txId = container.repository.markInvoicePaid(
                accountId = accountId,
                invoiceYearMonth = invoiceYearMonth,
                existingTransactionId = existingTransactionId,
                paymentAccountId = paymentAccountId,
                categoryId = DefaultPfCategories.OUTROS.id,
            )
            messageBus.showMessage(
                if (txId != null) {
                    if (existingTransactionId != null) "Fatura conciliada." else "Fatura marcada como paga."
                } else {
                    "Nenhuma parcela aberta nesta fatura."
                },
            )
            if (txId != null) {
                CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
            }
        }

    suspend fun updateFutureInstallments(planId: String, newAmountCents: Long) = withDatabaseAccess(container) {
        container.repository.updateFutureInstallments(planId, newAmountCents)
        messageBus.showMessage("Parcelas futuras atualizadas.")
    }

    suspend fun cancelFutureInstallments(planId: String) = withDatabaseAccess(container) {
        container.repository.cancelFutureInstallments(planId)
        messageBus.showMessage("Parcelas futuras canceladas (pagas preservadas).")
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
    ): String = withDatabaseAccess(container) {
        val now = container.clockProvider.nowEpochMs()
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
        messageBus.showMessage(if (existing == null) "Conta fixa cadastrada." else "Conta fixa atualizada.")
        id
    }

    suspend fun setRecurringBillStatus(billId: String, status: RecurrenceSeriesStatus) = withDatabaseAccess(container) {
        val now = container.clockProvider.nowEpochMs()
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
        messageBus.showMessage(
            when (status) {
                RecurrenceSeriesStatus.ACTIVE -> "Conta fixa retomada."
                RecurrenceSeriesStatus.PAUSED -> "Conta fixa pausada."
                RecurrenceSeriesStatus.ENDED -> "Série encerrada (pagamentos anteriores preservados)."
            },
        )
    }

    suspend fun markRecurringOccurrencePaid(occurrenceId: String, existingTxId: String?) =
        withDatabaseAccess(container) {
            val txId = container.repository.markRecurringOccurrencePaid(occurrenceId, existingTxId)
            RecurringReminderScheduler.cancelOccurrence(container.applicationContext, occurrenceId)
            messageBus.showMessage(
                if (txId != null) {
                    if (existingTxId != null) "Conta fixa conciliada sem duplicação." else "Conta fixa marcada como paga."
                } else {
                    "Não foi possível atualizar a ocorrência."
                },
            )
            if (txId != null) {
                CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
            }
        }

    suspend fun saveBudget(categoryId: String, yearMonth: String, limitCents: Long) =
        TransactionQuickActions.saveBudget(container, messageBus, categoryId, yearMonth, limitCents)

    suspend fun deleteBudget(budgetId: String) = withDatabaseAccess(container) {
        container.database.budgetDao().deleteById(budgetId)
        messageBus.showMessage("Limite mensal removido.")
    }

    suspend fun createGoal(name: String, targetCents: Long) =
        TransactionQuickActions.createGoal(container, messageBus, name, targetCents)

    suspend fun updateGoal(goal: GoalEntity, name: String, targetCents: Long) = withDatabaseAccess(container) {
        require(targetCents > 0L) { "targetCents must be positive" }
        val status = if (goal.currentCents >= targetCents) GoalStatus.COMPLETED.name else GoalStatus.ACTIVE.name
        container.database.goalDao().updateDetails(
            id = goal.id,
            name = name.trim(),
            targetCents = targetCents,
            status = status,
            updatedAt = container.clockProvider.nowEpochMs(),
        )
        messageBus.showMessage("Meta atualizada.")
    }

    suspend fun deleteGoal(goalId: String) = withDatabaseAccess(container) {
        container.database.goalDao().deleteById(goalId)
        messageBus.showMessage("Meta excluída.")
    }

    suspend fun contributeToGoal(goal: GoalEntity, addCents: Long) = withDatabaseAccess(container) {
        val next = (goal.currentCents + addCents).coerceAtLeast(0L)
        val status = if (next >= goal.targetCents) GoalStatus.COMPLETED.name else GoalStatus.ACTIVE.name
        container.database.goalDao().updateProgress(
            id = goal.id,
            newCurrentCents = next,
            status = status,
            updatedAt = container.clockProvider.nowEpochMs(),
        )
        messageBus.showMessage("Aporte registrado na meta.")
    }
}
