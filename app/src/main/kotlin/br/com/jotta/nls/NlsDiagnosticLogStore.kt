package br.com.jotta.nls

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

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
        val array = JSONArray(jsonText)
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val outcome = obj.optString("outcome")
                    .let { name -> runCatching { NlsEventOutcome.valueOf(name) }.getOrNull() }
                    ?: continue
                val amount = if (obj.isNull("amountCents")) null else obj.optLong("amountCents")
                add(
                    NlsDiagnosticEvent(
                        timestampMs = obj.optLong("timestampMs"),
                        packageName = obj.optString("packageName"),
                        appLabel = obj.optString("appLabel"),
                        outcome = outcome,
                        reason = obj.optString("reason"),
                        amountCents = amount,
                        previewText = obj.optString("previewText"),
                    ),
                )
            }
        }
    }

    private fun writeUnlocked(events: List<NlsDiagnosticEvent>) {
        val array = JSONArray()
        events.forEach { e ->
            array.put(
                JSONObject().apply {
                    put("timestampMs", e.timestampMs)
                    put("packageName", e.packageName)
                    put("appLabel", e.appLabel)
                    put("outcome", e.outcome.name)
                    put("reason", e.reason)
                    if (e.amountCents != null) put("amountCents", e.amountCents) else put("amountCents", JSONObject.NULL)
                    put("previewText", e.previewText)
                },
            )
        }
        val plain = array.toString().toByteArray(StandardCharsets.UTF_8)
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
        private const val KEY_ALIAS = "jota_nls_diag_kek_v1"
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
