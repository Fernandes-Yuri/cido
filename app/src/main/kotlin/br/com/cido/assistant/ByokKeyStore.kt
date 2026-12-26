package br.com.cido.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the user's optional BYOK AI API key encrypted with AES-256-GCM under a dedicated
 * Android Keystore key inside `noBackupFilesDir`.
 *
 * Strictly outside the Room/SQLCipher database so the key NEVER enters `.vault` backups, and
 * never logged or written in plaintext.
 */
object ByokKeyStore {
    private const val ALIAS = "cido-byok-gemini"
    private const val STORE = "AndroidKeyStore"
    private const val PREFS = "cido-byok-prefs"
    private const val KEY_ENABLED = "byok_enabled"
    private const val KEY_CONSENTED = "byok_consented"

    private fun blobFile(context: Context) = AtomicFile(File(context.noBackupFilesDir, ALIAS))
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun keyStore() = KeyStore.getInstance(STORE).apply { load(null) }

    @Synchronized
    fun saveKey(context: Context, apiKey: String) {
        val clean = apiKey.trim()
        require(clean.length >= 10) { "Informe uma chave de API válida." }
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val plain = clean.toByteArray(Charsets.UTF_8)
        val encrypted = try {
            cipher.doFinal(plain)
        } finally {
            plain.fill(0)
        }
        val atomic = blobFile(context)
        val out = atomic.startWrite()
        try {
            out.write(cipher.iv.size)
            out.write(cipher.iv)
            out.write(encrypted)
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    @Synchronized
    fun readKey(context: Context): String? {
        val file = File(context.noBackupFilesDir, ALIAS)
        if (!file.exists()) return null
        return runCatching {
            val secretKey = keyStore().getKey(ALIAS, null) as? SecretKey ?: return null
            val bytes = blobFile(context).readFully()
            if (bytes.size < 14) return null
            val ivLen = bytes[0].toInt() and 0xFF
            val iv = bytes.copyOfRange(1, 1 + ivLen)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(bytes, 1 + ivLen, bytes.size - 1 - ivLen)
            try {
                String(plain, Charsets.UTF_8)
            } finally {
                plain.fill(0)
            }
        }.getOrNull()
    }

    @Synchronized
    fun hasKey(context: Context): Boolean = File(context.noBackupFilesDir, ALIAS).exists()

    @Synchronized
    fun deleteKey(context: Context) {
        blobFile(context).delete()
        prefs(context).edit().clear().commit()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)
    fun hasConsent(context: Context): Boolean = prefs(context).getBoolean(KEY_CONSENTED, false)

    fun setFlags(context: Context, enabled: Boolean, consented: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putBoolean(KEY_CONSENTED, consented)
            .commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = keyStore().getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance("AES", STORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }
}
