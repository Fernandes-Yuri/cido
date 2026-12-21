package br.com.jotta

import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jotta.core.data.local.JotaDatabaseFactory
import br.com.jotta.core.data.local.JotaInitialSeeder
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.data.security.SqlCipherKeyManager
import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.vault.kdf.Argon2IdPasswordKdf
import br.com.jotta.core.vault.kdf.KdfParams
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device / Firebase Test Lab pre-release smoke tests validating:
 * - [SqlCipherKeyManager] with hardware/OS Android Keystore + SQLCipher database encryption (#22)
 * - [MainActivity] launch with `FLAG_SECURE` enabled
 * - [Argon2IdPasswordKdf] with production parameters (`65536 KiB`, `t=3`, `p=1`) without OOM
 */
@RunWith(AndroidJUnit4::class)
class AppPreReleaseSmokeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun cleanup() {
        runCatching { context.deleteDatabase(TEST_DB_NAME) }
        runCatching { File(context.noBackupFilesDir, TEST_DEK_FILE).delete() }
        runCatching { File(context.noBackupFilesDir, "$TEST_DEK_FILE.tmp").delete() }
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(TEST_KEY_ALIAS)) {
                ks.deleteEntry(TEST_KEY_ALIAS)
            }
        }
    }

    @Test
    fun sqlCipherKeyManager_realAndroidKeystore_wrapsUnwrapsAndOpensEncryptedDb() = runBlocking {
        val keyManager = SqlCipherKeyManager(
            context = context,
            keyAlias = TEST_KEY_ALIAS,
            dekFileName = TEST_DEK_FILE,
        )

        val dek1 = keyManager.useDek { it.copyOf() }
        val dek2 = keyManager.useDek { it.copyOf() }
        try {
            assertEquals(32, dek1.size)
            assertTrue("DEK must not be all zeroes", dek1.any { it != 0.toByte() })
            assertArrayEquals("Keystore unwrap must return identical DEK", dek1, dek2)

            val wrappedFile = File(context.noBackupFilesDir, TEST_DEK_FILE)
            assertTrue("Wrapped DEK file must exist in noBackupFilesDir", wrappedFile.exists())
            assertFalse("Wrapped DEK file must not store plaintext DEK", wrappedFile.readBytes().contentEquals(dek1))

            val db = JotaDatabaseFactory.open(
                context = context,
                passphrase = dek1.copyOf(),
                databaseName = TEST_DB_NAME,
            )
            try {
                JotaInitialSeeder.seedIfNeeded(db)
                assertNotNull(db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID))
                assertEquals(1, db.accountDao().listActive().size)
                assertEquals(DefaultPfCategories.ALL.size, db.categoryDao().listAll().size)
            } finally {
                db.close()
            }

            val dbFile = context.getDatabasePath(TEST_DB_NAME)
            val header = dbFile.inputStream().use { stream ->
                val buf = ByteArray(16)
                stream.read(buf)
                String(buf, StandardCharsets.US_ASCII)
            }
            assertFalse(
                "Database file must be encrypted by SQLCipher (not plaintext SQLite)",
                header.startsWith("SQLite format 3"),
            )
        } finally {
            dek1.fill(0)
            dek2.fill(0)
        }
    }

    @Test
    fun mainActivity_launchesWithFlagSecureEnabled() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val flags = activity.window.attributes.flags
                assertTrue(
                    "MainActivity must apply FLAG_SECURE by default",
                    (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0,
                )
            }
        }
    }

    @Test
    fun argon2IdProductionParams_succeedsWithoutOomOnDevice() {
        val kdf = Argon2IdPasswordKdf()
        val params = KdfParams() // 65536 KiB, iterations=3, parallelism=1
        val password = "jota-ftl-smoke-password".toByteArray(StandardCharsets.UTF_8)
        val salt = "0123456789abcdef".toByteArray(StandardCharsets.UTF_8)

        val hash1 = kdf.deriveKey(password, salt, params)
        val hash2 = kdf.deriveKey(password, salt, params)
        try {
            assertEquals(KdfParams.DEFAULT_OUTPUT_LENGTH_BYTES, hash1.size)
            assertArrayEquals(hash1, hash2)
        } finally {
            hash1.fill(0)
            hash2.fill(0)
        }
    }

    companion object {
        private const val TEST_KEY_ALIAS = "jota_ftl_test_kek_v1"
        private const val TEST_DEK_FILE = "jota_ftl_test_dek.bin"
        private const val TEST_DB_NAME = "ftl-keystore-smoke.db"
    }
}
