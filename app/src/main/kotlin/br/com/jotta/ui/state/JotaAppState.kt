package br.com.jotta.ui.state

import android.net.Uri
import br.com.jotta.BuildConfig
import br.com.jotta.core.data.importing.CsvImportMapping
import br.com.jotta.core.data.importing.CsvParser
import br.com.jotta.core.data.importing.OfxParser
import br.com.jotta.core.data.local.JotaInitialSeeder
import br.com.jotta.core.data.local.entity.AccountEntity
import br.com.jotta.core.data.local.entity.BackupHistoryEntity
import br.com.jotta.core.data.local.entity.BudgetEntity
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.DuplicateCandidateEntity
import br.com.jotta.core.data.local.entity.GoalEntity
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.data.local.entity.NotificationAllowlistEntity
import br.com.jotta.core.data.local.entity.TransactionEntity
import br.com.jotta.core.data.local.entity.TransactionSourceEntity
import br.com.jotta.core.data.repository.IngestResult
import br.com.jotta.core.data.repository.IngestTransactionRequest
import br.com.jotta.core.data.repository.JotaRepository
import br.com.jotta.core.domain.model.BackupDestination
import br.com.jotta.core.domain.model.CategoryBudgetSnapshot
import br.com.jotta.core.domain.model.DuplicateStatus
import br.com.jotta.core.domain.model.EntityId
import br.com.jotta.core.domain.model.FinancialSnapshot
import br.com.jotta.core.domain.model.GoalStatus
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.RuleExplanation
import br.com.jotta.core.domain.model.RuleSource
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.ThemeMode
import br.com.jotta.core.domain.model.ThemePreset
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import br.com.jotta.core.domain.model.TransactionSummaryItem
import br.com.jotta.core.vault.manager.PreparedVaultRestore
import br.com.jotta.core.vault.manager.VaultExportResult
import br.com.jotta.core.vault.manager.VaultRestoreResult
import br.com.jotta.core.vault.provider.LocalSafBackupProvider
import br.com.jotta.di.AppContainer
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext

data class ImportSummary(
    val inserted: Int,
    val discardedExact: Int,
    val probableDuplicates: Int,
    val skippedInvalid: Int,
)

/**
 * Single real-data state controller bound directly to [AppContainer]'s SQLCipher Room database.
 * Zero mock or hardcoded financial records exist here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JotaAppState(
    private val container: AppContainer,
) {
    private val _selectedYearMonth = MutableStateFlow(currentYearMonthIso())
    val selectedYearMonth: StateFlow<String> = _selectedYearMonth.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    val profile: Flow<LocalProfileEntity?> = container.databaseGeneration.flatMapLatest {
        container.database.localProfileDao().observe()
    }
    val accounts: Flow<List<AccountEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.accountDao().observeActive()
    }
    val categories: Flow<List<CategoryEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.categoryDao().observeActive()
    }
    val transactions: Flow<List<TransactionEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.transactionDao().observeRecent(limit = 500)
    }
    val openDuplicates: Flow<List<DuplicateCandidateEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.duplicateCandidateDao().observeOpen()
    }
    val goals: Flow<List<GoalEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.goalDao().observeActive()
    }
    val budgets: Flow<List<BudgetEntity>> = container.databaseGeneration
        .flatMapLatest { _selectedYearMonth }
        .flatMapLatest { ym -> container.database.budgetDao().observeByMonth(ym) }
    val backupHistory: Flow<List<BackupHistoryEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.backupHistoryDao().observeRecent(limit = 10)
    }
    val notificationAllowlist: Flow<List<NotificationAllowlistEntity>> = container.databaseGeneration.flatMapLatest {
        container.database.notificationAllowlistDao().observeAll()
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        JotaInitialSeeder.seedIfNeeded(container.database)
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
        preset: ThemePreset,
        mode: ThemeMode,
        dynamicColorEnabled: Boolean,
        biometricLockEnabled: Boolean,
    ) = withContext(Dispatchers.IO) {
        val db = container.database
        JotaInitialSeeder.seedIfNeeded(db)
        val current = db.localProfileDao().get() ?: return@withContext
        val now = System.currentTimeMillis()
        db.localProfileDao().upsert(
            current.copy(
                themePreset = preset.name,
                themeMode = mode.name,
                dynamicColorEnabled = dynamicColorEnabled,
                biometricLockEnabled = biometricLockEnabled,
                onboardingCompletedAt = now,
                updatedAt = now,
            ),
        )
    }

    suspend fun updateProfile(transform: (LocalProfileEntity) -> LocalProfileEntity) = withContext(Dispatchers.IO) {
        val db = container.database
        val current = db.localProfileDao().get() ?: return@withContext
        db.localProfileDao().upsert(transform(current).copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun toggleHideBalances() = updateProfile { it.copy(hideBalancesDefault = !it.hideBalancesDefault) }

    suspend fun recordManualTransaction(
        amountCents: Long,
        direction: TransactionDirection,
        counterpartyRaw: String,
        categoryId: String?,
        subcategoryId: String?,
        notes: String?,
    ): IngestResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val result = container.repository.ingestTransaction(
            IngestTransactionRequest(
                accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                amountCents = amountCents,
                direction = direction,
                occurredAtEpochMs = now,
                counterpartyRaw = counterpartyRaw,
                notes = notes?.takeIf { it.isNotBlank() },
                sourceType = SourceType.MANUAL,
                payloadHash = JotaRepository.sha256Hex("MANUAL|$now|$amountCents|$direction|$counterpartyRaw"),
                manualCategoryId = categoryId,
                manualSubcategoryId = subcategoryId,
            ),
            nowEpochMs = now,
        )
        _statusMessage.value = "Lançamento salvo."
        result
    }

    suspend fun reclassifyTransaction(
        transaction: TransactionEntity,
        newCategoryId: String,
        newSubcategoryId: String?,
        createLearnedRule: Boolean,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val explanationJson = JotaRepository.encodeExplanationJson(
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

    suspend fun importOfxFromUri(uri: Uri): ImportSummary = withContext(Dispatchers.IO) {
        val bytes = container.applicationContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@withContext ImportSummary(0, 0, 0, 1)
        val parsed = OfxParser.parse(OfxParser.decodeBytes(bytes))
        var inserted = 0
        var discarded = 0
        var probables = 0
        val now = System.currentTimeMillis()

        for (row in parsed.rows) {
            val result = container.repository.ingestTransaction(
                IngestTransactionRequest(
                    accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = row.amountCents,
                    direction = row.direction,
                    occurredAtEpochMs = row.occurredAtEpochMs,
                    zoneOffsetMinutes = row.zoneOffsetMinutes,
                    counterpartyRaw = row.counterpartyRaw,
                    sourceType = SourceType.OFX,
                    externalId = row.externalId,
                    payloadHash = row.payloadHash,
                    rawMetadataJson = row.rawMetadata,
                ),
                nowEpochMs = now,
            )
            when (result) {
                is IngestResult.Inserted -> {
                    inserted++
                    probables += result.duplicateCandidatesCreated
                }
                is IngestResult.DiscardedExactDuplicate -> discarded++
            }
        }
        val summary = ImportSummary(inserted, discarded, probables, parsed.skippedRows)
        _statusMessage.value = "OFX importado: $inserted novos, $discarded já existentes, $probables para revisar."
        summary
    }

    suspend fun importCsvFromUri(uri: Uri, mapping: CsvImportMapping): ImportSummary = withContext(Dispatchers.IO) {
        val text = container.applicationContext.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: return@withContext ImportSummary(0, 0, 0, 1)

        val parsed = CsvParser.parse(text, mapping)
        var inserted = 0
        var discarded = 0
        var probables = 0
        val now = System.currentTimeMillis()

        for (row in parsed.rows) {
            val result = container.repository.ingestTransaction(
                IngestTransactionRequest(
                    accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = row.amountCents,
                    direction = row.direction,
                    occurredAtEpochMs = row.occurredAtEpochMs,
                    zoneOffsetMinutes = row.zoneOffsetMinutes,
                    counterpartyRaw = row.counterpartyRaw,
                    sourceType = SourceType.CSV,
                    externalId = row.externalId,
                    payloadHash = row.payloadHash,
                ),
                nowEpochMs = now,
            )
            when (result) {
                is IngestResult.Inserted -> {
                    inserted++
                    probables += result.duplicateCandidatesCreated
                }
                is IngestResult.DiscardedExactDuplicate -> discarded++
            }
        }
        val summary = ImportSummary(inserted, discarded, probables, parsed.skippedRows)
        _statusMessage.value = "CSV importado: $inserted novos, $discarded já existentes, $probables para revisar."
        summary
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
            _statusMessage.value = "App atualizado na allowlist de notificações."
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
        val result = container.vaultBackupManager.export(
            db = container.database,
            password = password,
            provider = provider,
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
        )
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

    suspend fun commitVaultRestore(prepared: PreparedVaultRestore, fileName: String): VaultRestoreResult =
        withContext(Dispatchers.IO) {
            val dek = container.keyManager.useDek { it.copyOf() }
            val result = try {
                container.vaultBackupManager.commitRestore(
                    prepared = prepared,
                    localDek = dek,
                    activeDatabase = container.database,
                    closeActiveDatabase = { container.closeDatabase() },
                    appVersion = BuildConfig.VERSION_NAME,
                    destination = BackupDestination.LOCAL_SAF,
                    fileName = fileName,
                )
            } finally {
                dek.fill(0)
            }
            container.reopenDatabase()
            _statusMessage.value = "Cofre restaurado com sucesso."
            result
        }

    suspend fun buildFinancialSnapshot(
        yearMonthIso: String,
        allCategories: List<CategoryEntity>,
        openDupCount: Int,
    ): FinancialSnapshot = withContext(Dispatchers.IO) {
        val db = container.database
        val ym = YearMonth.parse(yearMonthIso)
        val (startMs, endMs) = monthBoundsUtc(ym)
        val (prevStartMs, prevEndMs) = monthBoundsUtc(ym.minusMonths(1))

        val totalIncome = db.transactionDao().sumByDirectionInPeriod(TransactionDirection.INCOME.name, startMs, endMs)
        val totalExpense = db.transactionDao().sumByDirectionInPeriod(TransactionDirection.EXPENSE.name, startMs, endMs)
        val totalTransfer = db.transactionDao().sumByDirectionInPeriod(TransactionDirection.TRANSFER.name, startMs, endMs)

        val currentByCat = db.transactionDao().sumExpenseByCategoryInPeriod(startMs, endMs)
            .associate { it.category_id to it.total_cents }
        val prevByCat = db.transactionDao().sumExpenseByCategoryInPeriod(prevStartMs, prevEndMs)
            .associate { it.category_id to it.total_cents }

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

        val periodTxs = db.transactionDao().listInPeriod(startMs, endMs)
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

        val today = LocalDate.now(ZoneOffset.ofHours(-3))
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
        fun currentYearMonthIso(): String = YearMonth.now(ZoneOffset.ofHours(-3)).toString()

        fun monthBoundsUtc(ym: YearMonth): Pair<Long, Long> {
            val offset = ZoneOffset.ofHours(-3)
            val start = ym.atDay(1).atStartOfDay().toInstant(offset).toEpochMilli()
            val end = ym.atEndOfMonth().atTime(23, 59, 59).toInstant(offset).toEpochMilli() + 999L
            return start to end
        }

        fun formatShortDatePtBr(epochMs: Long): String {
            val date = Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofHours(-3)).toLocalDate()
            return "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthValue.toString().padStart(2, '0')}/${date.year}"
        }

        private val REASON_REGEX = Regex("\"reasonText\":\"((?:\\\\.|[^\"])*)\"")
        private val SOURCE_REGEX = Regex("\"source\":\"([A-Z_]+)\"")

        fun decodeReasonText(json: String): RuleExplanation? {
            val reason = REASON_REGEX.find(json)?.groupValues?.get(1)
                ?.replace("\\\"", "\"")
                ?.replace("\\\\", "\\")
                ?: return null
            val sourceStr = SOURCE_REGEX.find(json)?.groupValues?.get(1)
            val source = sourceStr?.let { runCatching { RuleSource.valueOf(it) }.getOrNull() }
                ?: RuleSource.FALLBACK
            return RuleExplanation(ruleId = null, source = source, matchedToken = null, reasonText = reason)
        }
    }
}
