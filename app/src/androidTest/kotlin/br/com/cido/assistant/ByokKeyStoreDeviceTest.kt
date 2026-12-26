package br.com.cido.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.kdf.Argon2IdPasswordKdf
import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.manager.VaultBackupManager
import br.com.cido.core.vault.provider.DirectoryBackupProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ByokKeyStoreDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun cleanup() {
        ByokKeyStore.deleteKey(context)
    }

    @Test
    fun encryptsOutsideVault_andDeletesCleanly() = runBlocking {
        val secretKey = "SYNTHETIC_GEMINI_KEY_NEVER_IN_VAULT_12345"
        ByokKeyStore.saveKey(context, secretKey)
        ByokKeyStore.setFlags(context, enabled = true, consented = true)
        assertTrue(ByokKeyStore.hasKey(context))
        assertEquals(secretKey, ByokKeyStore.readKey(context))

        // Verify key is NEVER stored inside exported .vault backups
        val dbName = "byok-vault-check.db"
        val backupDir = File(context.noBackupFilesDir, "byok_vault_dir_${System.nanoTime()}").apply { mkdirs() }
        val stagingDir = File(context.noBackupFilesDir, "byok_staging_${System.nanoTime()}").apply { mkdirs() }
        val dek = ByteArray(32).also(SecureRandom()::nextBytes)
        val db = CidoDatabaseFactory.open(context, dek.copyOf(), dbName)
        try {
            CidoInitialSeeder.seedIfNeeded(db)
            val manager = VaultBackupManager(context, VaultCodec(Argon2IdPasswordKdf()), stagingDir)
            val provider = DirectoryBackupProvider(backupDir)
            manager.export(
                db = db,
                password = "VaultPassword#2026".toCharArray(),
                provider = provider,
                appVersion = "1.5",
                appVersionCode = 10_500,
                kdfParams = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1),
            )
            val ref = provider.listAvailable().single()
            val out = ByteArrayOutputStream()
            provider.read(ref, out)
            val rawVaultString = out.toByteArray().toString(Charsets.ISO_8859_1)
            assertFalse(rawVaultString.contains(secretKey))
        } finally {
            db.close()
            context.deleteDatabase(dbName)
            backupDir.deleteRecursively()
            stagingDir.deleteRecursively()
        }

        ByokKeyStore.deleteKey(context)
        assertFalse(ByokKeyStore.hasKey(context))
        assertNull(ByokKeyStore.readKey(context))
        assertFalse(ByokKeyStore.isEnabled(context))
        assertFalse(ByokKeyStore.hasConsent(context))
    }
}
