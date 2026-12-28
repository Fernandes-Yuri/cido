package br.com.cido.ui.state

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

/** Small local form drafts only. Never stores credentials, audio, open objects or Bundle content. */
class EncryptedDraftStore(private val context: Context) {
    private fun file(id: String): AtomicFile {
        require(id.matches(Regex("[a-z0-9_-]{1,80}")))
        return AtomicFile(File(context.noBackupFilesDir, "cido-form-$id"))
    }
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(): SecretKey = keys().getKey(ALIAS, null) as? SecretKey
        ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }

    fun read(id: String): String? = synchronized(monitor) {
        val atomic = file(id)
        if (!atomic.baseFile.exists() && !File(atomic.baseFile.path + ".bak").exists()) return@synchronized null
        val bytes = atomic.openRead().use { input ->
            val buffer = ByteArray(MAX_BYTES + 29)
            var size = 0
            while (size < buffer.size) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
            require(size in 29..(MAX_BYTES + 28)) { "Rascunho inválido ou muito grande." }
            buffer.copyOf(size)
        }
        val existing = keys().getKey(ALIAS, null) as? SecretKey ?: error("Chave do rascunho indisponível.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, existing, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
        try { plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
    }

    fun write(id: String, text: String) = synchronized(monitor) {
        val plain = text.toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val encrypted = try {
            require(plain.size <= MAX_BYTES) { "Rascunho muito grande." }
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.doFinal(plain)
        } finally { plain.fill(0) }
        val atomic = file(id)
        val output = atomic.startWrite()
        try { output.write(cipher.iv); output.write(encrypted); atomic.finishWrite(output) }
        catch (error: Exception) { atomic.failWrite(output); throw error }
    }

    fun delete(id: String) = synchronized(monitor) {
        val atomic = file(id)
        atomic.delete()
        check(!atomic.baseFile.exists() && !File(atomic.baseFile.path + ".bak").exists()) { "Não foi possível remover o rascunho." }
    }

    companion object {
        private const val ALIAS = "cido-form-drafts"
        private const val MAX_BYTES = 65_536
        private val monitor = Any()
    }
}
