package br.com.jotta.core.data.local

import android.database.sqlite.SQLiteConstraintException
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionItemEntity
import br.com.jotta.core.data.local.entity.TransactionSourceEntity
import br.com.jotta.core.data.repository.IngestResult
import br.com.jotta.core.data.repository.IngestTransactionRequest
import br.com.jotta.core.data.repository.JotaRepository
import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.DuplicateStatus
import br.com.jotta.core.domain.model.EntityId
import br.com.jotta.core.domain.model.SourceType
import br.com.jotta.core.domain.model.TransactionDirection
import br.com.jotta.core.domain.model.TransactionStatus
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JotaDatabaseMigrationSmokeTest {
    private val testDbName = "jota-migration-v1-v2.db"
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
    fun migrateV1ToV2WithSqlCipher_preservesProfile_seedsIdempotently_andEnforcesIntegrity() = runBlocking {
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
                    'local', '00000000-0000-4000-8000-000000000001', 'Yuri', 'DEEP_EMERALD', 'DARK',
                    0, 1, 0,
                    60, 'ASK', 0,
                    NULL, 1766335000000, 1766335000000
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(
            testDbName,
            2,
            true,
            JotaMigrations.MIGRATION_1_2,
        ).close()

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
            assertEquals("Yuri", profile?.displayName)
            assertEquals("DEEP_EMERALD", profile?.themePreset)
            assertEquals(true, profile?.flagSecureEnabled)
            assertEquals(60, profile?.biometricGraceSeconds)

            // Idempotent initial seed
            JotaInitialSeeder.seedIfNeeded(db, nowEpochMs = 1_766_335_000_000L)
            JotaInitialSeeder.seedIfNeeded(db, nowEpochMs = 1_766_335_100_000L)
            assertEquals(1, db.accountDao().listActive().size)
            assertEquals(DefaultPfCategories.ALL.size, db.categoryDao().listAll().size)

            val repo = JotaRepository(db)
            val baseTime = 1_766_335_000_000L

            // Create OCR shopping session and finalize into consolidated transaction
            val sessionId = EntityId.newUuidV4()
            db.shoppingSessionDao().upsertSession(
                ShoppingSessionEntity(
                    id = sessionId,
                    storeName = "Supermercado Exemplo",
                    startedAt = baseTime,
                ),
            )
            db.shoppingSessionDao().upsertItem(
                ShoppingSessionItemEntity(
                    id = EntityId.newUuidV4(),
                    sessionId = sessionId,
                    label = "Cafe 500g",
                    unitPriceCents = 1_890L,
                    quantityMilli = 2_000L,
                    lineTotalCents = 3_780L,
                    priceKind = "REGULAR",
                    createdAt = baseTime,
                ),
            )
            val ocrTxId = repo.finalizeShoppingSession(
                sessionId = sessionId,
                accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                categoryId = DefaultPfCategories.ALIMENTACAO.id,
                subcategoryId = DefaultPfCategories.ALIMENTACAO_MERCADO.id,
                nowEpochMs = baseTime,
            )
            assertNotNull(ocrTxId)

            // Partial unique index rejects duplicate non-null (OFX, FITID)
            val ofxInsert = repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = JotaInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 3_780L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = baseTime + 3_600_000L,
                    counterpartyRaw = "CBLC VAREJO MATRIZ",
                    sourceType = SourceType.OFX,
                    externalId = "FITID-ABC",
                    payloadHash = "hash-ofx-1",
                ),
                nowEpochMs = baseTime + 3_600_000L,
            )
            assertTrue(ofxInsert is IngestResult.Inserted)
            val insertedOfx = ofxInsert as IngestResult.Inserted
            assertEquals(1, insertedOfx.duplicateCandidatesCreated)

            var constraintRejected = false
            try {
                db.transactionSourceDao().insert(
                    TransactionSourceEntity(
                        id = EntityId.newUuidV4(),
                        transactionId = insertedOfx.transactionId,
                        sourceType = SourceType.OFX.name,
                        externalId = "FITID-ABC",
                        payloadHash = "hash-ofx-different",
                        ingestedAt = baseTime + 4_000_000L,
                    ),
                )
            } catch (e: RuntimeException) {
                constraintRejected = e is SQLiteConstraintException ||
                    e.javaClass.simpleName == "SQLiteConstraintException" ||
                    e.cause is SQLiteConstraintException ||
                    (e.message?.contains("UNIQUE constraint failed", ignoreCase = true) == true)
                if (!constraintRejected) throw e
            }
            assertTrue("Partial unique index must reject duplicate (OFX, FITID)", constraintRejected)

            // Multiple NULL external_id values are allowed
            db.transactionSourceDao().insert(
                TransactionSourceEntity(
                    id = EntityId.newUuidV4(),
                    transactionId = insertedOfx.transactionId,
                    sourceType = SourceType.CSV.name,
                    externalId = null,
                    payloadHash = "hash-csv-null-1",
                    ingestedAt = baseTime + 4_000_000L,
                ),
            )
            db.transactionSourceDao().insert(
                TransactionSourceEntity(
                    id = EntityId.newUuidV4(),
                    transactionId = insertedOfx.transactionId,
                    sourceType = SourceType.CSV.name,
                    externalId = null,
                    payloadHash = "hash-csv-null-2",
                    ingestedAt = baseTime + 4_000_000L,
                ),
            )

            // Atomic merge keeps banking tx canonical and preserves OCR provenance & session link
            val openDups = db.duplicateCandidateDao().listOpen()
            assertEquals(1, openDups.size)
            val merged = repo.mergeDuplicatePair(
                duplicateCandidateId = openDups.first().id,
                keepPrimary = false,
                nowEpochMs = baseTime + 5_000_000L,
            )
            assertTrue(merged)
            val absorbedOcr = db.transactionDao().getById(ocrTxId!!)
            assertEquals(TransactionStatus.MERGED.name, absorbedOcr?.status)
            assertEquals(insertedOfx.transactionId, absorbedOcr?.mergedIntoId)
            val canonicalSources = db.transactionSourceDao().listForTransaction(insertedOfx.transactionId)
            assertTrue(canonicalSources.any { it.sourceType == SourceType.OCR_SESSION.name })
            assertTrue(canonicalSources.any { it.sourceType == SourceType.OFX.name })
            val sessionAfterMerge = db.shoppingSessionDao().getById(sessionId)
            assertEquals(insertedOfx.transactionId, sessionAfterMerge?.transactionId)
            assertEquals(DuplicateStatus.MERGED.name, db.duplicateCandidateDao().getById(openDups.first().id)?.status)
        } finally {
            db.close()
        }
    }
}
