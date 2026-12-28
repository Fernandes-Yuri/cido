package br.com.cido.ui.state

import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import br.com.cido.core.data.importing.CsvImportMapping
import br.com.cido.core.data.importing.CsvParser
import br.com.cido.core.data.importing.OfxParser
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.repository.IngestResult
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.domain.account.AccountLinkProfile
import br.com.cido.core.domain.account.AccountMatchResult
import br.com.cido.core.domain.account.AccountMatcher
import br.com.cido.core.domain.model.AccountType
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.domain.model.TransactionStatus
import br.com.cido.core.domain.receipt.ReceiptDocumentParser
import br.com.cido.core.domain.recurring.RecurrenceFrequency
import br.com.cido.core.domain.recurring.RecurrenceSeriesStatus
import br.com.cido.core.domain.tax.TaxDeductibleKind
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.importing.OfflineReceiptExtractor
import br.com.cido.recurring.RecurringReminderScheduler
import br.com.cido.ui.onboarding.Appearance
import br.com.cido.widget.CidoBalanceWidgetProvider
import br.com.cido.security.AuthenticationStage
import br.com.cido.security.DeviceAuthenticationRequest
import br.com.cido.security.DeviceAuthenticationResult
import br.com.cido.security.SessionAccessGate
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * Lightweight session & navigation coordinator surviving rotation and process death via
 * [SavedStateHandle]. Holds no mutable entity references (only serializable IDs and primitives).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionCoordinator(
    private val container: AppContainer,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val messageBus = UiMessageBus()
    private val manualEntryDelegate = lazy { ManualEntryController(container, messageBus, viewModelScope) }
    val manualEntry: ManualEntryController by manualEntryDelegate
    val statusMessage: StateFlow<String?> = messageBus.statusMessage

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    val selectedYearMonth: StateFlow<String> = savedStateHandle.getStateFlow(
        KEY_SELECTED_YEAR_MONTH,
        CidoUiFormatters.currentYearMonthIso(container.clockProvider),
    )

    val currentTabName: StateFlow<String> = savedStateHandle.getStateFlow(
        KEY_CURRENT_TAB,
        DEFAULT_TAB_NAME,
    )

    val openBackup: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_OPEN_BACKUP, false)
    val showMarket: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_SHOW_MARKET, false)
    val marketReviewRequested: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_MARKET_REVIEW, false)
    val showOcrScanner: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_SHOW_OCR_SCANNER, false)
    val scannerInitialReceipt: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_SCANNER_INITIAL_RECEIPT, false)

    /**
     * Process-death-safe transaction ID targeting receipt reconciliation for an existing purchase.
     */
    val receiptTargetTxId: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_RECEIPT_TARGET_TX_ID, null)

    // Grants/actions survive rotation, but are deliberately never saved across process death.
    private val accessGate = SessionAccessGate()
    private val _isLocked = MutableStateFlow(true)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()
    private val _authenticationRequest = MutableStateFlow<DeviceAuthenticationRequest?>(null)
    val authenticationRequest = _authenticationRequest.asStateFlow()
    private val _authenticationMessage = MutableStateFlow<String?>(null)
    val authenticationMessage = _authenticationMessage.asStateFlow()
    private var authenticatedAction: (suspend () -> Unit)? = null
    private var authenticationCleanup: (() -> Unit)? = null

    private val _assistantResetSignal = MutableStateFlow(0)
    val assistantResetSignal: StateFlow<Int> = _assistantResetSignal.asStateFlow()

    private val readyDatabaseGeneration: Flow<Int> = _isReady
        .filter { it }
        .flatMapDatabaseLatest(container) { container.databaseGeneration }

    val profile: Flow<LocalProfileEntity?> = readyDatabaseGeneration.flatMapDatabaseLatest(container) {
        container.database.localProfileDao().observe()
    }.onEach { current ->
        if (current != null) {
            accessGate.configure(current.biometricLockEnabled, current.biometricGraceSeconds)
            publishAccessGate()
        }
    }

    // Collected strictly on-demand when global dialogs (manual tx, installment, recurring, OFX/CSV) open.
    val allAccounts: Flow<List<AccountEntity>> = readyDatabaseGeneration.flatMapDatabaseLatest(container) {
        container.database.accountDao().observeAll()
    }

    val categories: Flow<List<CategoryEntity>> = readyDatabaseGeneration.flatMapDatabaseLatest(container) {
        container.database.categoryDao().observeActive()
    }

    val recurringBills: Flow<List<RecurringBillEntity>> = readyDatabaseGeneration.flatMapDatabaseLatest(container) {
        container.database.recurringDao().observeAllBills()
    }

    suspend fun ensureInitialized() {
        try {
            withDatabaseAccess(container) {
                if (!_isReady.value) {
                    CidoInitialSeeder.seedIfNeeded(container.database)
                    _isReady.value = true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            container.maintenanceLock.reportRecoveryFailure(
                "Não foi possível abrir seus dados. Os arquivos foram preservados. Tente novamente.",
            )
        }
    }

    suspend fun retryDatabaseRecovery() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            container.maintenanceLock.withExclusiveMaintenance {
                container.reopenDatabase()
                _isReady.value = false
                ensureInitialized()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            container.maintenanceLock.reportRecoveryFailure("Recuperação ainda pendente. Seus arquivos foram preservados.")
        }
    }

    fun showMessage(message: String) = messageBus.showMessage(message)

    fun clearStatusMessage() = messageBus.clearStatusMessage()

    fun selectTab(tabName: String) {
        savedStateHandle[KEY_CURRENT_TAB] = tabName
    }

    fun selectPreviousMonth() {
        savedStateHandle[KEY_SELECTED_YEAR_MONTH] =
            YearMonth.parse(selectedYearMonth.value).minusMonths(1).toString()
    }

    fun selectNextMonth() {
        savedStateHandle[KEY_SELECTED_YEAR_MONTH] =
            YearMonth.parse(selectedYearMonth.value).plusMonths(1).toString()
    }

    fun requestOpenBackup() {
        savedStateHandle[KEY_OPEN_BACKUP] = true
        savedStateHandle[KEY_CURRENT_TAB] = COFRE_TAB_NAME
    }

    fun consumeOpenBackup() {
        savedStateHandle[KEY_OPEN_BACKUP] = false
    }

    fun openMarket(review: Boolean = false) {
        savedStateHandle[KEY_MARKET_REVIEW] = review
        savedStateHandle[KEY_SHOW_MARKET] = true
    }

    fun closeMarket() {
        savedStateHandle[KEY_MARKET_REVIEW] = false
        savedStateHandle[KEY_SHOW_MARKET] = false
    }

    fun consumeMarketReview() {
        savedStateHandle[KEY_MARKET_REVIEW] = false
    }

    fun openOcrScanner(initialReceipt: Boolean = false, receiptTargetTxId: String? = null) {
        savedStateHandle[KEY_SCANNER_INITIAL_RECEIPT] = initialReceipt || receiptTargetTxId != null
        savedStateHandle[KEY_RECEIPT_TARGET_TX_ID] = receiptTargetTxId
        savedStateHandle[KEY_SHOW_OCR_SCANNER] = true
    }

    fun setReceiptTargetTxId(txId: String?) {
        savedStateHandle[KEY_RECEIPT_TARGET_TX_ID] = txId
    }

    fun closeOcrScanner() {
        savedStateHandle[KEY_SHOW_OCR_SCANNER] = false
        savedStateHandle[KEY_SCANNER_INITIAL_RECEIPT] = false
        savedStateHandle[KEY_RECEIPT_TARGET_TX_ID] = null
    }

    private fun publishAccessGate() {
        if (accessGate.isLocked && !_isLocked.value) _assistantResetSignal.value += 1
        _isLocked.value = accessGate.isLocked
    }

    fun onProcessStop() { accessGate.background(SystemClock.elapsedRealtime()) }

    fun onProcessStart() {
        accessGate.foreground(SystemClock.elapsedRealtime())
        publishAccessGate()
    }

    fun showAuthenticationMessage(message: String) {
        _authenticationMessage.value = message
        showMessage(message)
    }

    fun requestAuthentication(title: String, onFinished: () -> Unit = {}, action: suspend () -> Unit) {
        if (_authenticationRequest.value != null) {
            onFinished()
            return
        }
        authenticationCleanup = onFinished
        _authenticationMessage.value = null
        authenticatedAction = action
        _authenticationRequest.value = DeviceAuthenticationRequest(EntityId.newUuidV4(), title)
    }

    fun markAuthenticationStage(id: String, stage: AuthenticationStage) {
        val request = _authenticationRequest.value?.takeIf { it.id == id } ?: return
        _authenticationRequest.value = request.copy(stage = stage)
    }

    fun completeAuthentication(id: String, result: DeviceAuthenticationResult) {
        val request = _authenticationRequest.value?.takeIf { it.id == id } ?: return
        val action = authenticatedAction
        val cleanup = authenticationCleanup ?: {}
        authenticationCleanup = null
        authenticatedAction = null
        _authenticationRequest.value = null
        when (result) {
            is DeviceAuthenticationResult.Denied -> {
                cleanup()
                showAuthenticationMessage(result.message)
            }
            DeviceAuthenticationResult.Authenticated -> {
                // Reject unsolicited/late success, including a restored external Activity result
                // after process death (the new process has no matching request identifier).
                if (request.stage == AuthenticationStage.REQUESTED || action == null) {
                    cleanup()
                    return
                }
                accessGate.authenticated()
                publishAccessGate()
                viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        action()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        showMessage("Não foi possível salvar a alteração. Tente novamente.")
                    } finally {
                        cleanup()
                    }
                }
            }
        }
    }

    override fun onCleared() {
        authenticationCleanup?.invoke()
        authenticationCleanup = null
        authenticatedAction = null
        super.onCleared()
    }

    suspend fun completeOnboarding(
        choice: Appearance,
        biometricLockEnabled: Boolean,
    ) = withDatabaseAccess(container) {
        val db = container.database
        CidoInitialSeeder.seedIfNeeded(db)
        val current = db.localProfileDao().get() ?: return@withDatabaseAccess
        val now = container.clockProvider.nowEpochMs()
        db.localProfileDao().upsert(
            choice.applyTo(current).copy(
                biometricLockEnabled = biometricLockEnabled,
                onboardingCompletedAt = now,
                updatedAt = now,
            ),
        )
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
    }

    suspend fun updateProfile(transform: (LocalProfileEntity) -> LocalProfileEntity) =
        ProfilePreferencesUpdater.updateProfile(container, transform)

    suspend fun markTutorial(id: String?) = ProfilePreferencesUpdater.markTutorial(container, id)

    suspend fun toggleHideBalances() = ProfilePreferencesUpdater.toggleHideBalances(container)

    suspend fun ensureRecurringOccurrencesForMonth(yearMonthIso: String) = withDatabaseAccess(container) {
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
    ): IngestResult = TransactionQuickActions.recordManualTransaction(
        container = container,
        messageBus = messageBus,
        amountCents = amountCents,
        direction = direction,
        counterpartyRaw = counterpartyRaw,
        categoryId = categoryId,
        subcategoryId = subcategoryId,
        notes = notes,
        occurredAtEpochMs = occurredAtEpochMs,
        accountId = accountId,
        taxDeductibleKind = taxDeductibleKind,
        providerTaxId = providerTaxId,
        taxBeneficiaryName = taxBeneficiaryName,
    )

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

    suspend fun previewOfxFromUri(uri: Uri): PendingOfxImport? = withDatabaseAccess(container) {
        val bytes = container.applicationContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@withDatabaseAccess null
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
    ): ImportSummary = withDatabaseAccess(container) {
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
        messageBus.showMessage("OFX importado: $inserted novos, $discarded já existentes, $probables para revisar.")
        if (inserted > 0) CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        summary
    }

    suspend fun previewCsvFromUri(uri: Uri): PendingCsvImport? = withDatabaseAccess(container) {
        val text = container.applicationContext.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: return@withDatabaseAccess null
        PendingCsvImport(rawContent = text, inspection = CsvParser.inspect(text))
    }

    suspend fun commitCsvImport(
        preview: PendingCsvImport,
        mapping: CsvImportMapping,
        fallbackAccountId: String,
    ): ImportSummary = withDatabaseAccess(container) {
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
        messageBus.showMessage("CSV importado: $inserted novos, $discarded já existentes, ${summary.probableDuplicates} para revisar.")
        if (inserted > 0) CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        summary
    }

    suspend fun importReceiptFromUri(uri: Uri): Boolean = withDatabaseAccess(container) {
        val extracted = runCatching { OfflineReceiptExtractor.extract(container.applicationContext, uri) }
            .getOrElse { err ->
                messageBus.showMessage(err.message ?: "Não foi possível ler o comprovante.")
                return@withDatabaseAccess false
            }

        val parsed = ReceiptDocumentParser.parse(extracted.text)
        if (parsed == null) {
            messageBus.showMessage("Nenhum valor encontrado no comprovante.")
            return@withDatabaseAccess false
        }

        val now = container.clockProvider.nowEpochMs()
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

        messageBus.showMessage(
            when (result) {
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
            },
        )
        if (result is IngestResult.Inserted) {
            CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        }
        true
    }

    companion object {
        const val DEFAULT_TAB_NAME = "RESUMO"
        const val COFRE_TAB_NAME = "COFRE"
        const val KEY_SELECTED_YEAR_MONTH = "selected_year_month"
        const val KEY_CURRENT_TAB = "current_tab"
        const val KEY_OPEN_BACKUP = "open_backup"
        const val KEY_SHOW_MARKET = "show_market"
        const val KEY_MARKET_REVIEW = "market_review"
        const val KEY_SHOW_OCR_SCANNER = "show_ocr_scanner"
        const val KEY_SCANNER_INITIAL_RECEIPT = "scanner_initial_receipt"
        const val KEY_RECEIPT_TARGET_TX_ID = "receipt_target_tx_id"
    }
}
