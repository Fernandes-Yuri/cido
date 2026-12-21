package br.com.jotta.di

import android.content.Context
import br.com.jotta.core.data.local.JotaDatabase
import br.com.jotta.core.data.local.JotaDatabaseFactory
import br.com.jotta.core.domain.model.SecurityDefaults
import br.com.jotta.core.vault.kdf.Argon2IdPasswordKdf
import br.com.jotta.core.vault.kdf.PasswordKdf

/**
 * Explicit, testable manual dependency container for Jota v1.0 (OPEN-05).
 *
 * Replaces reflection/codegen DI frameworks (no Hilt/Koin) while keeping module boundaries strict.
 */
interface AppContainer {
    val applicationContext: Context
    val passwordKdf: PasswordKdf
    val defaultBiometricGraceSeconds: Int

    fun openDatabase(passphrase: ByteArray): JotaDatabase
}

class DefaultAppContainer(
    override val applicationContext: Context,
    override val passwordKdf: PasswordKdf = Argon2IdPasswordKdf(),
    override val defaultBiometricGraceSeconds: Int = SecurityDefaults.DEFAULT_BIOMETRIC_GRACE_SECONDS,
) : AppContainer {
    override fun openDatabase(passphrase: ByteArray): JotaDatabase =
        JotaDatabaseFactory.open(
            context = applicationContext,
            passphrase = passphrase,
        )
}
