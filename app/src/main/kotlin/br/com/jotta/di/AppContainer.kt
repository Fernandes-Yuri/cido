package br.com.jotta.di

import android.content.Context
import br.com.jotta.core.data.local.JotaDatabase
import br.com.jotta.core.data.local.JotaDatabaseFactory
import br.com.jotta.core.data.repository.JotaRepository
import br.com.jotta.core.data.security.SqlCipherKeyManager
import br.com.jotta.core.domain.model.SecurityDefaults
import br.com.jotta.core.domain.rules.DeclarativeKotlinRuleEngine
import br.com.jotta.core.domain.rules.RuleEngine
import br.com.jotta.core.vault.kdf.Argon2IdPasswordKdf
import br.com.jotta.core.vault.kdf.PasswordKdf
import br.com.jotta.core.vault.manager.VaultBackupManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Explicit, testable manual dependency container for Jota v1.0 (OPEN-05).
 *
 * Replaces reflection/codegen DI frameworks (no Hilt/Koin) while keeping module boundaries strict.
 */
interface AppContainer {
    val applicationContext: Context
    val passwordKdf: PasswordKdf
    val defaultBiometricGraceSeconds: Int
    val keyManager: SqlCipherKeyManager
    val ruleEngine: RuleEngine
    val vaultBackupManager: VaultBackupManager
    val databaseGeneration: StateFlow<Int>

    val database: JotaDatabase
    val repository: JotaRepository

    fun openDatabase(passphrase: ByteArray): JotaDatabase
    fun reopenDatabase(): JotaDatabase
    fun closeDatabase()
}

class DefaultAppContainer(
    override val applicationContext: Context,
    override val passwordKdf: PasswordKdf = Argon2IdPasswordKdf(),
    override val defaultBiometricGraceSeconds: Int = SecurityDefaults.DEFAULT_BIOMETRIC_GRACE_SECONDS,
    override val ruleEngine: RuleEngine = DeclarativeKotlinRuleEngine(),
) : AppContainer {
    override val keyManager: SqlCipherKeyManager by lazy {
        SqlCipherKeyManager(applicationContext)
    }

    override val vaultBackupManager: VaultBackupManager by lazy {
        VaultBackupManager(applicationContext)
    }

    private val _databaseGeneration = MutableStateFlow(0)
    override val databaseGeneration: StateFlow<Int> = _databaseGeneration.asStateFlow()

    @Volatile
    private var activeDatabase: JotaDatabase? = null

    @Volatile
    private var activeRepository: JotaRepository? = null

    override val database: JotaDatabase
        get() = activeDatabase ?: synchronized(this) {
            activeDatabase ?: keyManager.useDek { dek ->
                JotaDatabaseFactory.open(
                    context = applicationContext,
                    passphrase = dek,
                )
            }.also { db ->
                activeDatabase = db
                activeRepository = JotaRepository(db, ruleEngine)
            }
        }

    override val repository: JotaRepository
        get() {
            database
            return activeRepository ?: synchronized(this) {
                activeRepository ?: JotaRepository(database, ruleEngine).also { activeRepository = it }
            }
        }

    override fun openDatabase(passphrase: ByteArray): JotaDatabase =
        JotaDatabaseFactory.open(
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

    override fun reopenDatabase(): JotaDatabase {
        synchronized(this) {
            activeDatabase?.close()
            activeDatabase = null
            activeRepository = null
            val fresh = keyManager.useDek { dek ->
                JotaDatabaseFactory.open(
                    context = applicationContext,
                    passphrase = dek,
                )
            }
            activeDatabase = fresh
            activeRepository = JotaRepository(fresh, ruleEngine)
            _databaseGeneration.value += 1
            return fresh
        }
    }
}
