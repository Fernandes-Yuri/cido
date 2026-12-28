package br.com.cido.vault

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.AtomicFile
import br.com.cido.core.vault.format.VaultPasswordPolicy
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-local convenience only. Exported .vault files still require the portable master password. */
class BiometricBackupCredentialStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, NAME))
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun isEnabled(): Boolean = synchronized(monitor) { file.baseFile.exists() }

    // Call immediately after fresh native authentication, independently of the app's grace period.
    @Suppress("DEPRECATION")
    fun save(password: CharArray) = synchronized(monitor) {
        VaultPasswordPolicy.validateForExport(password)
        require(password.size <= MAX_PASSWORD_CHARS) { "Senha muito longa para autorização biométrica." }
        fun encryptionCipher(): Cipher {
            val store = keys()
            val key = store.getKey(NAME, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                val spec = KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true)
                if (Build.VERSION.SDK_INT >= 30) {
                    spec.setUserAuthenticationParameters(AUTH_SECONDS,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                } else {
                    spec.setUserAuthenticationValidityDurationSeconds(AUTH_SECONDS)
                }
                init(spec.build())
                generateKey()
            }
            return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        }
        val cipher = try { encryptionCipher() } catch (_: KeyPermanentlyInvalidatedException) {
            // The previous grant is already unusable. Explicit re-enrollment can replace it.
            clear()
            encryptionCipher()
        } catch (_: java.security.UnrecoverableKeyException) {
            clear()
            encryptionCipher()
        }
        val plain = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val encrypted = try { cipher.doFinal(plain.array(), 0, plain.limit()) } finally { plain.array().fill(0) }
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    suspend fun <T> usePassword(block: suspend (CharArray) -> T): T = withContext(Dispatchers.IO) {
        val password = synchronized(monitor) {
            val key = keys().getKey(NAME, null) as? SecretKey
                ?: error("Autorize a biometria novamente ou use a senha-mestre.")
            val blob = file.openRead().use { input ->
                val bytes = ByteArray(12 + MAX_PASSWORD_CHARS * 4 + 17)
                var size = 0
                while (size < bytes.size) {
                    val read = input.read(bytes, size, bytes.size - size)
                    if (read < 0) break
                    size += read
                }
                val blob = bytes.copyOf(size)
                require(blob.size in 29..(12 + MAX_PASSWORD_CHARS * 4 + 16)) { "Autorização local inválida." }
                blob
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            val plain = cipher.doFinal(blob, 12, blob.size - 12)
            try {
                val chars = Charsets.UTF_8.decode(ByteBuffer.wrap(plain))
                try { CharArray(chars.remaining()).also { chars.get(it) } } finally { if (chars.hasArray()) chars.array().fill('\u0000') }
            } finally { plain.fill(0) }
        }
        try { block(password) } finally { password.fill('\u0000') }
    }

    fun clear() = synchronized(monitor) {
        file.delete()
        keys().deleteEntry(NAME)
    }

    companion object {
        private const val NAME = "cido-manual-backup-auth"
        private const val AUTH_SECONDS = 30
        private const val MAX_PASSWORD_CHARS = 1024
        private val monitor = Any()
    }
}
