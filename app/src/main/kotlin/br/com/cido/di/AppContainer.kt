package br.com.cido.di

import android.content.Context
import br.com.cido.core.data.catalog.AssetPdvLexiconLoader
import br.com.cido.core.data.catalog.BrEanSeedIndex
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.DatabaseMaintenanceLock
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.data.security.SqlCipherKeyManager
import br.com.cido.core.domain.model.SecurityDefaults
import br.com.cido.core.domain.price.EanSeedCatalog
import br.com.cido.core.domain.price.PdvLexicon
import br.com.cido.core.domain.rules.HornClauseRuleEngine
import br.com.cido.core.domain.rules.RuleEngine
import br.com.cido.core.domain.time.ClockProvider
import br.com.cido.core.domain.time.SystemClockProvider
import br.com.cido.core.vault.kdf.Argon2IdPasswordKdf
import br.com.cido.core.vault.kdf.PasswordKdf
import br.com.cido.core.vault.manager.VaultBackupManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Explicit, testable manual dependency container for Cido v1.0 (OPEN-05).
 *
 * Replaces reflection/codegen DI frameworks (no Hilt/Koin) while keeping module boundaries strict.
 */
interface AppContainer {
    val applicationContext: Context
    val passwordKdf: PasswordKdf
    val defaultBiometricGraceSeconds: Int
    val keyManager: SqlCipherKeyManager
    val ruleEngine: RuleEngine
    val clockProvider: ClockProvider
    val maintenanceLock: DatabaseMaintenanceLock
    val vaultBackupManager: VaultBackupManager
    val eanSeedCatalog: EanSeedCatalog
        get() = EanSeedCatalog.EMPTY
    val pdvLexicon: PdvLexicon
        get() = PdvLexicon.EMPTY
    val databaseGeneration: StateFlow<Int>

    val database: CidoDatabase
    val repository: CidoRepository

    fun openDatabase(passphrase: ByteArray): CidoDatabase
    fun reopenDatabase(): CidoDatabase
    fun closeDatabase()
}

class DefaultAppContainer(
    override val applicationContext: Context,
    override val passwordKdf: PasswordKdf = Argon2IdPasswordKdf(),
    override val defaultBiometricGraceSeconds: Int = SecurityDefaults.DEFAULT_BIOMETRIC_GRACE_SECONDS,
    override val ruleEngine: RuleEngine = HornClauseRuleEngine(),
    override val clockProvider: ClockProvider = SystemClockProvider,
) : AppContainer {
    override val keyManager: SqlCipherKeyManager by lazy {
        SqlCipherKeyManager(applicationContext)
    }

    override val maintenanceLock: DatabaseMaintenanceLock = DatabaseMaintenanceLock()

    override val vaultBackupManager: VaultBackupManager by lazy {
        VaultBackupManager(applicationContext)
    }

    override val eanSeedCatalog: EanSeedCatalog by lazy {
        BrEanSeedIndex.fromContextAssets(applicationContext)
    }

    override val pdvLexicon: PdvLexicon by lazy {
        AssetPdvLexiconLoader.loadFromContextAssets(applicationContext)
    }

    private val _databaseGeneration = MutableStateFlow(0)
    override val databaseGeneration: StateFlow<Int> = _databaseGeneration.asStateFlow()

    @Volatile
    private var activeDatabase: CidoDatabase? = null

    @Volatile
    private var activeRepository: CidoRepository? = null

    override val database: CidoDatabase
        get() = activeDatabase ?: synchronized(this) {
            check(maintenanceLock.recoveryFailure.value == null) { "Recuperação do banco pendente." }
            activeDatabase ?: keyManager.useDek { dek ->
                try {
                    vaultBackupManager.recoverInterruptedRestore(cleanupOrphans = true)
                } catch (error: Exception) {
                    maintenanceLock.reportRecoveryFailure("Não foi possível recuperar o banco. Seus arquivos foram preservados. Tente novamente.")
                    throw error
                }
                CidoDatabaseFactory.open(
                    context = applicationContext,
                    passphrase = dek,
                )
            }.also { db ->
                activeDatabase = db
                activeRepository = CidoRepository(db, ruleEngine, clockProvider)
            }
        }

    override val repository: CidoRepository
        get() {
            database
            return activeRepository ?: synchronized(this) {
                activeRepository ?: CidoRepository(database, ruleEngine, clockProvider).also { activeRepository = it }
            }
        }

    override fun openDatabase(passphrase: ByteArray): CidoDatabase =
        CidoDatabaseFactory.open(
            context = applicationContext,
            passphrase = passphrase,
        )

    override fun closeDatabase() {
        synchronized(this) {
            activeDatabase?.close()
            activeDatabase = null
            activeRepository = null
        }
    }

    override fun reopenDatabase(): CidoDatabase {
        synchronized(this) {
            activeDatabase?.close()
            activeDatabase = null
            activeRepository = null
            val fresh = try {
                keyManager.useDek { dek ->
                    vaultBackupManager.recoverInterruptedRestore()
                    CidoDatabaseFactory.open(
                        context = applicationContext,
                        passphrase = dek,
                    )
                }
            } catch (error: Exception) {
                maintenanceLock.reportRecoveryFailure("Não foi possível abrir o banco. Seus arquivos foram preservados. Tente novamente.")
                throw error
            }
            maintenanceLock.reportRecoveryFailure(null)
            activeDatabase = fresh
            activeRepository = CidoRepository(fresh, ruleEngine, clockProvider)
            _databaseGeneration.value += 1
            return fresh
        }
    }
}
