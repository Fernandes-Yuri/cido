package br.com.jotta.core.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JotaDatabaseMigrationSmokeTest {
    private val testDbName = "jota-smoke-v1.db"
    private val testPassphrase = "synthetic-ci-passphrase-v1".toByteArray(StandardCharsets.UTF_8)

    init {
        JotaDatabaseFactory.ensureSqlCipherLoaded()
    }

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        JotaDatabase::class.java,
        emptyList(),
        SupportOpenHelperFactory(testPassphrase.copyOf()),
    )

    @After
    fun cleanup() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(testDbName)
    }

    @Test
    fun createV1WithSqlCipher_persistsProfile_andFileIsEncrypted() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        helper.createDatabase(testDbName, 1).use { sqliteDb ->
            sqliteDb.execSQL(
                """
                INSERT INTO local_profile (
                    id, device_uuid, display_name, theme_preset, theme_mode,
                    dynamic_color_enabled, flag_secure_enabled, biometric_lock_enabled,
                    biometric_grace_seconds, ocr_price_preference, hide_balances_default,
                    onboarding_completed_at, created_at, updated_at
                ) VALUES (
                    'local', '00000000-0000-4000-8000-000000000001', NULL, 'SLATE_INDIGO', 'SYSTEM',
                    0, 1, 0,
                    60, 'ASK', 0,
                    NULL, 1766335000000, 1766335000000
                )
                """.trimIndent(),
            )
        }

        val dbFile = context.getDatabasePath(testDbName)
        val header = dbFile.inputStream().use { stream ->
            val buffer = ByteArray(16)
            stream.read(buffer)
            String(buffer, StandardCharsets.US_ASCII)
        }
        assertFalse(
            "Database file header must be encrypted by SQLCipher, not plaintext SQLite",
            header.startsWith("SQLite format 3"),
        )

        val db = JotaDatabaseFactory.open(
            context = context,
            passphrase = testPassphrase,
            databaseName = testDbName,
        )
        try {
            val profile = db.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertNotNull(profile)
            assertEquals("SLATE_INDIGO", profile?.themePreset)
            assertEquals(true, profile?.flagSecureEnabled)
            assertEquals(60, profile?.biometricGraceSeconds)
        } finally {
            db.close()
        }
    }
}
