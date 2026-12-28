package br.com.cido.nls

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import br.com.cido.core.domain.json.CidoJson
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
private data class StoredNlsDiagnosticEvent(
    val timestampMs: Long = 0L,
    val packageName: String = "",
    val appLabel: String = "",
    val outcome: String = "",
    val reason: String = "",
    val amountCents: Long? = null,
    val previewText: String = "",
)

enum class NlsEventOutcome(val labelPtBr: String) {
    CONFIRMED("Confirmada"),
    PENDING_REVIEW("Em revisão"),
    DUPLICATE("Duplicada"),
    IGNORED_MARKETING("Ignorada (promo/OTP)"),
    IGNORED_NO_MATCH("Ignorada (sem padrão)"),
    IGNORED_GROUP_SUMMARY("Ignorada (resumo)"),
}

data class NlsDiagnosticEvent(
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String,
    val outcome: NlsEventOutcome,
    val reason: String,
    val amountCents: Long? = null,
    val previewText: String = "",
)

/**
 * Local-only AES-256-GCM encrypted ring buffer (max 25 entries) storing diagnostic outcomes for
 * allowlisted bank notifications so founders can tune parsers without exporting data or touching
 * the Room/SQLCipher schema.
 */
class NlsDiagnosticLogStore(
    context: Context,
) {
    private val file = File(context.noBackupFilesDir, FILE_NAME)

    @Synchronized
    fun append(event: NlsDiagnosticEvent) {
        runCatching {
            val current = readUnlocked().toMutableList()
            val sanitized = event.copy(
                previewText = event.previewText
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(MAX_PREVIEW_CHARS),
            )
            current.add(0, sanitized)
            val trimmed = current.take(MAX_EVENTS)
            writeUnlocked(trimmed)
        }
    }

    @Synchronized
    fun listRecent(): List<NlsDiagnosticEvent> = runCatching { readUnlocked() }.getOrDefault(emptyList())

    @Synchronized
    fun clear() {
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    private fun readUnlocked(): List<NlsDiagnosticEvent> {
        if (!file.exists()) return emptyList()
        val raw = file.readBytes()
        if (raw.size <= 2 + GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) return emptyList()
        if (raw[0] != FORMAT_VERSION) return emptyList()
        val ivLen = raw[1].toInt() and 0xFF
        if (ivLen != GCM_IV_LENGTH_BYTES) return emptyList()
        val iv = raw.copyOfRange(2, 2 + ivLen)
        val ciphertext = raw.copyOfRange(2 + ivLen, raw.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val jsonText = cipher.doFinal(ciphertext).toString(StandardCharsets.UTF_8)
        val decoded = runCatching {
            CidoJson.decodeFromString<List<StoredNlsDiagnosticEvent>>(jsonText)
        }.getOrDefault(emptyList())
        return decoded.mapNotNull { dto ->
            val outcome = runCatching { NlsEventOutcome.valueOf(dto.outcome) }.getOrNull()
                ?: return@mapNotNull null
            NlsDiagnosticEvent(
                timestampMs = dto.timestampMs,
                packageName = dto.packageName,
                appLabel = dto.appLabel,
                outcome = outcome,
                reason = dto.reason,
                amountCents = dto.amountCents,
                previewText = dto.previewText,
            )
        }
    }

    private fun writeUnlocked(events: List<NlsDiagnosticEvent>) {
        val dtos = events.map { e ->
            StoredNlsDiagnosticEvent(
                timestampMs = e.timestampMs,
                packageName = e.packageName,
                appLabel = e.appLabel,
                outcome = e.outcome.name,
                reason = e.reason,
                amountCents = e.amountCents,
                previewText = e.previewText,
            )
        }
        val plain = CidoJson.encodeToString(dtos).toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)

        val temp = File(file.parentFile, "$FILE_NAME.tmp")
        temp.outputStream().use { out ->
            out.write(FORMAT_VERSION.toInt())
            out.write(iv.size)
            out.write(iv)
            out.write(ciphertext)
            out.flush()
        }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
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
        private const val KEY_ALIAS = "cido_nls_diag_kek_v1"
        private const val FILE_NAME = "nls_diag_v1.bin"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val GCM_TAG_LENGTH_BYTES = 16
        private const val MAX_EVENTS = 25
        private const val MAX_PREVIEW_CHARS = 120
    }
}
