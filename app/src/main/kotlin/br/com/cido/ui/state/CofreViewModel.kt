package br.com.cido.ui.state

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import br.com.cido.BuildConfig
import br.com.cido.core.data.local.entity.BackupHistoryEntity
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.MerchantRuleEntity
import br.com.cido.core.data.local.entity.NotificationAllowlistEntity
import br.com.cido.core.data.local.entity.TransactionEntity
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.domain.model.CategoryKind
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.RuleMatchType
import br.com.cido.core.domain.model.RuleSource
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.vault.manager.PreparedVaultRestore
import br.com.cido.core.vault.manager.VaultExportResult
import br.com.cido.core.vault.manager.VaultRestoreResult
import br.com.cido.core.vault.provider.BackupRemoteRef
import br.com.cido.core.vault.provider.DriveProviderException
import br.com.cido.core.vault.provider.GoogleDriveAppDataProvider
import br.com.cido.core.vault.provider.LocalSafBackupProvider
import br.com.cido.di.AppContainer
import br.com.cido.di.withDatabaseAccess
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.nls.NlsDiagnosticEvent
import br.com.cido.nls.NlsDiagnosticLogStore
import br.com.cido.vault.GoogleDriveAuthHelper
import br.com.cido.widget.CidoBalanceWidgetProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class CofreViewModel(
    private val container: AppContainer,
    private val savedStateHandle: SavedStateHandle,
    private val messageBus: UiMessageBus,
) : ViewModel() {
    private val backupOperationsDelegate = lazy {
        BackupOperations(this, container.applicationContext, viewModelScope, savedStateHandle)
    }
    val backupOperations: BackupOperations by backupOperationsDelegate

    override fun onCleared() {
        if (backupOperationsDelegate.isInitialized()) backupOperations.close()
        super.onCleared()
    }

    suspend fun currentRestoreCounts(): RestoreDataCounts = withDatabaseAccess(container) {
        val database = container.database.openHelper.readableDatabase
        // Fixed identifiers only; the counts are preview metadata, not a retained DB reference.
        fun count(table: String): Int = database.query("SELECT COUNT(*) FROM $table").use {
            check(it.moveToFirst())
            it.getInt(0)
        }
        RestoreDataCounts(count("transactions"), count("accounts"), count("categories"),
            count("shopping_sessions"), count("shopping_session_items"), count("budgets"),
            count("goals"), count("notification_allowlist"))
    }

    private val dbGen = container.databaseGeneration

    val activeSectionName: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_ACTIVE_SECTION, null)
    val searchQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")

    // In-memory only: OAuth token is never persisted to SavedStateHandle, SQLCipher or SharedPreferences.
    private val _driveAccessToken = MutableStateFlow<String?>(null)
    private val _isGoogleDriveConnected = MutableStateFlow(false)
    val isGoogleDriveConnected: StateFlow<Boolean> = _isGoogleDriveConnected.asStateFlow()

    val backupHistory: Flow<List<BackupHistoryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.backupHistoryDao().observeRecent(limit = 10)
    }
    val notificationAllowlist: Flow<List<NotificationAllowlistEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.notificationAllowlistDao().observeAll()
    }
    val allCategories: Flow<List<CategoryEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.categoryDao().observeAll()
    }
    val merchantRules: Flow<List<MerchantRuleEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.merchantRuleDao().observeAll()
    }
    val transactions: Flow<List<TransactionEntity>> = dbGen.flatMapDatabaseLatest(container) {
        container.database.transactionDao().observeRecent(limit = CidoUiFormatters.DEFAULT_EXTRATO_PAGE_SIZE)
    }

    fun setActiveSectionName(sectionName: String?) {
        savedStateHandle[KEY_ACTIVE_SECTION] = sectionName
    }

    fun setSearchQuery(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
    }

    fun showMessage(message: String) = messageBus.showMessage(message)

    suspend fun updateProfile(transform: (LocalProfileEntity) -> LocalProfileEntity) =
        ProfilePreferencesUpdater.updateProfile(container, transform)

    suspend fun markTutorial(id: String?) = ProfilePreferencesUpdater.markTutorial(container, id)

    suspend fun saveCategory(
        existingId: String?,
        name: String,
        kind: CategoryKind,
        parentId: String?,
        iconKey: String,
    ): String = withDatabaseAccess(container) {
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
        messageBus.showMessage(if (existing == null) "Categoria criada." else "Categoria atualizada.")
        id
    }

    suspend fun setCategoryArchived(categoryId: String, archived: Boolean): Boolean = withDatabaseAccess(container) {
        val dao = container.database.categoryDao()
        val target = dao.getById(categoryId) ?: return@withDatabaseAccess false
        if (archived && target.parentId == null) {
            val activeTopLevelSameKind = dao.listAll().filter {
                !it.isArchived && it.parentId == null && it.kind == target.kind
            }
            if (activeTopLevelSameKind.size <= 1) {
                messageBus.showMessage("Mantenha ao menos uma categoria ativa desse tipo.")
                return@withDatabaseAccess false
            }
        }
        dao.setArchived(categoryId, archived)
        messageBus.showMessage(
            if (archived) {
                "Categoria arquivada. Lançamentos antigos preservados."
            } else {
                "Categoria reativada."
            },
        )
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
    ): String = withDatabaseAccess(container) {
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
                updatedAt = container.clockProvider.nowEpochMs(),
            ),
        )
        messageBus.showMessage(if (existing == null) "Regra salva." else "Regra atualizada.")
        id
    }

    suspend fun toggleMerchantRule(ruleId: String, enabled: Boolean) = withDatabaseAccess(container) {
        container.database.merchantRuleDao().setEnabled(ruleId, enabled, container.clockProvider.nowEpochMs())
    }

    suspend fun deleteMerchantRule(ruleId: String) = withDatabaseAccess(container) {
        container.database.merchantRuleDao().deleteById(ruleId)
        messageBus.showMessage("Regra excluída.")
    }

    suspend fun saveNotificationPackage(packageName: String, appLabel: String, enabled: Boolean = true) =
        withDatabaseAccess(container) {
            container.database.notificationAllowlistDao().upsert(
                NotificationAllowlistEntity(
                    packageName = packageName.trim(),
                    appLabel = appLabel.trim(),
                    isEnabled = enabled,
                    updatedAt = container.clockProvider.nowEpochMs(),
                ),
            )
            messageBus.showMessage("Permissão de leitura atualizada.")
        }

    suspend fun saveNotificationPackages(packages: List<String>, appLabel: String, enabled: Boolean = true) =
        withDatabaseAccess(container) {
            val now = container.clockProvider.nowEpochMs()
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
            messageBus.showMessage(
                if (cleanPackages.size > 1) {
                    "Leitura de notificações de $appLabel ativada."
                } else {
                    "Permissão de leitura atualizada."
                },
            )
        }

    suspend fun toggleNotificationPackage(entry: NotificationAllowlistEntity, enabled: Boolean) =
        withDatabaseAccess(container) {
            container.database.notificationAllowlistDao().upsert(
                entry.copy(isEnabled = enabled, updatedAt = container.clockProvider.nowEpochMs()),
            )
        }

    suspend fun readNlsDiagnosticEvents(): List<NlsDiagnosticEvent> = withDatabaseAccess(container) {
        NlsDiagnosticLogStore(container.applicationContext).listRecent()
    }

    suspend fun clearNlsDiagnosticEvents() = withDatabaseAccess(container) {
        val cleared = NlsDiagnosticLogStore(container.applicationContext).clear()
        messageBus.showMessage(if (cleared) "Log local de notificações limpo." else "Não foi possível limpar o diagnóstico. Tente novamente.")
        cleared
    }

    suspend fun exportVaultToUri(uri: Uri, password: CharArray): VaultExportResult = withDatabaseAccess(container) {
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
        messageBus.showMessage("Backup .vault salvo localmente.")
        result
    }

    suspend fun prepareVaultRestore(uri: Uri, password: CharArray): PreparedVaultRestore =
        withDatabaseAccess(container) {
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
            messageBus.showMessage("Google Drive conectado.")
        }
    }

    fun disconnectGoogleDrive(message: String? = "Google Drive desconectado.") {
        _driveAccessToken.value?.let {
            GoogleDriveAuthHelper.clearCachedToken(container.applicationContext, it)
        }
        _driveAccessToken.value = null
        _isGoogleDriveConnected.value = false
        if (message != null) {
            messageBus.showMessage(message)
        }
    }

    private fun requireGoogleDriveProvider(): GoogleDriveAppDataProvider {
        val token = _driveAccessToken.value
            ?: throw DriveProviderException.AuthExpired("Conecte o Google Drive primeiro.")
        return GoogleDriveAppDataProvider(tokenProvider = { token })
    }

    suspend fun exportVaultToGoogleDrive(password: CharArray): VaultExportResult = withDatabaseAccess(container) {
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
            messageBus.showMessage("Backup .vault enviado para a pasta privada do Google Drive.")
            result
        } catch (_: DriveProviderException.AuthExpired) {
            val message = "Sessão expirada. Toque em Conectar Google Drive para renovar o acesso."
            disconnectGoogleDrive(message)
            throw DriveProviderException.AuthExpired(message)
        }
    }

    suspend fun listGoogleDriveBackups(): List<BackupRemoteRef> = withDatabaseAccess(container) {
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
    ): PreparedVaultRestore = withDatabaseAccess(container) {
        val provider = requireGoogleDriveProvider()
        val stagingRoot = File(container.applicationContext.noBackupFilesDir, "vault_staging")
            .apply { if (!exists()) mkdirs() }
        val tempFile = File(stagingRoot, "gdrive_dl_${EntityId.newUuidV4()}.vault")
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
    ): VaultRestoreResult = withContext(Dispatchers.IO) {
        val dek = container.keyManager.useDek { it.copyOf() }
        val result = try {
            container.maintenanceLock.withExclusiveMaintenance {
                var failure: Throwable? = null
                try {
                    container.vaultBackupManager.commitRestore(
                        prepared = prepared,
                        localDek = dek,
                        activeDatabase = container.database,
                        closeActiveDatabase = { container.closeDatabase() },
                        appVersion = BuildConfig.VERSION_NAME,
                        destination = destination,
                        fileName = fileName,
                    )
                } catch (error: Throwable) {
                    failure = error
                    throw error
                } finally {
                    // Reopen also after rollback/cancellation, before admitting any new access.
                    try {
                        withContext(NonCancellable) { container.reopenDatabase() }
                    } catch (reopenError: Throwable) {
                        failure?.addSuppressed(reopenError) ?: throw reopenError
                    }
                }
            }
        } finally {
            dek.fill(0)
        }
        messageBus.showMessage("Cofre restaurado com sucesso.")
        CidoBalanceWidgetProvider.requestUpdate(container.applicationContext)
        result
    }

    companion object {
        const val KEY_ACTIVE_SECTION = "cofre_section"
        const val KEY_SEARCH_QUERY = "cofre_search"
    }
}
