package br.com.jotta.core.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Generates and stores the 256-bit SQLCipher DEK wrapped by a non-exportable Android Keystore
 * AES-256-GCM key (KEK). Wrapped bytes live under [Context.getNoBackupFilesDir] so they never
 * enter OS cloud backups.
 */
class SqlCipherKeyManager(
    context: Context,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val dekFileName: String = DEFAULT_DEK_FILE_NAME,
) {
    private val dekFile = File(context.noBackupFilesDir, dekFileName)
    private val secureRandom = SecureRandom()

    /**
     * Loads (or creates on first boot) the SQLCipher DEK, passes it to [block] and zeroes the
     * plaintext buffer in `finally`.
     */
    fun <T> useDek(block: (ByteArray) -> T): T {
        val dek = loadOrCreateDek()
        return try {
            block(dek)
        } finally {
            dek.fill(0)
        }
    }

    @Synchronized
    private fun loadOrCreateDek(): ByteArray {
        val kek = getOrCreateKek()
        if (dekFile.exists()) {
            return unwrapDek(kek)
        }
        val newDek = ByteArray(DEK_LENGTH_BYTES).also(secureRandom::nextBytes)
        return try {
            wrapAndPersistDek(kek, newDek)
            newDek.copyOf()
        } finally {
            newDek.fill(0)
        }
    }

    private fun wrapAndPersistDek(kek: SecretKey, dek: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, kek)
        val iv = cipher.iv
        require(iv.size == GCM_IV_LENGTH_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(dek)

        val tempFile = File(dekFile.parentFile, "$dekFileName.tmp")
        tempFile.outputStream().use { out ->
            out.write(FORMAT_VERSION.toInt())
            out.write(iv.size)
            out.write(iv)
            out.write(ciphertext)
            out.flush()
        }
        if (!tempFile.renameTo(dekFile)) {
            tempFile.copyTo(dekFile, overwrite = true)
            tempFile.delete()
        }
    }

    private fun unwrapDek(kek: SecretKey): ByteArray {
        val bytes = dekFile.readBytes()
        require(bytes.size > 2 + GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) {
            "Wrapped DEK file is truncated"
        }
        val version = bytes[0]
        require(version == FORMAT_VERSION) { "Unsupported wrapped DEK format version: $version" }
        val ivLen = bytes[1].toInt() and 0xFF
        require(ivLen == GCM_IV_LENGTH_BYTES) { "Unexpected wrapped DEK IV length: $ivLen" }
        val iv = bytes.copyOfRange(2, 2 + ivLen)
        val ciphertext = bytes.copyOfRange(2 + ivLen, bytes.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKek(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "jota_sqlcipher_kek_v1"
        const val DEFAULT_DEK_FILE_NAME = "jota_dek.bin"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1
        private const val DEK_LENGTH_BYTES = 32
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val GCM_TAG_LENGTH_BYTES = 16
    }
}
