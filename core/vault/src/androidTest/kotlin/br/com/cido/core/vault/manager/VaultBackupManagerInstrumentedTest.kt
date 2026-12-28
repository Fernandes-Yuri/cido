package br.com.cido.core.vault.manager

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.entity.AccountEntity
import br.com.cido.core.data.local.entity.TaxYearProfileEntity
import br.com.cido.core.data.local.entity.BudgetEntity
import br.com.cido.core.data.local.entity.GoalEntity
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.data.local.entity.NotificationAllowlistEntity
import br.com.cido.core.data.local.entity.RecurringBillEntity
import br.com.cido.core.data.local.entity.ShoppingSessionEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.data.repository.IngestTransactionRequest
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.BackupDestination
import br.com.cido.core.domain.model.BackupOperation
import br.com.cido.core.domain.model.EntityId
import br.com.cido.core.domain.model.SourceType
import br.com.cido.core.domain.model.TransactionDirection
import br.com.cido.core.vault.format.VaultCodec
import br.com.cido.core.vault.format.VaultException
import br.com.cido.core.vault.kdf.Argon2IdPasswordKdf
import br.com.cido.core.vault.kdf.KdfParams
import br.com.cido.core.vault.provider.DirectoryBackupProvider
import br.com.cido.core.vault.provider.DriveHttpRequest
import br.com.cido.core.vault.provider.DriveHttpResponse
import br.com.cido.core.vault.provider.DriveHttpTransport
import br.com.cido.core.vault.provider.GoogleDriveAppDataProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaultBackupManagerInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fastKdfParams = KdfParams(memoryKiB = 8_192, iterations = 1, parallelism = 1)
    private val codec = VaultCodec(kdf = Argon2IdPasswordKdf())
    private val random = SecureRandom()

    private val createdDbNames = mutableListOf<String>()
    private val tempDirs = mutableListOf<File>()

    @After
    fun cleanup() {
        createdDbNames.forEach { context.deleteDatabase(it) }
        createdDbNames.clear()
        tempDirs.forEach { it.deleteRecursively() }
        tempDirs.clear()
    }

    private fun newDek(): ByteArray = ByteArray(32).also(random::nextBytes)

    private fun newTempDir(prefix: String): File {
        return File(context.noBackupFilesDir, "${prefix}_${System.nanoTime()}").also {
            it.mkdirs()
            tempDirs.add(it)
        }
    }

    @Test
    fun exportAndRestore_crossDeviceWithDifferentDeks_preservesDataAndEncryptsTarget() = runBlocking {
        val sourceDbName = "vault-source-v2.db".also(createdDbNames::add)
        val restoredDbName = "vault-restored-v2.db".also(createdDbNames::add)
        val dekSource = newDek()
        val dekTarget = newDek()
        val backupDir = newTempDir("vault_export_dir")
        val stagingRoot = newTempDir("vault_staging")
        val provider = DirectoryBackupProvider(backupDir)
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "SenhaCofreTeste#2026".toCharArray()
        val now = 1_766_335_000_000L

        val taxProfile = TaxYearProfileEntity(
            taxYear = 2026, taxableIncomeCents = 6_000_000L, useRecordedIncome = false,
            withheldTaxCents = 12_345L, dependentsCount = 2, updatedAt = now,
        )
        val sourceDb = CidoDatabaseFactory.open(context, dekSource.copyOf(), sourceDbName)
        val exportResult = try {
            CidoInitialSeeder.seedIfNeeded(sourceDb, nowEpochMs = now)
            sourceDb.taxYearProfileDao().upsert(taxProfile)
            val existingProfile = sourceDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)!!
            sourceDb.localProfileDao().upsert(existingProfile.copy(
                displayName = "Cofre Yuri",
                themePreset = "DEEP_EMERALD",
                seenTutorialsJson = """["tour"]""",
            ))

            val repo = CidoRepository(sourceDb)
            repo.ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 4_990L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = now,
                    counterpartyRaw = "Clínica Teste",
                    taxDeductibleKind = "HEALTH",
                    taxBeneficiaryName = "Titular",
                    providerTaxId = "11222333000181",
                    sourceType = SourceType.MANUAL,
                    payloadHash = CidoRepository.sha256Hex("manual-test-1"),
                ),
                nowEpochMs = now,
            )

            val result = manager.export(
                db = sourceDb,
                password = password,
                provider = provider,
                appVersion = "1.0.0",
                appVersionCode = 10_000,
                kdfParams = fastKdfParams,
                nowEpochMs = now,
            )
            val exportAudit = sourceDb.backupHistoryDao().getLatest()
            assertNotNull(exportAudit)
            assertEquals(BackupOperation.EXPORT.name, exportAudit?.operation)
            assertEquals(result.vaultSha256Hex, exportAudit?.sha256Hex)
            result
        } finally {
            sourceDb.close()
        }

        // Confirm staging dir is empty after export
        assertTrue(stagingRoot.listFiles().isNullOrEmpty())

        val refs = provider.listAvailable()
        assertEquals(1, refs.size)
        val vaultBytesOut = ByteArrayOutputStream()
        provider.read(refs.first(), vaultBytesOut)

        val prepared = manager.prepareRestore(
            vaultStream = ByteArrayInputStream(vaultBytesOut.toByteArray()),
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        assertEquals(1, prepared.preview.transactionCount)
        assertEquals(1, prepared.preview.accountCount)
        assertFalse(prepared.preview.requiresSchemaMigration)

        val restoreResult = manager.commitRestore(
            prepared = prepared,
            localDek = dekTarget.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.0.0",
            fileName = exportResult.writeResult.fileName,
            nowEpochMs = now + 10_000L,
        )
        assertEquals(CidoDatabase.CURRENT_SCHEMA_VERSION, restoreResult.restoredSchemaVersion)

        // Confirm restored file is encrypted by SQLCipher (not plaintext SQLite)
        val restoredFile = context.getDatabasePath(restoredDbName)
        val header = restoredFile.inputStream().use { stream ->
            val buf = ByteArray(16)
            stream.read(buf)
            String(buf, StandardCharsets.US_ASCII)
        }
        assertFalse(
            "Restored database must be re-encrypted with local SQLCipher DEK",
            header.startsWith("SQLite format 3"),
        )

        val restoredDb = CidoDatabaseFactory.open(context, dekTarget.copyOf(), restoredDbName)
        try {
            val profile = restoredDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Cofre Yuri", profile?.displayName)
            assertEquals("""["tour"]""", profile?.seenTutorialsJson)
            assertEquals("DEEP_EMERALD", profile?.themePreset)
            assertEquals(1, restoredDb.transactionDao().listAll().size)
            assertEquals(4_990L, restoredDb.transactionDao().listAll().first().amountCents)
            assertEquals(taxProfile, restoredDb.taxYearProfileDao().get(2026))
            val restoredTx = restoredDb.transactionDao().listAll().single()
            assertEquals("HEALTH", restoredTx.taxDeductibleKind)
            assertEquals("Titular", restoredTx.taxBeneficiaryName)
            assertEquals("11222333000181", restoredTx.providerTaxId)
            val latestAudit = restoredDb.backupHistoryDao().getLatest()
            assertEquals(BackupOperation.RESTORE.name, latestAudit?.operation)
            assertEquals(exportResult.vaultSha256Hex, latestAudit?.sha256Hex)
        } finally {
            restoredDb.close()
        }

        // Confirm staging dir is empty after restore
        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun prepareRestore_rejectsWrongPasswordFutureSchemaAndNonSqlitePayload() = runBlocking {
        val stagingRoot = newTempDir("vault_reject_staging")
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val validPassword = "SenhaValida#2026".toCharArray()

        // Non-SQLite payload
        val fakeVault = codec.encode(
            payloadPlainBytes = "this is not a sqlite file".toByteArray(StandardCharsets.UTF_8),
            password = validPassword,
            schemaVersion = 2,
            appVersion = "1.0.0",
            appVersionCode = 10_000,
            kdfParams = fastKdfParams,
        )

        try {
            manager.prepareRestore(ByteArrayInputStream(fakeVault.vaultBytes), validPassword, maxSupportedSchemaVersion = 2)
            fail("Expected IntegrityCheckFailed for non-SQLite payload")
        } catch (_: VaultException.IntegrityCheckFailed) {
            // expected
        }

        // Wrong password
        try {
            manager.prepareRestore(ByteArrayInputStream(fakeVault.vaultBytes), "OutraSenha#2026".toCharArray(), maxSupportedSchemaVersion = 2)
            fail("Expected InvalidPasswordOrTampered for wrong password")
        } catch (_: VaultException.InvalidPasswordOrTampered) {
            // expected
        }

        // Future schema version
        val futureVault = codec.encode(
            payloadPlainBytes = "SQLite format 3\u0000future".toByteArray(StandardCharsets.ISO_8859_1),
            password = validPassword,
            schemaVersion = 99,
            appVersion = "1.9.0",
            appVersionCode = 19_000,
            kdfParams = fastKdfParams,
        )
        try {
            manager.prepareRestore(ByteArrayInputStream(futureVault.vaultBytes), validPassword, maxSupportedSchemaVersion = 2)
            fail("Expected UnsupportedFutureSchema for schema v99")
        } catch (e: VaultException.UnsupportedFutureSchema) {
            assertEquals(99, e.vaultSchemaVersion)
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun restoreV1Vault_migratesToV2InStaging_andPreservesProfile() = runBlocking {
        val stagingRoot = newTempDir("vault_v1_mig_staging")
        val targetDbName = "vault-migrated-v1-to-v2.db".also(createdDbNames::add)
        val localDek = newDek()
        val password = "SenhaMigracao#2026".toCharArray()
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)

        // Build an authentic plaintext SQLite v1 matching core/data/schemas/.../1.json
        val v1Dir = newTempDir("vault_v1_plain")
        val v1File = File(v1Dir, "v1.sqlite")
        SQLiteDatabase.openOrCreateDatabase(v1File, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `local_profile` (" +
                    "`id` TEXT NOT NULL, `device_uuid` TEXT NOT NULL, `display_name` TEXT, " +
                    "`theme_preset` TEXT NOT NULL DEFAULT 'SLATE_INDIGO', " +
                    "`theme_mode` TEXT NOT NULL DEFAULT 'SYSTEM', " +
                    "`dynamic_color_enabled` INTEGER NOT NULL DEFAULT 0, " +
                    "`flag_secure_enabled` INTEGER NOT NULL DEFAULT 1, " +
                    "`biometric_lock_enabled` INTEGER NOT NULL DEFAULT 0, " +
                    "`biometric_grace_seconds` INTEGER NOT NULL DEFAULT 60, " +
                    "`ocr_price_preference` TEXT NOT NULL DEFAULT 'ASK', " +
                    "`hide_balances_default` INTEGER NOT NULL DEFAULT 0, " +
                    "`onboarding_completed_at` INTEGER, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '21b281a7a149aecde4b1e8e2c28101c4')")
            db.execSQL(
                """
                INSERT INTO local_profile (
                    id, device_uuid, display_name, theme_preset, theme_mode,
                    dynamic_color_enabled, flag_secure_enabled, biometric_lock_enabled,
                    biometric_grace_seconds, ocr_price_preference, hide_balances_default,
                    onboarding_completed_at, created_at, updated_at
                ) VALUES (
                    'local', '00000000-0000-4000-8000-000000000001', 'Perfil v1', 'SOBER_PLUM', 'LIGHT',
                    0, 1, 0,
                    60, 'ASK', 0,
                    NULL, 1766335000000, 1766335000000
                )
                """.trimIndent(),
            )
            db.version = 1
        }

        val v1Vault = codec.encode(
            payloadPlainBytes = v1File.readBytes(),
            password = password,
            schemaVersion = 1,
            appVersion = "1.0.0",
            appVersionCode = 10_000,
            kdfParams = fastKdfParams,
        )

        val prepared = manager.prepareRestore(
            vaultStream = ByteArrayInputStream(v1Vault.vaultBytes),
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        assertTrue(prepared.preview.requiresSchemaMigration)
        assertEquals(0, prepared.preview.transactionCount)

        manager.commitRestore(
            prepared = prepared,
            localDek = localDek.copyOf(),
            targetDatabaseName = targetDbName,
            activeDatabase = null,
            appVersion = "1.0.0",
            fileName = "legacy-v1.vault",
        )

        val migratedDb = CidoDatabaseFactory.open(context, localDek.copyOf(), targetDbName)
        try {
            val profile = migratedDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Perfil v1", profile?.displayName)
            assertEquals("SOBER_PLUM", profile?.themePreset)
            // Confirm v2 tables exist and initial seeding succeeds cleanly
            CidoInitialSeeder.seedIfNeeded(migratedDb)
            assertEquals(1, migratedDb.accountDao().listActive().size)
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun restoreFrozenV2Fixture_decryptsValidatesAndReencryptsWithLocalDek() = runBlocking {
        val stagingRoot = newTempDir("vault_frozen_v2_staging")
        val restoredDbName = "vault-frozen-v2.db".also(createdDbNames::add)
        val localDek = newDek()
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "jota-synthetic-v2-fixture".toCharArray()
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val prepared = testAssets.open("v2.vault").use { stream ->
            manager.prepareRestore(
                vaultStream = stream,
                password = password,
                maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            )
        }
        assertEquals(2, prepared.preview.header.schemaVersion)
        assertEquals(2, prepared.preview.transactionCount)
        assertEquals(1, prepared.preview.accountCount)
        assertTrue(prepared.preview.requiresSchemaMigration)

        val restoreResult = manager.commitRestore(
            prepared = prepared,
            localDek = localDek.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.0",
            fileName = "v2.vault",
        )
        assertEquals(CidoDatabase.CURRENT_SCHEMA_VERSION, restoreResult.restoredSchemaVersion)

        val restoredFile = context.getDatabasePath(restoredDbName)
        val fileHeader = restoredFile.inputStream().use { stream ->
            val buf = ByteArray(16)
            stream.read(buf)
            String(buf, StandardCharsets.US_ASCII)
        }
        assertFalse(
            "Restored frozen fixture must be re-encrypted with local SQLCipher DEK",
            fileHeader.startsWith("SQLite format 3"),
        )

        val restoredDb = CidoDatabaseFactory.open(context, localDek.copyOf(), restoredDbName)
        try {
            val profile = restoredDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Usuario Sintetico v2", profile?.displayName)
            assertEquals("LAST_PURCHASE", profile?.priceComparisonWindow)
            assertEquals(2, restoredDb.transactionDao().listAll().size)
            assertEquals(1, restoredDb.budgetDao().listByMonth("2026-12").size)
            assertEquals(BackupOperation.RESTORE.name, restoredDb.backupHistoryDao().getLatest()?.operation)
        } finally {
            restoredDb.close()
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun restoreFrozenV3Fixture_decryptsValidatesAndPreservesShoppingHistoryAndAliases() = runBlocking {
        val stagingRoot = newTempDir("vault_frozen_v3_staging")
        val restoredDbName = "vault-frozen-v3.db".also(createdDbNames::add)
        val localDek = newDek()
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "jota-synthetic-v3-fixture".toCharArray()
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val prepared = testAssets.open("v3.vault").use { stream ->
            manager.prepareRestore(
                vaultStream = stream,
                password = password,
                maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            )
        }
        assertEquals(3, prepared.preview.header.schemaVersion)
        assertEquals(2, prepared.preview.transactionCount)
        assertEquals(1, prepared.preview.accountCount)
        assertEquals(prepared.preview.header.schemaVersion < CidoDatabase.CURRENT_SCHEMA_VERSION, prepared.preview.requiresSchemaMigration)

        val restoreResult = manager.commitRestore(
            prepared = prepared,
            localDek = localDek.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.0",
            fileName = "v3.vault",
        )
        assertEquals(CidoDatabase.CURRENT_SCHEMA_VERSION, restoreResult.restoredSchemaVersion)

        val restoredDb = CidoDatabaseFactory.open(context, localDek.copyOf(), restoredDbName)
        try {
            val profile = restoredDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Usuario Sintetico v3", profile?.displayName)
            assertEquals("[]", profile?.seenTutorialsJson)
            assertEquals("DAYS_30", profile?.priceComparisonWindow)

            val history = restoredDb.shoppingSessionDao().getCompletedHistoryItems(limit = 20)
            assertEquals(2, history.size)
            assertEquals(5_000_000L, history.first().massMg)
            assertTrue("tio joao" in restoredDb.shoppingSessionDao().getDistinctBrands())

            val aliases = restoredDb.productAliasDao().getAll()
            assertEquals(1, aliases.size)
            assertEquals("SAME_PRODUCT", aliases.first().relation)
            assertEquals(BackupOperation.RESTORE.name, restoredDb.backupHistoryDao().getLatest()?.operation)
        } finally {
            restoredDb.close()
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun restoreFrozenV10Fixture_streamsMultiChunkV2AndReencryptsWithLocalDek() = runBlocking {
        val stagingRoot = newTempDir("vault_frozen_v10_staging")
        val restoredDbName = "vault-frozen-v10.db".also(createdDbNames::add)
        val localDek = newDek()
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "cido-synthetic-v10-fixture".toCharArray()
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val prepared = testAssets.open("v10.vault").use { stream ->
            manager.prepareRestore(
                vaultStream = stream,
                password = password,
                maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            )
        }
        assertEquals(2, prepared.preview.header.formatVersion)
        assertEquals(10, prepared.preview.header.schemaVersion)
        assertEquals(140, prepared.preview.transactionCount)
        assertEquals(1, prepared.preview.accountCount)
        assertEquals(prepared.preview.header.schemaVersion < CidoDatabase.CURRENT_SCHEMA_VERSION, prepared.preview.requiresSchemaMigration)

        val restoreResult = manager.commitRestore(
            prepared = prepared,
            localDek = localDek.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.7",
            fileName = "v10.vault",
        )
        assertEquals(CidoDatabase.CURRENT_SCHEMA_VERSION, restoreResult.restoredSchemaVersion)

        val restoredDb = CidoDatabaseFactory.open(context, localDek.copyOf(), restoredDbName)
        try {
            val profile = restoredDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Usuario Sintetico v10", profile?.displayName)
            assertEquals("DAYS_30", profile?.priceComparisonWindow)
            assertEquals("""["choice_v1"]""", profile?.seenTutorialsJson)
            assertEquals(140, restoredDb.transactionDao().listAll().size)
            val sessions = restoredDb.shoppingSessionDao().recentPurchases()
            assertEquals(1, sessions.size)
            assertEquals("Mercado Sintetico Central", sessions.first().storeName)
            assertEquals(BackupOperation.RESTORE.name, restoredDb.backupHistoryDao().getLatest()?.operation)
        } finally {
            restoredDb.close()
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun restoreFrozenV11Fixture_preservesEanGtinAndStoreProductCodes() = runBlocking {
        val stagingRoot = newTempDir("vault_frozen_v11_staging")
        val restoredDbName = "vault-frozen-v11.db".also(createdDbNames::add)
        val localDek = newDek()
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "cido-synthetic-v11-fixture".toCharArray()
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val prepared = testAssets.open("v11.vault").use { stream ->
            manager.prepareRestore(
                vaultStream = stream,
                password = password,
                maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
            )
        }
        assertEquals(2, prepared.preview.header.formatVersion)
        assertEquals(11, prepared.preview.header.schemaVersion)
        assertEquals(140, prepared.preview.transactionCount)
        assertEquals(prepared.preview.header.schemaVersion < CidoDatabase.CURRENT_SCHEMA_VERSION, prepared.preview.requiresSchemaMigration)

        val restoreResult = manager.commitRestore(
            prepared = prepared,
            localDek = localDek.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.7",
            fileName = "v11.vault",
        )
        assertEquals(CidoDatabase.CURRENT_SCHEMA_VERSION, restoreResult.restoredSchemaVersion)

        val restoredDb = CidoDatabaseFactory.open(context, localDek.copyOf(), restoredDbName)
        try {
            val profile = restoredDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Usuario Sintetico v11", profile?.displayName)
            assertEquals(140, restoredDb.transactionDao().listAll().size)
            assertEquals("catprod_v11_ean", restoredDb.catalogDao().findByEanGtin("7891000100103")?.id)
            assertEquals(
                "catprod_v11_bulk",
                restoredDb.catalogDao().findProductByStoreCode("mercado sintetico central", "4011")?.id,
            )
            val items = restoredDb.shoppingSessionDao().listItems("shop_v11_1")
            assertEquals(2, items.size)
            assertEquals("7891000100103", items.first { it.id == "shopitem_v11_1" }.eanGtin)
            assertEquals(1, items.first { it.id == "shopitem_v11_1" }.receiptItemNumber)
            assertEquals("4011", items.first { it.id == "shopitem_v11_2" }.storeInternalCode)
            assertEquals(2, items.first { it.id == "shopitem_v11_2" }.receiptItemNumber)
            assertEquals(BackupOperation.RESTORE.name, restoredDb.backupHistoryDao().getLatest()?.operation)
        } finally {
            restoredDb.close()
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun exportAndRestore_viaGoogleDriveAppDataProvider_preservesZeroKnowledgeAndReencryptsWithLocalDek() = runBlocking {
        val sourceDbName = "vault-gdrive-source.db".also(createdDbNames::add)
        val restoredDbName = "vault-gdrive-restored.db".also(createdDbNames::add)
        val dekSource = newDek()
        val dekTarget = newDek()
        val stagingRoot = newTempDir("vault_gdrive_staging")
        val password = "SenhaDriveZeroKnowledge#26".toCharArray()
        val now = 1_766_335_000_000L

        val storedFiles = mutableMapOf<String, Pair<String, ByteArray>>()
        val fakeTransport = object : DriveHttpTransport {
            override suspend fun execute(request: DriveHttpRequest): DriveHttpResponse {
                return when {
                    request.method == "POST" && request.url.contains("upload/drive/v3/files") -> {
                        val bodyBytes = request.body ?: ByteArray(0)
                        val bodyStr = String(bodyBytes, StandardCharsets.ISO_8859_1)
                        val fileName = Regex("\"name\":\"([^\"]+)\"").find(bodyStr)?.groupValues?.get(1) ?: "backup.vault"
                        val marker = "Content-Type: application/octet-stream\r\n\r\n"
                        val endMarker = "\r\n--${GoogleDriveAppDataProvider.MULTIPART_BOUNDARY}--"
                        val start = bodyStr.indexOf(marker) + marker.length
                        val end = bodyStr.lastIndexOf(endMarker)
                        val payload = bodyBytes.copyOfRange(start, end)
                        val id = "gdrive_test_1"
                        storedFiles[id] = fileName to payload
                        DriveHttpResponse(
                            200,
                            """{"id":"$id","name":"$fileName","size":"${payload.size}"}""".toByteArray(StandardCharsets.UTF_8),
                        )
                    }
                    request.method == "GET" && request.url.contains("spaces=appDataFolder") -> {
                        val entries = storedFiles.entries.joinToString(",") { (id, pair) ->
                            """{"id":"$id","name":"${pair.first}","size":"${pair.second.size}","modifiedTime":"2026-12-22T14:00:00Z"}"""
                        }
                        DriveHttpResponse(200, """{"files":[$entries]}""".toByteArray(StandardCharsets.UTF_8))
                    }
                    request.method == "GET" && request.url.contains("?alt=media") -> {
                        val id = request.url.substringAfter("/files/").substringBefore("?alt=media")
                        val pair = storedFiles[id]
                        if (pair != null) DriveHttpResponse(200, pair.second) else DriveHttpResponse(404, ByteArray(0))
                    }
                    else -> DriveHttpResponse(400, ByteArray(0))
                }
            }
        }

        val provider = GoogleDriveAppDataProvider(
            tokenProvider = { "fake-oauth-token" },
            transport = fakeTransport,
        )
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)

        val sourceDb = CidoDatabaseFactory.open(context, dekSource.copyOf(), sourceDbName)
        val exportResult = try {
            CidoInitialSeeder.seedIfNeeded(sourceDb, nowEpochMs = now)
            val profile = sourceDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)!!
            sourceDb.localProfileDao().upsert(profile.copy(
                displayName = "Cofre Drive ZK", themePreset = "PETROL_SAND",
                surfaceAtmosphere = "WARM_PAPER", cardStyle = "MINIMAL_FLAT",
                uiDensity = "COMPACT", appIconVariant = "PLUM", customAccentArgb = 0xff007788L,
                experienceMode = "COMPLETE", dashboardLayoutJson = """["GOALS","-KPIS"]""",
            ))
            CidoRepository(sourceDb).ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 12_345L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = now,
                    counterpartyRaw = "Mercado Drive",
                    sourceType = SourceType.MANUAL,
                    payloadHash = CidoRepository.sha256Hex("gdrive-zk-tx-1"),
                ),
                nowEpochMs = now,
            )
            val result = manager.export(
                db = sourceDb,
                password = password,
                provider = provider,
                appVersion = "1.0",
                appVersionCode = 10_000,
                kdfParams = fastKdfParams,
                nowEpochMs = now,
            )
            val audit = sourceDb.backupHistoryDao().getLatest()
            assertEquals(BackupOperation.EXPORT.name, audit?.operation)
            assertEquals(BackupDestination.GDRIVE_APPDATA.name, audit?.destination)
            result
        } finally {
            sourceDb.close()
        }

        // Verify zero-knowledge: uploaded payload is encrypted .vault v2, never plaintext SQLite.
        val uploadedBytes = storedFiles["gdrive_test_1"]!!.second
        assertEquals("CIDOVLT\u0002", String(uploadedBytes, 0, 8, StandardCharsets.ISO_8859_1))
        assertFalse(String(uploadedBytes, 0, 16, StandardCharsets.ISO_8859_1).startsWith("SQLite format 3"))

        val refs = provider.listAvailable()
        assertEquals(1, refs.size)
        val downloadedOut = ByteArrayOutputStream()
        provider.read(refs.first(), downloadedOut)

        val prepared = manager.prepareRestore(
            vaultStream = ByteArrayInputStream(downloadedOut.toByteArray()),
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        assertEquals(1, prepared.preview.transactionCount)

        manager.commitRestore(
            prepared = prepared,
            localDek = dekTarget.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.0",
            destination = BackupDestination.GDRIVE_APPDATA,
            fileName = exportResult.writeResult.fileName,
            nowEpochMs = now + 5_000L,
        )

        val restoredDb = CidoDatabaseFactory.open(context, dekTarget.copyOf(), restoredDbName)
        try {
            val profile = restoredDb.localProfileDao().get(LocalProfileEntity.LOCAL_PROFILE_ID)
            assertEquals("Cofre Drive ZK", profile?.displayName)
            assertEquals("WARM_PAPER", profile?.surfaceAtmosphere)
            assertEquals("MINIMAL_FLAT", profile?.cardStyle)
            assertEquals("COMPACT", profile?.uiDensity)
            assertEquals("PLUM", profile?.appIconVariant)
            assertEquals(0xff007788L, profile?.customAccentArgb)
            assertEquals("COMPLETE", profile?.experienceMode)
            assertEquals("""["GOALS","-KPIS"]""", profile?.dashboardLayoutJson)
            assertEquals("PETROL_SAND", profile?.themePreset)
            assertEquals(12_345L, restoredDb.transactionDao().listAll().first().amountCents)
            val latestAudit = restoredDb.backupHistoryDao().getLatest()
            assertEquals(BackupOperation.RESTORE.name, latestAudit?.operation)
            assertEquals(BackupDestination.GDRIVE_APPDATA.name, latestAudit?.destination)
        } finally {
            restoredDb.close()
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun exportAndRestore_viaGoogleDriveAppData_fullWipePreservesAllTables() = runBlocking {
        val sourceDbName = "vault-gdrive-full-src.db".also(createdDbNames::add)
        val restoredDbName = "vault-gdrive-full-dst.db".also(createdDbNames::add)
        val dekSource = newDek()
        val dekTarget = newDek()
        val stagingRoot = newTempDir("vault_gdrive_full_staging")
        val password = "SenhaDriveCompleta#2026".toCharArray()
        val now = 1_766_400_000_000L

        val storedFiles = mutableMapOf<String, Pair<String, ByteArray>>()
        val fakeTransport = object : DriveHttpTransport {
            override suspend fun execute(request: DriveHttpRequest): DriveHttpResponse {
                return when {
                    request.method == "POST" && request.url.contains("upload/drive/v3/files") -> {
                        val bodyBytes = request.body ?: ByteArray(0)
                        val bodyStr = String(bodyBytes, StandardCharsets.ISO_8859_1)
                        val fileName = Regex("\"name\":\"([^\"]+)\"").find(bodyStr)?.groupValues?.get(1) ?: "backup.vault"
                        val marker = "Content-Type: application/octet-stream\r\n\r\n"
                        val endMarker = "\r\n--${GoogleDriveAppDataProvider.MULTIPART_BOUNDARY}--"
                        val start = bodyStr.indexOf(marker) + marker.length
                        val end = bodyStr.lastIndexOf(endMarker)
                        val payload = bodyBytes.copyOfRange(start, end)
                        val id = "gdrive_full_1"
                        storedFiles[id] = fileName to payload
                        DriveHttpResponse(
                            200,
                            """{"id":"$id","name":"$fileName","size":"${payload.size}"}""".toByteArray(StandardCharsets.UTF_8),
                        )
                    }
                    request.method == "GET" && request.url.contains("spaces=appDataFolder") -> {
                        val entries = storedFiles.entries.joinToString(",") { (id, pair) ->
                            """{"id":"$id","name":"${pair.first}","size":"${pair.second.size}","modifiedTime":"2026-12-22T17:00:00Z"}"""
                        }
                        DriveHttpResponse(200, """{"files":[$entries]}""".toByteArray(StandardCharsets.UTF_8))
                    }
                    request.method == "GET" && request.url.contains("?alt=media") -> {
                        val id = request.url.substringAfter("/files/").substringBefore("?alt=media")
                        val pair = storedFiles[id]
                        if (pair != null) DriveHttpResponse(200, pair.second) else DriveHttpResponse(404, ByteArray(0))
                    }
                    else -> DriveHttpResponse(400, ByteArray(0))
                }
            }
        }

        val provider = GoogleDriveAppDataProvider(
            tokenProvider = { "fake-oauth-token" },
            transport = fakeTransport,
        )
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)

        val sessionId = EntityId.newUuidV4()
        val sourceDb = CidoDatabaseFactory.open(context, dekSource.copyOf(), sourceDbName)
        val exportResult = try {
            CidoInitialSeeder.seedIfNeeded(sourceDb, nowEpochMs = now)
            CidoRepository(sourceDb).ingestTransaction(
                IngestTransactionRequest(
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    amountCents = 8_550L,
                    direction = TransactionDirection.EXPENSE,
                    occurredAtEpochMs = now,
                    counterpartyRaw = "Supermercado Completo",
                    sourceType = SourceType.MANUAL,
                    payloadHash = CidoRepository.sha256Hex("gdrive-full-tx-1"),
                ),
                nowEpochMs = now,
            )
            sourceDb.shoppingSessionDao().upsertSession(
                ShoppingSessionEntity(
                    id = sessionId,
                    storeName = "Mercado Bairro",
                    status = "OPEN",
                    totalCents = 2_790L,
                    startedAt = now,
                ),
            )
            sourceDb.shoppingSessionDao().upsertItem(
                ShoppingSessionItemEntity(
                    id = EntityId.newUuidV4(),
                    sessionId = sessionId,
                    label = "Arroz Branco 5kg",
                    unitPriceCents = 2_790L,
                    quantityMilli = 1_000L,
                    lineTotalCents = 2_790L,
                    priceKind = "REGULAR",
                    createdAt = now,
                ),
            )
            sourceDb.budgetDao().upsert(
                BudgetEntity(
                    id = EntityId.newUuidV4(),
                    categoryId = DefaultPfCategories.ALIMENTACAO.id,
                    yearMonth = "2026-12",
                    limitCents = 150_000L,
                    updatedAt = now,
                ),
            )
            sourceDb.goalDao().upsert(
                GoalEntity(
                    id = EntityId.newUuidV4(),
                    name = "Reserva Emergência",
                    targetCents = 1_000_000L,
                    currentCents = 120_000L,
                    status = "ACTIVE",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            listOf(
                "com.bradesco" to "Bradesco",
                "com.itau" to "Itaú / iti",
                "com.mercadopago.wallet" to "Mercado Pago",
            ).forEach { (pkg, label) ->
                sourceDb.notificationAllowlistDao().upsert(
                    NotificationAllowlistEntity(
                        packageName = pkg,
                        appLabel = label,
                        isEnabled = true,
                        updatedAt = now,
                    ),
                )
            }
            sourceDb.accountDao().upsert(
                AccountEntity(
                    id = "acc_linked_card",
                    name = "Cartão Sintético",
                    accountType = "CREDIT",
                    currency = "BRL",
                    isArchived = false,
                    createdAt = now,
                    updatedAt = now,
                    bankId = "itau",
                    bankCode = "0341",
                    externalAccountRef = "998877-6",
                    lastFour = "4321",
                    parentAccountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    closingDay = 10,
                    dueDay = 17,
                ),
            )
            CidoRepository(sourceDb).createInstallmentPlan(
                accountId = "acc_linked_card",
                categoryId = DefaultPfCategories.COMPRAS.id,
                description = "Compra Parcelada Teste",
                totalAmountCents = 10_000L,
                purchaseDate = java.time.LocalDate.of(2026, 12, 5),
                totalInstallments = 3,
                nowEpochMs = now,
            )
            sourceDb.recurringDao().upsertBill(
                RecurringBillEntity(
                    id = "rec_bill_test",
                    name = "Internet Fibra",
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = DefaultPfCategories.MORADIA.id,
                    amountCents = 9_990L,
                    frequency = "MONTHLY",
                    dueDay = 15,
                    startDateIso = "2026-12-01",
                    reminderDaysBefore = 1,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            CidoRepository(sourceDb).ensureRecurringOccurrencesForMonth(java.time.YearMonth.of(2026, 12), now)

            manager.export(
                db = sourceDb,
                password = password,
                provider = provider,
                appVersion = "1.1",
                appVersionCode = 10_100,
                kdfParams = fastKdfParams,
                nowEpochMs = now,
            )
        } finally {
            sourceDb.close()
        }

        // Simulate full app data wipe by deleting the source DB and restoring into a fresh DB with a new DEK.
        context.deleteDatabase(sourceDbName)

        val refs = provider.listAvailable()
        assertEquals(1, refs.size)
        val downloadedOut = ByteArrayOutputStream()
        provider.read(refs.first(), downloadedOut)

        val prepared = manager.prepareRestore(
            vaultStream = ByteArrayInputStream(downloadedOut.toByteArray()),
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        assertEquals(1, prepared.preview.transactionCount)
        assertEquals(1, prepared.preview.shoppingSessionCount)
        assertEquals(1, prepared.preview.shoppingItemCount)
        assertEquals(1, prepared.preview.budgetCount)
        assertEquals(1, prepared.preview.goalCount)
        assertEquals(3, prepared.preview.allowlistCount)
        assertEquals(1, prepared.preview.installmentPlanCount)
        assertEquals(3, prepared.preview.installmentEntryCount)
        assertEquals(1, prepared.preview.recurringBillCount)
        assertEquals(1, prepared.preview.recurringOccurrenceCount)

        manager.commitRestore(
            prepared = prepared,
            localDek = dekTarget.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.1",
            destination = BackupDestination.GDRIVE_APPDATA,
            fileName = exportResult.writeResult.fileName,
            nowEpochMs = now + 5_000L,
        )

        val restoredDb = CidoDatabaseFactory.open(context, dekTarget.copyOf(), restoredDbName)
        try {
            assertEquals(1, restoredDb.transactionDao().listAll().size)
            assertEquals(8_550L, restoredDb.transactionDao().listAll().first().amountCents)
            val restoredItems = restoredDb.shoppingSessionDao().listItems(sessionId)
            assertEquals(1, restoredItems.size)
            assertEquals("Arroz Branco 5kg", restoredItems.first().label)
            assertEquals(1, restoredDb.budgetDao().listByMonth("2026-12").size)
            assertEquals(3, restoredDb.notificationAllowlistDao().listEnabled().size)
            val restoredCard = restoredDb.accountDao().getById("acc_linked_card")
            assertNotNull(restoredCard)
            assertEquals("itau", restoredCard?.bankId)
            assertEquals("4321", restoredCard?.lastFour)
            assertEquals(10, restoredCard?.closingDay)
            assertEquals(17, restoredCard?.dueDay)
            assertEquals(1, restoredDb.installmentDao().listAllPlans().size)
            assertEquals(1, restoredDb.recurringDao().listAllBills().size)
            assertEquals(1, restoredDb.recurringDao().listPendingOccurrences().size)
            assertEquals(CidoInitialSeeder.DEFAULT_ACCOUNT_ID, restoredCard?.parentAccountId)
            assertEquals(BackupOperation.RESTORE.name, restoredDb.backupHistoryDao().getLatest()?.operation)
            assertEquals(BackupDestination.GDRIVE_APPDATA.name, restoredDb.backupHistoryDao().getLatest()?.destination)
        } finally {
            restoredDb.close()
        }

        assertTrue(stagingRoot.listFiles().isNullOrEmpty())
    }

    @Test
    fun restoreVaultWithLegacyInconsistentTaxDirection_preservesHistoryButExcludesFromFiscal() = runBlocking {
        val sourceDbName = "vault-legacy-fiscal-src.db".also(createdDbNames::add)
        val restoredDbName = "vault-legacy-fiscal-dst.db".also(createdDbNames::add)
        val dekSource = newDek()
        val dekTarget = newDek()
        val backupDir = newTempDir("vault_legacy_fiscal_dir")
        val stagingRoot = newTempDir("vault_legacy_fiscal_staging")
        val provider = DirectoryBackupProvider(backupDir)
        val manager = VaultBackupManager(context = context, codec = codec, stagingRootDir = stagingRoot)
        val password = "SenhaFiscalLegado#2026".toCharArray()
        val now = 1_767_268_800_000L

        val sourceDb = CidoDatabaseFactory.open(context, dekSource.copyOf(), sourceDbName)
        try {
            CidoInitialSeeder.seedIfNeeded(sourceDb, nowEpochMs = now)
            // Simulate a legacy inconsistent record written before FIX 04: INCOME with HEALTH tag.
            sourceDb.transactionDao().upsert(
                br.com.cido.core.data.local.entity.TransactionEntity(
                    id = "legacy-bad-income-health",
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = DefaultPfCategories.RENDA_PRINCIPAL.id,
                    amountCents = 123_400L,
                    direction = TransactionDirection.INCOME.name,
                    status = "CONFIRMED",
                    occurredAtEpochMs = now,
                    zoneOffsetMinutes = -180,
                    counterpartyRaw = "Receita Legada Inconsistente",
                    counterpartyNorm = "receita legada inconsistente",
                    dedupeFingerprint = "legacy-bad-1",
                    createdAt = now,
                    updatedAt = now,
                    taxDeductibleKind = "HEALTH",
                    taxBeneficiaryName = "Titular",
                ),
            )
            // Valid deductible expense.
            sourceDb.transactionDao().upsert(
                br.com.cido.core.data.local.entity.TransactionEntity(
                    id = "valid-health-expense",
                    accountId = CidoInitialSeeder.DEFAULT_ACCOUNT_ID,
                    categoryId = DefaultPfCategories.SAUDE.id,
                    amountCents = 30_000L,
                    direction = TransactionDirection.EXPENSE.name,
                    status = "CONFIRMED",
                    occurredAtEpochMs = now + 1_000L,
                    zoneOffsetMinutes = -180,
                    counterpartyRaw = "Clínica Válida",
                    counterpartyNorm = "clinica valida",
                    dedupeFingerprint = "valid-health-1",
                    createdAt = now,
                    updatedAt = now,
                    taxDeductibleKind = "HEALTH",
                    providerTaxId = "11222333000181",
                    taxBeneficiaryName = "Titular",
                ),
            )
            manager.export(
                db = sourceDb,
                password = password,
                provider = provider,
                appVersion = "1.5",
                appVersionCode = 10_500,
                kdfParams = fastKdfParams,
                nowEpochMs = now,
            )
        } finally {
            sourceDb.close()
        }

        val ref = provider.listAvailable().single()
        val vaultBytesOut = ByteArrayOutputStream()
        provider.read(ref, vaultBytesOut)
        val prepared = manager.prepareRestore(
            vaultStream = ByteArrayInputStream(vaultBytesOut.toByteArray()),
            password = password,
            maxSupportedSchemaVersion = CidoDatabase.CURRENT_SCHEMA_VERSION,
        )
        manager.commitRestore(
            prepared = prepared,
            localDek = dekTarget.copyOf(),
            targetDatabaseName = restoredDbName,
            activeDatabase = null,
            appVersion = "1.5",
            fileName = ref.fileName,
            nowEpochMs = now + 2_000L,
        )

        val restoredDb = CidoDatabaseFactory.open(context, dekTarget.copyOf(), restoredDbName)
        try {
            val all = restoredDb.transactionDao().listAll()
            // History is NOT wiped destructively.
            assertEquals(2, all.size)
            val inputs = all.map { tx ->
                br.com.cido.core.domain.report.ReportTransactionInput(
                    id = tx.id,
                    occurredAtEpochMs = tx.occurredAtEpochMs,
                    zoneOffsetMinutes = tx.zoneOffsetMinutes,
                    amountCents = tx.amountCents,
                    direction = TransactionDirection.valueOf(tx.direction),
                    status = br.com.cido.core.domain.model.TransactionStatus.valueOf(tx.status),
                    counterpartyRaw = tx.counterpartyRaw,
                    categoryName = "Categoria",
                    accountName = "Conta",
                    taxDeductibleKind = tx.taxDeductibleKind,
                    providerTaxId = tx.providerTaxId,
                    taxBeneficiaryName = tx.taxBeneficiaryName,
                )
            }
            val dossier = br.com.cido.core.domain.report.TaxDossierBuilder.build(2026, inputs, taxableIncomeReferenceCents = 6_000_000L)
            assertEquals(1, dossier.items.size)
            assertEquals("valid-health-expense", dossier.items.single().id)
            assertEquals(30_000L, dossier.totalRegisteredCents)
        } finally {
            restoredDb.close()
        }
    }
}
