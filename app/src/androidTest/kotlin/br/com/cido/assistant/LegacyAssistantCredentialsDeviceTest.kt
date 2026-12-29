package br.com.cido.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LegacyAssistantCredentialsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alias = "cido-byok-gemini"
    private val prefs get() = context.getSharedPreferences("cido-byok-prefs", Context.MODE_PRIVATE)
    private val file get() = File(context.noBackupFilesDir, alias)
    private val control get() = File(context.noBackupFilesDir, "legacy-cleanup-control")

    @After fun cleanup() {
        LegacyAssistantCredentials.remove(context)
        control.delete()
    }

    @Test fun oldEncryptedCredentialAndConsentAreRemovedOnlyWhenRequestedWithoutDeletingOtherData() {
        LegacyAssistantCredentials.remove(context)
        // Reproduce the pre-1.9 storage format with a synthetic key; production has no writer/reader.
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, generator.generateKey())
        val encrypted = cipher.doFinal("SYNTHETIC_RETIRED_API_KEY".toByteArray())
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        output.write(cipher.iv.size); output.write(cipher.iv); output.write(encrypted); atomic.finishWrite(output)
        prefs.edit().putBoolean("byok_enabled", true).putBoolean("byok_consented", true).commit()
        control.writeText("Other local data must remain")

        assertTrue(LegacyAssistantCredentials.hasStoredMaterial(context))
        assertTrue(prefs.getBoolean("byok_enabled", false))
        assertTrue(file.exists())
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("SYNTHETIC_RETIRED_API_KEY"))

        LegacyAssistantCredentials.remove(context)
        LegacyAssistantCredentials.remove(context) // Retry is safe after completion.
        assertFalse(LegacyAssistantCredentials.hasStoredMaterial(context))
        assertFalse(file.exists())
        assertTrue(prefs.all.isEmpty())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
        assertEquals("Other local data must remain", control.readText())
    }

    @Test fun removesInterruptedAtomicBackupWithoutDecryptingIt() {
        LegacyAssistantCredentials.remove(context)
        val interrupted = File(context.noBackupFilesDir, "$alias.bak")
        val pendingWrite = File(context.noBackupFilesDir, "$alias.new")
        interrupted.writeBytes(byteArrayOf(1, 2, 3))
        pendingWrite.writeBytes(byteArrayOf(4, 5, 6))
        assertTrue(LegacyAssistantCredentials.hasStoredMaterial(context))
        LegacyAssistantCredentials.remove(context)
        assertFalse(interrupted.exists())
        assertFalse(pendingWrite.exists())
        assertFalse(LegacyAssistantCredentials.hasStoredMaterial(context))
    }
}
